package studio.smoky

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.*
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

private const val MANIFEST = "project.json"
private const val GENERATIONS = 16
private val json = Json { encodeDefaults = true; ignoreUnknownKeys = true }

internal fun File.atomicWrite(block: (OutputStream) -> Unit) {
    val temp = File.createTempFile(".write-", ".tmp", parentFile)
    try {
        temp.outputStream().use { output ->
            block(output)
            output.flush()
            output.fd.sync()
        }
        Files.move(temp.toPath(), toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
    } finally {
        temp.delete()
    }
}

/** Flat, per-project storage. Atomic manifests refer to immutable shared sources. */
class Projects(private val root: File) {
    init { check(root.isDirectory || root.mkdirs()) }

    fun dir(p: Project) = File(root, p.id.safeId()).apply { check(isDirectory || mkdirs()) }

    @Synchronized
    fun save(p: Project) {
        val folder = dir(p)
        val manifest = File(folder, MANIFEST)
        val bytes = json.encodeToString(p).toByteArray()
        if (manifest.isFile && manifest.readBytes().contentEquals(bytes)) return
        val old = generations(folder)
        if (manifest.isFile && runCatching { decode(manifest) }.isSuccess) {
            val next = (old.firstOrNull()?.nameWithoutExtension?.substringAfter('-')?.toLongOrNull() ?: 0L) + 1
            File(folder, "revision-$next.json").atomicWrite { stream ->
                manifest.inputStream().use { it.copyTo(stream) }
            }
        }
        manifest.atomicWrite { it.write(bytes) }
        old.drop(GENERATIONS - 1).forEach { it.delete() }
    }

    private fun generations(folder: File) = folder.listFiles().orEmpty()
        .filter { it.name.startsWith("revision-") && it.extension == "json" }
        .sortedByDescending { it.nameWithoutExtension.substringAfter('-').toLongOrNull() }

    @Synchronized
    fun versions(id: String): List<Project> = generations(File(root, id.safeId())).mapNotNull {
        runCatching { decode(it).also { p -> require(p.id == id) } }.getOrNull()
    }

    @Synchronized
    fun load(id: String): Project {
        val folder = File(root, id.safeId())
        return runCatching { decode(File(folder, MANIFEST)).also { require(it.id == id) } }
            .getOrElse { versions(id).firstOrNull() ?: throw it }
    }

    @Synchronized
    fun list(): List<Project> = root.listFiles().orEmpty()
        .filter { it.isDirectory && !it.name.startsWith('.') }
        .sortedByDescending { File(it, MANIFEST).lastModified() }
        .mapNotNull { runCatching { load(it.name) }.getOrNull() }

    @Synchronized
    fun delete(id: String) {
        check(File(root, id.safeId()).deleteRecursively())
    }

    private fun validAsset(name: String): Boolean {
        if (name.substringAfterLast('.') !in setOf("f32", "original", "bank")) return false
        val stem = name.substringBeforeLast('.')
        return stem.isNotEmpty() && stem.all { it.isLetterOrDigit() || it == '-' || it == '_' }
    }

    private fun assets(p: Project): List<File> {
        val folder = dir(p)
        val referenced = p.tracks.flatMap { it.clips + it.thaw?.clips.orEmpty() }
            .mapTo(hashSetOf()) { it.source }
        return folder.listFiles().orEmpty().filter { asset ->
            // Pending legacy recordings may already use .f32. Do not copy
            // them while an unresolved recovery journal exists.
            asset.isFile && validAsset(asset.name) && (asset.extension != "f32" ||
                asset.nameWithoutExtension in referenced ||
                !File(folder, "${asset.nameWithoutExtension}.take").exists())
        }
    }

    fun duplicate(p: Project): Project {
        val copy = p.copy(id = uid(), name = "${p.name} · 2")
        val dir = dir(copy)
        try {
            for (file in assets(p)) file.copyTo(File(dir, file.name))
            checkSources(copy, dir)
            save(copy)
            return copy
        } catch (e: Exception) {
            dir.deleteRecursively()
            throw e
        }
    }

    /** Includes the audio pool (including alternate takes), not temporary files or peak caches. */
    fun backup(p: Project, out: OutputStream) {
        checkSources(p, dir(p))
        ZipOutputStream(out.buffered()).use { zip ->
            zip.putNextEntry(ZipEntry(MANIFEST))
            zip.write(json.encodeToString(p).toByteArray())
            zip.closeEntry()
            for (file in assets(p)) {
                zip.putNextEntry(ZipEntry(file.name))
                file.inputStream().use { it.copyTo(zip, 65536) }
                zip.closeEntry()
            }
        }
    }

    /** Flat allowlist and a fresh project id. Existing projects are never extraction targets. */
    fun restore(input: InputStream): Project {
        val id = uid()
        val tmp = File(root, ".import-$id")
        check(tmp.mkdir())
        try {
            ZipInputStream(input.buffered()).use { zip ->
                val buffer = ByteArray(65536)
                val manifestBudget = Runtime.getRuntime().maxMemory() / 8
                while (true) {
                    val entry = zip.nextEntry ?: break
                    require(!entry.isDirectory && (entry.name == MANIFEST || validAsset(entry.name)))
                    val target = File(tmp, entry.name)
                    require(target.createNewFile())
                    target.outputStream().use { out ->
                        var size = 0L
                        var remaining = tmp.usableSpace
                        while (true) {
                            val n = zip.read(buffer)
                            if (n < 0) break
                            size += n
                            if (entry.name == MANIFEST || target.extension == "bank") require(size <= manifestBudget)
                            if (remaining < n + 4L * 1024 * 1024) throw IOException("Storage full")
                            out.write(buffer, 0, n)
                            remaining -= n
                        }
                    }
                    zip.closeEntry()
                }
            }
            val manifest = File(tmp, MANIFEST)
            val restored = decode(manifest).copy(id = id)
            checkSources(restored, tmp)
            manifest.atomicWrite { it.write(json.encodeToString(restored).toByteArray()) }
            Files.move(tmp.toPath(), File(root, id).toPath(), ATOMIC_MOVE)
            return restored
        } finally {
            if (tmp.exists()) tmp.deleteRecursively()
        }
    }

    private fun decode(file: File): Project {
        val p = json.decodeFromString<Project>(file.readText())
        require(p.tracks.isNotEmpty())
        p.id.safeId()
        require(p.bpm in 1..999 && p.beats in 1..64)
        // The export path multiplies timeline positions by the target sample rate.
        val safeFrames = 0L..(Long.MAX_VALUE / 192000 - RATE * 60L)
        require(p.markers.all { it in safeFrames } && p.master.clips.isEmpty())
        val ids = HashSet<String>()
        for (t in p.tracks + p.master) {
            require(ids.add(t.id.safeId()))
            require(t.automation.all { it.frame in safeFrames && it.db in -160f..60f })
            require(t.automation.indices.all { it == 0 || t.automation[it-1].frame <= t.automation[it].frame })
            for (lane in listOf(t.panCurve,t.wetCurve,t.thaw?.wet.orEmpty())) {
                require(lane.all { it.frame in safeFrames && it.value in -1f..1f })
                require(lane.indices.all { it == 0 || lane[it-1].frame < lane[it].frame })
            }
            require(t.thaw?.clips?.isEmpty() != true)
            for (c in t.clips + t.thaw?.clips.orEmpty()) {
                c.source.safeId()
                require(c.channel in 0..4)
                require(ids.add(c.id.safeId()))
                require(c.start in safeFrames && c.end in safeFrames && c.length > 0 && c.offset >= 0)
                require(c.sourceLength in safeFrames && c.fadeIn in safeFrames && c.fadeOut in safeFrames)
                require(c.inSkip in safeFrames && c.outSkip in safeFrames)
                require(c.length <= c.sourceLength && c.offset <= c.sourceLength - c.length)
            }
        }
        return p
    }

    private fun checkSources(p: Project, dir: File) {
        for (t in p.tracks) for (c in t.clips + t.thaw?.clips.orEmpty()) {
            val f = sourceFile(dir, c.source)
            require(f.isFile && f.length() % 8 == 0L && f.length() / 8 >= c.sourceLength)
        }
    }
}
