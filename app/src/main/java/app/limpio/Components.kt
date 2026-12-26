package app.limpio

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.media.ThumbnailUtils
import android.text.format.Formatter
import android.util.LruCache
import android.util.Size
import android.webkit.MimeTypeMap
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TriStateCheckbox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.core.graphics.drawable.toBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Locale

@Composable
fun size(bytes: Long): String = Formatter.formatFileSize(LocalContext.current, bytes)

fun count(n: Int, one: String, many: String) = "$n ${if (n == 1) one else many}"

fun date(millis: Long): String = SimpleDateFormat("d MMM yyyy", Locale("es")).format(millis)

fun shortPath(path: String) = path.removePrefix("/storage/emulated/0/")

@Composable
fun Headline(text: String) = Text(text, style = MaterialTheme.typography.headlineMedium)

@Composable
fun SectionTitle(text: String) =
    Text(text, Modifier.padding(top = 16.dp), style = MaterialTheme.typography.titleLarge)

@Composable
fun ActionCard(text: String, action: String, onClick: () -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) {
            Text(text)
            TextButton(onClick = onClick) { Text(action) }
        }
    }
}

/** Hasta 48 MB de miniaturas en memoria. */
private val pictures = object : LruCache<String, Bitmap>(48 * 1024 * 1024) {
    override fun sizeOf(key: String, value: Bitmap) = value.byteCount
}

@Composable
private fun Picture(key: String, modifier: Modifier = Modifier.size(40.dp), load: () -> Bitmap) {
    val bitmap by produceState(pictures.get(key), key) {
        if (value == null) {
            value = withContext(Dispatchers.IO) {
                try {
                    load().also { pictures.put(key, it) }
                } catch (_: Exception) {
                    null // Archivo dañado o app recién desinstalada: se queda el hueco.
                }
            }
        }
    }
    Box(modifier) {
        bitmap?.let {
            Image(
                it.asImageBitmap(),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.matchParentSize().clip(RoundedCornerShape(8.dp)),
            )
        }
    }
}

@Composable
fun AppIcon(pkg: String) {
    val pm = LocalContext.current.packageManager
    Picture("app:$pkg") { pm.getApplicationIcon(pkg).toBitmap(96, 96) }
}

/** Vista previa de fotos y videos; no dibuja nada para otros archivos. */
@Composable
fun FilePreview(path: String) {
    val size = Size(120, 120)
    when (Kind.of(path)) {
        Kind.FOTOS -> Picture(path) { ThumbnailUtils.createImageThumbnail(File(path), size, null) }
        Kind.VIDEOS -> Picture(path) { ThumbnailUtils.createVideoThumbnail(File(path), size, null) }
        else -> Unit
    }
}

@Composable
fun LargePreview(path: String, modifier: Modifier) =
    Picture("grande:$path", modifier) { ThumbnailUtils.createImageThumbnail(File(path), Size(300, 300), null) }

/** Abre el archivo con la app que elija Android y le da permiso para leer solo ese. */
fun openFile(context: Context, path: String) {
    val uri = FileProvider.getUriForFile(context, context.packageName + ".archivos", File(path))
    val type = MimeTypeMap.getSingleton().getMimeTypeFromExtension(File(path).extension.lowercase()) ?: "*/*"
    try {
        context.startActivity(
            Intent(Intent.ACTION_VIEW).setDataAndType(uri, type).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        )
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(context, "No hay ninguna app para abrir este archivo", Toast.LENGTH_SHORT).show()
    }
}

/** No aparece en instaladores, porque abrirlos los instala, ni en lo que Limpio solo ve con Shizuku. */
@Composable
fun OpenButton(path: String) {
    val context = LocalContext.current
    if (isAppDataFile(path) || File(path).extension.lowercase() in APK_EXTENSIONS) return
    TextButton(onClick = { openFile(context, path) }) { Text("Abrir") }
}

fun toggleState(selected: Int, total: Int) = when (selected) {
    0 -> ToggleableState.Off
    total -> ToggleableState.On
    else -> ToggleableState.Indeterminate
}

/** Casilla para marcar o desmarcar todo. */
@Composable
fun SelectAllRow(text: String, state: ToggleableState, enabled: Boolean, onChange: (Boolean) -> Unit) {
    val toggle = { onChange(state != ToggleableState.On) }
    Row(
        Modifier.fillMaxWidth().clickable(enabled = enabled, onClick = toggle),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TriStateCheckbox(state, onClick = toggle, enabled = enabled)
        Text(text, style = MaterialTheme.typography.titleMedium)
    }
}

@Composable
fun CheckRow(
    title: String,
    detail: String,
    checked: Boolean,
    enabled: Boolean,
    picture: @Composable () -> Unit = {},
    trailing: @Composable () -> Unit = {},
    onToggle: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().clickable(enabled = enabled, onClick = onToggle).padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Checkbox(checked, onCheckedChange = null, enabled = enabled, modifier = Modifier.padding(start = 12.dp))
        picture()
        Column(Modifier.weight(1f)) {
            Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(detail, style = MaterialTheme.typography.bodySmall)
        }
        trailing()
    }
}

/** Barra inferior que aparece solo cuando hay algo marcado. */
@Composable
fun SelectionBar(text: String, enabled: Boolean, onClear: () -> Unit, actions: @Composable () -> Unit) {
    Surface(tonalElevation = 3.dp) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 16.dp, vertical = 8.dp)) {
            Text(text)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                actions()
                TextButton(onClick = onClear, enabled = enabled) { Text("Quitar marcas") }
            }
        }
    }
}

/**
 * Botón de borrar con su confirmación. [note] avisa de lo particular de cada sección y
 * [onlyDirect] indica que nada de lo marcado puede ir a la papelera.
 */
@Composable
fun DeleteButton(
    count: Int,
    bytes: Long,
    enabled: Boolean,
    note: String,
    onlyDirect: Boolean = false,
    onDelete: (permanent: Boolean) -> Unit,
) {
    var asking by remember { mutableStateOf(false) }
    var permanent by remember { mutableStateOf(false) }
    Button(
        onClick = {
            permanent = onlyDirect
            asking = true
        },
        enabled = enabled,
    ) { Text("Borrar") }
    if (asking) {
        AlertDialog(
            onDismissRequest = { asking = false },
            title = { Text("¿Borrar ${count(count, "elemento", "elementos")} (${size(bytes)})?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        if (permanent) "Se borrarán del todo y no se podrán recuperar."
                        else "Lo marcado irá a la papelera $TRASH_DAYS días. El espacio se libera cuando la vacíes o al terminar ese plazo."
                    )
                    if (note.isNotEmpty()) Text(note)
                    if (!onlyDirect) {
                        CheckRow("Borrar del todo", "Libera el espacio ahora", permanent, enabled = true) {
                            permanent = !permanent
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    asking = false
                    onDelete(permanent)
                }) { Text("Borrar") }
            },
            dismissButton = { TextButton(onClick = { asking = false }) { Text("Cancelar") } },
        )
    }
}
