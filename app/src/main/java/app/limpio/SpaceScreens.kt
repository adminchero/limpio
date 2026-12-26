package app.limpio

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.os.storage.StorageManager
import android.text.format.Formatter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import rikka.shizuku.Shizuku
import java.io.File
import java.text.SimpleDateFormat
import java.util.Locale

fun LazyListScope.homeScreen(model: MainViewModel, onBigFiles: () -> Unit, onTip: (Tip) -> Unit) {
    model.release?.let { item { ReleaseCard(model, it) } }
    item { SpaceSummary(model) }
    item { Recommendations(model, onTip) }
    if (model.analysis != null) item { Composition(model) }
    model.analysis?.apps?.let { apps ->
        item { SectionTitle("Apps que más ocupan") }
        items(apps.take(10), key = { "app:" + it.pkg }) { AppRow(it, it.total) { model.openApp(it.pkg) } }
    }
    model.analysis?.files?.let { files ->
        item { SectionTitle("Archivos más grandes") }
        item { OutlinedButton(onClick = onBigFiles) { Text("Elegir y borrar") } }
        items(files.biggest.take(10), key = { "file:" + it.path }) { BigFileRow(it) }
    }
}

fun LazyListScope.cacheScreen(model: MainViewModel) {
    item { CacheCard(model) }
    model.analysis?.apps?.let { apps ->
        item { SectionTitle("Caché por app") }
        val withCache = apps.filter { it.cache > 0 }.sortedByDescending { it.cache }
        items(withCache, key = { "cache:" + it.pkg }) { AppRow(it, it.cache) { model.openApp(it.pkg) } }
    }
}

private class Slice(val label: String, val bytes: Long, val color: Color)

private fun slices(analysis: Analysis): List<Slice> {
    val space = analysis.space
    val apps = analysis.apps?.sumOf { it.total } ?: 0
    val byKind = analysis.files?.byKind.orEmpty()
    val rest = (space.total - space.free - apps - byKind.values.sum() - analysis.trash).coerceAtLeast(0)
    val complete = analysis.apps != null && analysis.files != null
    return listOf(
        Slice("Apps y sus datos", apps, Color(0xFF3B82C4)),
        Slice(Kind.FOTOS.label, byKind[Kind.FOTOS] ?: 0, Color(0xFFE08A2E)),
        Slice(Kind.VIDEOS.label, byKind[Kind.VIDEOS] ?: 0, Color(0xFFC94F6D)),
        Slice(Kind.AUDIO.label, byKind[Kind.AUDIO] ?: 0, Color(0xFF8465C9)),
        Slice(Kind.DOCUMENTOS.label, byKind[Kind.DOCUMENTOS] ?: 0, Color(0xFF2F9E83)),
        Slice(Kind.OTROS.label, byKind[Kind.OTROS] ?: 0, Color(0xFFB59A2B)),
        Slice("Papelera", analysis.trash, Color(0xFF9A6B4F)),
        Slice(if (complete) "Sistema y resto" else "Sin analizar", rest, Color(0xFF8A8F98)),
    ).filter { it.bytes > 0 }
}

@Composable
private fun SpaceSummary(model: MainViewModel) {
    val space = model.analysis?.space
    if (space == null) {
        if (model.scanning) Text("Midiendo tu celular…")
        return
    }
    val percent = space.free * 100 / space.total
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Headline("${size(space.free)} libres")
        Text("${size(space.total - space.free)} usados de ${size(space.total)}")
        val (icon, text) = when {
            percent < LOW_SPACE_PERCENT -> R.drawable.ic_warning to "Queda muy poco espacio ($percent %). Libera algo pronto para que no falle."
            percent < 10 -> R.drawable.ic_info to "Queda poco espacio ($percent %). Conviene tener al menos un 10 % libre."
            else -> R.drawable.ic_check to "Tienes buen espacio libre ($percent %)."
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val tint = if (percent < LOW_SPACE_PERCENT) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
            Icon(painterResource(icon), contentDescription = null, tint = tint)
            Text(text)
        }
    }
}

/** Necesita la medida de las apps; la de archivos puede agregar una más después. */
@Composable
private fun Recommendations(model: MainViewModel, onTip: (Tip) -> Unit) {
    val analysis = model.analysis ?: return
    if (analysis.apps == null) return
    val context = LocalContext.current
    val tips = tips(
        analysis, model.degrees, model.overheated, model.shizuku == ShizukuState.LISTO, model.auto, System.currentTimeMillis(),
    ) { Formatter.formatFileSize(context, it) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionTitle("Recomendaciones")
        if (tips.isEmpty()) Text("Todo en orden. No hay nada urgente que limpiar.") else TipList(tips, onTip)
    }
}

@Composable
private fun Composition(model: MainViewModel) {
    val analysis = model.analysis ?: return
    val space = analysis.space
    val slices = slices(analysis)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionTitle("En qué se usa tu espacio")
        Row(
            Modifier
                .fillMaxWidth()
                .height(20.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant)
        ) {
            slices.forEach {
                Box(Modifier.weight(it.bytes.toFloat()).fillMaxHeight().background(it.color))
            }
            if (space.free > 0) Spacer(Modifier.weight(space.free.toFloat()))
        }
        slices.forEach {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(12.dp).background(it.color, CircleShape))
                Text(it.label, Modifier.padding(start = 8.dp).weight(1f))
                Text(size(it.bytes))
            }
        }
        OutlinedButton(onClick = model::analyze, enabled = !model.scanning) { Text("Analizar de nuevo") }
    }
}

@Composable
private fun CacheCard(model: MainViewModel) {
    val context = LocalContext.current
    val apps = model.analysis?.apps
    val clearDialog = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        model.analyze()
    }
    val askNotifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (apps != null) Headline("${size(apps.sumOf { it.cache })} de caché")
        val lastRun = CacheCleaner.lastRun(context)
        if (lastRun > 0) {
            Text(
                "Última limpieza: ${SimpleDateFormat("d MMM, HH:mm", Locale("es")).format(lastRun)}, " +
                    "${size(CacheCleaner.lastFreed(context))} liberados"
            )
        }
        Button(
            onClick = model::cleanCache,
            enabled = model.shizuku == ShizukuState.LISTO && apps != null && !model.working,
            modifier = Modifier.fillMaxWidth(),
        ) { Text(if (model.cleanProgress != null) "Borrando…" else "Borrar toda la caché") }
        model.cleanProgress?.let { CleanProgressBar(it) }
        model.cacheMessage?.let { Text(it, style = MaterialTheme.typography.titleMedium) }

        ShizukuHelp(model.shizuku, "Para borrar la caché de todas las apps hace falta Shizuku, una app gratuita.")

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(Modifier.weight(1f)) {
                Text("Limpieza automática", style = MaterialTheme.typography.titleMedium)
                Text("Cada semana, o cada día si queda menos del 10 % libre. Shizuku debe estar activo.")
            }
            Switch(checked = model.auto, onCheckedChange = {
                model.enableAuto(it)
                if (it && Build.VERSION.SDK_INT >= 33) {
                    askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
            })
        }

        if (model.shizuku != ShizukuState.LISTO && model.fileAccess) {
            OutlinedButton(onClick = { clearDialog.launch(Intent(StorageManager.ACTION_CLEAR_APP_CACHE)) }) {
                Text("Borrar solo la caché externa, sin Shizuku")
            }
        }
    }
}

@Composable
private fun CleanProgressBar(progress: CleanProgress) {
    var seconds by remember { mutableLongStateOf(0) }
    LaunchedEffect(progress.startedAt) {
        while (true) {
            seconds = (SystemClock.elapsedRealtime() - progress.startedAt) / 1000
            delay(500)
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row {
            Text("${(progress.fraction * 100).toInt()} %", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
            Text("$seconds s", style = MaterialTheme.typography.titleLarge)
        }
        LinearProgressIndicator(progress = { progress.fraction }, modifier = Modifier.fillMaxWidth().height(8.dp))
        Text(progress.step.label)
    }
}

/** [purpose] explica para qué hace falta en esa pantalla. */
@Composable
fun ShizukuHelp(state: ShizukuState, purpose: String) {
    val context = LocalContext.current
    when (state) {
        ShizukuState.LISTO -> Unit
        ShizukuState.NO_INSTALADO -> ActionCard(purpose, "Descargar Shizuku") {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://shizuku.rikka.app/download/")))
        }
        ShizukuState.APAGADO ->
            ActionCard("$purpose Está apagado: ábrelo e inícialo con la depuración inalámbrica.", "Abrir Shizuku") {
                context.packageManager.getLaunchIntentForPackage(SHIZUKU_PACKAGE)?.let(context::startActivity)
            }
        ShizukuState.SIN_PERMISO ->
            ActionCard("Shizuku está activo, pero falta autorizar a Limpio.", "Autorizar") {
                Shizuku.requestPermission(0)
            }
    }
}

@Composable
fun AppRow(app: AppUsage, bytes: Long, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        AppIcon(app.pkg)
        Text(app.label, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(size(bytes))
    }
}

@Composable
private fun BigFileRow(file: BigFile) {
    val f = File(file.path)
    Row(
        Modifier.fillMaxWidth().padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        FilePreview(file.path)
        Column(Modifier.weight(1f)) {
            Text(f.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                shortPath(f.parent.orEmpty()),
                style = MaterialTheme.typography.bodySmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Text(size(file.size))
    }
}
