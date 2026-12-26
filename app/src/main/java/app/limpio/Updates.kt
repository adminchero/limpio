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
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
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

    /**
     * La descarga va directo al instalador de Android, que rechaza lo incompleto y lo que no lleve
     * la misma firma. Si todo sale bien, Android cierra Limpio al terminar.
     */
    fun install(context: Context, onProgress: (Float) -> Unit = {}) {
        val connection = open("limpio.apk")
        val installer = context.packageManager.packageInstaller
        var id = 0
        try {
            val total = connection.contentLengthLong
            val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
            params.setAppPackageName(context.packageName)
            if (Build.VERSION.SDK_INT >= 31) params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
            id = installer.createSession(params)
            installer.openSession(id).use { session ->
                session.openWrite("limpio", 0, total).use { output ->
                    connection.inputStream.use { input ->
                        val buffer = ByteArray(64 * 1024)
                        var done = 0L
                        while (true) {
                            val read = input.read(buffer)
                            if (read < 0) break
                            output.write(buffer, 0, read)
                            done += read
                            onProgress(done.toFloat() / total)
                        }
                    }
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
            if (id != 0) installer.abandonSession(id)
            throw e
        } finally {
            connection.disconnect()
        }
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
    private fun run(): Boolean {
        val release = Updates.find(this) ?: return false
        if (Updates.appVisible) return true
        if (Updates.canInstall(this)) Updates.install(this)
        else Updates.tell(this, "Hay una versión nueva, la ${release.version}. Ábrela para instalarla")
        return false
    }
}

/** Recibe el resultado del instalador y el aviso de Android de que Limpio ya se actualizó. */
class UpdateReceiver : BroadcastReceiver() {
    @Suppress("DEPRECATION")
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_MY_PACKAGE_REPLACED) {
            Alerts.schedule(context)
            return Updates.tell(context, "Limpio se actualizó a la versión ${Updates.current(context)}")
        }
        when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_SUCCESS -> Unit
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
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
    val progress = model.updateProgress
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionTitle("Versión ${release.version} disponible")
        Text(release.notes)
        if (!model.canInstall) InstallPermission()
        else if (progress != null) {
            Text(if (progress < 1f) "Descargando: ${(progress * 100).toInt()} %" else "Instalando… Limpio se cerrará al terminar.")
            LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
        } else {
            Button(onClick = model::installUpdate, enabled = !model.working) { Text("Actualizar") }
        }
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
