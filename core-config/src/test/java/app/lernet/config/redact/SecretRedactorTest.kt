package app.lernet.config.redact

import com.google.common.truth.Truth
import com.google.common.truth.Truth.assertThat
import org.junit.Test

class SecretRedactorTest {
    @Test fun applicationFieldNamesDoNotExposeProxySecretsAliasesOrPrivateAppChoices() {
        val fields = listOf(
            """{"proxyUsername":"PRIVATE-USER","proxyPassword":"PRIVATE-PASSWORD","mode":"PROXY"}""",
            """proxy_username=PRIVATE-USER proxy_password=pass phrase, PRIVATE""",
            """proxy-user: name PRIVATE""",
            """LocalProxyAccess(127.0.0.1:2080, user=PRIVATE, password=***)""",
            """{\\\"proxyPassword\\\":\\\"PRIVATE\\\"}""",
            """{"obfs-password":"PRIVATE","proxy-password":"PRIVATE","auth_str":"PRIVATE"}""",
            """{"healthUrl":"https://PRIVATE.example/check","bypassApps":["PRIVATE.APP","PRIVATE.EXE"]}""",
            """bypass_apps=[org.example.PRIVATE, org.other.PRIVATE]""",
            """{\"proxy_password\":\"PRIVATE\"}""",
            """{"credentials":{"login":"PRIVATE","value":"PRIVATE"},"result":"saved"}""",
            """{"private_key_password":"first PRIVATE last","server":"public.example"}""",
            """obfs_password=PRIVATE""",
            """{"subscription_url":"https://PRIVATE.example/path"}""",
            """{"proxy_url":"http://PRIVATE:PRIVATE@localhost:2080"}""",
        )
        fields.forEachIndexed { index, text ->
            val safe = SecretRedactor.redact(text)
            Truth.assertWithMessage("fixture $index").that(safe).doesNotContain("PRIVATE")
            assertThat(SecretRedactor.redact(safe)).isEqualTo(safe)
        }
        assertThat(SecretRedactor.redact(fields.first())).contains("\"mode\":\"PROXY\"")
        assertThat(SecretRedactor.redact("authored=true accountCount=3 savedApps=4")).isEqualTo("authored=true accountCount=3 savedApps=4")
    }

    @Test fun aQuotedFieldCanImmediatelyFollowALogPrefixButAnUnrelatedSuffixIsOrdinaryText() {
        val safe = SecretRedactor.redact("""native"proxyPassword":"PRIVATE", saved=true""")
        assertThat(safe).isEqualTo("""native"proxyPassword":"***", saved=true""")
        assertThat(SecretRedactor.redact("ownerUser=ok status-passwordHash=ok")).isEqualTo("ownerUser=ok status-passwordHash=ok")
    }

    @Test fun anEncodedLetterInAJsonLabelStillProtectsTheValue() {
        val raw = """{"pass\u0077ord":"PRIVATE","\u0070roxy\u005fusername":"PRIVATE","title":"\u0410"}"""
        val clean = SecretRedactor.redact(raw)
        assertThat(clean).doesNotContain("PRIVATE")
        val nested = """{\"pass\u0077ord\":\"PRIVATE\"}"""
        assertThat(SecretRedactor.redact(nested)).isEqualTo("***")
        assertThat(clean).contains(""""\u0410"""")
        assertThat(SecretRedactor.redact(clean)).isEqualTo(clean)
    }

    @Test fun escapedValuesArraysAndBearerHeadersCannotLeakInReports() {
        val fields = listOf(
            """{"password":"prefix\"PRIVATE-end","server":"host.test"}""",
            """{"auth": ["PRIVATE",{"value":"PRIVATE"}],"type":"tls"}""",
            """{"username":"PRIVATE","privateKey":"PRIVATE","shortId":"PRIVATE"}""",
            """json={\"password\":\"PRIVATE\"}""",
            """token=PRIVATE access_token=PRIVATE password='first PRIVATE last'""",
            """Authorization: Bearer PRIVATE""",
            """Proxy-Authorization: Basic PRIVATE""",
            """Cookie: first=PRIVATE; second=PRIVATE""",
            """https://PRIVATE:PRIVATE@proxy.test:8080/path/PRIVATE?auth=PRIVATE#PRIVATE""",
            """https://updates.test/sub/PRIVATE""",
            """socks5://PRIVATE:PRIVATE@[::1]:1080""",
            """{"password":"PRIVATE unfinished""",
            """wireguard://PRIVATE@wire.test:443""",
            """ssh://user:PRIVATE@server.test:22""",
            """ssid="My PRIVATE network" bssid=PRIVATE""",
            """ssid=Cafe Office PRIVATE WiFi""",
            """username=Name, PRIVATE""",
            """password=some longer PRIVATE phrase""",
            """user auth=Basic PRIVATE==""",
            """Proxy-Authorization: Digest username="PRIVATE", nonce="PRIVATE" """,
            """Authorization: Basic PRIVATE==""",
        )
        fields.forEachIndexed { index, text ->
            val result = SecretRedactor.redact(text)
            Truth.assertWithMessage("fixture $index").that(result).doesNotContain("PRIVATE")
            assertThat(SecretRedactor.redact(result)).isEqualTo(result)
        }
        assertThat(SecretRedactor.redact(fields.first())).isEqualTo("""{"password":"***","server":"host.test"}""")
        assertThat(SecretRedactor.redact(fields[1])).isEqualTo("""{"auth": "***","type":"tls"}""")
        assertThat(SecretRedactor.redact("dest=example.org type=tls tls=true")).isEqualTo("dest=example.org type=tls tls=true")
        assertThat(SecretRedactor.redact("https://proxy.test:8443/path/private?token=a")).isEqualTo("https://proxy.test:8443/***")
    }

    @Test fun longOrTruncatedEscapedSecretHasAConstantStackAndPreservesOrdinaryFields() {
        val escaped = "\\\"".repeat(90_000) + "PRIVATE"
        val result = SecretRedactor.redact("""{"password":"$escaped","type":"socks"}""")
        assertThat(result).isEqualTo("""{"password":"***","type":"socks"}""")
        assertThat(SecretRedactor.redact("password=" + "\"escaped\\" + "PRIVATE")).doesNotContain("PRIVATE")
    }

    @Test
    fun redactsUuidPasswordAndShareLink() {
        val raw =
            """uuid=11111111-1111-1111-1111-111111111111 "password":"secret" vless://abc@host:443"""
        val redacted = SecretRedactor.redact(raw)
        assertThat(redacted).doesNotContain("11111111-1111-1111-1111-111111111111")
        assertThat(redacted).doesNotContain("secret")
        assertThat(redacted).doesNotContain("vless://abc")
        assertThat(redacted).contains("***")
    }

    @Test
    fun redactsShareLinksOfEveryProtocol() {
        val raw = "trojan://pw1@h:443 ss://YWVzOnB3@h:1 hy2://pw2@h:1 tuic://u:pw3@h:1 vmess://eyJpZCI6InB3NCJ9 hysteria2://pw5@h:1"
        val redacted = SecretRedactor.redact(raw)
        listOf("pw1", "YWVzOnB3", "pw2", "pw3", "eyJpZCI6InB3NCJ9", "pw5").forEach { assertThat(redacted).doesNotContain(it) }
        assertThat(redacted).contains("trojan://***")
        assertThat(redacted).contains("tuic://***")
        assertThat(SecretRedactor.redact("class://keep")).isEqualTo("class://keep")
    }

    @Test
    fun redactsAssembledJsonSecrets() {
        val raw = """{"outbounds":[{"uuid":"11111111-1111-1111-1111-111111111111",""" +
            """"password":"pw","private_key":"pk","pbk":"pub","sid":"abcd"}]}"""
        val redacted = SecretRedactor.redact(raw)
        assertThat(redacted).doesNotContain("11111111-1111-1111-1111-111111111111")
        assertThat(redacted).doesNotContain("\"pw\"")
        assertThat(redacted).doesNotContain("\"pk\"")
        assertThat(redacted).contains("\"uuid\":\"***\"")
        assertThat(redacted).contains("\"pbk\":\"***\"")
        assertThat(redacted).contains("\"sid\":\"***\"")
    }

    @Test
    fun redactsHeaderPbkAndSidBeforeDisk() {
        val raw = "header uuid=11111111-1111-1111-1111-111111111111 pbk=pub sid=abcd"
        val redacted = SecretRedactor.redact(raw)
        assertThat(redacted).doesNotContain("11111111-1111-1111-1111-111111111111")
        assertThat(redacted).doesNotContain("pbk=pub")
        assertThat(redacted).doesNotContain("sid=abcd")
        assertThat(redacted).contains("pbk:***")
        assertThat(redacted).contains("sid:***")
    }
}
