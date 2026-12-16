package app.lernet.desktop

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.AnnotatedString
import app.lernet.engine.compile.DnsDraft
import app.lernet.review.ProfileEditorFixture as Fixture
import app.lernet.ui.controls.ProfileProperty
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalComposeUiApi::class)
class ProfileDnsInputTest : DesktopProfileFixture() {
    @Test fun changingDnsPolicyNeverDropsTheListWithoutConfirmation() = library(false, ProfileProperty.DNS).use { frame ->
        with(frame) {
            render()
            click("profile_dns_PROFILE")
            click("profile_dns_confirm")
            click("dns_add_server")
            set("host_address", "other.example")
            click("profile_dns_TUNNEL")
            capture("confirm-policy-150")
            click("profile_dns_stay")
            node("dns_type_-1")
            click("profile_dns_UNDERLAY")
            click("profile_dns_revert")
            assertNull(tagged("dns_type_-1"))
            assertEquals("TUNNEL", store.load().profiles.single().dnsPolicy)
            click("profile_save")
            assertEquals(1, closed)
            val stored = store.load().profiles.single()
            assertEquals("UNDERLAY", stored.dnsPolicy)
            assertEquals(profile.dnsJson, stored.dnsJson)
        }
    }

    @Test fun repairingAStaleDnsReferenceLeavesPreciseProviderTimeoutsIntactUntilSave() {
        val raw = """{"type":"socks","tag":"edge","server":"127.0.0.1","server_port":444}"""
        val profile = StoredProfile(
            "id", "Группа", "JSON_PASTE", listOf(StoredOutbound("o", "edge", "socks", raw)), "o",
            dnsJson = Fixture.damagedDnsGroup, dnsPolicy = "PROFILE"
        )
        Frame(profile, ProfileProperty.DNS, 440, 780, 1.3f).use { frame ->
            with(frame) {
                fun reveal(index: Int) {
                    assertTrue(node("dns_group_body").config[SemanticsActions.ScrollToIndex].action!!.invoke(index))
                    render()
                }
                render()
                click("dns_edit_group_1")
                assertTrue(node("dns_group_apply").config.contains(SemanticsProperties.Disabled))
                reveal(1)
                capture("group-repair")
                click("dns_group_repair")
                reveal(6)
                click("dns_group_times")
                reveal(7)
                click("dns_group_errors_edit")
                val field = nodes().single { it.config.getOrNull(SemanticsProperties.ContentDescription)?.contains("После ошибки") == true }
                assertEquals("65", field.config[SemanticsProperties.EditableText].text)
                assertTrue(field.config[SemanticsActions.SetText].action!!.invoke(AnnotatedString("45")))
                render()
                reveal(8)
                click("dns_group_wins_edit")
                capture("group-duration")
                click("dns_group_apply")
                assertEquals(profile.dnsJson, store.load().profiles.single().dnsJson)
                click("profile_save")
                assertEquals(1, closed)
                val stored = store.load().profiles.single().dnsJson!!
                val group = DnsDraft.read(stored).last().group!!
                assertEquals(listOf("secure"), group.members)
                assertEquals("45s", group.errorTtl)
                assertEquals("750ms", group.winTtl)
                assertTrue(stored.contains("extra"))
            }
        }
    }

    @Test fun dnsGroupSearchAndEditingWorkAcrossLargeDirectories() {
        val records = (1..200).joinToString(",") {
            """{"type":"udp","tag":"row-$it","server":"192.0.2.$it"}"""
        }
        val raw = """{"type":"socks","tag":"edge","server":"127.0.0.1","server_port":444}"""
        val profile = StoredProfile(
            "id", "Список", "JSON_PASTE", listOf(StoredOutbound("o", "edge", "socks", raw)), "o",
            dnsJson = """{"servers":[$records],"final":"row-1"}""", dnsPolicy = "PROFILE"
        )
        Frame(profile, ProfileProperty.DNS, 420, 690, 1.5f).use { frame ->
            with(frame) {
                fun reveal(index: Int) {
                    assertTrue(node("dns_group_body").config[SemanticsActions.ScrollToIndex].action!!.invoke(index))
                    render()
                }
                render()
                click("dns_add_group")
                click("dns_group_mode")
                click("dns_group_mode_option_2")
                capture("group-150")
                reveal(2)
                set("dns_group_search", "row-200")
                capture("group-match-150")
                click("dns_member_199")
                set("dns_group_search", "row-106")
                click("dns_member_105")
                click("dns_group_apply")
                click("dns_edit_group_-1")
                reveal(2)
                set("dns_group_search", "row-106")
                click("dns_member_105")
                click("dns_group_cancel")
                click("profile_save")
                assertEquals(1, closed)
                val rows = DnsDraft.read(store.load().profiles.single().dnsJson)
                assertEquals(201, rows.size)
                assertEquals("row-1", rows.single { it.primary }.tag)
                assertEquals("parallel", rows.last().group!!.mode)
                assertEquals(listOf("row-200", "row-106"), rows.last().group!!.members)
                assertEquals(2, rows.count { it.referenced })
            }
        }
    }

    @Test fun largeDnsDirectoryUsesAnIndependentSearchAndKeepsTheOriginalWhenOpeningRows() {
        val records = (1..200).joinToString(",") {
            """{"type":"udp","tag":"row-$it","server":"192.0.2.$it"}"""
        }
        val raw = """{"type":"socks","tag":"edge","server":"127.0.0.1","server_port":444}"""
        val profile = StoredProfile(
            "id", "Список", "JSON_PASTE", listOf(StoredOutbound("o", "edge", "socks", raw)), "o",
            dnsJson = """{"servers":[$records],"final":"row-1"}""", dnsPolicy = "PROFILE"
        )
        Frame(profile, ProfileProperty.DNS, 460, 750, 1.5f).use { frame ->
            with(frame) {
                render()
                assertNull(tagged("dns_type_199"))
                click("dns_catalogue")
                set("dns_search", "row-200")
                capture("dns-list-150")
                click("dns_pick_199")
                assertTrue(node("profile_save").config.contains(SemanticsProperties.Disabled))
                click("dns_type_199")
                click("dns_type_199_tls")
                click("dns_secure_199")
                set("dns_tls_name_199", "dns.example")
                click("dns_primary_199")
                click("dns_remove_199")
                capture("dns-remove-150")
                click("dns_remove_cancel")
                back()
                click("profile_open_config-preview")
                click("profile_reveal_json")
                assertNull(tagged("profile_full_json"))
                set("profile_json_query", "192.0.2.200")
                val deadline = System.nanoTime() + 8_000_000_000L
                while (tagged("profile_json_fragment_0") == null && System.nanoTime() < deadline) {
                    Thread.sleep(10)
                    render()
                }
                val snippet = node("profile_json_fragment_0").config[SemanticsProperties.Text].joinToString { it.text }
                assertTrue("192.0.2.200" in snippet)
                capture("json-match-150")
                click("profile_json_copy_all")
                click("profile_cancel_copy")
                assertNull(tagged("profile_json_fragment_0"))
                click("profile_save")
                assertEquals(1, closed)
                val rows = DnsDraft.read(store.load().profiles.single().dnsJson)
                assertEquals(200, rows.size)
                assertEquals("row-200", rows.single { it.primary }.tag)
                assertEquals("dns.example", rows.last().tlsName)
                assertEquals("tls", rows.last().type)
                assertEquals("udp", rows.first().type)
            }
        }
    }
}
