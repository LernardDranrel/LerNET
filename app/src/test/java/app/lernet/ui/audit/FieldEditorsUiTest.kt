package app.lernet.ui.audit

import android.app.Application
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import app.lernet.config.model.NormalizedOutbound
import app.lernet.config.model.ProfileExtensions
import app.lernet.config.model.ProfileFacts
import app.lernet.engine.compile.DnsDraft
import app.lernet.engine.compile.DnsServerDraft
import app.lernet.ui.controls.CompareProfiles
import app.lernet.ui.controls.ComparisonSlot
import app.lernet.ui.controls.DnsServersEditor
import app.lernet.ui.controls.HostOptions
import app.lernet.ui.controls.NetworkHostField
import app.lernet.ui.controls.ProfileExtensionsEditor
import app.lernet.ui.controls.ProfileJsonPanel
import app.lernet.ui.nav.Dest
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = Application::class, qualifiers = "w390dp-h844dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FieldEditorsUiTest : ScreenFixture() {
    @Test fun changingHostOrCancellingRetiresTheAddressReplacement() {
        val host = mutableStateOf("resolver.example")
        val changes = mutableListOf<String>()
        show(Dest.Config) {
            NetworkHostField("Сервер", host.value, {
                changes.add(it)
                host.value = it
            })
        }
        fun command(tag: String) = rule.onNodeWithTag(tag).fetchSemanticsNode().config[SemanticsActions.OnClick].action!!
        fun prepare() {
            rule.onNodeWithTag("host_dial").performClick()
            rule.onNodeWithTag("dns_ipv4_0").performTextReplacement("192.0.2.77")
            rule.onNodeWithTag("host_dial_set").assertIsEnabled()
        }
        prepare()
        val cancel = command("host_dial_cancel")
        val old = command("host_dial_set")
        rule.runOnIdle {
            cancel()
            old()
            check(changes.isEmpty())
        }
        prepare()
        val beforeSwitch = command("host_dial_set")
        rule.runOnIdle { host.value = "another.example" }
        rule.onNodeWithTag("host_dial_set").assertDoesNotExist()
        rule.runOnIdle { beforeSwitch() }
        rule.onNodeWithTag("host_address").assertTextContains("another.example")
        prepare()
        val earlier = command("host_dial_set")
        rule.onNodeWithTag("dns_ipv4_3").performTextReplacement("78")
        rule.runOnIdle {
            earlier()
            check(changes.isEmpty())
        }
        val fresh = command("host_dial_set")
        rule.runOnIdle {
            fresh()
            fresh()
            check(changes == listOf("192.0.2.78"))
        }
    }

    @Test
    @Config(qualifiers = "w320dp-h690dp-xhdpi")
    fun anAmbiguousIpCanBeReviewedInDecimalWithoutOverwritingTheInput() {
        val host = mutableStateOf("010.000.1.8")
        show(Dest.Config, 125) {
            NetworkHostField(
                "IP назначения",
                host.value,
                { host.value = it },
                options = HostOptions(numericOnly = true),
            )
        }
        rule.onNodeWithText("10.0.1.8", substring = true).assertIsDisplayed()
        shot("android-address-leading-zero")
        rule.onNodeWithTag("host_dial").performClick()
        rule.onNodeWithTag("host_dial_set").assertIsEnabled()
        rule.onNodeWithTag("dns_ipv4_0").assertTextContains("10")
        rule.onNodeWithTag("dns_ipv4_1").assertTextContains("0")
        shot("android-address-leading-zero-review", dialog = true)
        rule.onNodeWithTag("host_dial_cancel").performClick()
        rule.runOnIdle { check(host.value == "010.000.1.8") }
        rule.onNodeWithTag("host_dial").performClick()
        rule.onNodeWithTag("host_dial_set").performClick()
        rule.runOnIdle { check(host.value == "10.0.1.8") }
    }

    @Test fun switchingToDrumsCanBeCancelledAndAFullAddressCanBePasted() {
        val host = mutableStateOf("resolver.example")
        show(Dest.Config) {
            NetworkHostField("Сервер", host.value, { host.value = it })
        }
        rule.onNodeWithTag("host_dial").performClick()
        rule.onNodeWithTag("host_dial_set").assertIsNotEnabled()
        rule.onNodeWithTag("dns_ipv4_0").performTextReplacement("192.0.2.77")
        rule.onNodeWithTag("host_dial_set").assertIsEnabled()
        shot("android-address-draft", dialog = true)
        rule.onNodeWithTag("host_dial_cancel").performClick()
        rule.runOnIdle { check(host.value == "resolver.example") }
        rule.onNodeWithTag("host_dial").performClick()
        rule.onNodeWithTag("dns_ipv4_0").performTextReplacement("192.0.2.77")
        rule.onNodeWithTag("host_dial_set").performClick()
        rule.runOnIdle { check(host.value == "192.0.2.77") }
        rule.onNodeWithTag("host_text").performClick()
        rule.onNodeWithTag("host_address").performTextReplacement("example.test:443")
        rule.onNodeWithText("Порт задаётся в отдельном поле").assertIsDisplayed()
    }

    @Test fun dnsSelectionDoesNotModifyExplicitPortsWithoutAsking() {
        val rows = mutableStateOf(
            listOf(
                DnsServerDraft(0, "tls", "Первый", "dns.example", "", "5353"),
                DnsServerDraft(1, "udp", "Второй", "other.example", "")
            )
        )
        show(Dest.Config) {
            Column(
                Modifier.verticalScroll(rememberScrollState())
            ) {
                DnsServersEditor(rows.value) { rows.value = it }
            }
        }
        rule.onNodeWithTag("dns_primary_1").performScrollTo().performClick()
        rule.runOnIdle {
            check(DnsDraft.primary(rows.value)?.index == 1)
            check(rows.value.first().port == "5353")
        }
        rule.onNodeWithTag("dns_inherit_0").performScrollTo().performClick()
        rule.runOnIdle { check(rows.value.first().port.isEmpty()) }
        shot("android-dns-primary")
    }

    @Test fun largeJsonRequiresDisclosureAndCopiesTheEntireTextEvenWhileSearching() {
        val raw = """{"long":"${"a".repeat(90_000 - 11)}переход${"b".repeat(20_000)}","end":"Проверка"}"""
        var copied: String? = null
        show(Dest.Config, 125) {
            ProfileJsonPanel(raw) {
                copied = it
                true
            }
        }
        fun search(value: String) {
            rule.onNodeWithTag("profile_json_query").performTextReplacement(value)
            rule.mainClock.advanceTimeBy(180)
            rule.waitUntil(10_000) {
                rule.onAllNodesWithTag("profile_json_fragment_0").fetchSemanticsNodes().isNotEmpty()
            }
        }
        rule.onNodeWithTag("profile_json_fragment_0").assertDoesNotExist()
        rule.onNodeWithTag("profile_reveal_json").performClick()
        search("переход")
        rule.onNodeWithTag("profile_json_feedback").assertTextContains("Фрагментов с совпадениями · 2")
        search("Проверка")
        rule.onNodeWithTag("profile_json_fragment_0").assertTextContains("Проверка", substring = true)
        shot("android-long-json-125", true)
        rule.onNodeWithTag("profile_json_copy_all").performClick()
        rule.runOnIdle { check(copied == null) }
        rule.onNodeWithTag("profile_cancel_copy").performClick()
        rule.onNodeWithTag("profile_json_fragment_0").assertDoesNotExist()
        rule.onNodeWithTag("profile_reveal_json").performClick()
        search("Проверка")
        rule.onNodeWithTag("profile_json_copy_all").performClick()
        rule.onNodeWithTag("profile_confirm_copy").performClick()
        rule.runOnIdle { check(copied == raw) }
    }

    @Test fun propertySearchNeverMatchesTheHiddenValueAndKeepsTheOriginalIndex() {
        val fields = (1..800).joinToString(",") { """"opt-$it":"hidden-$it"""" }
        val draft = mutableStateOf("{$fields}")
        show(Dest.Config, 150) {
            ProfileExtensionsEditor(draft.value) { draft.value = it }
        }
        rule.onNodeWithTag("extension_row_799").assertDoesNotExist()
        rule.onNodeWithTag("extension_list").performClick()
        rule.onNodeWithTag("extension_search").performTextReplacement("hidden-800")
        rule.onNodeWithTag("extension_row_799").assertDoesNotExist()
        rule.onNodeWithText("Совпадений нет").assertIsDisplayed()
        rule.onNodeWithTag("extension_search").performTextReplacement("opt-800")
        shot("android-property-search-150", true)
        rule.onNodeWithTag("extension_row_799").assertIsDisplayed().performClick()
        rule.onNodeWithTag("extension_value").performTextReplacement("picked")
        rule.onNodeWithTag("extension_apply").performClick()
        rule.runOnIdle {
            val result = ProfileExtensions.parse(draft.value)
            check(result.size == 800 && result["opt-800"].toString() == "\"picked\"")
            check(result["opt-799"].toString() == "\"hidden-799\"")
        }
    }

    @Test fun simplePropertyEntryDoesNotRequireJsonAndPreservesUnknownData() {
        val draft = mutableStateOf("""{"keep":{"nested":true}}""")
        show(Dest.Config) {
            ProfileExtensionsEditor(draft.value) { draft.value = it }
        }
        rule.onNodeWithTag("extension_add").performClick()
        val key = rule.onNodeWithTag("extension_name")
        key.performTextReplacement("dns")
        rule.onNodeWithTag("extension_apply").assertIsNotEnabled()
        key.performTextReplacement("note")
        rule.onNodeWithTag("extension_value").performTextReplacement("Выход для работы")
        shot("android-extension-add", dialog = true)
        rule.onNodeWithTag("extension_apply").performClick()
        rule.runOnIdle {
            check(draft.value.contains("Выход для работы"))
            check(draft.value.contains("\"nested\":true"))
        }
        rule.onNodeWithTag("extensions_mode").performClick()
        rule.onNodeWithTag("profile_extensions_json").assertExists()
        rule.onNodeWithTag("extensions_mode").performClick()
        rule.onNodeWithTag("extension_row_1").performClick()
        rule.onNodeWithTag("extension_remove").performScrollTo().performClick()
        rule.onNodeWithTag("extension_remove_yes").performClick()
        rule.runOnIdle { check(draft.value == """{"keep":{"nested":true}}""") }
    }

    @Test fun comparisonHandlesNoResultsSwapAndSameParameters() {
        fun slot(id: String, name: String, host: String) = ComparisonSlot(id, name, "Работа", "VLESS") {
            val json = """{"server":"$host","server_port":443,"type":"vless","uuid":"private","tls":{"enabled":true}}"""
            ProfileFacts.of(
                NormalizedOutbound("id", "main", "vless", json),
                1, null, "TUNNEL", false, false, false
            )
        }
        val slots = listOf(
            slot("nl", "Нидерланды", "nl.example"), slot("de", "Германия", "de.example"),
            slot("de2", "Резерв", "nl.example")
        )
        var closed = false
        show(Dest.Home) { CompareProfiles("nl", slots) { closed = true } }
        rule.onNodeWithTag("compare_search").performTextReplacement("нет")
        rule.onNodeWithText("Сбросить поиск").performClick()
        rule.onNodeWithTag("compare_pick_de").performClick()
        rule.onNodeWithText("private", substring = true).assertDoesNotExist()
        rule.onNodeWithText("А    nl.example").assertIsDisplayed()
        shot("android-compare-profiles", dialog = true)
        rule.onNodeWithTag("compare_swap").performClick()
        rule.onNodeWithText("А    de.example").assertIsDisplayed()
        rule.onNodeWithTag("compare_toggle").performClick()
        rule.onNodeWithText("Протокол").assertExists()
        rule.onNodeWithTag("compare_toggle").performClick()
        rule.onNodeWithTag("compare_back").performClick()
        rule.onNodeWithTag("compare_pick_de2").performClick()
        rule.onNodeWithText("По видимым параметрам конфиги совпадают.").assertIsDisplayed()
        rule.onNodeWithTag("compare_close").performClick()
        rule.runOnIdle { check(closed) }
    }
}
