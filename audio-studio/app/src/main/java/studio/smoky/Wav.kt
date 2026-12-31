package studio.smoky

import java.io.BufferedOutputStream
import java.io.OutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CancellationException
import kotlin.math.*

/** Streaming windowed-sinc sample rate converter. Delay is removed at both boundaries. */
internal class Resampler(
    private val source: Int,
    private val target: Int,
    private val send: (FloatArray, Int) -> Unit,
) {
    private val radius = 16
    private val ring = FloatArray(radius * 4)
    private val buffer = FloatArray(BLOCK * 2)
    private var used = 0
    private var read = 0L
    private var written = 0L
    private val phases = 512
    private val kernels = if (source == target) emptyArray() else Array(phases) { p ->
        val cutoff = min(1.0, target.toDouble() / source)
        val kernel = FloatArray(radius * 2) { i ->
            val x = i - radius + 1 - p.toDouble() / phases
            val window = 0.5 + 0.5 * cos(PI * x / radius)
            (if (x == 0.0) cutoff else sin(PI * cutoff * x) * window / (PI * x)).toFloat()
        }
        val sum = kernel.sum()
        for (i in kernel.indices) kernel[i] /= sum
        kernel
    }

    fun feed(samples: FloatArray, frames: Int) {
        if (source == target) return send(samples, frames)
        for (i in 0 until frames) {
            val idx = (read.toInt() * 2) and (ring.size - 1)
            ring[idx] = samples[i * 2]
            ring[idx + 1] = samples[i * 2 + 1]
            read++
            while (written * source / target + radius < read) emit()
        }
    }

    private fun emit() {
        val pos = written * source
        val base = pos / target - radius + 1
        val kernel = kernels[((pos % target) * phases / target).toInt()]
        var left = 0f
        var right = 0f
        for (i in kernel.indices) {
            val frame = base + i
            if (frame < 0 || frame >= read) continue
            val idx = (frame.toInt() * 2) and (ring.size - 1)
            left += ring[idx] * kernel[i]
            right += ring[idx + 1] * kernel[i]
        }
        buffer[used * 2] = left
        buffer[used * 2 + 1] = right
        written++
        if (++used == BLOCK) {
            send(buffer, used)
            used = 0
        }
    }

    fun finish() {
        if (source == target) return
        val total = (read * target + source / 2) / source
        while (written < total) emit()
        if (used != 0) send(buffer, used)
    }
}

object Wav {
    /** Exports a stereo mix, leaving the document stream owned by its caller. Returns unclamped peak. */
    fun export(
        dir: File, p: Project, out: OutputStream, bits: Int = 16, rate: Int = RATE,
        start: Long = 0, end: Long = p.end, tail: Long = 0, progress: (Float) -> Boolean = { true },
    ): Float {
        require(bits == 16 || bits == 24 || bits == 32)
        val range = BounceRange(rate, start, end, tail)
        val stream = BufferedOutputStream(out, 65536)
        stream.write(header(range.frames, rate, bits))
        val bytes = ByteBuffer.allocate(BLOCK * 8).order(ByteOrder.LITTLE_ENDIAN)
        val peak = range.render(dir, p, progress) { data, n ->
            bytes.clear()
            for (i in 0 until n * 2) {
                val value = data[i]
                when (bits) {
                    16 -> bytes.putShort((value * 32768f).roundToInt().coerceIn(-32768, 32767).toShort())
                    24 -> {
                        val v = (value * 8388608f).roundToInt().coerceIn(-8388608, 8388607)
                        bytes.putShort(v.toShort())
                        bytes.put((v shr 16).toByte())
                    }
                    32 -> bytes.putFloat(value)
                }
            }
            stream.write(bytes.array(), 0, bytes.position())
        }
        stream.flush()
        return peak
    }

    internal fun header(frames: Long, rate: Int, bits: Int): ByteArray {
        val stride = bits / 4
        val size = Math.multiplyExact(frames, stride.toLong())
        val extra = if (bits == 32) 12 else 0
        val rf64 = size > 0xffffffffL - 36 - extra
        val header = ByteBuffer.allocate(44 + extra + if (rf64) 36 else 0).order(ByteOrder.LITTLE_ENDIAN)
        val riffSize = size + header.capacity() - 8
        header.apply {
            put((if (rf64) "RF64" else "RIFF").toByteArray())
            putInt(if (rf64) -1 else riffSize.toInt())
            put("WAVE".toByteArray())
            if (rf64) {
                put("ds64".toByteArray())
                putInt(28)
                putLong(riffSize)
                putLong(size)
                putLong(frames)
                putInt(0)
            }
            put("fmt ".toByteArray())
            putInt(16)
            putShort(if (bits == 32) 3 else 1)
            putShort(2)
            putInt(rate)
            putInt(rate * stride)
            putShort(stride.toShort())
            putShort(bits.toShort())
            if (bits == 32) {
                put("fact".toByteArray())
                putInt(4)
                putInt(if (frames > 0xffffffffL) -1 else frames.toInt())
            }
            put("data".toByteArray())
            putInt(if (rf64) -1 else size.toInt())
        }
        return header.array()
    }
}


/** Shared time range, selection tail and resampling semantics for all offline encoders. */
internal class BounceRange(private val rate: Int, private val start: Long, end: Long, tail: Long) {
    private val end = end
    private val length: Long
    val frames: Long
    init {
        require(rate in 8000..192000 && start >= 0 && end > start && tail >= 0)
        length = Math.addExact(end - start, tail)
        frames = Math.addExact(Math.multiplyExact(length, rate.toLong()), RATE / 2L) / RATE
    }

    fun render(
        dir: File, p: Project, progress: (Float) -> Boolean, send: (FloatArray, Int) -> Unit,
    ): Float {
        var peak = 0f
        val resampler = Resampler(RATE, rate) { data, n ->
            for (i in 0 until 2 * n) peak = max(peak, abs(data[i]))
            send(data, n)
        }
        val samples = FloatArray(BLOCK * 2)
        Renderer(dir, p).use { renderer ->
            var offset = 0L
            while (offset < length) {
                if (!progress(offset.toFloat() / length)) throw CancellationException()
                val remaining = end - start - offset
                // Keep processing delay/reverb after the selected range, excluding any later clips.
                if (remaining == 0L) renderer.update(p.copy(tracks = p.tracks.map { it.copy(clips = emptyList()) }))
                val n = min(BLOCK.toLong(), if (remaining > 0) remaining else length - offset).toInt()
                renderer.render(start + offset, n, samples)
                resampler.feed(samples, n)
                offset += n
            }
        }
        resampler.finish()
        progress(1f)
        return peak
    }
}
