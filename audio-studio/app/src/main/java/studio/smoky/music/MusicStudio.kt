package studio.smoky.music

import android.media.midi.MidiDeviceInfo
import androidx.activity.ComponentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.*
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import kotlinx.coroutines.*
import studio.smoky.*
import java.io.*
import kotlin.math.*

internal val ink = Color(0xff17191c)
internal val metal = Color(0xff2e3238)
internal val paper = Color(0xffede9e2)
internal val gold = Color(0xfff3ab53)
internal val mint = Color(0xff82d4ba)
internal val smoke = Color(0xffa4acb5)
internal val red = Color(0xffed7068)

@Composable internal fun Strip(content: @Composable RowScope.() -> Unit) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal=8.dp),
        horizontalArrangement=Arrangement.spacedBy(4.dp),verticalAlignment=Alignment.CenterVertically,content=content)
}
@Composable internal fun Key(label: String, on: Boolean = false, enabled: Boolean = true,
                            tint: Color = gold, click: () -> Unit) {
    Box(Modifier.heightIn(min=46.dp).widthIn(min=46.dp).clickable(enabled=enabled, onClick=click)
        .padding(vertical=4.dp).background(if (on) tint else metal,RoundedCornerShape(6.dp))
        .padding(horizontal=10.dp, vertical=9.dp),contentAlignment=Alignment.Center) {
        Text(label, color=when { !enabled -> smoke.copy(alpha=.45f); on -> ink; else -> paper },
            fontSize=13.sp, fontWeight=FontWeight.SemiBold,maxLines=1)
    }
}
@Composable internal fun Caption(label: String, color: Color = smoke) {
    Text(label,Modifier.padding(horizontal=10.dp,vertical=6.dp),color=color,fontSize=12.sp,lineHeight=16.sp)
}
@Composable internal fun Knob(label: String, value: Float, range: ClosedFloatingPointRange<Float>, set: (Float) -> Unit) {
    var draft by remember(value) { mutableFloatStateOf(value) }
    val start = remember(label) { value }
    var exact by remember { mutableStateOf(false) }
    var input by remember(value) { mutableStateOf(value.toString()) }
    val action = rememberUpdatedState(set)
    if (exact) {
        val number = input.replace(',','.').toFloatOrNull()?.takeIf { it in range }
        AlertDialog(onDismissRequest={exact=false}, title={ Text(label) },
            text={ OutlinedTextField(input,{input=it},singleLine=true,isError=number==null) },
            confirmButton={ Key("OK",true,enabled=number!=null) {
                if (number!=null) set(number)
                exact=false
            } },dismissButton={ Key("×") { exact=false } })
    }
    Row(Modifier.fillMaxWidth().padding(horizontal=12.dp),verticalAlignment=Alignment.CenterVertically) {
        Box(Modifier.width(95.dp).heightIn(min=44.dp).pointerInput(label) {
            detectTapGestures(onLongPress={ exact=true },onDoubleTap={ action.value(start) })
        },contentAlignment=Alignment.CenterStart) { Text(label,color=paper,fontSize=13.sp) }
        Slider(draft,{ draft=it },Modifier.weight(1f),valueRange=range,onValueChangeFinished={ set(draft) },
            colors=SliderDefaults.colors(thumbColor=gold,activeTrackColor=gold,inactiveTrackColor=metal))
        Text(if (range.endInclusive > 50f) draft.roundToInt().toString() else "%.2f".format(draft),
            color=mint,fontSize=12.sp,modifier=Modifier.width(48.dp).clickable { exact=true }.padding(start=4.dp,top=12.dp,bottom=12.dp))
    }
}

@Composable
fun MusicStudio(en: Boolean, dir: File, bpm: Int, clip: Clip?, initialTab: Int = 0,
                onClose: () -> Unit, onApply: (List<Clip>) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val s = remember { Session(en,dir,bpm,clip,initialTab,scope,context) }
    DisposableEffect(s) {
        s.attach()
        val lifecycle = (context as? ComponentActivity)?.lifecycle
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) s.stop()
        }
        lifecycle?.addObserver(observer)
        onDispose {
            lifecycle?.removeObserver(observer)
            s.release()
        }
    }
    LaunchedEffect(s) {
        while (true) { s.previewTick = s.audio.tick; delay(40) }
    }
    var leave by remember { mutableStateOf(false) }
    fun close() {
        when {
            s.job != null -> s.job?.cancel()
            s.canUndo || s.recording -> leave=true
            else -> onClose()
        }
    }
    BackHandler { close() }
    if (leave) AlertDialog(
        onDismissRequest={leave=false},containerColor=metal,
        title={ Text(s.tr("Выйти без сохранения?","Discard changes?"),color=paper) },
        confirmButton={ Key(s.tr("Выйти","Leave")) { onClose() } },
        dismissButton={ Key(s.tr("Остаться","Stay"),true) { leave=false } }
    )
    val visible = s.parts.any { it.notes.isNotEmpty() }
    Column(Modifier.fillMaxSize().background(ink).imePadding()) {
        Strip {
            Key("‹  "+s.tr("Назад","Back")) { close() }
            Key(if (s.replacing) s.tr("Заменить","Replace") else s.tr("На шкалу","Apply"),
                on=visible,enabled=visible && s.job==null,tint=mint) {
                s.background {
                    val parts = s.parts.filter { it.notes.isNotEmpty() }
                    val result = mutableListOf<Clip>()
                    var ok = false
                    try {
                        withContext(Dispatchers.IO) {
                            parts.forEachIndexed { index,part ->
                                val next = renderScore(dir,part) { ensureActive() }
                                result += if (index == 0 && s.replacing) next.copy(id=clip!!.id) else next
                            }
                        }
                        onApply(result)
                        ok = true
                    } finally {
                        if (!ok) result.forEach { sourceFile(dir,it.source).delete() }
                    }
                }
            }
            Key("▶",s.previewTick>=0,s.part.notes.isNotEmpty()) { s.preview() }
            Key("■") { s.stop() }
            Key("● REC",s.recording,tint=red) { s.record() }
            Key("↶",enabled=s.canUndo) { s.undo() }
            Key("↷",enabled=s.canRedo) { s.undo(true) }
        }
        if (s.job != null) {
            LinearProgressIndicator(Modifier.fillMaxWidth(),color=gold)
            Strip { Key(s.tr("Отменить","Cancel")) { s.job?.cancel() } }
        }
        if (s.error.isNotEmpty()) Row(verticalAlignment=Alignment.CenterVertically) {
            Key("×") { s.error="" }
            Box(Modifier.weight(1f)) { Caption(s.error,red) }
        }
        Strip {
            listOf("Piano Roll",s.tr("Тембры","Sounds"),s.tr("Пэды","Pads"),"Sample Lab","MIDI I/O")
                .forEachIndexed { i,title -> Key(title,s.tab==i) { s.tab=i } }
        }
        key(s.tab) {
            Column(Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState())) {
                if (s.parts.size>1 || s.tab == 0 || s.tab == 1) Strip {
                    s.parts.forEachIndexed { i,p ->
                        Key("${i+1}  ${p.name.take(18)}",i==s.lane,tint=mint) { s.switch(i) }
                    }
                    Key("+ MIDI") { s.addLane() }
                }
                when (s.tab) {
                    0 -> { MidiFiles(s); Roll(s); Keyboard(s) }
                    1 -> { Keyboard(s); Instruments(s) }
                    2 -> Pads(s)
                    3 -> { MidiFiles(s); Lab(s) }
                    else -> { Ports(s); Keyboard(s) }
                }
                Spacer(Modifier.height(16.dp))
            }
        }
    }
}

@Composable private fun MidiFiles(s: Session) {
    val resolver = s.context.contentResolver
    var format by remember { mutableIntStateOf(1) }
    val open = rememberLauncherForActivityResult(OpenDocument()) { uri ->
        if (uri != null) s.background {
            val result = withContext(Dispatchers.IO) {
                requireNotNull(resolver.openInputStream(uri)).use { Smf.read(it) }
            }
            s.imported(result)
        }
    }
    val save = rememberLauncherForActivityResult(CreateDocument("audio/midi")) { uri ->
        if (uri != null) s.background {
            val tracks = s.parts
            withContext(Dispatchers.IO) {
                requireNotNull(resolver.openOutputStream(uri,"wt")).use { Smf.write(tracks,it,format) }
            }
        }
    }
    Strip {
        Key("＋ MID") { open.launch(arrayOf("*/*")) }
        Key("SMF $format") { format=1-format }
        Key("↓ MID",enabled=s.parts.any { it.notes.isNotEmpty() }) { save.launch("Smoky.mid") }
        Key(if (s.part.drums) "Drums" else s.part.patch.name) { s.tab=1 }
        Caption("${s.part.bpm} BPM · ${s.part.tempo.size} Δ")
    }
}

@Composable internal fun Page(s: Session) {
    Strip {
        Key("−",enabled=s.page>0) { s.page-- }
        Caption("1/16   ·   ${s.page+1}",mint)
        Key("+") { s.page++ }
        Key("1:1") { s.page=0 }
        Key("Q 1/16") { s.change(s.part.quantized(s.swing)) }
        Key("Swing ${(s.swing*100).roundToInt()}%") { s.swing = if (s.swing>=.49f) 0f else s.swing+.1f; s.change(s.part.quantized(s.swing)) }
        Key("Humanize") { s.change(s.part.humanized()) }
    }
}

@Composable private fun Roll(s: Session) {
    val p = s.part
    val start = s.start
    val step = p.step
    val root = s.root
    val shown = remember(p.notes,start,root) { p.notes.withIndex().filter { (_,n) ->
        n.key in root..root+11 && n.tick < start+step*16 && n.tick+n.length > start
    } }
    Page(s)
    Row(Modifier.fillMaxWidth().padding(horizontal=8.dp).height(240.dp)) {
        Column(Modifier.width(36.dp)) {
            for (k in root+11 downTo root) Text(pitchName(k),color=if (k%12 == 0) gold else smoke,
                fontSize=11.sp,modifier=Modifier.weight(1f),lineHeight=15.sp)
        }
        Canvas(Modifier.weight(1f).fillMaxHeight().pointerInput(start,root,step,shown) {
            awaitEachGesture {
                val down = awaitFirstDown()
                val col = (down.position.x *16/size.width).toInt().coerceIn(0,15)
                val row = (down.position.y *12/size.height).toInt().coerceIn(0,11)
                val key = root+11-row
                val tick = start+(down.position.x*16/size.width*step).toLong()
                val target = shown.lastOrNull { (_,n) -> n.key==key && tick in n.tick until n.tick+n.length }
                down.consume()
                var end = down.position
                do {
                    val ev = awaitPointerEvent()
                    val pointer = ev.changes.find { it.id==down.id } ?: break
                    end = pointer.position
                    pointer.consume()
                } while (pointer.pressed)
                val x = (end.x*16/size.width).toInt().coerceIn(0,15)
                val y = (end.y*12/size.height).toInt().coerceIn(0,11)
                if (target == null) {
                    val length = if (x==col) s.length else abs(x-col)+1
                    s.note(key,start+min(x,col)*step,length*step)
                } else {
                    val note = target.value
                    s.selected = target.index
                    val moved = note.copy(tick=max(0,note.tick+(x-col)*step),key=note.key+row-y)
                    if (moved != note) s.updateNote(moved)
                    s.audition(moved.key)
                }
            }
        }) {
            val w = size.width/16
            val h = size.height/12
            for (i in 0..11) {
                val black = (root+11-i)%12 in listOf(1,3,6,8,10)
                drawRect(if (black) Color(0xff202328) else metal,Offset(0f,i*h),Size(size.width,h-1))
            }
            for (i in 0..16) drawLine(if (i%4==0) smoke.copy(alpha=.4f) else ink,
                Offset(i*w,0f),Offset(i*w,size.height))
            for ((i,n) in shown) {
                val a = max(0f,(n.tick-start).toFloat()/step*w)
                val b = min(size.width,(n.tick+n.length-start).toFloat()/step*w)
                drawRoundRect(if (i==s.selected) gold else mint.copy(alpha=.35f+.65f*n.velocity/127),
                    Offset(a+1,(11+root-n.key)*h+2),Size(max(2f,b-a-2),h-4),CornerRadius(4f))
            }
            val line = (s.previewTick-start).toFloat()/step*w
            if (s.previewTick>=0 && line in 0f..size.width) drawLine(paper,Offset(line,0f),Offset(line,size.height),2f)
        }
    }
    Strip {
        val n = s.selectedNote
        Key(if (n==null) s.tr("Новая","New") else pitchName(n.key),n!=null) { s.selected=-1 }
        Key("−") { if (n!=null) s.updateNote(n.copy(length=max(1,n.length-step))) else s.length=max(1,s.length-1) }
        Caption("× ${if(n!=null) "%.1f".format(n.length.toFloat()/step) else s.length}")
        Key("+") { if (n!=null) s.updateNote(n.copy(length=n.length+step)) else s.length++ }
        Key(s.tr("Удалить","Delete"),enabled=n!=null) { s.updateNote(null) }
        for (delta in listOf(-1,1)) Key(if (delta<0) "♭" else "♯") {
            fun shift(note: Note) = note.copy(key=(note.key+delta).coerceIn(0,127))
            if (n!=null) s.updateNote(shift(n)) else s.change(p.copy(notes=p.notes.map(::shift)))
        }
    }
    val n = s.selectedNote
    Knob("Velocity", (n?.velocity ?: s.velocity).toFloat(),1f..127f) {
        s.velocity=it.roundToInt()
        if (n!=null) s.updateNote(n.copy(velocity=s.velocity))
    }
}

@Composable internal fun Keyboard(s: Session) {
    val root = s.root
    var octaves by remember { mutableIntStateOf(1) }
    val keys = (root..min(127,root+12*octaves-1)).toList()
    val white = keys.filter { it%12 in scales[1] }
    val black = keys.filter { it%12 !in scales[1] }
    Strip {
        Key("−12",enabled=root>=12) { s.root-=12 }
        Caption(pitchName(root),gold)
        Key("+12",enabled=root+12<=116) { s.root+=12 }
        Key("×$octaves") { octaves=3-octaves }
        Key("Hold",s.hold) { s.hold=!s.hold; if (!s.hold) s.stop() }
        Key("Arp",s.arp) { s.arp=!s.arp }
        Key("Chord "+qualities[s.chord],s.chord!=0) { s.chord=(s.chord+1)%qualities.size }
        Key(listOf("Scale","C Maj","C min")[s.scale],s.scale!=0) { s.scale=(s.scale+1)%3 }
    }
    fun blackX(k: Int) = white.count { it<k }-.31f
    Canvas(Modifier.fillMaxWidth().padding(horizontal=8.dp).height(112.dp)
        .pointerInput(root,octaves) {
            val fingers = mutableMapOf<PointerId,Int>()
            try {
                awaitPointerEventScope {
                    while (true) {
                        val ev = awaitPointerEvent()
                        for (c in ev.changes) {
                            val x = c.position.x*white.size/size.width
                            val y = c.position.y/size.height
                            val dark = if (y<.61f) black.find { x in blackX(it)..blackX(it)+.62f } else null
                            val key = if (c.pressed && y in 0f..1f && x>=0) dark ?: white.getOrNull(x.toInt()) else null
                            if (key != fingers[c.id]) {
                                fingers.remove(c.id)?.let { s.touch(it,false) }
                                if (key!=null) { fingers[c.id]=key; s.touch(key,true) }
                            }
                            c.consume()
                        }
                    }
                }
            } finally { fingers.values.forEach { s.touch(it,false) } }
        }) {
        val w = size.width/white.size
        white.forEachIndexed { i,k ->
            val fill = when { k in s.active -> gold; k%12 !in scales[s.scale] -> smoke; else -> paper }
            drawRoundRect(fill,Offset(i*w,0f),Size(w-2,size.height),CornerRadius(4f))
            if (k%12==0) drawCircle(ink,4f,Offset((i+.5f)*w,size.height-17))
        }
        for (k in black) drawRoundRect(if (k in s.active) mint else ink,Offset(blackX(k)*w,0f),
            Size(.62f*w,.61f*size.height),CornerRadius(4f))
    }
    val held = s.active.keys.sorted()
    Caption(if (held.isEmpty()) s.tr("Клавиши · REC для записи","Keys · REC to capture")
        else held.joinToString("  ") { pitchName(it) } + if (s.chord!=0) "   ${noteNames[held.first()%12]}${qualities[s.chord]}" else "",mint)
}

@Composable private fun Ports(s: Session) {
    Caption(s.tr("Вход MIDI · выберите устройство","MIDI input · choose a device"))
    Strip {
        Key("Off",s.device<0) { s.chooseDevice(null) }
        for (dev in s.available) Key(dev.properties.getString(MidiDeviceInfo.PROPERTY_NAME) ?: "MIDI ${dev.id}",s.device==dev.id) {
            s.chooseDevice(dev)
        }
    }
    Strip {
        Key(if (s.midiChannel==0) "Omni" else "In ${s.midiChannel}") { s.stop(); s.midiChannel=(s.midiChannel+1)%17; s.saveProfile() }
        Key("CH ${s.part.channel+1}") { s.change(s.part.copy(channel=(s.part.channel+1)%16)) }
        Key("Panic",tint=red) { s.stop() }
    }
    if (s.device>=0) Caption(s.tr("Профиль","Profile")+" · "+s.profile)
    Caption(s.monitor.ifBlank { s.tr("Нет событий","No messages") },mint)
    Strip {
        Key(s.targets[s.target]) { s.target=(s.target+1)%s.targets.size; s.saveProfile() }
        Key("MIDI Learn",s.learn) { s.learn=!s.learn }
        if (s.learned>=0) Key("CC ${s.learned}  ×") { s.learned=-1; s.saveProfile() }
    }
    Caption(s.tr("REC записывает ноты, CC и Pitch Bend.","REC captures notes, CC and pitch bend."))
    var wheel by remember { mutableFloatStateOf(0f) }
    Knob("Bend",wheel,-8192f..8191f) { wheel=it; s.control(128,it.roundToInt()+8192) }
    var sustain by remember { mutableStateOf(false) }
    Strip {
        Key("Sustain",sustain) { sustain=!sustain; s.control(64,if (sustain) 127 else 0) }
        Caption("${s.part.controls.size} CC / Bend")
    }
}
