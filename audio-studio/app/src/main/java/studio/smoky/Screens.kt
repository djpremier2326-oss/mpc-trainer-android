package studio.smoky

import android.media.AudioManager
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.*
import kotlinx.coroutines.*
import kotlin.math.*

@Composable
private fun Sheet(s: Studio, label: String, content:@Composable ColumnScope.()->Unit) {
    Column(Modifier.fillMaxSize()) {
        Header(s,label)
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(vertical=10.dp),
            verticalArrangement=Arrangement.spacedBy(4.dp),content=content)
    }
}
@Composable private fun Label(label:String,color:Color=Muted) {
    Caption(label,color,13,Modifier.padding(start=14.dp,top=10.dp,bottom=3.dp,end=12.dp))
}

@Composable
fun Tempo(s:Studio) {
    Sheet(s,s.t("Транспорт","Transport")) {
        Label(s.t("Темп и размер","Tempo and meter"))
        Param(s,"BPM",s.p.bpm.toFloat(),30f..300f,90f) { s.change(s.p.copy(bpm=it.roundToInt())) }
        Strip {
            for(n in listOf(2,3,4,5,6,7,8,9,12)) Key("$n/4",s.p.beats==n) { s.change(s.p.copy(beats=n)) }
        }
        Label(s.t("Отсчёт перед записью, такты","Count-in, bars"))
        Strip {
            for(n in 0..4) Key(n.toString(),s.opt.countBars==n) { s.options(s.opt.copy(countBars=n)) }
            Key(s.t("Метроном","Click"),s.opt.metronome) { s.options(s.opt.copy(metronome=!s.opt.metronome)) }
        }
        Label("A  ${formatTime(s.start)}     B  ${formatTime(s.end)}",Mint)
        Strip {
            Key("A ← "+formatTime(s.time)) { s.start=s.time }
            Key("B ← "+formatTime(s.time),enabled=s.time>s.start) { s.end=s.time }
            Key("Punch",s.punch,Red,s.end>s.start) { s.punch=!s.punch }
            Key(s.t("Очистить","Clear")) { s.start=0;s.end=0;s.punch=false }
        }
        Label(s.t("Маркеры","Markers"))
        Strip {
            Key("+ "+formatTime(s.time)) { s.change(s.p.copy(markers=(s.p.markers+s.time).distinct().sorted())) }
            for (marker in s.p.markers) Key(formatTime(marker),tint=Mint) { s.seek(marker);s.left=marker;s.page=Page.TIMELINE }
            Key(s.t("Убрать все","Clear all"),enabled=s.p.markers.isNotEmpty()) { s.change(s.p.copy(markers=emptyList())) }
        }
    }
}

@Composable
fun ChannelSettings(s:Studio) {
    val tr=s.track
    var name by remember { mutableStateOf(false) }
    var delete by remember { mutableStateOf(false) }
    var mode by remember { mutableIntStateOf(0) }
    val curves = when (mode) {
        0 -> tr.automation.map { Keyframe(it.frame,it.db) }
        1 -> tr.panCurve
        else -> tr.wetCurve
    }
    fun setCurve(nodes:List<Keyframe>) = s.setTrack(when(mode) {
        0 -> tr.copy(automation=nodes.map { Point(it.frame,it.value) })
        1 -> tr.copy(panCurve=nodes)
        else -> tr.copy(wetCurve=nodes)
    })
    var gain by remember(mode) { mutableFloatStateOf(curves.firstOrNull { it.frame==s.time }?.value ?: if(mode==2) 1f else 0f) }
    Sheet(s,tr.name) {
        Strip {
            Key(s.t("Название","Name")) { name=true }
            Key("FX",tr.fx!=Fx()) { s.fx(tr) }
            Key("M",tr.mute) { s.setTrack(tr.copy(mute=!tr.mute)) }
            Key("S",tr.solo,Mint) { s.setTrack(tr.copy(solo=!tr.solo)) }
            Key("R",tr.arm,Red,!s.recording) { s.arm(tr) }
        }
        Strip { colors.forEach { argb ->
            Key(if(tr.color==argb) "✓" else "●",tr.color==argb,Color(argb)) { s.setTrack(tr.copy(color=argb)) }
        } }
        Param(s,s.t("Уровень, дБ","Volume dB"),tr.volume,-72f..12f) { s.setTrack(tr.copy(volume=it)) }
        Param(s,s.t("Панорама","Pan"),tr.pan,-1f..1f) { s.setTrack(tr.copy(pan=it)) }
        if (tr.frozen) Text(s.t("Разморозка восстановит исходные клипы и эффекты. Правки замороженного звука можно вернуть отменой.","Thawing restores original clips and effects. Undo brings back changes to frozen audio."),Modifier.padding(12.dp),color=Muted)
        val buses=s.p.tracks.filter { it.bus }
        if (!tr.bus && buses.isNotEmpty()) {
            Label(s.t("Выход","Output"))
            Strip {
                Key("Master",tr.outputId==null) { s.setTrack(tr.copy(outputId=null)) }
                buses.forEach { bus -> Key(bus.name,tr.outputId==bus.id) { s.setTrack(tr.copy(outputId=bus.id)) } }
            }
            Label(s.t("Посыл","Send"))
            Strip {
                Key("—",tr.sendId==null) { s.setTrack(tr.copy(sendId=null)) }
                buses.forEach { bus -> Key(bus.name,tr.sendId==bus.id) { s.setTrack(tr.copy(sendId=bus.id)) } }
            }
            if (tr.sendId!=null) Param(s,"AUX · dB",tr.sendDb,-72f..6f,-12f) { s.setTrack(tr.copy(sendDb=it)) }
        }
        Label("Sidechain")
        Strip {
            Key("—",tr.sidechainId==null) { s.setTrack(tr.copy(sidechainId=null)) }
            s.p.tracks.filter { it.id!=tr.id && !it.bus }.forEach { src ->
                Key(src.name,tr.sidechainId==src.id) { s.setTrack(tr.copy(sidechainId=src.id,duck=max(6f,tr.duck))) }
            }
        }
        if (tr.sidechainId!=null) Param(s,"Duck · dB",tr.duck,0f..30f) { s.setTrack(tr.copy(duck=it)) }
        Label(s.t("Автоматизация","Automation")+"   ·   "+formatTime(s.time))
        Strip {
            for ((i,title) in listOf("Gain", "Pan", "FX Mix").withIndex()) Key(title,mode==i) { mode=i }
        }
        when (mode) {
            0 -> Param(s,"Δ dB",gain,-36f..12f) { gain=it }
            1 -> Param(s,"Δ Pan",gain,-1f..1f) { gain=it }
            else -> Param(s,"× Wet",gain,0f..1f,1f) { gain=it }
        }
        Strip {
            Key(s.t("+ Точка","+ Point")) {
                setCurve((curves.filterNot { it.frame==s.time }+Keyframe(s.time,gain)).sortedBy { it.frame })
            }
            Key(s.t("Удалить точку","Remove point"),enabled=curves.any { it.frame==s.time }) {
                setCurve(curves.filterNot { it.frame==s.time })
            }
            curves.forEach { pt -> Key(formatTime(pt.frame),tint=Mint) { s.seek(pt.frame);gain=pt.value } }
        }
        Strip {
            Key(if(tr.frozen) s.t("Разморозить","Unfreeze") else s.t("Заморозить","Freeze"),enabled=(tr.frozen || tr.clips.isNotEmpty()) && !s.recording && !tr.bus) {
                s.stop { s.freeze(tr) }
            }
            Key(s.t("Удалить дорожку","Delete track"),tint=Red,enabled=s.p.tracks.size>1 && !s.recording) { delete=true }
        }
    }
    if (name) Prompt(s,s.t("Название","Name"),tr.name,{name=false}) { s.setTrack(tr.copy(name=it)) }
    if (delete) Confirm(s,tr.name,{delete=false}) {
        val tracks=s.p.tracks.filter { it.id!=tr.id }.map { t ->
            t.copy(outputId=t.outputId?.takeUnless { it==tr.id },sendId=t.sendId?.takeUnless { it==tr.id },
                sidechainId=t.sidechainId?.takeUnless { it==tr.id })
        }
        s.change(s.p.copy(tracks=tracks));s.select(tracks.first());s.page=Page.TIMELINE
    }
}
@Composable
private fun Confirm(s:Studio, title:String, close:()->Unit, action:()->Unit) {
    AlertDialog(onDismissRequest=close,title={Text(s.t("Удалить «$title»?","Delete “$title”?"))},
        confirmButton={ TextButton(onClick={close();action()}) { Text(s.t("Удалить","Delete"),color=Red) } },
        dismissButton={ TextButton(onClick=close) { Text(s.t("Отмена","Cancel")) } })
}
@Composable
fun ProjectsScreen(s:Studio,backup:()->Unit,restore:()->Unit) {
    var items by remember { mutableStateOf(emptyList<Project>()) }
    var versions by remember { mutableStateOf(emptyList<Project>()) }
    var rename by remember { mutableStateOf(false) }
    var delete by remember { mutableStateOf<Project?>(null) }
    var show by remember { mutableStateOf(false) }
    var reviewBackup by remember(s.p.id) { mutableStateOf(false) }
    LaunchedEffect(s.p.id,s.p.name,s.busy) {
        if(s.busy.isEmpty()) {
            val result=withContext(s.disk) { s.files.list() to s.files.versions(s.p.id) }
            items=result.first;versions=result.second
        }
    }
    Sheet(s,s.t("Проекты","Projects")) {
        Label(s.p.name,Amber)
        Strip {
            Key(s.t("+ Новый","+ New"),true) { s.switch { s.fresh() } }
            Key(s.t("Имя","Rename")) { rename=true }
            Key(s.t("Копия","Duplicate")) { val p=s.p;s.switch { s.files.duplicate(p) } }
            Key(s.t("Версии","Versions"),show) { show=!show }
        }
        Strip {
            Key(s.t("В архив ZIP","Backup ZIP"),tint=Mint) { reviewBackup=true }
            Key(s.t("Из архива","Restore ZIP"),tint=Mint) { restore() }
        }
        if(show) {
            Label(s.t("Предыдущие состояния","Previous snapshots"))
            versions.forEachIndexed { i,p ->
                Key("−${i+1}   ${p.name}   ${p.bpm} BPM   ${formatTime(p.end)}",tint=Ink) {
                    s.change(p);s.select(p.tracks.first());s.page=Page.TIMELINE
                }
            }
        } else items.forEach { item ->
            Row(Modifier.fillMaxWidth().padding(6.dp).background(Panel),verticalAlignment=Alignment.CenterVertically) {
                Column(Modifier.weight(1f).clickable {
                    if (item.id==s.p.id) s.page=Page.TIMELINE else s.switch { s.files.load(item.id) }
                }.padding(14.dp)) {
                    Caption(if (item.id==s.p.id) s.p.name else item.name,if(item.id==s.p.id) Mint else Ink,16)
                    Caption("${item.bpm} BPM    ${formatTime(item.end)}    ×${item.tracks.size}",Muted)
                }
                Key(s.t("Удалить","Delete"),tint=Red) { delete=item }
            }
        }
    }
    if (reviewBackup) AlertDialog(
        onDismissRequest={ reviewBackup=false },
        title={ Text(s.t("Что войдёт в ZIP","What the ZIP includes")) },
        text={ Text(s.t(
            "В архив попадёт весь аудиопул проекта, включая неиспользуемые дубли. Записи из старых версий могут содержать звук с микрофона во время отсчёта.",
            "The ZIP includes the entire project audio pool, including unused takes. Recordings from earlier versions may contain microphone audio captured during the count-in."
        )) },
        confirmButton={ TextButton(onClick={ reviewBackup=false; backup() }) { Text(s.t("Сохранить ZIP","Save ZIP")) } },
        dismissButton={ TextButton(onClick={ reviewBackup=false }) { Text(s.t("Отмена","Cancel")) } }
    )
    if(rename) Prompt(s,s.t("Проект","Session"),s.p.name,{rename=false}) { s.change(s.p.copy(name=it));s.save(true) }
    delete?.let { old -> Confirm(s,old.name,{delete=null}) {
        if (old.id==s.p.id) {
            s.switch {
                val next=s.files.list().firstOrNull { it.id!=old.id } ?: s.fresh()
                s.files.save(next)
                s.files.delete(old.id);s.db.recent().forget(old.id);next
            }
        } else s.work(s.t("Удаление","Deleting"),{ s.files.delete(old.id);s.db.recent().forget(old.id) }) {}
    } }
}
@Composable
fun ExportScreen(s:Studio,create:()->Unit) {
    val b=s.bounce
    val mp3=remember(b.rate) { Mp3.available(b.rate) }
    Sheet(s,s.t("Экспорт","Export")) {
        Label(s.p.name+"   ·   "+formatTime(s.p.end),Ink)
        Strip {
            Key(s.t("Микс","Mix"),b.scope==0) { s.bounce=b.copy(scope=0) }
            Key(s.t("Диапазон","Range"),b.scope==1,enabled=s.end>s.start) { s.bounce=b.copy(scope=1) }
            Key(s.t("Стемы ZIP","Stems ZIP"),b.scope==2) { s.bounce=b.copy(scope=2,flac=false,mp3=false) }
        }
        if(b.scope==1) Label(formatTime(s.start)+"  →  "+formatTime(s.end))
        Strip {
            Key("WAV",!b.flac && !b.mp3) { s.bounce=b.copy(flac=false,mp3=false) }
            Key("FLAC",b.flac,enabled=b.scope!=2) { s.bounce=b.copy(flac=true,mp3=false,bits=min(b.bits,24)) }
            if (mp3 && b.scope!=2) Key("MP3 · 192k",b.mp3) { s.bounce=b.copy(mp3=true,flac=false) }
            for(rate in listOf(44100,48000)) Key("$rate Hz",b.rate==rate,Mint) { s.bounce=b.copy(rate=rate,mp3=b.mp3 && Mp3.available(rate)) }
        }
        Strip {
            if (!b.mp3) for(bits in listOf(16,24,32)) Key(if(bits==32) "Float 32" else "PCM $bits",b.bits==bits,enabled=!b.flac || bits!=32) {
                s.bounce=b.copy(bits=bits)
            }
            Key("FX",!b.dry,Mint) { s.bounce=b.copy(dry=!b.dry) }
        }
        Param(s,s.t("Хвост, с","Tail, s"),b.tail.toFloat(),0f..30f,2f) { s.bounce=b.copy(tail=it.roundToInt()) }
        val duration=(if(b.scope==1) s.end-s.start else s.p.end).coerceAtLeast(0)+b.tail*RATE
        Label(formatTime(duration)+"   ·   Stereo")
        Key(s.t("Выбрать файл и сохранить","Save as"),true,enabled=s.p.end>0 && (b.scope!=1 || s.end>s.start)) { create() }
    }
}

@Composable
fun Settings(s:Studio) {
    val o=s.opt
    val info=s.stats
    var devices by remember { mutableStateOf(s.audio.getDevices(AudioManager.GET_DEVICES_ALL).toList()) }
    DisposableEffect(Unit) {
        val cb=object:android.media.AudioDeviceCallback() {
            fun refresh() {devices=s.audio.getDevices(AudioManager.GET_DEVICES_ALL).toList()}
            override fun onAudioDevicesAdded(added:Array<out android.media.AudioDeviceInfo>)=refresh()
            override fun onAudioDevicesRemoved(removed:Array<out android.media.AudioDeviceInfo>)=refresh()
        }
        s.audio.registerAudioDeviceCallback(cb,null)
        onDispose {s.audio.unregisterAudioDeviceCallback(cb)}
    }
    Sheet(s,s.t("Настройки","Settings")) {
        Strip {
            Key("Русский",!o.en) { s.options(o.copy(en=false)) }
            Key("English",o.en) { s.options(o.copy(en=true)) }
            Key(s.t("Акцент","Accent"),true) { s.options(o.copy(orange=!o.orange)) }
            Key(s.t("Весь экран","Full screen"),o.full) { s.options(o.copy(full=!o.full)) }
        }
        Strip {
            listOf(-1 to s.t("Авто","Auto"),1 to s.t("Портрет","Portrait"),0 to s.t("Альбом","Landscape")).forEach { (id,text) ->
                Key(text,o.orientation==id) { s.options(o.copy(orientation=id)) }
            }
        }
        Param(s,s.t("Высота дорожек","Track height"),o.rowHeight.toFloat(),108f..260f,112f) { s.options(o.copy(rowHeight=it.roundToInt())) }
        Label("AAudio   ·   48 kHz   ·   float32   ·   CPU ${info.load}%   ·   xruns ${info.xruns}",Mint)
        Strip {
            val modes=listOf(s.t("Экономия","Eco"),s.t("Баланс","Balanced"),s.t("Быстрый","Performance"))
            modes.forEachIndexed { index,title ->
                Key(title,index==o.profile) { s.options(o.copy(profile=index,buffer=1024 shr index)) }
            }
        }
        if(o.profile==0) Label(s.t("Спектр в реальном времени отключён","Live spectrum disabled"))
        Label(s.t("Буфер в кадрах, со следующего запуска","Buffer frames, next playback"))
        Strip {
            for (n in listOf(256,512,1024,2048)) Key(n.toString(),o.buffer==n) { s.options(o.copy(buffer=n)) }
        }
        for (input in listOf(true,false)) {
            val current=if(input) o.input else o.output
            val actual=if(input) info.input else info.output
            Label((if(input) s.t("Вход","Input") else s.t("Выход","Output"))+"   ·   ID $actual")
            fun select(id:Int) = s.options(if(input) o.copy(input=id) else o.copy(output=id))
            Strip {
                Key(s.t("Авто","Auto"),current==0) { select(0) }
                devices.filter { if(input) it.isSource else it.isSink }.forEach { item ->
                    Key("${item.productName} · ${item.id}",current==item.id) { select(item.id) }
                }
            }
        }
        Label(s.t("Задержка по меткам времени","Timestamp offset")+"   ·   ${info.latency} frames")
        Param(s,s.t("Поправка, мс","Offset, ms"),o.correction.toFloat(),-500f..500f) { s.options(o.copy(correction=it.roundToInt())) }
        Strip {
            Key(s.t("Мониторинг · только в наушниках","Monitor · headphones only"),o.monitor,Red) {
                s.options(o.copy(monitor=!o.monitor))
            }
        }
        Label(s.t("Свободно","Free")+"   ·   ${s.folder.usableSpace/1048576} MB")
        Key(s.t("Очистить кэш волн","Clear waveform cache"),enabled=!s.playing) {
            s.work(s.t("Очистка","Clearing"),{ s.folder.listFiles()?.filter { it.extension=="peaks" }?.forEach { it.delete() } }) {}
        }
    }
}
