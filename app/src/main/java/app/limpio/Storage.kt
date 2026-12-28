package app.limpio

import android.app.AppOpsManager
import android.app.usage.StorageStatsManager
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Environment
import android.os.Process
import android.os.storage.StorageManager
import java.io.File
import java.io.IOException
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes
import java.util.PriorityQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

enum class Kind(val label: String, private vararg val extensions: String) {
    FOTOS("Fotos", "jpg", "jpeg", "png", "gif", "webp", "heic", "heif", "avif", "bmp", "dng"),
    VIDEOS("Videos", "mp4", "mkv", "3gp", "webm", "mov", "avi", "m4v", "mpg", "mpeg", "wmv", "flv"),
    AUDIO("Audio", "mp3", "m4a", "aac", "ogg", "opus", "wav", "flac", "amr", "oga", "wma", "m4b", "3ga"),
    DOCUMENTOS("Documentos", "pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "txt", "csv", "epub"),
    OTROS("Otros archivos");

    companion object {
        fun of(name: String): Kind {
            val extension = name.substringAfterLast('.', "").lowercase()
            return entries.firstOrNull { extension in it.extensions } ?: OTROS
        }
    }
}

/** Las rutas de cada tipo, con su nombre para mostrar. */
fun byKind(paths: Collection<String>): List<Pair<String, List<String>>> =
    paths.groupBy { Kind.of(it) }.toSortedMap().map { (kind, some) -> kind.label to some }

/** Por ejemplo: "Fotos: 12 · Audio: 3". */
fun List<Pair<String, List<String>>>.summary() = joinToString(" · ") { (label, paths) -> "$label: ${paths.size}" }

/** [data] ya incluye [cache]. [lastUsed] es la fecha de instalación si Android no registra ningún uso. */
data class AppUsage(
    val pkg: String,
    val label: String,
    val code: Long,
    val data: Long,
    val cache: Long,
    val removable: Boolean,
    val lastUsed: Long,
) {
    val total get() = code + data
}

/** Apps instaladas por el usuario que llevan al menos [days] días sin abrirse (0: todas), de mayor a menor. */
fun unusedApps(apps: List<AppUsage>, now: Long, days: Int): List<AppUsage> =
    apps.filter { it.removable && now - it.lastUsed >= TimeUnit.DAYS.toMillis(days.toLong()) }
        .sortedByDescending { it.total }

data class BigFile(val path: String, val size: Long)

data class FileScan(val byKind: Map<Kind, Long>, val biggest: List<BigFile>)

data class Space(val total: Long, val free: Long)

/**
 * Android ya cuenta la carpeta Android/ dentro del tamaño de cada app, así que no se suma
 * por tipo de archivo. Android/media (WhatsApp) sí entra en la lista de archivos grandes.
 * La papelera se mide aparte.
 */
fun scanFiles(root: File, maxBiggest: Int = 30, onFile: () -> Unit = {}): FileScan {
    val androidDir = File(root, "Android").toPath()
    val blocked = setOf(androidDir.resolve("data"), androidDir.resolve("obb"), File(root, TRASH_FOLDER).toPath())
    val byKind = mutableMapOf<Kind, Long>()
    val biggest = PriorityQueue<BigFile>(compareBy { it.size })

    Files.walkFileTree(root.toPath(), object : SimpleFileVisitor<Path>() {
        override fun preVisitDirectory(dir: Path, attrs: BasicFileAttributes) =
            if (dir in blocked) FileVisitResult.SKIP_SUBTREE else FileVisitResult.CONTINUE

        override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
            onFile()
            val size = attrs.size()
            if (!file.startsWith(androidDir)) {
                byKind.merge(Kind.of(file.fileName.toString()), size, Long::plus)
            }
            biggest.add(BigFile(file.toString(), size))
            if (biggest.size > maxBiggest) biggest.poll()
            return FileVisitResult.CONTINUE
        }

        override fun visitFileFailed(file: Path, exc: IOException) = FileVisitResult.CONTINUE

        override fun postVisitDirectory(dir: Path, exc: IOException?) = FileVisitResult.CONTINUE
    })
    return FileScan(byKind, biggest.sortedByDescending { it.size })
}

class Storage(private val context: Context) {
    val root = Environment.getExternalStorageDirectory()
    val trash = Trash(root)
    private val counts = context.getSharedPreferences("conteos", Context.MODE_PRIVATE)
    private val stats = context.getSystemService(StorageStatsManager::class.java)

    fun hasUsageAccess(): Boolean =
        context.getSystemService(AppOpsManager::class.java).unsafeCheckOpNoThrow(
            AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName
        ) == AppOpsManager.MODE_ALLOWED

    fun hasFileAccess(): Boolean = Environment.isExternalStorageManager()

    // StorageStatsManager.getFreeBytes suma la caché como si fuera espacio libre, y es lento.
    fun space() = Space(
        stats.getTotalBytes(StorageManager.UUID_DEFAULT),
        Environment.getDataDirectory().usableSpace,
    )

    /** [onProgress] recibe el avance de 0 a 1. */
    fun apps(onProgress: (Float) -> Unit = {}): List<AppUsage> {
        val pm = context.packageManager
        val now = System.currentTimeMillis()
        val usage = context.getSystemService(UsageStatsManager::class.java)
            .queryAndAggregateUsageStats(now - TimeUnit.DAYS.toMillis(730), now)
        val needed = setOf(context.packageName, SHIZUKU_PACKAGE)
        val packages = pm.getInstalledPackages(0)
        return packages.mapIndexedNotNull { index, installed ->
            onProgress((index + 1f) / packages.size)
            try {
                val info = installed.applicationInfo ?: return@mapIndexedNotNull null
                val s = stats.queryStatsForPackage(info.storageUuid, info.packageName, Process.myUserHandle())
                val used = usage[info.packageName]
                AppUsage(
                    pkg = info.packageName,
                    label = info.loadLabel(pm).toString(),
                    code = s.appBytes,
                    data = s.dataBytes,
                    cache = s.cacheBytes,
                    removable = info.flags and ApplicationInfo.FLAG_SYSTEM == 0 && info.packageName !in needed,
                    // Cuenta también las que trabajan en segundo plano con aviso visible, como las de salud.
                    lastUsed = maxOf(
                        installed.firstInstallTime,
                        used?.lastTimeUsed ?: 0,
                        used?.lastTimeForegroundServiceUsed ?: 0,
                    ),
                )
            } catch (_: Exception) {
                null // Desinstalada durante el análisis.
            }
        }.sortedByDescending { it.total }
    }

    /**
     * Al recorrer carpetas no se sabe cuántos archivos hay, así que el avance se calcula con los de la vez anterior.
     * [onProgress] recibe null si aún no hay con qué comparar. [similar]: otro recorrido de tamaño parecido.
     */
    private fun <T> counting(name: String, similar: String, onProgress: (Float?) -> Unit, scan: (() -> Unit) -> T): T {
        val expected = counts.getInt(name, counts.getInt(similar, 0))
        var found = 0
        val result = scan {
            if (++found % 50 == 0) onProgress(if (expected == 0) null else (found.toFloat() / expected).coerceAtMost(0.99f))
        }
        counts.edit().putInt(name, found).apply()
        return result
    }

    fun files(onProgress: (Float?) -> Unit) =
        counting("todo", "todo", onProgress) { tick -> scanFiles(root, onFile = tick) }

    fun duplicates(onProgress: (Float?) -> Unit) =
        counting("duplicados", "todo", { onProgress(it?.times(0.3f)) }) { tick ->
            findDuplicates(root, tick) { onProgress(0.3f + 0.7f * it) }
        }

    fun bigFiles(onProgress: (Float?) -> Unit) =
        groupByType(counting("grandes", "todo", onProgress) { tick -> findBigFiles(root, tick) })

    /** Lo que la app guarda en Android/media, que se puede leer sin Shizuku. */
    fun mediaFiles(pkg: String) = listAppFiles(File(root, "Android/media/$pkg"), limit = Int.MAX_VALUE)

    fun privateFiles(shell: IShellService, pkg: String) = decodeAppFiles(shell.appFiles(root.path, pkg))

    /** Lee las fotos de cuatro en cuatro. [onProgress] recibe el avance de 0 a 1. */
    suspend fun photos(onProgress: (Float?) -> Unit): List<Photo> {
        val items = counting("fotos", "todo", { onProgress(it?.times(0.1f)) }) { tick -> listPhotos(root, onFile = tick) }
        val done = AtomicInteger()
        return items.parallel({ onProgress(0.1f + 0.85f * done.incrementAndGet() / items.size) }) { readPhoto(it) }.filterNotNull()
    }

    fun photosAndVideos(onProgress: (Float?) -> Unit) =
        counting("deslizar", "todo", onProgress) { tick -> listPhotos(root, setOf(Kind.FOTOS, Kind.VIDEOS), tick) }

    /** Fotos y, aparte, los videos que grabaron con más calidad de la necesaria, con el tamaño al que bajarían. */
    fun compressible(skip: Set<String>, onProgress: (Float?) -> Unit): Pair<List<Item>, Map<Item, Long>> {
        val (videos, photos) = counting("comprimir", "todo", { onProgress(it?.times(0.7f)) }) { tick -> findCompressible(root, tick) }
            .filter { it.mark() !in skip }
            .partition { Kind.of(it.path) == Kind.VIDEOS }
        val estimates = videos.mapIndexedNotNull { index, item ->
            onProgress(0.7f + 0.3f * index / videos.size)
            videoInfo(File(item.path))?.takeIf { worthReplacing(item.size, it.estimated) }?.let { item to it.estimated }
        }.toMap()
        return photos to estimates
    }

    fun whatsApp(onProgress: (Float?) -> Unit) =
        counting("whatsapp", "whatsapp", onProgress) { tick -> findWhatsApp(root, tick) }

    fun junk(onProgress: (Float?) -> Unit): Map<Junk, List<Item>> =
        counting("profunda", "todo", onProgress) { tick -> findJunk(root, knownPackages(), System.currentTimeMillis(), tick) }

    fun privateLeftovers(shell: IShellService): List<Item> =
        shell.leftovers(root.path, knownPackages().toList()).lines().filter { '\t' in it }.map {
            Item(it.substringBefore('\t'), it.substringAfter('\t').toLong(), 0)
        }

    /** Incluye las desinstaladas que conservan sus datos a propósito. */
    private fun knownPackages(): Set<String> =
        context.packageManager.getInstalledPackages(PackageManager.MATCH_UNINSTALLED_PACKAGES)
            .map { it.packageName }.toSet()
}
