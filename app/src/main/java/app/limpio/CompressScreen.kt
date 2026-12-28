package app.limpio

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

fun LazyListScope.compressScreen(model: MainViewModel) {
    item {
        ScanHeader(
            model, model.compressible, model::scanCompressible,
            "Hace más livianas tus fotos y videos sin borrarlos. Pierden algo de calidad: en la pantalla casi no se nota, " +
                "pero sí puede notarse al ampliar o imprimir.",
        )
    }
    groups(model, model.compressible, grid = true) { date(it.modified) }
}

@Composable
fun CompressBar(model: MainViewModel) {
    val picker = model.compressible
    if (picker.selected.isEmpty()) return
    var asking by remember { mutableStateOf(false) }
    val text = "${count(picker.selected.size, "marcado", "marcados")}, ${size(picker.selectedBytes())}"
    SelectionBar(text, !model.working, { picker.selected = emptySet() }, picker.onAll(model), { PickerTypes(model, picker) }) {
        Button(onClick = { asking = true }, enabled = !model.working, modifier = Modifier.fillMaxWidth()) { Text("Comprimir") }
    }
    if (asking) {
        AlertDialog(
            onDismissRequest = { asking = false },
            title = { Text("¿Comprimir ${count(picker.selected.size, "archivo", "archivos")}?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Perderán algo de calidad. No lo hagas con los que quieras imprimir o editar.")
                    Text(
                        "Los originales van a la papelera $TRASH_DAYS días, por si no te gusta el resultado. " +
                            "El espacio se libera cuando la vacíes."
                    )
                    Text("Los videos pueden tardar varios minutos y calentar el celular. Deja Limpio abierto.")
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    asking = false
                    model.compress()
                }) { Text("Comprimir") }
            },
            dismissButton = { TextButton(onClick = { asking = false }) { Text("Cancelar") } },
        )
    }
}
