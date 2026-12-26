package app.limpio

import android.content.Context
import android.os.storage.StorageManager
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

class Volume(val name: String, val folder: File)

class Clipboard(val paths: List<String>, val move: Boolean)

enum class ExplorerDialog { CARPETA, RENOMBRAR, ZIP, EXTRAER, DETALLES, CONFLICTO, BORRAR }

/** Estado y acciones del explorador. [folder] es null en su portada. */
class Explorer(private val app: Context, private val model: MainViewModel) {
    private val prefs = app.getSharedPreferences("explorador", Context.MODE_PRIVATE)
    private val storage get() = model.storage

    var folder by mutableStateOf<File?>(null)
        private set
    private var found by mutableStateOf<List<Entry>?>(null)
    var loading by mutableStateOf(false)
        private set
    var selected by mutableStateOf<Set<String>>(emptySet())
    var clipboard by mutableStateOf<Clipboard?>(null)
    var message by mutableStateOf<String?>(null)
    var dialog by mutableStateOf<ExplorerDialog?>(null)

    /** El ZIP que se tocó para extraer. */
    var zipToOpen by mutableStateOf<Entry?>(null)

    var sort by mutableStateOf(Sort.entries[prefs.getInt("orden", 0)])
        private set
    var descending by mutableStateOf(prefs.getBoolean("descendente", false))
        private set
    var hidden by mutableStateOf(prefs.getBoolean("ocultos", false))
        private set
    var grid by mutableStateOf(prefs.getBoolean("cuadricula", false))
        private set
    var favorites by mutableStateOf(prefs.getStringSet("favoritos", null).orEmpty().toSet())
        private set

    var searchOpen by mutableStateOf(false)
        private set
    var query by mutableStateOf("")
    var kind by mutableStateOf<Kind?>(null)

    /** Tamaño de las carpetas ya medidas. */
    var sizes by mutableStateOf<Map<String, Long>>(emptyMap())
        private set

    /** null si Android no deja ver la carpeta, o si aún no se ha buscado nada. */
    val entries by derivedStateOf { found?.let { sortEntries(it, sort, descending, sizes) } }

    /** Cada carpeta recuerda por dónde iba. */
    private val scrolls = mutableMapOf<String?, LazyListState>()
    fun scroll() = scrolls.getOrPut(folder?.path) { LazyListState() }

    /** Memoria interna y, si hay, tarjeta SD o USB. */
    fun volumes(): List<Volume> = app.getSystemService(StorageManager::class.java).storageVolumes.mapNotNull { volume ->
        volume.directory?.let { Volume(if (volume.isPrimary) "Memoria interna" else volume.getDescription(app), it) }
    }

    fun volumeOf(path: String) = volumes().find { isInside(File(path), it.folder) }

    fun open(target: File?) {
        folder = target
        found = null
        selected = emptySet()
        message = null
        searchOpen = false
        reload()
    }

    /** Devuelve a la carpeta de arriba, o cierra la búsqueda. */
    fun back() {
        if (searchOpen) return open(folder)
        val current = folder ?: return
        scrolls.remove(current.path)
        open(if (volumes().any { it.folder == current }) null else current.parentFile)
    }

    fun reload() {
        val target = folder ?: return
        if (searchOpen || !model.fileAccess) return
        loading = true
        model.viewModelScope.launch {
            val list = withContext(Dispatchers.IO) { listFolder(target, hidden) }
            if (folder != target || searchOpen) return@launch // Ya se abrió otra.
            found = list
            selected = selected intersect list.orEmpty().map { it.path }.toSet()
            loading = false
        }
    }

    fun sortBy(new: Sort) {
        // Al repetir se invierte. Fecha y tamaño empiezan por lo más reciente y lo más grande.
        descending = if (new == sort) !descending else new == Sort.FECHA || new == Sort.TAMANO
        sort = new
        save()
    }

    fun toggleHidden() {
        hidden = !hidden
        save()
        reload()
    }

    fun toggleGrid() {
        grid = !grid
        save()
    }

    fun toggleFavorite(path: String) {
        favorites = if (path in favorites) favorites - path else favorites + path
        save()
    }

    private fun save() = prefs.edit().putInt("orden", sort.ordinal).putBoolean("descendente", descending)
        .putBoolean("ocultos", hidden).putBoolean("cuadricula", grid).putStringSet("favoritos", favorites).apply()

    fun toggle(path: String) {
        selected = if (path in selected) selected - path else selected + path
    }

    fun openSearch() {
        searchOpen = true
        found = null
        selected = emptySet()
        message = null
        loading = false
    }

    fun search() = model.work("Buscando") {
        selected = emptySet()
        var seen = 0
        found = withContext(Dispatchers.IO) {
            searchFiles(folder ?: storage.root, query.trim(), kind, hidden) { if (++seen % 200 == 0) model.searching(null) }
        }
    }

    fun measure() = model.work("Midiendo carpetas") {
        val folders = found.orEmpty().filter { it.isFolder }
        val measured = withContext(Dispatchers.IO) {
            folders.mapIndexed { index, entry ->
                model.searching(index.toFloat() / folders.size)
                entry.path to File(entry.path).folderSize()
            }
        }
        sizes = sizes + measured
        if (sort != Sort.TAMANO) sortBy(Sort.TAMANO)
    }

    fun selectedEntries() = entries.orEmpty().filter { it.path in selected }

    /** La papelera solo cubre la memoria interna. */
    fun hasTrash(path: String) = isInside(File(path), storage.root)

    /** Android/ y sus carpetas principales: sin ellas fallan las apps. */
    fun isProtected(path: String) =
        path.removePrefix(storage.root.path) in listOf("/Android", "/Android/data", "/Android/obb", "/Android/media")

    fun hold(move: Boolean) {
        clipboard = Clipboard(selected.toList(), move)
        selected = emptySet()
    }

    /** Pega, o pregunta antes si hay nombres repetidos. */
    fun paste() {
        val target = folder ?: return
        val sources = clipboard?.paths.orEmpty().map { File(it) }
        if (sources.any { it.parentFile != target && File(target, it.name).exists() }) dialog = ExplorerDialog.CONFLICTO
        else paste(Conflict.CONSERVAR_AMBOS)
    }

    fun paste(conflict: Conflict) {
        val clip = clipboard ?: return
        val target = folder ?: return
        model.work(if (clip.move) "Moviendo" else "Copiando") {
            val sources = clip.paths.map { File(it) }.filter { it.exists() && !(clip.move && it.parentFile == target) }
            message = withContext(Dispatchers.IO) { transfer(sources, target, clip.move, conflict) }
            clipboard = null
            sizes = emptyMap()
            reload()
        }
    }

    private fun transfer(sources: List<File>, target: File, move: Boolean, conflict: Conflict): String {
        val volume = volumeOf(target.path)?.folder
        // Dentro de la misma memoria, mover es solo cambiar la ruta.
        val quick = sources.filter { move && volumeOf(it.path)?.folder == volume }.toSet()
        val total = (sources - quick).sumOf { it.folderSize() }
        if (total > target.usableSpace - 50_000_000) return "No hay espacio suficiente: hacen falta ${model.format(total)}"
        val batch = System.currentTimeMillis()
        var bytes = 0L
        var done = 0
        var omitted = 0
        try {
            for ((index, source) in sources.withIndex()) {
                model.searching(if (total > 0) bytes.toFloat() / total else index.toFloat() / sources.size)
                val same = File(target, source.name)
                val isRepeated = same.exists()
                if (isRepeated && same != source && conflict == Conflict.OMITIR) {
                    omitted++
                    continue
                }
                if (isInside(target, source)) continue // Una carpeta no cabe dentro de sí misma.
                val replace = isRepeated && same != source && conflict == Conflict.REEMPLAZAR
                val place = if (replace) same else freeName(target, source.name, source.isDirectory)
                val modified = source.lastModified()
                // Con nombre provisional: si se corta, nunca queda una copia a medias que parezca buena.
                val temp = if (source in quick) source else File(target, ".limpio-$batch-$index.tmp")
                try {
                    if (temp != source) copyTree(source, temp) {
                        bytes += it
                        model.searching(bytes.toFloat() / total.coerceAtLeast(1))
                    }
                    if (if (replace) storage.trash.replace(place, temp, batch) else temp.renameTo(place)) {
                        place.setLastModified(modified)
                        if (temp == source || !move || source.deleteRecursively()) done++
                    }
                } catch (_: IOException) {
                    // Se cuenta como no copiado y se sigue con los demás.
                } finally {
                    if (temp != source) temp.deleteRecursively()
                }
            }
        } catch (_: CancellationException) {
            // El usuario canceló: se informa de lo que ya está hecho.
        }
        val failed = sources.size - done - omitted
        return listOfNotNull(
            if (model.stopping) "Cancelaste" else null,
            "${if (move) "Se movieron" else "Se copiaron"} $done de ${sources.size}",
            if (omitted > 0) "$omitted omitidos porque ya existían" else null,
            if (failed > 0 && !model.stopping) "$failed no se pudieron ${if (move) "mover" else "copiar"}" else null,
        ).joinToString(". ")
    }

    /** Devuelve por qué no se pudo, o null si todo fue bien. */
    fun createFolder(name: String): String? {
        val target = folder ?: return null
        if (!isValidName(name)) return "Ese nombre no es válido"
        if (File(target, name).exists()) return "Ya existe algo con ese nombre"
        if (!File(target, name).mkdir()) return "Android no dejó crear la carpeta aquí"
        reload()
        return null
    }

    fun rename(entry: Entry, name: String): String? {
        val file = File(entry.path)
        val target = File(file.parentFile, name)
        if (name == entry.name) return null
        if (!isValidName(name)) return "Ese nombre no es válido"
        // Android no distingue mayúsculas: cambiar solo eso no es un repetido.
        if (target.exists() && !name.equals(entry.name, ignoreCase = true)) return "Ya existe algo con ese nombre"
        if (!file.renameTo(target)) return "Android no dejó cambiar el nombre"
        if (entry.path in favorites) {
            favorites = favorites - entry.path + target.path
            save()
        }
        selected = emptySet()
        if (searchOpen) found = found?.map { if (it.path == entry.path) target.toEntry() else it } else reload()
        return null
    }

    fun delete(permanent: Boolean) = model.work("Preparando el borrado") {
        val chosen = selectedEntries().filter { !isProtected(it.path) }
        val contents = withContext(Dispatchers.IO) {
            chosen.associateWith { entry ->
                File(entry.path).walkTopDown().filter { it.isFile }.map { Item(it.path, it.length(), it.lastModified()) }.toList()
            }
        }
        val batch = System.currentTimeMillis()
        val done = model.run {
            chosen.whichWork(counter("Borrando", chosen.size)) {
                val file = File(it.path)
                if (permanent || !hasTrash(it.path)) file.deleteRecursively() else storage.trash.move(file, batch)
            }
        }
        val (trashed, direct) = done.partition { !permanent && hasTrash(it.path) }
        fun bytes(entries: List<Entry>) = entries.sumOf { entry -> contents.getValue(entry).sumOf { it.size } }
        model.forgetFiles(done.flatMap { contents.getValue(it) }.filter { hasTrash(it.path) }, bytes(trashed))
        model.record("Explorador", bytes(direct))
        message = listOfNotNull(
            if (direct.isEmpty()) null else "Se liberaron ${model.format(bytes(direct))}",
            if (trashed.isEmpty()) null else "${model.format(bytes(trashed))} están en la papelera",
            if (done.size == chosen.size) null else "${chosen.size - done.size} quedaron sin borrar",
        ).joinToString(". ")
        val gone = done.map { it.path }.toSet()
        found = found?.filter { it.path !in gone }
        selected = selected - gone
        sizes = emptyMap()
    }

    fun compress(name: String) {
        val sources = selectedEntries().map { File(it.path) }
        val target = sources.first().parentFile!!
        produce("Creando el ZIP", target, freeName(target, "$name.zip", false), { sources.sumOf { it.folderSize() } }) { temp, onBytes ->
            zip(sources, temp, onBytes)
        }
    }

    fun extract(entry: Entry) {
        val file = File(entry.path)
        val target = file.parentFile!!
        produce("Extrayendo", target, freeName(target, file.nameWithoutExtension, true), { unzippedSize(file) }) { temp, onBytes ->
            temp.mkdirs()
            unzip(file, temp, onBytes)
        }
    }

    /** Crea [result] con un nombre provisional y se lo cambia solo cuando está completo. */
    private fun produce(label: String, target: File, result: File, measure: () -> Long, build: (File, (Long) -> Unit) -> Unit) = model.work(label) {
        val temp = File(target, ".limpio-${System.currentTimeMillis()}.tmp")
        message = withContext(Dispatchers.IO) {
            try {
                val total = measure()
                var bytes = 0L
                if (total > target.usableSpace - 50_000_000) return@withContext "No hay espacio suficiente: hacen falta ${model.format(total)}"
                build(temp) {
                    bytes += it
                    model.searching((bytes.toFloat() / total.coerceAtLeast(1)).coerceAtMost(1f))
                }
                if (temp.renameTo(result)) "Listo: ${result.name}" else "Android no dejó guardar aquí"
            } catch (_: CancellationException) {
                "Cancelaste. No se guardó nada"
            } catch (_: Exception) {
                "No se pudo completar. Puede que el archivo esté dañado o tenga contraseña"
            } finally {
                temp.deleteRecursively()
            }
        }
        selected = emptySet()
        reload()
    }
}
