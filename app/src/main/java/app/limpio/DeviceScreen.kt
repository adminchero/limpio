package app.limpio

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** Se actualiza cada 5 segundos mientras está a la vista. */
@Composable
fun DeviceScreen(shizuku: ShizukuState) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val info = remember { DeviceInfo(context.applicationContext) }
    var fixed by remember { mutableStateOf(emptyList<InfoSection>()) }
    var live by remember { mutableStateOf(emptyList<InfoSection>()) }
    var heat by remember { mutableStateOf(emptyList<Pair<String, Float>>()) }

    LaunchedEffect(Unit) {
        owner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                withContext(Dispatchers.IO) {
                    live = info.live()
                    if (fixed.isEmpty()) fixed = info.fixed()
                }
                delay(5_000)
            }
        }
    }
    // Los sensores internos solo se pueden leer con Shizuku y cuestan más: se miden al entrar.
    LaunchedEffect(shizuku) {
        if (shizuku == ShizukuState.LISTO) {
            heat = try {
                parseThermal(Shell.use(context) { it.thermal() })
            } catch (_: Exception) {
                emptyList()
            }
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        live.forEach { section ->
            val sensors = if (section.title == "Calor") heat.map { (name, value) -> name to celsius(value) } else emptyList()
            InfoCard(section.copy(rows = section.rows + sensors))
        }
        fixed.forEach { InfoCard(it) }
    }
}

@Composable
private fun InfoCard(section: InfoSection) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Icon(painterResource(section.icon), contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Text(section.title, style = MaterialTheme.typography.titleLarge)
            }
            if (section.note.isNotEmpty()) {
                Text(section.note, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            section.rows.forEach { (label, value) ->
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(label, Modifier.weight(1f))
                    Text(value, Modifier.weight(1f), textAlign = TextAlign.End)
                }
            }
        }
    }
}
