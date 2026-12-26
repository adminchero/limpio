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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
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
    VIDEOS("Videos", "mp4", "mkv", "3gp", "webm", "mov", "avi", "m4v"),
    AUDIO("Audio", "mp3", "m4a", "aac", "ogg", "opus", "wav", "flac", "amr"),
    DOCUMENTOS("Documentos", "pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "txt", "csv", "epub"),
    OTROS("Otros archivos");

    companion object {
        fun of(name: String): Kind {
            val extension = name.substringAfterLast('.', "").lowercase()
            return entries.firstOrNull { extension in it.extensions } ?: OTROS
        }
    }
}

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
fun scanFiles(root: File, maxBiggest: Int = 30): FileScan {
    val androidDir = File(root, "Android").toPath()
    val blocked = setOf(androidDir.resolve("data"), androidDir.resolve("obb"), File(root, TRASH_FOLDER).toPath())
    val byKind = mutableMapOf<Kind, Long>()
    val biggest = PriorityQueue<BigFile>(compareBy { it.size })

    Files.walkFileTree(root.toPath(), object : SimpleFileVisitor<Path>() {
        override fun preVisitDirectory(dir: Path, attrs: BasicFileAttributes) =
            if (dir in blocked) FileVisitResult.SKIP_SUBTREE else FileVisitResult.CONTINUE

        override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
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
    private val root = Environment.getExternalStorageDirectory()
    val trash = Trash(root)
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

    fun files() = scanFiles(root)

    fun duplicates() = findDuplicates(root)

    fun bigFiles() = groupByType(findBigFiles(root))

    /** Lo que la app guarda en Android/media, que se puede leer sin Shizuku. */
    fun mediaFiles(pkg: String) = listAppFiles(File(root, "Android/media/$pkg"))

    fun privateFiles(shell: IShellService, pkg: String) = decodeAppFiles(shell.appFiles(root.path, pkg))

    /** Lee las fotos de cuatro en cuatro. [onProgress] recibe el avance de 0 a 1. */
    suspend fun photos(onProgress: (Float) -> Unit): List<Photo> = coroutineScope {
        val items = listPhotos(root)
        val next = AtomicInteger()
        (1..4).map {
            async(Dispatchers.Default) {
                val read = mutableListOf<Photo>()
                while (true) {
                    val index = next.getAndIncrement()
                    if (index >= items.size) break
                    readPhoto(items[index])?.let { read += it }
                    if (index % 20 == 0) onProgress(index.toFloat() / items.size)
                }
                read
            }
        }.awaitAll().flatten()
    }

    fun whatsApp() = findWhatsApp(root)

    fun junk(): Map<Junk, List<Item>> = findJunk(root, knownPackages(), System.currentTimeMillis())

    fun privateLeftovers(shell: IShellService): List<Item> =
        shell.leftovers(root.path, knownPackages().toList()).lines().filter { '\t' in it }.map {
            Item(it.substringBefore('\t'), it.substringAfter('\t').toLong(), 0)
        }

    /** Incluye las desinstaladas que conservan sus datos a propósito. */
    private fun knownPackages(): Set<String> =
        context.packageManager.getInstalledPackages(PackageManager.MATCH_UNINSTALLED_PACKAGES)
            .map { it.packageName }.toSet()
}
