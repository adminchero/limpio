package app.limpio

import java.io.File
import java.util.concurrent.TimeUnit

/** Archivo o carpeta que se puede marcar para borrar. */
data class Item(val path: String, val size: Long, val modified: Long)

data class ItemGroup(val key: String, val title: String, val note: String, val items: List<Item>) {
    val size get() = items.sumOf { it.size }
}

/** [direct]: se borra sin pasar por la papelera, porque no contiene nada que valga la pena recuperar. */
enum class Junk(val title: String, val note: String, val direct: Boolean) {
    RESTOS("Restos de apps desinstaladas", "Archivos que dejaron en Android/media", false),
    RESTOS_PRIVADOS("Datos de apps desinstaladas", "Carpetas en Android/data y obb. Se borran del todo", true),
    APK("Instaladores APK", "La app instalada sigue funcionando sin su instalador", false),
    TEMPORALES("Temporales y registros", "Con más de un día. Se borran del todo", true),
    MINIATURAS("Miniaturas", "La galería las vuelve a crear. Se borran del todo", true),
    VACIAS("Carpetas vacías", "Se borran del todo", true),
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

fun findJunk(root: File, installed: Set<String>, now: Long): Map<Junk, List<Item>> {
    val found = Junk.entries.associateWith { mutableListOf<Item>() }
    found.getValue(Junk.RESTOS) += leftoverFolders(File(root, "Android/media"), installed).map { it.toItem() }

    /** Devuelve true si dentro no hay ningún archivo. */
    fun visit(dir: File): Boolean {
        val children = dir.listFiles() ?: return false
        val emptyFolders = mutableListOf<File>()
        var hasContent = false
        for (child in children) {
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

private val WHATSAPP_NAMES = mapOf(
    "Images" to "Fotos", "Video" to "Videos", "Audio" to "Audios", "Voice Notes" to "Notas de voz",
    "Documents" to "Documentos", "Animated Gifs" to "GIF", "Profile Photos" to "Fotos de perfil",
    "Video Notes" to "Notas de video", "Stickers" to "Stickers",
)

/** [sent]: solo enviados o solo recibidos; null, todos. */
data class FileFilter(val days: Int = 0, val minBytes: Long = 0, val sent: Boolean? = null) {
    fun matches(item: Item, now: Long) =
        now - item.modified >= TimeUnit.DAYS.toMillis(days.toLong()) && item.size >= minBytes &&
            (sent == null || sent == ("/Sent/" in item.path))
}

fun findWhatsApp(root: File): List<ItemGroup> =
    listOf(
        "Android/media/com.whatsapp/WhatsApp/Media" to "WhatsApp",
        "Android/media/com.whatsapp.w4b/WhatsApp Business/Media" to "WhatsApp Business",
        "WhatsApp/Media" to "WhatsApp (carpeta antigua)",
    ).flatMap { (path, app) ->
        File(root, path).listFiles().orEmpty().filter { it.isDirectory && !it.name.startsWith(".") }.map { folder ->
            val name = folder.name.removePrefix("WhatsApp Business ").removePrefix("WhatsApp ")
            val items = folder.walkTopDown()
                .filter { it.isFile && !it.name.startsWith(".") }
                .map { it.toItem() }.sortedByDescending { it.size }.toList()
            ItemGroup(folder.path, WHATSAPP_NAMES[name] ?: name, app, items)
        }
    }.filter { it.items.isNotEmpty() }.sortedByDescending { it.size }
