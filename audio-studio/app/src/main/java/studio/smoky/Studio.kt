package studio.smoky

import android.app.Application
import android.media.*
import android.net.Uri
import android.provider.DocumentsContract
import android.widget.Toast
import androidx.compose.runtime.*
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.room.*
import kotlinx.coroutines.*
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.math.*

@Entity data class Recent(@PrimaryKey val id: String, val name: String, val accessed: Long)
@Dao interface Recents {
    @Insert(onConflict = OnConflictStrategy.REPLACE) fun touch(item: Recent)
    @Query("SELECT * FROM Recent ORDER BY accessed DESC") fun all(): List<Recent>
    @Query("DELETE FROM Recent WHERE id=:id") fun forget(id: String)
}
@Database(entities = [Recent::class], version = 1)
abstract class StudioIndex : RoomDatabase() { abstract fun recent(): Recents }

val colors = listOf(0xff70d1bc, 0xffffb251, 0xffac9de3, 0xff70ade3, 0xffe1898e, 0xffb7cd78, 0xffd49fd3).map { it.toInt() }
data class Bounce(val mp3:Boolean=false, val flac:Boolean=false, val bits:Int=24, val rate:Int=RATE, val tail:Int=2, val scope:Int=0, val dry:Boolean=false)
enum class Page { TIMELINE, MIX, FX, MUSIC, SETTINGS, PROJECTS, EDITOR, EXPORT, CHANNEL, TEMPO }
fun formatTime(frame: Long): String {
    val ms = frame * 1000 / RATE
    return "%02d:%02d.%03d".format(java.util.Locale.US, ms / 60000, ms / 1000 % 60, ms % 1000)
}

@OptIn(ExperimentalCoroutinesApi::class)
class Studio(val app: Application) : AndroidViewModel(app) {
    private val prefs = app.getSharedPreferences("studio", 0)
    val db = Room.databaseBuilder(app, StudioIndex::class.java, "recent.db").build()
    val disk = Dispatchers.IO.limitedParallelism(1)
    val files = Projects(File(app.filesDir, "sessions"))
    private val io = Transport(app)
    val audio = app.getSystemService(AudioManager::class.java)
    var opt by mutableStateOf(runCatching {
        Json.decodeFromString<Options>(prefs.getString("options", "{}")!!)
    }.getOrDefault(Options()))
        private set
    val en get() = opt.en
    fun t(ru:String, english:String) = if (en) english else ru
    fun options(o: Options) {
        opt = o
        io.click = o.metronome
        prefs.edit().putString("options", Json.encodeToString(o)).apply()
    }
    var page by mutableStateOf(Page.TIMELINE)
    var back by mutableStateOf(Page.TIMELINE)
    var musicTab by mutableIntStateOf(0)
    var p by mutableStateOf(Project())
        private set
    var history = History(p)
    var folder by mutableStateOf(app.filesDir)
    var selected by mutableStateOf(p.tracks.first().id)
    val track get() = p.tracks.firstOrNull { it.id == selected } ?: p.tracks.first()
    var fxId by mutableStateOf("")
    val fxTrack get() = (p.tracks + p.master).find { it.id == fxId } ?: track
    var ids by mutableStateOf(setOf<String>())
    var multiple by mutableStateOf(false)
    val clip get() = track.clips.find { it.id in ids }
    var clipboard by mutableStateOf<List<Clip>>(emptyList())
    var time by mutableLongStateOf(0)
    var start by mutableLongStateOf(0)
    var end by mutableLongStateOf(0)
    var cycle by mutableStateOf(false)
    var punch by mutableStateOf(false)
    val range get() = if (end > start) start until end else 0L until p.end
    var playing by mutableStateOf(false)
    var recording by mutableStateOf(false)
    var stats by mutableStateOf(Stats())
    var switching by mutableStateOf(false)
    var ready by mutableStateOf(false)
    var busy by mutableStateOf("")
    var progress by mutableFloatStateOf(-1f)
    @Volatile var cancel = false
    var bounce by mutableStateOf(Bounce())
    var zoom by mutableFloatStateOf(48f)
    var left by mutableLongStateOf(0)
    var focus by mutableStateOf(false)
    private var auto: Job? = null
    private var after: (() -> Unit)? = null
    private val routes = object : AudioDeviceCallback() {
        override fun onAudioDevicesRemoved(devices: Array<out AudioDeviceInfo>) {
            if (playing && devices.any { it.id in listOf(stats.output, stats.input, opt.input, opt.output) })
                io.interrupt(t("Устройство отключено", "Device disconnected"))
        }
    }

    init {
        audio.registerAudioDeviceCallback(routes, null)
        work(t("Открытие", "Opening"), {
            val recent = runCatching { db.recent().all().firstOrNull()?.id }.getOrNull()
            val old = recent?.let { runCatching { files.load(it) }.getOrNull() }
            val item = old ?: files.list().firstOrNull() ?: fresh()
            load(item)
        }, ::replace)
    }
    fun fresh() = Project(name = t("Новый проект", "New session"),
        tracks = listOf(Track(name=t("Бит","Beat")),Track(name=t("Вокал","Vocal"), color=colors[1], arm=true)))
    fun say(s:String) = Toast.makeText(app,s,Toast.LENGTH_LONG).show()
    fun <T> work(label: String, task: () -> T, done: (T) -> Unit) {
        if (busy.isNotEmpty()) return
        busy = label
        cancel = false
        viewModelScope.launch {
            try { done(withContext(disk) { task() }) }
            catch (e: Exception) {
                if (e !is CancellationException) say(t("Ошибка","Error") + " · " + (e.message ?: e.javaClass.simpleName))
            } finally { busy = ""; progress = -1f; switching = false }
        }
    }
    private fun load(item: Project): Project {
        val next = Take.recover(item, files.dir(item), files::save)
        files.save(next)
        runCatching { db.recent().touch(Recent(item.id,item.name,System.currentTimeMillis())) }
        return next
    }
    private fun replace(next: Project) {
        p = next
        history = History(next)
        folder = files.dir(next)
        selected = next.tracks.first().id
        ids = emptySet()
        clipboard = emptyList()
        left = 0; time = 0; start = 0; end = 0; cycle = false; punch = false
        page = Page.TIMELINE
        ready = true
    }
    fun switch(task: () -> Project) {
        if (playing || busy.isNotEmpty()) return
        val old = p
        auto?.cancel()
        switching = true
        work(t("Проекты","Sessions"), { files.save(old); load(task()) }, ::replace)
    }
    fun save(manual:Boolean=false) {
        if (!ready || switching) return
        val snap = p
        auto?.cancel()
        auto = viewModelScope.launch {
            if (!manual) delay(400)
            try {
                withContext(disk) { files.save(snap) }
                if (manual) say(t("Проект сохранён","Saved"))
            } catch (e: Exception) {
                if (e !is CancellationException) say(t("Не удалось сохранить","Save failed") + " · " + e.message)
            }
        }
    }
    fun change(next:Project, commit:Boolean=true) {
        p = if (commit) history.apply(next) else next
        io.project = p
        if (commit) save()
    }
    fun undo(redo:Boolean=false) {
        val next = if (redo) history.redo() else history.undo()
        change(next)
        if (next.tracks.none { it.id == selected }) selected = next.tracks.first().id
    }
    fun setTrack(item:Track, commit:Boolean=true) {
        val old = p.tracks.firstOrNull { it.id==item.id }
        val adjusted = if (old?.linked==true && item.linked && old.volume!=item.volume) {
            val delta = item.volume-old.volume
            p.copy(tracks=p.tracks.map {
                if(it.id==item.id) item
                else if (it.linked) it.copy(volume=(it.volume+delta).coerceIn(-72f,12f)) else it
            })
        } else p.editTrack(item.id) { item }
        change(adjusted,commit)
    }
    fun arm(item: Track) {
        change(p.copy(tracks=p.tracks.map { it.copy(arm = it.id == item.id && !it.arm) }))
        select(item)
    }
    fun select(item: Track, c: Clip?=null) {
        selected = item.id
        if (c==null) { ids=emptySet(); return }
        val members=if(c.group==null) setOf(c.id) else p.tracks.flatMap { it.clips }
            .filter { it.group==c.group }.mapTo(mutableSetOf()) { it.id }
        ids = when {
            !multiple -> members
            c.id in ids -> ids - members
            else -> ids + members
        }
    }
    fun addTrack() {
        val n = p.tracks.size
        val item = Track(name=t("Аудио ","Audio ") + (n + 1), color=colors[n % colors.size])
        change(p.copy(tracks=p.tracks + item)); select(item)
    }
    fun fx(item: Track) { fxId = item.id; back = page; page = Page.FX }
    fun quantize(frame: Long): Long {
        val step = RATE * 60.0 / p.bpm / max(1,opt.snap)
        return max(0, if (opt.snap == 0) frame else ((frame / step).roundToLong() * step).roundToLong())
    }
    fun seek(frame: Long) {
        if (recording) return
        if (playing) stop { time = frame.coerceAtLeast(0); play() }
        else time = frame.coerceAtLeast(0)
    }
    fun play(record: Boolean=false) {
        if (playing) { stop(); return }
        if (!record && p.end <= 0) { say(t("Добавьте аудио или MIDI","Add audio or MIDI")); return }
        val target = if (record) p.tracks.firstOrNull { it.arm } else null
        if (record && target == null) { say(t("Включите R на дорожке","Arm a track with R")); return }
        val limit = if (record && punch && end > start) end else null
        val loop = if (!record && cycle && !range.isEmpty()) range else null
        if (limit != null) time = start
        else if (loop != null && time !in loop) time=loop.first
        else if (!record && time >= p.end) time = 0
        val beginning = time
        if (record) save(true)
        playing = true
        recording = record
        stats = Stats(position=time)
        io.run(folder,p,opt,time,target?.id,loop,limit,{ result ->
            stats = result
            time = result.position
        }) { error ->
            playing = false
            recording = false
            stats = stats.copy(mic=0f, peaks=floatArrayOf(), count=0, live=null)
            if (error != null) say(t("Звук остановлен","Audio stopped") + " · " + error)
            if (record) {
                // Don't let a pending onStop snapshot overwrite a recovered take.
                auto?.cancel()
                val snapshot = p
                work(t("Сохранение дубля","Saving take"), { Take.recover(snapshot,folder,files::save) }) { recovered ->
                    val item = recovered.tracks.find { it.id == target?.id }
                    val take = item?.clips?.lastOrNull()
                    if (item != null && take != null && take.id !in snapshot.tracks.flatMap { it.clips }.map { it.id }) {
                        val result = if (limit != null && take.end > limit) recovered.editClip(take.id) { it.trim(it.start,limit) } else recovered
                        change(result)
                        selected = item.id
                        ids = setOf(take.id)
                    }
                    time = beginning
                }
            }
            val action = after
            after = null
            action?.invoke()
        }
    }
    fun stop(callback:(() -> Unit)?=null) {
        if (playing) { after = callback; io.stop() } else callback?.invoke()
    }
    fun addAudio(uri: Uri) {
        val dest = track
        val frame = time
        work(t("Импорт аудио","Importing audio"), { Media.import(app,uri,folder).copy(start=frame) }) {
            setTrack(dest.copy(clips=dest.clips + it))
            select(dest,it)
        }
    }
    fun music(tab:Int) {
        stop { musicTab=tab; page=Page.MUSIC }
    }
    fun rendered(clips: List<Clip>) {
        if (clips.isEmpty()) return
        val c = clip
        var item = track
        var next = p
        for ((i, part) in clips.withIndex()) {
            if (part.id == c?.id) {
                next = next.editClip(c.id) { part.copy(start=c.start) }
            } else {
                val newClip = part.copy(start=time + part.start)
                if (i==0 && track.clips.isEmpty()) next = next.editTrack(track.id) { it.copy(clips=listOf(newClip), name=part.name) }
                else {
                    val tr = Track(name=part.name, clips=listOf(newClip), color=colors[next.tracks.size % colors.size])
                    next = next.copy(tracks=next.tracks + tr)
                    if (i==0) item = tr
                }
            }
        }
        change(next)
        selected = item.id; ids = setOf(clips.first().id); page=Page.TIMELINE
    }
    fun selectedClips() = p.tracks.flatMap { it.clips }.filter { it.id in ids }
    fun edit(block:(Clip)->List<Clip>) = change(p.copy(tracks=p.tracks.map { tr ->
        tr.copy(clips=tr.clips.flatMap { if (it.id in ids) block(it) else listOf(it) })
    }))
    fun paste(duplicate:Boolean) {
        val clips = if (duplicate) selectedClips() else clipboard
        if (clips.isEmpty()) return
        val origin = clips.minOf { it.start }
        val delta = (if (duplicate) clips.maxOf { it.end } else time) - origin
        val groups=mutableMapOf<String,String>()
        val copies = clips.associate { c ->
            c.id to c.copy(id=uid(),start=c.start+delta,group=c.group?.let { groups.getOrPut(it,::uid) })
        }
        if (!duplicate) setTrack(track.copy(clips=track.clips + copies.values))
        else change(p.copy(tracks=p.tracks.map { tr ->
            tr.copy(clips=tr.clips + tr.clips.mapNotNull { copies[it.id] })
        }))
        ids = copies.values.mapTo(mutableSetOf()) { it.id }
    }
    fun process(task:(Clip)->List<Clip>) {
        val c = clip ?: return
        work(t("Обработка","Processing"), { task(c) }) { clips ->
            edit { if (it.id == c.id) clips else listOf(it) }
            ids = clips.map { it.id }.toSet()
        }
    }
    fun export(uri:Uri, archive:Boolean=false) {
        val b = bounce
        val snapshot = p
        val a = if (b.scope == 1) start else 0L
        val z = if (b.scope == 1) end else p.end
        work(t("Экспорт","Export"), {
            var peak = 0f
            val mix = if (b.dry) snapshot.copy(tracks=snapshot.tracks.map { it.unfreeze().copy(fx=Fx(),duck=0f) },
                master=snapshot.master.copy(fx=Fx())) else snapshot
            val resolver = app.contentResolver
            try {
                requireNotNull(resolver.openOutputStream(uri,"wt")).use { stream ->
                    if (archive) files.backup(snapshot,stream)
                    else if (b.scope==2) ZipOutputStream(stream.buffered()).use { zip ->
                        mix.tracks.forEachIndexed { index,tr ->
                            val name = tr.name.replace(Regex("[^\\p{L}\\p{N} _-]"), "_")
                            zip.putNextEntry(ZipEntry("${index+1}-$name.wav"))
                            val stem = mix.copy(tracks=mix.tracks.map {
                                if (it.id==tr.id) it.copy(mute=false,solo=true) else it.copy(solo=false)
                            })
                            peak = max(peak,Wav.export(folder,stem,zip,b.bits,b.rate,a,z,b.tail*RATE.toLong()) {
                                progress=(index+it)/mix.tracks.size; !cancel
                            })
                            zip.closeEntry()
                        }
                    } else if (b.mp3) peak = Mp3.export(folder,mix,stream,192,b.rate,a,z,b.tail*RATE.toLong()) {
                        progress=it; !cancel
                    } else if (b.flac) peak = Flac.export(folder,mix,stream,b.bits,b.rate,a,z,b.tail*RATE.toLong()) {
                        progress=it; !cancel
                    } else peak = Wav.export(folder,mix,stream,b.bits,b.rate,a,z,b.tail*RATE.toLong()) {
                        progress=it; !cancel
                    }
                }
            } catch (e: Exception) {
                runCatching { DocumentsContract.deleteDocument(resolver,uri) }
                throw e
            }
            peak
        }) { peak ->
            say(if (peak>1f) t("Пик выше 0 дБ","Peak over 0 dB") else t("Экспорт завершён","Export complete"))
            page=Page.TIMELINE
        }
    }
    override fun onCleared() {
        audio.unregisterAudioDeviceCallback(routes)
        io.stop()
        db.close()
    }
}

fun Studio.freeze(track: Track) {
    work(t("Рендер канала","Rendering channel"), {
        if (track.frozen) track.unfreeze() else track.freeze(folder, if(track.fx.delay>0 || track.fx.reverb>0) 2L*RATE else 0L)
    }) { setTrack(it) }
}
