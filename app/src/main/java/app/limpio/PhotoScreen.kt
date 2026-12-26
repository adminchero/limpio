package app.limpio

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

enum class PhotoKind(val title: String, val note: String) {
    PARECIDAS("Parecidas", "La primera de cada grupo es la de mayor resolución. Ojo: los comprobantes y documentos con el mismo diseño salen juntos aunque digan cosas distintas. Toca una imagen para verla en grande."),
    BORROSAS("Borrosas", "Posiblemente borrosas, de la más a la menos. Míralas antes de borrar: una foto oscura o de noche puede salir aquí."),
    CAPTURAS("Capturas", "Capturas de pantalla, de la más antigua a la más reciente."),
}

fun LazyListScope.photoScreen(model: MainViewModel) {
    val kind = model.photoKind
    val picker = model.photos.getValue(kind)
    val groups = picker.groups
    item {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Compara tus fotos dentro del celular; no se envía nada a internet.")
            val progress = model.photoProgress
            if (progress != null) {
                Text("${(progress * 100).toInt()} %", style = MaterialTheme.typography.titleLarge)
                LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth().height(8.dp))
                Text("Puede tardar unos minutos si tienes muchas fotos.")
            } else {
                ScanButton(model, first = groups == null, model::scanPhotos)
            }
        }
    }
    if (groups == null) return
    item {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PhotoKind.entries.forEach { option ->
                    val count = model.photos.getValue(option).groups.orEmpty().sumOf { it.items.size }
                    FilterChip(
                        selected = option == kind,
                        onClick = { model.photoKind = option },
                        label = { Text("${option.title} ($count)") },
                    )
                }
            }
            Text(if (groups.isEmpty()) "No se encontró ninguna." else kind.note)
            picker.message?.takeIf { it.isNotEmpty() }?.let { Text(it) }
        }
    }
    if (groups.isEmpty()) return
    val similar = kind == PhotoKind.PARECIDAS
    val markable = groups.flatMap { group -> group.items.drop(if (similar) 1 else 0).map { it.path } }
    item {
        SelectAllRow(
            if (similar) "Marcar todas menos la primera" else "Seleccionar todo",
            toggleState(picker.selected.size, markable.size), !model.working,
        ) { picker.set(markable, it) }
    }
    if (similar) {
        items(groups, key = { it.key }) { group ->
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("${group.items.size} parecidas · ${size(group.size)}", style = MaterialTheme.typography.titleMedium)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    group.items.forEachIndexed { index, item ->
                        PhotoTile(model, picker, item, Modifier.width(130.dp), if (index == 0) "Mejor" else null)
                    }
                }
            }
        }
    } else {
        items(groups.first().items.chunked(3), key = { it.first().path }) { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEach { PhotoTile(model, picker, it, Modifier.weight(1f), null) }
                repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

/** Tocar la foto la abre; la casilla la marca. */
@Composable
private fun PhotoTile(model: MainViewModel, picker: Picker, item: Item, modifier: Modifier, tag: String?) {
    val context = LocalContext.current
    Column(modifier) {
        Box {
            LargePreview(item.path, Modifier.fillMaxWidth().aspectRatio(1f).clickable { openFile(context, item.path) })
            Checkbox(
                checked = item.path in picker.selected,
                onCheckedChange = { picker.set(listOf(item.path), it) },
                enabled = !model.working,
                modifier = Modifier.align(Alignment.TopEnd).background(
                    MaterialTheme.colorScheme.surface.copy(alpha = 0.7f), RoundedCornerShape(8.dp)
                ),
            )
            tag?.let {
                Text(
                    it,
                    Modifier.align(Alignment.BottomStart)
                        .background(MaterialTheme.colorScheme.primary, RoundedCornerShape(4.dp))
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                    color = MaterialTheme.colorScheme.onPrimary,
                    style = MaterialTheme.typography.labelMedium,
                )
            }
        }
        Text("${size(item.size)} · ${date(item.modified)}", style = MaterialTheme.typography.bodySmall)
    }
}
