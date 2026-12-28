package app.limpio

import java.io.File

/** Archivos de una app: cuántos son, cuánto suman y solo los más grandes de cada tipo. */
data class AppFiles(val count: Int, val bytes: Long, val biggest: List<Item>) {
    operator fun plus(other: AppFiles) =
        AppFiles(count + other.count, bytes + other.bytes, biggest + other.biggest)
}

private const val BIG_FILE = 20L * 1024 * 1024
private val PACKAGE = Regex("[A-Za-z0-9_]+(\\.[A-Za-z0-9_]+)+")

fun isPackageName(name: String) = PACKAGE.matches(name)

/** Evita que el servicio con permisos de ADB borre algo que no sea un archivo dentro de Android/data de una app. */
fun isAppDataFile(path: String): Boolean {
    val parts = Regex("/storage/emulated/\\d+/Android/data/(.+)").matchEntire(path)?.groupValues?.get(1)?.split('/')
    return parts != null && parts.size > 1 && isPackageName(parts[0]) && parts.none { it.isEmpty() || it == "." || it == ".." }
}

/** Se limita la lista de cada tipo porque Android no deja pasar respuestas grandes entre procesos. */
fun listAppFiles(folder: File, limit: Int = 300): AppFiles {
    val files = folder.walkTopDown().filter { it.isFile }.map { Item(it.path, it.length(), it.lastModified()) }.toList()
    return AppFiles(files.size, files.sumOf { it.size }, 
        files.sortedByDescending { it.size }.groupBy { Kind.of(it.path) }.values.flatMap { it.take(limit) }.sortedByDescending { it.size })
}

/** Primera línea: cantidad y total. Después, un archivo por línea, con la ruta al final. */
fun AppFiles.encode(): String =
    (listOf("$count\t$bytes") + biggest.filter { '\n' !in it.path }.map { "${it.size}\t${it.modified}\t${it.path}" })
        .joinToString("\n")

fun decodeAppFiles(text: String): AppFiles {
    val lines = text.split('\n')
    val (count, bytes) = lines.first().split('\t')
    return AppFiles(count.toInt(), bytes.toLong(), lines.drop(1).map {
        val (size, modified, path) = it.split('\t', limit = 3)
        Item(path, size.toLong(), modified.toLong())
    })
}

/** Archivos de más de 20 MB que Limpio puede ver sin Shizuku. */
fun findBigFiles(root: File, onFile: () -> Unit = {}): List<Item> {
    val skipped = setOf(File(root, "Android/data"), File(root, "Android/obb"), File(root, TRASH_FOLDER))
    return root.walkTopDown().onEnter { it !in skipped }
        .onEach { onFile() }
        .filter { it.isFile && it.length() >= BIG_FILE }
        .map { Item(it.path, it.length(), it.lastModified()) }
        .toList()
}

fun groupByType(items: List<Item>): List<ItemGroup> =
    items.groupBy {
        if (File(it.path).extension.lowercase() in APK_EXTENSIONS) Junk.APK.title else Kind.of(it.path).label
    }.map { (type, files) ->
        val (safety, note) = when (type) {
            Junk.APK.title -> Junk.APK.safety to Junk.APK.note
            Kind.DOCUMENTOS.label -> Safety.CUIDADO to "Pueden ser importantes. Ábrelos antes de borrar."
            Kind.OTROS.label -> Safety.CUIDADO to "Puede haber copias de seguridad o datos de apps. Si no reconoces uno, déjalo."
            else -> Safety.REVISA to "No afecta al celular, pero son tuyos: ábrelos si no recuerdas qué son."
        }
        ItemGroup(type, type, note, files.sortedByDescending { it.size }, safety)
    }.sortedByDescending { it.size }
