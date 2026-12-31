package studio.smoky.music

import kotlinx.serialization.Serializable
import studio.smoky.RATE
import studio.smoky.sourceFile
import java.io.*
import java.nio.*
import kotlin.math.*

@Serializable enum class Wave { Sine, Triangle, Saw, Square, Pulse, Noise, FM, Glass, Hammer, Tine, Chime, Bar, Reed, Horn, Drawbar, Vowel, Breath, StringLoopWave, Wavetable }
@Serializable data class Patch(
    val name: String, val category: String, val gm: Int,
    val wave: Wave, val second: Wave = Wave.Sine, val mix: Float = .23f,
    val interval: Int = 0, val detune: Float = 0f, val attack: Float = .004f,
    val decay: Float = .7f, val sustain: Float = .17f, val release: Float = .24f,
    val cutoff: Float = 7200f, val resonance: Float = .15f, val filter: Int = 0,
    val fm: Float = 1.8f, val lfo: Float = 0f, val lfoHz: Float = 4f, val width: Float = .25f,
    val voices: Int = 32, val glide: Float = 0f, val lfoGain: Float = 0f, val lfoFilter: Float = 0f
)

val library = listOf(
    Patch("Velvet Tines","Keys",4,Wave.FM,Wave.Triangle,.24f,12,4f,decay=1.6f,release=.45f,cutoff=3800f),
    Patch("After Hours","Keys",5,Wave.Triangle,Wave.FM,.33f,0,9f,decay=1.2f,sustain=.26f,cutoff=2600f,lfo=.12f),
    Patch("Felt","Keys",0,Wave.Sine,Wave.Triangle,.42f,12,2f,decay=.92f,sustain=.06f,cutoff=2000f),
    Patch("Upright","Keys",1,Wave.Triangle,Wave.FM,.45f,0,-6f,decay=1.7f,release=.33f,fm=3.1f),
    Patch("Dusty Clav","Keys",7,Wave.Pulse,Wave.Saw,.2f,12,decay=.23f,sustain=.08f,cutoff=2350f),
    Patch("Reed Wheel","Organ",16,Wave.Sine,Wave.Sine,.39f,19,sustain=.95f,release=.08f,lfo=.18f),
    Patch("Cathedral","Organ",19,Wave.Triangle,Wave.Glass,.28f,-12,-4f,.12f,sustain=1f,release=1.2f),
    Patch("Sub","Bass",38,Wave.Sine,Wave.Triangle,.12f,12,sustain=.9f,cutoff=880f,voices=1),
    Patch("Round Bass","Bass",32,Wave.Triangle,Wave.Pulse,.16f,0,decay=.37f,sustain=.25f,cutoff=1200f),
    Patch("Acid","Bass",39,Wave.Saw,Wave.Square,.27f,-12,decay=.22f,sustain=.35f,cutoff=1750f,resonance=.79f,voices=1),
    Patch("Pick","Bass",34,Wave.FM,Wave.Square,.35f,12,attack=.001f,decay=.4f,sustain=.11f,cutoff=1700f,fm=4f),
    Patch("Honey","Lead",80,Wave.Square,Wave.Triangle,.29f,7,5f,.03f,sustain=.85f,cutoff=3200f,lfo=.26f),
    Patch("Two Saws","Lead",81,Wave.Saw,Wave.Saw,.5f,0,-13f,sustain=.88f,cutoff=4600f),
    Patch("Signal","Lead",87,Wave.Pulse,Wave.Sine,.35f,-12,4f,sustain=.79f,cutoff=2650f,resonance=.54f,width=.1f),
    Patch("Amber Strings","Pad",48,Wave.Saw,Wave.Saw,.46f,12,11f,.24f,1f,.68f,.9f,2300f,lfo=.16f),
    Patch("Winter Air","Pad",89,Wave.Glass,Wave.Noise,.14f,attack=.54f,sustain=.88f,release=1.7f,cutoff=2200f,lfo=.38f),
    Patch("Fog","Pad",91,Wave.Triangle,Wave.FM,.28f,7,-9f,.38f,sustain=.78f,release=2f,cutoff=900f,fm=3f,lfo=.15f),
    Patch("Nylon","Pluck",24,Wave.Triangle,Wave.Pulse,.12f,12,2f,decay=.73f,sustain=.02f,cutoff=2450f),
    Patch("Copper Wire","Pluck",26,Wave.Saw,Wave.FM,.6f,0,5f,decay=.24f,sustain=.19f,cutoff=1880f,fm=5f),
    Patch("Music Box","Bell",10,Wave.Glass,Wave.Sine,.42f,24,7f,decay=.62f,sustain=0f,release=.67f),
    Patch("Vibes","Bell",11,Wave.Sine,Wave.FM,.29f,12,-4f,decay=1.2f,sustain=0f,release=.78f,lfo=.21f),
    Patch("Kalimba","Bell",108,Wave.FM,Wave.Sine,.43f,19,decay=.44f,sustain=.01f,release=.27f,fm=2.8f),
    Patch("Flute","Wind",73,Wave.Sine,Wave.Noise,.035f,attack=.06f,sustain=.82f,cutoff=2100f,lfo=.43f),
    Patch("Muted Brass","Wind",59,Wave.Saw,Wave.Pulse,.37f,0,8f,.08f,sustain=.63f,cutoff=2400f,resonance=.31f)
) + extendedSounds

fun closestPatch(gm: Int) = library.minBy { abs(it.gm-gm) }

@Serializable data class Slice(
    val source: String, val from: Long, val until: Long,
    val reverse: Boolean = false, val pitch: Int = 0, val mode: Int = 0,
    val choke: Int = 0, val gain: Float = 1f, val cents: Int = 0,
    val loopStart: Long = 0, val loopEnd: Long = 0
) // mode 0 = one shot, 1 = gated, 2 = loop

private val table = DoubleArray(4096) { sin(it * PI / 2048) }
internal fun sine(x: Double) = table[(x * 4096).toInt() and 4095]
internal fun osc(w: Wave, p: Double, fm: Double, pulse: Float, noise: Double): Double = when (w) {
    Wave.Sine -> sine(p)
    Wave.Triangle -> 1 - abs(p - .5) * 4
    Wave.Saw -> p*2-1
    Wave.Square -> if (p < .5) -1.0 else 1.0
    Wave.Pulse -> if (p < pulse) 1.0-pulse else -pulse.toDouble()
    Wave.Noise -> noise
    Wave.FM -> sine(p + fm * sine(p*2) / (PI*2))
    Wave.Glass -> .63*sine(p)+.22*sine(3*p)+.15*sine(7*p)
    else -> error("Requires a stateful oscillator")
}

/** A page belongs to a voice so concurrent pads can scan the same file independently. */
private class Reader(dir: File, val s: Slice): Closeable {
    private val file = RandomAccessFile(sourceFile(dir,s.source),"r")
    private val page = ByteBuffer.allocate(8192).order(ByteOrder.LITTLE_ENDIAN)
    private var start = -1L
    private var end = -1L
    init {
        if (s.from < 0 || s.until <= s.from || s.until > file.length()/8 || s.pitch !in -144..144 || s.cents !in -200..200) {
            close()
            error("Sample bounds")
        }
    }
    fun get(offset: Long, channel: Int): Double {
        val frame = if (s.reverse) s.until-1-offset else s.from+offset
        if (frame < start || frame >= end) {
            start = frame/1024*1024
            end = min(start+1024,s.until)
            file.seek(start*8)
            file.readFully(page.array(),0,((end-start)*8).toInt())
        }
        return page.getFloat(((frame-start)*8).toInt() + 4*channel).toDouble()
    }
    override fun close() = file.close()
}

internal class Voice(
    dir: File, val key: Int, val velocity: Int, val patch: Patch, val slice: Slice?, drums: Boolean, previous: Int? = null
) : Closeable {
    private val sample = slice?.let { Reader(dir,it) }
    private val drum = drums && sample == null
    private val delta = if (sample == null) 440.0 * 2.0.pow((key-69)/12.0)/RATE else 2.0.pow((sample.s.pitch+sample.s.cents/100.0)/12.0)
    private var glide = if (previous != null && patch.glide>0f && !drum && sample==null) 2.0.pow((previous-key)/12.0) else 1.0
    private val glideStep = exp(-6.0/max(1.0,patch.glide*RATE.toDouble()))
    private val detune = 2.0.pow((patch.interval + patch.detune/100.0)/12)
    private val freq = 2*sin(PI * patch.cutoff.coerceIn(30f,7400f)/RATE)
    private var modFreq = freq
    private val damping = 1.1 - patch.resonance.coerceIn(0f,1f)*.9
    private val level = velocity/127.0 * (slice?.gain ?: if (drum) .6f else .24f)
    private val oneShot = slice?.mode == 0 || drum
    private var seed = key+1
    private val oscA = Tone(patch.wave,key,velocity,patch.width)
    private val oscB = Tone(patch.second,key+patch.interval,velocity,patch.width)
    private var p = 0.0
    private var q = 0.0
    private var age = 0L
    private var released = -1L
    private var atRelease = 0.0
    private var env = 0.0
    private val low = DoubleArray(2)
    private val band = DoubleArray(2)
    var finished = false
        private set
    var deferred = false
    val choke get() = slice?.choke ?: if (drum && key in listOf(42,44,46)) 1 else 0
    private fun filtered(x: Double,c: Int): Double {
        low[c] += modFreq*band[c]
        val high = x-low[c]-damping*band[c]
        band[c] += modFreq*high
        return when(patch.filter) { 1 -> high; 2 -> band[c]; else -> low[c] }
    }
    internal fun filterSample(x: Double) = filtered(x,0)
    fun release() {
        if (!oneShot && released < 0) { released = age; atRelease = env }
    }
    private fun percussion(t: Double, noise: Double): Double {
        val kind = when (key) { 35,36 -> 0; 38,40 -> 1; 42,44,46 -> 2; 39 -> 3; else -> 4 }
        val tail = when (kind) { 0 -> 9; 1 -> 17; 2 -> if (key == 46) 8 else 46; 3 -> 21; else -> 13 }
        val amp = exp(-t*tail)
        if (amp < .0001) finished = true
        return amp * when (kind) {
            0 -> sine(51*t+1.6*(1-exp(-49*t)))
            1 -> .5*sine(178*t)+.64*noise
            2 -> .38*noise + .1*sine(6317*t)
            3 -> noise * if (t < .04 && (t*210).toInt()%2 == 0) .2 else 1.0
            else -> sine(95*t*2.0.pow((key-40)/16.0)+.21*noise)
        }
    }

    fun add(out: FloatArray, index: Int, bend: Double, mod: Double, gain: Double) {
        val t = age.toDouble()/RATE
        seed = 1664525*seed+1013904223
        val noise = seed/2147483648.0
        env = when {
            oneShot -> 1.0
            released >= 0 -> atRelease * (1-(age-released)/max(1.0,patch.release.toDouble()*RATE))
            t < patch.attack -> t/patch.attack
            else -> patch.sustain + (1-patch.sustain)*max(0.0,1-(t-patch.attack)/max(.001,patch.decay.toDouble()))
        }
        if (env <= 0 && age > 0) { finished = true; return }
        val lfo=sine(t*patch.lfoHz)
        val step = delta * bend * glide * (1+.025*(patch.lfo+mod)*lfo)
        if (glide!=1.0) glide=1+(glide-1)*glideStep
        if (patch.lfoFilter!=0f) modFreq=freq*(1-patch.lfoFilter*(.5+.5*lfo))
        val left: Double
        val right: Double
        if (sample != null) {
            val size = sample.s.until-sample.s.from
            val end = if (sample.s.mode == 2 && sample.s.loopEnd in 1..size) sample.s.loopEnd else size
            if (p >= end) {
                if (sample.s.mode != 2) { finished = true; return }
                val start = sample.s.loopStart.coerceIn(0L,end-1)
                p = start + (p-start) % (end-start)
            }
            val a = p.toLong()
            val b = min(a+1,size-1)
            val u = p-a
            left = sample.get(a,0)*(1-u)+sample.get(b,0)*u
            right = sample.get(a,1)*(1-u)+sample.get(b,1)*u
            p += step
        } else if (drum) {
            left = percussion(t,noise)
            right = left
        } else {
            val fm = patch.fm*env*velocity/127
            left = (1-patch.mix)*oscA.sample(p,step,fm,patch.width,noise) +
                patch.mix*oscB.sample(q,step*detune,fm,patch.width,-noise)
            right = left
            p += step
            q += step*detune
            p -= floor(p)
            q -= floor(q)
        }
        val amp = gain * level * env * (1-patch.lfoGain*(.5+.5*lfo))
        out[index] += (amp*filtered(left,0)).toFloat()
        out[index+1] += (amp*filtered(right,1)).toFloat()
        age++
    }
    override fun close() { sample?.close() }
}
