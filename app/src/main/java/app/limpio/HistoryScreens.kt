package app.limpio

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

fun LazyListScope.historyScreen(model: MainViewModel) {
    item {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Headline("${size(model.history.sumOf { it.bytes })} liberados")
            Text("Lo que va a la papelera se suma cuando se borra del todo.")
            SectionTitle("Apps que más crecen")
            val growth = model.growth
            when {
                growth == null -> Text("Limpio guarda una medida al día. Vuelve mañana para ver la primera comparación.")
                growth.apps.isEmpty() -> Text("Ninguna creció en los últimos ${growth.days} días.")
                else -> Text("En los últimos ${growth.days} días:")
            }
        }
    }
    items(model.growth?.apps.orEmpty(), key = { "growth:" + it.first.pkg }) { (app, bytes) ->
        AppRow(app, bytes) { model.openApp(app.pkg) }
    }
    item { SectionTitle("Limpiezas") }
    if (model.history.isEmpty()) item { Text("Todavía no hay ninguna.") }
    items(model.history.take(100)) { event ->
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(event.what)
                Text(date(event.time), style = MaterialTheme.typography.bodySmall)
            }
            Text(size(event.bytes))
        }
    }
}

@Composable
fun AlertsScreen(model: MainViewModel) {
    val askNotifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Avisarme", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            Switch(checked = model.alerts, onCheckedChange = {
                model.enableAlerts(it)
                if (it && Build.VERSION.SDK_INT >= 33) askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
            })
        }
        Text("• Si queda menos del $LOW_SPACE_PERCENT % de espacio libre.")
        Text("• Si la batería llega a ${celsius(HOT_BATTERY)}.")
        Text("• Si Shizuku está apagado y tienes activada la limpieza automática. Pasa cada vez que reinicias el celular.")
        Text(
            "Limpio lo revisa más o menos cada media hora, sin despertar el celular.",
            style = MaterialTheme.typography.bodySmall,
        )
    }
}
