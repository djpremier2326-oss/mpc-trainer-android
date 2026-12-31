package studio.smoky.music

import kotlinx.serialization.Serializable
import java.io.*
import kotlin.math.*

@Serializable data class Note(val tick: Long, val key: Int, val length: Long, val velocity: Int = 98)
@Serializable data class Control(val tick: Long, val cc: Int, val value: Int) // 128 = pitch wheel
@Serializable data class Tempo(val tick: Long, val micros: Int)
@Serializable data class Part(
    val name: String = "MIDI", val channel: Int = 0, val ppq: Int = 480,
    val tempo: List<Tempo> = listOf(Tempo(0, 500000)),
    val notes: List<Note> = emptyList(), val controls: List<Control> = emptyList(),
    val patch: Patch = library.first(), val layer: Patch? = null,
    val pads: Map<Int, Slice> = emptyMap(), val drums: Boolean = false,
    val drive: Float = 0f, val crush: Int = 1, val noise: Float = 0f, val wow: Float = 0f,
    val loopBeats: Int = 0, val zones: List<Zone> = emptyList(), val split: Int = 0
) {
    val step get() = max(1, ppq / 4).toLong()
    val bpm get() = (60_000_000.0 / tempo.first().micros).roundToInt()
    fun quantized(swing: Float = 0f) = copy(notes = notes.map {
        val n = (it.tick + step / 2) / step
        it.copy(tick = step * n + if (n % 2L == 1L) (swing * step).roundToLong() else 0)
    })
}

class Clock(private val ppq: Int, private val tempo: List<Tempo>) {
    private val samples = DoubleArray(tempo.size)
    init {
        require(ppq in 1..32767 && tempo.isNotEmpty() && tempo.first().tick == 0L && tempo.all { it.micros in 1..0xffffff })
        for (i in 1 until tempo.size) {
            require(tempo[i].tick > tempo[i-1].tick)
            samples[i] = samples[i-1] + (tempo[i].tick - tempo[i-1].tick) * scale(i-1)
        }
    }
    private fun scale(index: Int) = tempo[index].micros * .048 / ppq
    fun frame(tick: Long): Long {
        val index = tempo.binarySearchBy(tick) { it.tick }.let { if (it < 0) -it-2 else it }
        return (samples[index] + (tick - tempo[index].tick) * scale(index)).roundToLong()
    }
    fun tick(frames: Long): Long {
        val index = samples.binarySearch(frames.toDouble()).let { if (it < 0) -it-2 else it }
        return (tempo[index].tick + (frames - samples[index]) / scale(index)).roundToLong()
    }
}

object Smf {
    private fun DataInputStream.vlq(): Int {
        var n = 0
        repeat(4) {
            val b = readUnsignedByte()
            n = n * 128 + (b and 127)
            if (b < 128) return n
        }
        error("MIDI VLQ")
    }
    private fun DataOutputStream.vlq(number: Long) {
        require(number in 0..0x0fffffffL)
        for (shift in 21 downTo 7 step 7) {
            if (number shr shift > 0) writeByte(128 or ((number shr shift).toInt() and 127))
        }
        writeByte(number.toInt() and 127)
    }
    private fun DataInputStream.skipBytesFully(n: Int) {
        var left = n
        while (left > 0) {
            val skipped = skipBytes(left)
            if (skipped == 0) { readUnsignedByte(); left-- } else left -= skipped
        }
    }
    private class Lane {
        val pending = mutableMapOf<Int, ArrayDeque<Pair<Long,Int>>>()
        val notes = mutableListOf<Note>()
        val cc = mutableListOf<Control>()
        var program = 0
        fun off(tick: Long, key: Int) {
            val (start, velocity) = pending[key]?.removeFirstOrNull() ?: return
            notes += Note(start, key, max(1, tick-start), velocity)
        }
    }
    fun read(stream: InputStream): List<Part> {
        val src = DataInputStream(stream.buffered())
        require(src.readInt() == 0x4d546864) { "MThd" }
        val header = src.readInt()
        require(header >= 6 && src.readUnsignedShort() in 0..1) { "SMF 0/1" }
        val count = src.readUnsignedShort()
        val ppq = src.readUnsignedShort()
        require(ppq in 1..32767) { "SMPTE" }
        src.skipBytesFully(header-6)
        val tempos = sortedMapOf(0L to 500000)
        val parts = mutableListOf<Part>()
        repeat(count) { track ->
            require(src.readInt() == 0x4d54726b) { "MTrk" }
            var remaining = src.readInt()
            require(remaining >= 0)
            val data = DataInputStream(object : InputStream() {
                override fun read(): Int {
                    if (remaining <= 0) return -1
                    remaining--
                    return src.readUnsignedByte()
                }
            })
            var tick = 0L
            var running = 0
            var name = "MIDI ${track+1}"
            val lanes = sortedMapOf<Int, Lane>()
            while (remaining > 0) {
                tick += data.vlq()
                val code = data.readUnsignedByte()
                if (code >= 240) {
                    running = 0
                    require(code == 255 || code == 240 || code == 247)
                    val meta = if (code == 255) data.readUnsignedByte() else -1
                    val len = data.vlq()
                    require(len <= remaining)
                    when {
                        meta == 81 && len == 3 -> {
                            val us = (data.readUnsignedByte() shl 16) + data.readUnsignedShort()
                            require(us > 0)
                            tempos[tick] = us
                        }
                        meta == 3 && len in 1..1024 -> name = ByteArray(len).also(data::readFully).decodeToString()
                        meta == 47 -> { data.skipBytesFully(remaining); break }
                        else -> data.skipBytesFully(len)
                    }
                    continue
                }
                if (code >= 128) running = code
                require(running in 128..239)
                val lane = lanes.getOrPut(running and 15) { Lane() }
                val status = running shr 4
                val a = if (code < 128) code else data.readUnsignedByte()
                val b = if (status in 12..13) 0 else data.readUnsignedByte()
                require(a < 128 && b < 128)
                when (status) {
                    8 -> lane.off(tick,a)
                    9 -> if (b == 0) lane.off(tick,a) else lane.pending.getOrPut(a) { ArrayDeque() }.add(tick to b)
                    11 -> lane.cc += Control(tick,a,b)
                    12 -> if (lane.notes.isEmpty() && lane.pending.isEmpty()) lane.program = a
                    14 -> lane.cc += Control(tick,128,a + b*128)
                }
            }
            for ((channel,lane) in lanes) {
                for ((key,queue) in lane.pending) while (queue.isNotEmpty()) lane.off(tick,key)
                if (lane.notes.isNotEmpty()) parts += Part(
                    name,channel,ppq,notes = lane.notes.sortedBy { it.tick }, controls = lane.cc,
                    patch = closestPatch(lane.program), drums = channel == 9
                )
            }
        }
        require(parts.isNotEmpty()) { "MIDI ∅" }
        val tempo = tempos.map { Tempo(it.key,it.value) }
        return parts.map { it.copy(tempo = tempo) }
    }
    private data class Event(val t: Long, val order: Int, val bytes: ByteArray)
    fun write(parts: List<Part>, stream: OutputStream, format: Int) {
        require(format in 0..1)
        val first = parts.first()
        require(parts.all { it.ppq == first.ppq && it.tempo == first.tempo })
        val dst = DataOutputStream(stream.buffered())
        dst.writeInt(0x4d546864)
        dst.writeInt(6)
        dst.writeShort(format)
        dst.writeShort(if (format == 0) 1 else parts.size+1)
        dst.writeShort(first.ppq)
        val events = mutableListOf<Event>()
        fun track() {
            val buf = ByteArrayOutputStream()
            val out = DataOutputStream(buf)
            var cursor = 0L
            for (event in events.sortedWith(compareBy({ it.t }, { it.order }))) {
                out.vlq(event.t-cursor)
                out.write(event.bytes)
                cursor = event.t
            }
            out.writeInt(0x00ff2f00)
            dst.writeInt(0x4d54726b)
            dst.writeInt(buf.size())
            buf.writeTo(dst)
            events.clear()
        }
        fun event(t: Long, order: Int, vararg bytes: Int) {
            events += Event(t,order,ByteArray(bytes.size) { bytes[it].toByte() })
        }
        for ((t,u) in first.tempo) event(t,0,255,81,3,u shr 16,u shr 8,u)
        if (format == 1) track()
        for (part in parts) {
            val channel = part.channel
            if (format == 1) {
                val name = part.name.take(28).encodeToByteArray()
                events += Event(0,0,byteArrayOf(-1,3,name.size.toByte()) + name)
            }
            event(0,0,192+channel,part.patch.gm)
            for ((tick,key,len,vel) in part.notes) {
                event(tick,3,144+channel,key,vel)
                event(tick+len,2,128+channel,key,0)
            }
            for ((tick,id,value) in part.controls) {
                if (id == 128) event(tick,1,224+channel,value and 127,value shr 7)
                else event(tick,1,176+channel,id,value)
            }
            if (format == 1) track()
        }
        if (format == 0) track()
        dst.flush()
    }
}
