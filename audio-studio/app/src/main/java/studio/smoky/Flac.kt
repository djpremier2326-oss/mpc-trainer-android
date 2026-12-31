package studio.smoky

import java.io.DataOutputStream
import java.io.File
import java.io.OutputStream
import kotlin.math.min
import kotlin.math.roundToInt

/** Native FLAC stream (RFC 9639), fixed predictor + Rice coding, no codec or network dependency. */
object Flac {
    fun export(
        dir: File, p: Project, out: OutputStream, bits: Int = 16, rate: Int = RATE,
        start: Long = 0, end: Long = p.end, tail: Long = 0, progress: (Float) -> Boolean = { true },
    ): Float {
        require(bits == 16 || bits == 24)
        val range = BounceRange(rate, start, end, tail)
        val encoder = Encoder(DataOutputStream(out.buffered()), bits, rate)
        encoder.header(range.frames)
        val peak = range.render(dir, p, progress, encoder::feed)
        encoder.finish()
        return peak
    }

    private val crcTable = IntArray(256) {
        var x = it shl 8
        repeat(8) { x = (x shl 1) xor if (x and 0x8000 != 0) 0x8005 else 0 }
        x and 65535
    }

    private class Encoder(private val stream: DataOutputStream, val bits: Int, val rate: Int) {
        private val pcm = arrayOf(IntArray(BLOCK), IntArray(BLOCK))
        private val residual = IntArray(BLOCK)
        private val packet = ByteArray(BLOCK * 6 + 64)
        private var used = 0
        private var index = 0
        private var pos = 0
        private var pending = 0
        private var nbits = 0

        fun header(frames: Long) {
            stream.writeBytes("fLaC")
            stream.writeInt(0x80000022.toInt()) // Last metadata block, STREAMINFO, 34 bytes
            stream.writeShort(BLOCK)
            stream.writeShort(BLOCK)
            stream.write(ByteArray(6)) // Encoded frame sizes unknown
            val count = if (frames < 1L shl 36) frames else 0L
            stream.writeLong((rate.toLong() shl 44) or (1L shl 41) or ((bits - 1L) shl 36) or count)
            stream.write(ByteArray(16)) // Optional MD5 omitted on non-seekable SAF streams
        }

        fun feed(data: FloatArray, frames: Int) {
            val scale = 1 shl (bits - 1)
            for (i in 0 until frames) {
                for (ch in 0..1) {
                    pcm[ch][used] = (data[2 * i + ch] * scale).roundToInt().coerceIn(-scale, scale - 1)
                }
                if (++used == BLOCK) flushFrame()
            }
        }

        fun finish() {
            if (used > 0) flushFrame()
            stream.flush()
        }

        private fun byte(v: Int) { packet[pos++] = v.toByte() }

        private fun write(value: Int, count: Int) {
            if (count == 0) return
            pending = (pending shl count) or (value and ((1 shl count) - 1))
            nbits += count
            while (nbits >= 8) {
                nbits -= 8
                byte(pending ushr nbits)
            }
        }

        private fun writeFrameIndex() {
            if (index < 128) return byte(index)
            val length = when {
                index < 2048 -> 2
                index < 65536 -> 3
                index < 1 shl 21 -> 4
                index < 1 shl 26 -> 5
                else -> 6
            }
            byte((0xff shl (8 - length)) or (index ushr (6 * (length - 1))))
            for (k in length - 2 downTo 0) byte(0x80 or ((index ushr (6 * k)) and 63))
        }

        private fun flushFrame() {
            pos = 0
            byte(0xff)
            byte(0xf8)
            byte(0x70 or when (rate) { 44100 -> 9; 48000 -> 10; else -> 0 })
            byte(if (bits == 16) 0x18 else 0x1c)
            writeFrameIndex()
            byte((used - 1) ushr 8)
            byte(used - 1)
            var crc = 0
            for (i in 0 until pos) {
                crc = crc xor packet[i].toInt()
                repeat(8) { crc = (crc shl 1) xor if (crc and 0x80 != 0) 7 else 0 }
            }
            byte(crc)
            channel(pcm[0])
            channel(pcm[1])
            if (nbits > 0) write(0, 8 - nbits)
            crc = 0
            for (i in 0 until pos) {
                val k = ((crc ushr 8) xor packet[i].toInt()) and 255
                crc = ((crc shl 8) and 65535) xor crcTable[k]
            }
            byte(crc ushr 8)
            byte(crc)
            stream.write(packet, 0, pos)
            index++
            used = 0
        }

        private fun channel(data: IntArray) {
            var constant = true
            for (i in 1 until used) if (data[i] != data[0]) { constant = false; break }
            if (constant) {
                write(0, 8)
                write(data[0], bits)
                return
            }
            // Second differences work well for tonal signals. First differences save
            // warm-up overhead on very short frames. Use verbatim if compression loses.
            val order = min(used - 1, 2)
            var sum = 0L
            for (i in order until used) {
                val prediction = if (order == 2) 2 * data[i - 1] - data[i - 2] else data[i - 1]
                val delta = data[i] - prediction
                residual[i] = (delta shl 1) xor (delta shr 31)
                sum += residual[i]
            }
            val mean = (sum / (used - order)).toInt()
            val rice = (31 - Integer.numberOfLeadingZeros(mean)).coerceIn(0, 14)
            var cost = 10L + bits * order + (rice + 1) * (used - order)
            for (i in order until used) cost += residual[i] ushr rice
            if (cost >= bits * used) {
                write(2, 8)
                for (i in 0 until used) write(data[i], bits)
                return
            }
            write((8 + order) shl 1, 8)
            for (i in 0 until order) write(data[i], bits)
            write(0, 6) // 4-bit Rice parameter, one partition
            write(rice, 4)
            for (i in order until used) {
                val v = residual[i]
                var zeroes = v ushr rice
                while (zeroes >= 24) { write(0, 24); zeroes -= 24 }
                write(1, zeroes + 1)
                write(v, rice)
            }
        }
    }
}
