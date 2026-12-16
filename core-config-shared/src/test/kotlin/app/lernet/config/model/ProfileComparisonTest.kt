package app.lernet.config.model

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class ProfileComparisonTest {
    private fun facts(json: String, mode: String? = null, dns: String = "TUNNEL") =
        ProfileFacts.of(
            NormalizedOutbound("private-id", "private-tag", "vless", json), 1, mode, dns,
            hasDnsBlock = false, hasExtensions = true, subscription = false
        )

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

    @Test fun comparisonDistinguishesTheDefaultClientFromAnExplicitOptOut() {
        fun compare(left: String, right: String) = facts(left).against(facts(right)).associateBy { it.name }
        val plain = """{"type":"trojan","tls":{"enabled":true}}"""
        val disabled = plain.replace("true", """true,"utls":{"enabled":false,"fingerprint":"from-source"}""")
        val diff = compare(plain, disabled).getValue("uTLS")
        assertThat(diff.first).isEqualTo("По умолчанию")
        assertThat(diff.second).isEqualTo("Выкл.")
        val platform = plain.replace("true", """true,"engine":"windows","utls":{"enabled":true}""")
        val inactive = plain.replace("true", """"true","utls":{"enabled":true}""")
        assertThat(compare(platform, inactive).getValue("uTLS").different).isFalse()
        assertThat(compare(platform, inactive).getValue("TLS").second).isEqualTo("Выкл.")
        val required = disabled.replace("true", """true,"reality":{"enabled":true}""")
        assertThat(compare(required, disabled).getValue("uTLS").first).isEqualTo("Вкл. для Reality")
        assertThat(compare(required, disabled).toString()).doesNotContain("from-source")
        assertThat(compare(plain.replace("trojan", "tuic"), disabled).getValue("uTLS").different).isFalse()
    }

    @Test fun invalidObjectsAndUrlsDoNotLeakOrBecomeSuccess() {
        val values =
            facts(
                """{"server":"https://private-url@host:1234/x","server_port":"private-port",
            "type":"private-type","transport":{"type":"private-value"},"tls":"private-string"}"""
            )
        val broken = facts("private-value")
        assertThat(broken.readable).isFalse()
        assertThat(values.against(broken).toString()).doesNotContain("private")
    }
}
