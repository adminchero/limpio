package app.limpio

import java.io.File
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.concurrent.TimeUnit

const val TRASH_DAYS = 30L
const val TRASH_FOLDER = ".limpio-papelera"

/**
 * Cada limpieza es una carpeta con la fecha en milisegundos, y dentro se repite la ruta original
 * de cada archivo. Está fuera de Android/ para que no se pierda si se desinstala Limpio.
 */
class Trash(private val root: File) {
    private val folder = File(root, TRASH_FOLDER)

    fun move(file: File, batch: Long): Boolean {
        val target = File(folder, "$batch/${file.relativeTo(root).path}")
        if (target.exists()) return false
        // Crear la carpeta solo cuando falta ahorra la mitad de las operaciones.
        if (file.renameTo(target)) return true
        target.parentFile!!.mkdirs()
        File(folder, ".nomedia").createNewFile()
        return file.renameTo(target)
    }

    /** Pone [new] en el lugar de [file], que pasa a la papelera. Si algo falla, todo queda como estaba. */
    fun replace(file: File, new: File, batch: Long): Boolean {
        val modified = file.lastModified()
        if (!move(file, batch)) return false
        if (new.renameTo(file)) {
            file.setLastModified(modified)
            return true
        }
        restore(File(folder, "$batch/${file.relativeTo(root).path}"))
        return false
    }

    /** Si ya hay otro archivo en su lugar, lo restaura con otro nombre. */
    fun restore(file: File): Boolean {
        val original = File(root, originalPath(file))
        var target = original
        var n = 1
        while (target.exists()) {
            val extension = if (original.extension.isEmpty()) "" else "." + original.extension
            target = File(original.parentFile, "${original.nameWithoutExtension} (restaurado ${n++})$extension")
        }
        target.parentFile!!.mkdirs()
        return file.renameTo(target).also { removeEmptyParents(file) }
    }

    fun delete(file: File): Boolean = file.delete().also { removeEmptyParents(file) }

    /** Ruta que tenía antes de borrarse, relativa al almacenamiento. */
    fun originalPath(file: File): String = file.relativeTo(folder).invariantSeparatorsPath.substringAfter('/')

    fun groups(now: Long): List<ItemGroup> = batches().sortedByDescending { it.name }.map { batch ->
        val deletedAt = batch.name.toLong()
        val daysLeft = TRASH_DAYS - TimeUnit.MILLISECONDS.toDays(now - deletedAt)
        ItemGroup(
            key = batch.name,
            title = SimpleDateFormat("d MMM yyyy, HH:mm", Locale("es")).format(deletedAt),
            note = "Se borra en $daysLeft días",
            items = batch.walkTopDown().filter { it.isFile }
                .map { Item(it.path, it.length(), it.lastModified()) }
                .sortedByDescending { it.size }.toList(),
        )
    }.filter { it.items.isNotEmpty() }

    /** Devuelve cuánto liberó. */
    fun purge(now: Long): Long = batches()
        .filter { now - it.name.toLong() >= TimeUnit.DAYS.toMillis(TRASH_DAYS) }
        .sumOf { batch -> batch.folderSize().also { batch.deleteRecursively() } }

    fun size(): Long = folder.folderSize()

    private fun batches() = folder.listFiles().orEmpty().filter { it.isDirectory && it.name.toLongOrNull() != null }

    private fun removeEmptyParents(file: File) {
        var parent = file.parentFile
        while (parent != null && parent != folder && parent.delete()) parent = parent.parentFile
    }
}
