package app.limpio

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.text.format.Formatter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.util.concurrent.TimeUnit

private const val CHANNEL = "limpieza_automatica"
private const val JOB_ID = 1
private val DAY = TimeUnit.DAYS.toMillis(1)

/** Cada 7 días, o cada día si queda menos del 10 % libre. */
fun cleaningDue(now: Long, lastRun: Long, space: Space): Boolean {
    val elapsed = now - lastRun
    val lowSpace = space.free < space.total / 10
    return elapsed >= 7 * DAY || (lowSpace && elapsed >= DAY)
}

object AutoClean {
    fun isEnabled(context: Context) =
        context.getSharedPreferences("auto", Context.MODE_PRIVATE).getBoolean("activa", false)

    fun setEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences("auto", Context.MODE_PRIVATE).edit().putBoolean("activa", enabled).apply()
    }

    /**
     * Revisión diaria de la papelera y, si está activada, de la caché.
     * Android borra la tarea si se fuerza la detención, por eso se llama al abrir la app.
     */
    fun schedule(context: Context) {
        val scheduler = context.getSystemService(JobScheduler::class.java)
        if (scheduler.getPendingJob(JOB_ID) != null) return
        scheduler.schedule(
            JobInfo.Builder(JOB_ID, ComponentName(context, AutoCleanService::class.java))
                .setPeriodic(DAY)
                .setPersisted(true)
                .build()
        )
    }
}

class AutoCleanService : JobService() {
    private val scope = CoroutineScope(Dispatchers.IO)

    override fun onStartJob(params: JobParameters): Boolean {
        scope.launch {
            run()
            jobFinished(params, false)
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        scope.cancel()
        return true
    }

    private suspend fun run() {
        val storage = Storage(this)
        val history = History(this)
        history.add("Papelera, a los $TRASH_DAYS días", storage.trash.purge(System.currentTimeMillis()))
        val today = dayOf(System.currentTimeMillis())
        if (storage.hasUsageAccess() && !history.hasSizes(today)) history.saveSizes(storage.apps(), today)
        if (!AutoClean.isEnabled(this)) return
        if (!cleaningDue(System.currentTimeMillis(), CacheCleaner.lastRun(this), storage.space())) return
        Shell.await()
        val message = when {
            !storage.hasUsageAccess() -> "Falta el permiso de acceso de uso"
            Shell.state(this) != ShizukuState.LISTO ->
                "Activa Shizuku para que pueda borrar la caché"
            else -> try {
                "Caché borrada: " + Formatter.formatFileSize(this, CacheCleaner.clean(this).freed)
            } catch (e: Exception) {
                "No se pudo borrar la caché: ${e.message}"
            }
        }
        val channel = NotificationChannel(CHANNEL, "Limpieza automática", NotificationManager.IMPORTANCE_LOW)
        notify(this, 1, channel, message)
    }
}
