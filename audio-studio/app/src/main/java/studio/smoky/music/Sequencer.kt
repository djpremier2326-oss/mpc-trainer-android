package studio.smoky.music

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import studio.smoky.Clip
import studio.smoky.sourceFile
import studio.smoky.RATE
import studio.smoky.uid
import java.io.*
import java.nio.*
import kotlin.math.*

internal val scoreJson = Json { ignoreUnknownKeys = true; encodeDefaults = true }

internal fun String.score(): Part {
    val part = scoreJson.decodeFromString<Part>(this)
    Clock(part.ppq,part.tempo)
    require(part.channel in 0..15 && part.crush in 1..64 && part.loopBeats >= 0)
    require(part.notes.all { it.tick >= 0 && it.key in 0..127 && it.velocity in 1..127 && it.length > 0 && it.tick + it.length > 0 })
    require(part.controls.all { it.tick >= 0 && it.cc in 0..128 && it.value in 0..if (it.cc == 128) 16383 else 127 })
    require(part.pads.values.all { it.from >= 0 && it.from < it.until && it.pitch in -48..48 })
    return part
}

/** One worker owns all voices, including sample readers. No access from the device callback. */
internal class Rack(private val dir: File, val part: Part): Closeable {
    private val voices = ArrayList<Voice>()
    private var previous: Int? = null
    private var bend = 1.0
    private var mod = 0.0
    private var expression = 1.0
    private var volume = 1.0
    private var sustain = false
    private var seed = 41
    private var heldL = 0f
    private var heldR = 0f
    val silent get() = voices.isEmpty()
    fun control(cc: Int,value: Int) {
        when (cc) {
            1 -> mod = value/127.0
            7 -> volume = value/127.0
            11 -> expression = value/127.0
            64 -> {
                sustain = value >= 64
                if (!sustain) voices.filter { it.deferred }.forEach { it.release() }
            }
            120,123 -> close()
            128 -> bend = 2.0.pow((value-8192)/49152.0)
        }
    }

    fun trigger(key: Int,vel: Int,config: Part = part): List<Voice> {
        val fixed = config.pads[key]
        val regions = if (fixed==null) config.zones.mapNotNull { it.match(key,vel) } else emptyList()
        if (fixed==null && config.zones.isNotEmpty() && regions.isEmpty()) return emptyList()
        val slice = fixed ?: regions.firstOrNull()
        val patch = if (config.split>0 && key>=config.split) config.layer ?: config.patch else config.patch
        val first = Voice(dir,key,vel,patch,slice,config.drums,previous)
        previous=key
        if (first.choke > 0) {
            for (i in voices.lastIndex downTo 0) if (voices[i].choke == first.choke) voices.removeAt(i).close()
        }
        val active = mutableListOf(first)
        try {
            for (i in 1 until regions.size) active += Voice(dir,key,vel,config.patch,regions[i],false)
        } catch (e: Throwable) {
            active.forEach { it.close() }
            throw e
        }
        config.layer?.let { if (slice == null && !config.drums && config.split==0) active += Voice(dir,key,vel,it,null,false) }
        while (voices.size >= config.patch.voices.coerceIn(1,128) * active.size) voices.removeAt(0).close()
        voices.addAll(active)
        return active
    }

    fun off(active: List<Voice>) {
        for (voice in active) if (sustain) voice.deferred = true else voice.release()
    }

    fun sample(frame: Long, out: FloatArray, index: Int) {
        val step = if (part.wow == 0f) bend else bend * (1.0 + .009*part.wow*sin(frame*.00043))
        for (i in voices.lastIndex downTo 0) {
            val voice = voices[i]
            voice.add(out,index,step,mod,expression*volume)
            if (voice.finished) voices.removeAt(i).close()
        }
        if (frame % part.crush == 0L) {
            heldL = color(out[index])
            heldR = color(out[index+1])
        }
        out[index] = heldL
        out[index+1] = heldR
    }

    private fun color(x: Float): Float {
        seed = 1664525*seed+1013904223
        val input = x + part.noise*(seed/2147483648f)
        if (part.drive == 0f) return input
        return tanh(input*(1+part.drive*6))/(1+part.drive*2)
    }

    override fun close() {
        for (voice in voices) voice.close()
        voices.clear()
    }
}

private data class Event(val frame: Long, val order: Int, val index: Int)
internal class SequenceReader(dir: File, val part: Part): Closeable {
    private val clock = Clock(part.ppq,part.tempo)
    private val rack = Rack(dir,part)
    private val events = buildList {
        for ((i,note) in part.notes.withIndex()) {
            val start = clock.frame(note.tick)
            add(Event(start,2,i))
            add(Event(max(start+1,clock.frame(note.tick+note.length)),1,i))
        }
        for ((i,c) in part.controls.withIndex()) add(Event(clock.frame(c.tick),0,i))
    }.sortedWith(compareBy({ it.frame }, { it.order }))
    private val active = mutableMapOf<Int,List<Voice>>()
    private var idx = 0
    private val limit = if (part.loopBeats > 0) clock.frame(part.loopBeats.toLong()*part.ppq) else Long.MAX_VALUE
    var frame = 0L
        private set
    val tick get() = clock.tick(frame)
    fun read(out: FloatArray): Int {
        out.fill(0f)
        for (i in 0 until out.size/2) {
            if (frame >= limit || (limit == Long.MAX_VALUE && idx >= events.size && rack.silent)) return i
            while (idx < events.size && events[idx].frame <= frame) {
                val e = events[idx++]
                when (e.order) {
                    0 -> part.controls[e.index].let { rack.control(it.cc,it.value) }
                    1 -> active.remove(e.index)?.let(rack::off)
                    2 -> part.notes[e.index].let { active[e.index] = rack.trigger(it.key,it.velocity) }
                }
                if (idx == events.size) rack.control(64,0)
            }
            rack.sample(frame,out,i*2)
            if (limit != Long.MAX_VALUE) {
                val edge = min(frame,limit-1-frame)
                if (edge < 96) {
                    out[i*2] *= edge / 96f
                    out[i*2+1] *= edge / 96f
                }
            }
            frame++
        }
        return out.size/2
    }
    override fun close() = rack.close()
}

internal fun renderScore(dir: File, part: Part, check: () -> Unit = {}): Clip {
    require(part.notes.isNotEmpty())
    val id = uid()
    val pcm = sourceFile(dir,id)
    try {
        SequenceReader(dir,part).use { seq ->
            pcm.outputStream().buffered().use { out ->
                val samples = FloatArray(4096)
                val page = ByteBuffer.allocate(samples.size*4).order(ByteOrder.LITTLE_ENDIAN)
                val floats = page.asFloatBuffer()
                while (true) {
                    check()
                    val frames = seq.read(samples)
                    if (frames == 0) break
                    floats.position(0)
                    floats.put(samples,0,frames*2)
                    out.write(page.array(),0,frames*8)
                }
            }
            require(seq.frame > 0)
            return Clip(source=id, name=part.name,length=seq.frame,midi=scoreJson.encodeToString(part))
        }
    } catch (failure: Throwable) {
        pcm.delete()
        throw failure
    }
}
