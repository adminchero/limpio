package app.limpio

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Cuánto cuidado hay que tener al borrar en una sección. */
enum class Safety(val label: String, @param:DrawableRes val icon: Int) {
    SEGURO("Seguro de borrar", R.drawable.ic_check),
    REVISA("Revisa antes de borrar", R.drawable.ic_info),
    CUIDADO("Con cuidado", R.drawable.ic_warning),
}

/** [brief] se ve siempre arriba de la sección; [help] son preguntas y respuestas que se abren aparte. */
enum class Screen(
    val title: String,
    val section: String,
    @param:DrawableRes val icon: Int,
    val color: Color,
    val help: List<Pair<String, String>>,
    val safety: Safety? = null,
    val brief: String = "",
) {
    INICIO(
        "Inicio", "Revisar", R.drawable.ic_home, Color(0xFF0B6E63),
        listOf(
            "¿Qué significa la barra de colores?" to "Cada color es un tipo de contenido. La parte gris clara del final es el espacio libre.",
            "¿Qué es \"Sistema y resto\"?" to "Android, sus archivos internos y lo que ninguna app puede medir. No se puede borrar.",
            "¿Cuánto espacio libre conviene tener?" to "Al menos un 10 %. Con menos, el celular puede ir lento, y fallar las actualizaciones o las fotos nuevas.",
            "¿De dónde salen las recomendaciones?" to "De medir tu celular, sin enviar nada a internet. Limpio nunca borra nada sin que lo pidas, salvo la limpieza automática de caché si la activas y lo que cumple $TRASH_DAYS días en la papelera.",
        ),
    ),
    CELULAR(
        "Mi celular", "Revisar", R.drawable.ic_phone, Color(0xFF4A6572),
        listOf(
            "¿Qué temperatura es normal?" to "En la batería, hasta unos 38 °C con uso normal. Entre 38 y 42 °C está caliente; más de eso, conviene dejarlo descansar.",
            "¿Cómo lo enfrío?" to "Desconecta el cargador, quita la funda, cierra juegos y videos y aléjalo del sol. No lo metas al refrigerador: la humedad lo daña.",
            "¿Qué es la capacidad estimada?" to "Cuánta carga guarda hoy tu batería. Si es mucho menor que la de fábrica, está gastada. Es un cálculo aproximado y varía: míralo varias veces, mejor con más del 50 % de carga.",
        ),
    ),
    HISTORIAL(
        "Historial", "Revisar", R.drawable.ic_history, Color(0xFF6750A4),
        listOf(
            "¿Qué cuenta como liberado?" to "Solo lo que ya no ocupa espacio. Lo que está en la papelera se suma cuando se borra del todo.",
            "¿Para qué sirve ver qué apps crecen?" to "Para descubrir cuál llena tu celular. Suelen ser las de chats y videos, que guardan todo lo que ves.",
        ),
    ),
    AVISOS(
        "Avisos", "Revisar", R.drawable.ic_bell, Color(0xFFB3541E),
        listOf(
            "¿Gastan batería?" to "Muy poco. Limpio revisa cada media hora más o menos, y solo si el celular ya está despierto.",
            "¿Por qué se apaga Shizuku?" to "Android lo detiene cada vez que reinicias el celular. Hay que abrirlo e iniciarlo otra vez.",
        ),
    ),
    ACTUALIZAR(
        "Actualizaciones", "Revisar", R.drawable.ic_update, Color(0xFF00658A),
        listOf(
            "¿Cómo se actualiza?" to "Una vez al día, si hay Wi-Fi, Limpio busca su versión nueva en GitHub y la instala cuando no la estás usando.",
            "¿Se pierden mis ajustes?" to "No. Se conservan los ajustes, el historial, los permisos y la papelera.",
            "¿Qué envía por internet?" to "Nada de tu celular. Limpio solo usa internet para buscar y descargar sus versiones.",
        ),
    ),
    CACHE(
        "Caché", "Limpiar", R.drawable.ic_bolt, Color(0xFFA15C00),
        listOf(
            "¿Qué es la caché?" to "Copias temporales que guardan las apps para abrir más rápido, como miniaturas y páginas ya vistas.",
            "¿Pierdo algo?" to "No se borran tus cuentas, chats, fotos ni partidas. Las apps pueden tardar un poco más la primera vez que las abras.",
            "¿Por qué vuelve a llenarse?" to "Es normal: las apps la crean de nuevo al usarlas. No hace falta borrarla todos los días; basta cuando falte espacio.",
            "¿Por qué no llega a cero?" to "Android conserva la parte que las apps están usando en ese momento.",
            "¿Qué es Shizuku?" to "Una app gratuita que da a Limpio permiso para borrar la caché de todas las apps a la vez. Android no lo permite a una app normal.",
        ),
        Safety.SEGURO, "Son archivos temporales. No se tocan tus cuentas, chats ni fotos.",
    ),
    PROFUNDA(
        "Limpieza profunda", "Limpiar", R.drawable.ic_sweep, Color(0xFF2E7D5B),
        listOf(
            "¿Qué son los restos de apps?" to "Carpetas que quedaron de apps que ya desinstalaste. Si piensas reinstalar una, puede que ahí estén sus datos.",
            "¿Qué es un APK?" to "El instalador de una app. Cuando la app ya está instalada, no hace falta. Consérvalo si no podrías volver a descargarlo.",
            "¿Y las miniaturas?" to "Versiones pequeñas de tus fotos que usa la galería. Tus fotos no se tocan y la galería las crea de nuevo.",
        ),
        Safety.REVISA, "Son sobras de apps y del sistema. Mira los instaladores y los restos antes de marcarlos.",
    ),
    GRANDES(
        "Archivos grandes", "Limpiar", R.drawable.ic_folder, Color(0xFF3568B8),
        listOf(
            "¿Por dónde empiezo?" to "Por los videos: pocos archivos suelen ocupar casi todo. Usa \"Abrir\" para verlos antes de decidir.",
            "¿Qué hay en \"Otros archivos\"?" to "Copias de seguridad, archivos comprimidos y datos de apps. Si no reconoces uno, déjalo.",
        ),
        Safety.REVISA, "Son archivos tuyos. Ábrelos si no recuerdas qué son.",
    ),
    FOTOS(
        "Fotos", "Limpiar", R.drawable.ic_photo, Color(0xFFA8437A),
        listOf(
            "¿Parecidas es lo mismo que iguales?" to "No. Pueden ser varias tomas seguidas, la misma foto en menor calidad o comprobantes con el mismo diseño y datos distintos.",
            "¿Cómo sabe cuál es la mejor?" to "Pone primero la de mayor resolución. No sabe en cuál salió mejor la gente: eso decídelo tú.",
            "¿Y si me equivoco?" to "Van a la papelera $TRASH_DAYS días, salvo que elijas \"Borrar del todo\".",
        ),
        Safety.REVISA, "Limpio compara imágenes, pero no sabe cuáles te importan.",
    ),
    WHATSAPP(
        "WhatsApp", "Limpiar", R.drawable.ic_chat, Color(0xFF1B7F4B),
        listOf(
            "¿Se borran mis mensajes?" to "No, solo los archivos. El mensaje sigue en el chat, pero su foto o video dejará de abrirse.",
            "¿Puedo volver a descargarlos?" to "No cuentes con eso: WhatsApp guarda los archivos en sus servidores por poco tiempo.",
            "¿Qué conviene borrar primero?" to "Usa los filtros: recibidos, con más de un año y de más de 1 MB. Suelen ser videos y cadenas que ya nadie mira.",
        ),
        Safety.REVISA, "Lo que borres dejará de verse en tus chats.",
    ),
    DUPLICADOS(
        "Duplicados", "Limpiar", R.drawable.ic_copy, Color(0xFF5B6ABF),
        listOf(
            "¿Cómo sabe que son iguales?" to "Compara el contenido completo, no el nombre. Si cambia un solo dato, no aparece aquí.",
            "¿Me puedo quedar sin ninguna?" to "No. Limpio no deja marcar la última copia.",
        ),
        Safety.SEGURO, "Son copias idénticas y siempre queda una.",
    ),
    APPS(
        "Aplicaciones", "Limpiar", R.drawable.ic_apps, Color(0xFF2B7494),
        listOf(
            "¿Qué se pierde al desinstalar?" to "La app y todo lo que guarda en el celular. Lo que esté en tu cuenta en internet se conserva.",
            "¿Cuáles debo revisar con más cuidado?" to "Las de códigos de acceso, billeteras de criptomonedas y chats, y los juegos sin cuenta. Haz antes una copia desde la propia app.",
            "¿Por qué no están las del sistema?" to "Quitarlas puede dejar el celular inestable.",
        ),
        Safety.CUIDADO, "Se borran con todos sus datos y no pasan por la papelera.",
    ),
    PAPELERA(
        "Papelera", "Recuperar", R.drawable.ic_trash, Color(0xFF9A4B4B),
        listOf(
            "¿Por qué no aumenta mi espacio libre?" to "Lo que está aquí sigue ocupando espacio. Se libera al borrarlo de la papelera o a los $TRASH_DAYS días.",
            "¿Qué no llega aquí?" to "La caché, las apps desinstaladas, los temporales, las miniaturas y los archivos de Android/data.",
        ),
    ),
}

@Composable
fun IconBadge(@DrawableRes icon: Int, color: Color, size: Dp = 40.dp) {
    Box(Modifier.size(size).background(color, RoundedCornerShape(size * 0.3f)), contentAlignment = Alignment.Center) {
        Icon(painterResource(icon), contentDescription = null, tint = Color.White, modifier = Modifier.size(size * 0.6f))
    }
}

/** Dice de un vistazo si es seguro borrar en esta sección. Al tocarlo abre la explicación. */
@Composable
fun SafetyNote(safety: Safety, brief: String, onMore: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val (container, content) = when (safety) {
        Safety.SEGURO -> colors.secondaryContainer to colors.onSecondaryContainer
        Safety.REVISA -> colors.tertiaryContainer to colors.onTertiaryContainer
        Safety.CUIDADO -> colors.errorContainer to colors.onErrorContainer
    }
    Surface(onClick = onMore, color = container, contentColor = content, shape = MaterialTheme.shapes.medium) {
        Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Icon(painterResource(safety.icon), contentDescription = null)
            Column {
                Text(safety.label, style = MaterialTheme.typography.titleMedium)
                Text(brief, style = MaterialTheme.typography.bodyMedium)
                Text("Más información", Modifier.padding(top = 8.dp), style = MaterialTheme.typography.labelLarge)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HelpSheet(screen: Screen, onClose: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onClose) {
        Column(
            Modifier.verticalScroll(rememberScrollState()).navigationBarsPadding().padding(horizontal = 24.dp).padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                IconBadge(screen.icon, screen.color)
                Text(screen.title, style = MaterialTheme.typography.headlineSmall)
            }
            screen.help.forEach { (question, answer) ->
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(question, style = MaterialTheme.typography.titleMedium)
                    Text(answer, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}
