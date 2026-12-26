package app.limpio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class PhotosTest {
    /** Manchas al azar: cada semilla es una "foto" distinta. */
    private fun image(seed: Int, w: Int = 400, h: Int = 300, change: (Int, Int, Int) -> Int = { _, _, v -> v }): Gray {
        val random = Random(seed)
        val blocks = IntArray(20 * 15) { random.nextInt(256) }
        return Gray(w, h, IntArray(w * h) {
            val x = it % w
            val y = it / w
            change(x, y, blocks[y * 15 / h * 20 + x * 20 / w]).coerceIn(0, 255)
        })
    }

    private fun photo(path: String, gray: Gray, scale: Int = 1, sharp: Double? = null, size: Long = 1) =
        Photo(Item(path, size, 0), gray.width * scale, gray.height * scale, hash(gray), sharp)

    private fun blur(g: Gray, r: Int) = Gray(g.width, g.height, IntArray(g.pixels.size) {
        var sum = 0
        var n = 0
        for (dy in -r..r) for (dx in -r..r) {
            val x = it % g.width + dx
            val y = it / g.width + dy
            if (x in 0 until g.width && y in 0 until g.height) { sum += g.pixels[y * g.width + x]; n++ }
        }
        sum / n
    })

    @Test
    fun agrupaLaMismaFotoMasPequenaYMasClaraConLaMejorPrimero() {
        val groups = similarPhotos(listOf(
            photo("/chica.jpg", image(1, 200, 150)),
            photo("/original.jpg", image(1), scale = 4),
            photo("/clara.jpg", image(1) { _, _, v -> v * 8 / 10 + 40 }),
            photo("/otra.jpg", image(2)),
        ))
        assertEquals(1, groups.size)
        assertEquals("/original.jpg", groups[0].items.first().path)
        assertEquals(setOf("/original.jpg", "/chica.jpg", "/clara.jpg"), groups[0].items.map { it.path }.toSet())
    }

    @Test
    fun noAgrupaFotosDistintasNiLisasNiCapturas() {
        assertEquals(emptyList<ItemGroup>(), similarPhotos((1..60).map { photo("/$it.jpg", image(it)) }))
        assertNull(hash(image(1) { _, _, _ -> 120 }))
        val shots = listOf(photo("/Screenshots/a.jpg", image(1)), photo("/Screenshots/b.jpg", image(1)))
        assertEquals(emptyList<ItemGroup>(), similarPhotos(shots))
        assertEquals(2, screenshots(shots).single().items.size)
    }

    @Test
    fun laNitidezBajaAlDesenfocarPeroBastaUnaZonaNitida() {
        val sharp = image(3)
        val soft = blur(blur(sharp, 4), 4)
        val portrait = Gray(400, 300, IntArray(400 * 300) { if (it % 400 in 100..200) sharp.pixels[it] else soft.pixels[it] })
        assertTrue(sharpness(soft) < sharpness(sharp) / 20)
        assertTrue(sharpness(portrait) > sharpness(sharp) / 3)
    }

    @Test
    fun borrosasDeMasAMenosSinCapturas() {
        val g = image(1)
        val found = blurryPhotos(listOf(
            photo("/s/DCIM/Camera/peor.jpg", g, sharp = 1.0), photo("/s/DCIM/Camera/mal.jpg", g, sharp = 5.0),
            photo("/s/DCIM/Camera/bien.jpg", g, sharp = 5000.0), photo("/s/DCIM/Screenshots/w.jpg", g, sharp = 1.0),
        ))
        assertEquals(listOf("/s/DCIM/Camera/peor.jpg", "/s/DCIM/Camera/mal.jpg"), found.single().items.map { it.path })
    }

    @Test
    fun filtraWhatsAppPorFechaTamanoYEnviados() {
        val day = 24L * 3600 * 1000
        val now = 400 * day
        val old = Item("/WhatsApp Images/Sent/a.jpg", 10, 0)
        val recent = Item("/WhatsApp Images/b.jpg", 9_000_000, now - day)
        assertTrue(FileFilter().matches(old, now) && FileFilter().matches(recent, now))
        assertEquals(listOf(true, false), listOf(old, recent).map { FileFilter(days = 365).matches(it, now) })
        assertEquals(listOf(false, true), listOf(old, recent).map { FileFilter(minBytes = 5_000_000).matches(it, now) })
        assertEquals(listOf(true, false), listOf(old, recent).map { FileFilter(sent = true).matches(it, now) })
        assertEquals(listOf(false, true), listOf(old, recent).map { FileFilter(sent = false).matches(it, now) })
    }

    @Test
    fun avisaAlEmpezarYNoInsiste() {
        val hour = 3600_000L
        val now = 1000 * hour
        assertFalse(shouldSend(false, null, now))
        assertTrue(shouldSend(true, null, now))
        assertFalse(shouldSend(true, SentAlert(now - 24 * hour, ended = false), now))
        assertTrue(shouldSend(true, SentAlert(now - 72 * hour, ended = false), now))
        assertFalse(shouldSend(true, SentAlert(now - hour, ended = true), now))
        assertTrue(shouldSend(true, SentAlert(now - 4 * hour, ended = true), now))
    }

    @Test
    fun crecimientoContraLaMedidaMasAntigua() {
        fun app(pkg: String, bytes: Long) = AppUsage(pkg, pkg, bytes, 0, 0, true, 0)
        val apps = listOf(app("a", 100), app("b", 500), app("c", 5), app("nueva", 900))
        val records = listOf(SizeRecord(10, "a", 90), SizeRecord(10, "b", 100), SizeRecord(10, "c", 50), SizeRecord(12, "a", 1))
        val result = growth(records, apps, 15)!!
        assertEquals(5, result.days)
        assertEquals(listOf("b" to 400L, "a" to 10L), result.apps.map { it.first.pkg to it.second })
        assertNull(growth(listOf(SizeRecord(15, "a", 1)), apps, 15))
    }
}
