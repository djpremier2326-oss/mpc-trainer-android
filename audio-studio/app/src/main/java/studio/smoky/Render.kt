package studio.smoky

import java.io.Closeable
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.*

internal const val BLOCK = 2048
internal fun linear(db: Float) = if (db <= -90f) 0f else 10.0.pow(db.coerceAtMost(60f) / 20.0).toFloat()

/** Bounded file descriptor pool. Only used from the render worker, never an audio callback. */
internal class Sources(private val dir: File) : Closeable {
    private val handles = object : LinkedHashMap<String, RandomAccessFile>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, RandomAccessFile>): Boolean {
            if (size <= 32) return false
            eldest.value.close()
            return true
        }
    }
    private val bytes = ByteArray(BLOCK * 8)
    private val floats = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()

    fun read(id: String, frame: Long, count: Int, out: FloatArray) {
        val file = handles.getOrPut(id) { RandomAccessFile(sourceFile(dir, id), "r") }
        val pos = frame * 8
        if (file.filePointer != pos) file.seek(pos)
        file.readFully(bytes, 0, count * 8)
        floats.position(0)
        floats.get(out, 0, count * 2)
    }

    override fun close() {
        handles.values.forEach { it.close() }
        handles.clear()
    }
}

/**
 * Shared offline/streaming mixer. One instance per pass, confined to its worker.
 * All ranges are expressed in frames. The bounds of adjoining clips never overlap.
 */
class Renderer(dir: File, project: Project) : Closeable {
    private var p = project
    private var solo = p.tracks.any { it.solo }
    private val sources = Sources(dir)
    private val inserts = mutableMapOf<String, Dsp>()
    private val clean = Fx()
    private val buffer = FloatArray(BLOCK * 2)
    private val input = FloatArray(BLOCK * 2)
    var peaks = FloatArray(p.tracks.size + 1)
        private set

    fun update(p: Project) {
        if (p === this.p) return
        this.p = p
        solo = p.tracks.any { it.solo }
        if (peaks.size != p.tracks.size + 1) peaks = FloatArray(p.tracks.size + 1)
        val active = p.tracks.mapTo(HashSet()) { it.id } + p.master.id
        val iter = inserts.iterator()
        while (iter.hasNext()) {
            val (key, dsp) = iter.next()
            if (key !in active) {
                dsp.close()
                iter.remove()
            }
        }
    }

    fun render(start: Long, frames: Int, out: FloatArray) {
        require(frames in 0..BLOCK && out.size >= frames * 2)
        out.fill(0f, 0, frames * 2)
        peaks.fill(0f)
        if (frames == 0) return
        for (i in p.tracks.indices) {
            val track = p.tracks[i]
            if (track.mute || solo && !track.solo) continue
            buffer.fill(0f, 0, frames * 2)
            for (k in track.clips.indices) {
                val clip = track.clips[k]
                val a = max(start, clip.start)
                val b = min(start + frames, clip.end)
                if (b <= a) continue
                mixClip(clip, a - clip.start, (b - a).toInt(), (a - start).toInt())
            }
            peaks[i] = channel(track, buffer, start, frames)
            for (k in 0 until frames * 2) out[k] += buffer[k]
        }
        if (p.master.mute) out.fill(0f, 0, frames * 2)
        else peaks[p.tracks.size] = channel(p.master, out, start, frames)
    }

    private fun mixClip(c: Clip, from: Long, n: Int, dest: Int) {
        val src = if (c.reverse) c.length - from - n else from
        sources.read(c.source, c.offset + src, n, input)
        val gain = linear(c.gain)
        for (i in 0 until n) {
            val local = from + i
            var amp = gain
            if (local + c.inSkip < c.fadeIn) amp *= (local + c.inSkip).toFloat() / c.fadeIn
            val remaining = c.length - local - 1 + c.outSkip
            if (remaining < c.fadeOut) amp *= remaining.toFloat() / c.fadeOut
            val j = (if (c.reverse) n - i - 1 else i) * 2
            val d = (dest + i) * 2
            buffer[d] += input[j] * amp
            buffer[d + 1] += input[j + 1] * amp
        }
    }

    private fun channel(t: Track, samples: FloatArray, start: Long, frames: Int): Float {
        if (t.trim != 0f) {
            val g = linear(t.trim)
            for (i in 0 until frames * 2) samples[i] *= g
        }
        if (!t.fx.bypass && t.fx != clean) {
            inserts.getOrPut(t.id) { Dsp(RATE) }.process(samples, frames, t.fx)
        }
        val pan = t.pan.coerceIn(-1f, 1f)
        val left = (1f - max(0f, pan))
        val right = (1f + min(0f, pan))
        val fader = linear(t.volume)
        var peak = 0f
        var gain = fader
        var step = 1f
        val points = t.automation
        var node = points.binarySearchBy(start) { it.frame }.let { if (it < 0) -it - 1 else it + 1 }
        for (i in 0 until frames) {
            val frame = start + i
            if (points.isNotEmpty() && (i == 0 || node < points.size && frame >= points[node].frame)) {
                while (node < points.size && frame >= points[node].frame) node++
                val a = points[max(0, node - 1)]
                val b = points[min(node, points.lastIndex)]
                val slope = (b.db - a.db) / max(1L, b.frame - a.frame)
                gain = fader * linear(a.db + (frame - a.frame) * slope)
                step = linear(slope)
            }
            val l = samples[i * 2] * left * gain
            val r = samples[i * 2 + 1] * right * gain
            samples[i * 2] = l
            samples[i * 2 + 1] = r
            peak = max(peak, max(abs(l), abs(r)))
            gain *= step
        }
        return peak
    }

    override fun close() {
        sources.close()
        inserts.values.forEach { it.close() }
        inserts.clear()
    }
}
