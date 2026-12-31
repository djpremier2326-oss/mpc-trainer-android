package studio.smoky

import org.junit.Assert.*
import org.junit.Test
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

class TransportTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun countInOnGridAndIndependentOfBufferSize() {
        val ref=FloatArray(RATE*2)
        addClicks(ref,RATE,0,120,4)
        val part=FloatArray(2*513)
        for (frame in 0 until RATE step 513) {
            part.fill(0f)
            val n=minOf(RATE-frame,513)
            addClicks(part,n,frame.toLong(),120,4)
            assertArrayEquals(ref.copyOfRange(2*frame,2*(frame+n)),part.copyOf(2*n),1e-6f)
        }
        assertTrue(ref[4]>0f && ref[RATE+4]>0f)
        assertTrue(ref.slice(2400 until RATE).all { it==0f })
    }

    @Test fun isolatedTakeRecoveryCutDragSaveAndExport() {
        val storage=Projects(tmp.newFolder())
        val beat=Clip(length=4096)
        val vocal=Track(arm=true)
        val p=Project(tracks=listOf(Track(clips=listOf(beat)),vocal), master=Track())
        val dir=storage.dir(p)
        val backing=ByteBuffer.allocate(4096*8).order(ByteOrder.LITTLE_ENDIAN)
        repeat(4096) { backing.putFloat(.25f).putFloat(.25f) }
        sourceFile(dir,beat.source).writeBytes(backing.array())
        storage.save(p)
        Take(dir,vocal.id,512,600).use { take ->
            take.append(FloatArray(607),607)
            take.align(7)
            take.append(FloatArray(1024) { if (it==512) .5f else 0f },1024)
        }
        val recovery=Take.recover(storage.load(p.id),dir,storage::save)
        val clip=recovery.tracks.last().clips.single()
        assertEquals(1024L,clip.length)
        assertEquals(607L,clip.offset)
        assertEquals(recovery,Take.recover(storage.load(p.id),dir,storage::save))
        val data=ByteBuffer.wrap(sourceFile(dir,clip.source).readBytes()).order(ByteOrder.LITTLE_ENDIAN)
        for(i in 0 until 1631) repeat(2) { assertEquals(if(i==1119) .5f else 0f,data.float,0f) }
        val cut=recovery.editClip(clip.id) { it.trim(768,1536) }
        val edit=dragClips(cut,setOf(clip.id),200,0)
        storage.save(edit)
        val out=ByteArrayOutputStream()
        Wav.export(dir,storage.load(p.id),out,16)
        val wav=ByteBuffer.wrap(out.toByteArray()).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(44+4096*4,wav.capacity())
        for(frame in 0 until 4096) {
            assertEquals(if(frame==1224) 24576 else 8192,wav.getShort(44+frame*4).toInt())
        }
        assertArrayEquals(backing.array(),sourceFile(dir,beat.source).readBytes())
    }

    @Test fun multiSelectionClampsAtFirstRowAndZero() {
        val a=Clip(start=56,length=3)
        val b=Clip(start=57,length=2)
        val p=Project(tracks=listOf(Track(clips=listOf(a)),Track(clips=listOf(b)),Track()))
        val moved=dragClips(p,setOf(a.id,b.id),-800,3)
        assertEquals(0L,moved.tracks[1].clips.single().start)
        assertEquals(1L,moved.tracks[2].clips.single().start)
        assertTrue(moved.tracks[0].clips.isEmpty())
    }
}
