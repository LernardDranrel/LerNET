package app.lernet.ui.controls

import app.lernet.config.model.CountryFallback
import app.lernet.config.model.FolderConnection
import app.lernet.config.model.MemberMeasurement
import app.lernet.config.model.MemberOrder
import app.lernet.engine.policy.FolderReadings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ExitForecastTest {
    private val names = linkedMapOf("a" to "Первый", "b" to "Второй", "c" to "Третий")
    private val countries = mapOf("a" to "DE", "b" to "DE", "c" to "NL")
    private val outage = FolderReadings(resting = setOf("b"))

    @Test fun requiredCountryDoesNotSilentlyChooseAnotherRegionOrRetryAnExitInBackoff() {
        val policy = FolderConnection(country = CountryFallback.REQUIRE_PREVIOUS, countries = countries)
        val result = ExitForecast(names, policy, outage, 10, "a")
        assertNull(result.target)
        assertEquals(listOf("b", "c"), result.rows)
        assertEquals("Пауза после сбоя", result.detail("b"))
        assertEquals("Другая или неизвестная страна", result.detail("c"))
        assertTrue(result.explanation().contains("паузы"))
    }

    @Test fun preferredCountryExplainsTheOnlyRemainingExit() {
        val policy = FolderConnection(country = CountryFallback.PREFER_PREVIOUS, countries = countries)
        val result = ExitForecast(names, policy, outage, 10, "a")
        assertEquals("c", result.target)
        assertEquals(listOf("c", "b"), result.rows)
        assertTrue(result.explanation().contains("другого региона"))
    }

    @Test fun rankingAndDescriptionExpireTogether() {
        val policy = FolderConnection(order = MemberOrder.LATENCY)
        val evidence = FolderReadings(paths = mapOf("b" to MemberMeasurement(100, 25)))
        val boundary = 100 + FolderConnection.FRESH_MS
        val live = ExitForecast(names, policy, evidence, boundary, null)
        val stale = ExitForecast(names, policy, evidence, boundary + 1, null)
        assertEquals("b", live.target)
        assertTrue(live.detail("b").contains("25 мс"))
        assertEquals("a", stale.target)
        assertEquals("Нет свежего замера", stale.detail("b"))
        assertTrue(stale.explanation().contains("порядок папки"))
    }
}
