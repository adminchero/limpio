package app.limpio

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.Sensor
import android.hardware.SensorManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.hardware.display.DisplayManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import android.text.format.Formatter
import android.view.Display
import androidx.annotation.DrawableRes
import java.io.File
import java.time.LocalDate
import java.time.format.DateTimeParseException
import java.time.temporal.ChronoUnit
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.math.roundToInt

/** [note] explica en palabras sencillas qué significan los datos. */
data class InfoSection(
    val title: String,
    @param:DrawableRes val icon: Int,
    val rows: List<Pair<String, String>>,
    val note: String = "",
)

/** [patch] viene como 2023-12-01. Devuelve null si el fabricante usa otro formato. */
fun monthsSince(patch: String, today: LocalDate): Int? = try {
    ChronoUnit.MONTHS.between(LocalDate.parse(patch), today).toInt()
} catch (_: DateTimeParseException) {
    null
}

private val SENSOR_NAMES = mapOf(
    "AP" to "Procesador", "BAT" to "Batería", "BATTERY" to "Batería", "SKIN" to "Superficie",
    "CP" to "Módem", "PA" to "Antena", "USB" to "Conector USB", "WIFI" to "Wi-Fi",
)

/** Lee la salida de "dumpsys thermalservice": prefiere los valores actuales a los guardados. */
fun parseThermal(dump: String): List<Pair<String, Float>> {
    val current = dump.substringAfter("Current temperatures from HAL", dump).substringBefore("Current cooling")
    return Regex("mValue=(-?[0-9.]+), mType=-?\\d+, mName=([^,]+)").findAll(current)
        .map { (SENSOR_NAMES[it.groupValues[2]] ?: it.groupValues[2]) to it.groupValues[1].toFloat() }
        .filter { it.second > 0 }
        .distinctBy { it.first }
        .toList()
}

fun celsius(value: Float) = String.format(Locale("es"), "%.1f °C", value)

class DeviceInfo(private val context: Context) {

    /** Lo que cambia mientras se mira la pantalla. */
    fun live(): List<InfoSection> = listOf(battery(), heat(), memory(), processor(), network())

    /** Lo que no cambia. */
    fun fixed(): List<InfoSection> = listOf(system(), screen(), cameras(), sensors())

    private fun battery(): InfoSection {
        val battery = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val manager = context.getSystemService(BatteryManager::class.java)
        fun extra(name: String) = battery?.getIntExtra(name, -1) ?: -1
        val level = manager.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
        val volts = extra(BatteryManager.EXTRA_VOLTAGE) / 1000f
        // Android pide microamperios, pero algunos Samsung devuelven miliamperios.
        val raw = manager.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW)
        val milliamps = if (raw == Int.MIN_VALUE) 0 else if (abs(raw) > 10_000) raw / 1000 else raw
        val charge = manager.getIntProperty(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER)
        val capacity = if (level > 0 && charge > 0) (charge / 10.0 / level).roundToInt() else 0
        val degrees = extra(BatteryManager.EXTRA_TEMPERATURE) / 10f
        val untilFull = manager.computeChargeTimeRemaining()
        return InfoSection("Batería", R.drawable.ic_battery, buildList {
            add("Nivel" to "$level %")
            add("Estado" to when (extra(BatteryManager.EXTRA_STATUS)) {
                BatteryManager.BATTERY_STATUS_CHARGING -> "Cargando"
                BatteryManager.BATTERY_STATUS_FULL -> "Carga completa"
                BatteryManager.BATTERY_STATUS_DISCHARGING -> "En uso"
                BatteryManager.BATTERY_STATUS_NOT_CHARGING -> "Conectada, sin cargar"
                else -> "Desconocido"
            })
            add("Fuente" to when (extra(BatteryManager.EXTRA_PLUGGED)) {
                BatteryManager.BATTERY_PLUGGED_AC -> "Cargador"
                BatteryManager.BATTERY_PLUGGED_USB -> "USB"
                BatteryManager.BATTERY_PLUGGED_WIRELESS -> "Inalámbrica"
                else -> "Batería"
            })
            add("Salud" to when (extra(BatteryManager.EXTRA_HEALTH)) {
                BatteryManager.BATTERY_HEALTH_GOOD -> "Buena"
                BatteryManager.BATTERY_HEALTH_OVERHEAT -> "Sobrecalentada"
                BatteryManager.BATTERY_HEALTH_DEAD -> "Agotada"
                BatteryManager.BATTERY_HEALTH_OVER_VOLTAGE -> "Exceso de voltaje"
                BatteryManager.BATTERY_HEALTH_COLD -> "Fría"
                BatteryManager.BATTERY_HEALTH_UNSPECIFIED_FAILURE -> "Con fallo"
                else -> "Desconocida"
            })
            add("Temperatura" to celsius(degrees))
            add("Voltaje" to String.format(Locale("es"), "%.2f V", volts))
            if (milliamps != 0) {
                add("Corriente" to "$milliamps mA")
                add("Potencia" to String.format(Locale("es"), "%.1f W", abs(milliamps) * volts / 1000))
            }
            if (capacity in 500..20_000) add("Capacidad estimada" to "$capacity mAh")
            if (Build.VERSION.SDK_INT >= 34) {
                val cycles = extra(BatteryManager.EXTRA_CYCLE_COUNT)
                if (cycles > 0) add("Ciclos de carga" to "$cycles")
            }
            if (untilFull > 0) add("Tiempo para completar" to duration(untilFull))
            battery?.getStringExtra(BatteryManager.EXTRA_TECHNOLOGY)?.let { add("Tecnología" to it) }
        }, when {
            degrees >= HOT_BATTERY -> "Está muy caliente. Desconéctala y deja descansar el celular: el calor la desgasta."
            degrees >= WARM_BATTERY -> "Está algo caliente. Es común al cargar o jugar, pero evita que siga subiendo."
            else -> "La temperatura es normal."
        } + if (capacity in 500..20_000) " La capacidad es un cálculo aproximado y cambia según la carga." else "")
    }

    private fun heat(): InfoSection {
        val status = context.getSystemService(PowerManager::class.java).currentThermalStatus
        return InfoSection("Calor", R.drawable.ic_heat, listOf(
            "Estado" to when (status) {
                PowerManager.THERMAL_STATUS_NONE -> "Normal"
                PowerManager.THERMAL_STATUS_LIGHT -> "Tibio"
                PowerManager.THERMAL_STATUS_MODERATE -> "Caliente: Android pausa tareas"
                PowerManager.THERMAL_STATUS_SEVERE -> "Muy caliente: baja el rendimiento"
                else -> "Crítico: déjalo enfriar"
            },
        ), "Para protegerse, Android baja la velocidad y pausa tareas cuando se calienta. El procesador suele estar más caliente que la batería.")
    }

    private fun memory(): InfoSection {
        val info = ActivityManager.MemoryInfo()
        context.getSystemService(ActivityManager::class.java).getMemoryInfo(info)
        return InfoSection("Memoria RAM", R.drawable.ic_memory, listOf(
            "Total" to size(info.totalMem),
            "En uso" to "${size(info.totalMem - info.availMem)} (${100 - info.availMem * 100 / info.totalMem} %)",
            "Disponible" to size(info.availMem),
            "Estado" to if (info.lowMemory) "Queda poca" else "Suficiente",
        ), "Es normal que esté bastante llena: Android la aprovecha para abrir antes tus apps. Cerrarlas a cada rato no ayuda.")
    }

    private fun processor(): InfoSection {
        val cores = Runtime.getRuntime().availableProcessors()
        fun mhz(core: Int, file: String) = try {
            File("/sys/devices/system/cpu/cpu$core/cpufreq/$file").readText().trim().toInt() / 1000
        } catch (_: Exception) {
            null // Algunos fabricantes no dejan leerlo.
        }
        val now = (0 until cores).mapNotNull { mhz(it, "scaling_cur_freq") }
        val max = (0 until cores).mapNotNull { mhz(it, "cpuinfo_max_freq") }
        return InfoSection("Procesador", R.drawable.ic_chip, buildList {
            if (Build.VERSION.SDK_INT >= 31) add("Modelo" to "${Build.SOC_MANUFACTURER} ${Build.SOC_MODEL}")
            add("Núcleos" to "$cores")
            if (max.isNotEmpty()) {
                add("Velocidad máxima" to max.groupingBy { it }.eachCount().toSortedMap(reverseOrder())
                    .map { (mhz, count) -> "$count a $mhz MHz" }.joinToString("\n"))
            }
            if (now.isNotEmpty()) add("Velocidad ahora" to "${now.min()} a ${now.max()} MHz")
            add("Arquitectura" to Build.SUPPORTED_ABIS.first())
        }, "La velocidad sube cuando hace falta y baja para ahorrar batería.")
    }

    private fun network(): InfoSection {
        val manager = context.getSystemService(ConnectivityManager::class.java)
        val network = manager.getNetworkCapabilities(manager.activeNetwork)
            ?: return InfoSection("Red", R.drawable.ic_wifi, listOf("Conexión" to "Sin conexión"))
        return InfoSection("Red", R.drawable.ic_wifi, listOf(
            "Conexión" to when {
                network.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"
                network.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "Datos móviles"
                else -> "Otra"
            },
            "VPN" to if (network.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) "Activa" else "No",
            "Bajada estimada" to "${network.linkDownstreamBandwidthKbps / 1000} Mbps",
            "Subida estimada" to "${network.linkUpstreamBandwidthKbps / 1000} Mbps",
        ), "Es una estimación de Android, no una prueba de velocidad.")
    }

    private fun system() = InfoSection("Equipo y sistema", R.drawable.ic_phone, listOf(
        "Marca" to Build.MANUFACTURER.replaceFirstChar { it.uppercase() },
        "Modelo" to Build.MODEL,
        "Android" to "${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})",
        "Parche de seguridad" to Build.VERSION.SECURITY_PATCH,
        "Compilación" to Build.DISPLAY,
        "Núcleo Linux" to System.getProperty("os.version").orEmpty(),
        "Encendido desde hace" to duration(SystemClock.elapsedRealtime()),
    ), monthsSince(Build.VERSION.SECURITY_PATCH, LocalDate.now()).let { months ->
        if (months != null && months >= 12) "Lleva ${count(months / 12, "año", "años")} o más sin parches de seguridad. Busca " +
            "actualizaciones en Ajustes y, si no hay, evita instalar apps fuera de Google Play."
        else ""
    })

    private fun screen(): InfoSection {
        val display = context.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY)
        val mode = display.mode
        return InfoSection("Pantalla", R.drawable.ic_screen, listOf(
            "Resolución" to "${mode.physicalWidth} × ${mode.physicalHeight}",
            "Frecuencia" to "${display.supportedModes.maxOf { it.refreshRate }.roundToInt()} Hz máx.",
            "Densidad" to "${context.resources.configuration.densityDpi} ppp",
            "HDR" to if (display.isHdr) "Sí" else "No",
        ), "Más Hz hacen que el movimiento se vea más fluido.")
    }

    private fun cameras(): InfoSection {
        val manager = context.getSystemService(CameraManager::class.java)
        return InfoSection("Cámaras", R.drawable.ic_camera, manager.cameraIdList.map { id ->
            val camera = manager.getCameraCharacteristics(id)
            val pixels = camera.get(CameraCharacteristics.SENSOR_INFO_PIXEL_ARRAY_SIZE)
            val name = when (camera.get(CameraCharacteristics.LENS_FACING)) {
                CameraCharacteristics.LENS_FACING_FRONT -> "Frontal"
                CameraCharacteristics.LENS_FACING_BACK -> "Trasera"
                else -> "Externa"
            }
            "$name $id" to if (pixels == null) "Sin datos" else
                String.format(Locale("es"), "%.1f MP", pixels.width.toLong() * pixels.height / 1_000_000.0)
        }, "Son los megapíxeles que Android informa a las apps. Pueden ser menos que los anunciados.")
    }

    private fun sensors(): InfoSection {
        val manager = context.getSystemService(SensorManager::class.java)
        fun has(type: Int) = if (manager.getDefaultSensor(type) != null) "Sí" else "No"
        return InfoSection("Sensores", R.drawable.ic_compass, listOf(
            "Acelerómetro" to has(Sensor.TYPE_ACCELEROMETER),
            "Giroscopio" to has(Sensor.TYPE_GYROSCOPE),
            "Brújula" to has(Sensor.TYPE_MAGNETIC_FIELD),
            "Luz" to has(Sensor.TYPE_LIGHT),
            "Proximidad" to has(Sensor.TYPE_PROXIMITY),
            "Barómetro" to has(Sensor.TYPE_PRESSURE),
            "Contador de pasos" to has(Sensor.TYPE_STEP_COUNTER),
        ))
    }

    private fun size(bytes: Long) = Formatter.formatShortFileSize(context, bytes)

    private fun duration(millis: Long): String {
        val minutes = TimeUnit.MILLISECONDS.toMinutes(millis)
        val days = minutes / 1440
        return (if (days > 0) "$days d " else "") + "${minutes / 60 % 24} h ${minutes % 60} min"
    }
}
