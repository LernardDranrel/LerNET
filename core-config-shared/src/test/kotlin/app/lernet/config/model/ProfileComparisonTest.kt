package app.lernet.config.model

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class ProfileComparisonTest {
    private fun facts(json: String, mode: String? = null, dns: String = "TUNNEL") =
        ProfileFacts.of(NormalizedOutbound("private-id", "private-tag", "vless", json), 1, mode, dns,
            hasDnsBlock = false, hasExtensions = true, subscription = false)

    @Test fun onlyAllowlistedFieldsReachComparison() {
        val raw = """{"server":"west.example","server_port":443,"type":"vless","uuid":"private-uuid",
            "tls":{"enabled":true,"reality":{"enabled":true,"public_key":"private-key"}},
            "transport":{"type":"ws","path":"/private-url","headers":{"Authorization":"private-token"}}}"""
        val second = raw.replace("west", "east").replace("443", "8443").replace("private", "other-secret")
        val diff = facts(raw).against(facts(second, "PROXY", "PROFILE"))
        assertThat(diff.filter { it.different }.map { it.name }).containsExactly("Сервер", "Порт", "Режим конфига", "Политика DNS")
        assertThat(diff.toString()).doesNotContain("private")
        assertThat(diff.toString()).doesNotContain("other-secret")
        assertThat(diff.first { it.name == "Reality" }.first).isEqualTo("Вкл.")
        assertThat(diff.first { it.name == "Транспорт" }.first).isEqualTo("WS")
    }

    @Test fun invalidObjectsAndUrlsDoNotLeakOrBecomeSuccess() {
        val values = facts("""{"server":"https://private-url@host:1234/x","server_port":"private-port",
            "type":"private-type","transport":{"type":"private-value"},"tls":"private-string"}""")
        val broken = facts("private-value")
        assertThat(broken.readable).isFalse()
        assertThat(values.against(broken).toString()).doesNotContain("private")
    }
}
