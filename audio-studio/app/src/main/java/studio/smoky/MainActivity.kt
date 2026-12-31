package studio.smoky

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.*
import androidx.activity.result.contract.ActivityResultContracts.*
import androidx.activity.viewModels
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import studio.smoky.music.MusicStudio

val Base = Color(0xff151719)
val Panel = Color(0xff24272a)
val Raised = Color(0xff33373b)
val Ink = Color(0xfff3efe6)
val Muted = Color(0xffa1a7aa)
val Mint = Color(0xff80d8bc)
val Red = Color(0xffff6666)
val Amber @Composable get() = MaterialTheme.colorScheme.primary

class MainActivity : ComponentActivity() {
    private val studio by viewModels<Studio>()
    override fun onCreate(savedInstanceState:Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            val s = studio
            LaunchedEffect(s.opt.full, s.opt.orientation) {
                requestedOrientation = s.opt.orientation
                val control = WindowCompat.getInsetsController(window,window.decorView)
                if (s.opt.full) control.hide(WindowInsetsCompat.Type.systemBars())
                else control.show(WindowInsetsCompat.Type.systemBars())
            }
            LaunchedEffect(s.playing) {
                if (s.playing) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
            MaterialTheme(colorScheme=darkColorScheme(
                primary=if (s.opt.orange) Color(0xffed8953) else Color(0xffffb251),
                onPrimary=Base, secondary=Mint, background=Base, surface=Panel, surfaceVariant=Raised,
                onSurface=Ink,onBackground=Ink, onSurfaceVariant=Muted, error=Red
            )) {
                Surface(color=Base, modifier=Modifier.fillMaxSize()) {
                    Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) { Root(s) }
                }
            }
        }
    }
    override fun onStop() {
        studio.stop()
        studio.save()
        super.onStop()
    }
}

@Composable
private fun Root(s: Studio) {
    val permission = rememberLauncherForActivityResult(RequestPermission()) {
        if (it) s.play(true) else s.say(s.t("Для записи разрешите доступ к микрофону","Allow microphone access to record"))
    }
    val audio = rememberLauncherForActivityResult(OpenDocument()) { it?.let(s::addAudio) }
    val archive = rememberLauncherForActivityResult(OpenDocument()) { uri ->
        if (uri != null) s.switch { requireNotNull(s.app.contentResolver.openInputStream(uri)).use(s.files::restore) }
    }
    val backup = rememberLauncherForActivityResult(CreateDocument("application/zip")) { if (it != null) s.export(it,true) }
    val wav = rememberLauncherForActivityResult(CreateDocument("audio/wav")) { if (it != null) s.export(it) }
    val stems = rememberLauncherForActivityResult(CreateDocument("application/zip")) { if (it != null) s.export(it) }
    val mp3 = rememberLauncherForActivityResult(CreateDocument("audio/mpeg")) { if (it != null) s.export(it) }
    val flac = rememberLauncherForActivityResult(CreateDocument("audio/flac")) { if (it != null) s.export(it) }
    val import = { s.stop { audio.launch(arrayOf("audio/*","application/ogg","application/octet-stream")) } }
    val record = {
        if (s.playing) s.stop()
        else if (s.app.checkSelfPermission(Manifest.permission.RECORD_AUDIO)==PackageManager.PERMISSION_GRANTED) s.play(true)
        else permission.launch(Manifest.permission.RECORD_AUDIO)
    }
    BackHandler(enabled = s.page != Page.TIMELINE || s.playing || s.focus || s.busy.isNotEmpty()) {
        when {
            s.busy.isNotEmpty() -> s.cancel=true
            s.page==Page.FX -> s.page=s.back
            s.page!=Page.TIMELINE -> s.page=Page.TIMELINE
            s.focus -> s.focus=false
            else -> s.stop()
        }
    }
    if (s.ready) when(s.page) {
        Page.TIMELINE -> Timeline(s,import,record)
        Page.MIX -> Mixer(s)
        Page.EDITOR -> Editor(s)
        Page.FX -> {
            val tr = s.fxTrack
            FxScreen(s.en,tr.name,tr,s.p,s.folder,s.playing,{ s.play() },
                { fx -> s.setTrack(tr.copy(fx=fx)) },{ s.page=s.back },s.stats.live) { fx -> s.setTrack(tr.copy(fx=fx), false) }
        }
        Page.MUSIC -> MusicStudio(s.en,s.folder,s.p.bpm,s.clip,s.musicTab,{s.page=Page.TIMELINE},s::rendered)
        Page.PROJECTS -> ProjectsScreen(s,{ backup.launch(s.p.name+".smoky.zip") },
            { archive.launch(arrayOf("application/zip","application/octet-stream")) })
        Page.EXPORT -> ExportScreen(s) {
            when {
                s.bounce.scope==2 -> stems.launch(s.p.name+"-stems.zip")
                s.bounce.mp3 -> mp3.launch(s.p.name+".mp3")
                s.bounce.flac -> flac.launch(s.p.name+".flac")
                else -> wav.launch(s.p.name+".wav")
            }
        }
        Page.SETTINGS -> Settings(s)
        Page.CHANNEL -> ChannelSettings(s)
        Page.TEMPO -> Tempo(s)
    }
    if (s.busy.isNotEmpty()) {
        AlertDialog(onDismissRequest={},title={ Text(s.busy) },text={
            if (s.progress < 0f) LinearProgressIndicator(Modifier.fillMaxWidth())
            else LinearProgressIndicator(progress={s.progress},modifier=Modifier.fillMaxWidth())
        },confirmButton={
            if (s.progress>=0f) TextButton(onClick={s.cancel=true}) { Text(s.t("Отмена","Cancel")) }
        })
    }
}

@Composable
fun Caption(text:String, color:Color=Ink, size:Int=13, modifier:Modifier=Modifier, mono:Boolean=false) {
    Text(text,modifier,color=color,fontSize=size.sp,lineHeight=(size+3).sp,
        fontFamily=if(mono) FontFamily.Monospace else FontFamily.SansSerif,
        fontWeight=FontWeight.Medium,overflow=TextOverflow.Ellipsis,maxLines=1)
}
@Composable
fun Key(label:String, on:Boolean=false, tint:Color=Amber, enabled:Boolean=true, action:()->Unit) {
    Box(Modifier.heightIn(min=40.dp).widthIn(min=40.dp).clip(RoundedCornerShape(6.dp))
        .background(if (on) tint else Color.Transparent)
        .clickable(enabled=enabled,role=Role.Button,onClick=action).padding(horizontal=9.dp,vertical=5.dp),
        contentAlignment=Alignment.Center) {
        Caption(label,if (!enabled) Muted.copy(alpha=.45f) else if (on) Base else tint)
    }
}

@Composable
fun Strip(modifier:Modifier=Modifier, content:@Composable RowScope.()->Unit) {
    Row(modifier.fillMaxWidth().background(Panel).horizontalScroll(rememberScrollState())
        .padding(horizontal=4.dp,vertical=3.dp), verticalAlignment=Alignment.CenterVertically,
        horizontalArrangement=Arrangement.spacedBy(3.dp), content=content)
}
@Composable
fun Header(s: Studio, name: String, tools:@Composable RowScope.()->Unit={}) {
    Row(Modifier.fillMaxWidth().background(Panel).padding(horizontal=6.dp,vertical=4.dp),
        verticalAlignment=Alignment.CenterVertically) {
        Key("‹  "+s.t("Шкала","Tracks")) { s.page=Page.TIMELINE }
        Caption(name,Ink,16,Modifier.weight(1f).padding(start=6.dp))
        tools()
    }
}

@Composable
fun Meter(amp:Float, modifier: Modifier, vertical:Boolean=false) {
    var hold by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(amp) {
        hold = maxOf(amp,hold)
        kotlinx.coroutines.delay(750)
        hold=amp
    }
    Canvas(modifier.background(Base,RoundedCornerShape(2.dp))) {
        fun norm(value:Float) = ((20f*kotlin.math.log10(value.coerceAtLeast(.001f))+60)/60).coerceIn(0f,1f)
        val fraction=norm(amp)
        val color=when { hold>=1 -> Red; amp>.72f -> Color(0xffffb251); else -> Mint }
        if (vertical) {
            drawRect(color,Offset(0f,size.height*(1-fraction)),Size(size.width,size.height*fraction))
            if (hold>0) drawRect(color,Offset(0f,size.height*(1-norm(hold))),Size(size.width,2.dp.toPx()))
        } else {
            drawRect(color,size=Size(size.width*fraction,size.height))
            if (hold>0) drawRect(color,Offset((size.width*norm(hold)-2).coerceAtLeast(0f),0f),Size(2f,size.height))
        }
    }
}

@Composable
private fun TransportKey(icon:String, label:String, color:Color=Ink, action:()->Unit) {
    Box(Modifier.size(44.dp).clip(RoundedCornerShape(8.dp)).background(Raised)
        .semantics { contentDescription=label }.clickable(role=Role.Button,onClick=action),contentAlignment=Alignment.Center) {
        Canvas(Modifier.size(22.dp)) {
            val u=size.width/24
            fun rect(x:Int,y:Int,w:Int,h:Int) = drawRoundRect(color,Offset(x*u,y*u),Size(w*u,h*u),CornerRadius(u))
            fun triangle(x:Int,w:Int) = drawPath(Path().apply {
                moveTo(x*u,3*u);lineTo((x+w)*u,12*u);lineTo(x*u,21*u);close()
            },color)
            when(icon) {
                "play" -> triangle(5,16)
                "stop" -> rect(4,4,16,16)
                "pause" -> { rect(5,3,5,18);rect(14,3,5,18) }
                "home" -> { rect(3,3,3,18);triangle(20,-13) }
                "record" -> drawCircle(color,9*u)
                "save" -> {
                    drawRoundRect(color,Offset(2*u,2*u),Size(20*u,20*u),CornerRadius(2*u),style=Stroke(2*u))
                    rect(7,3,9,6);rect(7,14,10,7)
                }
                "loop" -> {
                    drawRoundRect(color,Offset(2*u,5*u),Size(20*u,14*u),CornerRadius(5*u),style=Stroke(2*u))
                    drawPath(Path().apply { moveTo(10*u,0f);lineTo(17*u,5*u);lineTo(10*u,10*u);close() }, color)
                }
            }
        }
    }
}

@Composable
fun Top(s:Studio, record:()->Unit) {
    if (!s.focus) {
        Row(Modifier.fillMaxWidth().background(Base).padding(horizontal=5.dp),
            verticalAlignment=Alignment.CenterVertically) {
            Row(Modifier.weight(1f).clickable(enabled=!s.recording) { s.stop { s.page=Page.PROJECTS } },
                verticalAlignment=Alignment.CenterVertically) {
                Image(painterResource(R.drawable.studio),null,Modifier.size(39.dp))
                Column(Modifier.weight(1f)) {
                    Text("SMOKY STUDIO",color=Amber,fontSize=10.sp,fontWeight=FontWeight.Bold,
                        letterSpacing=1.6.sp,maxLines=1)
                    Caption(s.p.name+"  ▾",Ink,13)
                }
            }
            Key("↶",tint=Ink,enabled=s.history.canUndo && !s.recording) { s.undo() }
            Key("↷",tint=Ink,enabled=s.history.canRedo && !s.recording) { s.undo(true) }
            TransportKey("save",s.t("Сохранить","Save")) { s.save(true) }
            Key(s.t("Вывод","Export"),enabled=!s.recording && s.p.end>0) { s.stop { s.page=Page.EXPORT } }
        }
    }
    Strip {
        TransportKey("home",s.t("В начало","Home")) { s.seek(0);s.left=0 }
        TransportKey("stop",s.t("Стоп","Stop")) { s.stop { s.time=0;s.left=0 } }
        TransportKey(if(s.playing) "pause" else "play",s.t("Пуск / пауза","Play / pause"),Mint) { s.play() }
        TransportKey("record",s.t("Запись","Record"),Red,record)
        Column(Modifier.clip(RoundedCornerShape(6.dp)).background(Base).clickable { s.page=Page.TEMPO }
            .padding(horizontal=8.dp,vertical=4.dp)) {
            val beat=(s.time*s.p.bpm/60/RATE)
            Caption(if (s.stats.count>0) "REC   −${s.stats.count}" else formatTime(s.time),if(s.recording) Red else Amber,15,mono=true)
            Caption("${beat/s.p.beats+1}.${beat%s.p.beats+1}   ${s.p.bpm} BPM",Muted,11,mono=true)
        }
        TransportKey("loop",s.t("Цикл","Cycle"),if(s.cycle) Amber else Muted) {
            if (!s.recording) { s.cycle=!s.cycle; if(s.playing) s.stop { s.play() } }
        }
        Key("♩", s.opt.metronome) { s.options(s.opt.copy(metronome=!s.opt.metronome)) }
        Key("${s.p.beats}/4") { s.page=Page.TEMPO }
        Key("−1") { s.seek(s.time - 60L*RATE*s.p.beats/s.p.bpm) }
        Key("+1") { s.seek(s.time + 60L*RATE*s.p.beats/s.p.bpm) }
        Key(s.t("Настройки","Settings")) { s.page=Page.SETTINGS }
    }
}
