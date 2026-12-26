package app.limpio

import android.content.Context
import java.io.File
import java.util.concurrent.TimeUnit

class HistoryEvent(val time: Long, val what: String, val bytes: Long)

/** Tamaño de cada app en un día, contado en días desde 1970. */
class SizeRecord(val day: Long, val pkg: String, val bytes: Long)

/** [days] es lo que ha pasado desde la medida con la que se compara. */
class Growth(val days: Long, val apps: List<Pair<AppUsage, Long>>)

private const val KEEP_DAYS = 30L

fun dayOf(millis: Long) = TimeUnit.MILLISECONDS.toDays(millis)

/** Compara con la medida guardada más antigua. Devuelve null si todavía no hay ninguna de otro día. */
fun growth(records: List<SizeRecord>, apps: List<AppUsage>, today: Long): Growth? {
    val first = records.minOfOrNull { it.day } ?: return null
    if (first >= today) return null
    val before = records.filter { it.day == first }.associate { it.pkg to it.bytes }
    val grown = apps.mapNotNull { app -> before[app.pkg]?.let { app to app.total - it } }
        .filter { it.second > 0 }.sortedByDescending { it.second }
    return Growth(today - first, grown.take(10))
}

/** Dos archivos de texto privados de Limpio: lo que se liberó y cuánto medía cada app cada día. */
class History(context: Context) {
    private val events = File(context.filesDir, "historial.tsv")
    private val sizes = File(context.filesDir, "tamanos.tsv")

    fun add(what: String, bytes: Long) {
        if (bytes > 0) events.appendText("${System.currentTimeMillis()}\t$what\t$bytes\n")
    }

    /** Del más reciente al más antiguo. */
    fun events(): List<HistoryEvent> = rows(events).map { HistoryEvent(it[0].toLong(), it[1], it[2].toLong()) }.asReversed()

    fun hasSizes(today: Long) = sizes().any { it.day == today }

    /** Guarda una medida por día y olvida las de hace más de un mes. */
    fun saveSizes(apps: List<AppUsage>, today: Long) {
        val old = sizes()
        if (old.any { it.day == today }) return
        val records = old.filter { it.day >= today - KEEP_DAYS } + apps.map { SizeRecord(today, it.pkg, it.total) }
        sizes.writeText(records.joinToString("") { "${it.day}\t${it.pkg}\t${it.bytes}\n" })
    }

    fun growth(apps: List<AppUsage>, today: Long) = growth(sizes(), apps, today)

    private fun sizes() = rows(sizes).map { SizeRecord(it[0].toLong(), it[1], it[2].toLong()) }

    // Se ignora una línea a medio escribir.
    private fun rows(file: File) =
        if (file.exists()) file.readLines().map { it.split('\t') }.filter { it.size == 3 } else emptyList()
}
