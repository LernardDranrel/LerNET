package app.lernet.ui.config

import android.app.Application
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTextReplacement
import app.lernet.engine.compile.DnsDraft
import app.lernet.review.ProfileEditorFixture as Fixture
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@GraphicsMode(GraphicsMode.Mode.NATIVE)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = Application::class, qualifiers = "w320dp-h700dp-mdpi")
class ConfigDnsFlowTest : ConfigEditorFixture() {
    @Test fun leavingProfileDnsRequiresAChoiceBeforeDroppingServerEdits() = Library(false, 150).use {
        with(it) {
            val original = read().dnsJson
            next("profile_open_dns-editor")
            next("profile_dns_PROFILE")
            tap("profile_dns_confirm")
            next("dns_add_server")
            set("host_address", "second.example")
            next("profile_dns_TUNNEL")
            capture("editor-confirm-policy-150", true)
            tap("profile_dns_stay")
            assertEquals("PROFILE", state().dnsPolicy.name)
            assertEquals("second.example", state().dnsServers.last().server)
            next("profile_dns_UNDERLAY")
            tap("profile_dns_revert")
            assertEquals("UNDERLAY", state().dnsPolicy.name)
            assertEquals(1, state().dnsServers.size)
            assertEquals("TUNNEL", read().dnsPolicy.name)
            tap("profile_save")
            awaitState { !state().dirty && !state().saving }
            assertEquals("UNDERLAY", read().dnsPolicy.name)
            assertEquals(original, read().dnsJson)
        }
    }

    @Test fun everyBrokenDnsReferenceCanBeReviewedBeforeRepairAndCancellationPreservesTheGroup() {
        val raw = Fixture.damagedDnsGroup.replace("\"obsolete\"", "\"old1\",\"old2\",\"old3\",\"old4\",\"old5\"")
        Library(false, 125, dns = raw).use {
            with(it) {
                next("profile_open_dns-editor")
                next("dns_edit_group_1")
                val list = ui.onNodeWithTag("dns_group_body")
                list.performScrollToIndex(2)
                val problems = ui.onNodeWithTag("dns_group_problems")
                problems.assertTextContains("Показать все ошибки · 5").performClick()
                list.performScrollToIndex(4)
                ui.onNodeWithText("old5 · Нет такого сервера").assertIsDisplayed()
                capture("editor-group-five-errors-125", true)
                ui.onNodeWithTag("dns_group_apply").assertIsNotEnabled()
                problems.assertTextContains("Свернуть").performClick()
                list.performScrollToIndex(2)
                ui.onNodeWithText("old5 · Нет такого сервера").assertDoesNotExist()
                next("dns_group_repair")
                ui.onNodeWithTag("dns_group_apply").assertIsEnabled()
                tap("dns_group_cancel")
                assertFalse(state().dirty)
                assertEquals(raw, read().dnsJson)
            }
        }
    }

    @Test fun brokenGroupRequiresReviewAndOpeningCustomDurationsDoesNotWriteDefaults() =
        Library(false, 125, dns = Fixture.damagedDnsGroup).use {
            with(it) {
                fun reveal(index: Int) {
                    ui.onNodeWithTag("dns_group_body").performScrollToIndex(index)
                    ui.waitForIdle()
                }
                next("profile_open_dns-editor")
                next("dns_edit_group_1")
                ui.onNodeWithTag("dns_group_apply").assertIsNotEnabled()
                reveal(1)
                ui.onNodeWithText("obsolete · Нет такого сервера").assertIsDisplayed()
                capture("editor-group-repair-125", true)
                tap("dns_group_repair")
                ui.onNodeWithTag("dns_group_apply").assertIsEnabled()
                reveal(6)
                tap("dns_group_times")
                reveal(7)
                tap("dns_group_errors_edit")
                ui.onNodeWithContentDescription("После ошибки").assertTextContains("65").performTextReplacement("35")
                reveal(7)
                tap("dns_group_errors_reset")
                tap("dns_group_errors_edit")
                ui.onNodeWithContentDescription("После ошибки").assertTextContains("65")
                reveal(8)
                tap("dns_group_wins_edit")
                ui.onNodeWithText("Пока поле пустое, останется 750ms").assertIsDisplayed()
                ui.onNodeWithTag("dns_group_wins_reset").assertIsDisplayed()
                capture("editor-group-precise-125", true)
                tap("dns_group_wins_default")
                tap("dns_group_wins_reset")
                tap("dns_group_wins_edit")
                tap("dns_group_apply")
                assertEquals(Fixture.damagedDnsGroup, read().dnsJson)
                assertEquals(listOf("secure"), state().dnsServers.last().group!!.members)
                tap("profile_save")
                awaitState { !state().dirty && !state().saving }
                val stored = read().dnsJson!!
                val group = DnsDraft.read(stored).last().group!!
                assertEquals(listOf("secure"), group.members)
                assertEquals("1m5s", group.errorTtl)
                assertEquals("750ms", group.winTtl)
                assertTrue(stored.contains("extra"))
            }
        }

    @Test fun groupedDnsKeepsSelectionPrivateUntilDraftAndSave() = Library(false, 150).use {
        with(it) {
            fun reveal(index: Int) {
                ui.onNodeWithTag("dns_group_body").performScrollToIndex(index)
                ui.waitForIdle()
            }
            fun seconds(label: String, raw: String) {
                ui.onNodeWithContentDescription(label).assertIsDisplayed().performTextReplacement(raw)
                ui.waitForIdle()
            }
            next("profile_open_dns-editor")
            next("profile_dns_PROFILE")
            tap("profile_dns_confirm")
            next("dns_add_server")
            set("host_address", "second.example")
            next("dns_add_group")
            ui.onNodeWithTag("dns_group_apply").assertIsNotEnabled()
            reveal(3)
            tap("dns_member_0")
            tap("dns_group_cancel")
            assertEquals(2, state().dnsServers.size)
            next("dns_add_group")
            ui.onNodeWithTag("dns_group_apply").assertIsNotEnabled()
            tap("dns_group_mode")
            tap("dns_group_mode_option_1")
            capture("editor-group-150", true)
            reveal(1)
            tap("dns_group_primary")
            reveal(3)
            tap("dns_member_0")
            reveal(4)
            tap("dns_member_-1")
            capture("editor-group-members-150", true)
            reveal(5)
            tap("dns_group_times")
            reveal(6)
            seconds("После ошибки", "0")
            ui.onNodeWithTag("dns_group_apply").assertIsNotEnabled()
            capture("editor-group-error-150", true)
            seconds("После ошибки", "42")
            reveal(7)
            seconds("После быстрого ответа", "60")
            tap("dns_group_apply")
            assertEquals("group-1", state().dnsServers.single { it.primary }.tag)
            assertFalse(read().dnsJson!!.contains("group-1"))
            next("dns_catalogue")
            tap("dns_pick_0")
            ui.onNodeWithTag("dns_remove_0").assertDoesNotExist()
            awaitState { "group-1" in state().fullEngineJson && "fastest" in state().fullEngineJson }
            tap("profile_save")
            awaitState { !state().dirty && !state().saving }
            val stored = read()
            val rows = DnsDraft.read(stored.dnsJson)
            val group = rows.single { it.primary }.group!!
            assertEquals("fastest", group.mode)
            assertEquals("42s", group.errorTtl)
            assertEquals("60s", group.winTtl)
            assertEquals(listOf("secure", "dns-1"), group.members)
            assertEquals(2, rows.count { it.referenced })
            assertTrue(stored.dnsJson!!.contains("PRIVATE"))
        }
    }

    @Test fun severalResolversHaveIndependentFieldsAndNamedPriority() = Library(false, 125).use {
        with(it) {
            next("profile_open_dns-editor")
            next("profile_dns_PROFILE")
            tap("profile_dns_confirm")
            next("dns_add_server")
            set("host_address", "second.example")
            next("dns_type_-1")
            next("dns_type_-1_https")
            next("dns_secure_-1")
            set("dns_tls_name_-1", "dns.example")
            set("dns_path_-1", "/second")
            next("dns_primary_-1")
            assertEquals("dns-1", state().dnsServers.single { it.primary }.tag)
            next("dns_add_server")
            next("dns_catalogue")
            capture("editor-dns-list-125", true)
            tap("dns_pick_0")
            next("dns_invalid_first")
            next("dns_remove_-2")
            tap("dns_remove_cancel")
            assertEquals(3, state().dnsServers.size)
            next("dns_remove_-2")
            tap("dns_remove_confirm")
            next("dns_remove_-1")
            capture("editor-dns-remove-125", true)
            tap("dns_remove_cancel")
            assertEquals(2, state().dnsServers.size)
            assertEquals("9443", state().dnsServers.first().port)
            tap("profile_save")
            awaitState { !state().dirty && !state().saving }
            val stored = read()
            val rows = DnsDraft.read(stored.dnsJson)
            assertEquals("dns-1", DnsDraft.primary(rows)!!.tag)
            assertEquals(listOf("192.0.2.1", "second.example"), rows.map { it.server })
            assertEquals("/second", rows.last().path)
            assertEquals("dns.example", rows.last().tlsName)
            assertEquals("9443", rows.first().port)
            assertTrue(stored.dnsJson.orEmpty().contains("PRIVATE"))
        }
    }
}
