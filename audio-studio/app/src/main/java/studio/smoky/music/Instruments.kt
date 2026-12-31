package studio.smoky.music

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.OpenDocument
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import kotlinx.coroutines.*
import kotlinx.serialization.encodeToString
import studio.smoky.*
import kotlin.math.*

@Composable internal fun Instruments(s: Session) {
    var search by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf("") }
    var favorites by remember { mutableStateOf(s.prefs.getStringSet("stars",emptySet()).orEmpty()) }
    var recent by remember { mutableStateOf(s.prefs.getString("recent","").orEmpty().split("|")) }
    var custom by remember { mutableStateOf(runCatching {
        scoreJson.decodeFromString<List<Patch>>(s.prefs.getString("patches","[]")!!)
    }.getOrDefault(emptyList())) }
    var synth by remember { mutableStateOf(false) }
    val part = s.part
    val patch = part.patch
    val all = library + custom
    Strip {
        Key(patch.name,!synth) { synth=false }
        Key(s.tr("Синтез","Synth"),synth) { synth=true }
        Key("Drums",part.drums) { s.change(part.copy(drums=!part.drums,zones=emptyList())) }
        part.layer?.let { Key("× ${it.name}") { s.change(part.copy(layer=null)) } }
    }
    if (part.layer!=null) Strip {
        Key("Layer",part.split==0) { s.change(part.copy(split=0)) }
        for (split in listOf(48,60,72)) Key("Split " + pitchName(split),part.split==split) { s.change(part.copy(split=split)) }
    }
    BankPicker(s)
    if (synth) {
        Synth(s,patch)
        Strip {
            Key(s.tr("Сохранить тембр","Save patch")) {
                val p = patch.copy(name="User ${custom.size+1}",category="User")
                custom = custom+p
                s.prefs.edit().putString("patches",scoreJson.encodeToString(custom)).apply()
                s.change(part.copy(patch=p))
            }
            Key(s.tr("Сброс","Reset")) { s.change(part.copy(patch=all.firstOrNull { it.name==patch.name } ?: library.first())) }
        }
        return
    }
    OutlinedTextField(search,{ search=it },Modifier.fillMaxWidth().padding(8.dp),
        label={ Text(s.tr("Поиск по библиотеке","Search sounds")) },singleLine=true)
    Strip {
        for (f in listOf("","★","↶") + all.map { it.category }.distinct()) {
            Key(f.ifEmpty { s.tr("Все","All") },filter==f) { filter=f }
        }
    }
    val pool = when (filter) {
        "" -> all
        "★" -> all.filter { it.name in favorites }
        "↶" -> recent.mapNotNull { name -> all.find { it.name==name } }
        else -> all.filter { it.category==filter }
    }
    pool.filter { it.name.contains(search,true) }.forEach { p ->
        Row(Modifier.fillMaxWidth().padding(horizontal=8.dp),verticalAlignment=Alignment.CenterVertically) {
            Key("★",p.name in favorites) {
                favorites=if (p.name in favorites) favorites-p.name else favorites+p.name
                s.prefs.edit().putStringSet("stars",favorites).apply()
            }
            Column(Modifier.weight(1f).clickable {
                recent = listOf(p.name) + recent.filter { it!=p.name }.take(15)
                s.prefs.edit().putString("recent",recent.joinToString("|")).apply()
                s.change(part.copy(patch=p,drums=false,zones=emptyList(),pads=emptyMap()))
                s.audition(if (p.category=="Bass") 40 else 60)
            }.padding(8.dp)) {
                Text(p.name,color=if (patch.name==p.name) gold else paper,fontSize=15.sp)
                Text("${p.category}   ·   ${p.wave} / ${p.second}",color=smoke,fontSize=11.sp)
            }
            Key("Layer",part.layer==p,enabled=part.zones.isEmpty() && part.pads.isEmpty()) { s.change(part.copy(layer=if (part.layer==p) null else p,drums=false)) }
        }
    }
}

@Composable private fun Synth(s: Session,p: Patch) {
    fun edit(patch: Patch) { s.change(s.part.copy(patch=patch,drums=false)) }
    val shape = remember(p) {
        val x = FloatArray(1024)
        val v = Voice(s.dir,69,106,p.copy(attack=0f),null,false)
        repeat(512) { v.add(x,it*2,1.0,0.0,1.0) }
        x
    }
    Canvas(Modifier.fillMaxWidth().padding(10.dp).height(84.dp).background(Color(0xff111416))) {
        val w = size.width*.46f
        val h = size.height
        for (i in 1 until 512) drawLine(mint,Offset((i-1)*w/512,h*(.5f-shape[2*i-2]*2)),
            Offset(i*w/512,h*(.5f-shape[2*i]*2)),2f)
        val unit = w/(p.attack+p.decay+.5f+p.release)
        val a = size.width-w
        val d = a+p.attack*unit
        val y = h*(.95f-.9f*p.sustain)
        val adsr = Path().apply {
            moveTo(a,h*.95f); lineTo(d,h*.05f); lineTo(d+p.decay*unit,y)
            lineTo(d+(p.decay+.5f)*unit,y); lineTo(size.width,h*.95f)
        }
        drawPath(adsr,gold,style=androidx.compose.ui.graphics.drawscope.Stroke(3f))
    }
    Caption(s.tr("Осцилляторы  ·  ADSR  ·  отклик фильтра","Oscillators  ·  ADSR  ·  filter response"))
    val response = remember(p.cutoff,p.resonance,p.filter) {
        val filter = Voice(s.dir,69,100,p.copy(wave=Wave.Sine,second=Wave.Sine),null,false)
        val impulse = DoubleArray(1024) { filter.filterSample(if (it==0) 1.0 else 0.0) }
        FloatArray(96) { bin ->
            val w = 2*PI*32*560.0.pow(bin/95.0)/RATE
            val c = cos(w)
            val t = sin(w)
            var re = 0.0
            var im = 0.0
            for (x in impulse) {
                val n = re*c-im*t+x
                im = re*t+im*c
                re = n
            }
            ((10*log10(re*re+im*im+1e-12)+48)/66).coerceIn(0.0,1.0).toFloat()
        }
    }
    Canvas(Modifier.fillMaxWidth().padding(horizontal=10.dp).height(60.dp).background(Color(0xff111416))) {
        val h=size.height
        val w=size.width/response.lastIndex
        for (i in 0..5) drawLine(metal,Offset(size.width*i/5,0f),Offset(size.width*i/5,h))
        drawLine(smoke.copy(alpha=.52f),Offset(0f,h*18/66),Offset(size.width,h*18/66))
        for (i in 1 until response.size) drawLine(mint,
            Offset((i-1)*w,h*(1-response[i-1])),Offset(i*w,h*(1-response[i])),2f)
    }
    Strip {
        fun next(w: Wave) = Wave.entries[(w.ordinal+1)%Wave.entries.size]
        Key("A · ${p.wave}") { edit(p.copy(wave=next(p.wave))) }
        Key("B · ${p.second}") { edit(p.copy(second=next(p.second))) }
        Key(listOf("LP","HP","BP").getOrElse(p.filter) { "LP" }) { edit(p.copy(filter=(p.filter+1)%3)) }
        Key("Voices · ${p.voices}") { edit(p.copy(voices=if (p.voices>=64) 1 else p.voices*2)) }
    }
    Knob("A / B",p.mix,0f..1f) { edit(p.copy(mix=it)) }
    Knob("Interval",p.interval.toFloat(),-24f..24f) { edit(p.copy(interval=it.roundToInt())) }
    Knob("Detune ¢",p.detune,-50f..50f) { edit(p.copy(detune=it)) }
    Knob("FM",p.fm,0f..8f) { edit(p.copy(fm=it)) }
    Knob("Pulse",p.width,.05f.. .95f) { edit(p.copy(width=it)) }
    Knob("Cutoff Hz",p.cutoff,40f..7400f) { edit(p.copy(cutoff=it)) }
    Knob("Resonance",p.resonance,0f..1f) { edit(p.copy(resonance=it)) }
    Knob("Attack",p.attack,0f..2f) { edit(p.copy(attack=it)) }
    Knob("Decay",p.decay,.01f..3f) { edit(p.copy(decay=it)) }
    Knob("Sustain",p.sustain,0f..1f) { edit(p.copy(sustain=it)) }
    Knob("Release",p.release,.01f..4f) { edit(p.copy(release=it)) }
    Knob("Glide",p.glide,0f..1f) { edit(p.copy(glide=it)) }
    Knob("LFO Hz",p.lfoHz,.1f..12f) { edit(p.copy(lfoHz=it)) }
    Knob("LFO → Pitch",p.lfo,0f..1f) { edit(p.copy(lfo=it)) }
    Knob("LFO → Gain",p.lfoGain,0f..1f) { edit(p.copy(lfoGain=it)) }
    Knob("LFO → LP/HP",p.lfoFilter,0f..1f) { edit(p.copy(lfoFilter=it)) }
}

@Composable internal fun AudioImport(s: Session,onImported: (Clip) -> Unit) {
    val context = s.context
    val launcher = rememberLauncherForActivityResult(OpenDocument()) { uri ->
        if (uri!=null) s.background {
            val clip = withContext(Dispatchers.IO) { Media.import(context,uri,s.dir) }
            s.source=clip
            onImported(clip)
        }
    }
    Key("＋ WAV") { launcher.launch(arrayOf("audio/*")) }
}
private fun Clip.region() = Slice(source,offset,offset+length,reverse)

@Composable internal fun Pads(s: Session) {
    val p = s.part
    val bank = (s.pad-36)/16
    val start = 36+bank*16
    val note = s.pad
    val slice = p.pads[note]
    fun assign(next: Slice?) {
        s.change(p.copy(pads=if (next==null) p.pads-note else p.pads+(note to next)))
    }
    Strip {
        for (i in 0..3) Key(('A'+i).toString(),i==bank) { s.pad=36+16*i }
        Key("Kit",p.drums) { s.change(p.copy(drums=!p.drums)) }
        Key("Repeat",s.arp) { s.arp=!s.arp }
    }
    val colors = listOf(Color(0xffd69281),gold,Color(0xff92abdf),mint)
    Column(Modifier.padding(horizontal=7.dp)) {
        for (row in 3 downTo 0) Row {
            for (col in 0..3) {
                val k = start+4*row+col
                val label = when {
                    k in p.pads -> "PCM"
                    !p.drums -> pitchName(k)
                    k == 36 -> "Kick"
                    k == 38 || k==40 -> "Snare"
                    k == 39 -> "Clap"
                    k in listOf(42,44,46) -> "Hat"
                    else -> "Perc"
                }
                val padColor=colors[row]
                val shape = RoundedCornerShape(8.dp)
                Box(Modifier.weight(1f).padding(3.dp).height(60.dp)
                    .background(if (k in s.active) padColor else padColor.copy(alpha=if (s.pad==k) .4f else .14f),shape)
                    .border(if(s.pad==k) 2.dp else 1.dp,padColor.copy(alpha=if (s.pad==k) 1f else .5f),shape)
                    .pointerInput(k) {
                        detectTapGestures(onPress={
                            s.touch(k,true,true)
                            try { tryAwaitRelease() } finally { s.touch(k,false,true) }
                        })
                    },contentAlignment=Alignment.Center) {
                    Text("${k-start+1} · $label",color=if (k in s.active) ink else paper,
                        fontSize=12.sp,fontWeight=FontWeight.Bold,maxLines=1)
                }
            }
        }
    }
    Page(s)
    Row(Modifier.fillMaxWidth().padding(horizontal=6.dp).height(46.dp)) {
        for (i in 0 until 16) {
            val tick = s.start + i*p.step
            val hit = p.notes.find { it.key==note && (it.tick+p.step/2)/p.step == tick/p.step }
            val color = when {
                s.previewTick in tick until tick+p.step -> paper
                hit!=null -> colors[(note-start)/4]
                i%4==0 -> smoke.copy(alpha=.45f)
                else -> metal
            }
            Box(Modifier.weight(1f).fillMaxHeight().clickable {
                if (hit!=null) s.change(p.copy(notes=p.notes-hit)) else s.note(note,tick,p.step,false)
            }.padding(1.dp).background(color,RoundedCornerShape(4.dp)))
        }
    }
    Knob("Velocity",s.velocity.toFloat(),1f..127f) { s.velocity=it.roundToInt() }
    Strip {
        AudioImport(s) { assign(it.region()) }
        val source = s.source
        if (source!=null) {
            Key(s.tr("На пэд","Assign")) { assign(source.region()) }
            Key("× 16",enabled=source.length>=16) {
                val cuts = (0 until 16).associate { i ->
                    start+i to Slice(source.source,source.offset+source.length*i/16,
                        source.offset+source.length*(i+1)/16,source.reverse)
                }
                s.change(p.copy(pads=p.pads+cuts))
            }
            Key(s.tr("Транзиенты","Transients")) {
                s.background {
                    val cuts = withContext(Dispatchers.IO) { source.slice(s.dir).take(16) }
                    s.change(p.copy(pads=p.pads+cuts.mapIndexed { i,c -> start+i to c.region() }.toMap()))
                }
            }
        }
    }
    s.source?.let { Caption(it.name,mint) }
    if (slice!=null) {
        Strip {
            Key(listOf("One shot","Gate","Loop").getOrElse(slice.mode) { "One shot" }) {
                assign(slice.copy(mode=(slice.mode+1)%3))
            }
            Key("Reverse",slice.reverse) { assign(slice.copy(reverse=!slice.reverse)) }
            Key("Choke ${slice.choke}",slice.choke!=0) { assign(slice.copy(choke=(slice.choke+1)%5)) }
            Key("×") { assign(null) }
        }
        val frames = runCatching { sourceFile(s.dir,slice.source).length()/8 }.getOrDefault(0)
        if (frames>1) {
            Knob("Start %",slice.from*100f/frames,0f..100f) { assign(slice.copy(from=min(slice.until-1,(it*.01*frames).toLong()))) }
            Knob("End %",slice.until*100f/frames,0f..100f) { assign(slice.copy(until=(it*.01*frames).toLong().coerceIn(slice.from+1,frames))) }
        }
        Knob("Pitch",slice.pitch.toFloat(),-24f..24f) { assign(slice.copy(pitch=it.roundToInt())) }
        Knob("Gain",slice.gain,0f..2f) { assign(slice.copy(gain=it)) }
    }
}
