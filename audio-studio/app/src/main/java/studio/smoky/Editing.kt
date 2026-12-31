package studio.smoky

import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.*
import kotlin.math.*

@Composable
fun Prompt(s:Studio, title:String, initial:String, close:()->Unit, accept:(String)->Unit) {
    var text by remember { mutableStateOf(initial) }
    AlertDialog(onDismissRequest=close,title={ Text(title) },text={
        OutlinedTextField(text,{ text=it },singleLine=true)
    },confirmButton={ TextButton(onClick={ accept(text.trim());close() },enabled=text.isNotBlank()) { Text("OK") } },
        dismissButton={TextButton(onClick=close) { Text(s.t("Отмена","Cancel")) }})
}

@Composable
fun Param(s:Studio,label:String,value:Float,range:ClosedFloatingPointRange<Float>,reset:Float=0f,
          preview:((Float)->Unit)?=null,apply:(Float)->Unit) {
    var input by remember { mutableStateOf(false) }
    val latest by rememberUpdatedState(apply)
    var temp by remember { mutableStateOf<Float?>(null) }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val compact = maxWidth < 270.dp
        val knob: @Composable (Modifier)->Unit = { mod ->
            Slider((temp?:value).coerceIn(range),{ temp=it;preview?.invoke(it) },mod,
                valueRange=range,onValueChangeFinished={ temp?.let(apply); temp=null })
        }
        Column(Modifier.fillMaxWidth().padding(horizontal=if(compact) 6.dp else 12.dp)) {
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                Caption(label, Ink,13,if(compact) Modifier.weight(1f) else Modifier.widthIn(max=120.dp))
                if (!compact) knob(Modifier.weight(1f))
                Caption("%.2f".format(temp?:value),Mint,12, Modifier.width(64.dp).pointerInput(label,range) {
                    detectTapGestures(onTap={input=true},onLongPress={input=true},onDoubleTap={latest(reset.coerceIn(range))})
                }.padding(vertical=if(compact) 6.dp else 11.dp),mono=true)
            }
            if (compact) knob(Modifier.fillMaxWidth())
        }
    }
    if(input) Prompt(s,label,value.toString(),{ input=false }) {
        it.replace(',','.').toFloatOrNull()?.takeIf { a->a.isFinite() }?.let { a->apply(a.coerceIn(range)) }
    }
}

@Composable
fun Actions(s:Studio) {
    val c=s.clip
    Strip {
        if (c!=null) {
            Key(s.t("Разрез","Split"),enabled=s.time>c.start && s.time<c.end) { s.edit { it.split(s.time) } }
            if (s.page!=Page.EDITOR) Key(s.t("Правка","Edit"),tint=Ink) { s.page=Page.EDITOR }
            Key(s.t("Дубль","Duplicate"),tint=Ink) { s.paste(true) }
            Key(s.t("Выбор","Multi"),s.multiple) { s.multiple=!s.multiple; if(!s.multiple) s.ids=setOf(c.id) }
            if (c.group!=null || s.ids.size>1) Key(if (c.group!=null) s.t("Разгруппировать","Ungroup") else s.t("Группа","Group")) {
                val group = if (c.group!=null) null else uid()
                s.edit { listOf(it.copy(group=group)) }
                s.multiple=false
            }
            Key(s.t("Копия","Copy"),tint=Ink) { s.clipboard=s.selectedClips() }
            Key(s.t("Вырезать","Cut"),tint=Ink) { s.clipboard=s.selectedClips();s.edit { emptyList() };s.ids=emptySet() }
        }
        if(s.clipboard.isNotEmpty()) Key(s.t("Вставить","Paste")) { s.paste(false) }
        if(c!=null) {
            Key(s.t("Диапазон","Range"),tint=Mint) { s.start=c.start;s.end=c.end }
            Key(s.t("Удалить","Delete"),tint=Red) { s.edit { emptyList() }; s.ids=emptySet() }
        }
    }
}
@Composable
fun Editor(s:Studio) {
    val c=s.clip
    var speed by remember { mutableFloatStateOf(1f) }
    var pitch by remember { mutableFloatStateOf(0f) }
    var controls by remember { mutableStateOf(false) }
    var gap by remember { mutableStateOf(false) }
    if (gap) Prompt(s,s.t("Тишина, мс","Silence, ms"),"250",{gap=false}) { text ->
        val ms=text.toLongOrNull() ?: return@Prompt
        if(ms>0 && ms < (Long.MAX_VALUE-s.p.end)/RATE) s.edit { it.insertSilence(s.time,ms*RATE/1000) }
    }
    Column(Modifier.fillMaxSize()) {
        Header(s,c?.name ?: s.track.name) {
            Key(if(s.playing) "Ⅱ" else "▶",tint=Mint) { s.play() }
            Key("↶",enabled=s.history.canUndo) { s.undo() }
            Key("↷",enabled=s.history.canRedo) { s.undo(true) }
        }
        Strip {
            Caption(formatTime(s.time),Amber,13,mono=true)
            Key("−") { s.zoom=(s.zoom/2).coerceAtLeast(2f) }
            Key("+") { s.zoom=(s.zoom*2).coerceAtMost(10000f) }
            Key(if(s.opt.snap>0) "1/${s.opt.snap*4}" else "FREE") { s.options(s.opt.copy(snap=if(s.opt.snap>0)0 else 4)) }
            Key("A") { s.start=s.time }
            Key("B",enabled=s.time>s.start) { s.end=s.time }
            Key(s.t("Цикл","Loop"),s.cycle) { s.cycle=!s.cycle; if(s.playing) s.stop { s.play() } }
        }
        if (controls && c!=null) {
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                Param(s,"Gain · dB",c.gain,-60f..24f) { v -> s.change(s.p.editClip(c.id) { it.copy(gain=v) }) }
                val ms=c.length*1000f/RATE
                Param(s,"Fade in · ms",c.fadeIn*1000f/RATE,0f..ms) { v ->
                    s.change(s.p.editClip(c.id) { it.copy(fadeIn=(v*RATE/1000).toLong(),inSkip=0) })
                }
                Param(s,"Fade out · ms",c.fadeOut*1000f/RATE,0f..ms) { v ->
                    s.change(s.p.editClip(c.id) { it.copy(fadeOut=(v*RATE/1000).toLong(),outSkip=0) })
                }
                Param(s,s.t("Скорость","Speed"),speed,.5f..2f,1f) {speed=it}
                Param(s,s.t("Полутоны","Semitones"),pitch,-12f..12f) {pitch=it}
                Key(s.t("Применить скорость и высоту","Apply speed and pitch"),true) {
                    s.process { listOf(it.stretch(s.folder,speed,pitch)) }; controls=false
                }
                Param(s,s.t("Старт · с","Start · s"),c.start.toFloat()/RATE,0f..(s.p.end.toFloat()/RATE+60)) { v ->
                    s.change(s.p.editClip(c.id) { it.copy(start=(v*RATE).roundToLong()) })
                }
            }
        } else {
            Lane(s,s.track,s.p.tracks.indexOf(s.track),Modifier.weight(1f).fillMaxWidth(),true)
        }
        if (c!=null) Strip {
            Key(s.t("Параметры","Parameters"),controls) { controls=!controls }
            Key("A–B",enabled=s.start<s.end && s.start<c.end && s.end>c.start) {
                s.change(s.p.editClip(c.id) { it.trim(max(it.start,s.start),min(it.end,s.end)) })
            }
            Key(listOf("Stereo","L → Mono","R → Mono","Mono","R ↔ L")[c.channel],tint=Mint) {
                val mode=(c.channel+1)%5
                s.edit { listOf(it.copy(channel=mode)) }
            }
            Key(s.t("+ Тишина","+ Silence"),enabled=s.time in c.start until c.end) { gap=true }
            Key(s.t("Склеить","Merge"),enabled=s.track.clips.count { it.id in s.ids }>1) {
                val item=s.track
                val clips=item.clips.filter { it.id in s.ids }
                s.work(s.t("Склейка","Merging"), { mergeClips(s.folder,clips) }) { merged ->
                    s.setTrack(item.copy(clips=item.clips-clips.toSet()+merged))
                    s.ids=setOf(merged.id)
                }
            }
            Key("Reverse",c.reverse) { s.edit { listOf(it.copy(reverse=!it.reverse)) } }
            Key(s.t("Нормализация","Normalize")) { s.process { listOf(it.normalized(s.folder)) } }
            Key("Crossfade") { s.setTrack(s.track.crossfade(c.id)) }
            Key(s.t("Транзиенты","Slice")) { s.process { it.slice(s.folder) } }
            Key(s.t("Убрать тишину","Strip silence")) { s.process { it.slice(s.folder,true) } }
            Key("WAV") { s.start=c.start;s.end=c.end;s.bounce=s.bounce.copy(scope=1,flac=false,mp3=false);s.stop {s.page=Page.EXPORT} }
        }
        Actions(s)
    }
}

@Composable
fun Mixer(s:Studio) {
    var copy by remember { mutableStateOf<Track?>(null) }
    Column(Modifier.fillMaxSize()) {
        Header(s,s.t("Микшер","Mixer")) {
            Key(if (s.playing) "Ⅱ" else "▶",tint=Mint) { s.play() }
            Key("↶",enabled=s.history.canUndo && !s.recording) { s.undo() }
            Key("+ AUX",enabled=!s.recording) {
                s.change(s.p.copy(tracks=s.p.tracks+Track(name="AUX "+(s.p.tracks.count { it.bus }+1),
                    color=colors[2],bus=true)))
            }
        }
        val screenWidth=androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp.dp
        val stripWidth=(screenWidth/(s.p.tracks.size+1)-4.dp).coerceIn(164.dp,244.dp)
        Row(Modifier.fillMaxSize().horizontalScroll(rememberScrollState())) {
            (s.p.tracks+s.p.master).forEachIndexed { index,tr ->
                key(tr.id) {
                    val master=tr.id==s.p.master.id
                    val color=if(master) Amber else Color(tr.color)
                    val value=s.stats.peaks.getOrElse(index) { 0f }
                    val label=if(value>0f) "%.1f".format(20*log10(value)) else "−∞"
                    Column(Modifier.padding(2.dp).width(stripWidth).fillMaxHeight().background(Panel)
                        .verticalScroll(rememberScrollState()).padding(4.dp),horizontalAlignment=Alignment.CenterHorizontally) {
                        Box(Modifier.fillMaxWidth().height(4.dp).background(color))
                        Caption(tr.name,color,15,Modifier.padding(vertical=6.dp).clickable(enabled=!master) {
                            s.select(tr);s.page=Page.CHANNEL
                        })
                        Row {
                            Key("M",tr.mute) { s.setTrack(tr.copy(mute=!tr.mute)) }
                            if (!master) {
                                Key("S",tr.solo,Mint) { s.setTrack(tr.copy(solo=!tr.solo)) }
                                Key("R",tr.arm,Red,!s.recording) { s.arm(tr) }
                            }
                            if (master) Caption("  Stereo",Muted)
                        }
                        Row {
                            Key("FX",tr.fx!=Fx()) { s.fx(tr) }
                            Key("Bypass",tr.fx.bypass,Muted) { s.setTrack(tr.copy(fx=tr.fx.copy(bypass=!tr.fx.bypass))) }
                        }
                        Row(verticalAlignment=Alignment.CenterVertically) {
                            Fader(tr.volume,color) { v,final -> s.setTrack(tr.copy(volume=v),final) }
                            Meter(value,Modifier.width(10.dp).height(192.dp),true)
                        }
                        Caption("$label dBFS", if(value>=1f) Red else Mint,12,mono=true)
                        Param(s,"dB",tr.volume,-72f..12f,preview={ s.setTrack(tr.copy(volume=it),false) }) {
                            s.setTrack(tr.copy(volume=it))
                        }
                        Param(s,"Pan",tr.pan,-1f..1f,preview={ s.setTrack(tr.copy(pan=it),false) }) {
                            s.setTrack(tr.copy(pan=it))
                        }
                        Param(s,"Trim",tr.trim,-24f..24f) { s.setTrack(tr.copy(trim=it)) }
                        if (!master) {
                            Row {
                                Key(s.t("Канал","Channel")) { s.select(tr);s.page=Page.CHANNEL }
                                Key("Link",tr.linked,Mint) { s.setTrack(tr.copy(linked=!tr.linked)) }
                            }
                        } else Key(s.t("Мастеринг","Mastering")) { s.fx(tr) }
                        Key(s.t("Копировать","Copy")) { copy=tr }
                        if(copy!=null) Key(s.t("Применить","Paste")) {
                            val other=copy!!
                            s.setTrack(tr.copy(volume=other.volume,trim=other.trim,pan=other.pan,fx=other.fx))
                        }
                        Key(s.t("Сброс","Reset"),tint=Muted) {
                            s.setTrack(tr.copy(volume=0f,trim=0f,pan=0f,mute=false,solo=false,fx=Fx(limiter=master)))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Fader(value:Float,color:Color,set:(Float,Boolean)->Unit) {
    val latest by rememberUpdatedState(set)
    val db by rememberUpdatedState(value)
    Canvas(Modifier.width(100.dp).height(208.dp).pointerInput(Unit) {
        detectVerticalDragGestures(onDragEnd={ latest(db,true) },onDragCancel={ latest(db,true) }) { change,_ ->
            change.consume()
            val f=((change.position.y-10.dp.toPx())/(size.height-20.dp.toPx())).coerceIn(0f,1f)
            latest(12f-84f*f*f,false)
        }
    }.pointerInput(Unit) { detectTapGestures(onDoubleTap={ latest(0f,true) }) }) {
        val x=size.width*.66f
        fun y(db:Float) = 10.dp.toPx()+(size.height-20.dp.toPx())*sqrt(((12f-db)/84f).coerceIn(0f,1f))
        val pen=android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            textSize=11.sp.toPx();this.color=Muted.toArgb()
        }
        for (tick in listOf(12,6,0,-6,-12,-24,-36,-48,-60,-72)) {
            val a=y(tick.toFloat())
            drawLine(if(tick==0) Mint else Muted,Offset(x-26.dp.toPx(),a),Offset(x+24.dp.toPx(),a),1f)
            drawContext.canvas.nativeCanvas.drawText("$tick",6.dp.toPx(),a+4.dp.toPx(),pen)
        }
        drawLine(Base,Offset(x,0f),Offset(x,size.height),6.dp.toPx())
        val at=y(value)
        drawRoundRect(Brush.verticalGradient(listOf(Color.LightGray,Color.DarkGray,Color.Gray),at-12.dp.toPx(),at+12.dp.toPx()),
            Offset(x-18.dp.toPx(),at-12.dp.toPx()),Size(36.dp.toPx(),24.dp.toPx()),CornerRadius(3.dp.toPx()))
        drawLine(color,Offset(x-18.dp.toPx(),at),Offset(x+18.dp.toPx(),at),3.dp.toPx())
    }
}
