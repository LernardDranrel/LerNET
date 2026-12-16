package app.lernet.engine.log

import app.lernet.engine.ConnectionCause
import app.lernet.engine.policy.BlockingSign
import com.google.common.truth.Truth.assertThat
import org.junit.Test

class HardStopReasonTest {
    @Test
    fun distinguishesUserFromWatchdogAndDns() {
        assertThat(HardStopReason.tag(ConnectionCause.UserDisconnected)).isEqualTo("user")
        assertThat(HardStopReason.tag(ConnectionCause.WatchdogTimeout(20))).isEqualTo("watchdog")
        assertThat(HardStopReason.tag(ConnectionCause.DnsStalled(8))).isEqualTo("dns")
        assertThat(HardStopReason.tag(ConnectionCause.DnsUnreachable(8))).isEqualTo("dns")
        assertThat(HardStopReason.crumb(ConnectionCause.UserDisconnected))
            .isEqualTo("HARD_STOP reason=user")
        assertThat(HardStopReason.crumb(ConnectionCause.WatchdogTimeout(20)))
            .isEqualTo("HARD_STOP reason=watchdog")
    }

    @Test
    fun journalCodesAndRetryPolicyAreStableEvenWhenDetailsChange() {
        val raw = "private-input"
        val terminal = mapOf(
            ConnectionCause.UserDisconnected to "user",
            ConnectionCause.NoActiveProfile to "no-profile",
            ConnectionCause.InvalidRouteTree(listOf(raw)) to "invalid-route",
            ConnectionCause.InvalidConfig(listOf(raw)) to "invalid-config",
            ConnectionCause.EngineUnavailable to "engine-unavailable",
            ConnectionCause.VpnPermissionDenied to "vpn-permission",
            ConnectionCause.EngineStartFailed(raw) to "engine-start",
            ConnectionCause.ReconnectExhausted(2, ConnectionCause.TlsFailure(raw)) to "reconnect-exhausted",
            ConnectionCause.FailoverExhausted(raw) to "failover-exhausted",
            ConnectionCause.ServiceRevoked to "revoked",
        )
        val retry = mapOf(
            ConnectionCause.TlsFailure(raw) to "tls",
            ConnectionCause.HandshakeFailure(raw) to "handshake",
            ConnectionCause.ConnectionReset(raw) to "reset",
            ConnectionCause.DialFailure(raw) to "dial",
            ConnectionCause.DialTimeout(5) to "dial-timeout",
            ConnectionCause.WatchdogTimeout(20) to "watchdog",
            ConnectionCause.TunnelHealthFailed(raw) to "tunnel-health",
            ConnectionCause.BlockingSuspected(BlockingSign.RESET_AFTER_HELLO) to "blocking-reset_after_hello",
            ConnectionCause.BlockingSuspected(BlockingSign.FROZEN_AFTER_16KB) to "blocking-frozen_after_16kb",
            ConnectionCause.DnsStalled(9) to "dns",
            ConnectionCause.DnsUnreachable(9) to "dns",
            ConnectionCause.ConnectTimeout(15) to "connect-timeout",
            ConnectionCause.OutboundUnreachable(raw) to "outbound",
        )
        for ((cause, code) in terminal + retry) {
            assertThat(HardStopReason.crumb(cause)).isEqualTo("HARD_STOP reason=$code")
            assertThat(cause.toString()).doesNotContain(raw)
            assertThat(cause.isRetryable()).isEqualTo(cause in retry)
            assertThat(cause.titleRu()).isNotEmpty()
        }
    }
}
