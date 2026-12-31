package studio.smoky

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.provider.OpenableColumns
import java.io.File
import java.io.IOException
import java.nio.ByteOrder

/** SAF import copies the original before decoding, so playback never relies on a URI grant. */
object Media {
    fun import(context: Context, uri: Uri, dir: File): Clip {
        val content = context.contentResolver
        val name = runCatching {
            content.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                if (it.moveToFirst()) it.getString(0) else null
            }
        }.getOrNull()?.substringBeforeLast('.') ?: "Audio"
        val id = uid()
        val original = File(dir, "$id.original")
        val audio = sourceFile(dir, id)
        try {
            original.atomicWrite { out ->
                val stream = content.openInputStream(uri) ?: throw IOException("Cannot read document")
                stream.use { it.copyTo(out, 65536) }
            }
            var frames = 0L
            audio.atomicWrite { raw ->
                val stream = raw.buffered(65536)
                val writer = PcmWriter(stream)
                if (!Pcm.decode(original, writer)) decodeAndroid(original, writer)
                stream.flush()
                frames = writer.length
                require(frames > 0) { "Empty audio" }
            }
            return Clip(source = id, name = name, length = frames)
        } catch (e: Exception) {
            original.delete()
            audio.delete()
            throw e
        }
    }

    private fun decodeAndroid(file: File, writer: PcmWriter) {
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(file.absolutePath)
            val index = (0 until extractor.trackCount).firstOrNull {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            } ?: throw IOException("Unknown audio format")
            extractor.selectTrack(index)
            val format = extractor.getTrackFormat(index)
            val mime = requireNotNull(format.getString(MediaFormat.KEY_MIME))
            val codec = MediaCodec.createDecoderByType(mime)
            try {
                codec.configure(format, null, null, 0)
                codec.start()
                drain(extractor, codec, writer)
            } finally {
                codec.release()
            }
        } finally {
            extractor.release()
        }
    }

    private fun drain(extractor: MediaExtractor, codec: MediaCodec, writer: PcmWriter) {
        val info = MediaCodec.BufferInfo()
        var decoder: Decoder? = null
        var eof = false
        var lastActivity = System.nanoTime()
        while (true) {
            if (!eof) {
                val slot = codec.dequeueInputBuffer(5000)
                if (slot >= 0) {
                    val data = requireNotNull(codec.getInputBuffer(slot))
                    val n = extractor.readSampleData(data, 0)
                    if (n < 0) {
                        codec.queueInputBuffer(slot, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        eof = true
                    } else {
                        codec.queueInputBuffer(slot, 0, n, extractor.sampleTime, 0)
                        extractor.advance()
                    }
                    lastActivity = System.nanoTime()
                }
            }
            val slot = codec.dequeueOutputBuffer(info, 5000)
            if (slot >= 0) {
                try {
                    if (info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                        if (decoder == null) decoder = outputDecoder(codec.outputFormat, writer)
                        val pcm = requireNotNull(codec.getOutputBuffer(slot)).order(ByteOrder.nativeOrder())
                        pcm.position(info.offset)
                        pcm.limit(info.offset + info.size)
                        decoder.decode(pcm)
                    }
                } finally {
                    codec.releaseOutputBuffer(slot, false)
                }
                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                lastActivity = System.nanoTime()
            } else if (slot == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                decoder?.finish()
                decoder = outputDecoder(codec.outputFormat, writer)
            }
            if (System.nanoTime() - lastActivity > 30_000_000_000L) throw IOException("Audio decoder timeout")
        }
        decoder?.finish()
    }

    private fun outputDecoder(format: MediaFormat, writer: PcmWriter): Decoder {
        val encoding = format.getInteger(MediaFormat.KEY_PCM_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
        val bits = when (encoding) {
            AudioFormat.ENCODING_PCM_8BIT -> 8
            AudioFormat.ENCODING_PCM_16BIT -> 16
            AudioFormat.ENCODING_PCM_24BIT_PACKED -> 24
            AudioFormat.ENCODING_PCM_FLOAT, AudioFormat.ENCODING_PCM_32BIT -> 32
            else -> throw IOException("Unknown PCM encoding $encoding")
        }
        return Decoder(
            format.getInteger(MediaFormat.KEY_SAMPLE_RATE), format.getInteger(MediaFormat.KEY_CHANNEL_COUNT),
            bits, encoding == AudioFormat.ENCODING_PCM_FLOAT, true, writer,
        )
    }
}
