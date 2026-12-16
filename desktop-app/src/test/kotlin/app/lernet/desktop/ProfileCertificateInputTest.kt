package app.lernet.desktop

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import app.lernet.config.model.ServerCertificate
import app.lernet.config.parse.ImportPlan
import app.lernet.ui.controls.ProfileProperty
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalComposeUiApi::class)
class ProfileCertificateInputTest : DesktopProfileFixture() {
    @Test fun aNativeKeyHashIsViewableButCannotBeReplacedByALeafPin() {
        val encoded = java.util.Base64.getEncoder().encodeToString(ByteArray(32) { 0x33 })
        val raw = """{"type":"hysteria2","tag":"main","server":"one.example","server_port":443,
            "password":"PRIVATE","tls":{"enabled":true,"certificate_public_key_sha256":"$encoded"}}"""
        val profile = StoredProfile(
            "id", "Список", "JSON_PASTE", listOf(StoredOutbound("o", "main", "hysteria2", raw)), "o",
            dnsPolicy = "TUNNEL"
        )
        Frame(profile, ProfileProperty.SERVER, 480, 720, 1.5f).use { frame ->
            frame.render()
            assertNull(frame.tagged("profile_set_pin"))
            assertNull(frame.tagged("profile_enable_trust"))
            assertNull(frame.tagged("public_key_0"))
            frame.click("profile_public_keys")
            val digest = frame.node("public_key_0").config[SemanticsProperties.Text].joinToString { it.text }
            assertEquals("33".repeat(32), digest.filter { it.isLetterOrDigit() })
            frame.capture("public-key-150")
            frame.click("public_keys_close")
            assertNull(frame.tagged("public_key_0"))
            assertEquals(raw, frame.store.load().profiles.single().selectedOutbound!!.singBoxJson)
        }
    }

    @Test fun aPinnedServerCanBeInspectedRepairedAndSavedWithoutItsPasswordEnteringTheForm() {
        val hash = "ab".repeat(32)
        val link = "hy2://PRIVATE@one.example?pinSHA256=$hash&insecure=1"
        val draft = requireNotNull(ImportPlan.review(link)?.ready).drafts.single()
        val out = draft.outbounds.single()
        val profile = StoredProfile(
            "id", "Линия", "VLESS",
            listOf(StoredOutbound(out.id, out.tag, out.type, out.singBoxJson)), out.id, dnsPolicy = "TUNNEL"
        )
        Frame(profile, ProfileProperty.SERVER, 434, 690, 1.5f).use { frame ->
            with(frame) {
                render()
                click("profile_set_pin")
                val input = node("profile_pin_digest").config[SemanticsProperties.EditableText].text
                assertEquals(hash, input.replace(" ", "").lowercase())
                assertFalse(nodes().flatMap { it.config.getOrNull(SemanticsProperties.Text).orEmpty() }.any { "PRIVATE" in it.text })
                capture("certificate-150")
                click("profile_clear_pin")
                capture("certificate-remove-150")
                click("profile_cancel_pin")
                click("profile_cancel_pin")
                assertEquals(out.singBoxJson, store.load().profiles.single().selectedOutbound!!.singBoxJson)

                click("profile_set_pin")
                set("profile_pin_digest", "12:zz")
                assertTrue(node("profile_apply_pin").config.contains(SemanticsProperties.Disabled))
                val replacement = "1a".repeat(32)
                set("profile_pin_digest", replacement)
                click("profile_pin_chain")
                click("profile_apply_pin")
                set("profile_sni", "new.example")
                click("profile_save")
                val checked = store.load().profiles.single().selectedOutbound!!.singBoxJson
                assertTrue(replacement in checked && "new.example" in checked && "PRIVATE" in checked)
                assertFalse(hash in checked || "insecure" in checked)
                assertEquals(
                    ServerCertificate.Check.PIN_AND_CHAIN,
                    ServerCertificate.read(checked)?.check
                )
            }
        }
    }

    @Test fun theEditorKeepsTheOriginalClientSettingsWhenTheUserChoosesOrdinaryTls() {
        val raw = """{"type":"trojan","tag":"edge","server":"127.0.0.1","server_port":444,
            "password":"PRIVATE","tls":{"enabled":true,"utls":{"enabled":true,"fingerprint":"chrome","future":1}}}"""
        val profile = StoredProfile(
            "id", "Выход", "JSON_PASTE", listOf(StoredOutbound("o", "edge", "trojan", raw)), "o",
            dnsPolicy = "TUNNEL"
        )
        Frame(profile, ProfileProperty.SERVER, 520, 960).use { frame ->
            with(frame) {
                render()
                click("profile_fingerprint")
                click("profile_fingerprint_native")
                node("profile_utls_status")
                capture("native-tls-125")
                click("profile_save")
                val stored = store.load().profiles.single().selectedOutbound!!.singBoxJson
                val tls = Json.parseToJsonElement(stored).jsonObject.getValue("tls").jsonObject
                assertEquals(JsonPrimitive(true), tls["enabled"])
                assertNull(tls["insecure"])
                val client = tls.getValue("utls").jsonObject
                assertEquals(JsonPrimitive(false), client["enabled"])
                assertEquals(JsonPrimitive("chrome"), client["fingerprint"])
                assertEquals(JsonPrimitive(1), client["future"])
            }
        }
    }

    @Test fun disabledTlsAndRequiredClientAreHonestAboutWhichFieldsWillApply() {
        fun profile(tls: String) = StoredProfile(
            "id", "Выход", "JSON_PASTE",
            listOf(
                StoredOutbound(
                    "o", "edge", "vless",
                    """{"type":"vless","tag":"edge","server":"node.example","server_port":443,
                       "uuid":"00000000-0000-4000-8000-000000000000","tls":$tls}"""
                )
            ),
            "o", dnsPolicy = "TUNNEL"
        )
        val off = """{"enabled":false,"server_name":"inactive.example"}"""
        Frame(profile(off), ProfileProperty.SERVER).use { frame ->
            frame.render()
            frame.node("profile_tls_inactive")
            assertNull(frame.tagged("profile_fingerprint"))
            assertNull(frame.tagged("profile_sni"))
        }
        val required = """{"enabled":true,"reality":{"enabled":true},"utls":{"enabled":false,"fingerprint":"chrome"}}"""
        Frame(profile(required), ProfileProperty.SERVER, 520, 960).use { frame ->
            frame.render()
            frame.node("profile_utls_status")
            frame.capture("tls-required-125")
            frame.click("profile_fingerprint")
            frame.node("profile_fingerprint_option_0")
            assertNull(frame.tagged("profile_fingerprint_native"))
        }
    }
}
