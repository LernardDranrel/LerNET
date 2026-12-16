package app.lernet.engine.text

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ShelfReadingsTest {
    @Test fun oneResultPerMemberAndTheFullPathTakesPrecedence() {
        val members = listOf(
            ShelfCheck.of(false, true, false), ShelfCheck.of(false, true, null),
            ShelfCheck.of(false, false, true), ShelfCheck.of(false, null, null)
        )
        val r = ShelfReadings.of(members) { it }
        assertEquals(4, r.total)
        assertEquals(3, r.checked)
        assertEquals(2, r.answered)
        assertEquals("С ответом 2 из 3 проверенных", r.folder)
        assertEquals("Проверено 3 из 4 · с ответом 2", r.summary)
        assertTrue(r.detail.contains("Полный путь · 1/2"))
        assertTrue(r.detail.contains("Сервер · 1/1"))
        assertTrue(r.detail.contains("Без замера · 1"))
    }

    @Test fun aSkippedOrRunningProbeIsNeverAFailure() {
        val none = ShelfReadings.of(1..10) { ShelfCheck.of(false, null, null) }
        assertNull(none.summary)
        assertNull(none.folder)
        val checking = ShelfReadings.of(listOf(true, false)) { ShelfCheck.of(it, true, false) }
        assertEquals(1, checking.checked)
        assertEquals(1, checking.pending)
        assertEquals(0, checking.answered)
        assertEquals(1, checking.paths)
        assertEquals(0, checking.servers)
        assertEquals("В работе 1 из 2", checking.folder)
        assertEquals("Проверяем · готово 1 из 2 · с ответом 0", checking.summary)
    }
}
