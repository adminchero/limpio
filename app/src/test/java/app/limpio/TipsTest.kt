package app.limpio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TipsTest {
    private val gb = 1_000_000_000L
    private val day = 24L * 3600 * 1000
    private val now = 1000 * day

    private fun app(pkg: String, total: Long, cache: Long = 0, daysAgo: Long = 0) =
        AppUsage(pkg, pkg, 0, total, cache, true, now - daysAgo * day)

    private fun tipsFor(
        apps: List<AppUsage> = emptyList(), trash: Long = 0, degrees: Float = 30f, overheated: Boolean = false, shizuku: Boolean = true, auto: Boolean = true,
    ) = tips(Analysis(Space(128 * gb, 50 * gb), apps, FileScan(emptyMap(), emptyList()), trash), degrees, overheated, shizuku, auto, now) { "$it" }

    @Test
    fun celularSanoNoTieneRecomendaciones() {
        assertEquals(emptyList<Tip>(), tipsFor(listOf(app("a", gb, cache = 1000))))
        assertEquals(emptyList<Tip>(), tipsFor(shizuku = false, auto = false))
        assertEquals(Screen.CELULAR, tipsFor(overheated = true).single().screen)
    }

    @Test
    fun primeroProblemasYLuegoPorTamano() {
        val apps = listOf(app("org.telegram", 14 * gb), app("com.whatsapp", 10 * gb), app("vieja", gb, daysAgo = 200), app("c", 2 * gb, cache = 2 * gb))
        val tips = tipsFor(apps, trash = 3 * gb, degrees = 41f, shizuku = false)
        assertEquals(
            listOf(Screen.CELULAR, Screen.CACHE, Screen.APPS, Screen.WHATSAPP, Screen.PAPELERA), tips.map { it.screen },
        )
        assertEquals("org.telegram", tips[2].pkg)
    }

    @Test
    fun lasAppsSinUsarSeCuentanBien() {
        val tip = tipsFor(listOf(app("vieja", gb, daysAgo = 200))).single()
        assertEquals("1 app sin abrir en 90 días: $gb", tip.title)
    }

    @Test
    fun cadaSeccionDeLimpiezaDiceSiEsSeguroYTodasTienenAyuda() {
        Screen.entries.forEach {
            assertTrue(it.name, it.help.isNotEmpty())
            if (it.section == "Limpiar") assertTrue(it.name, it.safety != null && it.brief.isNotEmpty())
        }
    }

    @Test
    fun antiguedadDelParche() {
        assertEquals(36, monthsSince("2023-12-01", java.time.LocalDate.of(2026, 12, 25)))
        assertEquals(null, monthsSince("raro", java.time.LocalDate.of(2026, 12, 25)))
    }
}
