package studio.smoky.music

import org.junit.*
import org.junit.Assert.*
import org.junit.rules.TemporaryFolder
import studio.smoky.*
import java.nio.*
import java.util.zip.*

class BankTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun zippedSfzVelocityRangesReuseDecodedMonoSample() {
        val dir = folder.root
        val file = folder.newFile("instrument.zip")
        val data = ByteBuffer.allocate(800).order(ByteOrder.LITTLE_ENDIAN).putShort(4,24000)
        ZipOutputStream(file.outputStream()).use {
            it.putNextEntry(ZipEntry("SFZ/Copper.sfz"))
            it.write("""
                <control> default_path=../notes/
                <group> lokey=C3 hikey=E5 pitch_keycenter=C4
                <region> sample=Low Key.wav hivel=60
                <region> sample=Low Key.wav lovel=61 volume=-3
            """.trimIndent().encodeToByteArray())
            it.closeEntry()
            it.putNextEntry(ZipEntry("notes/Low Key.wav"))
            it.write(Wav.header(200,RATE,16))
            it.write(data.array())
            it.closeEntry()
        }
        val reader = BankReader(file)
        assertEquals(listOf("SFZ/Copper.sfz"),reader.names())
        val bank = reader.load(0,dir)
        assertEquals(2,bank.zones.size)
        assertNull(bank.zones[1].match(60,40))
        assertNull(bank.zones[0].match(40,40))
        assertEquals(12,bank.zones[0].match(72,40)?.pitch)
        assertEquals(.708f,bank.zones[1].match(60,70)!!.gain,.001f)
        assertEquals(1,dir.listFiles()!!.count { it.extension=="f32" })
        val p = Part(zones=bank.zones,notes=listOf(Note(0,60,120)))
        val c = renderScore(dir,p)
        assertEquals(p,c.midi!!.score())
        assertTrue(sourceFile(dir,c.source).readBytes().any { it!=0.toByte() })
    }

    private fun bytes(n: Int, block: ByteBuffer.() -> Unit): ByteArray =
        ByteBuffer.allocate(n).order(ByteOrder.LITTLE_ENDIAN).apply(block).array()
    private fun chunk(name: String,data: ByteArray): ByteArray =
        name.toByteArray()+bytes(4) { putInt(data.size) }+data

    @Test fun soundFont2HydraHierarchyAndRateConversion() {
        val dir = folder.root
        val file = folder.newFile("test.sf2")
        val sample = chunk("smpl",bytes(1024) { putShort(2,27000) })
        val sdta = chunk("LIST","sdta".toByteArray()+sample)
        val bag = bytes(8) { putShort(4,1) }
        val phdr = bytes(76) { put("Brass".toByteArray()); putShort(38+24,1) }
        val inst = bytes(44) { putShort(22+20,1) }
        val sampleHeader = bytes(92) { putInt(24,480); putInt(36,24000); put(40,69); putShort(44,1) }
        val pdta = chunk("LIST","pdta".toByteArray() +
            chunk("phdr",phdr)+chunk("pbag",bag)+chunk("pgen",bytes(8) { putShort(41) })+
            chunk("inst",inst)+chunk("ibag",bag)+chunk("igen",bytes(8) { putShort(53) })+
            chunk("shdr",sampleHeader))
        file.writeBytes(chunk("RIFF","sfbk".toByteArray()+sdta+pdta))
        val reader = BankReader(file)
        assertEquals("Brass",reader.names().single())
        val bank = reader.load(0,dir)
        val sampleZone = bank.zones.single()
        assertEquals(960L,sampleZone.sample.until)
        assertEquals(0,sampleZone.match(69,127)!!.pitch)
    }
}
