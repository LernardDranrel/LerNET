package app.lernet.ui.config

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import app.lernet.config.model.ProfileExtensions
import app.lernet.config.model.ServerCertificate
import app.lernet.config.repo.EditorUpdate
import app.lernet.engine.compile.DnsDraft
import app.lernet.engine.compile.ProfilePart
import app.lernet.review.ProfileEditorFixture as Fixture
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@GraphicsMode(GraphicsMode.Mode.NATIVE)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = Application::class, qualifiers = "w320dp-h700dp-mdpi")
class ConfigExitFlowTest : ConfigEditorFixture() {
    @Test fun independentlyEditedExitsStayInPlaceUntilAnExplicitSave() = Library(false, 150).use {
        with(it) {
            editTwoExitsAndCorrectTheFirst()
            back()
            next("profile_changes")
            next("profile_other_exits")
            capture("editor-other-exits-150", true)
            tap("profile_other_close")
            editProfileResolver()
            back()
            capture("editor-discard-150", true)
            tap("profile_stay")
            assertEquals(0, left)
            tap("profile_save")
            awaitState { !state().dirty && !state().saving }
            val saved = read()
            assertEquals("o2", saved.selectedOutboundId)
            assertEquals(Fixture.rows.map { it.id }, saved.outbounds.map { it.id })
            assertTrue("Primary" in saved.outbounds.first().singBoxJson)
            assertTrue("/backup" in saved.outbounds[1].singBoxJson)
            assertEquals(Fixture.rows.last().singBoxJson, saved.outbounds.last().singBoxJson)
            val dns = saved.dnsJson.orEmpty()
            assertTrue("/custom-dns" in dns && "new.example" in dns && "PRIVATE" in dns && "9443" !in dns)
            choose(120)
            tap("profile_save")
            awaitState { !state().dirty && !state().saving }
            assertEquals("o120", read().selectedOutboundId)
            choose(1)
            assertEquals("Primary", state().path)
            back()
            tap("profile_discard")
            assertEquals(1, left)
            assertEquals("o120", read().selectedOutboundId)
        }
    }

    private fun Library.editTwoExitsAndCorrectTheFirst() {
        assertFalse(state().missing)
        next("profile_exit_picker")
        find("not-in-catalogue")
        awaitState { ui.onAllNodesWithText("Совпадений нет").fetchSemanticsNodes().isNotEmpty() }
        capture("editor-filter-empty-150", true)
        tap("profile_exit_close")
        assertFalse(state().dirty)
        next("profile_open_profile-edit")
        next("host_dial")
        tap("host_dial_cancel")
        assertEquals("node-1.example", state().server)
        set("profile_service", "Primary")
        set("profile_sni", "invalid:/")
        choose(2, "editor-filter-150")
        ui.onNodeWithTag("profile_service").assertDoesNotExist()
        assertEquals("/private", state().path)
        set("profile_path", "/backup")
        tap("profile_save")
        awaitState { state().inactiveIssue?.part == ProfilePart.SNI }
        capture("editor-check-inactive-150", true)
        tap("profile_inactive_cancel")
        assertEquals(2, state().exits!!.active.number)
        assertEquals("o1", read().selectedOutboundId)
        tap("profile_save")
        awaitState { state().inactiveIssue != null }
        next("profile_inactive_undo")
        awaitState { state().inactiveIssue == null && !state().previewPending }
        assertEquals(2, state().exits!!.active.number)
        assertTrue(state().fullEngineJson.contains("node-2.example"))
        assertFalse(state().fullEngineJson.contains("node-1.example"))
        assertEquals(setOf(ProfilePart.SERVICE), state().exits!!.edits.single().parts)
    }

    private fun Library.editProfileResolver() {
        next("profile_open_dns-editor")
        next("profile_dns_PROFILE")
        tap("profile_dns_cancel")
        assertEquals("TUNNEL", state().dnsPolicy.name)
        next("profile_dns_PROFILE")
        tap("profile_dns_confirm")
        next("dns_inherit_0")
        next("dns_secure_0")
        set("dns_tls_name_0", "new.example")
        set("dns_path_0", "/custom-dns")
        back()
    }

    @Test
    @Config(qualifiers = "w720dp-h360dp-land-mdpi")
    fun aChangedCassetteLeavesRoomForTheEditorInLandscape() = Library(false, 150, workspace = true).use {
        with(it) {
            ui.onNodeWithTag("workspace_joined").assertIsDisplayed()
            ui.onNodeWithTag("workspace_library").assertIsDisplayed()
            ui.onNodeWithTag("workspace_footer").assertIsDisplayed()
            choose(120)
            awaitState { !state().previewPending }
            ui.onNodeWithTag("profile_save").assertIsDisplayed().assertIsEnabled()
            val viewport = ui.onNodeWithTag("profile_body").fetchSemanticsNode().boundsInWindow
            assertTrue("The form lost its viewport: $viewport", viewport.height >= 115)
            ui.onNodeWithTag("profile_exit_picker").assertIsDisplayed()
            capture("editor-changed-land-150")
            ui.onNodeWithTag("session_inspector").assertIsDisplayed().performClick()
            ui.waitForIdle()
            ui.onNodeWithTag("inspector_close").assertIsDisplayed()
            ui.runOnIdle { ui.activity.onBackPressedDispatcher.onBackPressed() }
            ui.waitForIdle()
            ui.onNodeWithTag("inspector_close").assertDoesNotExist()
            ui.onNodeWithTag("profile_discard").assertDoesNotExist()
            ui.onNodeWithTag("profile_save").assertIsDisplayed().assertIsEnabled()
            assertTrue(state().dirty)
            assertEquals(120, state().exits!!.active.number)
            next("profile_open_dns-editor")
            next("profile_dns_PROFILE")
            tap("profile_dns_confirm")
            next("dns_add_server")
            set("host_address", "second.example")
            next("dns_add_group")
            capture("editor-group-land-150", true)
            tap("dns_group_cancel")
            tap("profile_save")
            awaitState { !state().dirty && !state().saving }
            assertEquals("o120", read().selectedOutboundId)
            assertEquals(2, DnsDraft.read(read().dnsJson).size)
        }
    }

    @Test fun aLegacyInsecureServerAcceptsAPastedCertificateWithUndoAndAnHonestPreview() {
        val raw = """{"type":"hysteria2","tag":"main","server":"one.example","server_port":443,
            "password":"PRIVATE","tls":{"enabled":true,"insecure":true}}"""
        Library(false, 150, localJson = raw).use {
            with(it) {
                next("profile_open_profile-edit")
                ui.onNodeWithTag("profile_certificate_status").assertTextContains("отключена", substring = true)
                next("profile_enable_trust")
                awaitState { !state().previewPending && state().dirty }
                assertFalse("insecure" in state().fullEngineJson)
                back()
                next("profile_changes")
                next("profile_restore_CERTIFICATE")
                awaitState { !state().dirty }
                next("profile_open_profile-edit")
                next("profile_set_pin")
                set("profile_pin_digest", "A8:09")
                ui.onNodeWithTag("profile_apply_pin").assertIsNotEnabled()
                capture("editor-pin-incomplete-150", true)
                val hash = "a809".repeat(16)
                set("profile_pin_digest", hash.uppercase().chunked(2).joinToString(":"))
                next("profile_pin_chain")
                capture("editor-pin-150", true)
                tap("profile_apply_pin")
                awaitState { !state().previewPending && hash in state().fullEngineJson }
                assertFalse("insecure" in state().fullEngineJson)
                assertEquals(raw, read().outbounds.single().singBoxJson)
                ui.onNodeWithTag("profile_certificate_status").assertTextContains("только отпечаток", substring = true)
                tap("profile_save")
                awaitState { !state().dirty && !state().saving }
                val saved = read().outbounds.single().singBoxJson
                assertTrue(hash in saved && "PRIVATE" in saved)
                assertEquals(ServerCertificate.Check.PIN_ONLY, ServerCertificate.read(saved)?.check)
            }
        }
    }

    @Test fun providerPinIsInspectableWithoutAWritePathOrARequest() {
        val hash = "a809".repeat(16)
        val raw = """{"type":"hysteria2","tag":"main","server":"one.example","server_port":443,
            "password":"PRIVATE","tls":{"enabled":true},"lernet_certificate":{"sha256":"$hash","pin_only":false}}"""
        Library(true, 125, localJson = raw).use {
            with(it) {
                ui.onNodeWithTag("profile_set_pin").assertDoesNotExist()
                ui.onNodeWithTag("profile_read_pin").assertDoesNotExist()
                next("profile_view_pin")
                ui.onNodeWithTag("profile_read_pin").performScrollTo().assertTextContains(
                    List(4) { "A809A809 A809A809" }.joinToString("\n"),
                )
                capture("editor-provider-pin-125")
                next("profile_view_pin")
                ui.onNodeWithTag("profile_read_pin").assertDoesNotExist()
                assertEquals(raw, read().outbounds.single().singBoxJson)
                assertEquals(0, requests.get())
                assertFalse(state().dirty)
            }
        }
    }

    @Test fun providerRowsRemainReadOnlyWhileTheLocalExitCanChange() = Library(true, 125).use {
        with(it) {
            assertEquals(Fixture.url, state().subscriptionUrl)
            val original = read()
            ui.onNodeWithTag("profile_open_profile-edit").assertDoesNotExist()
            choose(120)
            capture("editor-provider-pending-125")
            ui.onNodeWithTag("cfg-subscription-copy").assertIsNotEnabled()
            ui.onNodeWithTag("cfg-subscription-refresh").assertIsNotEnabled()
            ui.runOnIdle {
                vm.onIntent(ConfigEditorIntent.Server("wrong.example"))
                vm.onIntent(ConfigEditorIntent.RefreshSubscription)
                vm.onIntent(ConfigEditorIntent.CopySubscription)
            }
            assertEquals(0, requests.get())
            assertEquals(1, all().size)
            assertEquals("node-120.example", state().server)
            awaitState { !state().previewPending }
            tap("profile_save")
            awaitState { !state().dirty && !state().saving }
            val selected = read()
            assertEquals(original.outbounds, selected.outbounds)
            assertEquals("o120", selected.selectedOutboundId)
            next("cfg-subscription-copy")
            awaitState { !state().subscriptionBusy }
            val copy = all().single { it.id != original.id }.let { runBlocking { requireNotNull(repo.getProfile(it.id)) } }
            assertNull(copy.subscriptionUrl)
            assertEquals(selected.selectedOutbound()!!.singBoxJson, copy.selectedOutbound()!!.singBoxJson)
            awaitState { ui.onAllNodesWithTag("message_action").fetchSemanticsNodes().isNotEmpty() }
            ui.onNodeWithTag("cfg-subscription-copy").assertIsNotEnabled()
            capture("editor-copy-ready-125")
            assertNull(openedCopy)
            tap("message_action")
            ui.onNodeWithTag("cfg-subscription-copy").assertIsEnabled()
            assertEquals(copy.id, openedCopy)
            assertEquals(0, left)
            runBlocking {
                val before = requireNotNull(repo.routes.profileRoutes(selected.id))
                assertEquals(selected, before.profile)
                repo.routes.saveEditor(before, EditorUpdate.Subscription("o1"))
            }
            next("cfg-subscription-copy")
            awaitState { !state().subscriptionBusy && state().conflict != null }
            assertEquals(2, all().size)
            tap("profile_reload")
            awaitState { state().exits?.active?.number == 1 }
            next("cfg-subscription-refresh")
            awaitState { !state().subscriptionBusy && requests.get() == 1 }
            assertNotNull(state().subscriptionNote)
            assertEquals("o1", read().selectedOutboundId)
        }
    }

    @Test fun ordinaryTlsCanKeepTheCertificateAndOmitTheBrowserFingerprintThroughSave() = Library(false, 125).use {
        with(it) {
            next("profile_open_profile-edit")
            next("profile_fingerprint")
            next("profile_fingerprint_native")
            awaitState { !state().previewPending && state().dirty }
            ui.onNodeWithTag("profile_fingerprint").assertTextContains("Без uTLS")
            ui.onNodeWithTag("profile_utls_status").performScrollTo().assertIsDisplayed()
            capture("editor-native-tls-125")
            fun assertOrdinaryTls(raw: String) {
                val root = Json.parseToJsonElement(raw).jsonObject
                val outbound = root["outbounds"]?.jsonArray?.first()?.jsonObject ?: root
                val tls = outbound.getValue("tls").jsonObject
                assertEquals(JsonPrimitive(true), tls["enabled"])
                assertEquals(JsonPrimitive(false), tls.getValue("utls").jsonObject["enabled"])
                assertNull(tls["insecure"])
            }
            assertOrdinaryTls(state().fullEngineJson)
            back()
            next("profile_changes")
            next("profile_restore_FINGERPRINT")
            awaitState { !state().dirty }
            assertFalse(state().utlsDisabled)
            next("profile_open_profile-edit")
            next("profile_fingerprint")
            next("profile_fingerprint_native")
            awaitState { !state().previewPending && state().dirty }
            tap("profile_save")
            awaitState { !state().dirty && !state().saving }
            assertTrue(state().utlsDisabled)
            assertOrdinaryTls(read().selectedOutbound()!!.singBoxJson)
            assertOrdinaryTls(state().fullEngineJson)
        }
    }

    @Test fun typedPropertiesAndFingerprintSaveTheirTypesWithoutLeakingIntoTheEngine() = Library(false, 150).use {
        with(it) {
            next("profile_open_profile-edit")
            next("profile_fingerprint")
            next("profile_fingerprint_option_2")
            assertEquals("chrome", state().fingerprint)
            back()
            next("profile_open_extensions")
            next("extension_note")
            set("extension_value", "На выходные")
            tap("extension_apply")
            next("extension_add")
            set("extension_name", "ready")
            next("extension_FLAG")
            next("extension_flag_true")
            capture("editor-flag-150", true)
            tap("extension_apply")
            next("extension_add")
            set("extension_name", "weight")
            next("extension_NUMBER")
            set("extension_value", "2,5")
            ui.onNodeWithTag("extension_apply").assertIsNotEnabled()
            set("extension_value", "-2.5")
            tap("extension_apply")
            next("extension_add")
            set("extension_name", "extra")
            next("extension_STRUCTURE")
            set("extension_value", "unquoted")
            ui.onNodeWithTag("extension_apply").assertIsNotEnabled()
            set("extension_value", """{"color":"blue"}""")
            tap("extension_apply")
            next("extension_row_0")
            next("extension_remove")
            tap("extension_remove_cancel")
            tap("extension_cancel")
            tap("profile_save")
            awaitState { !state().dirty && !state().saving }
            val saved = read()
            val fields = ProfileExtensions.parse(requireNotNull(saved.extensionsJson))
            assertEquals("true", fields["ready"].toString())
            assertEquals("-2.5", fields["weight"].toString())
            assertEquals("""{"color":"blue"}""", fields["extra"].toString())
            assertEquals(4, fields.size)
            assertTrue(saved.selectedOutbound()!!.singBoxJson.contains("chrome"))
            assertFalse(state().fullEngineJson.contains("На выходные") || state().fullEngineJson.contains("blue"))
        }
    }
}
