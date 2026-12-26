package app.limpio

import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp

/** Cuánto cuidado hay que tener al borrar en una sección. */
enum class Safety(val label: String, @param:DrawableRes val icon: Int) {
    SEGURO("Seguro de borrar", R.drawable.ic_check),
    REVISA("Revisa antes de borrar", R.drawable.ic_info),
    CUIDADO("Borra con cuidado", R.drawable.ic_warning),
}

/** [brief] dice qué pasa al borrar y [worth], si vale la pena; se ven siempre arriba de la sección. [help] son preguntas y respuestas que se abren aparte. */
enum class Screen(
    val title: String,
    val section: String,
    @param:DrawableRes val icon: Int,
    val help: List<Pair<String, String>>,
    val safety: Safety? = null,
    val brief: String = "",
    val worth: String = "",
) {
    INICIO(
        "Inicio", "Revisar", R.drawable.ic_home,
        listOf(
            "¿Qué significa la barra de colores?" to "Cada color es un tipo de contenido. La parte gris clara del final es el espacio libre.",
            "¿Qué es \"Sistema y resto\"?" to "Android, sus archivos internos y lo que ninguna app puede medir. No se puede borrar.",
            "¿Cuánto espacio libre conviene tener?" to "Al menos un 10 %. Con menos, el celular puede ir lento, y fallar las actualizaciones o las fotos nuevas.",
            "¿De dónde salen las recomendaciones?" to "De medir tu celular, sin enviar nada a internet. Limpio nunca borra nada sin que lo pidas, salvo la limpieza automática de caché si la activas y lo que cumple $TRASH_DAYS días en la papelera.",
        ),
    ),
    CELULAR(
        "Mi celular", "Revisar", R.drawable.ic_phone,
        listOf(
            "¿Qué temperatura es normal?" to "En la batería, hasta unos 38 °C con uso normal. Entre 38 y 42 °C está caliente; más de eso, conviene dejarlo descansar.",
            "¿Cómo lo enfrío?" to "Desconecta el cargador, quita la funda, cierra juegos y videos y aléjalo del sol. No lo metas al refrigerador: la humedad lo daña.",
            "¿Qué es la capacidad estimada?" to "Cuánta carga guarda hoy tu batería. Si es mucho menor que la de fábrica, está gastada. Es un cálculo aproximado y varía: míralo varias veces, mejor con más del 50 % de carga.",
        ),
    ),
    HISTORIAL(
        "Historial", "Revisar", R.drawable.ic_history,
        listOf(
            "¿Qué cuenta como liberado?" to "Solo lo que ya no ocupa espacio. Lo que está en la papelera se suma cuando se borra del todo.",
            "¿Para qué sirve ver qué apps crecen?" to "Para descubrir cuál llena tu celular. Suelen ser las de chats y videos, que guardan todo lo que ves.",
        ),
    ),
    AVISOS(
        "Avisos", "Revisar", R.drawable.ic_bell,
        listOf(
            "¿Gastan batería?" to "Muy poco. Limpio revisa cada media hora más o menos, y solo si el celular ya está despierto.",
            "¿Por qué se apaga Shizuku?" to "Android lo detiene cada vez que reinicias el celular. Hay que abrirlo e iniciarlo otra vez.",
        ),
    ),
    ACTUALIZAR(
        "Actualizaciones", "Revisar", R.drawable.ic_update,
        listOf(
            "¿Cómo se actualiza?" to "Toca Actualizar. Con Shizuku activo tarda unos segundos y, además, Limpio se actualiza solo una vez al día, si hay Wi-Fi y no lo estás usando. Sin Shizuku, te avisa.",
            "¿Se pierden mis ajustes?" to "No. Se conservan los ajustes, el historial, los permisos y la papelera.",
            "¿Qué envía por internet?" to "Nada de tu celular. Limpio solo usa internet para buscar y descargar sus versiones.",
        ),
    ),
    ARCHIVOS(
        "Explorador", "Archivos", R.drawable.ic_files,
        listOf(
            "¿Cómo muevo o copio algo?" to "Mantenlo presionado, toca Mover o Copiar, abre la carpeta de destino y toca el botón de abajo.",
            "¿Qué pasa si borro algo?" to "Va a la papelera $TRASH_DAYS días, salvo que elijas \"Borrar del todo\" o que esté en una tarjeta SD o un USB.",
            "¿Cómo veo qué carpeta ocupa más?" to "En los tres puntos, toca \"Ver cuánto ocupa cada carpeta\". Se ordenan de la más pesada a la más liviana.",
            "¿Por qué no puedo abrir Android/data?" to "Android la cierra a todas las apps. Con Shizuku, puedes ver lo que guarda cada una en Aplicaciones.",
            "¿Qué no debo tocar?" to "Las carpetas que no reconozcas dentro de Android. Limpio no deja mover ni borrar las principales.",
        ),
    ),
    CACHE(
        "Caché", "Limpiar", R.drawable.ic_bolt,
        listOf(
            "¿Qué es la caché?" to "Copias temporales que guardan las apps para abrir más rápido, como miniaturas y páginas ya vistas.",
            "¿Pierdo algo?" to "No se borran tus cuentas, chats, fotos ni partidas. Las apps pueden tardar un poco más la primera vez que las abras.",
            "¿Por qué vuelve a llenarse?" to "Es normal: las apps la crean de nuevo al usarlas. No hace falta borrarla todos los días; basta cuando falte espacio.",
            "¿Por qué no llega a cero?" to "Android conserva la parte que las apps están usando en ese momento.",
            "¿Qué es Shizuku?" to "Una app gratuita que da a Limpio permiso para borrar la caché de todas las apps a la vez. Android no lo permite a una app normal.",
        ),
        Safety.SEGURO, "no se tocan tus cuentas, chats ni fotos.",
        "Hazlo solo cuando falte espacio: las apps la vuelven a llenar.",
    ),
    PROFUNDA(
        "Limpieza profunda", "Limpiar", R.drawable.ic_sweep,
        listOf(
            "¿Qué son los restos de apps?" to "Carpetas que quedaron de apps que ya desinstalaste. Si piensas reinstalar una, puede que ahí estén sus datos.",
            "¿Qué es un APK?" to "El instalador de una app. Cuando la app ya está instalada, no hace falta. Consérvalo si no podrías volver a descargarlo.",
            "¿Y las miniaturas?" to "Versiones pequeñas de tus fotos que usa la galería. Tus fotos no se tocan y la galería las crea de nuevo.",
        ),
        Safety.REVISA, "el celular sigue igual. Mira los restos de apps antes de marcarlos.",
        "Conviene una vez al mes. Si no lo haces, no pasa nada: solo ocupa espacio.",
    ),
    GRANDES(
        "Archivos grandes", "Limpiar", R.drawable.ic_folder,
        listOf(
            "¿Por dónde empiezo?" to "Por los videos: pocos archivos suelen ocupar casi todo. Tócalos para verlos antes de decidir.",
            "¿Qué hay en \"Otros archivos\"?" to "Copias de seguridad, archivos comprimidos y datos de apps. Si no reconoces uno, déjalo.",
        ),
        Safety.REVISA, "el celular sigue igual, pero son archivos tuyos. Ábrelos si no recuerdas qué son.",
        "Es lo que más espacio libera en menos tiempo.",
    ),
    FOTOS(
        "Fotos", "Limpiar", R.drawable.ic_photo,
        listOf(
            "¿Parecidas es lo mismo que iguales?" to "No. Pueden ser varias tomas seguidas, la misma foto en menor calidad o comprobantes con el mismo diseño y datos distintos.",
            "¿Cómo sabe cuál es la mejor?" to "Pone primero la de mayor resolución. No sabe en cuál salió mejor la gente: eso decídelo tú.",
            "¿Y si me equivoco?" to "Van a la papelera $TRASH_DAYS días, salvo que elijas \"Borrar del todo\".",
        ),
        Safety.REVISA, "van a la papelera $TRASH_DAYS días. Limpio compara imágenes, pero no sabe cuáles te importan.",
        "Es opcional. Empieza por las capturas antiguas, que casi nunca se vuelven a usar.",
    ),
    DESLIZAR(
        "Revisar deslizando", "Limpiar", R.drawable.ic_swipe,
        listOf(
            "¿Cuándo se borran?" to "Cuando tocas Borrar abajo y lo confirmas. Antes puedes deshacer, o mantener presionada una marcada para conservarla.",
            "¿Vuelven a salir las que conservo?" to "No, así puedes seguir otro día donde te quedaste. Para verlas otra vez, toca \"Mostrar también las conservadas\".",
            "¿Puedo verla en grande?" to "Sí, tócala para abrirla.",
        ),
        Safety.REVISA, "van a la papelera $TRASH_DAYS días.",
        "Sirve para ordenar de a poco: unas cuantas fotos cada vez.",
    ),
    COMPRIMIR(
        "Comprimir", "Ahorrar sin borrar", R.drawable.ic_compress,
        listOf(
            "¿Se nota la diferencia?" to "En la pantalla, casi nada. Puede notarse al ampliar mucho, imprimir o editar. Prueba primero con un par.",
            "¿Qué se conserva?" to "La resolución, el nombre, la fecha y la carpeta. Las fotos conservan también su ubicación; en los videos podría perderse.",
            "¿Por qué no aumenta mi espacio libre?" to "Los originales esperan $TRASH_DAYS días en la papelera. Mira el resultado y, si te gusta, vacíala.",
            "¿Por qué no salen todos mis archivos?" to "Solo salen fotos JPG de más de 1 MB y videos MP4 de más de 10 MB que puedan bajar bastante. Los de WhatsApp ya vienen comprimidos.",
        ),
    ),
    WHATSAPP(
        "WhatsApp", "Limpiar", R.drawable.ic_chat,
        listOf(
            "¿Se borran mis mensajes?" to "No, solo los archivos. El mensaje sigue en el chat, pero su foto o video dejará de abrirse.",
            "¿Puedo volver a descargarlos?" to "No cuentes con eso: WhatsApp guarda los archivos en sus servidores por poco tiempo.",
            "¿Qué conviene borrar primero?" to "Usa los filtros: recibidos, con más de un año y de más de 1 MB. Suelen ser videos y cadenas que ya nadie mira.",
        ),
        Safety.REVISA, "dejará de verse en tus chats.",
        "Vale la pena si ocupa varios GB. Tus mensajes de texto no se tocan.",
    ),
    DUPLICADOS(
        "Duplicados", "Limpiar", R.drawable.ic_copy,
        listOf(
            "¿Cómo sabe que son iguales?" to "Compara el contenido completo, no el nombre. Si cambia un solo dato, no aparece aquí.",
            "¿Me puedo quedar sin ninguna?" to "No. Limpio no deja marcar la última copia.",
        ),
        Safety.SEGURO, "no pierdes nada: son idénticas y siempre queda una.",
        "Recomendado: ocupan espacio sin aportar nada.",
    ),
    APPS(
        "Aplicaciones", "Limpiar", R.drawable.ic_apps,
        listOf(
            "¿Qué se pierde al desinstalar?" to "La app y todo lo que guarda en el celular. Lo que esté en tu cuenta en internet se conserva.",
            "¿Cuáles debo revisar con más cuidado?" to "Las de códigos de acceso, billeteras de criptomonedas y chats, y los juegos sin cuenta. Haz antes una copia desde la propia app.",
            "¿Por qué no están las del sistema?" to "Quitarlas puede dejar el celular inestable.",
        ),
        Safety.CUIDADO, "se va con todos sus datos y no pasa por la papelera.",
        "Recomendado con las que no abres hace meses y no guardan nada tuyo.",
    ),
    PAPELERA(
        "Papelera", "Recuperar", R.drawable.ic_trash,
        listOf(
            "¿Por qué no aumenta mi espacio libre?" to "Lo que está aquí sigue ocupando espacio. Se libera al borrarlo de la papelera o a los $TRASH_DAYS días.",
            "¿Qué no llega aquí?" to "La caché, las apps desinstaladas, los temporales, las miniaturas y los archivos de Android/data.",
        ),
        Safety.CUIDADO, "ya no se puede recuperar.",
        "Vacíala cuando necesites el espacio. Si no, se borra sola a los $TRASH_DAYS días.",
    ),
}

@Composable
fun SafetyLabel(safety: Safety) {
    val colors = MaterialTheme.colorScheme
    val color = when (safety) {
        Safety.SEGURO -> colors.primary
        Safety.REVISA -> colors.tertiary
        Safety.CUIDADO -> colors.error
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Icon(painterResource(safety.icon), contentDescription = null, tint = color, modifier = Modifier.size(18.dp))
        Text(safety.label, color = color, style = MaterialTheme.typography.labelLarge)
    }
}

/** Dice de un vistazo si es seguro borrar en esta sección y si hace falta. Al tocarlo abre la explicación. */
@Composable
fun SafetyNote(safety: Safety, brief: String, worth: String, onMore: () -> Unit) {
    Surface(onClick = onMore, color = MaterialTheme.colorScheme.surfaceContainer, shape = RoundedCornerShape(16.dp)) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SafetyLabel(safety)
            Text("Si lo borras: $brief")
            Text("¿Vale la pena? $worth")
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
                Icon(painterResource(screen.icon), contentDescription = null, tint = MaterialTheme.colorScheme.primary)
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
