package app.lernet.engine

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class ConnectionCauseTest {
    @Test fun connectionErrorsKeepTheCauseButDoNotExposeUserSecretsInTheClipboardOrQuickPanel() {
        val raw = "connection refused at example.test:443\nAuthorization: Bearer private-token\npassword=unshared"
        for (cause in listOf(ConnectionCause.DialFailure(raw), ConnectionCause.InvalidConfig(listOf(raw)))) {
            assertThat(cause.technicalDetail()).contains("connection refused at example.test:443")
            assertThat(cause.labelRu()).doesNotContain("private-token")
            assertThat(cause.technicalDetail()).doesNotContain("unshared")
        }
    }

    @Test
    fun onlyRuntimeNetworkCausesAreRetryable() {
        assertThat(ConnectionCause.TlsFailure("hang").isRetryable()).isTrue()
        assertThat(ConnectionCause.HandshakeFailure("hs").isRetryable()).isTrue()
        assertThat(ConnectionCause.ConnectionReset("rst").isRetryable()).isTrue()
        assertThat(ConnectionCause.DialFailure("refused").isRetryable()).isTrue()
        assertThat(ConnectionCause.DialTimeout(5).isRetryable()).isTrue()
        assertThat(ConnectionCause.WatchdogTimeout(20).isRetryable()).isTrue()
        assertThat(ConnectionCause.TunnelHealthFailed("HTTP 504").isRetryable()).isTrue()
        assertThat(ConnectionCause.DnsStalled(8).isRetryable()).isTrue()
        assertThat(ConnectionCause.DnsUnreachable(8).isRetryable()).isTrue()
        assertThat(ConnectionCause.ConnectTimeout(15).isRetryable()).isTrue()
        assertThat(ConnectionCause.OutboundUnreachable("151.1.2.3:443").isRetryable()).isTrue()
        assertThat(ConnectionCause.InvalidConfig(listOf("unknown transport type: xhttp")).isRetryable()).isFalse()
        assertThat(ConnectionCause.EngineStartFailed("decode config").isRetryable()).isFalse()
        assertThat(ConnectionCause.InvalidRouteTree(listOf("x")).isRetryable()).isFalse()
        assertThat(ConnectionCause.VpnPermissionDenied.isRetryable()).isFalse()
        assertThat(ConnectionCause.ServiceRevoked.isRetryable()).isFalse()
    }

    @Test
    fun invalidConfigLabelIncludesDetails() {
        val cause = ConnectionCause.InvalidConfig(listOf("unknown transport type: xhttp"))
        assertThat(cause.labelRu()).contains("xhttp")
    }

    @Test
    fun failedCardSplitsHumanTitleFromTechnicalDetail() {
        val cause = ConnectionCause.InvalidConfig(listOf("legacy inbound fields are deprecated"))
        assertThat(cause.titleRu()).isEqualTo("Ошибка в конфиге")
        assertThat(cause.technicalDetail()).isEqualTo("legacy inbound fields are deprecated")
        assertThat(cause.labelRu()).contains("legacy inbound")
    }

    @Test
    fun outboundUnreachableIsHumanReadableAndRetryable() {
        val cause = ConnectionCause.OutboundUnreachable("151.1.2.3:443: refused")
        assertThat(cause.titleRu()).isEqualTo("Сервер недоступен")
        assertThat(cause.technicalDetail()).contains("151.1.2.3")
        assertThat(cause.isRetryable()).isTrue()
    }

    @Test
    fun connectTimeoutIsHumanReadableAndRetryable() {
        val cause = ConnectionCause.ConnectTimeout(15)
        assertThat(cause.titleRu()).isEqualTo("Подключение заняло слишком много времени")
        assertThat(cause.technicalDetail()).contains("15")
        assertThat(cause.isRetryable()).isTrue()
    }

    @Test
    fun watchdogTimeoutMentionsZeroTraffic() {
        val cause = ConnectionCause.WatchdogTimeout(20)
        assertThat(cause.titleRu()).isEqualTo("Данные не идут")
        assertThat(cause.technicalDetail()).contains("20")
        assertThat(cause.technicalDetail()).contains("прироста")
    }

    @Test
    fun dnsUnreachableIsClearAndRetryable() {
        val stalled = ConnectionCause.DnsStalled(8)
        assertThat(stalled.titleRu()).isEqualTo("Адреса сайтов не находятся")
        assertThat(stalled.technicalDetail()).contains("перезапуск")
        val dead = ConnectionCause.DnsUnreachable(8)
        assertThat(dead.titleRu()).isEqualTo("Адреса сайтов не находятся")
        assertThat(dead.technicalDetail()).contains("после перезапуска")
        assertThat(dead.isRetryable()).isTrue()
    }

    @Test
    fun accidentalLoggingOfAnEventDoesNotFallBackToTheRawException() {
        val raw = "read timeout\nAuthorization: Bearer private-token\npassword=unshared"
        val nested = ConnectionCause.ReconnectExhausted(2, ConnectionCause.TlsFailure(raw))
        for (cause in listOf(nested, nested.last, ConnectionCause.InvalidRouteTree(listOf(raw)))) {
            assertThat("state -> $cause").doesNotContain("private-token")
            assertThat("state -> $cause").doesNotContain("unshared")
            assertThat(cause.technicalDetail()).contains("read timeout")
            assertThat(cause.labelRu()).doesNotContain("private-token")
        }
    }

    @Test
    fun explainsWhatWasObservedWithoutInternalStateNamesOrPlaceholderFolders() {
        assertThat(ConnectionCause.DnsStalled(9).labelRu()).contains("9 с")
        assertThat(ConnectionCause.DnsUnreachable(9).labelRu()).doesNotContain("dns query ok")
        assertThat(ConnectionCause.WatchdogTimeout(19).labelRu()).doesNotContain("dns query ok")
        assertThat(ConnectionCause.ConnectTimeout(15).labelRu()).doesNotContain("Connecting")
        for (name in listOf("", "  ", "?")) {
            assertThat(ConnectionCause.FailoverExhausted(name).technicalDetail()).isNull()
        }
        assertThat(ConnectionCause.FailoverExhausted("База").titleRu()).isEqualTo("Не удалось подобрать резерв")
        assertThat(ConnectionCause.FailoverExhausted("База").technicalDetail()).isEqualTo("Папка «База»")
        val first = ConnectionCause.ReconnectExhausted(1, ConnectionCause.DialTimeout(5))
        assertThat(first.technicalDetail()).contains("1 попытка")
        assertThat(first.copy(attempts = 2).technicalDetail()).contains("2 попытки")
        assertThat(first.copy(attempts = 11).technicalDetail()).contains("11 попыток")
        assertThat(first.copy(attempts = 21).technicalDetail()).contains("21 попытка")
    }
}
