package studio.smoky

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.*
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.util.Locale
import kotlin.math.*

private val panel = Color(0xff26292e)
private val ink = Color(0xfff1eee8)
private val muted = Color(0xffafb5bd)
private val mint = Color(0xff78d3ba)
private val hot = Color(0xfffa716b)
private fun number(v: Double) = if (v.isFinite()) "%.1f".format(Locale.US, v) else "−∞"

private val chains = linkedMapOf(
    "Doubled vocal" to Fx(hpHz=90f, deEss=.3f, doubler=.25f, drive=.12f, reverb=.12f),
    "Dusty spring" to Fx(hpHz=45f, drive=.24f, room=3, hiss=.07f, reverb=.29f, wow=.22f),
    "Rotating cabinet" to Fx(modulation=4, chorus=.75f, speed=4.2f, drive=.23f, room=1, reverb=.22f),
    "Clean vocal" to Fx(hpHz=82f, eqDb=2f, eqHz=3100f, deEss=.42f, threshold=-18f, ratio=3f, reverb=.12f),
    "Smoky Soul" to Fx(drive=.24f, driveType=1, eqDb=2f, eqHz=700f, lowDb=1f, reverb=.18f),
    "Dusty Jazz" to Fx(hpHz=45f, lpHz=11000f, crush=.32f, drive=.24f, wow=.22f, room=2, reverb=.18f),
    "Vintage Vinyl" to Fx(hpHz=60f, lpHz=8900f, highDb=-2f, wow=.38f, vinyl=.16f, drive=.26f, width=.74f),
    "Golden Era" to Fx(eqDb=3f, eqHz=140f, drive=.31f, driveType=3, punch=.33f, crush=.34f),
    "Underground Hip-Hop" to Fx(lowDb=3f, highDb=-2f, crush=.49f, threshold=-12f, punch=.31f),
    "90s Boom Bap" to Fx(punch=.54f, bands=.38f, drive=.22f, crush=.42f, lpHz=13500f),
    "Dark Cinematic" to Fx(room=1, reverb=.52f, delay=.16f, echo=2, delayMs=654f, width=1.35f, lpHz=4500f),
    "Warm Tape" to Fx(wow=.16f, drive=.29f, driveType=0, highDb=-1.5f, echo=3, delay=.14f, delayMs=115f),
    "Late Night Rhodes" to Fx(chorus=.48f, speed=1.8f, tremolo=.19f, drive=.18f, reverb=.27f, room=2),
    "Arabic Soul" to Fx(hpHz=90f, highDb=1.1f, eqHz=2100f, eqDb=2f, delay=.25f, echo=1, reverb=.21f),
    "Deep Rap" to Fx(hpHz=26f, eqHz=72f, eqDb=2.5f, threshold=-16f, ratio=2.2f, width=.9f, drive=.15f),
    "Old Sampler" to Fx(hpHz=56f, lpHz=8200f, crush=.66f, decimation=.22f, width=.45f, drive=.19f),
    "Master · Soul" to Fx(bands=.27f, width=1.04f, drive=.06f, limiter=true, ceiling=-1f),
    "Master · Hip-Hop" to Fx(bands=.38f, lowDb=1.4f, punch=.26f, drive=.09f, driveType=3, limiter=true, ceiling=-1f),
)

@Composable
fun FxScreen(
    en: Boolean,
    title: String,
    track: Track,
    project: Project,
    dir: File,
    playing: Boolean,
    onPlay: () -> Unit,
    onChange: (Fx) -> Unit,
    onClose: () -> Unit,
    live: FloatArray? = null,
    onPreview: (Fx) -> Unit = {},
) {
    fun t(ru: String, english: String) = if (en) english else ru
    val fx = track.fx
    val controls = InsertControls(onChange,onPreview)
    val master = project.master.id == track.id
    var tab by remember(track.id) { mutableIntStateOf(if (master) 4 else 0) }
    var alternate by remember(track.id) { mutableStateOf(fx) }
    var isB by remember(track.id) { mutableStateOf(false) }
    var presets by remember { mutableStateOf(false) }
    val accent = MaterialTheme.colorScheme.primary

    Column(Modifier.fillMaxSize().background(Color(0xff151719))) {
        Row(Modifier.fillMaxWidth().background(panel).padding(horizontal=8.dp),
            verticalAlignment=Alignment.CenterVertically) {
            TextButton(onClick=onClose) { Text(t("Назад", "Back")) }
            Text("FX  ·  $title", Modifier.weight(1f), color=ink, fontWeight=FontWeight.Bold,
                maxLines=1, overflow=TextOverflow.Ellipsis)
            TextButton(onClick=onPlay) { Text(if (playing) t("Пауза","Pause") else t("Пуск","Play"), color=mint) }
            TextButton(onClick={ onChange(fx.copy(bypass=!fx.bypass)) }) {
                Text(if (fx.bypass) t("Обход","Bypass") else t("Вкл","On"),
                    color=if (fx.bypass) hot else accent)
            }
        }
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal=6.dp),
            verticalAlignment=Alignment.CenterVertically) {
            TextButton(onClick={ presets=true }) { Text(t("Пресеты","Presets")) }
            TextButton(onClick={ val next = alternate; alternate = fx; isB = !isB; onChange(next) }) {
                Text(if (isB) "A / [B]" else "[A] / B",color=mint)
            }
            TextButton(onClick={ onChange(Fx()) }) { Text(t("Сброс","Reset"),color=muted) }
            Text(t("Цепь","Chain") + "  " + (fx.mix*100).roundToInt() + "%",color=ink,fontSize=13.sp)
        }
        Row(Modifier.fillMaxWidth().background(panel).horizontalScroll(rememberScrollState())) {
            listOf("EQ", t("Динамика","Dynamics"), t("Окрас","Color"), t("Пространство","Space"),
                t("Мастер","Master"), t("Голос","Voice")).forEachIndexed { index, name ->
                Column(horizontalAlignment=Alignment.CenterHorizontally) {
                    TextButton(onClick={ tab=index }) {
                        Text(name,color=if (index==tab) accent else muted)
                    }
                    Box(Modifier.width(38.dp).height(2.dp).background(if (index==tab) accent else Color.Transparent))
                }
            }
        }
        key(tab) {
            Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal=14.dp)) {
                if (tab == 0 || tab == 4) {
                    LiveScope(en, live)
                }
                if (tab == 4) {
                    OfflineMeter(en, project, dir, playing)
                }
                when (tab) {
                    0 -> controls.Equalizer(en, fx)
                    1 -> controls.Dynamics(en, fx)
                    2 -> controls.Coloration(en, fx)
                    3 -> controls.Space(en, fx)
                    4 -> controls.Master(en, fx)
                    5 -> controls.Voice(en, fx)
                }
                Section(t("Вся цепь","Whole chain"))
                controls.Param("Dry / Wet",fx.mix,0f..1f,1f,en, "%") { fx.copy(mix=it) }
                Text(t("Число · нажмите для ввода, дважды для сброса",
                    "Tap a value to enter it, double tap to reset"),
                    color=muted,fontSize=12.sp,modifier=Modifier.padding(vertical=12.dp))
                Spacer(Modifier.height(16.dp))
            }
        }
    }
    if (presets) {
        Presets(en, fx, master, { presets=false }) { onChange(it); presets=false }
    }
}

@Composable
private fun Presets(en:Boolean, fx:Fx, master:Boolean, dismiss:()->Unit, apply:(Fx)->Unit) {
    fun t(ru:String, english:String) = if(en) english else ru
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("smoky.fx", 0) }
    fun names() = prefs.all.keys.sorted()
    var saved by remember { mutableStateOf(names()) }
    var name by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest=dismiss,
        title={ Text(t("Цепочки эффектов","FX chains")) },
        text={
            Column(Modifier.verticalScroll(rememberScrollState())) {
                OutlinedTextField(value=name, onValueChange={name=it}, singleLine=true,
                    label={ Text(t("Название","Name")) })
                TextButton(enabled=name.isNotBlank(),onClick={
                    prefs.edit().putString(name.trim(),Json.encodeToString(fx)).apply()
                    saved = names()
                    name = ""
                }) {
                    Text(if (name.trim() in saved) t("Обновить","Overwrite") else t("Сохранить","Save"))
                }
                saved.forEach { key ->
                    val encoded = prefs.getString(key, "{}")!!
                    val chain = remember(encoded) {
                        runCatching { Json.decodeFromString<Fx>(encoded) }.getOrNull()
                    }
                    if (chain != null) {
                        Row(verticalAlignment=Alignment.CenterVertically) {
                            TextButton(onClick={apply(chain)}, modifier=Modifier.weight(1f)) {
                                Text(key, color=mint)
                            }
                            TextButton(onClick={
                                prefs.edit().remove(key).apply()
                                saved = names()
                            }) { Text(t("Удалить","Delete"),color=hot) }
                        }
                    }
                }
                Section(t("Студия","Studio"))
                chains.forEach { (key, chain) ->
                    TextButton(onClick={apply(if (master) chain.copy(limiter=true,ceiling=-1f) else chain)}) {
                        Text(key)
                    }
                }
            }
        },
        confirmButton={ TextButton(onClick=dismiss) { Text(t("Готово","Done")) } }
    )
}

@Composable
private fun Section(name:String) {
    Row(Modifier.padding(top=16.dp,bottom=4.dp),verticalAlignment=Alignment.CenterVertically) {
        Text(name, color=mint, fontSize=13.sp,fontWeight=FontWeight.SemiBold)
        Spacer(Modifier.width(8.dp))
        HorizontalDivider(color=panel)
    }
}

private class InsertControls(val set:(Fx)->Unit, val preview:(Fx)->Unit)

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun InsertControls.Param(
    name: String, value: Float, range: ClosedFloatingPointRange<Float>, reset: Float,
    en: Boolean, unit: String = "%", logarithmic: Boolean = false, change:(Float)->Fx
) {
    val scale = if (unit=="%") 100f else 1f
    val step = when {
        unit == "Hz" && range.endInclusive < 20f -> .01f
        scale == 100f || unit == "Hz" -> 1f
        else -> 0.1f
    }
    val v = value.coerceIn(range)
    var draft by remember(v) { mutableFloatStateOf(v) }
    var edit by remember { mutableStateOf(false) }
    var field by remember { mutableStateOf("") }
    fun format(x:Float):String =
        when (step) {
            1f -> (x*scale).roundToInt().toString()
            .01f -> "%.2f".format(Locale.US,x)
            else -> number((x*scale).toDouble())
        }
    fun exact() { field=format(v); edit=true }
    fun inverse(x:Float) = if (logarithmic) ln(1+x) else x
    fun direct(x:Float) = if (logarithmic) exp(x)-1 else x
    Row(Modifier.fillMaxWidth().heightIn(min=50.dp),verticalAlignment=Alignment.CenterVertically) {
        Text(name, color=ink,fontSize=13.sp,modifier=Modifier.weight(1.05f))
        Slider(
            value=inverse(draft),
            onValueChange={
                draft=(round(direct(it)*scale/step)*step/scale).coerceIn(range)
                preview(change(draft))
            },
            valueRange=inverse(range.start)..inverse(range.endInclusive),
            onValueChangeFinished={ set(change(draft)) },
            modifier=Modifier.weight(1.4f).padding(horizontal=6.dp)
        )
        Box(Modifier.width(79.dp).height(46.dp)
            .combinedClickable(onClick=::exact,onLongClick=::exact,onDoubleClick={set(change(reset))}),
            contentAlignment=Alignment.CenterEnd) {
            Text(format(draft) + (if (unit=="%") "%" else " $unit"),
                color=if (draft == reset) muted else MaterialTheme.colorScheme.primary,
                fontFamily=FontFamily.Monospace,fontSize=12.sp)
        }
    }
    if (edit) {
        val input = field.replace(',','.').toFloatOrNull()?.div(scale)?.takeIf { it in range }
        AlertDialog(
            onDismissRequest={edit=false},
            title={Text(name)},
            text={ OutlinedTextField(value=field,onValueChange={field=it}, singleLine=true,
                label={ Text("${format(range.start)} … ${format(range.endInclusive)} $unit") }) },
            dismissButton={TextButton(onClick={edit=false}){Text(if(en) "Cancel" else "Отмена")}},
            confirmButton={TextButton(enabled=input!=null,onClick={input?.let { set(change(it)) }; edit=false}){Text("OK")}}
        )
    }
}

@Composable
private fun Select(labels: List<String>, index:Int, apply:(Int)->Unit) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
        labels.forEachIndexed { i,name ->
            TextButton(onClick={apply(i)}) {
                Text(name,color=if (index==i) MaterialTheme.colorScheme.primary else muted)
            }
        }
    }
}

@Composable
private fun InsertControls.Equalizer(en:Boolean, f:Fx) {
    Section(if(en) "Filtering · 0 = off" else "Фильтры · 0 = выкл")
    Param("HP",f.hpHz,0f..5000f,0f,en,"Hz",true) { f.copy(hpHz=it) }
    Param("LP",f.lpHz,0f..22000f,0f,en,"Hz",true) { f.copy(lpHz=it) }
    Param("Notch",f.notch,0f..20000f,0f,en,"Hz",true) { f.copy(notch=it) }
    Section(if(en) "Parametric" else "Параметрический")
    Param(if(en) "Gain" else "Усиление",f.eqDb,-18f..18f,0f,en,"dB") { f.copy(eqDb=it) }
    Param(if(en) "Frequency" else "Частота",f.eqHz,20f..20000f,1500f,en,"Hz",true) { f.copy(eqHz=it) }
    Param("Q",f.eqQ,.1f..12f,1f,en,"") { f.copy(eqQ=it) }
    Param("Low shelf",f.lowDb,-15f..15f,0f,en,"dB") { f.copy(lowDb=it) }
    Param("High shelf",f.highDb,-15f..15f,0f,en,"dB") { f.copy(highDb=it) }
    Section(if(en) "Graphic · 8 bands" else "Графический · 8 полос")
    listOf("63","125","250","500","1k","2k","4k","8k").forEachIndexed { i,hz ->
        Param("$hz Hz",f.graphic.getOrNull(i) ?: 0f,-12f..12f,0f,en,"dB") { value ->
            f.copy(graphic=List(8) { j -> if (i==j) value else f.graphic.getOrNull(j) ?: 0f })
        }
    }
}

@Composable
private fun InsertControls.Dynamics(en:Boolean, f:Fx) {
    Section(if(en) "Gate and compression · 0 dB = off" else "Гейт и компрессия · 0 дБ = выкл")
    Param(if (en) "Denoise" else "Шумоподавление",f.denoise,-90f..0f,0f,en,"dB") { f.copy(denoise=it) }
    Param("Expander",f.expansion,-90f..0f,0f,en,"dB") { f.copy(expansion=it) }
    Param("Gate",f.gate,-80f..0f,0f,en,"dB") { f.copy(gate=it) }
    Param(if(en) "Threshold" else "Порог",f.threshold,-60f..0f,0f,en,"dB") { f.copy(threshold=it) }
    Param("Ratio",f.ratio,1f..20f,4f,en,"×") { f.copy(ratio=it) }
    Param(if(en) "Attack" else "Атака",f.attack,.1f..200f,8f,en,"ms",true) { f.copy(attack=it) }
    Param(if(en) "Release" else "Спад",f.release,5f..2000f,125f,en,"ms",true) { f.copy(release=it) }
    Section(if(en) "Transient and tone" else "Атака и тембр")
    Param("De-esser",f.deEss,0f..1f,0f,en) { f.copy(deEss=it) }
    Param(if(en) "Transient" else "Транзиенты",f.punch,0f..1f,0f,en) { f.copy(punch=it) }
    Param(if(en) "Multiband" else "3 полосы",f.bands,0f..1f,0f,en) { f.copy(bands=it) }
}

@Composable
private fun InsertControls.Coloration(en:Boolean, f:Fx) {
    Section(if(en) "Saturation" else "Насыщение")
    Select(listOf("Soft clip","Tube","Hard clip","Drive"),f.driveType) { set(f.copy(driveType=it)) }
    Param("Drive",f.drive,0f..1f,0f,en) { f.copy(drive=it) }
    Param("Bitcrusher",f.crush,0f..1f,0f,en) { f.copy(crush=it) }
    Param(if(en) "Sample hold" else "Дискретность",f.decimation,0f..1f,0f,en) { f.copy(decimation=it) }
    Param(if(en) "Vinyl dust" else "Винил",f.vinyl,0f..1f,0f,en) { f.copy(vinyl=it) }
    Param(if(en) "Tape hiss" else "Шум ленты",f.hiss,0f..1f,0f,en) { f.copy(hiss=it) }
    Section(if(en) "Modulation" else "Модуляция")
    Select(listOf("Chorus","Flanger","Vibrato","Phaser","Rotary"),f.modulation) { set(f.copy(modulation=it)) }
    Param(if(en) "Depth" else "Глубина",f.chorus,0f..1f,0f,en) { f.copy(chorus=it) }
    Param("Wow / Flutter",f.wow,0f..1f,0f,en) { f.copy(wow=it) }
    Param("Tremolo",f.tremolo,0f..1f,0f,en) { f.copy(tremolo=it) }
    Param("LFO",f.speed,.1f..12f,.65f,en,"Hz") { f.copy(speed=it) }
}

@Composable
private fun InsertControls.Space(en:Boolean, f:Fx) {
    Section(if(en) "Delay" else "Задержка")
    Select(listOf("Echo","Stereo","Ping pong","Tape"),f.echo) { set(f.copy(echo=it)) }
    Param("Delay",f.delay,0f..1f,0f,en) { f.copy(delay=it) }
    Param(if(en) "Time" else "Время",f.delayMs,5f..1800f,300f,en,"ms") { f.copy(delayMs=it) }
    Param(if(en) "Feedback" else "Повтор",f.feedback,0f..0.9f,.32f,en) { f.copy(feedback=it) }
    Section(if(en) "Reverb" else "Реверберация")
    Select(listOf("Room","Hall","Plate","Spring"),f.room) { set(f.copy(room=it)) }
    Param("Reverb",f.reverb,0f..1f,0f,en) { f.copy(reverb=it) }
}

@Composable
private fun InsertControls.Voice(en:Boolean, f:Fx) {
    Section(if (en) "Pitch · monophonic, experimental" else "Высота · один голос, эксперимент")
    Select(if (en) listOf("Chromatic","Major","Minor") else listOf("Хроматика","Мажор","Минор"),
        f.scale) { set(f.copy(scale=it)) }
    if (f.scale != 0) Select(listOf("C","C♯","D","D♯","E","F","F♯","G","G♯","A","A♯","B"),
        f.root) { set(f.copy(root=it)) }
    Param(if(en) "Correction" else "Коррекция",f.tune,0f..1f,0f,en) { f.copy(tune=it) }
    Param(if(en) "Vowel EQ" else "Формантный EQ",f.formant,-12f..12f,0f,en,"st") { f.copy(formant=it) }
    Section(if(en) "Voices" else "Голоса")
    Param("Doubler",f.doubler,0f..1f,0f,en) { f.copy(doubler=it) }
    Param("Harmony",f.harmony,0f..1f,0f,en) { f.copy(harmony=it) }
    Param(if(en) "Interval" else "Интервал",f.interval,-12f..12f,7f,en,"st") { f.copy(interval=it) }
    Text(if(en) "Pitch correction adds about 25 ms of delay. Use on isolated vocals."
        else "Коррекция добавляет около 25 мс задержки. Используйте на отдельном вокале.",
        color=muted,fontSize=12.sp)
}

@Composable
private fun InsertControls.Master(en:Boolean, f:Fx) {
    Section(if(en) "Stereo" else "Стерео")
    Param(if(en) "Width" else "Ширина",f.width,0f..2f,1f,en) { f.copy(width=it) }
    Select(listOf(if(en) "Normal" else "Обычная", if(en) "Invert polarity" else "Инверсия"),if (f.polarity) 1 else 0) {
        set(f.copy(polarity=it==1))
    }
    Section(if(en) "Sample peak limiter" else "Лимитер пиков")
    Select(if (en) listOf("Off","On") else listOf("Выкл","Вкл"),if(f.limiter) 1 else 0) {
        set(f.copy(limiter=it==1))
    }
    Param(if(en) "Ceiling" else "Потолок",f.ceiling,-12f..0f,-.5f,en,"dB") { f.copy(ceiling=it) }
}

@Composable
private fun LiveScope(en: Boolean, live: FloatArray?) {
    val meter = remember { Spectrum() }
    val result = remember(live) { live?.let(meter::measure) }
    val accent = MaterialTheme.colorScheme.primary
    Section(if(en) "Master · live" else "Мастер · в реальном времени")
    if (result == null || live == null) {
        Text(if(en) "Play to see the spectrum and stereo field" else "Включите воспроизведение для анализа спектра и стереополя",
            color=muted,fontSize=13.sp)
        return
    }
    val (levels, bars) = result
    Row(Modifier.fillMaxWidth().height(104.dp).background(Color(0xff101214), RoundedCornerShape(6.dp)).padding(8.dp),
        horizontalArrangement=Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f)) {
            Canvas(Modifier.fillMaxWidth().weight(1f)) {
                val dx = size.width / bars.size
                repeat(5) {
                    val y = it * size.height / 4f
                    drawLine(panel,Offset(0f,y),Offset(size.width,y))
                }
                bars.forEachIndexed { i, value ->
                    val h = value * size.height
                    drawRect(if (value >= .99f) hot else if (value >= .8f) accent else mint,
                        Offset(i*dx,size.height-h), Size(dx*.75f,h))
                }
            }
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween) {
                for (s in listOf("40","300","2k","20k")) Text(s,fontSize=10.sp,color=muted)
            }
        }
        Canvas(Modifier.fillMaxHeight().aspectRatio(1f)) {
            val r = size.minDimension / 2
            val c = center
            drawLine(panel,Offset(c.x,0f),Offset(c.x,size.height))
            drawLine(panel,Offset(0f,c.y),Offset(size.width,c.y))
            drawLine(panel,Offset.Zero,Offset(size.width,size.height))
            drawLine(panel,Offset(size.width,0f),Offset(0f,size.height))
            for (i in 0 until live.size-1 step 4) {
                val x = ((live[i] - live[i+1]) * .5f).coerceIn(-1f,1f)
                val y = ((live[i] + live[i+1]) * .5f).coerceIn(-1f,1f)
                drawCircle(mint.copy(alpha=.6f), 1.dp.toPx(),Offset(c.x+r*x,c.y-r*y))
            }
        }
    }
    Readout(levels)
}

@Composable
private fun Readout(r: Readings) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical=4.dp),
        horizontalArrangement=Arrangement.spacedBy(14.dp)) {
        Text("Peak ${number(r.peak)}",color=if(r.peak>=0) hot else ink,fontSize=12.sp)
        Text("RMS ${number(r.rms)}",color=ink,fontSize=12.sp)
        Text("L/R ${number(r.correlation)}",color=if (r.correlation < 0) hot else mint,fontSize=12.sp)
        Text("dBFS",color=muted,fontSize=12.sp)
    }
}

@Composable
private fun OfflineMeter(en:Boolean, project:Project, dir:File, playing:Boolean) {
    var analyze by remember(project) { mutableStateOf(false) }
    var progress by remember(project) { mutableIntStateOf(0) }
    var result by remember(project) { mutableStateOf<Readings?>(null) }
    var error by remember(project) { mutableStateOf<String?>(null) }
    LaunchedEffect(analyze, project) {
        if (!analyze || project.end <= 0) return@LaunchedEffect
        progress = 0
        error = null
        result = null
        try {
            result = withContext(Dispatchers.Default) {
                analyzeMix(dir,project) { if (it != progress) progress = it }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = e.message ?: e.javaClass.simpleName
        } finally {
            analyze = false
        }
    }
    Section(if (en) "Mix to last clip · 4× peak estimate" else "До конца клипов · оценка пика 4×")
    TextButton(onClick={analyze=!analyze},enabled=project.end>0) {
        Text(if (analyze) "$progress%  " + (if(en) "Cancel" else "Отмена")
            else if(en) "Analyze mix" else "Измерить микс")
    }
    error?.let { Text(it,color=hot) }
    result?.let { v ->
        val tp = requireNotNull(v.interpolatedPeak)
        Row(horizontalArrangement=Arrangement.spacedBy(18.dp)) {
            Text((v.integrated?.let { number(it) } ?: "—") + " LUFS-I",color=ink,fontWeight=FontWeight.Bold)
            Text("≈ ${number(tp)} dBTP",color=if(tp>0) hot else mint,fontWeight=FontWeight.Bold)
        }
        Readout(v)
        ReferencePicker(en,project,dir,playing,v)
    }
}


internal suspend fun analyzeMix(dir: File, project: Project, onProgress: (Int) -> Unit): Readings {
    val end = project.end
    val meter = Loudness()
    val block = FloatArray(2*BLOCK)
    var at = 0L
    Renderer(dir,project).use { renderer ->
        while (at < end) {
            currentCoroutineContext().ensureActive()
            val n = min(BLOCK.toLong(), end-at).toInt()
            renderer.render(at,n,block)
            meter.feed(block,n)
            at += n
            onProgress((100.0*at/end).toInt())
        }
    }
    return meter.finish()
}
