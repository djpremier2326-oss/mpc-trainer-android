package studio.smoky.music

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.OpenDocument
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import kotlinx.serialization.encodeToString
import studio.smoky.atomicWrite
import studio.smoky.uid
import java.io.*

/** Pick an SF2 preset or an SFZ from a ZIP which also contains its WAV/AIFF files. */
@Composable internal fun BankPicker(s: Session) {
    var picked by remember { mutableStateOf<File?>(null) }
    var names by remember { mutableStateOf(emptyList<String>()) }
    var query by remember { mutableStateOf("") }
    var page by remember { mutableIntStateOf(0) }
    var installed by remember { mutableStateOf(emptyList<Pair<File,String>>()) }
    var refresh by remember { mutableIntStateOf(0) }
    var show by remember { mutableStateOf(false) }
    LaunchedEffect(refresh) {
        installed = withContext(Dispatchers.IO) {
            s.dir.listFiles().orEmpty().filter { it.extension=="bank" }.sortedByDescending { it.lastModified() }
                .mapNotNull { f -> runCatching { f to f.bufferedReader().use { requireNotNull(it.readLine()) } }.getOrNull() }
        }
    }
    DisposableEffect(s) { onDispose { picked?.delete() } }
    fun activate(bank: Bank) {
        val p = s.part
        val neutral = Patch(bank.title,"Bank",0,Wave.Sine,attack=.001f,decay=.1f,sustain=1f,release=.15f)
        s.change(p.copy(patch=neutral,zones=bank.zones,layer=null,pads=emptyMap(),drums=false))
        val z = bank.zones.first()
        val key = z.root.coerceIn(z.lo,z.hi)
        s.keyOn(key,s.velocity.coerceIn(z.soft,z.hard))
        val token = s.active[key]
        s.scope.launch { delay(600); if (s.active[key]==token) s.keyOff(key) }
        show=false
    }
    val open = rememberLauncherForActivityResult(OpenDocument()) { uri ->
        if (uri!=null) s.background {
            val tmp = File.createTempFile("smoky",".instrument",s.context.cacheDir)
            try {
                val list = withContext(Dispatchers.IO) {
                    requireNotNull(s.context.contentResolver.openInputStream(uri)).use { input ->
                        tmp.outputStream().use { out ->
                            val buffer=ByteArray(65536)
                            while (true) {
                                ensureActive()
                                val n=input.read(buffer)
                                if (n<0) break
                                out.write(buffer,0,n)
                            }
                        }
                    }
                    BankReader(tmp).names().also { require(it.isNotEmpty()) { "SF2 / ZIP + SFZ" } }
                }
                picked?.delete()
                picked=tmp
                names=list
                query=""
                page=0
                show=true
            } finally { if (picked!=tmp) tmp.delete() }
        }
    }

    Strip {
        Key("＋ SF2 / SFZ") { open.launch(arrayOf("*/*")) }
        Key(s.tr("Банки","Banks")+" · ${installed.size}",show) { show=!show }
        if (s.part.zones.isNotEmpty()) Key("× ${s.part.zones.size}") { s.change(s.part.copy(zones=emptyList(),patch=library.first())) }
    }
    if (!show) return
    Caption(s.tr("SF2 PCM16 или ZIP с SFZ и его сэмплами WAV / AIFF.",
        "PCM16 SF2 or ZIP with SFZ and its WAV / AIFF samples."))
    val tmp = picked
    if (tmp!=null) {
        OutlinedTextField(query,{ query=it; page=0 },Modifier.fillMaxWidth().padding(8.dp),
            label={ Text(s.tr("Поиск по банку","Search bank")) },singleLine=true)
        val hits = remember(names,query) { names.indices.filter { names[it].contains(query,true) } }
        Strip {
            Key("‹",enabled=page>0) { page-- }
            Caption("${page+1} / ${(hits.size+7)/8}")
            Key("›",enabled=(page+1)*8<hits.size) { page++ }
            Key("×") { tmp.delete(); picked=null; names=emptyList() }
        }
        for (index in hits.drop(page*8).take(8)) Strip {
            Key("${index+1}  ${names[index]}") {
                s.background {
                    val bank = withContext(Dispatchers.IO) {
                        val instrument = BankReader(tmp).load(index,s.dir) { ensureActive() }
                        val meta = File(s.dir,"${uid()}.bank")
                        meta.atomicWrite {
                            it.write((instrument.title.replace('\n',' ')+"\n").encodeToByteArray())
                            it.write(scoreJson.encodeToString(instrument).encodeToByteArray())
                        }
                        instrument
                    }
                    refresh++
                    activate(bank)
                }
            }
        }
    }
    if (installed.isNotEmpty()) Caption(s.tr("В проекте","In project"),mint)
    for ((file,name) in installed) Strip {
        Key(name) {
            s.background {
                val bank = withContext(Dispatchers.IO) {
                    scoreJson.decodeFromString<Bank>(file.readText().substringAfter('\n'))
                }
                activate(bank)
            }
        }
    }
}
