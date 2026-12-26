package app.limpio

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.SystemClock
import android.text.format.Formatter
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.util.concurrent.TimeUnit

const val HOT_BATTERY = 42f
const val LOW_SPACE_PERCENT = 5

enum class Alert { ESPACIO, CALOR, SHIZUKU }

/** [ended]: el problema se resolvió después del aviso. */
data class SentAlert(val time: Long, val ended: Boolean)

/** Avisa al empezar un problema y lo recuerda cada 3 días si sigue. Si va y viene, espera 3 horas. */
fun shouldSend(active: Boolean, sent: SentAlert?, now: Long): Boolean {
    if (!active) return false
    if (sent == null) return true
    return now - sent.time >= if (sent.ended) TimeUnit.HOURS.toMillis(3) else TimeUnit.DAYS.toMillis(3)
}

fun batteryDegrees(context: Context): Float {
    val battery = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
    return (battery?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0) / 10f
}

fun notify(context: Context, id: Int, channel: NotificationChannel, message: String) {
    val manager = context.getSystemService(NotificationManager::class.java)
    manager.createNotificationChannel(channel)
    val open = PendingIntent.getActivity(
        context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
    )
    manager.notify(
        id,
        NotificationCompat.Builder(context, channel.id)
            .setSmallIcon(R.drawable.ic_foreground)
            .setContentTitle("Limpio")
            .setContentText(message)
            .setStyle(NotificationCompat.BigTextStyle().bigText(message))
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
    )
}

object Alerts {
    private fun prefs(context: Context) = context.getSharedPreferences("avisos", Context.MODE_PRIVATE)

    fun isEnabled(context: Context) = prefs(context).getBoolean("activos", true)

    fun setEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean("activos", enabled).apply()
        schedule(context)
    }

    /**
     * Revisa cada media hora, solo si el celular ya está despierto. Es una alarma y no una tarea
     * porque Android pausa las tareas justamente cuando el celular se calienta.
     */
    fun schedule(context: Context) {
        val alarms = context.getSystemService(AlarmManager::class.java)
        val check = PendingIntent.getBroadcast(
            context, 0, Intent(context, AlertReceiver::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        if (!isEnabled(context)) return alarms.cancel(check)
        alarms.setInexactRepeating(
            AlarmManager.ELAPSED_REALTIME,
            SystemClock.elapsedRealtime() + AlarmManager.INTERVAL_FIFTEEN_MINUTES,
            AlarmManager.INTERVAL_HALF_HOUR,
            check,
        )
    }

    suspend fun check(context: Context) {
        val space = Storage(context).space()
        val degrees = batteryDegrees(context)
        val needsShizuku = AutoClean.isEnabled(context)
        if (needsShizuku) Shell.await()

        send(context, Alert.ESPACIO, space.free < space.total * LOW_SPACE_PERCENT / 100,
            "Queda poco espacio: ${Formatter.formatFileSize(context, space.free)} libres")
        send(context, Alert.CALOR, degrees >= HOT_BATTERY,
            "La batería está a ${celsius(degrees)}. Deja descansar el celular y desconéctalo si está cargando")
        send(context, Alert.SHIZUKU, needsShizuku && Shell.state(context) != ShizukuState.LISTO,
            "Shizuku está apagado: ábrelo e inícialo para que la limpieza automática funcione")
    }

    private fun send(context: Context, alert: Alert, active: Boolean, message: String) {
        val prefs = prefs(context)
        val time = prefs.getLong(alert.name, 0)
        val sent = if (time == 0L) null else SentAlert(time, prefs.getBoolean("${alert.name}_fin", false))
        val now = System.currentTimeMillis()
        if (!active) {
            prefs.edit().putBoolean("${alert.name}_fin", true).apply()
        } else if (shouldSend(true, sent, now)) {
            // Shizuku usa el número de la limpieza automática para no mostrar dos avisos de lo mismo.
            notify(context, if (alert == Alert.SHIZUKU) 1 else 10 + alert.ordinal, channel(), message)
            prefs.edit().putLong(alert.name, now).putBoolean("${alert.name}_fin", false).apply()
        }
    }

    private fun channel() = NotificationChannel("avisos", "Avisos", NotificationManager.IMPORTANCE_DEFAULT)
}

/** Recibe la alarma de cada media hora y el encendido del celular, que borra las alarmas. */
class AlertReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED) return Alerts.schedule(context)
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                Alerts.check(context.applicationContext)
            } finally {
                pending.finish()
            }
        }
    }
}
