package studio.smoky.music

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.CreateDocument
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.foundation.layout.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import studio.smoky.*
import java.io.*
import java.util.zip.*
import kotlin.math.*
import kotlin.random.Random

internal fun Part.humanized(random: Random = Random.Default) = copy(notes=notes.map {
    val jitter = max(1,step/12)
    it.copy(tick=max(0,it.tick+random.nextLong(-jitter,jitter+1)),velocity=(it.velocity+random.nextInt(-8,9)).coerceIn(1,127))
})

private data class Recipe(val name: String, val drive: Float, val crush: Int, val noise: Float, val wow: Float, val patch: Int)
private val recipes = listOf(
    Recipe("Smoky Soul",.22f,2,.002f,.21f,1),
    Recipe("Dusty Jazz",.29f,3,.004f,.18f,3),
    Recipe("Vintage Vinyl",.11f,3,.006f,.56f,5),
    Recipe("Golden Era",.46f,2,.003f,.3f,4),
    Recipe("Underground Hip-Hop",.6f,4,.002f,.34f,8),
    Recipe("90s Boom Bap",.3f,5,.004f,.26f,17),
    Recipe("Dark Cinematic",.12f,2,.001f,.42f,16),
    Recipe("Warm Tape",.31f,1,.002f,.32f,2),
    Recipe("Late Night Rhodes",.17f,1,.001f,.18f,0),
    Recipe("Arabic Soul",.13f,2,.001f,.19f,18),
    Recipe("Deep Rap",.52f,1,.001f,.14f,7),
    Recipe("Old Sampler",.48f,7,.003f,.11f,20)
)
private fun Part.clean() = copy(drive=0f,crush=1,noise=0f,wow=0f)

internal data class Estimate(val name: String,val confidence: Int)

/** Weighted pitch-class fit to tonic triads and the remaining diatonic scale. */
internal fun keyEstimate(p: Part): Estimate? {
    val weight = DoubleArray(12)
    if (!p.drums) for (n in p.notes) if (n.key !in p.pads) weight[n.key%12] += n.length.toDouble()*n.velocity
    if (weight.count { it>0 } < 3) return null
    val candidates = buildList {
        for (root in 0..11) for (mode in 1..2) {
            var score = 0.0
            for ((i,degree) in scales[mode].withIndex()) {
                score += when (i) { 0 -> 1.0; 2 -> .82; 4 -> .91; else -> .5 } * weight[(root+degree)%12]
            }
            add((noteNames[root]+if (mode==1) " Maj" else " min") to score)
        }
    }.sortedByDescending { it.second }
    val fit = candidates[0].second/weight.sum()
    val contrast = (candidates[0].second-candidates[1].second)/candidates[0].second
    return Estimate(candidates[0].first,(fit*min(1.0,contrast*5)*100).roundToInt())
}

/** Onset-envelope autocorrelation over at most the first minute. No audio leaves the project. */
internal fun tempoEstimate(dir: File, sample: Slice): Estimate? {
    val hop = RATE/100
    val count = min(6000L,(sample.until-sample.from)/hop).toInt()
    if (count < 200) return null
    val samples = FloatArray(hop*2)
    val pulse = DoubleArray(count)
    var previous = 0.0
    Sources(dir).use { pool ->
        for (i in 0 until count) {
            pool.read(sample.source,sample.from+i*hop,hop,samples)
            var energy = 0.0
            for (x in samples) energy+=x*x
            val rms = sqrt(energy/samples.size)
            pulse[i] = max(0.0,rms-previous)
            previous = rms
        }
    }
    var score = 0.0
    var best = 0
    for (lag in 30..100) {
        var a = 0.0
        var b = 0.0
        var cross = 0.0
        for (i in lag until count) {
            a+=pulse[i]*pulse[i]
            b+=pulse[i-lag]*pulse[i-lag]
            cross+=pulse[i]*pulse[i-lag]
        }
        val value = cross/sqrt(a*b+1e-10)
        if (value > score) { score=value; best=lag }
    }
    return if (score < .1) null else Estimate("${(6000.0/best).roundToInt()} BPM",(100*score).roundToInt())
}

private fun Part.fileName(version: Int): String {
    val key = keyEstimate(this)?.name ?: "NA"
    val title = name.filter { it.isLetterOrDigit() || it in " _-" }.take(50).ifBlank { "SMOKY" }
    return "${title}_${bpm}BPM_${key}_v${version}.wav"
}

internal fun exportPart(dir: File, part: Part, out: OutputStream, check: () -> Unit) {
    val c = renderScore(dir,part,check)
    try {
        Wav.export(dir,Project(tracks=listOf(Track(clips=listOf(c))),master=Track()),out,bits=24) {
            check()
            true
        }
    } finally { sourceFile(dir,c.source).delete() }
}

@Composable internal fun Lab(s: Session) {
    val p = s.part
    val estimate = remember(p.notes,p.drums,p.pads) { keyEstimate(p) }
    var version by remember { mutableIntStateOf(1) }
    val sample = p.pads.values.firstOrNull()
    val pulse by produceState<Estimate?>(null,sample) {
        value = sample?.let { withContext(Dispatchers.IO) { runCatching { tempoEstimate(s.dir,it) }.getOrNull() } }
    }
    val output = s.context.contentResolver
    var progress by remember { mutableFloatStateOf(0f) }
    val save = rememberLauncherForActivityResult(CreateDocument("audio/wav")) { uri ->
        if (uri!=null) s.background {
            withContext(Dispatchers.IO) {
                requireNotNull(output.openOutputStream(uri,"wt")).use { out ->
                    exportPart(s.dir,p,out) { ensureActive() }
                }
            }
            version++
        }
    }
    val pack = rememberLauncherForActivityResult(CreateDocument("application/zip")) { uri ->
        if (uri!=null) s.background {
            val parts = s.parts.filter { it.notes.isNotEmpty() }
            progress=0f
            try {
                withContext(Dispatchers.IO) {
                    ZipOutputStream(requireNotNull(output.openOutputStream(uri,"wt")).buffered()).use { zip ->
                        for ((index,part) in parts.withIndex()) {
                            zip.putNextEntry(ZipEntry("${index+1}_${part.fileName(version)}"))
                            exportPart(s.dir,part,zip) { ensureActive() }
                            zip.closeEntry()
                            progress=(index+1).toFloat()/parts.size
                        }
                    }
                }
                version++
            } finally { progress=0f }
        }
    }
    Strip {
        AudioImport(s) { c -> s.change(p.audio(c)) }
        Key("A · Dry",enabled=p.notes.isNotEmpty()) { s.preview(p.clean()) }
        Key("B · FX",enabled=p.notes.isNotEmpty()) { s.preview() }
        Key(s.tr("Сброс FX","Reset FX")) { s.change(p.clean()) }
    }
    Caption(listOfNotNull(estimate,pulse).joinToString("   ·   ") { "${it.name}  ${it.confidence}%" }
        .ifBlank { s.tr("Недостаточно данных для оценки","Insufficient material for estimation") },mint)
    OutlinedTextField(p.name,{ s.change(p.copy(name=it)) },Modifier.fillMaxWidth().padding(8.dp),
        label={ Text(s.tr("Название","Name")) },singleLine=true)
    Caption(s.tr("Цепочки · для MIDI также выбирают тембр","Chains · also set the instrument for MIDI"))
    for (row in recipes.chunked(3)) Strip {
        for (r in row) Key(r.name,p.name==r.name) {
            s.change(p.copy(name=r.name,drive=r.drive,crush=r.crush,noise=r.noise,wow=r.wow,
                patch=if (p.drums || p.pads.isNotEmpty()) p.patch else library[r.patch]))
        }
    }
    Strip {
        Key("Layer") { s.tab=1 }
        Key("Humanize") { s.change(p.humanized()) }
        Key(if (p.loopBeats==0) "Loop · Off" else "Loop · ${p.loopBeats} ♩",p.loopBeats!=0) {
            s.change(p.copy(loopBeats=when (p.loopBeats) { 0 -> 4; 4 -> 8; 8 -> 16; 16 -> 32; else -> 0 }))
        }
    }
    Knob("Drive",p.drive,0f..1f) { s.change(p.copy(drive=it)) }
    Knob("Wow",p.wow,0f..1f) { s.change(p.copy(wow=it)) }
    Knob("Hiss %",p.noise*100,0f..2f) { s.change(p.copy(noise=it/100)) }
    Knob("Hold",p.crush.toFloat(),1f..16f) { s.change(p.copy(crush=it.roundToInt())) }
    Caption(p.fileName(version))
    Strip {
        Key("↓ WAV 24",enabled=p.notes.isNotEmpty()) { save.launch(p.fileName(version)) }
        Key("↓ ZIP · ${s.parts.size}",enabled=s.parts.any { it.notes.isNotEmpty() }) { pack.launch("SMOKY_v$version.zip") }
        Key("v$version +") { version++ }
    }
    if (progress>0f) Caption("${(progress*100).roundToInt()}%")
}
