package app.lernet.engine.policy

import org.junit.Assert.assertEquals
import org.junit.Test

class LinkCheckTest {
    @Test fun `running config is measured by one fresh request through the vpn`() {
        assertEquals(
            LinkCheck.Plan.RUNNING_VPN,
            LinkCheck.plan(active = true, vpnRunning = true)
        )
        // Full press on the active config still uses the live tunnel — not a second core.
        assertEquals(
            LinkCheck.Plan.RUNNING_VPN,
            LinkCheck.plan(active = true, vpnRunning = true, intensity = LinkCheck.Intensity.FULL),
        )
    }

    @Test fun `other configs with vpn on go straight to the server, full path on switching`() {
        // Through the live tunnel would only prove the active path — meaningless for a backup.
        assertEquals(
            LinkCheck.Plan.ON_SWITCH,
            LinkCheck.plan(active = false, vpnRunning = true)
        )
        assertEquals("Проверим при переключении", LinkCheck.notMeasured(LinkCheck.Plan.ON_SWITCH))
    }

    @Test fun `with the vpn off only the server is reached, no second core`() {
        assertEquals(
            LinkCheck.Plan.ON_CONNECT,
            LinkCheck.plan(active = false, vpnRunning = false)
        )
        assertEquals(
            LinkCheck.Plan.ON_CONNECT,
            LinkCheck.plan(active = true, vpnRunning = false)
        )
        assertEquals("Проверим при подключении", LinkCheck.notMeasured(LinkCheck.Plan.ON_CONNECT))
    }

    @Test fun fullIntensityPlansDiagnosticForNonActiveEvenWithVpnOn() {
        assertEquals(
            LinkCheck.Plan.DIAGNOSTIC,
            LinkCheck.plan(active = false, vpnRunning = false, intensity = LinkCheck.Intensity.FULL),
        )
        assertEquals(
            LinkCheck.Plan.DIAGNOSTIC,
            LinkCheck.plan(active = false, vpnRunning = true, intensity = LinkCheck.Intensity.FULL),
        )
        assertEquals(null, LinkCheck.notMeasured(LinkCheck.Plan.DIAGNOSTIC))
        assertEquals(
            LinkCheck.Plan.DIAGNOSTIC,
            LinkCheck.plan(active = true, vpnRunning = false, intensity = LinkCheck.Intensity.FULL)
        )
        assertEquals(null, LinkCheck.notMeasured(LinkCheck.Plan.RUNNING_VPN))
    }
}
