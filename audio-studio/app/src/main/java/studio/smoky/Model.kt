package studio.smoky

import kotlinx.serialization.Serializable
import java.io.File
import java.util.UUID
import kotlin.math.max
import kotlin.math.min

const val RATE = 48000
fun uid() = UUID.randomUUID().toString()

internal fun String.safeId() = apply {
    require(isNotEmpty() && all { it.isLetterOrDigit() || it == '-' || it == '_' })
}

fun sourceFile(dir: File, id: String) = File(dir, "${id.safeId()}.f32")

@Serializable
data class Project(
    val id: String = uid(),
    val name: String = "Новый проект",
    val bpm: Int = 90,
    val beats: Int = 4,
    val tracks: List<Track> = listOf(Track(name = "01"), Track(name = "02", color = 0xfff9ad58.toInt(), arm = true)),
    val master: Track = Track(name = "Master", fx = Fx(limiter = true)),
    val markers: List<Long> = emptyList(),
) {
    val end get() = tracks.maxOfOrNull { track -> track.clips.maxOfOrNull { it.end } ?: 0L } ?: 0L

    fun editTrack(id: String, change: (Track) -> Track): Project =
        if (master.id == id) copy(master = change(master))
        else copy(tracks = tracks.map { if (it.id == id) change(it) else it })

    fun editClip(id: String, change: (Clip) -> Clip): Project =
        copy(tracks = tracks.map { track ->
            track.copy(clips = track.clips.map { if (it.id == id) change(it) else it })
        })
}

/** Piecewise-linear gain automation. Value is added to the track fader (in dB). */
@Serializable
data class Point(val frame: Long, val db: Float)

@Serializable
data class Keyframe(val frame: Long, val value: Float)

@Serializable
data class FrozenSource(val clips: List<Clip>, val trim: Float, val fx: Fx, val wet:List<Keyframe> = emptyList())

@Serializable
data class Track(
    val id: String = uid(),
    val name: String = "Audio",
    val color: Int = 0xff70d1bc.toInt(),
    val clips: List<Clip> = emptyList(),
    val volume: Float = 0f,
    val pan: Float = 0f,
    val mute: Boolean = false,
    val solo: Boolean = false,
    val arm: Boolean = false,
    val fx: Fx = Fx(),
    val automation: List<Point> = emptyList(),
    val trim: Float = 0f,
    val bus: Boolean = false,
    val outputId: String? = null,
    val sendId: String? = null,
    val sendDb: Float = -12f,
    val sidechainId: String? = null,
    val duck: Float = 0f,
    val thaw: FrozenSource? = null,
    val linked: Boolean = false,
    val panCurve: List<Keyframe> = emptyList(),
    val wetCurve: List<Keyframe> = emptyList(),
) {
    val frozen get() = thaw != null

    fun unfreeze(): Track {
        val original = thaw ?: return this
        return copy(clips = original.clips, trim = original.trim, fx = original.fx, wetCurve=original.wet, thaw = null)
    }

    fun crossfade(id: String): Track {
        val target = clips.find { it.id == id } ?: return this
        var fadeIn = target.fadeIn
        var fadeOut = target.fadeOut
        val changed = clips.map { c ->
            when {
                c.start < target.start && c.end in (target.start + 1)..target.end -> {
                    val overlap = c.end - target.start
                    fadeIn = max(fadeIn, overlap)
                    c.copy(fadeOut = overlap, outSkip = 0)
                }
                c.start > target.start && c.start < target.end && c.end >= target.end -> {
                    val overlap = target.end - c.start
                    fadeOut = max(fadeOut, overlap)
                    c.copy(fadeIn = overlap, inSkip = 0)
                }
                else -> c
            }
        }
        return copy(clips = changed.map {
            if (it.id == id) it.copy(fadeIn = fadeIn, fadeOut = fadeOut, inSkip = 0, outSkip = 0) else it
        })
    }
}

/** Half-open interval [start,end). Offset is the lower source bound for both directions. */
@Serializable
data class Clip(
    val id: String = uid(),
    val source: String = uid(),
    val name: String = "Audio",
    val start: Long = 0,
    val length: Long = 0,
    val offset: Long = 0,
    val gain: Float = 0f,
    val fadeIn: Long = 0,
    val fadeOut: Long = 0,
    val reverse: Boolean = false,
    val midi: String? = null,
    val sourceLength: Long = offset + length,
    // These preserve a continuous gain ramp even if a split lands inside the fade.
    val inSkip: Long = 0,
    val outSkip: Long = 0,
    /** 0 stereo, 1 left to both, 2 right to both, 3 mono mix, 4 swap L/R. */
    val channel: Int = 0,
    val group: String? = null,
) {
    val end get() = start + length

    fun trim(left: Long, right: Long): Clip {
        val head = if (reverse) sourceLength - offset - length else offset
        val tail = sourceLength - head - length
        if (length <= 0 || head < 0 || tail < 0) return this
        val a = left.coerceIn(max(0L, start - head), end - 1)
        val b = right.coerceIn(max(start + 1, a + 1), end + tail)
        return copy(
            start = a, length = b - a, offset = offset + if (reverse) end - b else a - start,
            fadeIn = min(fadeIn, b - a), fadeOut = min(fadeOut, b - a),
            inSkip = 0, outSkip = 0,
        )
    }

    fun split(frame: Long): List<Clip> {
        if (frame <= start || frame >= end) return listOf(this)
        val left = frame - start
        val right = end - frame
        return listOf(
            copy(length = left, offset = offset + if (reverse) right else 0,
                outSkip = if (fadeOut > 0) outSkip + right else 0),
            copy(id = uid(), start = frame, length = right,
                offset = offset + if (reverse) 0 else left,
                inSkip = if (fadeIn > 0) inSkip + left else 0),
        )
    }
}

/** Undo holds immutable edit descriptions only. Audio sources are never rewritten. */
class History(initial: Project) {
    var project: Project = initial
        private set
    private val past = ArrayDeque<Project>()
    private val future = ArrayDeque<Project>()
    val canUndo get() = past.isNotEmpty()
    val canRedo get() = future.isNotEmpty()

    fun apply(next: Project): Project {
        if (next != project) {
            past.addLast(project)
            future.clear()
            project = next
        }
        return project
    }

    fun undo(): Project {
        if (canUndo) {
            future.addLast(project)
            project = past.removeLast()
        }
        return project
    }

    fun redo(): Project {
        if (canRedo) {
            past.addLast(project)
            project = future.removeLast()
        }
        return project
    }
}
