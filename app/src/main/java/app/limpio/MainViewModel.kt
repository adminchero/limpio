package app.limpio

import android.app.Application
import android.content.Context
import android.net.ConnectivityManager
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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import rikka.shizuku.Shizuku
import java.io.File
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger

private const val KEPT = "conservadas"
private const val COMPRESSED = "comprimidas"

/** Identifica un archivo ya comprimido; si luego cambia, deja de coincidir. */
fun Item.mark() = "$size|$path"

/** [apps] y [files] son null mientras se miden o si falta su permiso. */
data class Analysis(val space: Space, val apps: List<AppUsage>?, val files: FileScan?, val trash: Long)

/**
 * Descuenta lo que se acaba de quitar, para no medir todo el celular otra vez.
 * [root] es la carpeta del almacenamiento y [toTrash], lo que pasó a la papelera.
 */
fun Analysis.without(gone: Collection<Item>, root: String, toTrash: Long, space: Space): Analysis {
    val paths = gone.map { it.path }.toSet()
    val (inAndroid, own) = gone.partition { it.path.startsWith("$root/Android/") }
    val byKind = own.groupBy { Kind.of(it.path) }.mapValues { (_, items) -> items.sumOf { it.size } }
    // Android/media/<app>/…
    val byApp = inAndroid.groupBy { it.path.removePrefix("$root/Android/").split('/').getOrNull(1) }
        .mapValues { (_, items) -> items.sumOf { it.size } }
    return Analysis(
        space = space,
        apps = apps?.map { app -> byApp[app.pkg]?.let { app.copy(data = (app.data - it).coerceAtLeast(app.cache)) } ?: app },
        files = files?.let { scan ->
            FileScan(
                scan.byKind.mapValues { (kind, bytes) -> (bytes - (byKind[kind] ?: 0)).coerceAtLeast(0) },
                scan.biggest.filter { it.path !in paths },
            )
        },
        trash = trash + toTrash,
    )
}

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
    internal val storage = Storage(app)
    private var scan: Job? = null

    var analysis by mutableStateOf<Analysis?>(null)
        private set
    /** Avance de la medición del celular; null si no se está midiendo. */
    var scanProgress by mutableStateOf<Progress?>(null)
        private set
    /** Avance de lo que pidió el usuario; null si no hay nada en marcha. */
    var progress by mutableStateOf<Progress?>(null)
        private set
    val scanning get() = scanProgress != null
    val working get() = progress != null
    var usageAccess by mutableStateOf(storage.hasUsageAccess())
        private set
    var fileAccess by mutableStateOf(storage.hasFileAccess())
        private set
    var shizuku by mutableStateOf(ShizukuState.NO_INSTALADO)
        private set
    var auto by mutableStateOf(AutoClean.isEnabled(app))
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
    val explorer = Explorer(app, this)
    val review = Picker("Revisar deslizando")
    val compressible = Picker("Comprimir")
    val photos = PhotoKind.entries.associateWith {
        Picker("Fotos: ${it.title.lowercase()}", minItems = if (it == PhotoKind.PARECIDAS) 2 else 1)
    }
    var photoKind by mutableStateOf(PhotoKind.PARECIDAS)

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
        overheated = isHot()
        usageAccess = storage.hasUsageAccess()
        fileAccess = storage.hasFileAccess()
        explorer.reload()
        canInstall = Updates.canInstall(app)
        val current = analysis
        if (current == null || (current.apps != null) != usageAccess || (current.files != null) != fileAccess) analyze()
    }

    fun analyze() {
        if (scan?.isActive == true) return
        scan = viewModelScope.launch {
            val start = Progress("Midiendo tu celular", 0f)
            scanProgress = start
            withContext(Dispatchers.IO) {
                if (fileAccess) record("Papelera, a los $TRASH_DAYS días", storage.trash.purge(System.currentTimeMillis()))
                val trashSize = if (fileAccess) storage.trash.size() else 0
                analysis = Analysis(storage.space(), analysis?.apps, analysis?.files, trashSize)
                // Se mide antes de copiar: mientras tanto se puede haber borrado algo.
                val apps = if (usageAccess) storage.apps { scanProgress = start.copy(fraction = it / 2) } else null
                analysis = analysis?.copy(apps = apps)
                analysis?.apps?.let { apps ->
                    val today = dayOf(System.currentTimeMillis())
                    log.saveSizes(apps, today)
                    growth = log.growth(apps, today)
                }
                val files = if (fileAccess) storage.files { scanProgress = start.copy(fraction = it?.let { f -> 0.5f + f / 2 }) } else null
                analysis = analysis?.copy(files = files)
            }
            scanProgress = null
        }
    }

    /** [label] dice en la barra de espera qué se está haciendo. */
    internal fun work(label: String, canStop: Boolean = true, block: suspend () -> Unit) {
        if (working) return
        stopping = false
        progress = Progress(label, canStop = canStop)
        viewModelScope.launch {
            try {
                block()
            } catch (_: CancellationException) {
                // El usuario canceló una búsqueda: queda lo que había antes.
            }
            progress = null
        }
    }

    @Volatile
    internal var stopping = false
        private set

    /** Las búsquedas se abandonan. Al borrar, se termina el archivo en curso y se cuenta lo ya hecho. */
    fun stop() {
        stopping = true
        progress = progress?.copy(label = "Deteniendo…", canStop = false)
    }

    internal fun advance(fraction: Float?, label: String? = null, canStop: Boolean = true) {
        if (!stopping) progress = progress?.let { it.copy(label = label ?: it.label, fraction = fraction, canStop = canStop) }
    }

    /** Avance de algo que se puede abandonar a la mitad sin consecuencias. */
    internal fun searching(fraction: Float?) {
        if (stopping) throw CancellationException()
        advance(fraction)
    }

    /** Cuenta los elementos terminados de [total]; se puede llamar desde varios hilos. */
    internal fun counter(verb: String, total: Int): () -> Unit {
        val done = AtomicInteger()
        return { done.incrementAndGet().let { advance(it.toFloat() / total, "$verb: $it de $total") } }
    }

    internal fun record(what: String, bytes: Long) {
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
                // Con Wi-Fi se va bajando, para que al tocar Actualizar solo falte instalarla.
                release?.let { if (!app.getSystemService(ConnectivityManager::class.java).isActiveNetworkMetered) startDownload(it) }
            } catch (e: Exception) {
                updateError = "No se pudo buscar. Revisa tu conexión a internet."
            }
            checkingUpdate = false
        }
    }

    /** La descarga en curso o ya terminada, y por dónde va. */
    private var download: Deferred<File>? = null

    @Volatile
    private var downloaded = 0f

    private fun startDownload(release: Release): Deferred<File> =
        download?.takeIf { !it.isCancelled } ?: viewModelScope.async(Dispatchers.IO) {
            downloaded = 0f
            Updates.download(app, release) { downloaded = it }
        }.also { download = it }

    fun installUpdate() = work("Descargando la versión nueva") {
        val release = release ?: return@work
        updateError = null
        Updates.failure = null
        val file = try {
            val job = startDownload(release)
            while (!job.isCompleted) {
                searching(downloaded)
                withTimeoutOrNull(200) { job.join() }
            }
            job.await()
        } catch (e: IOException) {
            updateError = "No se pudo descargar. Revisa tu conexión e inténtalo de nuevo."
            return@work
        }
        if (shizuku == ShizukuState.LISTO) {
            advance(null, "Instalando… Limpio se volverá a abrir solo", canStop = false)
            Updates.installWithShizuku(app, file, reopen = true)
        }
        Updates.setWaiting(app, true)
        advance(null, "Instalando… Limpio se cerrará. Toca el aviso para volver a entrar", canStop = false)
        // La revisión de Play Protect a veces se cuelga y Android nunca responde (visto en un Galaxy A71),
        // pero al volver a intentarlo pasa: se repite aquí para que no tenga que hacerlo el usuario.
        repeat(3) {
            Updates.asking = false
            try {
                withContext(Dispatchers.IO) { Updates.install(app, file) }
            } catch (e: IOException) {
                download = null // Si se borró la caché, hay que bajarla otra vez.
                updateError = "No se pudo preparar la instalación. Toca Actualizar otra vez."
                return@work
            }
            val answered = withTimeoutOrNull(20_000) { snapshotFlow { Updates.failure }.first { it != null } } != null
            if (answered) return@work
            if (Updates.asking) {
                withTimeoutOrNull(120_000) { snapshotFlow { Updates.failure }.first { it != null } }
                return@work
            }
        }
        updateError = "Android no terminó de instalarla. Reinicia el celular y toca Actualizar otra vez."
    }

    internal fun format(bytes: Long) = Formatter.formatFileSize(app, bytes)

    fun cleanCache() = work(CleanStep.MEDIR.label) {
        val start = SystemClock.elapsedRealtime()
        cacheMessage = null
        cacheMessage = try {
            val result = CacheCleaner.clean(app) { step, done ->
                if (step == CleanStep.MEDIR) searching(step.total(done)) else advance(step.total(done), step.label, canStop = false)
            }
            analysis = analysis?.copy(space = storage.space(), apps = result.apps)
            history = log.events()
            val seconds = (SystemClock.elapsedRealtime() - start) / 1000
            "Limpieza completa: se liberaron ${format(result.freed)} en $seconds segundos"
        } catch (_: CancellationException) {
            "Cancelaste antes de borrar nada"
        } catch (e: Exception) {
            "No se pudo borrar la caché: ${e.message}"
        }
    }

    fun enableAuto(enabled: Boolean) {
        AutoClean.setEnabled(app, enabled)
        auto = enabled
    }

    // Limpieza profunda, WhatsApp y papelera

    fun scanDeep() = work("Buscando archivos residuales") {
        deep.message = null
        val found = withContext(Dispatchers.IO) { storage.junk(::searching) }.toMutableMap()
        if (shizuku == ShizukuState.LISTO) {
            advance(null, "Revisando los datos de apps desinstaladas", canStop = false)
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

    fun scanWhatsApp() = work("Buscando archivos de WhatsApp") {
        whatsApp.message = null
        whatsApp.load(withContext(Dispatchers.IO) { storage.whatsApp(::searching) })
    }

    fun scanPhotos() = work("Comparando tus fotos") {
        val found = withContext(Dispatchers.Default) {
            val all = storage.photos(::searching)
            listOf(similarPhotos(all), blurryPhotos(all), screenshots(all))
        }
        photos.values.zip(found).forEach { (picker, groups) ->
            picker.message = null
            picker.load(groups)
        }
    }

    fun deletePhotos(permanent: Boolean) = remove(photos.getValue(photoKind)) { groups, batch, onDone ->
        deleteFiles(groups.flatMap { it.items }, permanent, batch, onDone)
    }

    fun scanBig() = work("Buscando archivos grandes") {
        big.message = null
        big.load(withContext(Dispatchers.IO) { storage.bigFiles(::searching) })
    }

    // Revisar deslizando

    private val prefs = app.getSharedPreferences("fotos", Context.MODE_PRIVATE)

    /** Rutas ya decididas, en orden, para poder deshacer. */
    private var decided by mutableStateOf<List<String>>(emptyList())
    private var kept by mutableStateOf(prefs.getStringSet(KEPT, null).orEmpty())
    var reviewHeaviest by mutableStateOf(false)
        private set
    val reviewPending by derivedStateOf {
        val seen = decided.toSet()
        review.groups.orEmpty().flatMap { it.items }.filter { it.path !in seen }
    }
    val canUndo get() = decided.isNotEmpty()
    val hasKept get() = kept.isNotEmpty()

    fun scanReview() = work("Buscando fotos y videos") {
        val found = withContext(Dispatchers.IO) { storage.photosAndVideos(::searching) }.filter { it.path !in kept }
        review.message = null
        decided = emptyList()
        review.load(listOf(ItemGroup("todo", "", "", found)))
        sortReview(reviewHeaviest)
    }

    fun sortReview(heaviest: Boolean) {
        reviewHeaviest = heaviest
        review.groups = review.groups?.map { group ->
            group.copy(items = if (heaviest) group.items.sortedByDescending { it.size } else group.items.sortedBy { it.modified })
        }
    }

    fun decide(item: Item, delete: Boolean) {
        if (working || item.path in decided) return
        decided = decided + item.path
        if (delete) review.set(listOf(item.path), true) else keep(kept + item.path)
    }

    fun undoDecision() {
        val last = decided.last()
        decided = decided.dropLast(1)
        review.set(listOf(last), false)
        keep(kept - last)
    }

    fun forgetKept() {
        keep(emptySet())
        scanReview()
    }

    private fun keep(paths: Set<String>) {
        kept = paths
        prefs.edit().putStringSet(KEPT, paths).apply()
    }

    fun deleteReview(permanent: Boolean) = remove(review) { groups, batch, onDone ->
        deleteFiles(groups.flatMap { it.items }, permanent, batch, onDone).also { (done, _) ->
            val gone = done.map { it.path }.toSet()
            withContext(Dispatchers.Main) { decided = decided.filter { it !in gone } }
        }
    }

    // Comprimir

    fun scanCompressible() = work("Buscando fotos y videos pesados") {
        val (images, videos) = withContext(Dispatchers.IO) {
            storage.compressible(prefs.getStringSet(COMPRESSED, null).orEmpty(), ::searching)
        }
        compressible.message = null
        compressible.load(listOf(
            ItemGroup(
                "videos", "Videos",
                "Bajarían de ${format(videos.keys.sumOf { it.size })} a unos ${format(videos.values.sum())}. Es donde más se gana.",
                videos.keys.sortedByDescending { it.size - videos.getValue(it) },
            ),
            ItemGroup("fotos", "Fotos", "Cuánto baja cada una depende de la foto. Las que casi no bajan se dejan igual.", images.sortedByDescending { it.size }),
        ).filter { it.items.isNotEmpty() })
    }

    /** De una en una: dos videos a la vez no van más rápido y calientan más. */
    fun compress() = work("Preparando la compresión") {
        val chosen = compressible.groups.orEmpty().flatMap { it.items }.filter { it.path in compressible.selected }
        val total = chosen.sumOf { it.size }
        val batch = System.currentTimeMillis()
        val done = mutableMapOf<Item, Long>()
        val same = mutableListOf<Item>()
        var finished = 0L
        var reason: String? = null
        for ((index, item) in chosen.withIndex()) {
            reason = when {
                stopping -> "Cancelaste"
                isHot() -> "Se detuvo porque el celular está muy caliente"
                storage.space().free < item.size + 200_000_000 -> "Se detuvo porque falta espacio para trabajar: vacía la papelera"
                else -> null
            }
            if (reason != null) break
            val label = "Comprimiendo: ${index + 1} de ${chosen.size}"
            advance(finished.toFloat() / total, label)
            val size = withContext(Dispatchers.IO) {
                compressOne(item, batch) { advance((finished + it * item.size) / total, label) }
            }
            if (size != null) done[item] = size else if (!stopping) same += item
            finished += item.size
        }
        if (stopping) reason = "Cancelaste"
        val marks = done.map { (item, size) -> item.copy(size = size).mark() } + same.map { it.mark() }
        prefs.edit().putStringSet(COMPRESSED, prefs.getStringSet(COMPRESSED, null).orEmpty() + marks).apply()
        forgetFiles(done.map { (item, size) -> item.copy(size = item.size - size) }, done.keys.sumOf { it.size })
        compressible.remove((done.keys + same).map { it.path }.toSet())
        compressible.message = listOfNotNull(
            reason,
            if (done.isEmpty()) "No se cambió ningún archivo"
            else "${count(done.size, "archivo bajó", "archivos bajaron")} de ${format(done.keys.sumOf { it.size })} a ${format(done.values.sum())}. " +
                "Los originales están en la papelera: el espacio se libera al vaciarla",
            if (same.isEmpty()) null else "${same.size} sin cambios, porque casi no bajaban o no se pudieron comprimir bien",
        ).joinToString(". ")
    }

    private fun isHot() =
        app.getSystemService(PowerManager::class.java).currentThermalStatus >= PowerManager.THERMAL_STATUS_SEVERE

    /** Devuelve el tamaño nuevo, o null si el archivo se dejó como estaba. */
    private suspend fun compressOne(item: Item, batch: Long, onProgress: (Float) -> Unit): Long? {
        val file = File(item.path)
        // Si Limpio se cerrara a la mitad, la limpieza profunda lo encuentra como temporal.
        val temp = File(file.parentFile, ".limpio-${file.name}.tmp")
        return try {
            val ok = if (Kind.of(item.path) == Kind.VIDEOS) compressVideo(app, file, temp, onProgress) { stopping } else compressPhoto(file, temp)
            val size = temp.length()
            if (ok && file.length() == item.size && worthReplacing(item.size, size) && storage.trash.replace(file, temp, batch)) size else null
        } catch (_: Exception) {
            null
        } finally {
            temp.delete()
        }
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

    fun scanApp() = work("Buscando los archivos de la app", canStop = false) {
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

    fun loadTrash() = work("Abriendo la papelera", canStop = false) { reloadTrash() }

    private suspend fun reloadTrash() {
        trash.load(withContext(Dispatchers.IO) { storage.trash.groups(System.currentTimeMillis()) })
    }

    fun deleteDeep(permanent: Boolean) = remove(deep) { groups, batch, onDone ->
        val (private, shared) = groups.flatMap { group -> group.items.map { Junk.valueOf(group.key) to it } }
            .partition { (junk, _) -> junk == Junk.RESTOS_PRIVADOS }
        val done = shared.whichWork(onDone) { (junk, item) ->
            val file = File(item.path)
            when {
                junk == Junk.VACIAS -> deleteEmptyFolder(file)
                junk.direct || permanent -> file.deleteRecursively()
                else -> storage.trash.move(file, batch)
            }
        }
        val leftovers = if (private.isEmpty()) emptyList()
        else Shell.use(app) { shell -> private.filter { (_, item) -> !stopping && shell.deleteLeftover(item.path).also { onDone() } } }
        val direct = done.filter { (junk, _) -> junk.direct || permanent } + leftovers
        (done + leftovers).map { it.second }.toSet() to direct.map { it.second }.toSet()
    }

    fun deleteWhatsApp(permanent: Boolean) = remove(whatsApp) { groups, batch, onDone ->
        deleteFiles(groups.flatMap { it.items }, permanent, batch, onDone)
    }

    fun deleteBig(permanent: Boolean) = remove(big) { groups, batch, onDone ->
        deleteFiles(groups.flatMap { it.items }, permanent, batch, onDone)
    }

    fun deleteAppFiles(permanent: Boolean) = remove(appFiles) { groups, batch, onDone ->
        val (private, shared) = groups.flatMap { it.items }.partition { isAppDataFile(it.path) }
        val (done, direct) = deleteFiles(shared, permanent, batch, onDone)
        val deleted = if (private.isEmpty()) emptySet()
        else Shell.use(app) { shell -> private.filter { !stopping && shell.deleteAppFile(it.path).also { onDone() } } }.toSet()
        appFilesTotal = appFilesTotal?.let { total ->
            val gone = done + deleted
            AppFiles(total.count - gone.size, total.bytes - gone.sumOf { it.size }, total.biggest.filter { it !in gone })
        }
        (done + deleted) to (direct + deleted)
    }

    internal suspend fun <T> List<T>.whichWork(onDone: () -> Unit, action: (T) -> Boolean): List<T> =
        zip(parallel(onDone) { !stopping && action(it) }).filter { it.second }.map { it.first }

    private suspend fun deleteFiles(
        items: List<Item>, permanent: Boolean, batch: Long, onDone: () -> Unit,
    ): Pair<Set<Item>, Set<Item>> {
        val done = items.whichWork(onDone) {
            val file = File(it.path)
            if (permanent) file.delete() else storage.trash.move(file, batch)
        }.toSet()
        return done to if (permanent) done else emptySet()
    }

    /** [action] recibe solo lo marcado, avisa por cada elemento terminado y devuelve lo que quitó y, de eso, lo que borró del todo. */
    private fun remove(
        picker: Picker,
        action: suspend (List<ItemGroup>, Long, () -> Unit) -> Pair<Set<Item>, Set<Item>>,
    ) = work("Preparando el borrado") {
        val chosen = picker.groups.orEmpty()
            .map { group -> group.copy(items = group.items.filter { it.path in picker.selected }) }
            .filter { it.items.isNotEmpty() }
        val total = chosen.sumOf { it.items.size }
        try {
            val (done, direct) = withContext(Dispatchers.IO) { action(chosen, System.currentTimeMillis(), counter("Borrando", total)) }
            val inTrash = done - direct
            forgetFiles(done, inTrash.sumOf { it.size })
            record(picker.name, direct.sumOf { it.size })
            picker.message = listOfNotNull(
                if (direct.isEmpty()) null else "Se liberaron ${format(direct.sumOf { it.size })}",
                if (inTrash.isEmpty()) null else "${format(inTrash.sumOf { it.size })} están en la papelera",
                when {
                    done.size == total -> null
                    stopping -> "Cancelaste: ${total - done.size} quedaron sin borrar"
                    else -> "${total - done.size} no se pudieron borrar"
                },
            ).joinToString(". ")
        } catch (e: Exception) {
            picker.message = "La limpieza se interrumpió: ${e.message}. Busca de nuevo"
            analyze()
        }
    }

    internal fun forgetFiles(gone: Collection<Item>, toTrash: Long) {
        val paths = gone.map { it.path }.toSet()
        // El mismo archivo puede estar en varias secciones.
        (listOf(deep, whatsApp, big, appFiles, review, compressible) + photos.values).forEach { it.remove(paths) }
        analysis = analysis?.without(gone, storage.root.path, toTrash, storage.space())
    }

    /** Uno por uno: dos archivos que vuelven al mismo lugar no deben pisarse. */
    fun restoreFromTrash() = work("Restaurando") {
        val chosen = trash.selected
        val onDone = counter("Restaurando", chosen.size)
        val done = withContext(Dispatchers.IO) { chosen.count { path -> !stopping && storage.trash.restore(File(path)).also { onDone() } } }
        reloadTrash()
        trash.message = "Se restauraron $done de ${chosen.size} archivos"
        analyze()
    }

    fun deleteFromTrash() = work("Borrando") {
        val chosen = trash.groups.orEmpty().flatMap { it.items }.filter { it.path in trash.selected }
        val done = chosen.whichWork(counter("Borrando", chosen.size)) { storage.trash.delete(File(it.path)) }
        val freed = done.sumOf { it.size }
        trash.remove(done.map { it.path }.toSet())
        analysis = analysis?.let { it.copy(space = storage.space(), trash = (it.trash - freed).coerceAtLeast(0)) }
        record("Papelera", freed)
        trash.message = "Se borraron ${done.size} de ${chosen.size} archivos"
    }

    fun originalPath(item: Item) = storage.trash.originalPath(File(item.path))

    // Duplicados

    fun findDuplicates() = work("Buscando duplicados") {
        duplicatesMessage = null
        selectedCopies = emptySet()
        duplicates = withContext(Dispatchers.IO) { storage.duplicates(::searching) }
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

    /** Como [selectAllCopies], pero solo en los grupos de [paths]. Empieza de cero en ellos para que siempre quede una copia. */
    fun selectCopies(paths: List<String>, checked: Boolean) {
        val wanted = paths.toSet()
        val touched = duplicates.orEmpty().filter { group -> group.files.any { it.path in wanted } }.flatMap { group -> group.files.map { it.path } }
        selectedCopies = selectedCopies - touched.toSet() + if (checked) wanted else emptySet()
    }

    fun deleteCopies(permanent: Boolean) = work("Preparando el borrado") {
        val groups = duplicates.orEmpty()
        val batch = System.currentTimeMillis()
        val chosen = groups.filter { group -> group.files.any { it.path in selectedCopies } }
        // Cada grupo va entero en un hilo: así siempre se comprueba que quede una copia.
        val results = chosen.parallel(counter("Borrando copias", chosen.size)) { group ->
            if (stopping) DeleteResult(emptySet(), 0, 0)
            else if (permanent) deleteCopies(listOf(group), selectedCopies)
            else deleteCopies(listOf(group), selectedCopies) { storage.trash.move(it, batch) }
        }
        val result = DeleteResult(results.flatMap { it.deleted }.toSet(), results.sumOf { it.freed }, results.sumOf { it.skipped })
        val gone = groups.flatMap { group -> group.files.map { Item(it.path, group.size, it.modified) } }.filter { it.path in result.deleted }
        forgetFiles(gone, if (permanent) 0 else result.freed)
        if (permanent) record("Duplicados", result.freed)
        duplicates = groups
            .map { group -> group.copy(files = group.files.filter { it.path !in result.deleted }) }
            .filter { it.files.size > 1 }
        selectedCopies = emptySet()
        duplicatesMessage = "${result.deleted.size} copias, ${format(result.freed)}, " +
            (if (permanent) "borradas" else "en la papelera") +
            if (result.skipped > 0) ". ${result.skipped} no se tocaron porque algo cambió: busca de nuevo" else ""
    }

    // Aplicaciones

    fun uninstallSelected() {
        val chosen = selectedApps.toList()
        if (shizuku != ShizukuState.LISTO) {
            uninstallQueue = chosen
            return
        }
        work("Desinstalando") {
            val onDone = counter("Desinstalando", chosen.size)
            val error = try {
                val user = Process.myUid() / 100_000
                Shell.use(app) { shell -> 
                    chosen.forEach {
                        if (!stopping) shell.uninstall(it, user)
                        onDone()
                    }
                }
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
