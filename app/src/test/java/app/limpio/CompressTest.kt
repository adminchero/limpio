package app.limpio

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer

class CompressTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private fun file(path: String, bytes: ByteArray) =
        File(tmp.root, path).apply { parentFile!!.mkdirs(); writeBytes(bytes) }

    private fun bytes(vararg values: Int) = ByteArray(values.size) { values[it].toByte() }

    private fun box(type: String, content: ByteArray) =
        ByteBuffer.allocate(8 + content.size).putInt(8 + content.size).put(type.toByteArray()).put(content).array()

    @Test
    fun conservaLosDatosDeLaFoto() {
        val exif = bytes(0xFF, 0xE1, 0, 12) + "Exif".toByteArray() + bytes(0, 0, 1, 2, 3, 4)
        val jfif = bytes(0xFF, 0xE0, 0, 4, 9, 9)
        val image = bytes(0xFF, 0xDA, 0, 2) + ByteArray(20)
        val start = bytes(0xFF, 0xD8)
        val new = start + jfif + bytes(0xFF, 0xDA, 7)
        assertArrayEquals(start + exif + jfif + bytes(0xFF, 0xDA, 7), withExif(start + jfif + exif + image, new))
        assertArrayEquals(new, withExif(start + jfif + image, new))
    }

    @Test
    fun conservaLaFechaDelVideo() {
        // En el original la fecha ocupa 8 bytes y en el nuevo, 4.
        val old = box("mvhd", ByteBuffer.allocate(28).putInt(1 shl 24).putLong(3_900_000_000).putLong(5).putLong(77).array())
        val from = file("a.mp4", box("ftyp", ByteArray(8)) + box("mdat", ByteArray(50)) + box("moov", old))
        val header = box("mvhd", ByteBuffer.allocate(16).putInt(0).putInt(1).putInt(2).putInt(77).array())
        val to = file("b.mp4", box("ftyp", ByteArray(8)) + box("moov", box("free", ByteArray(3)) + header) + box("mdat", ByteArray(9)))
        val length = to.length()
        assertTrue(copyMovieDate(from, to))
        assertEquals(3_900_000_000, RandomAccessFile(to, "r").use { it.movieDate() })
        assertEquals(length, to.length())
        assertEquals(77, ByteBuffer.wrap(to.readBytes()).getInt(16 + 8 + 11 + 8 + 12))
        assertFalse(copyMovieDate(file("c.mp4", ByteArray(30)), to))
    }

    @Test
    fun alReemplazarElOriginalSePuedeRecuperar() {
        val photo = file("DCIM/a.jpg", ByteArray(100)).apply { setLastModified(1_600_000_000_000) }
        val new = file("DCIM/.limpio-a.jpg.tmp", ByteArray(40))
        val trash = Trash(tmp.root)
        assertTrue(trash.replace(photo, new, 5))
        assertEquals(40, photo.length())
        assertEquals(1_600_000_000_000, photo.lastModified())
        assertFalse(new.exists())
        assertTrue(trash.restore(File(trash.groups(5).single().items.single().path)))
        assertEquals(100, File(tmp.root, "DCIM/a (restaurado 1).jpg").length())
    }

    @Test
    fun siFallaElReemplazoElOriginalVuelveASuLugar() {
        val photo = file("DCIM/a.jpg", ByteArray(100))
        assertFalse(Trash(tmp.root).replace(photo, File(tmp.root, "DCIM/no-existe.tmp"), 5))
        assertEquals(100, photo.length())
    }

    @Test
    fun soloEligeFotosYVideosPesadosFueraDeWhatsApp() {
        val big = ByteArray(1_000_000)
        file("DCIM/si.jpg", big); file("DCIM/pequena.jpg", ByteArray(10)); file("DCIM/no.png", big)
        file("DCIM/corto.mp4", big); file("DCIM/largo.mp4", ByteArray(10_000_000))
        file("Android/media/com.whatsapp/x.jpg", big); file("$TRASH_FOLDER/1/x.jpg", big)
        assertEquals(setOf("si.jpg", "largo.mp4"), findCompressible(tmp.root).map { File(it.path).name }.toSet())
    }

    @Test
    fun soloReemplazaSiBajaBastante() {
        assertTrue(worthReplacing(1000, 800))
        assertFalse(worthReplacing(1000, 801))
        assertFalse(worthReplacing(1000, 0))
        assertEquals(4_976_640, targetBitrate(1920 * 1080, 30.0))
    }
}
