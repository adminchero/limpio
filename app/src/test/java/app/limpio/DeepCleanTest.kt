package app.limpio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class DeepCleanTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val day = 24 * 60 * 60 * 1000L
    private val now = 1000 * day

    private fun file(path: String, size: Int = 1, modified: Long = now - 10 * day) =
        File(tmp.root, path).apply {
            parentFile!!.mkdirs()
            writeBytes(ByteArray(size))
            setLastModified(modified)
        }

    private fun folder(path: String) = File(tmp.root, path).apply { mkdirs() }

    private fun names(junk: Junk, installed: Set<String> = emptySet()) =
        findJunk(tmp.root, installed, now).getValue(junk)
            .map { File(it.path).relativeTo(tmp.root).invariantSeparatorsPath }.toSet()

    @Test
    fun separaApkTemporalesYMiniaturas() {
        file("Download/app.APK")
        file("Download/viejo.tmp")
        file("Download/en_curso.crdownload", modified = now)
        file("Download/foto.jpg")
        file("DCIM/.thumbnails/1.jpg")
        file("DCIM/.thumbnails/.nomedia")
        file(".oculta/otra.apk")
        file("Android/data/x.y/z.apk")

        assertEquals(setOf("Download/app.APK"), names(Junk.APK))
        assertEquals(setOf("Download/viejo.tmp"), names(Junk.TEMPORALES))
        assertEquals(setOf("DCIM/.thumbnails/1.jpg"), names(Junk.MINIATURAS))
    }

    @Test
    fun soloMarcaRestosDeAppsQueNoEstan() {
        file("Android/media/com.fuera/a.jpg", 7)
        file("Android/media/com.dentro/a.jpg")
        file("Android/media/sinpunto/a.jpg")
        assertEquals(setOf("Android/media/com.fuera"), names(Junk.RESTOS, setOf("com.dentro")))
        assertEquals(7L, findJunk(tmp.root, setOf("com.dentro"), now).getValue(Junk.RESTOS).single().size)
    }

    @Test
    fun encuentraCarpetasVaciasSinTocarLasEstandar() {
        folder("Vieja/dentro/mas")
        folder("Music")
        folder("Pictures/album")
        file("Llena/a.txt")
        folder("Llena/hueca")
        assertEquals(setOf("Vieja", "Pictures/album", "Llena/hueca"), names(Junk.VACIAS))
    }

    @Test
    fun noBorraUnaCarpetaQueYaNoEstaVacia() {
        val old = folder("Vieja")
        folder("Vieja/hueca")
        val kept = file("Vieja/nuevo.txt")
        assertFalse(deleteEmptyFolder(old))
        assertTrue(kept.exists())
        assertTrue(deleteEmptyFolder(folder("Otra/x").parentFile!!))
    }

    @Test
    fun elServicioSoloAceptaCarpetasDeApps() {
        assertTrue(isLeftoverPath("/storage/emulated/0/Android/data/com.app.x"))
        listOf(
            "/storage/emulated/0/Android/data", "/storage/emulated/0/Android/data/", "/storage/emulated/0/DCIM",
            "/storage/emulated/0/Android/data/..", "/storage/emulated/0/Android/data/com.x/../../../DCIM",
            "/storage/emulated/0/Android/media/com.x", "/data/data/com.x",
        ).forEach { assertFalse(it, isLeftoverPath(it)) }
    }

    @Test
    fun agrupaWhatsApp() {
        val media = "Android/media/com.whatsapp/WhatsApp/Media"
        file("$media/WhatsApp Images/a.jpg", 5)
        file("$media/WhatsApp Images/Sent/b.jpg", 9)
        file("$media/WhatsApp Images/Sent/.nomedia")
        file("$media/WhatsApp Video/v.mp4", 50)
        file("$media/.Statuses/s.jpg")
        val groups = findWhatsApp(tmp.root)
        assertEquals(listOf("Videos", "Fotos"), groups.map { it.title })
        assertEquals(listOf(9L, 5L), groups[1].items.map { it.size })
    }

    @Test
    fun papeleraMueveYRestauraEnSuLugar() {
        val trash = Trash(tmp.root)
        val photo = file("DCIM/Camera/a.jpg", 5)
        assertTrue(trash.move(photo, now))
        assertFalse(photo.exists())

        val item = trash.groups(now + day).single().items.single()
        assertEquals("DCIM/Camera/a.jpg", trash.originalPath(File(item.path)))
        assertEquals("Se borra en 29 días", trash.groups(now + day).single().note)

        assertTrue(trash.restore(File(item.path)))
        assertEquals(5L, photo.length())
        assertTrue(trash.groups(now).isEmpty())
    }

    @Test
    fun restaurarNoPisaOtroArchivo() {
        val trash = Trash(tmp.root)
        val photo = file("a.jpg", 5)
        trash.move(photo, now)
        file("a.jpg", 8)
        assertTrue(trash.restore(File(trash.groups(now).single().items.single().path)))
        assertEquals(8L, photo.length())
        assertEquals(5L, File(tmp.root, "a (restaurado 1).jpg").length())
    }

    @Test
    fun papeleraSeVaciaALos30Dias() {
        val trash = Trash(tmp.root)
        trash.move(file("vieja.jpg"), now - 30 * day)
        trash.move(file("nueva.jpg"), now - 29 * day)
        trash.purge(now)
        assertEquals("nueva.jpg", trash.originalPath(File(trash.groups(now).single().items.single().path)))
    }

    @Test
    fun leeLosSensoresDeTemperatura() {
        val dump = """
            Cached temperatures:
            	Temperature{mValue=30.0, mType=0, mName=AP, mStatus=0}
            Current temperatures from HAL:
            	Temperature{mValue=42.2, mType=0, mName=AP, mStatus=0}
            	Temperature{mValue=38.9, mType=3, mName=SKIN, mStatus=2}
            	Temperature{mValue=-1.0, mType=9, mName=RARO, mStatus=0}
            Current cooling devices from HAL:
        """.trimIndent()
        assertEquals(listOf("Procesador" to 42.2f, "Superficie" to 38.9f), parseThermal(dump))
    }
}
