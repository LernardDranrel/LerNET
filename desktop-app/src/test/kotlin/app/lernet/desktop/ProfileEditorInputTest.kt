package app.lernet.desktop

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import app.lernet.config.model.ProfileExtensions
import app.lernet.engine.compile.TlsHandshake
import app.lernet.review.ProfileEditorFixture as Fixture
import app.lernet.ui.controls.ProfileProperty
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalComposeUiApi::class)
class ProfileEditorInputTest : DesktopProfileFixture() {
    @Test fun anOlderAssemblyCannotAcceptNewSettingsBeforeTheEditorRedraws() {
        library(false).use { frame ->
            with(frame) {
                render()
                val original = store.load().profiles.single()
                set("profile_name", "Из редактора")
                holdLibrary()
                controller.settings.setLogLevel("debug")
                click("profile_save")
                assertEquals(0, closed)
                assertEquals(original, store.load().profiles.single())
                assertTrue(node("profile_inspect_path").config.contains(SemanticsProperties.Disabled))
                releaseLibrary()
                val reason = nodes().flatMap { it.config.getOrNull(SemanticsProperties.Text).orEmpty() }
                assertTrue(reason.any { it.text == "Уровень журнала" })
                assertTrue(reason.any { it.text == "Предупреждения → Отладка" })
                capture("updated-preview-150")
                click("profile_inspect_path")
                node("profile_copy_json")
                assertEquals(original, store.load().profiles.single())
                assertEquals(0, closed)
                click("profile_save")
                assertEquals(1, closed)
                assertEquals("Из редактора", store.load().profiles.single().name)
            }
        }
    }

    @Test fun anExitChoiceWaitsForANewPreviewButMotionPreferencesDoNotInvalidateIt() {
        library(true).use { frame ->
            with(frame) {
                render()
                choose(2)
                holdLibrary()
                controller.settings.setLogLevel("debug")
                click("profile_save")
                assertEquals(0, closed)
                assertEquals("o1", store.load().profiles.single().selectedOutboundId)
                assertTrue(node("profile_inspect_path").config.contains(SemanticsProperties.Disabled))
                releaseLibrary()
                click("profile_inspect_path")
                node("profile_subscription_preview")
                node("effective_OTHERWISE")
                assertNull(tagged("profile_copy_json"))
                assertNull(tagged("cfg-subscription-copy"))
                capture("updated-provider-150")
                back()
                node("cfg-subscription-copy")
                holdLibrary()
                controller.settings.setReduceMotion(!controller.state.value.saved.reduceMotion)
                click("profile_save")
                assertEquals(1, closed)
                assertEquals("o2", store.load().profiles.single().selectedOutboundId)
            }
        }
    }

    @Test fun anOutsideRenameCanBeCombinedWithTheEditedExitsWithoutSaving() {
        library(false, ProfileProperty.SERVER).use { frame ->
            with(frame) {
                render()
                val original = store.load().profiles.single()
                set("profile_service", "Primary")
                choose(2)
                set("profile_path", "/backup")
                back()
                controller.library.rename(original.id, "Из библиотеки")
                render()
                click("profile_save")
                node("profile_merge")
                capture("merge-150")
                val stale = node("profile_merge").config[SemanticsActions.OnClick].action!!
                click("profile_keep_draft")
                click("profile_save")
                stale.invoke()
                render()
                node("profile_conflict")
                click("profile_merge")
                assertNull(tagged("profile_conflict"))
                node("profile_changes")
                assertEquals(0, closed)
                val before = store.load().profiles.single()
                assertEquals(original.outbounds, before.outbounds)
                assertEquals(original.selectedOutboundId, before.selectedOutboundId)
                assertEquals("Из библиотеки", before.name)
                click("profile_save")
                val saved = store.load().profiles.single()
                assertEquals(1, closed)
                assertEquals("Из библиотеки", saved.name)
                assertEquals("o2", saved.selectedOutboundId)
                assertTrue("Primary" in saved.outbounds.first().singBoxJson)
                assertTrue("/backup" in requireNotNull(saved.selectedOutbound).singBoxJson)
            }
        }
    }

    @Test fun bothNamesRequireAChoiceAndAnOlderDraftCannotReplaceALaterRename() {
        library(false).use { frame ->
            with(frame) {
                render()
                val id = store.load().profiles.single().id
                set("profile_name", "Из редактора")
                click("profile_mode_FULL_VPN")
                controller.library.rename(id, "Дом")
                render()
                click("profile_save")
                assertTrue(node("profile_merge").config.contains(SemanticsProperties.Disabled))
                click("profile_merge_NAME_DRAFT")
                capture("merge-choice-150")
                controller.library.rename(id, "Второе имя")
                render()
                click("profile_merge")
                assertEquals("Второе имя", store.load().profiles.single().name)
                click("profile_save")
                node("profile_conflict")
                assertTrue(node("profile_merge").config.contains(SemanticsProperties.Disabled))
                click("profile_merge_NAME_LIBRARY")
                click("profile_merge")
                assertNull(tagged("profile_conflict"))
                assertEquals(0, closed)
                click("profile_save")
                val saved = store.load().profiles.single()
                assertEquals(1, closed)
                assertEquals("Второе имя", saved.name)
                assertEquals("FULL_VPN", saved.modeOverride)
            }
        }
    }

    @Test fun staleApprovalCannotSaveAnOlderDraftAndLargePropertySetsStaySearchable() {
        val raw = """{"type":"socks","tag":"main","server":"127.0.0.1","server_port":4500}"""
        val entries = (1..800).joinToString(",") { """"opt-$it":"hidden-$it"""" }
        val profile = StoredProfile(
            "id", "Список", "JSON_PASTE", listOf(StoredOutbound("o", "main", "socks", raw)), "o",
            extensionsJson = "{$entries}", dnsPolicy = "TUNNEL"
        )
        Frame(profile, ProfileProperty.EXTENSIONS, 420, 660, 1.5f).use { frame ->
            with(frame) {
                render()
                assertNull(tagged("extension_row_799"))
                click("extension_list")
                set("extension_search", "hidden-800")
                assertNull(tagged("extension_row_799"))
                set("extension_search", "opt-800")
                capture("property-search-150")
                click("extension_row_799")
                set("extension_value", "updated")
                click("extension_apply")
                val stale = node("profile_save").config[SemanticsActions.OnClick].action!!
                back()
                set("profile_name", "")
                assertTrue(node("profile_save").config.contains(SemanticsProperties.Disabled))
                stale.invoke()
                render()
                assertEquals(0, closed)
                assertEquals(profile.extensionsJson, store.load().profiles.single().extensionsJson)
                set("profile_name", "Список")
                click("profile_save")
                assertEquals(1, closed)
                val properties = ProfileExtensions.parse(store.load().profiles.single().extensionsJson!!)
                assertEquals(800, properties.size)
                assertEquals("\"updated\"", properties.getValue("opt-800").toString())
                assertEquals("\"hidden-799\"", properties.getValue("opt-799").toString())
            }
        }
    }

    @Test fun grpcChangesAreReversibleAndAConcurrentRenameRequiresReload() {
        val raw = """{"type":"vless","tag":"vpn","server":"node.example","server_port":443,
            "uuid":"00000000-0000-4000-8000-000000000000","tls":{"enabled":true},
            "transport":{"type":"grpc","service_name":"old","idle_timeout":"4m"}}"""
        val profile = StoredProfile(
            "id", "Работа", "VLESS", listOf(StoredOutbound("o", "vpn", "vless", raw)),
            "o", dnsPolicy = "TUNNEL"
        )
        Frame(profile, ProfileProperty.SERVER).use { frame ->
            with(frame) {
                render()
                assertNull(tagged("profile_path"))
                assertNull(tagged("profile_transport_mode"))
                node("profile_fingerprint")
                set("profile_sni", "https://example.net/")
                assertTrue(node("profile_save").config.contains(SemanticsProperties.Disabled))
                assertEquals(raw, store.load().profiles.single().selectedOutbound!!.singBoxJson)
                set("profile_sni", "example.net")
                set("profile_service", "Updated")
                capture("grpc")
                back()
                click("profile_changes")
                click("profile_restore_SNI")
                assertNull(tagged("profile_restore_SNI"))
                node("profile_restore_SERVICE")
                click("profile_open_config-preview")
                assertNull(tagged("profile_full_json"))
                click("profile_copy_json")
                click("profile_cancel_copy")
                assertNull(tagged("profile_full_json"))
                click("profile_reveal_json")
                val full = node("profile_full_json").config[SemanticsProperties.Text].joinToString { it.text }
                assertTrue(full.contains("Updated"))
                assertFalse(full.contains("clash_api"))
                assertFalse(full.contains("external_controller"))
                click("profile_reveal_json")
                back()
                controller.library.rename("id", "Из библиотеки")
                render()
                click("profile_save")
                node("profile_conflict")
                click("profile_keep_draft")
                node("profile_changes")
                assertEquals("Из библиотеки", store.load().profiles.single().name)
                click("profile_save")
                click("profile_reload")
                assertNull(tagged("profile_changes"))
                set("profile_name", "Из редактора")
                click("profile_mode_FULL_VPN")
                click("profile_open_profile-edit")
                set("profile_service", "NewService")
                click("profile_save")
                val saved = store.load().profiles.single()
                assertEquals(1, closed)
                assertEquals("Из редактора", saved.name)
                assertEquals("FULL_VPN", saved.modeOverride)
                val json = saved.selectedOutbound!!.singBoxJson
                assertTrue("NewService" in json && "idle_timeout" in json)
                assertFalse("\"path\"" in json || "server_name" in json)
                assertEquals(TunnelStatus.STOPPED, controller.tunnel.state.value.status)
            }
        }
    }

    @Test fun changingAndRecheckingAnExitKeepsTheLastExplicitChoice() {
        library(false, ProfileProperty.SERVER).use { frame ->
            with(frame) {
                render()
                set("profile_service", "Primary")
                set("profile_sni", "invalid:/")
                choose(2, "filter-150")
                assertNull(tagged("profile_service"))
                set("profile_path", "/backup")
                assertTrue(node("profile_save").config.contains(SemanticsProperties.Disabled))
                click("profile_problem")
                capture("check-inactive-150")
                click("profile_inactive_cancel")
                node("profile_path")
                assertEquals("o1", store.load().profiles.single().selectedOutboundId)
                click("profile_problem")
                click("profile_inactive_select")
                node("profile_service")
                set("profile_sni", "valid.example")
                choose(2)
                back()
                click("profile_changes")
                click("profile_other_exits")
                capture("other-exits-150")
                click("profile_undo_1_SNI")
                assertNull(tagged("profile_undo_1_SNI"))
                node("profile_undo_1_SERVICE")
                click("profile_other_close")
                click("profile_open_dns-editor")
                click("profile_dns_PROFILE")
                click("profile_dns_cancel")
                assertTrue(node("profile_dns_TUNNEL").config[SemanticsProperties.Selected])
                click("profile_dns_PROFILE")
                click("profile_dns_confirm")
                click("dns_inherit_0")
                click("dns_secure_0")
                set("dns_tls_name_0", "new.example")
                set("dns_path_0", "/custom-dns")
                back()
                click("profile_cancel")
                capture("discard-150")
                click("profile_stay")
                assertEquals(0, closed)
                click("profile_save")
                assertEquals(1, closed)
                val saved = store.load().profiles.single()
                assertEquals("o2", saved.selectedOutboundId)
                assertEquals(Fixture.rows.map { it.id }, saved.outbounds.map { it.id })
                assertTrue("Primary" in saved.outbounds.first().singBoxJson)
                assertFalse("valid.example" in saved.outbounds.first().singBoxJson)
                assertTrue("/backup" in saved.outbounds[1].singBoxJson)
                assertEquals(Fixture.rows.last().singBoxJson, saved.outbounds.last().singBoxJson)
                val dns = saved.dnsJson.orEmpty()
                assertTrue("/custom-dns" in dns && "new.example" in dns && "PRIVATE" in dns && "9443" !in dns)
                assertEquals(TunnelStatus.STOPPED, controller.tunnel.state.value.status)
            }
        }
    }

    @Test fun aLegacyModeCanBePickedAgainAndPropertiesAreTyped() {
        val raw = """{"type":"vless","tag":"edge","server":"127.0.0.1","server_port":444,"tls":{"enabled":true,
            "utls":{"enabled":true,"fingerprint":"from-source"}},"transport":{"type":"xhttp","mode":"legacy","path":"/ok"},
            "uuid":"00000000-0000-4000-8000-000000000000"}"""
        val profile = StoredProfile(
            "id", "Список", "JSON_PASTE", listOf(StoredOutbound("o", "edge", "vless", raw)), "o",
            dnsPolicy = "TUNNEL"
        )
        Frame(profile, ProfileProperty.SERVER, 480, 720, 1.5f).use { frame ->
            with(frame) {
                render()
                click("profile_fingerprint")
                click("profile_fingerprint_option_2")
                click("profile_fingerprint")
                click("profile_fingerprint_option_" + TlsHandshake.CHOICES.size)
                click("profile_transport_mode")
                click("profile_transport_mode_option_1")
                click("profile_transport_mode")
                click("profile_transport_mode_option_5")
                assertTrue(node("profile_save").config.contains(SemanticsProperties.Disabled))
                back()
                click("profile_open_extensions")
                click("extension_add")
                set("extension_name", "ready")
                click("extension_FLAG")
                click("extension_flag_true")
                capture("flag-150")
                click("extension_apply")
                click("extension_add")
                set("extension_name", "limit")
                click("extension_NUMBER")
                set("extension_value", "12,5")
                assertTrue(node("extension_apply").config.contains(SemanticsProperties.Disabled))
                set("extension_value", "12.5")
                click("extension_apply")
                click("profile_save")
                assertEquals(1, closed)
                val saved = store.load().profiles.single()
                assertEquals(raw, saved.selectedOutbound!!.singBoxJson)
                assertEquals("""{"ready":true,"limit":12.5}""", saved.extensionsJson)
            }
        }
    }

    @Test fun aMissingSelectionStillHasAnExitFromTheEditor() {
        val bad = StoredProfile("bad", "Пустая кассета", "JSON_PASTE", emptyList(), "missing")
        Frame(bad, ProfileProperty.DETAILS, 420, 620, 1.5f).use { frame ->
            with(frame) {
                render()
                node("profile_missing")
                capture("missing-150")
                click("profile_close_missing")
                assertEquals(1, closed)
            }
        }
    }
}
