package app.lernet.config.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FolderConnectionTest {
    private val members = listOf("a", "b", "c", "d")
    private val policy = FolderConnection(
        MemberOrder.LATENCY, CountryFallback.PREFER_PREVIOUS,
        mapOf("a" to "DE", "b" to "FI", "c" to "DE")
    )
    private val measurements = mapOf(
        "b" to MemberMeasurement(90_000, 10, 3),
        "c" to MemberMeasurement(90_000, 20, 6), "d" to MemberMeasurement(1, 1, 100)
    )

    @Test fun preferenceIsRegionalAndMeasurementsExpire() {
        assertEquals(listOf("c", "b", "d"), policy.ranked(members, "a", measurements, 100_000))
        assertEquals(listOf("b", "c", "a", "d"), policy.ranked(members, samples = measurements, nowMs = 100_000))
        assertEquals(
            listOf("c", "b", "a", "d"),
            policy.copy(order = MemberOrder.STABILITY)
                .ranked(members, samples = measurements, nowMs = 100_000)
        )
        assertEquals(members, policy.ranked(members + "c", samples = measurements, nowMs = 200_000))
    }

    @Test fun strictCountryNeverSubstitutesAnUnknownOrForeignExit() {
        val strict = policy.copy(country = CountryFallback.REQUIRE_PREVIOUS)
        assertEquals(listOf("c"), strict.ranked(members, "a", measurements, 100_000))
        assertTrue(strict.ranked(members, "d", measurements, 100_000).isEmpty())
        assertTrue(strict.ranked(listOf("a", "b"), "a", measurements, 100_000).isEmpty())
    }

    @Test fun archivesPreserveAssignmentsWhileCopiedMembersReceiveNewIdentities() {
        assertEquals(FolderConnection(), FolderConnection.decode(null))
        assertEquals(policy, FolderConnection.decode(policy.encode()))
        assertEquals(mapOf("new" to "FI"), policy.remap(mapOf("b" to "new")).countries)
    }
}
