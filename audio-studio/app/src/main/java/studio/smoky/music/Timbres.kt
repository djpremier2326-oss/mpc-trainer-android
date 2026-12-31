package studio.smoky.music

import studio.smoky.RATE
import studio.smoky.music.Wave.*
import kotlin.math.*

/** A short waveguide, struck with a deterministic noise burst and damped on every round trip. */
internal class StringLoop(private val key: Int, private val velocity: Int, brightness: Float) {
    private val string = DoubleArray((2.0*RATE/(440*2.0.pow((key.coerceIn(0,127)-69)/12.0))).toInt()+8)
    private var cursor = 0
    private var last = 0.0
    private val weight = .19 + .52*brightness.coerceIn(0f,1f)
    private val feedback = .995 - max(0,60-key)*.0005
    private var filled = false
    fun sample(step: Double,noise: Double): Double {
        val delay = (1/step-(1-weight)).coerceIn(2.0,string.size-2.0)
        val whole = delay.toInt()
        val frac = delay-whole
        var a = cursor-whole
        if (a<0) a+=string.size
        val b = if (a==0) string.lastIndex else a-1
        val x = string[a]+(string[b]-string[a])*frac
        if (cursor>=whole) filled=true
        val y = if (filled) feedback*(weight*x+(1-weight)*last) else noise*(.7+velocity/340.0)
        last=x
        string[cursor]=y
        if (++cursor==string.size) cursor=0
        return y
    }
}

/** Additional oscillator families. Ratios are independent synthesis choices, with no external recordings. */
internal class Tone(private val wave: Wave,key: Int, velocity: Int, width: Float) {
    private val string = if (wave==StringLoopWave) StringLoop(key,velocity,width) else null
    private var cycles = 0.0
    private var decay = 1.0
    private val factor = exp(-1.0/(RATE*(.035 + .48*width)))
    private val partials: DoubleArray? = if (wave==Vowel || wave==Breath) {
        val hz = 440*2.0.pow((key-69)/12.0)
        val centers = if (wave==Vowel) doubleArrayOf(340.0+width*470,1700.0-width*620,2680.0)
            else doubleArrayOf(450.0,2100.0+width*1400)
        val spectrum = DoubleArray(24) { i ->
            val freq=(i+1)*hz
            if (freq>18000) 0.0 else centers.sumOf { formant ->
                exp(-((freq-formant)/(110+formant*.08)).pow(2))
            }/(i+1).toDouble().pow(.65)
        }
        spectrum[0]+=.18
        val scale = .96/spectrum.sum()
        DoubleArray(1024) { n ->
            var v = 0.0
            for (i in spectrum.indices) v+=spectrum[i]*sine(n*(i+1)/1024.0)
            v*scale
        }
    } else null

    fun sample(p: Double,step: Double,fm: Double,width: Float,noise: Double): Double {
        cycles=(cycles+step)%1000
        decay*=factor
        return when (wave) {
            Hammer -> .53*sine(p)+.21*sine(cycles*2.002)+.11*sine(cycles*3.012)+
                .1*decay*sine(cycles*5.051)+.05*noise*decay.pow(11)
            Tine -> .71*sine(p+.08*decay*sine(cycles*3.984))+.24*decay*sine(7*p)+.05*noise*decay.pow(6)
            Chime -> .46*sine(p)+.25*sine(cycles*2.717)+decay*(.19*sine(cycles*5.431)+.1*sine(cycles*8.112))
            Bar -> .73*sine(p)+.19*decay*sine(cycles*3.989)+.08*decay*decay*sine(cycles*9.212)
            Reed -> .6*sine(p)+.2*sine(p*3)+.12*sine(p*5)+.08*sine(p*7)
            Horn -> .66*sine(p+fm*.044*sine(p))+.19*sine(2*p)+.09*sine(4*p)+.06*sine(5*p)
            Drawbar -> .35*sine(p)+.19*sine(2*p)+.23*sine(3*p)+.14*sine(4*p)+.09*sine(6*p)
            Vowel, Breath -> partials!![(p*1024).toInt() and 1023]+(if (wave==Breath) .07*noise else 0.0)
            StringLoopWave -> string!!.sample(step,noise)
            Wavetable -> {
                val a = sine(p)
                val b = sine(p + .14*sine(p*3) + .07*sine(p*5))
                val blend = (.5+.5*sine(cycles*.002))*.75+width*.25
                a + blend*(b-a)
            }
            else -> osc(wave,p,fm,width,noise)
        }
    }
}

internal val extendedSounds = listOf(
    Patch("Concert Lid","Keys",0,Hammer,Tine,.22f,12,2f,.002f,2.4f,.12f,.58f,5600f,width=.45f),
    Patch("Tin Saloon","Keys",3,Hammer,Hammer,.46f,0,21f,.001f,1.3f,.04f,.28f,5300f,width=.17f),
    Patch("Night Practice","Keys",2,Hammer,Sine,.35f,0,0f,.017f,1.6f,.03f,.32f,1570f),
    Patch("Alley Amp","Keys",5,Tine,Pulse,.14f,0,5f,.003f,.85f,.18f,.18f,2160f,.42f,width=.13f),
    Patch("Neo Circuit","Keys",6,Tine,FM,.32f,7,-4f,.002f,1.95f,.25f,.62f,3850f,fm=4.2f,lfo=.12f,width=.64f),
    Patch("Jazz Combo","Organ",17,Drawbar,Sine,.26f,-12,attack=.011f,sustain=.94f,release=.049f,cutoff=4500f,lfo=.22f,lfoHz=5.8f),
    Patch("Gospel Rise","Organ",18,Drawbar,Reed,.55f,12,9f,.026f,sustain=1f,release=.19f,cutoff=4100f,lfo=.37f,lfoHz=6.4f,lfoGain=.26f),
    Patch("Chapel Pipes","Organ",20,Breath,Drawbar,.58f,19,-6f,.14f,sustain=.92f,release=.87f,cutoff=3700f,width=.66f),
    Patch("Rooftop","Guitar",25,StringLoopWave,Hammer,.28f,12,5f,.001f,.97f,.11f,.3f,4800f,width=.61f),
    Patch("Jazz Hollow","Guitar",26,StringLoopWave,Triangle,.49f,0,0f,.003f,.71f,.06f,.19f,1550f,.32f,width=.45f),
    Patch("Funk Scratch","Guitar",28,StringLoopWave,Pulse,.38f,12,0f,.001f,.135f,.01f,.04f,720f,.26f,1,width=.84f),
    Patch("Palm Mute","Guitar",27,StringLoopWave,Sine,.34f,0,0f,.002f,.21f,0f,.06f,1180f,.31f,width=.2f),
    Patch("Amp Ribbon","Guitar",29,Saw,FM,.52f,7,3f,.021f,1.8f,.55f,.34f,2900f,fm=4.3f,lfo=.3f),
    Patch("Contrabass","Bass",43,StringLoopWave,Triangle,.64f,0,0f,.019f,.88f,.1f,.16f,870f,.44f,width=.32f),
    Patch("Fretless Slide","Bass",35,Tine,Sine,.66f,0,0f,.045f,.62f,.35f,.2f,1230f,.51f,lfo=.14f,voices=1,glide=.18f),
    Patch("Thumb Snap","Bass",36,StringLoopWave,FM,.51f,0,7f,.001f,.29f,.08f,.1f,2700f,.31f,fm=3.7f,width=.94f),
    Patch("Low Pressure","Bass",39,Sine,FM,.28f,-12,0f,.008f,1.3f,.54f,.24f,460f,fm=.8f,voices=1),
    Patch("Bow Silk","Strings",40,Saw,Reed,.27f,0,6f,.14f,1.5f,.8f,.42f,3900f,.29f,lfo=.5f,lfoHz=5.2f),
    Patch("Viola Dusk","Strings",41,Horn,Saw,.44f,0,-8f,.22f,.85f,.66f,.55f,2140f,.39f,lfo=.3f),
    Patch("Rosin Cello","Strings",42,Saw,Breath,.59f,0,-3f,.12f,.64f,.81f,.23f,1470f,.34f,lfo=.23f,width=.22f),
    Patch("Pizzicato","Strings",45,StringLoopWave,Bar,.3f,0,0f,.003f,.32f,0f,.19f,2050f,.12f,width=.46f),
    Patch("Riverside Harp","Strings",46,StringLoopWave,Glass,.35f,12,1f,.002f,1.39f,0f,.91f,5000f,width=.6f),
    Patch("Open Trumpet","Brass",56,Horn,Saw,.3f,0,-6f,.048f,1.2f,.76f,.19f,4900f,.2f,fm=6f,lfo=.15f),
    Patch("Slide Brass","Brass",57,Horn,Triangle,.42f,0,4f,.067f,.82f,.81f,.14f,1770f,.4f,fm=2.2f),
    Patch("Horn Section","Brass",60,Horn,Horn,.5f,-12,12f,.18f,.69f,.76f,.39f,1450f,.28f,fm=3.7f),
    Patch("Wide Brass","Brass",61,Saw,Horn,.57f,7,16f,.093f,1.08f,.72f,.33f,3050f,.3f,fm=4.5f),
    Patch("Alto Noir","Wind",65,Reed,Horn,.34f,0,3f,.055f,.57f,.69f,.2f,2300f,.47f,lfo=.47f,lfoHz=5.5f),
    Patch("Clarinet","Wind",71,Reed,Breath,.1f,0,0f,.04f,.73f,.84f,.12f,3720f,.22f,lfo=.12f),
    Patch("Oud","World",105,StringLoopWave,StringLoopWave,.46f,0,13f,.002f,.68f,.03f,.28f,2210f,.49f,width=.62f),
    Patch("Sitar","World",104,StringLoopWave,Pulse,.42f,7,6f,.001f,1.4f,.14f,.54f,2870f,.77f,width=.13f),
    Patch("Qanun","World",15,StringLoopWave,Tine,.31f,12,-9f,.001f,.92f,.01f,.38f,4820f,.35f,width=.8f),
    Patch("Ney","World",75,Breath,Sine,.54f,0,5f,.11f,1f,.71f,.24f,2110f,.3f,lfo=.39f,width=.25f),
    Patch("Duduk","World",69,Reed,Vowel,.36f,0,-3f,.093f,.77f,.78f,.36f,1250f,.47f,lfo=.56f,lfoHz=4.8f,width=.7f),
    Patch("Koto","World",107,StringLoopWave,Bar,.27f,12,0f,.005f,1.1f,.02f,.38f,5500f,.19f,width=.9f),
    Patch("Erhu","World",110,Saw,Vowel,.47f,0,5f,.14f,.89f,.72f,.17f,2670f,.51f,lfo=.7f,lfoHz=6f,width=.6f),
    Patch("Choir A","Vocal",52,Vowel,Vowel,.44f,0,16f,.34f,.83f,.77f,.8f,3900f,lfo=.25f,width=.94f),
    Patch("Choir O","Vocal",53,Vowel,Sine,.28f,-12,-6f,.22f,1.24f,.59f,1.35f,2200f,lfo=.16f,width=.13f),
    Patch("Vox Mist","Vocal",54,Breath,Vowel,.68f,7,9f,.58f,.8f,.88f,1.8f,3200f,lfo=.29f,width=.47f),
    Patch("Marimba","Bell",12,Bar,Sine,.24f,12,0f,.003f,.46f,0f,.31f,3780f,width=.14f),
    Patch("Clock Tower","Bell",14,Chime,Chime,.31f,-12,7f,.007f,2.4f,.12f,1.3f,7200f,width=.89f),
    Patch("Bronze Bowl","Bell",114,Chime,FM,.37f,0,3f,.049f,2.87f,.21f,2.49f,4200f,.31f,fm=1.14f,width=.65f),
    Patch("Soft Prism","Pad",88,Wavetable,Glass,.18f,7,0f,.41f,1.2f,.63f,1.21f,3500f,lfo=.24f),
    Patch("Abyss","Pad",95,Vowel,Wavetable,.6f,-12,-13f,1f,2.14f,.75f,2.3f,890f,.63f,lfo=.42f,lfoHz=.72f,lfoFilter=.74f),
    Patch("Cold Front","FX",96,Noise,Breath,.56f,0,0f,1.6f,.7f,.31f,1.7f,1490f,.67f,2,width=.25f),
    Patch("Radio Dust","FX",122,Noise,FM,.13f,19,0f,.17f,1.4f,.18f,.76f,4700f,.74f,1,fm=6f,lfo=.97f,lfoHz=9f,lfoGain=.54f,lfoFilter=.71f),
    Patch("Spectral Rise","FX",103,Wavetable,Chime,.24f,19,11f,1.2f,1.5f,.84f,1.86f,5900f,.54f,lfo=.38f),
    Patch("Glass Thread","Lead",82,Wavetable,FM,.35f,12,0f,.02f,.34f,.79f,.15f,4780f,fm=1.66f,voices=1,glide=.09f),
    Patch("Neon Reed","Lead",84,Pulse,Reed,.31f,-12,0f,.033f,.41f,.84f,.11f,2390f,.63f,width=.36f,voices=1)
)
