package app.limpio

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp

const val WARM_BATTERY = 38f
const val UNUSED_DAYS = 90
private const val MB = 1_000_000L
private const val GB = 1_000_000_000L

/** Recomendación que lleva a [screen], o al detalle de la app [pkg]. [logo] es la app cuyo logo se muestra. */
data class Tip(val screen: Screen, val title: String, val detail: String, val pkg: String? = null, val logo: String? = pkg)

/**
 * [overheated]: Android ya bajó el rendimiento por calor, aunque la batería no esté tan caliente.
 * Primero los problemas y después lo que más ocupa. Como mucho 5, para que se puedan leer.
 */
fun tips(
    analysis: Analysis,
    degrees: Float,
    overheated: Boolean,
    shizukuReady: Boolean,
    auto: Boolean,
    now: Long,
    size: (Long) -> String,
): List<Tip> {
    val problems = buildList {
        if (overheated || degrees >= WARM_BATTERY + 2) add(Tip(
            Screen.CELULAR, "Tu celular está caliente",
            (if (overheated) "Android bajó la velocidad para enfriarlo. " else "La batería está a ${celsius(degrees)}. ") +
                "Déjalo descansar, sobre todo si está cargando.",
        ))
        if (auto && !shizukuReady) add(Tip(
            Screen.CACHE, "La limpieza automática está detenida", "Shizuku está apagado. Ábrelo e inícialo para que siga funcionando.",
        ))
    }
    val apps = analysis.apps.orEmpty()
    val bySize = buildList<Pair<Long, Tip>> {
        val cache = apps.sumOf { it.cache }
        if (cache >= 500 * MB) add(cache to Tip(
            Screen.CACHE, "Borra la caché: ${size(cache)}", "Es seguro: no se pierden cuentas, chats ni fotos.",
        ))
        if (analysis.trash >= 50 * MB) add(analysis.trash to Tip(
            Screen.PAPELERA, "Vacía la papelera: ${size(analysis.trash)}", "Lo que hay dentro todavía ocupa espacio.",
        ))
        val unused = unusedApps(apps, now, UNUSED_DAYS)
        val unusedBytes = unused.sumOf { it.total }
        if (unusedBytes >= 200 * MB) add(unusedBytes to Tip(
            Screen.APPS, "${count(unused.size, "app", "apps")} sin abrir en $UNUSED_DAYS días: ${size(unusedBytes)}",
            "Si ya no las necesitas, desinstálalas.",
        ))
        apps.find { it.pkg == "com.whatsapp" && it.total >= 2 * GB }?.let {
            add(it.total to Tip(Screen.WHATSAPP, "WhatsApp ocupa ${size(it.total)}", "Empieza por los videos recibidos hace más de un año.", logo = it.pkg))
        }
        apps.filter { it.removable && it.pkg != "com.whatsapp" && it.total >= 5 * GB }.maxByOrNull { it.total }?.let {
            add(it.total to Tip(Screen.APPS, "${it.label} ocupa ${size(it.total)}", "Mira qué guarda y borra lo que no necesites.", it.pkg))
        }
        val big = analysis.files?.biggest.orEmpty().take(10).sumOf { it.size }
        if (big >= GB) add(big to Tip(
            Screen.GRANDES, "Tus 10 archivos más grandes suman ${size(big)}", "Suele haber videos que ya viste.",
        ))
    }.sortedByDescending { it.first }.map { it.second }
    return (problems + bySize).take(5)
}

@Composable
fun TipList(tips: List<Tip>, onOpen: (Tip) -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(vertical = 8.dp)) {
            tips.forEach { tip ->
                Row(
                    Modifier.fillMaxWidth().clickable { onOpen(tip) }.padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    if (tip.logo != null) AppIcon(tip.logo) else Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                        Icon(painterResource(tip.screen.icon), contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    }
                    Column(Modifier.weight(1f)) {
                        Text(tip.title, style = MaterialTheme.typography.titleMedium)
                        Text(
                            tip.detail,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Icon(painterResource(R.drawable.ic_expand), contentDescription = null, modifier = Modifier.rotate(-90f))
                }
            }
        }
    }
}
