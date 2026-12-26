package app.limpio

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdatesTest {
    @Test
    fun comparaPorNumerosYNoPorTexto() {
        assertTrue(isNewer("5.10", "5.9"))
        assertTrue(isNewer("6.0", "5.9"))
        assertTrue(isNewer("5.2.1", "5.2"))
    }

    @Test
    fun noOfreceLaMismaNiUnaAnterior() {
        assertFalse(isNewer("5.2", "5.2"))
        assertFalse(isNewer("5.2.0", "5.2"))
        assertFalse(isNewer("5.1", "5.2"))
    }
}
