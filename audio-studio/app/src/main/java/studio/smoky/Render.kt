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
    private var routing = Routing(p)
    private val ducks = mutableMapOf<String, Float>()
    private val keys = mutableMapOf<String, FloatArray>()
    private val buses = mutableMapOf<String, FloatArray>()
    private val indexes = mutableMapOf<String, ClipIndex>()
    private val sources = Sources(dir)
    private val inserts = mutableMapOf<String, Dsp>()
    private val clean = Fx()
    private val buffer = FloatArray(BLOCK * 2)
    private val input = FloatArray(BLOCK * 2)
    private val dry = FloatArray(BLOCK * 2)
    private val envelope = FloatArray(BLOCK)
    private val panValues = FloatArray(BLOCK)
    var peaks = FloatArray(p.tracks.size + 1)
        private set

    /** Skip completed slices when playing large edits or repeatedly seeking a long take. */
    private class ClipIndex(val original: List<Clip>) {
        val clips = original.sortedBy { it.start }
        private val latest = LongArray(clips.size)
        init {
            var end = 0L
            for (i in clips.indices) {
                end = max(end, clips[i].end)
                latest[i] = end
            }
        }
        fun first(start: Long): Int {
            var lo = 0
            var hi = latest.size
            while (lo < hi) {
                val mid = (lo + hi) ushr 1
                if (latest[mid] <= start) lo = mid + 1 else hi = mid
            }
            return lo
        }
    }

    /**
     * The signal path is always sources -> buses -> master. A sidechain is only a
     * control input from raw source audio, so even reciprocal ducking is acyclic.
     */
    private class Routing(p: Project) {
        val buses = p.tracks.filter { it.bus }.associateBy { it.id }
        val keys = (p.tracks + p.master).mapNotNull { it.sidechainId }.toSet()
        val trim = p.tracks.filter { !it.bus && it.id in keys }.associate { it.id to linear(it.trim) }
        val solo = p.tracks.any { it.solo }
    }

    init { configure() }

    private fun configure() {
        keys.keys.retainAll(routing.trim.keys)
        indexes.keys.retainAll(p.tracks.map { it.id }.toSet())
        buses.keys.retainAll(routing.buses.keys)
        for (t in p.tracks) {
            if (indexes[t.id]?.original !== t.clips) indexes[t.id] = ClipIndex(t.clips)
            if (t.bus) buses.getOrPut(t.id) { FloatArray(BLOCK * 2) }
            else if (t.id in routing.keys) keys.getOrPut(t.id) { FloatArray(BLOCK * 2) }
        }
    }

    fun update(p: Project) {
        if (p === this.p) return
        this.p = p
        routing = Routing(p)
        configure()
        if (peaks.size != p.tracks.size + 1) peaks = FloatArray(p.tracks.size + 1)
        val active = (p.tracks + p.master).filterNot { it.mute || it.fx.bypass || it.fx == clean }
            .mapTo(HashSet()) { it.id }
        ducks.keys.retainAll((p.tracks + p.master).map { it.id }.toSet())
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
            val t = p.tracks[i]
            if (t.bus) buses.getValue(t.id).fill(0f, 0, frames * 2)
            else keys[t.id]?.let { raw ->
                raw.fill(0f, 0, frames * 2)
                readClips(t, start, frames, raw)
            }
        }
        for (i in p.tracks.indices) {
            val t = p.tracks[i]
            if (t.bus || t.mute) continue
            val output = t.outputId?.let { routing.buses[it] }
            val send = t.sendId?.let { routing.buses[it] }
            val active = !routing.solo || t.solo
            val direct = active || output?.solo == true
            val aux = send != null && (active || send.solo)
            if (!direct && !aux) continue
            val raw = keys[t.id]
            if (raw != null) raw.copyInto(buffer, 0, 0, frames * 2)
            else {
                buffer.fill(0f, 0, frames * 2)
                readClips(t, start, frames, buffer)
            }
            peaks[i] = channel(t, buffer, start, frames)
            if (direct) {
                val dest = if (output == null) out else buses.getValue(output.id)
                for (k in 0 until frames * 2) dest[k] += buffer[k]
            }
            if (aux) {
                val dest = buses.getValue(send.id)
                val amount = linear(t.sendDb)
                for (k in 0 until frames * 2) dest[k] += buffer[k] * amount
            }
        }
        for (i in p.tracks.indices) {
            val t = p.tracks[i]
            if (!t.bus || t.mute) continue
            val samples = buses.getValue(t.id)
            if (!routing.solo || t.solo) readClips(t, start, frames, samples)
            peaks[i] = channel(t, samples, start, frames)
            for (k in 0 until frames * 2) out[k] += samples[k]
        }
        if (p.master.mute) out.fill(0f, 0, frames * 2)
        else peaks[p.tracks.size] = channel(p.master, out, start, frames)
    }

    private fun readClips(t: Track, start: Long, frames: Int, dest: FloatArray) {
        val index = indexes.getValue(t.id)
        for (k in index.first(start) until index.clips.size) {
            val clip = index.clips[k]
            if (clip.start >= start + frames) break
            val a = max(start, clip.start)
            val b = min(start + frames, clip.end)
            if (b <= a) continue
            mixClip(clip, a - clip.start, (b - a).toInt(), (a - start).toInt(), dest)
        }
    }

    private fun mixClip(c: Clip, from: Long, n: Int, dest: Int, samples: FloatArray) {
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
            val left = input[j]
            val right = input[j + 1]
            when (c.channel) {
                1, 2, 3 -> {
                    val mono = when (c.channel) {
                        1 -> left
                        2 -> right
                        else -> (left + right) * .5f
                    }
                    samples[d] += mono * amp
                    samples[d + 1] += mono * amp
                }
                4 -> {
                    samples[d] += right * amp
                    samples[d + 1] += left * amp
                }
                else -> {
                    samples[d] += left * amp
                    samples[d + 1] += right * amp
                }
            }
        }
    }

    /** Absolute-frame interpolation keeps automation independent of I/O block boundaries. */
    private fun curve(points:List<Keyframe>, start:Long, n:Int, out:FloatArray) {
        var right=points.binarySearchBy(start) { it.frame }.let { if (it<0) -it-1 else it+1 }
        for (i in 0 until n) {
            val at=start+i
            while(right<points.size && at>=points[right].frame) right++
            val a=points[max(0,right-1)]
            val b=points[min(points.lastIndex,right)]
            out[i]=if(a.frame==b.frame) a.value else a.value+(b.value-a.value)*(at-a.frame)/(b.frame-a.frame)
        }
    }

    private fun channel(t: Track, samples: FloatArray, start: Long, frames: Int): Float {
        if (t.trim != 0f) {
            val g = linear(t.trim)
            for (i in 0 until frames * 2) samples[i] *= g
        }
        if (!t.fx.bypass && t.fx != clean) {
            if (t.wetCurve.isNotEmpty()) samples.copyInto(dry,0,0,frames*2)
            inserts.getOrPut(t.id) { Dsp(RATE) }.process(samples, frames, t.fx)
            if (t.wetCurve.isNotEmpty()) {
                curve(t.wetCurve,start,frames,envelope)
                for (j in 0 until frames*2) samples[j]=dry[j]+envelope[j/2].coerceIn(0f,1f)*(samples[j]-dry[j])
            }
        }
        val key = t.sidechainId?.let { keys[it] }
        if (key != null && t.duck > 0) {
            var envelope = ducks[t.id] ?: 0f
            val amount = 1f - linear(-t.duck)
            val trim = routing.trim[t.sidechainId] ?: 1f
            for (i in 0 until frames) {
                val detector = max(abs(key[i * 2]), abs(key[i * 2 + 1])) * trim
                val target = ((detector - .01f) * 4f).coerceIn(0f, 1f)
                // Approximately 4 ms attack, 160 ms release at 48 kHz.
                envelope += (target - envelope) * if (target > envelope) .0052f else .00013f
                val gain = 1f - envelope * amount
                samples[2 * i] *= gain
                samples[2 * i + 1] *= gain
            }
            ducks[t.id] = envelope
        }
        val pan = t.pan.coerceIn(-1f, 1f)
        if (t.panCurve.isNotEmpty()) curve(t.panCurve,start,frames,panValues)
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
            val balance = if (t.panCurve.isEmpty()) pan else (pan + panValues[i]).coerceIn(-1f, 1f)
            val left = 1f-max(0f,balance)
            val right = 1f+min(0f,balance)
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
