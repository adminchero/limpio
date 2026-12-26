package app.limpio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class StorageTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private fun file(path: String, size: Int) =
        File(tmp.root, path).apply { parentFile!!.mkdirs(); writeBytes(ByteArray(size)) }

    @Test
    fun clasificaPorExtension() {
        assertEquals(Kind.FOTOS, Kind.of("IMG.JPG"))
        assertEquals(Kind.VIDEOS, Kind.of("a.b.mp4"))
        assertEquals(Kind.OTROS, Kind.of("sin_extension"))
        assertEquals(Kind.OTROS, Kind.of("mp4"))
    }

    @Test
    fun noCuentaDosVecesLaCarpetaAndroid() {
        file("DCIM/foto.jpg", 100)
        file("Download/foto2.png", 50)
        file("Android/media/com.whatsapp/video.mp4", 900)
        file("Android/data/x/cache.jpg", 5000)

        val scan = scanFiles(tmp.root)

        assertEquals(mapOf(Kind.FOTOS to 150L), scan.byKind)
        assertEquals(listOf(900L, 100L, 50L), scan.biggest.map { it.size })
    }

    @Test
    fun limitaLosArchivosMasGrandes() {
        (1..10).forEach { file("f$it.bin", it) }
        assertEquals(listOf(10L, 9L, 8L), scanFiles(tmp.root, 3).biggest.map { it.size })
    }

    @Test
    fun decideCuandoLimpiar() {
        val day = 24 * 60 * 60 * 1000L
        val now = 100 * day
        val roomy = Space(total = 100, free = 50)
        val full = Space(total = 100, free = 9)
        assertTrue(cleaningDue(now, 0, roomy))
        assertTrue(cleaningDue(now, now - 7 * day, roomy))
        assertFalse(cleaningDue(now, now - 6 * day, roomy))
        assertTrue(cleaningDue(now, now - day, full))
        assertFalse(cleaningDue(now, now - day / 2, full))
    }
}
