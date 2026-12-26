package app.limpio

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.sign
import kotlinx.coroutines.launch

fun LazyListScope.swipeScreen(model: MainViewModel) {
    val picker = model.review
    val groups = picker.groups
    item {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Desliza a la izquierda para borrar y a la derecha para conservar. Nada se borra hasta que lo confirmes al final.")
            picker.message?.takeIf { it.isNotEmpty() }?.let { Text(it) }
            Chips(listOf(false to "Más antiguas primero", true to "Más pesadas primero"), model.reviewHeaviest) {
                if (!model.working) model.sortReview(it)
            }
        }
    }
    if (groups == null) {
        item { ScanButton(model, first = true, model::scanReview) }
        return
    }
    val pending = model.reviewPending
    val current = pending.firstOrNull()
    if (current == null) item {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Headline("No queda nada por revisar")
            ScanButton(model, first = false, model::scanReview)
        }
    } else item(key = "tarjeta") {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Hint("Quedan ${pending.size}")
            Box(Modifier.fillMaxWidth().height(400.dp)) {
                // La siguiente espera detrás, ya cargada.
                pending.getOrNull(1)?.let { key(it.path) { BigPreview(it) } }
                key(current.path) { SwipeCard(current, !model.working) { delete -> model.decide(current, delete) } }
            }
            Text("${size(current.size)} · ${date(current.modified)}")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilledTonalButton({ model.decide(current, true) }, Modifier.weight(1f), !model.working) { Text("Borrar") }
                Button({ model.decide(current, false) }, Modifier.weight(1f), !model.working) { Text("Conservar") }
            }
        }
    }
    item {
        Row {
            TextButton(onClick = model::undoDecision, enabled = model.canUndo && !model.working) { Text("Deshacer") }
            if (model.hasKept) TextButton(onClick = model::forgetKept, enabled = !model.working) { Text("Mostrar también las conservadas") }
        }
    }
    val marked = groups.flatMap { it.items }.filter { it.path in picker.selected }
    if (marked.isEmpty()) return
    item {
        SectionTitle("Marcadas para borrar")
        Hint("Mantén presionada una para conservarla.")
    }
    items(marked.chunked(3), key = { it.first().path }) { row ->
        TileRow(row) { item, modifier ->
            SelectTile(item, true, selecting = false, !model.working, modifier) { picker.set(listOf(item.path), false) }
        }
    }
}

@Composable
private fun BigPreview(item: Item) =
    FilePreview(item.path, Modifier.fillMaxSize(), pixels = 1000, scale = ContentScale.Fit)

@Composable
private fun SwipeCard(item: Item, enabled: Boolean, onDecide: (delete: Boolean) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val offset = remember { Animatable(0f) }
    val colors = MaterialTheme.colorScheme
    Box(
        Modifier.fillMaxSize()
            .graphicsLayer {
                translationX = offset.value
                rotationZ = offset.value / size.width * 8
            }
            .pointerInput(enabled) {
                if (!enabled) return@pointerInput
                val release = {
                    scope.launch {
                        val x = offset.value
                        if (abs(x) > size.width / 4) {
                            offset.animateTo(sign(x) * size.width * 1.5f)
                            onDecide(x < 0)
                        } else offset.animateTo(0f)
                    }
                    Unit
                }
                detectHorizontalDragGestures(onDragEnd = release, onDragCancel = release) { change, amount ->
                    change.consume()
                    scope.launch { offset.snapTo(offset.value + amount) }
                }
            }
            .background(colors.surfaceContainer, RoundedCornerShape(12.dp))
            .clickable(enabled, onClickLabel = "Abrir") { openOrExplain(context, item.path) },
    ) {
        BigPreview(item)
        Verdict("Conservar", colors.primary, colors.onPrimary, Modifier.align(Alignment.TopStart)) { offset.value }
        Verdict("Borrar", colors.error, colors.onError, Modifier.align(Alignment.TopEnd)) { -offset.value }
    }
}

/** Aparece poco a poco al deslizar hacia su lado. */
@Composable
private fun Verdict(text: String, color: Color, onColor: Color, modifier: Modifier, distance: () -> Float) =
    Text(
        text,
        modifier.padding(16.dp).graphicsLayer { alpha = (distance() / 200).coerceIn(0f, 1f) }
            .background(color, CircleShape).padding(horizontal = 16.dp, vertical = 8.dp),
        color = onColor,
        style = MaterialTheme.typography.titleMedium,
    )

/** Sin botón para quitar las marcas de golpe: se perdería toda la revisión. */
@Composable
fun SwipeBar(model: MainViewModel) {
    val picker = model.review
    if (picker.selected.isEmpty()) return
    val bytes = picker.selectedBytes()
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
    ) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("${picker.selected.size} para borrar, ${size(bytes)}", style = MaterialTheme.typography.titleMedium)
            DeleteButton(
                picker.selected.size, bytes, !model.working,
                note = "Las que sean de WhatsApp dejarán de verse en ese chat.", onDelete = model::deleteReview,
            )
        }
    }
}
