package app.limpio

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class CleanStep(val label: String, val start: Float, val end: Float) {
    MEDIR("Paso 1 de 3: midiendo la caché", 0f, 0.4f),
    BORRAR("Paso 2 de 3: borrando", 0.4f, 0.6f),
    COMPROBAR("Paso 3 de 3: comprobando el resultado", 0.6f, 1f);

    /** Avance total cuando este paso va por [done] (de 0 a 1). */
    fun total(done: Float) = start + (end - start) * done.coerceIn(0f, 1f)
}

/** [apps] son las medidas de después, para no tener que analizar otra vez. */
class CleanResult(val freed: Long, val apps: List<AppUsage>)

object CacheCleaner {
    private const val PREFS = "limpieza"

    /** Borra la caché de todas las apps y mide antes y después cuánto bajó. */
    suspend fun clean(
        context: Context,
        onProgress: (CleanStep, Float) -> Unit = { _, _ -> },
    ): CleanResult = withContext(Dispatchers.IO) {
        val storage = Storage(context)
        val before = storage.apps { onProgress(CleanStep.MEDIR, it) }.sumOf { it.cache }

        onProgress(CleanStep.BORRAR, 0f)
        val exitCode = coroutineScope {
            // Android no informa del avance: se deduce del espacio que se va liberando.
            val free = storage.space().free
            val watcher = launch {
                while (true) {
                    delay(300)
                    if (before > 0) onProgress(CleanStep.BORRAR, (storage.space().free - free).toFloat() / before)
                }
            }
            try {
                Shell.use(context) { it.trimCaches() }
            } finally {
                watcher.cancel()
            }
        }
        check(exitCode == 0) { "Android rechazó la limpieza (código $exitCode)" }

        val apps = storage.apps { onProgress(CleanStep.COMPROBAR, it) }
        val freed = (before - apps.sumOf { it.cache }).coerceAtLeast(0)
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putLong("fecha", System.currentTimeMillis())
            .putLong("liberado", freed)
            .apply()
        History(context).add("Caché", freed)
        CleanResult(freed, apps)
    }

    fun lastRun(context: Context): Long =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getLong("fecha", 0)

    fun lastFreed(context: Context): Long =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getLong("liberado", 0)
}
