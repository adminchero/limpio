package app.limpio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.RandomAccessFile

class AppFilesTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private fun file(path: String, size: Long) = File(tmp.root, path).apply {
        parentFile!!.mkdirs()
        RandomAccessFile(this, "rw").use { it.setLength(size) }
    }

    @Test
    fun elServicioSoloAceptaArchivosDentroDeUnaApp() {
        assertTrue(isAppDataFile("/storage/emulated/0/Android/data/org.app/files/a b.mp4"))
        listOf(
            "/storage/emulated/0/Android/data/org.app", "/storage/emulated/0/Android/data/org.app/",
            "/storage/emulated/0/Android/data/org.app/../../../DCIM/a.jpg",
            "/storage/emulated/0/Android/data/sinpunto/a.jpg", "/storage/emulated/0/Android/obb/org.app/a.obb",
            "/storage/emulated/0/DCIM/a.jpg", "/data/data/org.app/a",
        ).forEach { assertFalse(it, isAppDataFile(it)) }
        assertFalse(isPackageName("../org.app"))
    }

    @Test
    fun cuentaTodoPeroListaSoloLosMayores() {
        (1L..5L).forEach { file("app/f$it", it) }
        val files = listAppFiles(File(tmp.root, "app"), limit = 2)
        assertEquals(5, files.count)
        assertEquals(15L, files.bytes)
        assertEquals(listOf(5L, 4L), files.biggest.map { it.size })
    }

    @Test
    fun losAudiosLivianosNoQuedanFueraPorLosVideosPesados() {
        (10L..15L).forEach { file("app/v$it.mp4", it) }
        file("app/nota.ogg", 1)
        val files = listAppFiles(File(tmp.root, "app"), limit = 2)
        assertEquals(listOf("v15.mp4", "v14.mp4", "nota.ogg"), files.biggest.map { File(it.path).name })
    }

    @Test
    fun separaLasRutasPorTipo() {
        val types = byKind(listOf("/a.OGA", "/b.mp4", "/c.jpg", "/d.jpg", "/e"))
        assertEquals("Fotos: 2 · Videos: 1 · Audio: 1 · Otros archivos: 1", types.summary())
        assertEquals(listOf("/a.OGA"), types.toMap()["Audio"])
    }

    @Test
    fun laListaSobreviveAlViajeEntreProcesos() {
        val files = AppFiles(9, 99, listOf(Item("/a/con\ttab y ñ.mp4", 5, 7), Item("/b", 1, 2)))
        assertEquals(files, decodeAppFiles(files.encode()))
        val empty = AppFiles(0, 0, emptyList())
        assertEquals(empty, decodeAppFiles(empty.encode()))
    }

    @Test
    fun encuentraArchivosGrandesFueraDeLaPapelera() {
        val mb = 1024L * 1024
        file("Movies/peli.mp4", 30 * mb)
        file("Android/media/com.whatsapp/v.mp4", 25 * mb)
        file("Movies/corto.mp4", 19 * mb)
        file("Android/data/x.y/a.mp4", 40 * mb)
        file("$TRASH_FOLDER/1/a.mp4", 40 * mb)
        assertEquals(setOf("peli.mp4", "v.mp4"), findBigFiles(tmp.root).map { File(it.path).name }.toSet())
    }

    @Test
    fun agrupaPorTipoConLosApkAparte() {
        val groups = groupByType(listOf(Item("/a.mp4", 5, 0), Item("/b.APK", 50, 0), Item("/c.mp4", 9, 0), Item("/d.db", 1, 0)))
        assertEquals(listOf("Instaladores APK", "Videos", "Otros archivos"), groups.map { it.title })
        assertEquals(listOf(9L, 5L), groups[1].items.map { it.size })
    }
}
