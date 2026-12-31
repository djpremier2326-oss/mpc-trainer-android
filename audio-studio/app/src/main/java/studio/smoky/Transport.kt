package studio.smoky

import android.content.Context
import android.media.*
import android.os.Handler
import android.os.Looper
import android.os.Process
import java.io.*
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.*
import kotlinx.serialization.Serializable

@Serializable
data class Options(
    val en: Boolean = false, val orange: Boolean = false, val full: Boolean = false,
    val buffer: Int = 512, val input: Int = 0, val output: Int = 0, val correction: Int = 0,
    val countBars: Int = 1, val monitor: Boolean = false, val rowHeight: Int = 112,
    val profile: Int = 1, val snap: Int = 4, val metronome: Boolean = false, val orientation: Int = -1,
)
data class Stats(
    val position: Long = 0, val count: Int = 0, val peaks: FloatArray = floatArrayOf(),
    val mic: Float = 0f, val input: Int = 0, val output: Int = 0, val latency: Int = 0,
    val xruns: Int = 0, val load: Int = 0, val live: FloatArray? = null,
    val captured: Long = 0, val wave: FloatArray = floatArrayOf(),
)

internal fun addClicks(out: FloatArray, frames: Int, at: Long, bpm: Int, beats: Int) {
    val length = RATE * 60.0 / bpm
    for (i in 0 until frames) {
        val beat = floor((at + i) / length).toLong()
        val n = at + i - (beat * length).roundToLong()
        if (n in 0..1199) {
            val hz = if (beat % beats == 0L) 1500 else 980
            val v = (0.32 * sin(2 * PI * n * hz / RATE) * (1 - n / 1200.0).pow(3)).toFloat()
            out[2*i] += v
            out[2*i+1] += v
        }
    }
}

/** Only accepts data dequeued from the mono input ring. No access to the mix buffer. */
internal class Take(private val dir: File, val track: String, val start: Long, val skip: Long,
                    private val punchEnd: Long? = null) : Closeable {
    private val source = uid()
    private val marker = File(dir, "$source.take")
    // Staging files are never part of a portable project or a duplicate.
    private val file = File(dir, "$source.capture")
    private val stream: FileOutputStream
    private val bytes = ByteBuffer.allocate(BLOCK * 8).order(ByteOrder.LITTLE_ENDIAN)
    private var received = 0L
    private var skipFrames = skip.coerceAtLeast(0L)
    private var padding = (-skip).coerceAtLeast(0L)
    private val history = FloatArray(240)
    private var index = 0
    private var maximum = 0f
    private var drawn = 0
    val length get() = (received - skipFrames).coerceAtLeast(0)
    init {
        journal()
        stream = FileOutputStream(file)
    }

    fun align(latency: Int) {
        val shift = skip + latency
        val aligned = shift.coerceAtLeast(0L)
        if (aligned != skipFrames || padding != (-shift).coerceAtLeast(0L)) {
            padding = (-shift).coerceAtLeast(0L)
            skipFrames = aligned
            journal()
        }
    }
    private fun journal() {
        val next = File(dir, "$source.new")
        next.writeText("$track\n${start+padding}\n$skipFrames" + (punchEnd?.let { "\n$it" } ?: ""))
        check(next.renameTo(marker))
    }

    fun append(mono: FloatArray, frames: Int): Float {
        bytes.clear()
        var peak = 0f
        for (i in 0 until frames) {
            val v = mono[i]
            bytes.putFloat(v).putFloat(v)
            peak = max(peak, abs(v))
            maximum = max(maximum, abs(v))
            if (++drawn == RATE / 40) {
                history[index++ % history.size] = maximum
                maximum = 0f
                drawn = 0
            }
        }
        stream.write(bytes.array(), 0, frames * 8)
        received += frames
        return peak
    }

    fun waveform() = FloatArray(min(index, history.size)) { i ->
        history[(max(0, index - history.size) + i) % history.size]
    }
    override fun close() = stream.close()

    companion object {
        // Leave the journal until the updated project has reached disk.
        fun recover(p: Project, dir: File, save: (Project) -> Unit): Project {
            var next = p
            dir.listFiles()?.filter { it.extension == "take" }?.forEach { marker ->
                val source = marker.nameWithoutExtension
                // Keep unreadable journals and their audio for manual recovery.
                if (!marker.isFile || marker.length() !in 1..4096 ||
                    runCatching { source.safeId() }.isFailure) return@forEach
                val lines = try { marker.readLines() } catch (_: IOException) { return@forEach }
                if (lines.size !in 3..4) return@forEach
                val track = next.tracks.find { it.id == lines[0] } ?: return@forEach
                val maxFrame = Long.MAX_VALUE / 192000 - RATE * 60L
                val start = lines[1].toLongOrNull()?.takeIf { it in 0..maxFrame } ?: return@forEach
                val offset = lines[2].toLongOrNull()?.takeIf { it in 0..maxFrame } ?: return@forEach
                val end = if (lines.size == 3) maxFrame else
                    lines[3].toLongOrNull()?.takeIf { it in 0..maxFrame } ?: return@forEach
                val final = sourceFile(dir, source)
                val staging = File(dir, "$source.capture")
                // A crash between saving the project and deleting its journal must
                // never trim, remove or reinsert a previously committed source.
                if (next.tracks.any { t ->
                    t.clips.any { it.source == source } || t.thaw?.clips.orEmpty().any { it.source == source }
                }) {
                    marker.delete()
                    return@forEach
                }
                // v0.1 and v0.2 used f32 directly. It also exists after a rename
                // if the process died before the new manifest reached disk.
                val file = if (staging.isFile) staging else final
                if (!file.isFile || (file == staging && final.exists())) return@forEach
                val size = min(file.length() / 8, offset + (end - start).coerceAtLeast(0))
                if (size <= offset) {
                    if (file == staging && staging.delete()) marker.delete()
                    return@forEach
                }
                if (size > maxFrame) return@forEach
                RandomAccessFile(file, "rw").use { audio ->
                    if (audio.length() != size * 8) audio.setLength(size * 8)
                    if (file == staging && offset > 0) {
                        // Retain source coordinates for trimming, but remove mic
                        // samples discarded by count-in and latency compensation.
                        val silence = ByteArray(65536)
                        var left = offset * 8
                        while (left > 0) {
                            val n = min(left, silence.size.toLong()).toInt()
                            audio.write(silence, 0, n)
                            left -= n
                        }
                    }
                    audio.fd.sync()
                }
                if (file == staging) check(staging.renameTo(final))
                val clip = Clip(source = source, start = start, offset = offset,
                    length = size - offset, name = "REC " + (track.clips.size + 1))
                next = next.editTrack(track.id) { it.copy(clips = it.clips + clip) }
                save(next)
                marker.delete()
            }
            return next
        }
    }
}

class Transport(private val context: Context) {
    private val main = Handler(Looper.getMainLooper())
    private val audio = context.getSystemService(AudioManager::class.java)
    private val stopped = AtomicBoolean()
    @Volatile private var interruptReason: String? = null
    @Volatile var project = Project()
    @Volatile var click = false
    private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
        .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
        .setOnAudioFocusChangeListener { if (it < 0) interrupt("Audio focus") }.build()

    fun stop() { stopped.set(true) }
    fun interrupt(reason: String) { interruptReason = reason; stop() }

    fun run(dir: File, initial: Project, options: Options, from: Long, target: String?,
            loop: LongRange?, punchEnd: Long?, onStats: (Stats) -> Unit, done: (String?) -> Unit) {
        stopped.set(false)
        interruptReason = null
        project = initial
        click = options.metronome
        if (audio.requestAudioFocus(focus) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
            done("Audio focus")
            return
        }
        Thread({
            var failure: String? = null
            val record = target != null
            var take: Take? = null
            try {
                Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO)
                val code = Native.open(record, options.input, options.output, options.buffer)
                check(code == 0) { "AAudio open $code" }
                Native.setMonitor(record && options.monitor)
                val beat = RATE * 60.0 / initial.bpm
                val lead = if (record) (beat * initial.beats * options.countBars).roundToLong() else 0L
                val shift = options.correction * RATE / 1000
                if (target != null) take = Take(dir, target, from, lead + shift, punchEnd)
                val size = options.buffer.coerceIn(256, BLOCK)
                val mix = FloatArray(BLOCK * 2)
                val mono = FloatArray(BLOCK)
                val scope = FloatArray(2048)
                val refreshNanos = when(options.profile) {
                    0 -> 66_000_000L
                    2 -> 20_000_000L
                    else -> 33_000_000L
                }
                var scopeAt = 0
                var started = false
                var sent = 0L
                var lastUI = 0L
                var lastCheck = 0L
                var latest = 0L
                var rollovers = 0L
                var lastCounter = 0L
                var lastSnapshot: Project? = null
                var tail = 0L
                var projectEnd = 0L
                var latency = 0
                var mic = 0f
                var load = 0.0
                var advanced = System.nanoTime()
                fun position(frame: Long): Long {
                    val raw = from + (frame - lead).coerceAtLeast(0)
                    return if (loop != null && raw > loop.last)
                        loop.first + (raw - loop.first) % (loop.last - loop.first + 1) else raw
                }
                Renderer(dir, initial).use { renderer ->
                    var meters = FloatArray(initial.tracks.size + 1)
                    while (!stopped.get()) {
                        val now = System.nanoTime()
                        val counter = if (started) Native.played() else 0
                        if (counter < lastCounter) rollovers += 1L shl 32
                        lastCounter = counter
                        val played = rollovers + counter
                        if (played > latest) { advanced = now; latest = played }
                        check(now - advanced < 4_000_000_000L) { "Audio timeout" }
                        if (started) {
                            val err = Native.error()
                            check(err == 0) { "AAudio $err" }
                            if (take != null) {
                                var read = Native.read(mono, BLOCK)
                                while (read > 0) {
                                    mic = max(mic, take.append(mono, read))
                                    read = Native.read(mono, BLOCK)
                                }
                                if (punchEnd != null && from + take.length >= punchEnd) break
                                if (now - lastCheck >= 500_000_000L) {
                                    check(dir.usableSpace > 4L * 1024 * 1024) { "Storage" }
                                    if (latency == 0 && played >= RATE / 2) {
                                        latency = Native.latency().coerceIn(-RATE, RATE)
                                        take.align(latency)
                                    }
                                    lastCheck = now
                                }
                            }
                            if (now - lastUI >= refreshNanos) {
                                val status = Stats(position(played), ceil((lead - played) / beat).toInt().coerceAtLeast(0),
                                    meters.copyOf(), mic, Native.inputId(), Native.outputId(), latency, Native.xruns(),
                                    load.toInt(), if (options.profile==0) null else FloatArray(scope.size) { scope[(scopeAt + it) % scope.size] },
                                    take?.length ?: 0L, take?.waveform() ?: floatArrayOf())
                                main.post { onStats(status) }
                                lastUI = now
                                mic = 0f
                                meters.fill(0f)
                            }
                        }
                        val p = project
                        if (p !== lastSnapshot) {
                            tail = if ((p.tracks + p.master).any { it.fx.reverb > 0 || it.fx.delay > 0 }) 2L * RATE else 0L
                            projectEnd = p.end
                            lastSnapshot = p
                        }
                        if (!record && loop == null && from + played >= projectEnd + tail) {
                            main.post { onStats(Stats(position=projectEnd + tail)) }
                            break
                        }
                        if (sent - played >= size * 2) { Thread.sleep(2); continue }
                        val begin = System.nanoTime()
                        var n = size
                        val at = position(sent)
                        if (sent < lead) {
                            n = min(n.toLong(), lead - sent).toInt()
                            mix.fill(0f)
                            addClicks(mix, n, sent, initial.bpm, initial.beats)
                        } else {
                            if (loop != null) n = min(n.toLong(), loop.last + 1 - at).toInt()
                            renderer.update(p)
                            renderer.render(at, n, mix)
                            if (meters.size != renderer.peaks.size) meters = FloatArray(renderer.peaks.size)
                            for (i in meters.indices) meters[i] = max(meters[i], renderer.peaks[i])
                            if (options.profile!=0) for (i in 0 until 2*n) {
                                scope[scopeAt] = mix[i]
                                scopeAt = (scopeAt + 1) % scope.size
                            }
                            if (click) addClicks(mix, n, at, p.bpm, p.beats)
                        }
                        load = load * .92 + .08 * (System.nanoTime() - begin) * RATE / (n * 1e7)
                        var written = 0
                        while (written < n && !stopped.get()) {
                            val pending = Native.write(mix, n - written, written)
                            if (pending == 0) {
                                check(started && Native.error() == 0 && System.nanoTime() - begin < 3_000_000_000L)
                                Thread.sleep(1)
                            }
                            written += pending
                        }
                        sent += written
                        if (!started && sent >= size) {
                            check(Native.start() == 0) { "AAudio start" }
                            started = true
                        }
                    }
                    // Drain already captured frames once, even on a manual stop between blocks.
                    if (started && take != null) {
                        val remaining = Native.read(mono, BLOCK)
                        if (remaining > 0) take.append(mono, remaining)
                    }
                }
            } catch (e: Throwable) {
                failure = e.message ?: e.javaClass.simpleName
            } finally {
                runCatching { Native.close() }
                runCatching { take?.close() }.onFailure { failure = it.message }
                main.post {
                    audio.abandonAudioFocusRequest(focus)
                    done(failure ?: interruptReason)
                }
            }
        }, "Smoky I/O").start()
    }
}
