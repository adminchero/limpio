package app.limpio

import android.app.Application
import android.os.PowerManager
import android.os.Process
import android.os.SystemClock
import android.text.format.Formatter
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import rikka.shizuku.Shizuku
import java.io.File
import java.io.IOException

/** [apps] y [files] son null mientras se miden o si falta su permiso. */
data class Analysis(val space: Space, val apps: List<AppUsage>?, val files: FileScan?, val trash: Long)

/** [startedAt] usa el reloj de [SystemClock.elapsedRealtime]. */
data class CleanProgress(val step: CleanStep, val fraction: Float, val startedAt: Long)

/**
 * Lista de grupos con elementos marcables. [groups] es null mientras no se haya buscado.
 * Un grupo que se queda con menos de [minItems] desaparece.
 */
class Picker(val name: String, private val minItems: Int = 1) {
    var groups by mutableStateOf<List<ItemGroup>?>(null)
    var selected by mutableStateOf<Set<String>>(emptySet())
    var expanded by mutableStateOf<Set<String>>(emptySet())
        private set
    var message by mutableStateOf<String?>(null)

    var filter by mutableStateOf(FileFilter())
        private set

    /** Lo que deja ver el filtro. */
    val visible by derivedStateOf {
        if (filter == FileFilter()) groups.orEmpty()
        else {
            val now = System.currentTimeMillis()
            groups.orEmpty().map { group -> group.copy(items = group.items.filter { filter.matches(it, now) }) }
                .filter { it.items.isNotEmpty() }
        }
    }

    /** Quita las marcas para que nunca quede marcado algo que no se ve. */
    fun filterBy(new: FileFilter) {
        filter = new
        selected = emptySet()
    }

    fun toggleExpanded(key: String) {
        expanded = if (key in expanded) expanded - key else expanded + key
    }

    fun set(paths: List<String>, checked: Boolean) {
        selected = if (checked) selected + paths else selected - paths.toSet()
    }

    fun load(new: List<ItemGroup>) {
        groups = new
        selected = emptySet()
    }

    fun remove(paths: Set<String>) {
        groups = groups?.map { group -> group.copy(items = group.items.filter { it.path !in paths }) }
            ?.filter { it.items.size >= minItems }
        selected = selected - paths
    }
}

class MainViewModel(private val app: Application) : AndroidViewModel(app) {
    private val storage = Storage(app)
    private var scan: Job? = null

    var analysis by mutableStateOf<Analysis?>(null)
        private set
    var scanning by mutableStateOf(false)
        private set
    var working by mutableStateOf(false)
        private set
    var usageAccess by mutableStateOf(storage.hasUsageAccess())
        private set
    var fileAccess by mutableStateOf(storage.hasFileAccess())
        private set
    var shizuku by mutableStateOf(ShizukuState.NO_INSTALADO)
        private set
    var auto by mutableStateOf(AutoClean.isEnabled(app))
        private set
    /** null si no se está borrando la caché. */
    var cleanProgress by mutableStateOf<CleanProgress?>(null)
        private set
    /** Android ya está bajando el rendimiento por calor. */
    var overheated by mutableStateOf(false)
        private set

    /** Temperatura de la batería. */
    var degrees by mutableStateOf(batteryDegrees(app))
        private set
    var cacheMessage by mutableStateOf<String?>(null)
        private set

    val deep = Picker("Limpieza profunda")
    val whatsApp = Picker("WhatsApp")
    val big = Picker("Archivos grandes")
    val photos = PhotoKind.entries.associateWith {
        Picker("Fotos: ${it.title.lowercase()}", minItems = if (it == PhotoKind.PARECIDAS) 2 else 1)
    }
    var photoKind by mutableStateOf(PhotoKind.PARECIDAS)

    /** null si no se están comparando fotos. */
    var photoProgress by mutableStateOf<Float?>(null)
        private set

    private val log = History(app)
    var history by mutableStateOf(log.events())
        private set
    var growth by mutableStateOf<Growth?>(null)
        private set
    var alerts by mutableStateOf(Alerts.isEnabled(app))
        private set

    /** App abierta en detalle, sus archivos y el recuento completo. */
    var openApp by mutableStateOf<String?>(null)
        private set
    val appFiles = Picker("Archivos de una app")
    var appFilesTotal by mutableStateOf<AppFiles?>(null)
        private set
    val trash = Picker("Papelera")

    var duplicates by mutableStateOf<List<DuplicateGroup>?>(null)
        private set
    var selectedCopies by mutableStateOf<Set<String>>(emptySet())
        private set
    var duplicatesMessage by mutableStateOf<String?>(null)
        private set

    var appQuery by mutableStateOf("")
    var selectedApps by mutableStateOf<Set<String>>(emptySet())
    var appsMessage by mutableStateOf<String?>(null)
        private set

    /** Sin Shizuku, Android pide confirmar cada app: la pantalla lanza el diálogo de la primera. */
    var uninstallQueue by mutableStateOf<List<String>>(emptyList())
        private set

    var release by mutableStateOf<Release?>(null)
        private set
    var checkingUpdate by mutableStateOf(false)
        private set
    var updateProgress by mutableStateOf<Float?>(null)
        private set
    var updateError by mutableStateOf<String?>(null)
        private set
    var canInstall by mutableStateOf(Updates.canInstall(app))
        private set

    private val onBinder = Shizuku.OnBinderReceivedListener { refreshShizuku() }
    private val onBinderDead = Shizuku.OnBinderDeadListener { refreshShizuku() }
    private val onPermission = Shizuku.OnRequestPermissionResultListener { _, _ -> refreshShizuku() }

    init {
        AutoClean.schedule(app)
        Alerts.schedule(app)
        Updates.schedule(app)
        findUpdate()
        Shizuku.addBinderReceivedListenerSticky(onBinder)
        Shizuku.addBinderDeadListener(onBinderDead)
        Shizuku.addRequestPermissionResultListener(onPermission)
    }

    override fun onCleared() {
        Shizuku.removeBinderReceivedListener(onBinder)
        Shizuku.removeBinderDeadListener(onBinderDead)
        Shizuku.removeRequestPermissionResultListener(onPermission)
    }

    private fun refreshShizuku() {
        shizuku = Shell.state(app)
    }

    /** Al volver a la app: analiza solo si es la primera vez o si cambió algún permiso. */
    fun onResume() {
        refreshShizuku()
        degrees = batteryDegrees(app)
        overheated = app.getSystemService(PowerManager::class.java).currentThermalStatus >= PowerManager.THERMAL_STATUS_SEVERE
        usageAccess = storage.hasUsageAccess()
        fileAccess = storage.hasFileAccess()
        canInstall = Updates.canInstall(app)
        val current = analysis
        if (current == null || (current.apps != null) != usageAccess || (current.files != null) != fileAccess) analyze()
    }

    fun analyze() {
        if (scan?.isActive == true) return
        scan = viewModelScope.launch {
            scanning = true
            withContext(Dispatchers.IO) {
                if (fileAccess) record("Papelera, a los $TRASH_DAYS días", storage.trash.purge(System.currentTimeMillis()))
                val trashSize = if (fileAccess) storage.trash.size() else 0
                analysis = Analysis(storage.space(), analysis?.apps, analysis?.files, trashSize)
                analysis = analysis?.copy(apps = if (usageAccess) storage.apps() else null)
                analysis?.apps?.let { apps ->
                    val today = dayOf(System.currentTimeMillis())
                    log.saveSizes(apps, today)
                    growth = log.growth(apps, today)
                }
                analysis = analysis?.copy(files = if (fileAccess) storage.files() else null)
            }
            scanning = false
        }
    }

    private fun work(block: suspend () -> Unit) {
        if (working) return
        viewModelScope.launch {
            working = true
            block()
            working = false
        }
    }

    private fun record(what: String, bytes: Long) {
        log.add(what, bytes)
        history = log.events()
    }

    fun enableAlerts(enabled: Boolean) {
        Alerts.setEnabled(app, enabled)
        alerts = enabled
    }

    fun findUpdate() {
        if (checkingUpdate) return
        viewModelScope.launch {
            checkingUpdate = true
            updateError = null
            try {
                release = withContext(Dispatchers.IO) { Updates.find(app) }
            } catch (e: Exception) {
                updateError = "No se pudo buscar. Revisa tu conexión a internet."
            }
            checkingUpdate = false
        }
    }

    fun installUpdate() = work {
        updateError = null
        Updates.failure = null
        updateProgress = 0f
        try {
            withContext(Dispatchers.IO) { Updates.install(app) { updateProgress = it } }
            // Aquí Android cierra la app, salvo que falle o el usuario cancele.
            // Play Protect a veces cierra su propia pregunta y Android se queda esperando: visto en un Galaxy A71.
            withTimeoutOrNull(60_000) { snapshotFlow { Updates.failure }.first { it != null } }
                ?: run { updateError = "Android no terminó de instalarla. Toca Actualizar otra vez." }
        } catch (e: IOException) {
            updateError = "No se pudo descargar. Revisa tu conexión e inténtalo de nuevo."
        }
        updateProgress = null
    }

    private fun format(bytes: Long) = Formatter.formatFileSize(app, bytes)

    fun cleanCache() = work {
        val start = SystemClock.elapsedRealtime()
        cacheMessage = null
        cleanProgress = CleanProgress(CleanStep.MEDIR, 0f, start)
        cacheMessage = try {
            val result = CacheCleaner.clean(app) { step, done ->
                cleanProgress = CleanProgress(step, step.total(done), start)
            }
            analysis = analysis?.copy(space = storage.space(), apps = result.apps)
            history = log.events()
            val seconds = (SystemClock.elapsedRealtime() - start) / 1000
            "Limpieza completa: se liberaron ${format(result.freed)} en $seconds segundos"
        } catch (e: Exception) {
            "No se pudo borrar la caché: ${e.message}"
        }
        cleanProgress = null
    }

    fun enableAuto(enabled: Boolean) {
        AutoClean.setEnabled(app, enabled)
        auto = enabled
    }

    // Limpieza profunda, WhatsApp y papelera

    fun scanDeep() = work {
        deep.message = null
        val found = withContext(Dispatchers.IO) { storage.junk() }.toMutableMap()
        if (shizuku == ShizukuState.LISTO) {
            try {
                found[Junk.RESTOS_PRIVADOS] = Shell.use(app) { storage.privateLeftovers(it) }
            } catch (e: Exception) {
                deep.message = "No se pudo revisar Android/data: ${e.message}"
            }
        }
        deep.load(Junk.entries.mapNotNull { junk ->
            found[junk]?.takeIf { it.isNotEmpty() }?.let { items ->
                ItemGroup(junk.name, junk.title, junk.note, items.sortedByDescending { it.size }, junk.safety)
            }
        })
    }

    fun scanWhatsApp() = work {
        whatsApp.message = null
        whatsApp.load(withContext(Dispatchers.IO) { storage.whatsApp() })
    }

    fun scanPhotos() = work {
        photoProgress = 0f
        val found = withContext(Dispatchers.Default) {
            val all = storage.photos { photoProgress = it }
            listOf(similarPhotos(all), blurryPhotos(all), screenshots(all))
        }
        photos.values.zip(found).forEach { (picker, groups) ->
            picker.message = null
            picker.load(groups)
        }
        photoProgress = null
    }

    fun deletePhotos(permanent: Boolean) = remove(photos.getValue(photoKind)) { groups, batch ->
        deleteFiles(groups.flatMap { it.items }, permanent, batch)
    }

    fun scanBig() = work {
        big.message = null
        big.load(withContext(Dispatchers.IO) { storage.bigFiles() })
    }

    fun openApp(pkg: String) {
        openApp = pkg
        appFiles.groups = null
        appFiles.selected = emptySet()
        appFiles.message = null
        appFilesTotal = null
        scanApp()
    }

    fun closeApp() {
        openApp = null
    }

    fun scanApp() = work {
        val pkg = openApp ?: return@work
        appFiles.message = null
        var files = withContext(Dispatchers.IO) { storage.mediaFiles(pkg) }
        if (shizuku == ShizukuState.LISTO) {
            try {
                files += Shell.use(app) { storage.privateFiles(it, pkg) }
            } catch (e: Exception) {
                appFiles.message = "No se pudo leer Android/data: ${e.message}"
            }
        }
        if (openApp != pkg) return@work // Se cerró o se cambió de app mientras tanto.
        appFilesTotal = files
        appFiles.load(groupByType(files.biggest))
    }

    /** true si [item] se borra sin pasar por la papelera. */
    fun isDirect(picker: Picker, group: ItemGroup, item: Item): Boolean = when {
        picker === deep -> Junk.valueOf(group.key).direct
        picker === appFiles -> isAppDataFile(item.path)
        else -> false
    }

    fun loadTrash() = work { reloadTrash() }

    private suspend fun reloadTrash() {
        trash.load(withContext(Dispatchers.IO) { storage.trash.groups(System.currentTimeMillis()) })
    }

    fun deleteDeep(permanent: Boolean) = remove(deep) { groups, batch ->
        val done = mutableSetOf<Item>()
        val direct = mutableSetOf<Item>()
        groups.filter { it.key != Junk.RESTOS_PRIVADOS.name }.forEach { group ->
            val junk = Junk.valueOf(group.key)
            for (item in group.items) {
                val file = File(item.path)
                val ok = when {
                    junk == Junk.VACIAS -> deleteEmptyFolder(file)
                    junk.direct || permanent -> file.deleteRecursively()
                    else -> storage.trash.move(file, batch)
                }
                if (ok) done += item
                if (ok && (junk.direct || permanent)) direct += item
            }
        }
        groups.find { it.key == Junk.RESTOS_PRIVADOS.name }?.let { group ->
            val deleted = Shell.use(app) { shell -> group.items.filter { shell.deleteLeftover(it.path) } }
            done += deleted
            direct += deleted
        }
        done to direct
    }

    fun deleteWhatsApp(permanent: Boolean) = remove(whatsApp) { groups, batch ->
        deleteFiles(groups.flatMap { it.items }, permanent, batch)
    }

    fun deleteBig(permanent: Boolean) = remove(big) { groups, batch ->
        deleteFiles(groups.flatMap { it.items }, permanent, batch)
    }

    fun deleteAppFiles(permanent: Boolean) = remove(appFiles) { groups, batch ->
        val (private, shared) = groups.flatMap { it.items }.partition { isAppDataFile(it.path) }
        val (done, direct) = deleteFiles(shared, permanent, batch)
        val deleted = if (private.isEmpty()) emptySet()
        else Shell.use(app) { shell -> private.filter { shell.deleteAppFile(it.path) } }.toSet()
        appFilesTotal = appFilesTotal?.let { total ->
            val gone = done + deleted
            total.copy(count = total.count - gone.size, bytes = total.bytes - gone.sumOf { it.size })
        }
        (done + deleted) to (direct + deleted)
    }

    private fun deleteFiles(items: List<Item>, permanent: Boolean, batch: Long): Pair<Set<Item>, Set<Item>> {
        val done = items.filter {
            val file = File(it.path)
            if (permanent) file.delete() else storage.trash.move(file, batch)
        }.toSet()
        return done to if (permanent) done else emptySet()
    }

    /** [action] recibe solo lo marcado y devuelve lo que quitó y, de eso, lo que borró del todo. */
    private fun remove(
        picker: Picker,
        action: suspend (List<ItemGroup>, Long) -> Pair<Set<Item>, Set<Item>>,
    ) = work {
        val chosen = picker.groups.orEmpty()
            .map { group -> group.copy(items = group.items.filter { it.path in picker.selected }) }
            .filter { it.items.isNotEmpty() }
        val total = chosen.sumOf { it.items.size }
        try {
            val (done, direct) = withContext(Dispatchers.IO) { action(chosen, System.currentTimeMillis()) }
            val inTrash = done - direct
            val paths = done.map { it.path }.toSet()
            // El mismo archivo puede estar en varias secciones.
            (listOf(deep, whatsApp, big, appFiles) + photos.values).forEach { it.remove(paths) }
            record(picker.name, direct.sumOf { it.size })
            picker.message = listOfNotNull(
                if (direct.isEmpty()) null else "Se liberaron ${format(direct.sumOf { it.size })}",
                if (inTrash.isEmpty()) null else "${format(inTrash.sumOf { it.size })} están en la papelera",
                if (done.size == total) null else "${total - done.size} no se pudieron borrar",
            ).joinToString(". ")
        } catch (e: Exception) {
            picker.message = "La limpieza se interrumpió: ${e.message}. Busca de nuevo"
        }
        reloadTrash()
        analyze()
    }

    fun restoreFromTrash() = trashAction("Se restauraron") { storage.trash.restore(it) }

    fun deleteFromTrash() = trashAction("Se borraron") { file ->
        val bytes = file.length()
        storage.trash.delete(file).also { if (it) freedFromTrash += bytes }
    }

    private var freedFromTrash = 0L

    private fun trashAction(verb: String, action: (File) -> Boolean) = work {
        val chosen = trash.selected
        val done = withContext(Dispatchers.IO) { chosen.count { action(File(it)) } }
        record("Papelera", freedFromTrash)
        freedFromTrash = 0
        reloadTrash()
        trash.message = "$verb $done de ${chosen.size} archivos"
        analyze()
    }

    fun originalPath(item: Item) = storage.trash.originalPath(File(item.path))

    // Duplicados

    fun findDuplicates() = work {
        duplicatesMessage = null
        selectedCopies = emptySet()
        duplicates = withContext(Dispatchers.IO) { storage.duplicates() }
    }

    /** No permite marcar la última copia de un grupo. */
    fun toggleCopy(group: DuplicateGroup, path: String) {
        if (working) return
        selectedCopies = when {
            path in selectedCopies -> selectedCopies - path
            group.files.count { it.path !in selectedCopies } > 1 -> selectedCopies + path
            else -> selectedCopies
        }
    }

    /** Marca todas menos la más antigua de cada grupo. */
    fun selectAllCopies(checked: Boolean) {
        selectedCopies = if (!checked) emptySet()
        else duplicates.orEmpty().flatMap { group -> group.files.drop(1).map { it.path } }.toSet()
    }

    fun deleteCopies(permanent: Boolean) = work {
        val groups = duplicates.orEmpty()
        val batch = System.currentTimeMillis()
        val result = withContext(Dispatchers.IO) {
            if (permanent) deleteCopies(groups, selectedCopies)
            else deleteCopies(groups, selectedCopies) { storage.trash.move(it, batch) }
        }
        if (permanent) record("Duplicados", result.freed)
        duplicates = groups
            .map { group -> group.copy(files = group.files.filter { it.path !in result.deleted }) }
            .filter { it.files.size > 1 }
        selectedCopies = emptySet()
        duplicatesMessage = "${result.deleted.size} copias, ${format(result.freed)}, " +
            (if (permanent) "borradas" else "en la papelera") +
            if (result.skipped > 0) ". ${result.skipped} no se tocaron porque algo cambió: busca de nuevo" else ""
        reloadTrash()
        analyze()
    }

    // Aplicaciones

    fun uninstallSelected() {
        val chosen = selectedApps.toList()
        if (shizuku != ShizukuState.LISTO) {
            uninstallQueue = chosen
            return
        }
        work {
            val error = try {
                val user = Process.myUid() / 100_000
                Shell.use(app) { shell -> chosen.forEach { shell.uninstall(it, user) } }
                ""
            } catch (e: Exception) {
                ". Se interrumpió: ${e.message}"
            }
            val removed = chosen.filterNot { isInstalled(app, it) }
            forget(removed)
            appsMessage = "Se desinstalaron ${removed.size} de ${count(chosen.size, "app", "apps")}$error"
        }
    }

    /** Tras cada diálogo de Android, quita la app de la lista solo si de verdad se desinstaló. */
    fun onUninstallClosed(pkg: String) {
        if (!isInstalled(app, pkg)) forget(listOf(pkg))
        uninstallQueue = uninstallQueue - pkg
    }

    private fun forget(pkgs: List<String>) {
        record("Apps desinstaladas", analysis?.apps.orEmpty().filter { it.pkg in pkgs }.sumOf { it.total })
        selectedApps = selectedApps - pkgs.toSet()
        analysis = analysis?.let { a -> a.copy(space = storage.space(), apps = a.apps?.filter { it.pkg !in pkgs }) }
    }
}
