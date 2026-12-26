package app.limpio

import java.io.File
import java.io.IOException
import java.security.MessageDigest

data class Copy(val path: String, val modified: Long)

/** Archivos con el mismo contenido, del más antiguo al más reciente. */
data class DuplicateGroup(val size: Long, val files: List<Copy>) {
    val wasted get() = size * (files.size - 1)
}

data class DeleteResult(val deleted: Set<String>, val freed: Long, val skipped: Int)

private const val HEAD = 64 * 1024
private const val HEAD_SHARE = 0.2f // Parte del avance que corresponde a leer los inicios.

/**
 * Solo mira fotos, videos, audio y documentos fuera de carpetas ocultas: borrar otros
 * archivos repetidos (bases de datos, configuración) puede romper apps.
 * [onFile] se llama por cada archivo encontrado y [onProgress] recibe después el avance de la comparación.
 */
fun findDuplicates(root: File, onFile: () -> Unit = {}, onProgress: (Float) -> Unit = {}): List<DuplicateGroup> {
    val blocked = setOf(File(root, "Android/data"), File(root, "Android/obb"))
    val candidates = root.walkTopDown()
        .onEnter { it == root || (!it.name.startsWith(".") && it !in blocked) }
        .onEach { onFile() }
        .filter { it.isFile && !it.name.startsWith(".") && Kind.of(it.name) != Kind.OTROS && it.length() > 0 }
        .groupBy { it.length() }
        .filterValues { it.size > 1 }

    // El inicio descarta casi todo sin tener que leer los archivos completos.
    val headBytes = candidates.entries.sumOf { (size, files) -> minOf(size, HEAD.toLong()) * files.size }
    var read = 0L
    val sameHead = candidates.flatMap { (size, files) ->
        files.groupByHash(HEAD.toLong()) { read += it; onProgress(HEAD_SHARE * read / headBytes) }.map { size to it }
    }
    val (small, large) = sameHead.partition { (size, _) -> size <= HEAD }
    val largeBytes = large.sumOf { (size, files) -> size * files.size }
    read = 0
    val same = large.flatMap { (size, files) ->
        files.groupByHash(Long.MAX_VALUE) { read += it; onProgress(HEAD_SHARE + (1 - HEAD_SHARE) * read / largeBytes) }
            .map { size to it }
    }
    return (small + same).map { (size, files) ->
        val copies = files.map { Copy(it.path, it.lastModified()) }
        DuplicateGroup(size, copies.sortedWith(compareBy({ it.modified }, { it.path })))
    }.sortedByDescending { it.wasted }
}

private fun List<File>.groupByHash(limit: Long, onRead: (Int) -> Unit): List<List<File>> =
    mapNotNull { file -> hash(file, limit, onRead)?.let { it to file } }
        .groupBy({ it.first }, { it.second })
        .values.filter { it.size > 1 }

private fun hash(file: File, limit: Long, onRead: (Int) -> Unit): String? = try {
    val digest = MessageDigest.getInstance("SHA-256")
    file.inputStream().use { input ->
        val buffer = ByteArray(HEAD)
        var left = limit
        while (left > 0) {
            val read = input.read(buffer, 0, minOf(left, HEAD.toLong()).toInt())
            if (read < 0) break
            digest.update(buffer, 0, read)
            left -= read
            onRead(read)
        }
    }
    digest.digest().joinToString("") { "%02x".format(it) }
} catch (_: IOException) {
    null
}

/** Quita con [remove] las copias elegidas, solo si en su grupo queda otra que no ha cambiado desde el análisis. */
fun deleteCopies(
    groups: List<DuplicateGroup>,
    selected: Set<String>,
    remove: (File) -> Boolean = File::delete,
): DeleteResult {
    val deleted = mutableSetOf<String>()
    var freed = 0L
    var skipped = 0
    for (group in groups) {
        val (toDelete, toKeep) = group.files.partition { it.path in selected }
        val safe = toKeep.any { it.unchanged(group.size) }
        for (copy in toDelete) {
            if (safe && copy.unchanged(group.size) && remove(File(copy.path))) {
                deleted += copy.path
                freed += group.size
            } else {
                skipped++
            }
        }
    }
    return DeleteResult(deleted, freed, skipped)
}

private fun Copy.unchanged(size: Long): Boolean {
    val file = File(path)
    return file.isFile && file.length() == size && file.lastModified() == modified
}
