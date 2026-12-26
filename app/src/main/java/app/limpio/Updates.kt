package app.limpio

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.os.Process
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.TimeUnit

/** Descarga directa y no la API de GitHub, que solo admite 60 consultas por hora y por conexión. */
private const val LATEST = "https://github.com/adminchero/limpio/releases/latest/download"
private const val UPDATE_JOB_ID = 2
private const val NOTIFICATION_ID = 20

data class Release(val version: String, val notes: String)

/** Compara número por número: 5.10 es más nueva que 5.9. */
fun isNewer(version: String, current: String): Boolean {
    val a = version.split('.').map { it.toInt() }
    val b = current.split('.').map { it.toInt() }
    return (0 until maxOf(a.size, b.size))
        .map { a.getOrElse(it) { 0 }.compareTo(b.getOrElse(it) { 0 }) }
        .firstOrNull { it != 0 } == 1
}

object Updates {
    /** Android cierra la app al actualizarla, así que en segundo plano no se instala si está a la vista. */
    @Volatile
    var appVisible = false

    /** Por qué no se instaló; lo escribe [UpdateReceiver]. */
    var failure by mutableStateOf<String?>(null)

    /** Android está esperando que el usuario acepte en su propia ventana. */
    @Volatile
    var asking = false

    fun current(context: Context): String =
        context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty()

    fun canInstall(context: Context) = context.packageManager.canRequestPackageInstalls()

    /** Cada día, solo con Wi-Fi. */
    fun schedule(context: Context) {
        val scheduler = context.getSystemService(JobScheduler::class.java)
        if (scheduler.getPendingJob(UPDATE_JOB_ID) != null) return
        scheduler.schedule(
            JobInfo.Builder(UPDATE_JOB_ID, ComponentName(context, UpdateService::class.java))
                .setPeriodic(TimeUnit.DAYS.toMillis(1))
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_UNMETERED)
                .setPersisted(true)
                .build()
        )
    }

    private fun open(file: String): HttpURLConnection {
        val connection = URL("$LATEST/$file").openConnection() as HttpURLConnection
        connection.connectTimeout = 15_000
        connection.readTimeout = 30_000
        if (connection.responseCode != 200) {
            connection.disconnect()
            throw IOException("GitHub respondió ${connection.responseCode}")
        }
        return connection
    }

    /** La versión publicada, o null si ya está instalada. */
    fun find(context: Context): Release? {
        val connection = open("version.json")
        val json = try {
            JSONObject(connection.inputStream.bufferedReader().readText())
        } finally {
            connection.disconnect()
        }
        return Release(json.getString("version"), json.getString("notas")).takeIf { isNewer(it.version, current(context)) }
    }

    /** Deja la versión en la carpeta temporal, donde también la puede leer Shizuku. Si ya estaba, no la baja otra vez. */
    @Synchronized
    fun download(context: Context, release: Release, onProgress: (Float) -> Unit = {}): File {
        val folder = context.externalCacheDir ?: throw IOException("Sin almacenamiento")
        val file = File(folder, "limpio-${release.version}.apk")
        if (file.exists()) return file
        folder.listFiles().orEmpty().filter { it.name.startsWith("limpio-") }.forEach { it.delete() }
        val part = File(folder, "limpio-${release.version}.part")
        val connection = open("limpio.apk")
        try {
            val total = connection.contentLengthLong
            var done = 0L
            connection.inputStream.use { input ->
                part.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        output.write(buffer, 0, read)
                        done += read
                        onProgress(done.toFloat() / total)
                    }
                }
            }
            if (done != total || !part.renameTo(file)) throw IOException("Descarga incompleta")
            return file
        } finally {
            connection.disconnect()
        }
    }

    /** La vía rápida: Play Protect lo revisa en un par de segundos. Si sale bien, Android cierra Limpio y no llega a volver. */
    suspend fun installWithShizuku(context: Context, file: File, reopen: Boolean) {
        try {
            Shell.use(context) { it.update(file.path, Process.myUid() / 100_000, reopen) }
        } catch (_: Exception) {
            // Quien llama decide qué hacer si sigue vivo.
        }
    }

    /**
     * Sin Shizuku. Play Protect puede dejar la instalación esperando una hora y aplicarla de golpe, cerrando la app
     * en pleno uso (visto en un Galaxy A71): por eso solo se usa si el usuario lo pide y se descarta la anterior.
     * Se lo entrega al instalador de Android, que rechaza lo que no lleve la misma firma. El resultado llega a [UpdateReceiver]. */
    fun install(context: Context, file: File) {
        val installer = context.packageManager.packageInstaller
        installer.mySessions.forEach { session ->
            try {
                installer.abandonSession(session.sessionId)
            } catch (_: SecurityException) {
                // Ya había terminado.
            }
        }
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        params.setAppPackageName(context.packageName)
        if (Build.VERSION.SDK_INT >= 31) params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        val id = installer.createSession(params)
        try {
            installer.openSession(id).use { session ->
                session.openWrite("limpio", 0, file.length()).use { output ->
                    file.inputStream().use { it.copyTo(output) }
                    session.fsync(output)
                }
                val mutable = if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
                session.commit(
                    PendingIntent.getBroadcast(
                        context, 0, Intent(context, UpdateReceiver::class.java), PendingIntent.FLAG_UPDATE_CURRENT or mutable,
                    ).intentSender
                )
            }
        } catch (e: Exception) {
            installer.abandonSession(id)
            throw e
        }
    }

    private fun prefs(context: Context) = context.getSharedPreferences("actualizaciones", Context.MODE_PRIVATE)

    /** Anota que el usuario está esperando la versión nueva. Se guarda en el acto porque Android va a cerrar la app. */
    fun setWaiting(context: Context, waiting: Boolean) {
        prefs(context).edit().putBoolean("esperando", waiting).commit()
    }

    /** Si el usuario la pidió, el aviso sale encima de la pantalla para volver a entrar con un toque. */
    fun tellUpdated(context: Context) {
        if (!prefs(context).getBoolean("esperando", false)) return tell(context, "Limpio se actualizó a la versión ${current(context)}")
        setWaiting(context, false)
        notify(
            context, NOTIFICATION_ID, NotificationChannel("lista", "Actualización terminada", NotificationManager.IMPORTANCE_HIGH),
            "Listo: ya tienes la versión ${current(context)}. Toca para abrir Limpio",
        )
    }

    fun tell(context: Context, message: String) = notify(
        context, NOTIFICATION_ID, NotificationChannel("versiones", "Versiones nuevas", NotificationManager.IMPORTANCE_DEFAULT), message,
    )
}

/** Busca e instala la versión nueva en segundo plano. */
class UpdateService : JobService() {
    private val scope = CoroutineScope(Dispatchers.IO)

    override fun onStartJob(params: JobParameters): Boolean {
        scope.launch {
            val retry = try {
                run()
            } catch (_: IOException) {
                true // Se cortó la conexión.
            }
            jobFinished(params, retry)
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        scope.cancel()
        return true
    }

    /** Devuelve si hay que volver a intentarlo más tarde. */
    private suspend fun run(): Boolean {
        val release = Updates.find(this) ?: return false
        if (Updates.appVisible) return true
        Shell.await()
        if (Shell.state(this) == ShizukuState.LISTO) {
            val file = Updates.download(this, release)
            if (Updates.appVisible) return true // Se abrió durante la descarga.
            Updates.installWithShizuku(this, file, reopen = false)
        } else Updates.tell(this, "Hay una versión nueva, la ${release.version}. Ábrela para instalarla")
        return false
    }
}

/** Recibe el resultado del instalador y el aviso de Android de que Limpio ya se actualizó. */
class UpdateReceiver : BroadcastReceiver() {
    @Suppress("DEPRECATION")
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_MY_PACKAGE_REPLACED) {
            Alerts.schedule(context)
            context.externalCacheDir?.listFiles().orEmpty().filter { it.name.startsWith("limpio-") }.forEach { it.delete() }
            return Updates.tellUpdated(context)
        }
        when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_SUCCESS -> Unit
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                Updates.asking = true
                val confirm = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
                if (Updates.appVisible && confirm != null) context.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                else Updates.tell(context, "Hay una versión nueva. Ábrela para instalarla")
            }
            PackageInstaller.STATUS_FAILURE_ABORTED -> Updates.failure = "Cancelaste la instalación."
            else -> Updates.failure =
                "Android no la instaló: ${intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)}"
        }
    }
}

@Composable
private fun InstallPermission() {
    val context = LocalContext.current
    ActionCard("Android pide tu permiso una sola vez para que Limpio instale sus versiones nuevas.", "Dar permiso") {
        context.startActivity(
            Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.fromParts("package", context.packageName, null))
        )
    }
}

/** Aparece en Inicio y en Actualizaciones cuando hay una versión nueva. */
@Composable
fun ReleaseCard(model: MainViewModel, release: Release) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionTitle("Versión ${release.version} disponible")
        Text(release.notes)
        if (!model.canInstall) InstallPermission()
        else Button(onClick = model::installUpdate, enabled = !model.working) { Text("Actualizar") }
        (Updates.failure ?: model.updateError)?.let { Text(it) }
    }
}

@Composable
fun UpdatesScreen(model: MainViewModel) {
    val release = model.release
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Headline("Versión ${Updates.current(LocalContext.current)}")
        if (release != null) return@Column ReleaseCard(model, release)
        Text(
            when {
                model.checkingUpdate -> "Buscando…"
                model.updateError != null -> model.updateError.orEmpty()
                else -> "Tienes la última versión."
            }
        )
        OutlinedButton(onClick = model::findUpdate, enabled = !model.checkingUpdate) { Text("Buscar ahora") }
        if (!model.canInstall) InstallPermission()
    }
}
