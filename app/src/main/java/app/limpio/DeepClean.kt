package app.limpio

import java.io.File
import java.util.concurrent.TimeUnit

/** Archivo o carpeta que se puede marcar para borrar. */
data class Item(val path: String, val size: Long, val modified: Long)

/** [safety] y [note] dicen qué tan seguro es borrarlo y qué pasa después. */
data class ItemGroup(
    val key: String,
    val title: String,
    val note: String,
    val items: List<Item>,
    val safety: Safety? = null,
) {
    val size get() = items.sumOf { it.size }
}

/** [direct]: se borra sin pasar por la papelera, porque no contiene nada que valga la pena recuperar. */
enum class Junk(val title: String, val safety: Safety, val note: String, val direct: Boolean) {
    RESTOS("Restos de apps desinstaladas", Safety.REVISA, "Quedaron de apps que ya no tienes. Consérvalos solo si piensas reinstalar una.", false),
    RESTOS_PRIVADOS("Datos de apps desinstaladas", Safety.REVISA, "Ya ninguna app los usa. Consérvalos solo si piensas reinstalar una. Se borran del todo.", true),
    APK("Instaladores APK", Safety.SEGURO, "Las apps siguen funcionando sin ellos. Consérvalos solo si no podrías volver a descargarlos.", false),
    TEMPORALES("Temporales y registros", Safety.SEGURO, "No pasa nada: son archivos de paso con más de un día. Se borran del todo.", true),
    MINIATURAS("Miniaturas", Safety.SEGURO, "No pasa nada: tus fotos no se tocan y la galería las vuelve a crear. Se borran del todo.", true),
    VACIAS("Carpetas vacías", Safety.SEGURO, "No pasa nada, aunque tampoco liberan espacio: es solo orden. Se borran del todo.", true),
}

val APK_EXTENSIONS = setOf("apk", "xapk", "apks", "apkm")
private val TEMP_EXTENSIONS = setOf("tmp", "temp", "log", "crdownload", "part")
private val STANDARD_FOLDERS = setOf(
    "Alarms", "Audiobooks", "DCIM", "Documents", "Download", "Movies", "Music", "Notifications",
    "Pictures", "Podcasts", "Recordings", "Ringtones",
)

fun File.folderSize(): Long = walkTopDown().filter { it.isFile }.sumOf { it.length() }

private fun File.toItem() = Item(path, if (isDirectory) folderSize() else length(), lastModified())

/** Carpetas con nombre de paquete cuya app ya no está. Sin punto en el nombre no se puede saber de quién son. */
fun leftoverFolders(parent: File, installed: Set<String>): List<File> =
    parent.listFiles().orEmpty()
        .filter { it.isDirectory && '.' in it.name && !it.name.startsWith(".") && it.name !in installed }

/** Evita que el servicio con permisos de ADB borre algo que no sea una carpeta de Android/data u obb. */
fun isLeftoverPath(path: String) =
    Regex("/storage/emulated/\\d+/Android/(data|obb)/[A-Za-z0-9_]+(\\.[A-Za-z0-9_-]+)+").matches(path)

fun findJunk(root: File, installed: Set<String>, now: Long, onFile: () -> Unit = {}): Map<Junk, List<Item>> {
    val found = Junk.entries.associateWith { mutableListOf<Item>() }
    found.getValue(Junk.RESTOS) += leftoverFolders(File(root, "Android/media"), installed).map { it.toItem() }

    /** Devuelve true si dentro no hay ningún archivo. */
    fun visit(dir: File): Boolean {
        val children = dir.listFiles() ?: return false
        val emptyFolders = mutableListOf<File>()
        var hasContent = false
        for (child in children) {
            onFile()
            val extension = child.extension.lowercase()
            when {
                !child.isDirectory -> {
                    hasContent = true
                    if (extension in APK_EXTENSIONS) found.getValue(Junk.APK) += child.toItem()
                    if (extension in TEMP_EXTENSIONS && now - child.lastModified() > TimeUnit.DAYS.toMillis(1)) {
                        found.getValue(Junk.TEMPORALES) += child.toItem()
                    }
                }
                child.name == ".thumbnails" -> {
                    hasContent = true
                    // Los archivos ocultos de esta carpeta son de control de Android.
                    child.walkTopDown().filter { it.isFile && !it.name.startsWith(".") }
                        .mapTo(found.getValue(Junk.MINIATURAS)) { it.toItem() }
                }
                child.name.startsWith(".") || (dir == root && child.name == "Android") -> hasContent = true
                visit(child) ->
                    if (dir == root && child.name in STANDARD_FOLDERS) hasContent = true else emptyFolders += child
                else -> hasContent = true
            }
        }
        val isEmpty = !hasContent
        if (!isEmpty || dir == root) emptyFolders.mapTo(found.getValue(Junk.VACIAS)) { it.toItem() }
        // Una carpeta estándar no se borra, pero las vacías que tenga dentro sí.
        else if (dir.parentFile == root && dir.name in STANDARD_FOLDERS) {
            emptyFolders.mapTo(found.getValue(Junk.VACIAS)) { it.toItem() }
        }
        return isEmpty
    }
    visit(root)
    return found
}

/** Borra una carpeta solo si sigue sin archivos dentro. */
fun deleteEmptyFolder(folder: File): Boolean {
    folder.walkBottomUp().filter { it.isDirectory }.forEach { it.delete() }
    return !folder.exists()
}

/** Borrar un archivo no borra el mensaje, pero ya no se podrá abrir desde el chat. */
private val WHATSAPP_FOLDERS = mapOf(
    "Images" to Triple("Fotos", Safety.REVISA, "Dejan de verse en el chat. Las cadenas y memes sobran; guarda antes las personales."),
    "Video" to Triple("Videos", Safety.REVISA, "Suele ser lo que más espacio libera. Los reenviados sobran; los personales no se recuperan."),
    "Audio" to Triple("Audios", Safety.REVISA, "Música y audios que te enviaron. Ya no podrás oírlos desde el chat."),
    "Voice Notes" to Triple("Notas de voz", Safety.REVISA, "Las antiguas rara vez se vuelven a oír. Si alguna te importa, consérvala."),
    "Documents" to Triple("Documentos", Safety.CUIDADO, "Puede haber facturas, contratos o tareas. Ábrelos uno por uno antes de borrar."),
    "Animated Gifs" to Triple("GIF", Safety.SEGURO, "No pierdes nada importante: solo dejan de verse en el chat."),
    "Profile Photos" to Triple("Fotos de perfil", Safety.SEGURO, "Son copias. No cambia tu foto ni la de tus contactos."),
    "Video Notes" to Triple("Notas de video", Safety.REVISA, "Son videos cortos grabados en el chat. Mira si alguno te importa."),
    "Stickers" to Triple("Stickers", Safety.REVISA, "Ocupan muy poco. Puede que alguno desaparezca de tus favoritos."),
    "WallPaper" to Triple("Fondos de chat", Safety.SEGURO, "Como mucho, tendrás que volver a elegir el fondo de tus chats."),
)

/** [sent]: solo enviados o solo recibidos; null, todos. */
data class FileFilter(val days: Int = 0, val minBytes: Long = 0, val sent: Boolean? = null) {
    fun matches(item: Item, now: Long) =
        now - item.modified >= TimeUnit.DAYS.toMillis(days.toLong()) && item.size >= minBytes &&
            (sent == null || sent == ("/Sent/" in item.path))
}

fun findWhatsApp(root: File, onFile: () -> Unit = {}): List<ItemGroup> =
    listOf(
        "Android/media/com.whatsapp/WhatsApp/Media" to "WhatsApp",
        "Android/media/com.whatsapp.w4b/WhatsApp Business/Media" to "WhatsApp Business",
        "WhatsApp/Media" to "WhatsApp (carpeta antigua)",
    ).flatMap { (path, app) ->
        File(root, path).listFiles().orEmpty().filter { it.isDirectory && !it.name.startsWith(".") }.map { folder ->
            val name = folder.name.removePrefix("WhatsApp Business ").removePrefix("WhatsApp ")
            val items = folder.walkTopDown().onEach { onFile() }
                .filter { it.isFile && !it.name.startsWith(".") }
                .map { it.toItem() }.sortedByDescending { it.size }.toList()
            val (title, safety, note) = WHATSAPP_FOLDERS[name]
                ?: Triple(name, Safety.REVISA, "Limpio no conoce esta carpeta. Abre algunos archivos antes de decidir.")
            ItemGroup(folder.path, if (app == "WhatsApp") title else "$title · $app", note, items, safety)
        }
    }.filter { it.items.isNotEmpty() }.sortedByDescending { it.size }
