package app.limpio

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

class ProgressTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private fun file(path: String, bytes: ByteArray) =
        File(tmp.root, path).apply { parentFile!!.mkdirs(); writeBytes(bytes) }

    @Test
    fun diceCuantoFalta() {
        assertEquals("Lleva 7 s", remainingText(7_000, null))
        assertEquals("Calculando cuánto falta…", remainingText(1_000, 0.5f))
        assertEquals("Faltan unos 30 s", remainingText(10_000, 0.25f))
        assertEquals("Faltan unos 3 min", remainingText(60_000, 0.25f))
        assertEquals("Ya casi termina", remainingText(60_000, 1f))
    }

    @Test
    fun borrarEnParaleloMueveTodoALaPapeleraYSePuedeRestaurar() = runBlocking {
        val files = (1..300).map { file("DCIM/${it % 7}/foto$it.jpg", byteArrayOf(it.toByte())) }
        val trash = Trash(tmp.root)
        val done = AtomicInteger()
        val moved = files.parallel({ done.incrementAndGet() }) { trash.move(it, 5) }
        assertTrue(moved.all { it })
        assertEquals(300, done.get())
        assertTrue(files.none { it.exists() })
        assertTrue(File(tmp.root, "$TRASH_FOLDER/.nomedia").exists())
        val inTrash = trash.groups(5).single().items
        assertEquals(300, inTrash.size)
        assertTrue(inTrash.all { trash.restore(File(it.path)) })
        files.forEachIndexed { i, f -> assertEquals((i + 1).toByte(), f.readBytes().single()) }
    }

    @Test
    fun parallelConservaElOrden() = runBlocking {
        assertEquals((1..500).map { it * 2 }, (1..500).toList().parallel { it * 2 })
    }

    @Test
    fun elAvanceDeDuplicadosSubeHastaElFinal() {
        val big = ByteArray(200_000) { it.toByte() }
        file("a.jpg", big); file("b.jpg", big); file("c.jpg", ByteArray(10)); file("d.jpg", ByteArray(10))
        val steps = mutableListOf<Float>()
        assertEquals(2, findDuplicates(tmp.root) { steps += it }.size)
        assertEquals(steps.sorted(), steps)
        assertEquals(1f, steps.last(), 0.001f)
    }

    @Test
    fun descuentaLoBorradoSinVolverAMedir() {
        val app = AppUsage("com.whatsapp", "WhatsApp", 100, 1000, 50, true, 0)
        val before = Analysis(
            Space(10_000, 1_000), listOf(app, app.copy(pkg = "otra")),
            FileScan(mapOf(Kind.FOTOS to 500L, Kind.VIDEOS to 300L), listOf(BigFile("/s/DCIM/a.jpg", 200), BigFile("/s/b.mp4", 300))), 10,
        )
        val gone = listOf(Item("/s/DCIM/a.jpg", 200, 0), Item("/s/Android/media/com.whatsapp/WhatsApp/x.jpg", 400, 0))
        val after = before.without(gone, "/s", 600, Space(10_000, 1_000))
        assertEquals(610L, after.trash)
        assertEquals(listOf(600L, 1000L), after.apps!!.map { it.data })
        assertEquals(mapOf(Kind.FOTOS to 300L, Kind.VIDEOS to 300L), after.files!!.byKind)
        assertEquals(listOf("/s/b.mp4"), after.files!!.biggest.map { it.path })
    }
}
