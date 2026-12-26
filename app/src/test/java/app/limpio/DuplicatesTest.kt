package app.limpio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class DuplicatesTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private fun file(path: String, content: ByteArray, modified: Long = 1_000_000) =
        File(tmp.root, path).apply {
            parentFile!!.mkdirs()
            writeBytes(content)
            setLastModified(modified)
        }

    private fun find() = findDuplicates(tmp.root)

    @Test
    fun encuentraCopiasYPoneLaMasAntiguaPrimero() {
        file("DCIM/b.jpg", ByteArray(10) { 1 }, 5_000_000)
        val oldest = file("Download/a.jpg", ByteArray(10) { 1 }, 2_000_000)
        file("DCIM/otra.jpg", ByteArray(10) { 2 })

        val group = find().single()

        assertEquals(2, group.files.size)
        assertEquals(oldest.path, group.files.first().path)
        assertEquals(10L, group.wasted)
    }

    @Test
    fun noConfundeArchivosQueSoloDifierenAlFinal() {
        val a = ByteArray(200_000) { 7 }
        file("a.mp4", a)
        file("b.mp4", a.copyOf().also { it[199_999] = 8 })
        assertTrue(find().isEmpty())
        file("c.mp4", a)
        assertEquals(setOf("a.mp4", "c.mp4"), find().single().files.map { File(it.path).name }.toSet())
    }

    @Test
    fun ignoraOcultosVaciosYArchivosDeApps() {
        val data = ByteArray(10) { 1 }
        listOf(
            "a.jpg", ".thumbnails/a.jpg", ".oculta.jpg", "Android/data/x/a.jpg", "Android/obb/x/a.jpg",
            "x.db", "y.db",
        ).forEach { file(it, data) }
        file("v1.jpg", ByteArray(0))
        file("v2.jpg", ByteArray(0))
        assertTrue(find().isEmpty())
    }

    @Test
    fun borraSoloLoElegido() {
        val a = file("a.jpg", ByteArray(10) { 1 }, 1_000_000)
        val b = file("b.jpg", ByteArray(10) { 1 }, 2_000_000)
        assertEquals(DeleteResult(setOf(b.path), 10, 0), deleteCopies(find(), setOf(b.path)))
        assertTrue(a.exists())
        assertFalse(b.exists())
    }

    @Test
    fun nuncaBorraLaUltimaCopia() {
        val a = file("a.jpg", ByteArray(10) { 1 }, 1_000_000)
        val b = file("b.jpg", ByteArray(10) { 1 }, 2_000_000)
        val groups = find()

        assertEquals(2, deleteCopies(groups, setOf(a.path, b.path)).skipped)
        assertTrue(a.exists() && b.exists())

        a.delete() // La copia que se iba a conservar desapareció después del análisis.
        assertEquals(1, deleteCopies(groups, setOf(b.path)).skipped)
        assertTrue(b.exists())
    }

    @Test
    fun noBorraSiLaCopiaConservadaCambio() {
        val a = file("a.jpg", ByteArray(10) { 1 }, 1_000_000)
        val b = file("b.jpg", ByteArray(10) { 1 }, 2_000_000)
        val groups = find()
        a.writeBytes(ByteArray(10) { 9 })
        assertEquals(1, deleteCopies(groups, setOf(b.path)).skipped)
        assertTrue(b.exists())
    }

    @Test
    fun filtraAppsSinUsar() {
        val day = 24 * 60 * 60 * 1000L
        val now = 1000 * day
        fun app(pkg: String, daysAgo: Int, removable: Boolean = true, size: Long = 1) =
            AppUsage(pkg, pkg, size, 0, 0, removable, now - daysAgo * day)
        val apps = listOf(
            app("reciente", 5), app("vieja", 100), app("grande", 95, size = 9), app("sistema", 500, removable = false),
        )
        assertEquals(listOf("grande", "vieja"), unusedApps(apps, now, 90).map { it.pkg })
        assertEquals(emptyList<String>(), unusedApps(apps, now, 180).map { it.pkg })
        assertEquals(3, unusedApps(apps, now, 0).size)
    }
}
