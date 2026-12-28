package app.limpio

import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import java.io.File

fun LazyListScope.deepScreen(model: MainViewModel) {
    item {
        ScanHeader(
            model, model.deep, model::scanDeep,
            "Busca restos de apps, instaladores, temporales, miniaturas y carpetas vacías.",
        )
    }
    item { ShizukuHelp(model.shizuku, "Con Shizuku también se revisan los restos en Android/data y obb.") }
    groups(model, model.deep) { shortPath(File(it.path).parent.orEmpty()) }
}

fun LazyListScope.whatsAppScreen(model: MainViewModel) {
    item {
        ScanHeader(
            model, model.whatsApp, model::scanWhatsApp,
            "Fotos, videos, audios y documentos de tus chats.",
        )
    }
    if (!model.whatsApp.groups.isNullOrEmpty()) {
        item { WhatsAppTip(model.whatsApp) }
        item { WhatsAppFilters(model.whatsApp) }
    }
    groups(model, model.whatsApp, grid = true) { date(it.modified) }
}

private val OLD_RECEIVED = FileFilter(days = 365, minBytes = 1_000_000, sent = false)

/** Lo que menos se extraña: pesado, recibido y de hace más de un año. */
@Composable
private fun WhatsAppTip(picker: Picker) {
    if (picker.filter == OLD_RECEIVED) return
    val old = remember(picker.groups) {
        val now = System.currentTimeMillis()
        picker.groups.orEmpty().filter { it.safety != Safety.CUIDADO }.flatMap { it.items }.filter { OLD_RECEIVED.matches(it, now) }
    }
    if (old.isEmpty()) return
    ActionCard(
        "Empieza por aquí: ${count(old.size, "archivo recibido", "archivos recibidos")} hace más de un año, " +
            "${size(old.sumOf { it.size })} sin contar documentos. Es lo que menos se extraña.",
        "Ver solo esos",
    ) { picker.filterBy(OLD_RECEIVED) }
}

@Composable
private fun WhatsAppFilters(picker: Picker) {
    val filter = picker.filter
    Column {
        Chips(listOf(0 to "Cualquier fecha", 30 to "+1 mes", 180 to "+6 meses", 365 to "+1 año"), filter.days) {
            picker.filterBy(filter.copy(days = it))
        }
        Chips(listOf(0L to "Cualquier tamaño", 1_000_000L to "+1 MB", 10_000_000L to "+10 MB"), filter.minBytes) {
            picker.filterBy(filter.copy(minBytes = it))
        }
        Chips(listOf(null to "Todos", false to "Recibidos", true to "Enviados"), filter.sent) {
            picker.filterBy(filter.copy(sent = it))
        }
        if (filter != FileFilter()) {
            val visible = picker.visible
            Text("Con este filtro: ${visible.sumOf { it.items.size }} archivos, ${size(visible.sumOf { it.size })}")
        }
    }
}

@Composable
fun <T> Chips(options: List<Pair<T, String>>, selected: T, onSelect: (T) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEach { (value, label) ->
            FilterChip(selected = value == selected, onClick = { onSelect(value) }, label = { Text(label) })
        }
    }
}

fun LazyListScope.bigScreen(model: MainViewModel) {
    item {
        ScanHeader(
            model, model.big, model::scanBig,
            "Archivos de más de 20 MB. Los que guarda cada app en privado se ven al abrirla en Aplicaciones.",
        )
    }
    groups(model, model.big) { "${date(it.modified)} · ${shortPath(File(it.path).parent.orEmpty())}" }
}

fun LazyListScope.trashScreen(model: MainViewModel) {
    item {
        val bytes = model.trash.groups.orEmpty().sumOf { it.size }
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Headline(if (bytes == 0L) "La papelera está vacía" else size(bytes))
            Text("Lo borrado se guarda $TRASH_DAYS días y sigue ocupando espacio hasta que vacíes la papelera.")
            model.trash.message?.let { Text(it) }
        }
    }
    groups(model, model.trash) { model.originalPath(it) }
}

/** Destaca la primera búsqueda, que es lo único que se puede hacer; repetirla es secundario. */
@Composable
fun ScanButton(model: MainViewModel, first: Boolean, onScan: () -> Unit) {
    val enabled = !model.working && model.fileAccess
    if (first) Button(onClick = onScan, enabled = enabled, modifier = Modifier.fillMaxWidth()) {
        Text(if (model.working) "Buscando…" else "Buscar")
    } else OutlinedButton(onClick = onScan, enabled = enabled) {
        Text(if (model.working) "Trabajando…" else "Buscar de nuevo")
    }
}

@Composable
fun ScanHeader(model: MainViewModel, picker: Picker, onScan: () -> Unit, description: String) {
    val groups = picker.groups
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (groups != null) {
            Headline(if (groups.isEmpty()) "No se encontró nada" else "${size(groups.sumOf { it.size })} encontrados")
        }
        Text(description)
        picker.message?.takeIf { it.isNotEmpty() }?.let { Text(it) }
        ScanButton(model, first = groups == null, onScan)
    }
}

/** Grupos plegables. En [grid], las fotos y videos salen en cuadrícula, porque su nombre no dice nada. */
fun LazyListScope.groups(model: MainViewModel, picker: Picker, grid: Boolean = false, detail: (Item) -> String) {
    val groups = picker.visible
    if (groups.isEmpty()) return
    val selecting = picker.selected.isNotEmpty()
    val toggle = { item: Item -> picker.set(listOf(item.path), item.path !in picker.selected) }
    if (!selecting) item {
        Column {
            Hint("$PRESS_HINT También puedes marcar un grupo entero" + if (picker === model.deep) "." else " o todo lo de un tipo.")
            PickerTypes(model, picker)
        }
    }
    groups.forEach { group ->
        val open = group.key in picker.expanded
        item(key = "group:" + group.key) { GroupHeader(model, picker, group, open) }
        if (!open) return@forEach
        if (grid && Kind.of(group.items.first().path) in listOf(Kind.FOTOS, Kind.VIDEOS)) {
            items(group.items.chunked(3), key = { group.key + ":" + it.first().path }) { row ->
                TileRow(row) { item, modifier ->
                    SelectTile(item, item.path in picker.selected, selecting, !model.working, modifier) { toggle(item) }
                }
            }
        } else items(group.items, key = { group.key + ":" + it.path }) { item ->
            val context = LocalContext.current
            SelectRow(
                title = File(item.path).name,
                detail = "${size(item.size)} · ${detail(item)}",
                checked = item.path in picker.selected,
                selecting = selecting,
                enabled = !model.working,
                picture = { FilePreview(item.path) },
                onOpen = { openOrExplain(context, item.path) },
            ) { toggle(item) }
        }
    }
}

@Composable
fun Hint(text: String) =
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
fun TileRow(row: List<Item>, tile: @Composable (Item, Modifier) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        row.forEach { tile(it, Modifier.weight(1f)) }
        repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
    }
}

@Composable
private fun GroupHeader(model: MainViewModel, picker: Picker, group: ItemGroup, open: Boolean) {
    val marked = group.items.count { it.path in picker.selected }
    val all = marked == group.items.size
    val toggleAll = { picker.set(group.items.map { it.path }, !all) }
    Surface(color = MaterialTheme.colorScheme.surfaceContainer, shape = RoundedCornerShape(16.dp)) {
        Row(
            Modifier.fillMaxWidth()
                .pressToSelect(all, selecting = false, !model.working, { picker.toggleExpanded(group.key) }, toggleAll)
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(group.title, style = MaterialTheme.typography.titleMedium)
                Text(if (marked > 0) "$marked de ${group.items.size} · ${size(group.size)}" else "${group.items.size} · ${size(group.size)}")
                group.safety?.let { SafetyLabel(it) }
                if (group.note.isNotEmpty()) Hint(group.note)
            }
            if (picker.selected.isNotEmpty()) {
                TextButton(onClick = toggleAll, enabled = !model.working) { Text(if (all) "Quitar" else "Marcar") }
            }
            Icon(
                painterResource(R.drawable.ic_expand),
                contentDescription = if (open) "Plegar" else "Desplegar",
                modifier = Modifier.rotate(if (open) 180f else 0f),
            )
        }
    }
}

/** En Parecidas, la primera de cada grupo se queda. */
fun markAll(model: MainViewModel, picker: Picker) {
    val kept = if (picker === model.photos[PhotoKind.PARECIDAS]) 1 else 0
    picker.set(picker.visible.flatMap { group -> group.items.drop(kept).map { it.path } }, true)
}

/** En Limpieza profunda no: sus miniaturas saldrían como "Fotos", y ya vienen agrupadas por lo que son. */
@Composable
fun PickerTypes(model: MainViewModel, picker: Picker) {
    if (picker === model.deep) return
    val visible = picker.visible
    val types = remember(visible) { byKind(visible.flatMap { group -> group.items.map { it.path } }) }
    TypeChips(types, picker.selected, !model.working, picker::set)
}

fun Picker.onAll(model: MainViewModel): (() -> Unit)? =
    if (selected.size < visible.sumOf { it.items.size }) ({ markAll(model, this) }) else null

fun Picker.selectedBytes() =
    groups.orEmpty().sumOf { group -> group.items.sumOf { if (it.path in selected) it.size else 0L } }

@Composable
fun FilesBar(model: MainViewModel, picker: Picker, onDelete: (Boolean) -> Unit) {
    if (picker.selected.isEmpty()) return
    val bytes = picker.selectedBytes()
    val direct = picker.groups.orEmpty().sumOf { group ->
        group.items.count { it.path in picker.selected && model.isDirect(picker, group, it) }
    }
    SelectionBar("${count(picker.selected.size, "marcado", "marcados")}, ${size(bytes)}", !model.working, { picker.selected = emptySet() }, picker.onAll(model), { PickerTypes(model, picker) }) {
        DeleteButton(
            picker.selected, bytes, !model.working,
            note = when {
                picker === model.appFiles && direct > 0 ->
                    "Los archivos de Android/data no pasan por la papelera. Si la app los necesita, tendrá que " +
                        "descargarlos otra vez, y lo que solo estaba ahí se pierde."
                direct > 0 -> "Los grupos que dicen \"Se borran del todo\" no pasan por la papelera."
                picker === model.photos[PhotoKind.PARECIDAS] ->
                    "Parecidas no es iguales: dos comprobantes con distinto monto también se parecen. Las que sean de WhatsApp dejarán de verse en ese chat."
                picker === model.whatsApp -> "Dejarán de verse en tus chats de WhatsApp."
                else -> ""
            },
            onlyDirect = direct == picker.selected.size,
            showTypes = picker !== model.deep,
            onDelete = onDelete,
        )
    }
}

@Composable
fun TrashBar(model: MainViewModel) {
    val picker = model.trash
    if (picker.selected.isEmpty()) return
    var asking by remember { mutableStateOf(false) }
    val bytes = size(picker.selectedBytes())
    SelectionBar("${count(picker.selected.size, "marcado", "marcados")}, $bytes", !model.working, { picker.selected = emptySet() }, picker.onAll(model), { PickerTypes(model, picker) }) {
        Button(onClick = model::restoreFromTrash, enabled = !model.working, modifier = Modifier.weight(1f)) { Text("Restaurar") }
        OutlinedButton(onClick = { asking = true }, enabled = !model.working, modifier = Modifier.weight(1f)) { Text("Borrar") }
    }
    if (asking) {
        AlertDialog(
            onDismissRequest = { asking = false },
            title = { Text("¿Borrar ${count(picker.selected.size, "archivo", "archivos")} del todo?") },
            text = { Text("${byKind(picker.selected).summary()}\n\nSe liberarán $bytes y no se podrán recuperar.") },
            confirmButton = {
                TextButton(onClick = {
                    asking = false
                    model.deleteFromTrash()
                }) { Text("Borrar del todo") }
            },
            dismissButton = { TextButton(onClick = { asking = false }) { Text("Cancelar") } },
        )
    }
}

fun LazyListScope.duplicatesScreen(model: MainViewModel) {
    val groups = model.duplicates
    item {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (groups != null) {
                Headline(if (groups.isEmpty()) "No hay duplicados" else "${size(groups.sumOf { it.wasted })} en copias")
            }
            Text("Busca fotos, videos, audio y documentos con el mismo contenido, aunque tengan otro nombre.")
            model.duplicatesMessage?.let { Text(it) }
            ScanButton(model, first = groups == null, model::findDuplicates)
        }
    }
    if (groups.isNullOrEmpty()) return
    val selecting = model.selectedCopies.isNotEmpty()
    if (!selecting) item {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            FilledTonalButton(onClick = { model.selectAllCopies(true) }, enabled = !model.working) { Text("Marcar las copias que sobran") }
            Hint("Deja sin marcar la más antigua de cada grupo. $PRESS_HINT")
            CopyTypes(model)
        }
    }
    groups.forEach { group ->
        item(key = "group:" + group.files.first().path) {
            Text("${group.files.size} copias de ${size(group.size)}", style = MaterialTheme.typography.titleMedium)
        }
        items(group.files, key = { "copy:" + it.path }) { copy ->
            val checked = copy.path in model.selectedCopies
            val file = File(copy.path)
            val context = LocalContext.current
            SelectRow(
                title = file.name,
                detail = "${date(copy.modified)} · ${shortPath(file.parent.orEmpty())}",
                checked = checked,
                selecting = selecting,
                enabled = !model.working,
                picture = { FilePreview(copy.path) },
                onOpen = { openOrExplain(context, copy.path) },
            ) {
                if (checked || group.files.count { it.path !in model.selectedCopies } > 1) model.toggleCopy(group, copy.path)
                else Toast.makeText(context, "Tiene que quedar una copia", Toast.LENGTH_SHORT).show()
            }
        }
    }
}

@Composable
private fun CopyTypes(model: MainViewModel) {
    val groups = model.duplicates.orEmpty()
    val types = remember(groups) { byKind(groups.flatMap { group -> group.files.drop(1).map { it.path } }) }
    TypeChips(types, model.selectedCopies, !model.working, model::selectCopies)
}

@Composable
fun DuplicatesBar(model: MainViewModel) {
    val selected = model.selectedCopies
    if (selected.isEmpty()) return
    val bytes = model.duplicates.orEmpty().sumOf { g -> g.size * g.files.count { it.path in selected } }
    SelectionBar(
        "${count(selected.size, "copia", "copias")}, ${size(bytes)}", !model.working, { model.selectAllCopies(false) },
        onAll = if (selected.size < model.duplicates.orEmpty().sumOf { it.files.size - 1 }) ({ model.selectAllCopies(true) }) else null,
        types = { CopyTypes(model) },
    ) {
        DeleteButton(
            selected, bytes, !model.working,
            "Queda al menos una copia de cada archivo. Si borras la de WhatsApp o Telegram, dejará de verse en ese chat.",
            onDelete = model::deleteCopies,
        )
    }
}
