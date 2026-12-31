package studio.smoky

import java.io.*
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CancellationException
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.math.*
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class MediaTest {
    @get:Rule val folder = TemporaryFolder()
    private val dir get() = folder.root
    private val dry = Track(name = "Master")

    private fun clip(n: Int, sample: (Int) -> Float): Clip {
        val c = Clip(length = n.toLong())
        sourceFile(dir, c.source).outputStream().use { out ->
            val w = PcmWriter(out)
            var cursor = 0
            while (cursor < n) {
                val count = min(n - cursor, BLOCK)
                w.write(FloatArray(count * 2) { sample(cursor + it / 2) }, count)
                cursor += count
            }
        }
        return c
    }

    private fun project(vararg clips: Clip) = Project(tracks = listOf(Track(clips = clips.toList())), master = dry)
    private fun render(p: Project, block: Int = 191, root: File = dir): FloatArray {
        val out = FloatArray(p.end.toInt() * 2)
        val buffer = FloatArray(block * 2)
        Renderer(root, p).use { r ->
            var start = 0
            while (start < p.end) {
                val n = min(p.end.toInt() - start, block)
                r.render(start.toLong(), n, buffer)
                buffer.copyInto(out, 2 * start, 0, 2 * n)
                start += n
            }
        }
        return out
    }

    @Test fun splitAcrossBlockUndoAndMoveImpulse() {
        val c = clip(9001) { if (it == BLOCK) .75f else 0f }
        val original = sourceFile(dir, c.source).readBytes()
        val h = History(project(c))
        val split = c.split(BLOCK.toLong())
        val baseline = render(h.project)
        assertArrayEquals(baseline, render(h.apply(project(*split.toTypedArray())), BLOCK), 0f)
        val moved = h.apply(h.project.editClip(split.last().id) { it.copy(start = it.start + 1) })
        assertEquals(.75f, render(moved)[(BLOCK + 1) * 2], 0f)
        assertEquals(2, render(moved).count { it != 0f })
        assertArrayEquals(baseline, render(h.undo()), 0f)
        assertTrue(h.canRedo)
        assertEquals(moved, h.redo())
        assertArrayEquals(original, sourceFile(dir, c.source).readBytes())
    }

    @Test fun fadesReverseTrimAndCrossfade() {
        val c = clip(500) { it.toFloat() / 500 }.copy(reverse = true, fadeIn = 250, fadeOut = 260)
        val plain = render(project(c), 53)
        val parts = c.split(245)
        assertArrayEquals(plain, render(project(*parts.toTypedArray())), 0f)
        val trimmed = c.copy(fadeIn = 0, fadeOut = 0).trim(100, 440)
        assertEquals(60L, trimmed.offset)
        assertEquals(.798f, render(project(trimmed))[200], .0001f)
        val a = clip(500) { 1f }
        val t = Track(clips = listOf(a, a.copy(start = 300, id = uid()))).crossfade(a.id)
        assertEquals(200L, t.clips[0].fadeOut)
        assertEquals(200L, t.clips[1].fadeIn)
        assertTrue(render(project().copy(tracks = listOf(t))).all { it in .994f..1f })
    }

    @Test fun soloPanMuteAutomationAndSilence() {
        val a = Track(clips = listOf(clip(99) { .25f }), pan = -1f)
        val b = Track(clips = listOf(clip(99) { .5f }), pan = 1f)
        val p = project().copy(tracks = listOf(a, b))
        val buf = FloatArray(198)
        Renderer(dir, p).use { r ->
            r.render(0, 99, buf)
            assertArrayEquals(floatArrayOf(.25f, .5f, .5f), r.peaks, 0f)
            assertArrayEquals(floatArrayOf(.25f, .5f), buf.copyOf(2), 0f)
            r.update(p.editTrack(b.id) { it.copy(solo = true) })
            r.render(0, 99, buf)
            assertArrayEquals(floatArrayOf(0f, .5f), buf.copyOf(2), 0f)
            r.update(p.editTrack(a.id) { it.copy(mute = true) })
            r.render(0, 99, buf)
            assertEquals(0f, buf[0], 0f)
            r.render(99, 99, buf)
            assertTrue(buf.all { it == 0f })
            r.update(p.editTrack(a.id) { it.copy(automation = listOf(Point(0, -20f), Point(98, 0f))) })
            r.render(0, 99, buf)
            assertEquals(.025f, buf[0], .0001f)
            assertEquals(.25f, buf[196], .0001f)
        }
    }

    @Test fun busAndReturnSoloMissingTargetAndReopen() {
        val c = clip(2490) { .5f }
        val group = Track(bus = true, pan = -1f)
        val aux = Track(bus = true, pan = 1f)
        val input = Track(clips = listOf(c), outputId = group.id, sendId = aux.id, sendDb = -20f)
        val p = project().copy(tracks = listOf(group, input, aux))
        val mixed = render(p)
        assertArrayEquals(floatArrayOf(.5f, .05f), mixed.copyOf(2), .00001f)
        val solo = render(p.editTrack(aux.id) { it.copy(solo = true) })
        assertArrayEquals(floatArrayOf(0f, .05f), solo.copyOf(2), .00001f)
        val missing = render(p.copy(tracks = listOf(input)))
        assertArrayEquals(floatArrayOf(.5f, .5f), missing.copyOf(2), .00001f)
        val files = Projects(File(dir, "routing"))
        sourceFile(dir, c.source).copyTo(sourceFile(files.dir(p), c.source))
        files.save(p)
        val after = files.load(p.id)
        assertEquals(p, after)
        assertArrayEquals(mixed, render(after, BLOCK, files.dir(after)), 0f)
    }

    @Test fun sidechainAttackReleaseAndBlockInvariance() {
        val signal = clip(48000) { .5f }
        val trigger = clip(4096) { .7f }
        val input = Track(clips = listOf(trigger), mute = true)
        val bed = Track(clips = listOf(signal), sidechainId = input.id, duck = 20f)
        val mix = project().copy(tracks = listOf(bed, input))
        val rendered = render(mix)
        assertEquals(.5f, rendered.first(), .005f)
        assertEquals(.05f, rendered[7000], .001f)
        assertEquals(.5f, rendered.last(), .005f)
        assertArrayEquals(rendered, render(mix, BLOCK), 0f)
    }

    @Test fun randomAccessIntoOverlapsAfterIndexUpdate() {
        val c = clip(24000) { .25f }
        val slices = (0 until 900).map { c.copy(id = uid(), start = 10L * it, length = 10) }.reversed()
        val p = project(*(slices + c).toTypedArray())
        val buf = FloatArray(50)
        Renderer(dir, p).use { r ->
            r.render(13058, 25, buf)
            assertTrue(buf.all { it == .25f })
            r.render(6058, 25, buf)
            assertTrue(buf.all { it == .5f })
            r.update(p.copy(tracks = listOf(p.tracks.first().copy(clips = slices))))
            r.render(6058, 25, buf)
            assertTrue(buf.all { it == .25f })
        }
    }

    @Test fun freezeRetainsSourceAndMixerAfterArchiveRestore() {
        val files = Projects(File(dir, "freeze"))
        val source = clip(9009) { .5f * sin(.01f * it) }.copy(start = 300L, midi = "{}")
        val tr = Track(clips = listOf(source), trim = -3f, pan = .25f, volume = -6f)
        val p = project().copy(tracks = listOf(tr))
        val session = files.dir(p)
        sourceFile(dir, source.source).copyTo(sourceFile(session, source.source))
        File(session, "my_bank.bank").writeText("metadata")
        val frozen = tr.freeze(session, 345L)
        val baked = p.copy(tracks = listOf(frozen))
        assertTrue(frozen.frozen)
        assertEquals(0f, frozen.trim, 0f)
        assertEquals(tr.volume, frozen.volume, 0f)
        assertEquals(tr.pan, frozen.pan, 0f)
        assertEquals(345L, baked.end - p.end)
        assertArrayEquals(render(p), render(baked, root = session).copyOf((p.end*2).toInt()), 0f)
        val archive = ByteArrayOutputStream()
        files.backup(baked, archive)
        val copy = files.restore(archive.toByteArray().inputStream())
        val original = copy.tracks.first().unfreeze()
        assertEquals(tr, original)
        assertArrayEquals(render(p), render(copy.copy(tracks = listOf(original)), root = files.dir(copy)), 0f)
        assertEquals("metadata", File(files.dir(copy), "my_bank.bank").readText())
    }

    @Test fun repeatedReadCachedPeaksNormalizationAndSlices() {
        val c = clip(30005) { if (it in 100..4000 || it in 22000..29000) .5f else 0f }
        val a = Peaks.read(dir, c.source)
        assertEquals(.5f, a[0], 0f)
        assertEquals(0f, a[20], 0f)
        assertArrayEquals(a, Peaks.read(dir, c.source), 0f)
        assertEquals(5.0206f, c.normalized(dir).gain, .001f)
        assertEquals(2, c.slice(dir, true).size)
        assertEquals(2, c.slice(dir).size)
        assertEquals(c.length, c.slice(dir).sumOf { it.length })
    }

    @Test fun timeAndPitchIndependently() {
        val c = clip(RATE) { (.5 * sin(2 * PI * it * 300 / RATE)).toFloat() }
        val faster = c.stretch(dir, 1.5f, 0f)
        val higher = c.stretch(dir, 1f, 12f)
        assertEquals(32000L, faster.length)
        assertEquals(48000L, higher.length)
        fun frequency(c: Clip): Double {
            val wave = render(project(c))
            val crossing = (2 until wave.size step 2).count { wave[it] >= 0f && wave[it - 2] < 0f }
            return crossing.toDouble() * RATE / c.length
        }
        assertEquals(300.0, frequency(faster), 7.0)
        assertEquals(600.0, frequency(higher), 8.0)
    }

    @Test fun wavBitsRateTailSelectionAndCancellation() {
        val c = clip(48000) { sin(it * .05f) * .75f }
        val p = project(c)
        for (rate in listOf(44100, RATE)) for (bits in listOf(16, 24, 32)) {
            val wav = File(dir, "test.wav")
            wav.outputStream().use { Wav.export(dir, p, it, bits, rate) }
            val header = ByteBuffer.wrap(wav.readBytes()).order(ByteOrder.LITTLE_ENDIAN)
            assertEquals(2, header.getShort(22).toInt())
            assertEquals(bits, header.getShort(34).toInt())
            assertEquals(rate, header.getInt(24))
            assertEquals(wav.length(), header.getInt(4).toLong() + 8)
            val pcm = ByteArrayOutputStream()
            assertTrue(Pcm.decode(wav, PcmWriter(pcm)))
            assertEquals(48000 * 8, pcm.size())
            val f = ByteBuffer.wrap(pcm.toByteArray()).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
            val expected = render(p, BLOCK)
            for (i in 100 until expected.size - 100 step 37) {
                assertEquals(expected[i], f[i], if (rate == RATE) .000016f else .0003f)
            }
        }
        val segment = ByteArrayOutputStream()
        Wav.export(dir, p, segment, 16, RATE, start = 100L, end = 3200L, tail = 1024L)
        assertEquals(44 + (3100 + 1024) * 4, segment.size())
        assertTrue(segment.toByteArray().takeLast(4096).all { it == 0.toByte() })
        assertThrows(CancellationException::class.java) {
            Wav.export(dir, p, ByteArrayOutputStream()) { it < .5f }
        }
        assertEquals("RF64", String(Wav.header(0x40000000L, RATE, 16), 0, 4))
    }

    @Test fun channelRoutingMergeAndSilenceInsertion() {
        val c = Clip(length = 4)
        val pcm = floatArrayOf(.25f, -.75f, .5f, .125f, -1f, 1f, .75f, .25f)
        sourceFile(dir, c.source).outputStream().use { PcmWriter(it).write(pcm, 4) }
        val modes = listOf(.25f to -.75f, .25f to .25f, -.75f to -.75f, -.25f to -.25f, -.75f to .25f)
        for ((channel, pair) in modes.withIndex()) {
            val result = render(project(c.copy(channel = channel)))
            assertArrayEquals(floatArrayOf(pair.first, pair.second), result.copyOf(2), 0f)
        }
        val split = c.insertSilence(2, 77)
        assertEquals(2, split.size)
        val merged = mergeClips(dir, split)
        assertEquals(81L, merged.length)
        val expected = pcm.copyOfRange(0, 4) + FloatArray(154) + pcm.copyOfRange(4, 8)
        assertArrayEquals(expected, render(project(merged)), 0f)
        assertArrayEquals(pcm, render(project(c)), 0f)
    }

    @Test fun sparseSourceReadBeyondIntFrameBoundary() {
        val distant = Int.MAX_VALUE + 90L
        val clip = Clip(length = 1, offset = distant)
        RandomAccessFile(sourceFile(dir, clip.source), "rw").use { file ->
            file.seek(distant * 8)
            file.write(ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putFloat(.25f).putFloat(-.75f).array())
        }
        assertArrayEquals(floatArrayOf(.25f, -.75f), render(project(clip)), 0f)
    }

    @Test fun rf64StreamingWaveAndIntegerExtremes() {
        val bytes = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN)
            .putShort(Short.MIN_VALUE).putShort(Short.MAX_VALUE).putShort(0).putShort(1).array()
        val rf64 = Wav.header(0x40000000L, RATE, 16)
        ByteBuffer.wrap(rf64).order(ByteOrder.LITTLE_ENDIAN)
            .putLong(20, rf64.size.toLong()).putLong(28, 8L).putLong(36, 2L)
        val streaming = Wav.header(2, RATE, 16)
        ByteBuffer.wrap(streaming).order(ByteOrder.LITTLE_ENDIAN).putInt(4, -1).putInt(40, -1)
        for (header in listOf(rf64, streaming)) {
            val file = File(dir, "stream.wav")
            file.writeBytes(header + bytes)
            val pcm = ByteArrayOutputStream()
            assertTrue(Pcm.decode(file, PcmWriter(pcm)))
            val out = FloatArray(4)
            ByteBuffer.wrap(pcm.toByteArray()).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().get(out)
            assertArrayEquals(floatArrayOf(-1f, 32767f / 32768, 0f, 1f / 32768), out, 0f)
        }
        for (bits in listOf(8, 24, 32)) {
            val data = when (bits) {
                8 -> byteArrayOf(0, -1)
                24 -> byteArrayOf(0, 0, -128, -1, -1, 127)
                else -> ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN)
                    .putInt(Int.MIN_VALUE).putInt(Int.MAX_VALUE).array()
            }
            val raw = ByteArrayOutputStream()
            val decoder = Decoder(RATE, 2, bits, false, true, PcmWriter(raw))
            decoder.decode(ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN))
            decoder.finish()
            val decoded = ByteBuffer.wrap(raw.toByteArray()).order(ByteOrder.LITTLE_ENDIAN)
            assertEquals(-1f, decoded.float, 0f)
            assertEquals(1f - 1f / (1L shl (bits - 1)), decoded.float, .000001f)
        }
    }

    @Test fun monoBigEndianAiff() {
        val aiff = File(dir, "test.aiff")
        DataOutputStream(aiff.outputStream()).use {
            it.writeBytes("FORM")
            it.writeInt(50)
            it.writeBytes("AIFFCOMM")
            it.writeInt(18)
            it.writeShort(1)
            it.writeInt(2)
            it.writeShort(16)
            it.writeShort(16383 + 15)
            it.writeLong(48000L shl 48)
            it.writeBytes("SSND")
            it.writeInt(12)
            it.writeLong(0L)
            it.writeShort(-16384)
            it.writeShort(8192)
        }
        val raw = ByteArrayOutputStream()
        assertTrue(Pcm.decode(aiff, PcmWriter(raw)))
        val out = FloatArray(4)
        ByteBuffer.wrap(raw.toByteArray()).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().get(out)
        assertArrayEquals(floatArrayOf(-.5f, -.5f, .25f, .25f), out, 0f)
    }

    @Test fun atomicReopenDuplicateBackupRecovery() {
        val files = Projects(File(dir, "sessions"))
        val c = clip(9050) { sin(it * .01f) }.copy(midi = """{"channel":7}""")
        val p = project(c)
        sourceFile(dir, c.source).copyTo(sourceFile(files.dir(p), c.source))
        files.save(p)
        assertEquals(p, files.load(p.id))
        val expected = render(p)
        val duplicate = files.duplicate(p)
        assertNotEquals(p.id, duplicate.id)
        assertArrayEquals(expected, render(duplicate, root = files.dir(duplicate)), 0f)
        files.delete(duplicate.id)
        files.save(p.copy(name = "Renamed"))
        assertEquals(p, files.versions(p.id).first())
        File(files.dir(p), "project.json").writeText("{")
        assertEquals(p, files.load(p.id))
        val out = ByteArrayOutputStream()
        files.backup(p, out)
        val copy = files.restore(out.toByteArray().inputStream())
        assertNotEquals(p.id, copy.id)
        assertEquals(2, files.list().size)
        assertArrayEquals(expected, render(files.load(copy.id), root = files.dir(copy)), 0f)
    }

    @Test fun rejectBadArchivesAndKeepExistingSessions() {
        val store = Projects(File(dir, "projects"))
        val original = project()
        store.save(original)
        val json = Json { encodeDefaults = true }
        fun archive(path: String, p: Project) = ByteArrayOutputStream().also { out ->
            ZipOutputStream(out).use { zip ->
                zip.putNextEntry(ZipEntry(path))
                zip.write(json.encodeToString(p).toByteArray())
                zip.closeEntry()
            }
        }.toByteArray().inputStream()
        for (p in listOf(original.copy(bpm = 0), original.copy(tracks = emptyList()),
            project(Clip(start = Long.MAX_VALUE, length = 4)), project(Clip(length = 4)))) {
            assertThrows(IllegalArgumentException::class.java) { store.restore(archive("project.json", p)) }
        }
        assertThrows(IllegalArgumentException::class.java) { store.restore(archive("../bad.f32", original)) }
        assertEquals(listOf(original), store.list())
        assertFalse(File(dir, "projects/bad.f32").exists())
    }

    @Test fun flacDecodesBitExactlyAsWav() {
        assumeTrue(runCatching {
            ProcessBuilder("ffmpeg", "-version").start().waitFor() == 0
        }.getOrDefault(false))
        val random = java.util.Random(27)
        val c = clip(134 * BLOCK + 1) {
            when {
                it < 2048 -> 0f
                it < 4096 -> random.nextFloat() * 2f - 1f
                else -> .875f * sin(.07f * it)
            }
        }
        val p = project(c).copy(tracks = listOf(Track(clips = listOf(c), pan = -.37f)))
        for (rate in listOf(44100, RATE)) for (bits in listOf(16, 24)) {
            val file = File(dir, "test.flac")
            val wav = ByteArrayOutputStream()
            file.outputStream().use { Flac.export(dir, p, it, bits, rate) }
            Wav.export(dir, p, wav, bits, rate)
            val pcm = File(dir, "decoded.raw")
            val process = ProcessBuilder("ffmpeg", "-nostdin", "-v", "error", "-xerror", "-y",
                "-i", file.absolutePath, "-f", "s${bits}le", pcm.absolutePath).redirectErrorStream(true).start()
            val error = process.inputStream.bufferedReader().readText()
            assertEquals(error, 0, process.waitFor())
            assertArrayEquals(wav.toByteArray().copyOfRange(44, wav.size()), pcm.readBytes())
        }
    }

    @Test fun nativeTrackAndMasterRoundtrip() {
        assumeTrue(runCatching { System.loadLibrary("smoky") }.isSuccess)
        val c = clip(RATE) { if (it == 72) .5f else 0f }
        val p = project(c).copy(master = Track(fx = Fx(limiter = true)),
            tracks = listOf(Track(clips = listOf(c), fx = Fx(drive = .25f, reverb = .4f))))
        val files = Projects(File(dir, "native"))
        sourceFile(dir, c.source).copyTo(sourceFile(files.dir(p), c.source))
        val actual = render(p, 512)
        files.save(p)
        assertTrue(actual.drop(1000).any { it != 0f })
        assertArrayEquals(actual, render(files.load(p.id), 512, files.dir(p)), 0f)
        val wav = File(dir, "fx.wav")
        wav.outputStream().use { Wav.export(dir, p, it, 32) }
        val bytes = ByteArrayOutputStream()
        Pcm.decode(wav, PcmWriter(bytes))
        val data = FloatArray(actual.size)
        ByteBuffer.wrap(bytes.toByteArray()).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().get(data)
        assertArrayEquals(actual, data, .00001f)
    }
    @Test fun balanceAndInsertMixAutomation() {
        assumeTrue(runCatching { System.loadLibrary("smoky") }.isSuccess)
        val c = clip(8192) { .5f }
        val track = Track(clips=listOf(c), panCurve=listOf(Keyframe(0,-1f),Keyframe(4096,1f)),
            wetCurve=listOf(Keyframe(0,0f),Keyframe(4096,1f)),fx=Fx(polarity=true))
        val session = Project(tracks=listOf(track),master=dry)
        val signal=render(session,137)
        assertArrayEquals(signal,render(session,2048),.00001f)
        assertEquals(.5f,signal[0],.0001f)
        assertEquals(0f,signal[1],.0001f)
        assertEquals(0f,signal[4096],.0001f)
        assertEquals(0f,signal[8192],.0001f)
        assertEquals(-.5f,signal[8193],.0001f)
        val baked=track.freeze(dir)
        assertEquals(track,baked.unfreeze())
        assertArrayEquals(signal,render(session.copy(tracks=listOf(baked))),.0001f)
    }
}
