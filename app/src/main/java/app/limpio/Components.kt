package app.limpio

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.pdf.PdfRenderer
import android.media.MediaMetadataRetriever
import android.media.ThumbnailUtils
import android.os.ParcelFileDescriptor
import android.text.format.Formatter
import android.util.LruCache
import android.util.Size
import android.webkit.MimeTypeMap
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.core.graphics.createBitmap
import androidx.core.graphics.drawable.toBitmap
import java.io.File
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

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

/** De cuatro en cuatro, para que al desplazar rápido no se acumulen. */
private val loading = Dispatchers.IO.limitedParallelism(4)

/** [fallback] se ve si no hay imagen: archivo sin vista previa, dañado o app recién desinstalada. */
@Composable
private fun Picture(name: String, modifier: Modifier, shape: Shape, fallback: @Composable () -> Unit, scale: ContentScale = ContentScale.Crop, load: () -> Bitmap) {
    // Con key, un hueco que pasa a otro archivo nunca conserva la imagen del anterior.
    key(name) {
        var bitmap by remember { mutableStateOf(pictures.get(name)) }
        var failed by remember { mutableStateOf(false) }
        LaunchedEffect(Unit) {
            if (bitmap != null) return@LaunchedEffect
            bitmap = withContext(loading) {
                try {
                    load().also { pictures.put(name, it) }
                } catch (_: Exception) {
                    null
                }
            }
            failed = bitmap == null
        }
        Box(modifier.clip(shape)) {
            bitmap?.let {
                Image(
                    it.asImageBitmap(),
                    contentDescription = null,
                    contentScale = scale,
                    modifier = Modifier.matchParentSize(),
                )
            }
            if (failed) fallback()
        }
    }
}

/** El logo tal como lo dibuja Android, sin recortarlo. */
@Composable
fun AppIcon(pkg: String) {
    val pm = LocalContext.current.packageManager
    Picture("app:$pkg", Modifier.size(48.dp), RectangleShape, {}) { pm.getApplicationIcon(pkg).toBitmap(192, 192) }
}

private fun thumbnail(context: Context, path: String, pixels: Int): Bitmap {
    val file = File(path)
    val size = Size(pixels, pixels)
    val extension = file.extension.lowercase()
    return when (Kind.of(path)) {
        Kind.VIDEOS -> try {
            ThumbnailUtils.createVideoThumbnail(file, size, null)
        } catch (_: IOException) {
            // Falla con algunos videos; el primer cuadro casi siempre se puede leer.
            MediaMetadataRetriever().use {
                it.setDataSource(path)
                it.getScaledFrameAtTime(0, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, pixels, pixels)
            } ?: throw IOException("Sin imagen")
        }
        Kind.AUDIO -> ThumbnailUtils.createAudioThumbnail(file, size, null)
        Kind.DOCUMENTOS -> if (extension == "pdf") pdfPage(file, pixels) else throw IOException("Sin imagen")
        Kind.OTROS -> if (extension == "apk") apkIcon(context, path) else ThumbnailUtils.createImageThumbnail(file, size, null)
        Kind.FOTOS -> ThumbnailUtils.createImageThumbnail(file, size, null)
    }
}

private fun pdfPage(file: File, pixels: Int): Bitmap =
    ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { descriptor ->
        PdfRenderer(descriptor).use { pdf ->
            pdf.openPage(0).use { page ->
                val bitmap = createBitmap(pixels, (pixels * page.height / page.width).coerceIn(1, pixels * 3))
                bitmap.eraseColor(android.graphics.Color.WHITE)
                page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                bitmap
            }
        }
    }

private fun apkIcon(context: Context, path: String): Bitmap {
    val info = context.packageManager.getPackageArchiveInfo(path, 0)?.applicationInfo ?: throw IOException("Sin imagen")
    info.sourceDir = path
    info.publicSourceDir = path
    return info.loadIcon(context.packageManager).toBitmap(192, 192)
}

/** Vista previa de fotos, videos, PDF, carátulas e instaladores. Para lo demás, un icono con el tipo de archivo. */
@Composable
fun FilePreview(path: String, modifier: Modifier = Modifier.size(56.dp), pixels: Int = 180, scale: ContentScale = ContentScale.Crop) {
    val context = LocalContext.current
    val shape = RoundedCornerShape(12.dp)
    val colors = MaterialTheme.colorScheme
    Box(modifier.background(colors.surfaceVariant, shape), contentAlignment = Alignment.Center) {
        Picture("$pixels:$path", Modifier.matchParentSize(), shape, { FileIcon(path) }, scale) { thumbnail(context, path, pixels) }
        if (Kind.of(path) == Kind.VIDEOS) {
            Icon(
                painterResource(R.drawable.ic_play),
                contentDescription = "Video",
                tint = Color.White,
                modifier = Modifier.size(24.dp).background(Color.Black.copy(alpha = 0.5f), CircleShape).padding(5.dp),
            )
        }
    }
}

@Composable
private fun FileIcon(path: String) {
    val file = File(path)
    val folder = remember { file.isDirectory }
    val icon = when (Kind.of(path)) {
        Kind.FOTOS -> R.drawable.ic_photo
        Kind.VIDEOS -> return // Ya tiene encima el símbolo de video.
        Kind.AUDIO -> R.drawable.ic_music
        Kind.DOCUMENTOS -> R.drawable.ic_doc
        Kind.OTROS -> if (folder) R.drawable.ic_folder else R.drawable.ic_doc
    }
    val color = MaterialTheme.colorScheme.onSurfaceVariant
    Column(Modifier.fillMaxSize(), Arrangement.Center, Alignment.CenterHorizontally) {
        Icon(painterResource(icon), contentDescription = null, tint = color, modifier = Modifier.size(24.dp))
        if (!folder && file.extension.length in 1..4) {
            Text(file.extension.uppercase(), color = color, style = MaterialTheme.typography.labelSmall)
        }
    }
}

fun mimeType(path: String) =
    MimeTypeMap.getSingleton().getMimeTypeFromExtension(File(path).extension.lowercase()) ?: "*/*"

/** Abre el archivo con la app que elija Android, o la que elija el usuario si [choose], y le da permiso para leer solo ese. */
fun openFile(context: Context, path: String, choose: Boolean = false) {
    val uri = FileProvider.getUriForFile(context, context.packageName + ".archivos", File(path))
    val intent = Intent(Intent.ACTION_VIEW).setDataAndType(uri, mimeType(path)).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    try {
        context.startActivity(if (choose) Intent.createChooser(intent, null) else intent)
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(context, "No hay ninguna app para abrir este archivo", Toast.LENGTH_SHORT).show()
    }
}

/** Abre el archivo, salvo los instaladores, porque abrirlos los instala, y lo que Limpio solo ve con Shizuku. */
fun openOrExplain(context: Context, path: String) {
    val reason = when {
        isAppDataFile(path) || isLeftoverPath(path) -> "Android no deja abrir los archivos internos de las apps"
        File(path).extension.lowercase() in APK_EXTENSIONS -> "Es un instalador: abrirlo instalaría la app"
        File(path).isDirectory -> "Es una carpeta: ${shortPath(path)}"
        else -> return openFile(context, path)
    }
    Toast.makeText(context, reason, Toast.LENGTH_SHORT).show()
}

const val PRESS_HINT = "Mantén presionado un elemento para marcarlo. Tócalo para abrirlo."

/** Mantener presionado marca. Cuando ya hay algo marcado, basta con tocar. */
fun Modifier.pressToSelect(checked: Boolean, selecting: Boolean, enabled: Boolean, onOpen: () -> Unit, onToggle: () -> Unit) =
    semantics { selected = checked }.combinedClickable(
        enabled = enabled,
        onLongClickLabel = if (checked) "Quitar marca" else "Marcar",
        onLongClick = onToggle,
        onClick = if (selecting) onToggle else onOpen,
    )

@Composable
fun SelectedMark(modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    Icon(
        painterResource(R.drawable.ic_tick),
        contentDescription = null,
        tint = colors.onPrimary,
        modifier = modifier.size(24.dp).background(colors.primary, CircleShape).padding(4.dp),
    )
}

@Composable
fun SelectRow(
    title: String,
    detail: String,
    checked: Boolean,
    selecting: Boolean,
    enabled: Boolean,
    picture: @Composable () -> Unit,
    onOpen: () -> Unit,
    onToggle: () -> Unit,
) {
    val color by animateColorAsState(if (checked) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent)
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(color)
            .pressToSelect(checked, selecting, enabled, onOpen, onToggle).padding(8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Box {
            picture()
            if (checked) SelectedMark(Modifier.align(Alignment.BottomEnd).offset(6.dp, 6.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                detail,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** Foto o video en cuadrícula. */
@Composable
fun SelectTile(
    item: Item,
    checked: Boolean,
    selecting: Boolean,
    enabled: Boolean,
    modifier: Modifier,
    tag: String? = null,
    onToggle: () -> Unit,
) {
    val context = LocalContext.current
    val margin by animateDpAsState(if (checked) 10.dp else 0.dp)
    Column(modifier) {
        Box(
            Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(12.dp))
                .background(MaterialTheme.colorScheme.secondaryContainer)
                .pressToSelect(checked, selecting, enabled, { openOrExplain(context, item.path) }, onToggle)
        ) {
            FilePreview(item.path, Modifier.fillMaxSize().padding(margin), pixels = 300)
            if (checked) SelectedMark(Modifier.align(Alignment.TopEnd).padding(4.dp))
            tag?.let {
                Text(
                    it,
                    Modifier.align(Alignment.BottomStart).padding(6.dp)
                        .background(MaterialTheme.colorScheme.primary, CircleShape)
                        .padding(horizontal = 8.dp, vertical = 2.dp),
                    color = MaterialTheme.colorScheme.onPrimary,
                    style = MaterialTheme.typography.labelMedium,
                )
            }
        }
        Text(size(item.size), Modifier.padding(top = 4.dp), style = MaterialTheme.typography.labelMedium)
        Text(
            date(item.modified),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** Marca o desmarca de una vez todo lo de un tipo. No aparece si todo es del mismo. */
@Composable
fun TypeChips(types: List<Pair<String, List<String>>>, selected: Set<String>, enabled: Boolean, onSet: (List<String>, Boolean) -> Unit) {
    if (types.size < 2) return
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        types.forEach { (label, paths) ->
            val marked = paths.count { it in selected }
            val all = marked == paths.size
            FilterChip(
                selected = all,
                onClick = { onSet(paths, !all) },
                label = { Text(if (marked == 0 || all) "$label (${paths.size})" else "$label ($marked de ${paths.size})") },
                enabled = enabled,
                leadingIcon = if (all) ({ Icon(painterResource(R.drawable.ic_tick), contentDescription = null, modifier = Modifier.size(18.dp)) }) else null,
            )
        }
    }
}

/** Opciones que aparecen solo cuando hay algo marcado. [onAll] es null si ya está todo marcado. */
@Composable
fun SelectionBar(
    text: String,
    enabled: Boolean,
    onClear: () -> Unit,
    onAll: (() -> Unit)?,
    types: @Composable () -> Unit = {},
    actions: @Composable RowScope.() -> Unit,
) {
    BackHandler(onBack = onClear)
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
    ) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 16.dp, vertical = 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onClear, enabled = enabled) {
                    Icon(painterResource(R.drawable.ic_close), contentDescription = "Quitar marcas")
                }
                Text(text, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                if (onAll != null) TextButton(onClick = onAll, enabled = enabled) { Text("Marcar todo") }
            }
            types()
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), content = actions)
        }
    }
}

/**
 * Botón de borrar con su confirmación. [note] avisa de lo particular de cada sección y
 * [onlyDirect] indica que nada de lo marcado puede ir a la papelera.
 */
@Composable
fun DeleteButton(
    paths: Set<String>,
    bytes: Long,
    enabled: Boolean,
    note: String,
    onlyDirect: Boolean = false,
    showTypes: Boolean = true,
    onDelete: (permanent: Boolean) -> Unit,
) {
    var asking by remember { mutableStateOf(false) }
    Button(onClick = { asking = true }, enabled = enabled, modifier = Modifier.fillMaxWidth()) { Text("Borrar") }
    if (asking) DeleteDialog(
        "¿Borrar ${count(paths.size, "elemento", "elementos")} (${size(bytes)})?",
        listOf(if (showTypes) byKind(paths).summary() else "", note).filter { it.isNotEmpty() }.joinToString("\n\n"), onlyDirect, { asking = false }, onDelete,
    )
}

@Composable
fun DeleteDialog(title: String, note: String, onlyDirect: Boolean, onClose: () -> Unit, onDelete: (permanent: Boolean) -> Unit) {
    var permanent by remember { mutableStateOf(onlyDirect) }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    if (permanent) "Se borrarán del todo y no se podrán recuperar."
                    else "Lo marcado irá a la papelera $TRASH_DAYS días. El espacio se libera cuando la vacíes o al terminar ese plazo."
                )
                if (note.isNotEmpty()) Text(note)
                if (!onlyDirect) {
                    Row(
                        Modifier.fillMaxWidth().toggleable(permanent, role = Role.Switch) { permanent = it },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("Borrar del todo", style = MaterialTheme.typography.titleSmall)
                            Text("Libera el espacio ahora")
                        }
                        Switch(checked = permanent, onCheckedChange = null)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                onClose()
                onDelete(permanent)
            }) { Text("Borrar") }
        },
        dismissButton = { TextButton(onClick = onClose) { Text("Cancelar") } },
    )
}
