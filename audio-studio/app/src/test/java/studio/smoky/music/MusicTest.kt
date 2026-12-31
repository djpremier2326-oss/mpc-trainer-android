package studio.smoky.music

import org.junit.*
import org.junit.Assert.*
import org.junit.rules.TemporaryFolder
import studio.smoky.*
import java.io.*
import java.nio.*

class MusicTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun formatsTempoAndChannels() {
        val p = Part(name="Keys",notes=listOf(Note(0,60,480,127),Note(480,60,800,48)),
            controls=listOf(Control(90,64,127), Control(310,128,12345), Control(900,64,0)),
            tempo=listOf(Tempo(0,500000),Tempo(480,1000000)))
        val clock = Clock(p.ppq,p.tempo)
        assertEquals(72000L,clock.frame(960))
        assertEquals(960L,clock.tick(72000))
        for (format in 0..1) {
            val stream = ByteArrayOutputStream()
            Smf.write(listOf(p,p.copy(channel=8)),stream,format)
            val parts = Smf.read(stream.toByteArray().inputStream())
            assertEquals(listOf(0,8),parts.map { it.channel })
            for (part in parts) {
                assertEquals(p.notes,part.notes)
                assertEquals(p.controls,part.controls)
                assertEquals(p.tempo,part.tempo)
                if (format == 1) assertEquals(p.name,part.name)
            }
        }
    }

    @Test fun runningAndRealtime() {
        val messages = mutableListOf<List<Int>>()
        val parser = MidiBytes { s,a,b -> messages += listOf(s,a,b) }
        listOf(0x92,64,248,90,64,0,0xc0,6,7).forEach(parser::accept)
        assertEquals(listOf(listOf(248,0,0),listOf(146,64,90),listOf(146,64,0),
            listOf(192,6,0),listOf(192,7,0)),messages)
        assertThrows(Exception::class.java) { Smf.read(byteArrayOf(1,2).inputStream()) }
    }

    @Test fun renderMidiChangePatchAndColorReopenWav() {
        val dir = folder.root
        val stream = ByteArrayOutputStream()
        Smf.write(listOf(Part(notes=listOf(Note(120,69,240)))),stream,0)
        val part = Smf.read(stream.toByteArray().inputStream()).single()
        val dry = renderScore(dir,part)
        val colored = renderScore(dir,part.copy(patch=library[3], drive=.7f, wow=.6f, crush=4))
        val wet = sourceFile(dir,colored.source).readBytes()
        assertFalse(wet.contentEquals(sourceFile(dir,dry.source).readBytes()))
        val again = renderScore(dir,colored.midi!!.score())
        assertArrayEquals(wet, sourceFile(dir,again.source).readBytes())
        assertTrue(wet.take(6000*8).all { it == 0.toByte() })
        assertTrue(wet.drop(6000*8).any { it != 0.toByte() })
        val wav = ByteArrayOutputStream()
        val project = Project(tracks=listOf(Track(clips=listOf(colored))),master=Track())
        Wav.export(dir,project,wav,24)
        assertEquals(colored.length*6 + 44,wav.size().toLong())
        assertEquals("RIFF",wav.toByteArray().decodeToString(0,4))
    }

    @Test fun sampledPadsAcrossPagesAndLoopLength() {
        val dir = folder.root
        val data = ByteBuffer.allocate(3000*8).order(ByteOrder.LITTLE_ENDIAN)
        data.putFloat(1099*8,1f)
        sourceFile(dir,"raw").writeBytes(data.array())
        val part = Part(notes=listOf(Note(0,36,480)),pads=mapOf(36 to Slice("raw",100,1100,reverse=true)))
        val sample = renderScore(dir,part)
        val raw = ByteBuffer.wrap(sourceFile(dir,sample.source).readBytes()).order(ByteOrder.LITTLE_ENDIAN)
        assertTrue(raw.getFloat(8)>0)
        assertEquals(0f,raw.getFloat(12),0f)
        assertEquals(48000L,renderScore(dir,part.copy(loopBeats=2)).length)
    }

    @Test fun sustainAndCancellation() {
        val dir = folder.root
        val p = Part(notes=listOf(Note(0,60,240)))
        val dry = renderScore(dir,p)
        val held = renderScore(dir,p.copy(controls=listOf(Control(0,64,127), Control(480,64,0))))
        assertEquals(12000L,held.length-dry.length)
        val before = dir.listFiles()!!.size
        assertThrows(IOException::class.java) { renderScore(dir,p) { throw IOException() } }
        assertEquals(before,dir.listFiles()!!.size)
    }

    @Test fun keyAndRhythmConfidence() {
        val chord = Part(notes=listOf(60,64,67).map { Note(0,it,480) })
        assertEquals("C Maj",keyEstimate(chord)?.name)
        assertNull(keyEstimate(chord.copy(drums=true)))
        val dir = folder.root
        val frames = 3*RATE
        val bytes = ByteBuffer.allocate(frames*8).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until frames step RATE/2) bytes.putFloat(i*8,1f)
        sourceFile(dir,"click").writeBytes(bytes.array())
        val result = tempoEstimate(dir,Slice("click",0,frames.toLong()))
        assertEquals("120 BPM",result?.name)
        assertEquals(100,result?.confidence)
    }

    @Test fun shortChunksMatchPreviewAndStereoExport() {
        val dir = folder.root
        val p = Part(notes=listOf(Note(0,69,240,100)),layer=library[3],patch=library[6],loopBeats=1)
        val c = renderScore(dir,p)
        val data = sourceFile(dir,c.source).readBytes()
        val preview = ByteBuffer.allocate(data.size).order(ByteOrder.LITTLE_ENDIAN)
        SequenceReader(dir,p).use {
            val block = FloatArray(74)
            while (true) {
                val n = it.read(block)
                if (n==0) break
                for (i in 0 until n*2) preview.putFloat(block[i])
            }
        }
        assertArrayEquals(data,preview.array())
        val out = ByteArrayOutputStream()
        exportPart(dir,p,out) {}
        assertEquals(24000*6+44,out.size())
        assertEquals(1,dir.listFiles()!!.size)
    }

    @Test fun allFactoryVoicesProduceDistinctFinitePcm() {
        val outputs = mutableSetOf<Int>()
        for (patch in library) {
            val block = FloatArray(16384)
            Voice(folder.root,60,96,patch,null,false).use { voice ->
                for (i in 0 until block.size/2) voice.add(block,i*2,1.0,0.0,1.0)
            }
            assertTrue(patch.name,block.all { it.isFinite() })
            assertTrue(patch.name,block.any { it>0.00001f })
            assertTrue(patch.name,outputs.add(block.contentHashCode()))
        }
        assertEquals(72,outputs.size)
    }
}
