package studio.smoky.music

import kotlinx.serialization.Serializable
import studio.smoky.*
import java.io.*
import java.nio.*
import java.util.zip.ZipFile
import kotlin.math.*

@Serializable internal data class Bank(val title: String, val zones: List<Zone>)
@Serializable data class Zone(
    val lo: Int, val hi: Int, val soft: Int, val hard: Int, val root: Int, val sample: Slice
) {
    init {
        require(lo in 0..127 && hi in lo..127 && soft in 0..127 && hard in max(soft,1)..127 && root in 0..127)
        require(sample.mode in 0..2 && sample.gain in 0f..4f && sample.from >= 0 && sample.until > sample.from)
    }
    fun match(key: Int, velocity: Int): Slice? {
        if (key !in lo..hi || velocity !in soft..hard) return null
        return sample.copy(pitch=(sample.pitch+key-root).coerceIn(-144,144))
    }
}

/** Input paths are only compared to ZIP keys. All allocated files use local random IDs. */
internal class BankReader(private val file: File) {
    private val isSf2 = RandomAccessFile(file,"r").use { it.readInt()==0x52494646 }

    fun names(): List<String> = if (isSf2) {
        RandomAccessFile(file,"r").use { SoundFont(it).names() }
    } else ZipFile(file).use { zip ->
        zip.entries().asSequence().filter { it.name.endsWith(".sfz",true) }.map { it.name }.toList()
    }
    fun load(index: Int, dir: File, check: () -> Unit = {}): Bank {
        val added = mutableListOf<File>()
        fun convert(decode: (PcmWriter) -> Unit): Slice {
            check()
            val id = uid()
            val f = sourceFile(dir,id)
            added += f
            val frames = f.outputStream().buffered(65536).use {
                val writer = PcmWriter(it)
                decode(writer)
                writer.length
            }
            require(frames>0)
            return Slice(id,0,frames,mode=1)
        }
        try {
            val result = if (isSf2) RandomAccessFile(file,"r").use { input ->
                SoundFont(input).load(index) { offset,count,rate ->
                    convert { writer ->
                        val decoder = Decoder(rate,1,16,false,false,writer)
                        val block = ByteBuffer.allocate(65536).order(ByteOrder.LITTLE_ENDIAN)
                        input.seek(offset)
                        var left=count*2
                        while (left>0) {
                            check()
                            val n=min(left,block.capacity().toLong()).toInt()
                            input.readFully(block.array(),0,n)
                            block.clear()
                            block.limit(n)
                            decoder.decode(block)
                            left-=n
                        }
                        decoder.finish()
                    }
                }
            } else {
                val label = names()[index]
                ZipFile(file).use { zip ->
                    val sfz = zip.getEntry(label)
                    require(sfz.size in 1..Runtime.getRuntime().maxMemory()/48)
                    val text = zip.getInputStream(sfz).bufferedReader().use { it.readText() }
                    val entries = zip.entries().asSequence().associateBy { canonical(it.name) }
                    val base = label.substringBeforeLast('/',"")
                    parseSfz(label.substringAfterLast('/').dropLast(4),text) { relative ->
                        val entry = requireNotNull(entries[canonical("$base/$relative")]) { "Sample: $relative" }
                        require(entry.size > 0 && entry.size < dir.usableSpace)
                        val temp = File.createTempFile("sample",".tmp",dir)
                        try {
                            zip.getInputStream(entry).use { stream ->
                                temp.outputStream().use { output ->
                                    val buffer = ByteArray(65536)
                                    var written=0L
                                    while (true) {
                                        check()
                                        val n = stream.read(buffer)
                                        if (n<0) break
                                        written+=n
                                        require(written<=entry.size)
                                        output.write(buffer,0,n)
                                    }
                                }
                            }
                            convert { writer -> require(Pcm.decode(temp,writer)) { "WAV / AIFF PCM" } }
                        } finally { temp.delete() }
                    }
                }
            }
            require(result.zones.isNotEmpty()) { "No sample zones" }
            return result
        } catch (e: Throwable) {
            added.forEach { it.delete() }
            throw e
        }
    }

    private fun canonical(path: String): String {
        val parts = mutableListOf<String>()
        for (item in path.replace('\\','/').split('/')) when (item) {
            "" ,"." -> Unit
            ".." -> { require(parts.isNotEmpty()); parts.removeAt(parts.lastIndex) }
            else -> parts.add(item.lowercase())
        }
        return parts.joinToString("/")
    }
}

private fun String.keyNumber(): Int {
    val name = lowercase()
    val key = toIntOrNull() ?: run {
        val letter = "c d ef g a b".indexOf(name.first())
        require(letter>=0)
        val accidental = when (name.getOrNull(1)) { '#' -> 1; 'b' -> -1; else -> 0 }
        val octave = name.drop(if (accidental==0) 1 else 2).toInt()
        (octave+1)*12+letter+accidental
    }
    return key.also { require(it in 0..127) }
}

/** Basic SFZ region inheritance, key/velocity ranges, pitch center, volume and play modes. */
internal fun parseSfz(label: String,text: String,read: (String) -> Slice): Bank {
    val map = mutableMapOf<String,Slice>()
    val zones = mutableListOf<Zone>()
    val sections = text.lineSequence().joinToString("\n") { it.substringBefore("//") }.split('<')
    var global = emptyMap<String,String>()
    var master = global
    var group = global
    var prefix = ""
    val opcode = Regex("""(?:^|\s)([\w]+)\s*=\s*""")
    for (block in sections.drop(1)) {
        val body = block.substringAfter('>').trim()
        val keys = opcode.findAll(body).toList()
        val values = keys.mapIndexed { i,m ->
            val end = keys.getOrNull(i+1)?.range?.first ?: body.length
            m.groupValues[1].lowercase() to body.substring(m.range.last+1,end).trim().trim('"')
        }.toMap()
        when (block.substringBefore('>').trim().lowercase()) {
            "control" -> prefix=values["default_path"].orEmpty()
            "global" -> { global=values; master=values; group=values }
            "master" -> { master=global+values; group=master }
            "group" -> group=master+values
            "region" -> {
                val z = group+values
                val path = prefix+requireNotNull(z["sample"]) { "SFZ sample" }
                val sample = map.getOrPut(path) { read(path) }
                val center = (z["pitch_keycenter"] ?: z["key"] ?: "60").keyNumber()
                val lo = (z["lokey"] ?: z["key"] ?: "0").keyNumber()
                val hi = (z["hikey"] ?: z["key"] ?: "127").keyNumber()
                require(lo<=hi && (z["lovel"]?.toInt() ?: 1) <= (z["hivel"]?.toInt() ?: 127))
                val mode = when(z["loop_mode"]) { "one_shot" -> 0; "loop_continuous","loop_sustain" -> 2; else -> 1 }
                zones += Zone(lo,hi,z["lovel"]?.toInt() ?: 1,z["hivel"]?.toInt() ?: 127,center,
                    sample.copy(mode=mode,pitch=(z["transpose"]?.toInt() ?: 0).coerceIn(-48,48),
                        cents=(z["tune"]?.toInt() ?: 0).coerceIn(-100,100),
                        gain=10.0.pow((z["volume"]?.toDouble() ?: 0.0).coerceIn(-120.0,12.0)/20).toFloat()))
            }
        }
    }
    return Bank(label,zones)
}

private data class Chunk(val pos: Long,val size: Long)

/** Uncompressed SoundFont 2.01. Read only the sample ranges referenced by the chosen preset. */
private class SoundFont(private val src: RandomAccessFile) {
    private val chunks = mutableMapOf<String,Chunk>()
    private fun tag() = ByteArray(4).also { src.readFully(it) }.decodeToString()
    private fun size() = Integer.reverseBytes(src.readInt()).toLong() and 0xffffffffL
    private fun entries(end: Long, top: Boolean) {
        while (src.filePointer+8<=end) {
            val tag = tag()
            val size = size()
            val at = src.filePointer
            require(at+size<=end)
            if (top && tag=="LIST" && size>=4) {
                val kind = tag()
                if (kind=="pdta" || kind=="sdta") entries(at+size,false)
            } else if (tag in setOf("smpl","phdr","pbag","pgen","inst","ibag","igen","shdr")) {
                chunks[tag]=Chunk(at,size)
            }
            src.seek(at+size+size%2)
        }
    }
    init {
        require(tag()=="RIFF")
        val end = size()+8
        require(end<=src.length() && tag()=="sfbk")
        entries(end,true)
    }
    private fun row(name: String,index: Int,width: Int): ByteBuffer {
        val chunk = chunks.getValue(name)
        val offset = index.toLong()*width
        require(index>=0 && offset+width<=chunk.size)
        src.seek(chunk.pos+offset)
        return ByteBuffer.wrap(ByteArray(width).also { src.readFully(it) }).order(ByteOrder.LITTLE_ENDIAN)
    }
    private fun ByteBuffer.u16(at: Int) = getShort(at).toInt() and 65535
    private fun ByteBuffer.u32(at: Int) = getInt(at).toLong() and 0xffffffffL
    fun names(): List<String> {
        val count = chunks.getValue("phdr").size/38-1
        require(count in 1..65535L)
        return List(count.toInt()) { row("phdr",it,38).array().decodeToString(0,20).substringBefore('\u0000').trim() }
    }
    private fun zones(index: Int,preset: Boolean): List<Map<Int,Int>> {
        val head = if (preset) "phdr" else "inst"
        val width = if (preset) 38 else 22
        val field = if (preset) 24 else 20
        val key = if (preset) 41 else 53
        val begin = row(head,index,width).u16(field)
        val end = row(head,index+1,width).u16(field)
        val bag = if (preset) "pbag" else "ibag"
        val gen = if (preset) "pgen" else "igen"
        val result = mutableListOf<Map<Int,Int>>()
        var global = emptyMap<Int,Int>()
        for (i in begin until end) {
            val lo = row(bag,i,4).u16(0)
            val hi = row(bag,i+1,4).u16(0)
            val data = mutableMapOf<Int,Int>()
            for (j in lo until hi) {
                val generator = row(gen,j,4)
                data[generator.u16(0)]=generator.u16(2)
            }
            if (key in data) result += global+data else if (i==begin) global=data
        }
        return result
    }
    fun load(index: Int,read: (Long,Long,Int) -> Slice): Bank {
        val name = names()[index]
        val smpl = chunks.getValue("smpl")
        val samples = mutableMapOf<Int,Slice>()
        val result = mutableListOf<Zone>()
        for (p in zones(index,true)) for (i in zones(p.getValue(41),false)) {
            fun minFor(key: Int) = max((i[key] ?: 0) and 255,(p[key] ?: 0) and 255)
            fun maxFor(key: Int) = min((i[key] ?: 0x7f00) shr 8,(p[key] ?: 0x7f00) shr 8)
            fun sum(key: Int) = (p[key] ?: 0).toShort().toInt()+(i[key] ?: 0).toShort().toInt()
            if (minFor(43)>maxFor(43) || minFor(44)>maxFor(44)) continue
            val id=i.getValue(53)
            val header = row("shdr",id,46)
            val start=header.u32(20)
            val end=header.u32(24)
            val rate=header.getInt(36)
            require(header.u16(44) and 0x8010 == 0) { "SoundFont PCM16" }
            require(start<end && end*2<=smpl.size && rate in 1000..384000)
            val sample=samples.getOrPut(id) { read(smpl.pos+2*start,end-start,rate) }
            val key=(i[58] ?: (header[40].toInt() and 255)).let { if (it in 0..127) it else 60 }
            val from = ((header.u32(28)-start)*RATE/rate).coerceIn(0,sample.until-1)
            val until = ((header.u32(32)-start)*RATE/rate).coerceIn(0,sample.until)
            val looping = (i[54] ?: 0) and 1 == 1 && until>from
            result += Zone(minFor(43),maxFor(43),minFor(44),maxFor(44),key,sample.copy(
                mode=if (looping) 2 else 1, loopStart=from,loopEnd=until,
                pitch=sum(51).coerceIn(-48,48),cents=(sum(52)+header[41]).coerceIn(-200,200),
                gain=10.0.pow(-sum(48).coerceIn(0,1440)/200.0).toFloat()))
        }
        return Bank(name,result)
    }
}
