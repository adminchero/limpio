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

/**
 * Solo mira fotos, videos, audio y documentos fuera de carpetas ocultas: borrar otros
 * archivos repetidos (bases de datos, configuración) puede romper apps.
 */
fun findDuplicates(root: File): List<DuplicateGroup> {
    val blocked = setOf(File(root, "Android/data"), File(root, "Android/obb"))
    return root.walkTopDown()
        .onEnter { it == root || (!it.name.startsWith(".") && it !in blocked) }
        .filter { it.isFile && !it.name.startsWith(".") && Kind.of(it.name) != Kind.OTROS && it.length() > 0 }
        .groupBy { it.length() }
        .filterValues { it.size > 1 }
        .flatMap { (size, sameSize) ->
            // El inicio descarta casi todo sin tener que leer los archivos completos.
            sameSize.groupByHash(HEAD.toLong())
                .flatMap { if (size <= HEAD) listOf(it) else it.groupByHash(Long.MAX_VALUE) }
                .map { same ->
                    val copies = same.map { Copy(it.path, it.lastModified()) }
                    DuplicateGroup(size, copies.sortedWith(compareBy({ it.modified }, { it.path })))
                }
        }
        .sortedByDescending { it.wasted }
}

private fun List<File>.groupByHash(limit: Long): List<List<File>> =
    mapNotNull { file -> hash(file, limit)?.let { it to file } }
        .groupBy({ it.first }, { it.second })
        .values.filter { it.size > 1 }

private fun hash(file: File, limit: Long): String? = try {
    val digest = MessageDigest.getInstance("SHA-256")
    file.inputStream().use { input ->
        val buffer = ByteArray(HEAD)
        var left = limit
        while (left > 0) {
            val read = input.read(buffer, 0, minOf(left, HEAD.toLong()).toInt())
            if (read < 0) break
            digest.update(buffer, 0, read)
            left -= read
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
