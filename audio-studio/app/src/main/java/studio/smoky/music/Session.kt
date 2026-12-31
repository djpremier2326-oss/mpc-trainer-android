package studio.smoky.music

import android.content.Context
import android.media.midi.MidiDeviceInfo
import android.os.SystemClock
import androidx.compose.runtime.*
import kotlinx.coroutines.*
import studio.smoky.Clip
import studio.smoky.RATE
import java.io.*
import kotlin.math.*

internal val noteNames = listOf("C","C♯","D","D♯","E","F","F♯","G","G♯","A","A♯","B")
internal fun pitchName(key: Int) = noteNames[key%12] + (key/12-1)
private val chords = listOf(listOf(0), listOf(0,4,7), listOf(0,3,7), listOf(0,4,7,11), listOf(0,3,7,10))
internal val qualities = listOf("","Maj","min","Maj7","min7")
internal val scales = listOf((0..11).toList(), listOf(0,2,4,5,7,9,11), listOf(0,2,3,5,7,8,10))

internal class Session(val en: Boolean, val dir: File, bpm: Int, val clip: Clip?,
                       initialTab: Int, val scope: CoroutineScope, val context: Context) {
    fun tr(ru: String, english: String) = if (en) english else ru
    var error by mutableStateOf("")
    private val edited = clip?.midi?.let { runCatching { it.score() }.onFailure { error = it.message ?: "MIDI" }.getOrNull() }
    val replacing = edited != null
    val prefs = context.getSharedPreferences("music",Context.MODE_PRIVATE)
    private val fresh = Part(tempo=listOf(Tempo(0,60_000_000/bpm.coerceIn(4,999))))
    var parts by mutableStateOf(listOf(edited ?: when (initialTab) {
        2 -> fresh.copy(name="Pads", drums=true, channel=9)
        3 -> clip?.let { fresh.audio(it) } ?: fresh
        else -> fresh
    }))
        private set
    var lane by mutableIntStateOf(0)
        private set
    var tab by mutableIntStateOf(initialTab)
    var page by mutableLongStateOf(0)
    var root by mutableIntStateOf(60)
    var selected by mutableIntStateOf(-1)
    var pad by mutableIntStateOf(36)
    var source by mutableStateOf(clip)
    var job by mutableStateOf<Job?>(null)
    var velocity by mutableIntStateOf(98)
    var length by mutableIntStateOf(1)
    var chord by mutableIntStateOf(0)
    var scale by mutableIntStateOf(0)
    var hold by mutableStateOf(false)
    var arp by mutableStateOf(false)
    var swing by mutableFloatStateOf(0f)
    var recording by mutableStateOf(false)
        private set
    var previewTick by mutableLongStateOf(-1L)
    val part get() = parts[lane]
    val start get() = page * 16 * part.step
    val selectedNote get() = part.notes.getOrNull(selected)
    val active = mutableStateMapOf<Int,Long>()
    private val arps = mutableMapOf<Int,Job>()
    private val gestures = mutableMapOf<Int,List<Int>>()
    private val pending = mutableMapOf<Int,Pair<Long,Int>>()
    private var startMs = 0L
    private var startTick = 0L
    private var clock = Clock(part.ppq,part.tempo)
    private val before = ArrayDeque<List<Part>>()
    private val after = ArrayDeque<List<Part>>()
    var canUndo by mutableStateOf(false)
    var canRedo by mutableStateOf(false)
    val audio = Audition(dir) { scope.launch { error = it } }
    var available by mutableStateOf(emptyList<MidiDeviceInfo>())
    var device by mutableIntStateOf(-1)
    var midiChannel by mutableIntStateOf(0)
    var monitor by mutableStateOf("")
    var learn by mutableStateOf(false)
    var learned by mutableIntStateOf(-1)
    var target by mutableIntStateOf(0)
    var profile by mutableStateOf("Default")
    val targets = listOf("Cutoff","Resonance","LFO","FM")
    fun chooseDevice(dev: MidiDeviceInfo?) {
        stop()
        learn=false
        if (dev == null) {
            midi?.disconnect()
            device=-1
            return
        }
        profile = dev.properties.getString(MidiDeviceInfo.PROPERTY_NAME) ?: "MIDI ${dev.id}"
        learned = prefs.getInt("cc.$profile",-1)
        target = prefs.getInt("target.$profile",0)
        midiChannel=prefs.getInt("channel.$profile",0)
        device=dev.id
        midi?.connect(dev)
    }
    fun saveProfile() {
        prefs.edit().putInt("cc.$profile",learned).putInt("target.$profile",target)
            .putInt("channel.$profile",midiChannel).apply()
    }
    private var lastClock = 0L
    private var pulses = 0
    var midi: MidiIn? = null

    init { focus() }

    fun attach() {
        midi = MidiIn(context,{ available = it },::receive,{
            device = -1
            monitor = tr("Отключено","Disconnected")
            stop()
        })
    }

    fun release() { stop(); midi?.close(); audio.close() }

    private fun focus() {
        selected = -1
        val first = part.notes.minByOrNull { it.tick }
        page = (first?.tick ?: 0)/(16*part.step)
        root = ((first?.key ?: if (part.drums) 36 else 60)/12*12).coerceIn(0,115)
    }
    fun switch(index: Int) { stop(); lane = index; focus() }
    fun imported(list: List<Part>) {
        stop()
        before.addLast(parts)
        after.clear()
        parts = list
        switch(0)
        syncHistory()
    }
    fun addLane() {
        val channel = (0..15).firstOrNull { c -> parts.none { it.channel == c } } ?: 0
        imported(parts + Part("MIDI ${parts.size+1}",channel,part.ppq,part.tempo))
        switch(parts.lastIndex)
    }
    fun change(p: Part, save: Boolean = true) {
        if (p === part || p == part) return
        if (save) before.addLast(parts)
        after.clear()
        parts = parts.toMutableList().also { it[lane] = p }
        syncHistory()
    }
    fun undo(redo: Boolean = false) {
        stop()
        val src = if (redo) after else before
        val dst = if (redo) before else after
        if (src.isEmpty()) return
        dst.addLast(parts)
        parts = src.removeLast()
        lane = lane.coerceAtMost(parts.lastIndex)
        focus()
        syncHistory()
    }
    private fun syncHistory() { canUndo = before.isNotEmpty(); canRedo = after.isNotEmpty() }

    fun background(task: suspend CoroutineScope.() -> Unit) {
        if (job != null) return
        stop()
        val pendingJob = scope.launch(start=CoroutineStart.LAZY) {
            try { task() }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { error = e.localizedMessage ?: "MIDI" }
            finally { job = null }
        }
        job = pendingJob
        pendingJob.start()
    }

    fun note(key: Int, tick: Long, size: Long = length * part.step, useChord: Boolean = true) {
        val add = (if (useChord) chordKeys(key) else listOf(key)).map { Note(tick,it,size,velocity) }
        selected = part.notes.size
        change(part.copy(notes=part.notes + add))
        for (n in add) audition(n.key)
    }

    fun updateNote(n: Note?) {
        if (selectedNote == null) return
        val notes = part.notes.toMutableList()
        if (n == null) { notes.removeAt(selected); selected = -1 } else notes[selected] = n
        change(part.copy(notes=notes))
    }

    fun audition(key: Int) {
        val token = SystemClock.elapsedRealtimeNanos()
        keyOn(key,velocity,token)
        scope.launch { delay(330); if (active[key] == token) keyOff(key) }
    }
    fun preview(p: Part = part) {
        stop()
        if (p.notes.isNotEmpty()) audio.play(p)
    }

    fun chordKeys(key: Int) = chords[chord].map { key+it }.filter { it in 0..127 }

    fun touch(key: Int, down: Boolean, isPad: Boolean = false) {
        if (down) {
            if (isPad) pad = key
            if (hold && key in gestures) { lift(key); return }
            if (!isPad && key%12 !in scales[scale]) return
            val keys = if (isPad) listOf(key) else chordKeys(key)
            gestures[key] = keys
            if (arp) {
                arps.remove(key)?.cancel()
                arps[key] = scope.launch {
                    var i = 0
                    while (isActive) {
                        val k = keys[i++ % keys.size]
                        keyOn(k,velocity)
                        val ms = (15000L/part.bpm.coerceAtLeast(1)).coerceAtLeast(10)
                        delay(ms*4/5)
                        keyOff(k)
                        delay(ms/5)
                    }
                }
            } else keys.forEach { keyOn(it,velocity) }
        } else if (!hold) lift(key)
    }

    private fun lift(key: Int) {
        arps.remove(key)?.cancel()
        gestures.remove(key)?.forEach { keyOff(it) }
    }

    fun keyOn(key: Int, vel: Int, token: Long = SystemClock.elapsedRealtimeNanos()) {
        if (key in active) keyOff(key)
        active[key] = token
        if (recording) pending[key] = now() to vel
        audio.on(key,vel,part)
    }
    fun keyOff(key: Int) {
        active.remove(key)
        audio.off(key)
        pending.remove(key)?.let { (tick,vel) ->
            val n = Note(tick,key,max(1,now()-tick),vel)
            change(part.copy(notes=part.notes+n))
        }
    }

    private fun now(): Long = clock.tick(clock.frame(startTick)+(SystemClock.elapsedRealtime()-startMs)*RATE/1000)
    fun record() {
        if (recording) { stop(); return }
        stop()
        clock = Clock(part.ppq,part.tempo)
        startTick = start
        startMs = SystemClock.elapsedRealtime()
        recording = true
    }
    fun stop() {
        arps.values.forEach { it.cancel() }
        arps.clear()
        gestures.clear()
        active.keys.toList().forEach { keyOff(it) }
        pending.clear()
        audio.stop()
        recording = false
    }

    fun control(id: Int,value: Int) {
        audio.cc(id,value,part)
        if (recording) change(part.copy(controls=part.controls+Control(now(),id,value)))
    }

    private fun receive(status: Int,a: Int,b: Int) {
        if (status >= 248) {
            if (status == 252) stop()
            if (status == 248 && ++pulses == 24) {
                val time = SystemClock.elapsedRealtime()
                if (lastClock > 0) monitor = "Clock  ${60000/max(1L,time-lastClock)} BPM"
                pulses = 0
                lastClock = time
            }
            return
        }
        val ch = 1 + (status and 15)
        if (midiChannel != 0 && ch != midiChannel) return
        val kind = status shr 4
        monitor = "CH $ch   " + when (kind) {
            8 -> "OFF ${pitchName(a)}"
            9 -> "ON ${pitchName(a)}  $b"
            10 -> "AT ${pitchName(a)}  $b"
            11 -> "CC $a   $b"
            12 -> "PC $a"
            13 -> "AT $a"
            else -> "Bend ${b*128+a-8192}"
        }
        when (kind) {
            8 -> keyOff(a)
            9 -> if (b == 0) keyOff(a) else keyOn(a,b)
            10 -> control(1,b)
            11 -> {
                if (learn) {
                    learned = a
                    saveProfile()
                    learn = false
                }
                if (a == learned) {
                    val patch = when (target) {
                        1 -> part.patch.copy(resonance=b/127f)
                        2 -> part.patch.copy(lfo=b/127f)
                        3 -> part.patch.copy(fm=8f*b/127f)
                        else -> part.patch.copy(cutoff=80f+57f*b)
                    }
                    change(part.copy(patch=patch),false)
                }
                control(a,b)
            }
            12 -> change(part.copy(patch=closestPatch(a),zones=emptyList()))
            13 -> control(1,a)
            14 -> control(128,b*128+a)
        }
    }
}

internal fun Part.audio(c: Clip) = copy(
    name = c.name, pads = mapOf(36 to Slice(c.source,c.offset,c.offset+c.length,c.reverse)),
    notes = listOf(Note(0,36,step,127)), drums=true, channel=9
)
