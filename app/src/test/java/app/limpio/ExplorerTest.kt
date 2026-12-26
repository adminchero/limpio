package app.limpio

import kotlinx.coroutines.CancellationException
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class ExplorerTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private fun file(path: String, size: Int = 10) =
        File(tmp.root, path).apply { parentFile!!.mkdirs(); writeBytes(ByteArray(size) { it.toByte() }) }

    private fun entry(name: String, folder: Boolean = false, size: Long = 0, modified: Long = 0) = Entry("/s/$name", folder, size, modified)

    @Test
    fun ordenaConLasCarpetasPrimeroSalvoSiYaSeMidieron() {
        val list = listOf(entry("b.txt", size = 5), entry("Zeta", true), entry("A.jpg", size = 9), entry("alfa", true))
        fun names(sort: Sort, down: Boolean, sizes: Map<String, Long> = emptyMap()) = sortEntries(list, sort, down, sizes).map { it.name }
        assertEquals(listOf("alfa", "Zeta", "A.jpg", "b.txt"), names(Sort.NOMBRE, false))
        assertEquals(listOf("Zeta", "alfa", "b.txt", "A.jpg"), names(Sort.NOMBRE, true))
        assertEquals(listOf("Zeta", "A.jpg", "b.txt", "alfa"), names(Sort.TAMANO, true, mapOf("/s/Zeta" to 20, "/s/alfa" to 1)))
    }

    @Test
    fun noMuestraLaPapeleraNiLosOcultos() {
        file("a.txt"); file(".oculto"); file("$TRASH_FOLDER/1/x")
        assertEquals(listOf("a.txt"), listFolder(tmp.root, false)!!.map { it.name })
        assertEquals(setOf("a.txt", ".oculto"), listFolder(tmp.root, true)!!.map { it.name }.toSet())
        assertEquals(null, listFolder(File(tmp.root, "nada"), true))
        assertEquals(listOf("a.txt"), searchFiles(tmp.root, "", null, true).map { it.name }.filter { it != ".oculto" })
    }

    @Test
    fun nombresLibresYValidos() {
        file("foto.jpg"); file("foto (1).jpg"); File(tmp.root, "v1.0").mkdir()
        assertEquals("foto (2).jpg", freeName(tmp.root, "foto.jpg", false).name)
        assertEquals("v1.0 (1)", freeName(tmp.root, "v1.0", true).name)
        assertTrue(isValidName("Año nuevo.txt"))
        listOf("", " ", "..", "a/b", "a:b", "x".repeat(300)).forEach { assertFalse(it, isValidName(it)) }
        assertTrue(isInside(File("/a/b"), File("/a")) && isInside(File("/a"), File("/a")))
        assertFalse(isInside(File("/ab"), File("/a")))
    }

    @Test
    fun copiaCarpetasEnterasConSuFecha() {
        file("origen/sub/a.bin", 700_000).setLastModified(1_600_000_000_000)
        File(tmp.root, "origen/vacia").mkdir()
        var bytes = 0L
        copyTree(File(tmp.root, "origen"), File(tmp.root, "copia")) { bytes += it }
        val copy = File(tmp.root, "copia/sub/a.bin")
        assertArrayEquals(File(tmp.root, "origen/sub/a.bin").readBytes(), copy.readBytes())
        assertEquals(1_600_000_000_000, copy.lastModified())
        assertTrue(File(tmp.root, "copia/vacia").isDirectory)
        assertEquals(700_000, bytes)
        assertThrows(CancellationException::class.java) {
            copyTree(File(tmp.root, "origen"), File(tmp.root, "otra")) { throw CancellationException() }
        }
        assertTrue(File(tmp.root, "origen/sub/a.bin").exists())
    }

    @Test
    fun comprimeYExtraeSinPerderNada() {
        file("cosas/ñandú.txt", 5000); File(tmp.root, "cosas/vacia").mkdir(); file("suelto.bin", 40)
        val zip = File(tmp.root, "x.zip")
        zip(listOf(File(tmp.root, "cosas"), File(tmp.root, "suelto.bin")), zip)
        assertEquals(5040, unzippedSize(zip))
        val out = File(tmp.root, "salida").apply { mkdir() }
        unzip(zip, out)
        assertArrayEquals(File(tmp.root, "cosas/ñandú.txt").readBytes(), File(out, "cosas/ñandú.txt").readBytes())
        assertTrue(File(out, "cosas/vacia").isDirectory)
        assertEquals(40, File(out, "suelto.bin").length())
    }

    @Test
    fun rechazaUnZipQueSeSaleDeSuCarpeta() {
        val zip = File(tmp.root, "malo.zip")
        ZipOutputStream(zip.outputStream()).use {
            it.putNextEntry(ZipEntry("../fuera.txt")); it.write(1); it.closeEntry()
        }
        assertThrows(IOException::class.java) { unzip(zip, File(tmp.root, "salida").apply { mkdir() }) }
        assertFalse(File(tmp.root, "fuera.txt").exists())
    }

    @Test
    fun buscaPorNombreYTipo() {
        file("DCIM/Playa.jpg"); file("Download/playa.pdf"); file("playas/otro.txt")
        assertEquals(setOf("Playa.jpg", "playa.pdf", "playas"), searchFiles(tmp.root, "PLAYA", null, false).map { it.name }.toSet())
        assertEquals(listOf("Playa.jpg"), searchFiles(tmp.root, "playa", Kind.FOTOS, false).map { it.name })
        assertEquals(1, searchFiles(tmp.root, "", null, false, limit = 1).size)
    }

    @Test
    fun laPapeleraAceptaCarpetasEnteras() {
        file("Fotos/a.jpg"); file("Fotos/b/c.jpg")
        val trash = Trash(tmp.root)
        assertTrue(trash.move(File(tmp.root, "Fotos"), 5))
        val items = trash.groups(5).single().items
        assertEquals(2, items.size)
        assertTrue(items.all { trash.restore(File(it.path)) })
        assertTrue(File(tmp.root, "Fotos/b/c.jpg").exists())
    }
}
