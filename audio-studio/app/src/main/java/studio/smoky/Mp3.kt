package studio.smoky

import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaCodecList
import android.media.MediaFormat
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.nio.ByteOrder
import kotlin.math.min
import kotlin.math.roundToInt

/** Optional platform MPEG-1 Layer III encoder. Most Android devices ship only a decoder. */
object Mp3 {
    private fun format(rate: Int, kbps: Int) =
        MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_MPEG, rate, 2).apply {
            setInteger(MediaFormat.KEY_BIT_RATE, kbps * 1000)
            setInteger(MediaFormat.KEY_PCM_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
        }

    private fun find(format: MediaFormat) =
        MediaCodecList(MediaCodecList.REGULAR_CODECS).findEncoderForFormat(format)

    fun available(rate: Int = RATE, kbps: Int = 192): Boolean =
        runCatching { find(format(rate, kbps)) != null }.getOrDefault(false)

    fun export(
        dir: File, p: Project, out: OutputStream, kbps: Int = 192, rate: Int = RATE,
        start: Long = 0, end: Long = p.end, tail: Long = 0, progress: (Float) -> Boolean = { true },
    ): Float {
        val range = BounceRange(rate, start, end, tail)
        val format = format(rate, kbps)
        val name = find(format) ?: throw IOException("MP3 encoder unavailable")
        val codec = MediaCodec.createByCodecName(name)
        try {
            codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            codec.start()
            val sink = Encoder(codec, rate, out.buffered())
            val peak = range.render(dir, p, progress, sink::feed)
            sink.finish()
            return peak
        } finally {
            codec.release()
        }
    }

    private class Encoder(val codec: MediaCodec, val rate: Int, val out: OutputStream) {
        private val info = MediaCodec.BufferInfo()
        private val buffer = ByteArray(16384)
        private var position = 0L
        private var last = System.nanoTime()
        private var written = 0L

        private fun consume(wait: Long): Boolean {
            val slot = codec.dequeueOutputBuffer(info, wait)
            if (slot < 0) {
                if (System.nanoTime() - last > 15_000_000_000L) throw IOException("MP3 encoder timeout")
                return false
            }
            try {
                if (info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                    val packet = requireNotNull(codec.getOutputBuffer(slot))
                    packet.position(info.offset)
                    packet.limit(info.offset + info.size)
                    while (packet.hasRemaining()) {
                        val n = min(packet.remaining(), buffer.size)
                        packet.get(buffer, 0, n)
                        out.write(buffer, 0, n)
                        written += n
                    }
                }
            } finally {
                codec.releaseOutputBuffer(slot, false)
            }
            last = System.nanoTime()
            return info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
        }

        private fun nextSlot(): Int {
            while (true) {
                val slot = codec.dequeueInputBuffer(5000)
                if (slot >= 0) return slot
                if (consume(5000)) throw IOException("MP3 encoder stopped")
            }
        }

        fun feed(data: FloatArray, frames: Int) {
            var offset = 0
            while (offset < frames) {
                val slot = nextSlot()
                val pcm = requireNotNull(codec.getInputBuffer(slot)).order(ByteOrder.nativeOrder())
                val n = min(frames - offset, pcm.remaining() / 4)
                check(n > 0)
                for (i in offset * 2 until (offset + n) * 2) {
                    pcm.putShort((data[i] * 32768f).roundToInt().coerceIn(-32768, 32767).toShort())
                }
                codec.queueInputBuffer(slot, 0, n * 4, position * 1_000_000L / rate, 0)
                offset += n
                position += n
                last = System.nanoTime()
                if (consume(0)) throw IOException("MP3 encoder stopped")
            }
        }

        fun finish() {
            codec.queueInputBuffer(nextSlot(), 0, 0, position * 1_000_000L / rate, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
            last = System.nanoTime()
            while (!consume(10000)) continue
            check(written > 0) { "Empty MP3" }
            out.flush()
        }
    }
}
