package app.limpio

import java.io.File
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipException
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/** [children] es cuántos elementos tiene una carpeta, o null si Android no deja verla. */
data class Entry(val path: String, val isFolder: Boolean, val size: Long, val modified: Long, val children: Int? = null) {
    val name get() = File(path).name
}

enum class Sort(val label: String) { NOMBRE("Nombre"), FECHA("Fecha"), TAMANO("Tamaño"), TIPO("Tipo") }

/** Qué hacer si en el destino ya hay algo con el mismo nombre. */
enum class Conflict { CONSERVAR_AMBOS, REEMPLAZAR, OMITIR }

fun File.toEntry() = Entry(path, isDirectory, if (isDirectory) 0 else length(), lastModified(), if (isDirectory) list()?.size else null)

/** Devuelve null si Android no deja ver la carpeta. */
fun listFolder(folder: File, hidden: Boolean): List<Entry>? =
    folder.listFiles()?.filter { it.name != TRASH_FOLDER && (hidden || !it.name.startsWith(".")) }?.map { it.toEntry() }

/** Carpetas primero, salvo que ya se hayan medido ([sizes]) y se ordene por tamaño: ahí interesa lo que más ocupa. */
fun sortEntries(entries: List<Entry>, sort: Sort, descending: Boolean, sizes: Map<String, Long> = emptyMap()): List<Entry> {
    val byName = compareBy(String.CASE_INSENSITIVE_ORDER) { entry: Entry -> entry.name }
    val order = when (sort) {
        Sort.NOMBRE -> byName
        Sort.FECHA -> compareBy { it.modified }
        Sort.TAMANO -> compareBy { sizes[it.path] ?: it.size }
        Sort.TIPO -> compareBy { it.name.substringAfterLast('.', "").lowercase() }
    }
    val mixed = sort == Sort.TAMANO && entries.any { it.path in sizes }
    val foldersFirst = compareBy<Entry> { if (mixed) 0 else if (it.isFolder) 0 else 1 }
    return entries.sortedWith(foldersFirst.then(if (descending) order.reversed() else order).then(byName))
}

/** Un nombre que no exista en [folder]: "foto (1).jpg". */
fun freeName(folder: File, name: String, isFolder: Boolean): File {
    val dot = if (isFolder) -1 else name.lastIndexOf('.')
    val (base, extension) = if (dot > 0) name.take(dot) to name.drop(dot) else name to ""
    return generateSequence(0) { it + 1 }
        .map { File(folder, if (it == 0) name else "$base ($it)$extension") }
        .first { !it.exists() }
}

fun isValidName(name: String) =
    name.isNotBlank() && name != "." && name != ".." && name.none { it in "/\\:*?\"<>|" || it < ' ' } && name.toByteArray().size <= 240

/** true si [file] es [folder] o está dentro. */
fun isInside(file: File, folder: File) = file.startsWith(folder)

private fun copyStream(input: java.io.InputStream, output: java.io.OutputStream, onBytes: (Long) -> Unit) {
    val buffer = ByteArray(256 * 1024)
    while (true) {
        val read = input.read(buffer)
        if (read < 0) return
        output.write(buffer, 0, read)
        onBytes(read.toLong())
    }
}

/** Copia un archivo o una carpeta entera a [target], que no debe existir. Si algo falla lanza una excepción. */
fun copyTree(source: File, target: File, onBytes: (Long) -> Unit = {}) {
    if (source.isDirectory) {
        if (!target.mkdirs()) throw IOException("No se pudo crear ${target.name}")
        val children = source.listFiles() ?: throw IOException("No se pudo leer ${source.name}")
        children.forEach { copyTree(it, File(target, it.name), onBytes) }
    } else {
        source.inputStream().use { input -> target.outputStream().use { copyStream(input, it, onBytes) } }
        if (target.length() != source.length()) throw IOException("${source.name} quedó incompleto")
    }
    target.setLastModified(source.lastModified())
}

fun zip(sources: List<File>, target: File, onBytes: (Long) -> Unit = {}) {
    ZipOutputStream(target.outputStream().buffered()).use { output ->
        fun add(file: File, name: String) {
            val entry = ZipEntry(if (file.isDirectory) "$name/" else name)
            entry.time = file.lastModified()
            output.putNextEntry(entry)
            if (!file.isDirectory) file.inputStream().use { copyStream(it, output, onBytes) }
            output.closeEntry()
            if (file.isDirectory) {
                val children = file.listFiles() ?: throw IOException("No se pudo leer ${file.name}")
                children.forEach { add(it, "$name/${it.name}") }
            }
        }
        sources.forEach { add(it, it.name) }
    }
}

/** Los ZIP antiguos no guardan los nombres en UTF-8. */
private fun openZip(file: File) = try {
    ZipFile(file)
} catch (_: ZipException) {
    ZipFile(file, Charsets.ISO_8859_1)
}

/** Lo que ocupará al extraerlo. */
fun unzippedSize(file: File): Long = openZip(file).use { zip -> zip.entries().asSequence().sumOf { it.size.coerceAtLeast(0) } }

/** Extrae en [folder]. Rechaza los ZIP con rutas que se salen de ella. */
fun unzip(file: File, folder: File, onBytes: (Long) -> Unit = {}) {
    val root = folder.canonicalFile
    openZip(file).use { zip ->
        zip.entries().asSequence().forEach { entry ->
            val target = File(root, entry.name).canonicalFile
            if (!isInside(target, root)) throw IOException("El ZIP no es seguro")
            if (entry.isDirectory) target.mkdirs()
            else {
                target.parentFile!!.mkdirs()
                zip.getInputStream(entry).use { input -> target.outputStream().use { copyStream(input, it, onBytes) } }
                if (entry.time > 0) target.setLastModified(entry.time)
            }
        }
    }
}

/** Busca por nombre y, si se pide, por tipo. */
fun searchFiles(root: File, query: String, kind: Kind?, hidden: Boolean, limit: Int = 1000, onFile: () -> Unit = {}): List<Entry> =
    root.walkTopDown()
        .onEnter { it == root || (it.name != TRASH_FOLDER && (hidden || !it.name.startsWith("."))) }
        .onEach { onFile() }
        .filter {
            it != root && it.name != TRASH_FOLDER && (hidden || !it.name.startsWith(".")) &&
                it.name.contains(query, ignoreCase = true) && (kind == null || (Kind.of(it.name) == kind && it.isFile))
        }
        .take(limit).map { it.toEntry() }.toList()
