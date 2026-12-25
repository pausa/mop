package dev.pausa.mop.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Contract of DirectorService's per-conversation shade-notification ids (audit fix). */
class DirectorIdsTest {

    @Test
    fun `notification ids are stable per conversation, distinct, and avoid reserved ids`() {
        val a1 = DirectorService.notifId("notification:k1")
        val a2 = DirectorService.notifId("notification:k1") // stable
        val b = DirectorService.notifId("notification:k2")
        assertEquals(a1, a2)
        assertNotEquals(a1, b)
        assertTrue(a1 > 2 && b > 2) // never collide with the service persistent (1) / summary (2) ids
    }
}
