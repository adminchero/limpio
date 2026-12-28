package app.limpio

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.annotation.DrawableRes
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private class Shortcut(val name: String, val path: String, @param:DrawableRes val icon: Int, val pkg: String? = null)

private val SHORTCUTS = listOf(
    Shortcut("Descargas", "Download", R.drawable.ic_update),
    Shortcut("Cámara", "DCIM/Camera", R.drawable.ic_camera),
    Shortcut("Capturas", "DCIM/Screenshots", R.drawable.ic_screen),
    Shortcut("Capturas", "Pictures/Screenshots", R.drawable.ic_screen),
    Shortcut("Imágenes", "Pictures", R.drawable.ic_photo),
    Shortcut("Videos", "Movies", R.drawable.ic_play),
    Shortcut("Música", "Music", R.drawable.ic_music),
    Shortcut("Documentos", "Documents", R.drawable.ic_doc),
    Shortcut("WhatsApp", "Android/media/com.whatsapp/WhatsApp/Media", R.drawable.ic_chat, "com.whatsapp"),
)

@OptIn(ExperimentalFoundationApi::class)
fun LazyListScope.explorerScreen(model: MainViewModel) {
    if (!model.fileAccess) return
    val explorer = model.explorer
    val folder = explorer.folder
    if (folder == null && !explorer.searchOpen) return explorerHome(model)
    stickyHeader(key = "barra") {
        Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.background)) {
            if (explorer.searchOpen) SearchFields(model) else {
                Breadcrumbs(explorer)
                Toolbar(model)
            }
        }
    }
    explorer.message?.takeIf { it.isNotEmpty() }?.let { item { Text(it) } }
    val entries = explorer.entries
    when {
        entries == null && explorer.searchOpen -> return
        entries == null -> {
            if (!explorer.loading) item {
                Text("Android no deja ver esta carpeta. Lo que guarda cada app se puede revisar en Aplicaciones, con Shizuku activo.")
            }
            return
        }
        entries.isEmpty() -> {
            item { Text(if (explorer.searchOpen) "No se encontró nada." else "Esta carpeta está vacía.") }
            return
        }
    }
    item {
        val folders = entries.count { it.isFolder }
        Hint("${count(folders, "carpeta", "carpetas")}, ${count(entries.size - folders, "archivo", "archivos")}. Mantén presionado para marcar.")
    }
    if (explorer.grid) items(entries.chunked(3), key = { it.first().path }) { row ->
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            row.forEach { EntryTile(model, it, Modifier.weight(1f)) }
            repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
        }
    } else items(entries, key = { it.path }) { EntryRow(model, it) }
}

private fun LazyListScope.explorerHome(model: MainViewModel) {
    val explorer = model.explorer
    item {
        OutlinedButton(onClick = explorer::openSearch, modifier = Modifier.fillMaxWidth()) {
            Icon(painterResource(R.drawable.ic_search), contentDescription = null, modifier = Modifier.size(18.dp))
            Text("Buscar en todo el celular", Modifier.padding(start = 8.dp))
        }
    }
    items(explorer.volumes(), key = { it.folder.path }) { volume ->
        Surface(
            onClick = { explorer.open(volume.folder) }, color = MaterialTheme.colorScheme.surfaceContainer, shape = RoundedCornerShape(16.dp),
        ) {
            Row(Modifier.fillMaxWidth().padding(16.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
                val internal = explorer.hasTrash(volume.folder.path)
                Icon(painterResource(if (internal) R.drawable.ic_phone else R.drawable.ic_sd), null, tint = MaterialTheme.colorScheme.primary)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    val total = volume.folder.totalSpace
                    val free = volume.folder.usableSpace
                    Text(volume.name, style = MaterialTheme.typography.titleMedium)
                    if (total > 0) {
                        LinearProgressIndicator(progress = { 1 - free.toFloat() / total }, modifier = Modifier.fillMaxWidth().height(6.dp))
                        Hint("${size(free)} libres de ${size(total)}")
                    }
                }
            }
        }
    }
    val root = model.storage.root
    val shortcuts = SHORTCUTS.filter { File(root, it.path).isDirectory }
    if (shortcuts.isNotEmpty()) item { SectionTitle("Accesos rápidos") }
    items(shortcuts, key = { "acceso:" + it.path }) { shortcut ->
        PlaceRow(shortcut.name, "", { explorer.open(File(root, shortcut.path)) }) {
            if (shortcut.pkg != null) AppIcon(shortcut.pkg) else FolderPicture(shortcut.icon)
        }
    }
    val favorites = explorer.favorites.filter { File(it).isDirectory }.sortedBy { it.substringAfterLast('/').lowercase() }
    if (favorites.isNotEmpty()) item { SectionTitle("Favoritos") }
    items(favorites, key = { "favorito:$it" }) { path ->
        PlaceRow(path.substringAfterLast('/'), shortPath(path), { explorer.open(File(path)) }) { FolderPicture(R.drawable.ic_star) }
    }
}

@Composable
private fun PlaceRow(name: String, detail: String, onOpen: () -> Unit, picture: @Composable () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).clickable(onClick = onOpen).padding(8.dp),
        Arrangement.spacedBy(16.dp), Alignment.CenterVertically,
    ) {
        picture()
        Column {
            Text(name, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (detail.isNotEmpty()) Hint(detail)
        }
    }
}

@Composable
private fun FolderPicture(@DrawableRes icon: Int = R.drawable.ic_folder, modifier: Modifier = Modifier.size(48.dp)) {
    val colors = MaterialTheme.colorScheme
    Box(modifier.background(colors.primaryContainer, RoundedCornerShape(12.dp)), contentAlignment = Alignment.Center) {
        Icon(painterResource(icon), contentDescription = null, tint = colors.onPrimaryContainer)
    }
}

/** La ruta, tocable en cada tramo. */
@Composable
private fun Breadcrumbs(explorer: Explorer) {
    val folder = explorer.folder ?: return
    val volume = remember(folder) { explorer.volumeOf(folder.path) } ?: return
    val steps = generateSequence(folder) { it.parentFile }.takeWhile { isInside(it, volume.folder) }.toList().reversed()
    val scroll = rememberScrollState()
    LaunchedEffect(folder, scroll.maxValue) { scroll.scrollTo(scroll.maxValue) }
    Row(Modifier.horizontalScroll(scroll), verticalAlignment = Alignment.CenterVertically) {
        TextButton(onClick = { explorer.open(null) }) { Text("Inicio") }
        steps.forEach { step ->
            Text("›", color = MaterialTheme.colorScheme.onSurfaceVariant)
            TextButton(onClick = { explorer.open(step) }, enabled = step != folder) {
                Text(if (step == volume.folder) volume.name else step.name)
            }
        }
    }
}

@Composable
private fun Toolbar(model: MainViewModel) {
    val explorer = model.explorer
    val folder = explorer.folder ?: return
    var sorting by remember { mutableStateOf(false) }
    var more by remember { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box {
            TextButton(onClick = { sorting = true }) {
                Icon(painterResource(R.drawable.ic_sort), contentDescription = "Ordenar por", modifier = Modifier.size(18.dp))
                Text("${explorer.sort.label} ${if (explorer.descending) "↓" else "↑"}", Modifier.padding(start = 8.dp))
            }
            DropdownMenu(sorting, { sorting = false }) {
                Sort.entries.forEach { option ->
                    DropdownMenuItem({ Text(option.label) }, onClick = {
                        explorer.sortBy(option)
                        sorting = false
                    })
                }
            }
        }
        Spacer(Modifier.weight(1f))
        IconButton(onClick = explorer::openSearch) { Icon(painterResource(R.drawable.ic_search), "Buscar aquí") }
        IconButton(onClick = explorer::toggleGrid) {
            Icon(painterResource(if (explorer.grid) R.drawable.ic_menu else R.drawable.ic_apps), if (explorer.grid) "Ver en lista" else "Ver en cuadrícula")
        }
        Box {
            IconButton(onClick = { more = true }) { Icon(painterResource(R.drawable.ic_more), "Más opciones") }
            DropdownMenu(more, { more = false }) {
                @Composable
                fun option(text: String, enabled: Boolean = true, action: () -> Unit) = DropdownMenuItem({ Text(text) }, onClick = {
                    more = false
                    action()
                }, enabled = enabled)
                option("Nueva carpeta") { explorer.dialog = ExplorerDialog.CARPETA }
                option("Ver cuánto ocupa cada carpeta", !model.working) { explorer.measure() }
                option(if (folder.path in explorer.favorites) "Quitar de favoritos" else "Agregar a favoritos") { explorer.toggleFavorite(folder.path) }
                option(if (explorer.hidden) "No mostrar ocultos" else "Mostrar ocultos") { explorer.toggleHidden() }
                option("Marcar todo") { explorer.selected = explorer.entries.orEmpty().map { it.path }.toSet() }
            }
        }
    }
}

@Composable
private fun SearchFields(model: MainViewModel) {
    val explorer = model.explorer
    val keyboard = LocalSoftwareKeyboardController.current
    val ready = !model.working && (explorer.query.isNotBlank() || explorer.kind != null)
    val search = {
        if (ready) {
            keyboard?.hide()
            explorer.search()
        }
    }
    Column(Modifier.padding(bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        OutlinedTextField(
            explorer.query, { explorer.query = it }, Modifier.fillMaxWidth().focusRequester(rememberFocus()),
            label = { Text("Buscar en ${explorer.folder?.name?.takeIf { it != "0" } ?: "la memoria interna"}") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { search() }),
            trailingIcon = { IconButton(onClick = explorer::back) { Icon(painterResource(R.drawable.ic_close), "Cerrar la búsqueda") } },
        )
        Chips(listOf(null to "Todo") + Kind.entries.filter { it != Kind.OTROS }.map { it to it.label }, explorer.kind) { explorer.kind = it }
        Button(onClick = { search() }, enabled = ready, modifier = Modifier.fillMaxWidth()) { Text("Buscar") }
    }
}

private fun openEntry(context: Context, explorer: Explorer, entry: Entry) = when {
    entry.isFolder -> explorer.open(File(entry.path))
    entry.name.endsWith(".zip", ignoreCase = true) -> {
        explorer.zipToOpen = entry
        explorer.dialog = ExplorerDialog.EXTRAER
    }
    else -> openFile(context, entry.path)
}

@Composable
private fun EntryRow(model: MainViewModel, entry: Entry) {
    val explorer = model.explorer
    val context = LocalContext.current
    val measured = explorer.sizes[entry.path]
    val detail = listOfNotNull(
        if (!entry.isFolder) size(entry.size) else measured?.let { size(it) } ?: entry.children?.let { count(it, "elemento", "elementos") },
        date(entry.modified),
        if (explorer.searchOpen) shortPath(File(entry.path).parent.orEmpty()) else null,
    ).joinToString(" · ")
    SelectRow(
        entry.name, detail, entry.path in explorer.selected, explorer.selected.isNotEmpty(), !model.working,
        picture = { if (entry.isFolder) FolderPicture(modifier = Modifier.size(56.dp)) else FilePreview(entry.path) },
        onOpen = { openEntry(context, explorer, entry) },
    ) { explorer.toggle(entry.path) }
}

@Composable
private fun EntryTile(model: MainViewModel, entry: Entry, modifier: Modifier) {
    val explorer = model.explorer
    val context = LocalContext.current
    val checked = entry.path in explorer.selected
    Column(
        modifier.clip(RoundedCornerShape(12.dp))
            .background(if (checked) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.background)
            .pressToSelect(checked, explorer.selected.isNotEmpty(), !model.working, { openEntry(context, explorer, entry) }) { explorer.toggle(entry.path) }
            .padding(4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.fillMaxWidth().aspectRatio(1f)) {
            if (entry.isFolder) FolderPicture(modifier = Modifier.fillMaxSize()) else FilePreview(entry.path, Modifier.fillMaxSize(), pixels = 300)
            if (checked) SelectedMark(Modifier.align(Alignment.TopEnd).padding(4.dp))
        }
        Text(
            entry.name, Modifier.padding(top = 4.dp), maxLines = 2, overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center, style = MaterialTheme.typography.labelMedium,
        )
    }
}

private fun typesOf(entries: List<Entry>): List<Pair<String, List<String>>> {
    val (folders, files) = entries.partition { it.isFolder }
    return listOf("Carpetas" to folders.map { it.path }).filter { folders.isNotEmpty() } + byKind(files.map { it.path })
}

@Composable
fun ExplorerBar(model: MainViewModel) {
    val explorer = model.explorer
    val context = LocalContext.current
    val chosen = explorer.selectedEntries()
    val clipboard = explorer.clipboard
    if (chosen.isNotEmpty()) {
        val free = !model.working
        val movable = free && chosen.none { explorer.isProtected(it.path) }
        val files = chosen.filter { !it.isFolder }
        val all = explorer.entries.orEmpty()
        var more by remember { mutableStateOf(false) }
        SelectionBar(
            count(chosen.size, "marcado", "marcados") + if (files.size < chosen.size) "" else ", ${size(files.sumOf { it.size })}",
            free, { explorer.selected = emptySet() },
            if (chosen.size < all.size) ({ explorer.selected = all.map { it.path }.toSet() }) else null,
            types = {
                TypeChips(remember(all) { typesOf(all) }, explorer.selected, free) { paths, checked ->
                    explorer.selected = if (checked) explorer.selected + paths else explorer.selected - paths.toSet()
                }
            },
        ) {
            BarAction(R.drawable.ic_copy, "Copiar", free) { explorer.hold(move = false) }
            BarAction(R.drawable.ic_move, "Mover", movable) { explorer.hold(move = true) }
            BarAction(R.drawable.ic_share, "Compartir", free && files.size == chosen.size) { share(context, files) }
            BarAction(R.drawable.ic_trash, "Borrar", movable) { explorer.dialog = ExplorerDialog.BORRAR }
            Box(Modifier.weight(1f)) {
                Row { BarAction(R.drawable.ic_more, "Más", free) { more = true } }
                DropdownMenu(more, { more = false }) {
                    @Composable
                    fun option(text: String, action: () -> Unit) = DropdownMenuItem({ Text(text) }, onClick = {
                        more = false
                        action()
                    })
                    if (chosen.size == 1 && movable) option("Cambiar nombre") { explorer.dialog = ExplorerDialog.RENOMBRAR }
                    if (files.size == 1 && chosen.size == 1) option("Abrir con…") { openFile(context, files.first().path, choose = true) }
                    option("Comprimir en ZIP") { explorer.dialog = ExplorerDialog.ZIP }
                    option("Detalles") { explorer.dialog = ExplorerDialog.DETALLES }
                }
            }
        }
    } else if (clipboard != null) {
        Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh, shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)) {
            Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "${count(clipboard.paths.size, "elemento", "elementos")} para ${if (clipboard.move) "mover" else "copiar"}. Abre la carpeta de destino.",
                    style = MaterialTheme.typography.titleMedium,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton({ explorer.clipboard = null }, Modifier.weight(1f), !model.working) { Text("Cancelar") }
                    Button({ explorer.paste() }, Modifier.weight(1f), !model.working && explorer.folder != null && !explorer.searchOpen) {
                        Text(if (clipboard.move) "Mover aquí" else "Pegar aquí")
                    }
                }
            }
        }
    }
    ExplorerDialogs(model)
}

@Composable
private fun RowScope.BarAction(@DrawableRes icon: Int, label: String, enabled: Boolean, onClick: () -> Unit) {
    val color = MaterialTheme.colorScheme.onSurface.copy(alpha = if (enabled) 1f else 0.38f)
    Column(
        Modifier.weight(1f).clip(RoundedCornerShape(12.dp)).clickable(enabled, onClick = onClick).padding(vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Icon(painterResource(icon), contentDescription = null, tint = color)
        Text(label, color = color, maxLines = 1, style = MaterialTheme.typography.labelSmall)
    }
}

private fun share(context: Context, files: List<Entry>) {
    if (files.size > 300) return Toast.makeText(context, "Android no deja compartir tantos a la vez: marca hasta 300", Toast.LENGTH_LONG).show()
    val uris = files.map { FileProvider.getUriForFile(context, context.packageName + ".archivos", File(it.path)) }
    val types = files.map { mimeType(it.path) }.distinct()
    val intent = Intent(Intent.ACTION_SEND_MULTIPLE)
        .setType(types.singleOrNull() ?: "*/*")
        .putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList<Uri>(uris))
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    context.startActivity(Intent.createChooser(intent, null))
}

@Composable
private fun ExplorerDialogs(model: MainViewModel) {
    val explorer = model.explorer
    val close = { explorer.dialog = null }
    val chosen = explorer.selectedEntries()
    val first = chosen.firstOrNull()
    when (explorer.dialog) {
        null -> Unit
        ExplorerDialog.CARPETA -> NameDialog("Nueva carpeta", "", "Crear", close, explorer::createFolder)
        ExplorerDialog.RENOMBRAR -> if (first != null) NameDialog("Cambiar nombre", first.name, "Guardar", close) { explorer.rename(first, it) }
        ExplorerDialog.ZIP -> if (first != null) NameDialog("Nombre del ZIP", first.name.substringBeforeLast('.'), "Comprimir", close) {
            if (isValidName(it)) {
                explorer.compress(it)
                null
            } else "Ese nombre no es válido"
        }
        ExplorerDialog.EXTRAER -> explorer.zipToOpen?.let { zip ->
            AlertDialog(
                onDismissRequest = close,
                title = { Text(zip.name) },
                text = { Text("Su contenido se guardará en una carpeta nueva, aquí mismo.") },
                confirmButton = {
                    TextButton(onClick = {
                        close()
                        explorer.extract(zip)
                    }) { Text("Extraer") }
                },
                dismissButton = { TextButton(onClick = close) { Text("Cancelar") } },
            )
        }
        ExplorerDialog.DETALLES -> if (first != null) Details(chosen, close)
        ExplorerDialog.CONFLICTO -> ConflictDialog(explorer, close)
        ExplorerDialog.BORRAR -> if (first != null) DeleteDialog(
            "¿Borrar ${count(chosen.size, "elemento", "elementos")}?",
            (typesOf(chosen).summary() + "\n\n" + when {
                !explorer.hasTrash(first.path) -> "La papelera de Limpio no cubre la tarjeta ni el USB."
                chosen.any { it.isFolder } -> "Las carpetas se borran con todo lo que tienen dentro."
                else -> ""
            }).trim(),
            onlyDirect = !explorer.hasTrash(first.path), close, explorer::delete,
        )
    }
}

/** Abre el teclado al aparecer el campo. */
@Composable
private fun rememberFocus(): FocusRequester {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    return focus
}

/** [onAccept] devuelve qué está mal, o null si salió bien. */
@Composable
private fun NameDialog(title: String, initial: String, action: String, onClose: () -> Unit, onAccept: (String) -> String?) {
    // Queda marcado sin la extensión, para escribir encima sin perderla.
    var name by remember { mutableStateOf(TextFieldValue(initial, TextRange(0, initial.lastIndexOf('.').takeIf { it > 0 } ?: initial.length))) }
    var error by remember { mutableStateOf<String?>(null) }
    val accept = {
        error = onAccept(name.text.trim())
        if (error == null) onClose()
    }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                name, { name = it }, Modifier.focusRequester(rememberFocus()), singleLine = true, isError = error != null,
                supportingText = error?.let { { Text(it) } },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { accept() }),
            )
        },
        confirmButton = { TextButton(onClick = accept) { Text(action) } },
        dismissButton = { TextButton(onClick = onClose) { Text("Cancelar") } },
    )
}

@Composable
private fun ConflictDialog(explorer: Explorer, onClose: () -> Unit) {
    val choose = { conflict: Conflict ->
        onClose()
        explorer.paste(conflict)
    }
    val hasTrash = explorer.folder?.let { explorer.hasTrash(it.path) } == true
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Ya hay elementos con ese nombre") },
        text = {
            Column {
                Text(if (hasTrash) "Si reemplazas, lo que había va a la papelera." else "Elige qué hacer con los repetidos.")
                TextButton(onClick = { choose(Conflict.CONSERVAR_AMBOS) }) { Text("Conservar ambos") }
                if (hasTrash) TextButton(onClick = { choose(Conflict.REEMPLAZAR) }) { Text("Reemplazar") }
                TextButton(onClick = { choose(Conflict.OMITIR) }) { Text("Omitir los repetidos") }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onClose) { Text("Cancelar") } },
    )
}

@Composable
private fun Details(entries: List<Entry>, onClose: () -> Unit) {
    var total by remember { mutableStateOf<Pair<Int, Long>?>(null) }
    LaunchedEffect(Unit) {
        total = withContext(Dispatchers.IO) {
            entries.fold(0 to 0L) { sum, entry ->
                File(entry.path).walkTopDown().filter { it.isFile }.fold(sum) { (files, bytes), file -> files + 1 to bytes + file.length() }
            }
        }
    }
    val single = entries.singleOrNull()
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(single?.name ?: "${entries.size} elementos") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(total?.let { (files, bytes) -> "Tamaño: ${size(bytes)}, ${count(files, "archivo", "archivos")}" } ?: "Midiendo…")
                if (single != null) {
                    Text("Modificado: ${date(single.modified)}")
                    Text("Ubicación: ${File(single.path).parent}")
                    if (!single.isFolder) Text("Tipo: ${mimeType(single.path)}")
                }
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text("Cerrar") } },
    )
}
