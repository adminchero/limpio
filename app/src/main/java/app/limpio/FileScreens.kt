package app.limpio

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TriStateCheckbox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.state.ToggleableState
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
    groups(model, model.deep, canOpen = false) { shortPath(File(it.path).parent.orEmpty()) }
}

fun LazyListScope.whatsAppScreen(model: MainViewModel) {
    item {
        ScanHeader(
            model, model.whatsApp, model::scanWhatsApp,
            "Fotos, videos, audios y documentos de tus chats.",
        )
    }
    if (!model.whatsApp.groups.isNullOrEmpty()) item { WhatsAppFilters(model.whatsApp) }
    groups(model, model.whatsApp) { date(it.modified) }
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
private fun <T> Chips(options: List<Pair<T, String>>, selected: T, onSelect: (T) -> Unit) {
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

/** Grupos plegables: se puede marcar todo, un grupo entero o archivos sueltos. */
fun LazyListScope.groups(
    model: MainViewModel,
    picker: Picker,
    canOpen: Boolean = true,
    detail: (Item) -> String,
) {
    val groups = picker.visible
    if (groups.isEmpty()) return
    val all = groups.flatMap { group -> group.items.map { it.path } }
    item {
        SelectAllRow("Seleccionar todo", toggleState(picker.selected.size, all.size), !model.working) {
            picker.set(all, it)
        }
    }
    groups.forEach { group ->
        val open = group.key in picker.expanded
        item(key = "group:" + group.key) { GroupHeader(model, picker, group, open) }
        if (open) {
            items(group.items, key = { group.key + ":" + it.path }) { item ->
                CheckRow(
                    title = File(item.path).name,
                    detail = "${size(item.size)} · ${detail(item)}",
                    checked = item.path in picker.selected,
                    enabled = !model.working,
                    picture = { FilePreview(item.path) },
                    trailing = { if (canOpen) OpenButton(item.path) },
                ) { picker.set(listOf(item.path), item.path !in picker.selected) }
            }
        }
    }
}

@Composable
private fun GroupHeader(model: MainViewModel, picker: Picker, group: ItemGroup, open: Boolean) {
    val marked = group.items.count { it.path in picker.selected }
    val state = toggleState(marked, group.items.size)
    Column {
        HorizontalDivider()
        Row(
            Modifier.fillMaxWidth().clickable { picker.toggleExpanded(group.key) }.padding(vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TriStateCheckbox(state, enabled = !model.working, onClick = {
                picker.set(group.items.map { it.path }, state != ToggleableState.On)
            })
            Column(Modifier.weight(1f)) {
                Text(group.title, style = MaterialTheme.typography.titleMedium)
                Text("${group.items.size} · ${size(group.size)}")
                if (group.note.isNotEmpty()) Text(group.note, style = MaterialTheme.typography.bodySmall)
            }
            Icon(
                painterResource(R.drawable.ic_expand),
                contentDescription = if (open) "Plegar" else "Desplegar",
                modifier = Modifier.rotate(if (open) 180f else 0f),
            )
        }
    }
}

private fun Picker.selectedBytes() =
    groups.orEmpty().sumOf { group -> group.items.sumOf { if (it.path in selected) it.size else 0L } }

@Composable
fun FilesBar(model: MainViewModel, picker: Picker, onDelete: (Boolean) -> Unit) {
    if (picker.selected.isEmpty()) return
    val bytes = picker.selectedBytes()
    val direct = picker.groups.orEmpty().sumOf { group ->
        group.items.count { it.path in picker.selected && model.isDirect(picker, group, it) }
    }
    SelectionBar("${count(picker.selected.size, "marcado", "marcados")}, ${size(bytes)}", !model.working, { picker.selected = emptySet() }) {
        DeleteButton(
            picker.selected.size, bytes, !model.working,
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
    SelectionBar("${count(picker.selected.size, "marcado", "marcados")}, $bytes", !model.working, { picker.selected = emptySet() }) {
        Button(onClick = model::restoreFromTrash, enabled = !model.working) { Text("Restaurar") }
        OutlinedButton(onClick = { asking = true }, enabled = !model.working) { Text("Borrar") }
    }
    if (asking) {
        AlertDialog(
            onDismissRequest = { asking = false },
            title = { Text("¿Borrar ${count(picker.selected.size, "archivo", "archivos")} del todo?") },
            text = { Text("Se liberarán $bytes y no se podrán recuperar.") },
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
    item {
        SelectAllRow(
            "Marcar todas menos la más antigua",
            toggleState(model.selectedCopies.size, groups.sumOf { it.files.size - 1 }),
            !model.working, model::selectAllCopies,
        )
    }
    groups.forEach { group ->
        item(key = "group:" + group.files.first().path) {
            HorizontalDivider(Modifier.padding(bottom = 8.dp))
            Text("${group.files.size} copias de ${size(group.size)}", style = MaterialTheme.typography.titleMedium)
        }
        items(group.files, key = { "copy:" + it.path }) { copy ->
            val checked = copy.path in model.selectedCopies
            val file = File(copy.path)
            CheckRow(
                title = file.name,
                detail = "${date(copy.modified)} · ${shortPath(file.parent.orEmpty())}",
                checked = checked,
                enabled = !model.working && (checked || group.files.count { it.path !in model.selectedCopies } > 1),
                picture = { FilePreview(copy.path) },
                trailing = { OpenButton(copy.path) },
            ) { model.toggleCopy(group, copy.path) }
        }
    }
}

@Composable
fun DuplicatesBar(model: MainViewModel) {
    val selected = model.selectedCopies
    if (selected.isEmpty()) return
    val bytes = model.duplicates.orEmpty().sumOf { g -> g.size * g.files.count { it.path in selected } }
    SelectionBar("${selected.size} copias, ${size(bytes)}", !model.working, { model.selectAllCopies(false) }) {
        DeleteButton(
            selected.size, bytes, !model.working,
            "Queda al menos una copia de cada archivo. Si borras la de WhatsApp o Telegram, dejará de verse en ese chat.",
            onDelete = model::deleteCopies,
        )
    }
}
