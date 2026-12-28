package app.limpio

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

fun LazyListScope.appsScreen(model: MainViewModel, days: Int, onDays: (Int) -> Unit) {
    if (model.analysis?.apps == null) {
        if (model.usageAccess) item { Text("Midiendo tus apps…") }
        return
    }
    val apps = visibleApps(model, days)
    item {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Headline("${count(apps.size, "app", "apps")}, ${size(apps.sumOf { it.total })}")
            Text("Sin abrir desde hace:")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(0 to "Todas", 30 to "30 días", 90 to "90 días", 180 to "180 días").forEach { (value, label) ->
                    FilterChip(selected = days == value, onClick = { onDays(value) }, label = { Text(label) })
                }
            }
            OutlinedTextField(
                value = model.appQuery,
                onValueChange = { model.appQuery = it },
                label = { Text("Buscar app") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            model.appsMessage?.let { Text(it) }
        }
    }
    item { ShizukuHelp(model.shizuku, "Con Shizuku se desinstalan todas de una vez. Sin él, Android pregunta una por una.") }
    if (apps.isEmpty()) return
    val selecting = model.selectedApps.isNotEmpty()
    if (!selecting) item { Hint("Mantén presionada una app para marcarla. Tócala para ver qué guarda.") }
    items(apps, key = { it.pkg }) { app ->
        val checked = app.pkg in model.selectedApps
        SelectRow(
            title = app.label,
            detail = "${size(app.total)} · último uso ${date(app.lastUsed)}",
            checked = checked,
            selecting = selecting,
            enabled = !model.working,
            picture = { AppIcon(app.pkg) },
            onOpen = { model.openApp(app.pkg) },
        ) { model.selectedApps = if (checked) model.selectedApps - app.pkg else model.selectedApps + app.pkg }
    }
}

/** Lo que deja ver la búsqueda y el filtro de días. */
private fun visibleApps(model: MainViewModel, days: Int) =
    unusedApps(model.analysis?.apps.orEmpty(), System.currentTimeMillis(), days)
        .filter { it.label.contains(model.appQuery.trim(), ignoreCase = true) }

fun LazyListScope.appDetailScreen(model: MainViewModel, pkg: String) {
    val app = model.analysis?.apps?.find { it.pkg == pkg }
    if (app == null) {
        item { Text(if (model.scanning) "Midiendo la app…" else "Esta app ya no está instalada.") }
        return
    }
    item { AppSummary(model, app) }
    item { ShizukuHelp(model.shizuku, "Con Shizuku se ven también los archivos que la app guarda en Android/data.") }
    item {
        ScanHeader(model, model.appFiles, model::scanApp, "Sus archivos más pesados. No se tocan sus chats, cuentas ni ajustes internos.")
    }
    groups(model, model.appFiles) { "${date(it.modified)} · ${it.path.substringAfter("/$pkg/").substringBeforeLast('/', "")}" }
}

@Composable
private fun AppSummary(model: MainViewModel, app: AppUsage) {
    val context = LocalContext.current
    val files = model.appFilesTotal
    val rows = buildList {
        add("Programa" to app.code)
        add("Datos" to app.data - app.cache)
        add("Caché" to app.cache)
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            AppIcon(app.pkg)
            Column {
                Headline(size(app.total))
                Text("Último uso ${date(app.lastUsed)}")
            }
        }
        rows.forEach { (label, bytes) ->
            Row {
                Text(label, Modifier.weight(1f))
                Text(size(bytes))
            }
        }
        // Mientras se mide de nuevo, el total de la app aún incluye lo recién borrado.
        if (files != null && !model.scanning) {
            HorizontalDivider()
            Text(
                "Limpio puede ver ${files.count} archivos, ${size(files.bytes)}. Los otros " +
                    "${size((app.data - files.bytes).coerceAtLeast(0))} de datos son internos: solo se borran desde la propia app."
            )
            if (files.count > files.biggest.size) Hint(
                "Son muchos: abajo salen los ${files.biggest.size} más pesados, de todos los tipos. Después de borrar, busca de nuevo para ver los demás."
            )
        }
        Row {
            context.packageManager.getLaunchIntentForPackage(app.pkg)?.let { open ->
                TextButton(onClick = { context.startActivity(open) }) { Text("Abrir la app") }
            }
            TextButton(onClick = {
                context.startActivity(
                    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", app.pkg, null))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            }) { Text("Ajustes de Android") }
        }
    }
}

@Composable
fun AppsBar(model: MainViewModel, days: Int) {
    val next = model.uninstallQueue.firstOrNull()
    val dialog = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        model.uninstallQueue.firstOrNull()?.let(model::onUninstallClosed)
    }
    LaunchedEffect(next) {
        if (next != null) {
            dialog.launch(
                Intent(Intent.ACTION_DELETE, Uri.fromParts("package", next, null))
                    .putExtra(Intent.EXTRA_RETURN_RESULT, true)
            )
        }
    }

    val chosen = model.analysis?.apps.orEmpty().filter { it.pkg in model.selectedApps }
    if (chosen.isEmpty()) return
    var asking by remember { mutableStateOf(false) }
    val bytes = size(chosen.sumOf { it.total })
    val visible = visibleApps(model, days).map { it.pkg }
    SelectionBar(
        "${count(chosen.size, "app", "apps")}, $bytes", !model.working, { model.selectedApps = emptySet() },
        onAll = if (model.selectedApps.containsAll(visible)) null else ({ model.selectedApps += visible }),
    ) {
        Button(onClick = { asking = true }, enabled = !model.working, modifier = Modifier.fillMaxWidth()) { Text("Desinstalar") }
    }
    if (asking) {
        AlertDialog(
            onDismissRequest = { asking = false },
            title = { Text("¿Desinstalar ${count(chosen.size, "app", "apps")} ($bytes)?") },
            text = {
                Column(
                    Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        "Se borran con todos sus datos y no pasan por la papelera. Si alguna guarda códigos de acceso, " +
                            "dinero, chats o partidas, haz una copia antes."
                    )
                    Text(chosen.joinToString("\n") { "• ${it.label}" })
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    asking = false
                    model.uninstallSelected()
                }) { Text("Desinstalar") }
            },
            dismissButton = { TextButton(onClick = { asking = false }) { Text("Cancelar") } },
        )
    }
}
