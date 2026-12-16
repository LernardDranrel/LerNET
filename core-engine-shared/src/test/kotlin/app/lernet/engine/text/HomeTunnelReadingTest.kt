package app.lernet.engine.text

import app.lernet.engine.policy.VpnStatus
import app.lernet.engine.policy.VpnTone
import org.junit.Assert.assertEquals
import org.junit.Test

class HomeTunnelReadingTest {
    @Test
    fun previousLatencyDoesNotConfirmAnUnverifiedSession() {
        val checking = HomeWords.TunnelReading("проверяем…")
        val failed = HomeWords.TunnelReading("нет ответа", VpnTone.BAD)
        assertEquals(checking, HomeWords.tunnelReading(VpnStatus.CHECKING, 147))
        assertEquals(checking, HomeWords.tunnelReading(VpnStatus.RETRYING, 147))
        assertEquals(failed, HomeWords.tunnelReading(VpnStatus.NO_REPLY, 147))
    }

    @Test
    fun anOlderSuccessIsHistoricalAndNeutralWhenTheLivePathCannotBeConfirmed() {
        for (status in listOf(VpnStatus.CHECKING, VpnStatus.NO_REPLY, VpnStatus.RETRYING)) {
            val actual = HomeWords.tunnelReading(status, 147)
            assertEquals(
                HomeWords.TunnelReading("был ответ за 147 мс"),
                HomeWords.distinctCheck(actual, true, 147)
            )
            assertEquals(null, HomeWords.distinctCheck(actual, false, 147))
        }
        val online = HomeWords.tunnelReading(VpnStatus.ONLINE, 147)
        assertEquals(null, HomeWords.distinctCheck(online, true, 147))
        assertEquals(HomeWords.TunnelReading("нет ответа", VpnTone.BAD), HomeWords.distinctCheck(online, true, null))
    }

    @Test
    fun verificationDeterminesHealthWhenNoDurationIsAvailable() {
        assertEquals(HomeWords.TunnelReading("работает", VpnTone.GOOD), HomeWords.tunnelReading(VpnStatus.ONLINE, null))
        assertEquals(HomeWords.TunnelReading("работает · 147 мс", VpnTone.GOOD), HomeWords.tunnelReading(VpnStatus.ONLINE, 147))
        assertEquals(HomeWords.TunnelReading("не проверено"), HomeWords.tunnelReading(VpnStatus.STOP_FAILED, 147))
    }
}
