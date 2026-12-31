package studio.smoky

import android.content.Context
import android.media.*
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import java.io.File
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.*
import kotlin.math.*

private data class Reference(val project: Project, val levels: Readings, val match: Match)

@Composable
internal fun ReferencePicker(en: Boolean, project: Project, dir: File, playing: Boolean, mix: Readings) {
    fun t(ru:String, english:String) = if (en) english else ru
    var source by remember { mutableStateOf<Uri?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { source=it }
    TextButton(onClick={ picker.launch(arrayOf("audio/*")) }, enabled=!playing && mix.integrated!=null) {
        Text(if (playing) t("Остановите микс для A/B","Stop playback for A/B")
             else t("A/B с референсом · выбрать файл","Reference A/B · choose audio"))
    }
    source?.takeIf { !playing }?.let { uri ->
        ReferenceDialog(en, project, dir, mix, uri) { source=null }
    }
}

@Composable
private fun ReferenceDialog(
    en:Boolean, project:Project, dir:File, mix:Readings, uri:Uri, dismiss:()->Unit,
) {
    fun t(ru:String, english:String) = if (en) english else ru
    val context = LocalContext.current.applicationContext
    val owner = LocalLifecycleOwner.current
    val refDir = remember(uri) { File(context.cacheDir, "reference-" + uid()) }
    var reference by remember { mutableStateOf<Reference?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableIntStateOf(-1) }
    var active by remember { mutableStateOf(false) }
    var sideB by remember { mutableStateOf(false) }
    var position by remember { mutableLongStateOf(0L) }
    val switch = remember { AtomicBoolean(false) }
    val player = remember { ComparisonPlayer() }
    val length = min(project.end, reference?.project?.end ?: 0L)
    fun stop() { player.stop(); active=false }
    fun close() { stop(); dismiss() }
    LaunchedEffect(uri) {
        try {
            reference = withContext(Dispatchers.IO) {
                check(refDir.mkdirs())
                val clip = Media.import(context,uri,refDir)
                ensureActive()
                val ref = Project(name=clip.name, tracks=listOf(Track(clips=listOf(clip))), master=Track())
                val levels = analyzeMix(refDir,ref) { loading=it }
                val match = matchLevels(mix,levels) ?: error(t("Нужен файл со звуком от 0,4 с", "Use non-silent audio of at least 0.4 s"))
                Reference(ref,levels,match)
            }
            awaitCancellation()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = e.message ?: e.javaClass.simpleName
        } finally {
            withContext(NonCancellable + Dispatchers.IO) { refDir.deleteRecursively() }
        }
    }
    DisposableEffect(owner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE) stop()
        }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer); player.stop() }
    }
    LaunchedEffect(active) {
        if (!active) return@LaunchedEffect
        val ref = reference ?: return@LaunchedEffect
        try {
            error = null
            player.stream(context, dir, project, refDir, ref, switch, position, { position=it })
            position = 0
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = e.message ?: e.javaClass.simpleName
        } finally {
            active = false
        }
    }

    AlertDialog(
        onDismissRequest=::close,
        title={ Text(t("Сравнение A/B","Reference A/B")) },
        text={
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                val ref = reference
                if (ref == null && error == null) {
                    if (loading<0) LinearProgressIndicator()
                    else LinearProgressIndicator(progress={loading/100f})
                    Text(t("Анализ референса","Measuring reference"))
                }
                ref?.let {
                    Text("A · ${project.name}")
                    Text("B · ${it.project.name}")
                    Text("%.1f / %.1f  →  %.1f LUFS-I".format(
                        Locale.US, mix.integrated, it.levels.integrated, it.match.target))
                    Spacer(Modifier.height(8.dp))
                    SingleChoiceComparison(sideB, en) { next -> sideB = next; switch.set(next) }
                    Text("${formatTime(position)} / ${formatTime(length)}")
                    Slider(
                        value=(position.toDouble()/length).toFloat().coerceIn(0f,1f),
                        onValueChange={ position=(it.toDouble()*length).toLong().coerceIn(0L,length-1) },
                        enabled=!active
                    )
                    Button(onClick={ if (active) stop() else active=true }) {
                        Text(if(active) t("Пауза","Pause") else t("Слушать","Play"))
                    }
                }
                error?.let { Text(it,color=MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton={ TextButton(onClick=::close) { Text(t("Закрыть","Close")) } },
    )
}

@Composable
private fun SingleChoiceComparison(sideB:Boolean, en:Boolean, choose:(Boolean)->Unit) {
    Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
        FilterChip(selected=!sideB,onClick={choose(false)},label={Text(if(en) "A · Mix" else "A · Микс")})
        FilterChip(selected=sideB,onClick={choose(true)},label={Text(if(en) "B · Reference" else "B · Эталон")})
    }
}

/**
 * The modal A/B dialog is available only with transport stopped. Uses a separate streaming
 * audition path so monitoring gains and the reference never touch a project, take or export.
 */
private class ComparisonPlayer {
    private var output: AudioTrack? = null
    private var job: Job? = null

    @Synchronized fun stop() {
        job?.cancel()
        output?.runCatching { pause(); flush() }
    }

    suspend fun stream(
        context:Context, dir:File, mix:Project, refDir:File, ref:Reference, sideB:AtomicBoolean,
        start:Long, onPosition:(Long)->Unit,
    ) = withContext(Dispatchers.IO) {
        val manager = context.getSystemService(AudioManager::class.java)
        val attr = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build()
        val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN).setAudioAttributes(attr)
            .setOnAudioFocusChangeListener { if (it<0) stop() }.build()
        val current = coroutineContext.job
        synchronized(this@ComparisonPlayer) { current.ensureActive(); job = current }
        check(manager.requestAudioFocus(focus)==AudioManager.AUDIOFOCUS_REQUEST_GRANTED) { "Audio focus" }
        var audio: AudioTrack? = null
        try {
            val stereo = AudioFormat.CHANNEL_OUT_STEREO
            val pcm = AudioFormat.ENCODING_PCM_FLOAT
            val bytes = AudioTrack.getMinBufferSize(RATE,stereo,pcm)
            require(bytes>0)
            val sink = AudioTrack.Builder().setAudioAttributes(attr)
                .setAudioFormat(AudioFormat.Builder().setSampleRate(RATE).setEncoding(pcm)
                    .setChannelMask(stereo).build())
                .setTransferMode(AudioTrack.MODE_STREAM)
                .setBufferSizeInBytes(max(bytes, 2048*8)).build()
            audio = sink
            synchronized(this@ComparisonPlayer) {
                current.ensureActive()
                output=sink
                sink.play()
            }
            val a = FloatArray(2*BLOCK)
            val b = FloatArray(2*BLOCK)
            val end = min(mix.end,ref.project.end)
            var gain = if(sideB.get()) 1f else 0f
            Renderer(dir,mix).use { left ->
                Renderer(refDir,ref.project).use { right ->
                    var at = start
                    while (at<end) {
                        ensureActive()
                        val n = min(BLOCK.toLong(), end-at).toInt()
                        left.render(at,n,a)
                        right.render(at,n,b)
                        val target = if (sideB.get()) 1f else 0f
                        for (i in 0 until n) {
                            // Five-millisecond crossfade to avoid clicks on the source switch.
                            gain += (target-gain).coerceIn(-1f/240,1f/240)
                            for (c in 0..1) {
                                val k = 2*i+c
                                a[k] = (1-gain)*ref.match.gainA*a[k] + gain*ref.match.gainB*b[k]
                            }
                        }
                        var offset = 0
                        while (offset < 2*n) {
                            ensureActive()
                            val wrote = sink.write(a,offset,2*n-offset,AudioTrack.WRITE_BLOCKING)
                            check(wrote > 0) { "AudioTrack $wrote" }
                            offset += wrote
                        }
                        at += n
                        onPosition(at)
                    }
                    sink.stop()
                }
            }
        } finally {
            synchronized(this@ComparisonPlayer) {
                if (output === audio) output=null
                if (job === current) job=null
            }
            audio?.release()
            manager.abandonAudioFocusRequest(focus)
        }
    }
}
