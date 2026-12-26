package app.limpio

import android.os.SystemClock
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay

/** [fraction] va de 0 a 1, o es null si no se sabe cuánto falta. [startedAt] usa el reloj de [SystemClock.elapsedRealtime]. */
data class Progress(
    val label: String,
    val fraction: Float? = null,
    val canStop: Boolean = false,
    val startedAt: Long = SystemClock.elapsedRealtime(),
)

/** Calcula lo que falta suponiendo que el resto va al mismo ritmo. */
fun remainingText(elapsedMs: Long, fraction: Float?): String {
    val elapsed = elapsedMs / 1000
    if (fraction == null) return "Lleva $elapsed s"
    if (fraction < 0.03f || elapsed < 2) return "Calculando cuánto falta…"
    val left = (elapsedMs / 1000.0 * (1 - fraction) / fraction).toLong()
    return when {
        left < 3 -> "Ya casi termina"
        left < 60 -> "Faltan unos $left s"
        else -> "Faltan unos ${(left + 30) / 60} min"
    }
}

/** Aplica [action] a cuatro elementos a la vez y conserva el orden. [onDone] se llama desde varios hilos. */
suspend fun <T, R> List<T>.parallel(onDone: () -> Unit = {}, action: (T) -> R): List<R> = coroutineScope {
    val four = Dispatchers.IO.limitedParallelism(4)
    map { async(four) { action(it).also { onDone() } } }.awaitAll()
}

/** No aparece en lo que tarda menos de medio segundo, para que no parpadee. */
@Composable
fun WaitBar(progress: Progress, onStop: () -> Unit) {
    // Con la pantalla apagada, Android puede congelar la app a mitad del trabajo.
    val view = LocalView.current
    DisposableEffect(view) {
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = false }
    }
    var elapsed by remember(progress.startedAt) { mutableLongStateOf(0) }
    LaunchedEffect(progress.startedAt) {
        while (true) {
            delay(500)
            elapsed = SystemClock.elapsedRealtime() - progress.startedAt
        }
    }
    if (elapsed == 0L) return
    val fraction = progress.fraction
    Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(progress.label, Modifier.weight(1f))
            if (fraction != null) Text("${(fraction * 100).toInt()} %", style = MaterialTheme.typography.titleLarge)
        }
        val bar = Modifier.fillMaxWidth().height(8.dp)
        if (fraction != null) LinearProgressIndicator(progress = { fraction }, modifier = bar) else LinearProgressIndicator(bar)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                remainingText(elapsed, fraction),
                Modifier.weight(1f),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (progress.canStop) TextButton(onClick = onStop) { Text("Cancelar") }
        }
    }
}
