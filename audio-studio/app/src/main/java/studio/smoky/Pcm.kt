package studio.smoky

import java.io.*
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.*

const val PEAK_FRAMES = 256

/** One absolute maximum per window. Raw source bytes are never held in memory as a whole. */
object Peaks {
    fun read(dir: File, id: String): FloatArray {
        val source = sourceFile(dir, id)
        require(source.isFile && source.length() % 8 == 0L)
        val frames = source.length() / 8
        val size = Math.toIntExact((frames + PEAK_FRAMES - 1) / PEAK_FRAMES)
        val cache = File(dir, "$id.peaks")
        val peaks = FloatArray(size)
        if (cache.isFile && cache.length() == 4L * size) {
            DataInputStream(cache.inputStream().buffered()).use { input ->
                for (i in peaks.indices) peaks[i] = input.readFloat()
            }
            return peaks
        }
        Sources(dir).use { pool ->
            val samples = FloatArray(BLOCK * 2)
            var cursor = 0L
            while (cursor < frames) {
                val n = min(BLOCK.toLong(), frames - cursor).toInt()
                pool.read(id, cursor, n, samples)
                for (i in 0 until n * 2) {
                    val k = ((cursor + i / 2) / PEAK_FRAMES).toInt()
                    peaks[k] = max(peaks[k], abs(samples[i]))
                }
                cursor += n
            }
        }
        try {
            cache.atomicWrite { stream ->
                val out = DataOutputStream(stream.buffered())
                for (peak in peaks) out.writeFloat(peak)
                out.flush()
            }
        } catch (_: IOException) {
            // A missing disk cache is recoverable. Preserve the in-memory envelope.
        }
        return peaks
    }
}

internal class PcmWriter(private val output: OutputStream) {
    private val bytes = ByteBuffer.allocate(BLOCK * 8).order(ByteOrder.LITTLE_ENDIAN)
    var length = 0L
        private set

    fun write(data: FloatArray, frames: Int) {
        bytes.clear()
        for (i in 0 until frames * 2) bytes.putFloat(data[i])
        output.write(bytes.array(), 0, bytes.position())
        length += frames
    }
}

/** Decode uncompressed integer or float samples from containers or Android's MediaCodec. */
internal class Decoder(
    rate: Int, private val channels: Int, private val bits: Int, private val floating: Boolean,
    private val unsigned8: Boolean, writer: PcmWriter,
) {
    init {
        require(rate in 1000..768000 && channels in 1..2)
        require(if (floating) bits == 32 || bits == 64 else bits in intArrayOf(8, 16, 24, 32))
    }
    private val converter = Resampler(rate, RATE, writer::write)
    private val samples = FloatArray(BLOCK * 2)

    fun decode(raw: ByteBuffer) {
        val bytes = channels * (bits / 8)
        require(raw.remaining() % bytes == 0)
        while (raw.hasRemaining()) {
            val n = min(BLOCK, raw.remaining() / bytes)
            for (i in 0 until n) {
                val l = sample(raw)
                samples[i * 2] = l
                samples[i * 2 + 1] = if (channels == 1) l else sample(raw)
            }
            converter.feed(samples, n)
        }
    }

    private fun sample(raw: ByteBuffer): Float {
        if (floating) {
            val f = if (bits == 32) raw.float else raw.double.toFloat()
            return if (f.isFinite()) f.coerceIn(-16f, 16f) else 0f
        }
        return when (bits) {
            8 -> if (unsigned8) ((raw.get().toInt() and 255) - 128) / 128f else raw.get() / 128f
            16 -> raw.short / 32768f
            24 -> {
                val v = if (raw.order() == ByteOrder.LITTLE_ENDIAN)
                    (raw.short.toInt() and 65535) or (raw.get().toInt() shl 16)
                else (raw.short.toInt() shl 8) or (raw.get().toInt() and 255)
                v / 8388608f
            }
            else -> raw.int / 2147483648f
        }
    }

    fun finish() = converter.finish()
}

/** WAV/RF64 and AIFF are decoded directly, preserving PCM24 and float precision. */
internal object Pcm {
    private fun RandomAccessFile.tag() = String(ByteArray(4).also { readFully(it) }, Charsets.US_ASCII)
    private fun RandomAccessFile.u32(big: Boolean) =
        (if (big) readInt() else Integer.reverseBytes(readInt())).toLong() and 0xffffffffL
    private fun RandomAccessFile.u16(big: Boolean) =
        if (big) readUnsignedShort() else java.lang.Short.reverseBytes(readShort()).toInt() and 65535

    fun decode(file: File, writer: PcmWriter): Boolean = RandomAccessFile(file, "r").use { input ->
        with(input) {
            if (length() < 12) return false
            val form = tag()
            val big = form == "FORM"
            if (!big && form != "RIFF" && form != "RF64") return false
            skipBytes(4)
            val kind = tag()
            if (if (big) kind != "AIFF" && kind != "AIFC" else kind != "WAVE") return false
            var start = 0L
            var size = 0L
            var extendedSize = 0L
            var channels = 0
            var rate = 0
            var bits = 0
            var floating = false
            var order = if (big) ByteOrder.BIG_ENDIAN else ByteOrder.LITTLE_ENDIAN
            while (filePointer + 8 <= length()) {
                val chunk = tag()
                var n = u32(big)
                // Non-seekable WAV writers may leave the data size unknown. RF64 instead
                // stores its exact byte count in the preceding ds64 block.
                if (chunk == "data" && n == 0xffffffffL) {
                    n = if (form == "RF64") extendedSize else length() - filePointer
                }
                require(n >= 0 && n <= length() - filePointer) { "Truncated $chunk" }
                val next = filePointer + n + n % 2
                when (chunk) {
                    "ds64" -> {
                        require(n >= 28)
                        skipBytes(8)
                        extendedSize = java.lang.Long.reverseBytes(readLong())
                    }
                    "fmt " -> {
                        require(!big && n >= 16)
                        var codec = u16(false)
                        channels = u16(false)
                        rate = u32(false).toInt()
                        skipBytes(4)
                        val blockAlign = u16(false)
                        bits = u16(false)
                        if (codec == 65534 && n >= 40) {
                            skipBytes(8)
                            codec = u16(false)
                        }
                        if (codec != 1 && codec != 3) return false
                        require(channels in 1..2 && blockAlign % channels == 0)
                        val packedBits = blockAlign / channels * 8
                        require(bits > 0 && bits <= packedBits)
                        // PCM with fewer valid bits is left-justified in each sample container.
                        if (codec == 1) bits = packedBits else require(bits == packedBits)
                        floating = codec == 3
                    }
                    "COMM" -> {
                        require(big && n >= 18)
                        channels = readUnsignedShort()
                        skipBytes(4)
                        bits = readUnsignedShort()
                        val exponent = readUnsignedShort() - 16383
                        val mantissa = u32(true) + u32(true) / 4294967296.0
                        rate = Math.scalb(mantissa, exponent - 31).roundToInt()
                        if (kind == "AIFC") {
                            require(n >= 22)
                            when (tag()) {
                                "sowt" -> order = ByteOrder.LITTLE_ENDIAN
                                "NONE", "twos" -> Unit
                                "fl32", "fl64", "FL32", "FL64" -> floating = true
                                else -> return false
                            }
                        }
                    }
                    "data" -> {
                        require(!big)
                        start = filePointer
                        size = n
                    }
                    "SSND" -> {
                        require(big && n >= 8)
                        val offset = u32(true)
                        skipBytes(4)
                        start = filePointer + offset
                        size = n - 8 - offset
                    }
                }
                if (start > 0 && channels != 0) break
                seek(next)
            }
            require(size > 0 && channels != 0)
            val decoder = Decoder(rate, channels, bits, floating, !big, writer)
            val bytes = ByteArray(BLOCK * channels * (bits / 8))
            val raw = ByteBuffer.wrap(bytes).order(order)
            seek(start)
            while (size > 0) {
                val n = min(bytes.size.toLong(), size).toInt()
                readFully(bytes, 0, n)
                raw.clear()
                raw.limit(n)
                decoder.decode(raw)
                size -= n
            }
            decoder.finish()
            true
        }
    }
}
