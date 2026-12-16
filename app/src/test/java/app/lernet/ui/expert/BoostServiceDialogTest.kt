package app.lernet.ui.expert

import android.app.Application
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextReplacement
import app.lernet.config.model.BoostService
import app.lernet.config.model.CountryFallback
import app.lernet.config.model.FolderBoost
import app.lernet.config.model.FolderConnection
import app.lernet.config.model.MemberMeasurement
import app.lernet.config.model.MemberOrder
import app.lernet.engine.boost.BoostNetwork
import app.lernet.engine.boost.BoostObservation
import app.lernet.engine.boost.BoostOutcome
import app.lernet.engine.boost.BoostRuntime
import app.lernet.engine.policy.FolderReadings
import app.lernet.engine.policy.VpnStatus
import app.lernet.ui.controls.BoostSession
import app.lernet.ui.controls.FolderConnectionDialog
import app.lernet.ui.controls.FolderPage
import app.lernet.ui.controls.FolderSession
import app.lernet.ui.controls.FolderSource
import app.lernet.ui.controls.InstrumentAppearance
import app.lernet.ui.theme.LerNetTheme
import kotlin.coroutines.EmptyCoroutineContext
import kotlinx.coroutines.CoroutineScope
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = Application::class, qualifiers = "w360dp-h720dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class BoostServiceDialogTest : DeviceDialogFixture() {
    @Test fun reconnectRequiresASeparateExplicitActionForTheSelectedLiveFolder() {
        val policy = FolderConnection(boost = FolderBoost(enabled = true))
        val members = listOf("a" to "Германия", "b" to "Нидерланды")
        var applied = 0
        var saves = 0
        rule.setContent {
            LerNetTheme {
                Surface(Modifier.fillMaxSize()) {
                    FolderConnectionDialog(
                        FolderSource("База", members = members, initial = policy, autoSwap = true),
                        session = FolderSession(
                            folderId = "base",
                            boostSession = BoostSession("base", VpnStatus.ONLINE),
                        ),
                        initialPage = FolderPage.BOOST,
                        applyNow = { _, settings ->
                            assertEquals(policy, settings)
                            applied++
                        },
                        close = {},
                    ) { _, _ -> saves++ }
                }
            }
        }
        rule.onNodeWithTag("boost-reconnect").performScrollTo().performClick()
        rule.onNodeWithText("Назад").performClick()
        assertEquals(0, applied)
        rule.onNodeWithTag("boost-reconnect").performScrollTo().performClick()
        capture("android-boost-reconnect-confirm")
        rule.onNodeWithTag("boost-reconnect-confirm").performClick()
        assertEquals(1, applied)
        assertEquals(0, saves)
    }

    @Test
    @Config(qualifiers = "w320dp-h568dp-xhdpi")
    fun previewExplainsTheDraftAndDoesNotSaveOrSwitch() {
        val members = listOf("a" to "Амстердам", "b" to "Роттердам", "c" to "Хельсинки")
        val policy = FolderConnection(
            MemberOrder.LATENCY, CountryFallback.REQUIRE_PREVIOUS,
            countries = mapOf("a" to "NL", "b" to "NL", "c" to "FI")
        )
        var saved: FolderConnection? = null
        val now = System.currentTimeMillis()
        val evidence = FolderReadings(
            paths = mapOf(
                "b" to MemberMeasurement(now, 30L, 3),
                "c" to MemberMeasurement(now, 9L, 5),
            )
        )
        rule.setContent {
            LerNetTheme {
                Surface(Modifier.fillMaxSize()) {
                    FolderConnectionDialog(
                        FolderSource("Работа", members = members, initial = policy, autoSwap = true),
                        session = FolderSession(readings = { evidence }, liveProfileId = "a"),
                        close = {},
                    ) { _, draft -> saved = draft }
                }
            }
        }
        rule.onNodeWithTag("folder-forecast").performScrollTo().performClick()
        rule.onNodeWithTag("folder-forecast-result").assertTextContains("Роттердам", substring = true)
        capture("android-folder-preview-reserve")
        rule.onNodeWithTag("folder-forecast-previous").performClick()
        rule.onNodeWithText("Хельсинки").performScrollTo().performClick()
        rule.onNodeWithTag("folder-forecast-result").assertTextContains("Нет подходящего резерва")
        capture("android-folder-preview-strict")
        rule.onNodeWithText("При запуске").performClick()
        rule.onNodeWithTag("folder-forecast-result").assertTextContains("Хельсинки", substring = true)
        rule.onNodeWithText("Назад").performClick()
        assertEquals(null, saved)
        rule.onNodeWithText("Сохранить").performClick()
        assertEquals(policy, saved)
    }

    @Test
    @Config(qualifiers = "w320dp-h568dp-xhdpi")
    fun aPastedLinkYieldsOnlyItsHostAndNoUnapprovedAddressLeavesTheEditor() {
        val existing = requireNotNull(BoostService.draft("m", "Почта", "mail.test", ""))
        val policy = FolderConnection(boost = FolderBoost(true, services = listOf(existing)))
        var saved: FolderConnection? = null
        rule.setContent {
            LerNetTheme {
                InstrumentAppearance(150, true) {
                    FolderConnectionDialog(
                        FolderSource(
                            "Работа",
                            members = listOf("a" to "Первый", "b" to "Второй"),
                            initial = policy,
                            autoSwap = true,
                        ),
                        session = FolderSession(folderId = "test"),
                        initialPage = FolderPage.BOOST,
                        close = { error("Lost the folder") },
                    ) { _, draft -> saved = draft }
                }
            }
        }
        rule.onNodeWithTag("folder-boost-add").performScrollTo().performClick()
        val domains = rule.onNodeWithTag("boost-service-domains")
        val address = rule.onNodeWithTag("boost-service-url")
        val done = rule.onNodeWithTag("boost_service_done")
        done.assertIsNotEnabled()
        domains.performTextReplacement("MAIL.TEST.")
        done.assertIsNotEnabled()
        rule.onNodeWithText("Этот домен уже указан", substring = true).assertExists()
        capture("android-boost-domain-duplicate-150")
        domains.performTextReplacement("https://пример.рф/watch?not-saved=private#token")
        rule.onNodeWithTag("boost_extract_host").performScrollTo().performClick()
        domains.assertTextContains("xn--e1afmkfd.xn--p1ai")
        rule.onAllNodesWithText("not-saved", substring = true, useUnmergedTree = true).assertCountEquals(0)
        done.assertIsEnabled()
        address.performScrollTo().performTextReplacement("https://other.example/")
        done.assertIsNotEnabled()
        rule.onNodeWithText("Адрес проверки должен", substring = true).performScrollTo().assertIsDisplayed()
        capture("android-boost-address-foreign-150")
        rule.onNodeWithTag("boost_default_url").performScrollTo().performClick()
        rule.onNodeWithTag("boost_service_cancel").performClick()
        rule.onNodeWithTag("folder_stay").performClick()
        domains.assertTextContains("xn--e1afmkfd.xn--p1ai")
        done.assertIsEnabled().performClick()
        rule.onNodeWithTag("folder-boost-discovery").assertIsOff().performScrollTo().performClick()
        rule.onNodeWithTag("boost_scope_cancel").performClick()
        rule.onNodeWithTag("folder-boost-discovery").assertIsOff().performClick()
        capture("android-boost-discovery-150")
        rule.onNodeWithTag("boost_scope_confirm").performClick()
        rule.onNodeWithTag("folder-boost-discovery").assertIsOn()
        rule.onNodeWithText("Назад").performClick()
        rule.onNodeWithTag("folder_stay").performClick()
        assertEquals(null, saved)
        rule.onNodeWithTag("folder-boost-save").performClick()
        val chosen = requireNotNull(saved).boost
        assertEquals(true, chosen.discoversDomains)
        assertEquals(existing, chosen.services.first())
        assertEquals(2, chosen.services.size)
        assertEquals("xn--e1afmkfd.xn--p1ai", chosen.services.last().name)
        assertEquals("https://xn--e1afmkfd.xn--p1ai/", chosen.services.last().probeUrl)
    }

    @Test
    @Config(qualifiers = "w320dp-h640dp-mdpi")
    fun aServiceUpdateKeepsDraftFieldsReadableAndRetiresTheOldSaveAction() {
        val existing = requireNotNull(BoostService.draft("m", "Почта", "mail.test", ""))
        val replacement = requireNotNull(BoostService.draft("m", "Видео", "video.test", ""))
        var policy by mutableStateOf(FolderConnection(boost = FolderBoost(true, services = listOf(existing))))
        var saved: FolderConnection? = null
        rule.setContent {
            LerNetTheme {
                InstrumentAppearance(150, true) {
                    FolderConnectionDialog(
                        FolderSource(
                            "База",
                            members = listOf("a" to "Первый", "b" to "Второй"),
                            initial = policy,
                            autoSwap = true,
                        ),
                        session = FolderSession(folderId = "test"),
                        initialPage = FolderPage.BOOST,
                        close = {},
                    ) { _, draft -> saved = draft }
                }
            }
        }
        rule.onNodeWithTag("boost_service_0").performScrollTo().performClick()
        val address = "https://mail.test/health"
        rule.onNodeWithTag("boost-service-url").performScrollTo().performTextReplacement(address)
        val oldSave = rule.onNodeWithTag("boost_service_done").assertIsEnabled()
            .fetchSemanticsNode().config[SemanticsActions.OnClick].action!!
        rule.runOnIdle { policy = policy.copy(boost = FolderBoost(true, services = listOf(replacement))) }
        rule.onNodeWithTag("boost_service_changed").assertIsDisplayed()
        rule.onNodeWithTag("boost_service_done").assertDoesNotExist()
        rule.onNodeWithTag("boost_service_remove").assertDoesNotExist()
        capture("android-boost-service-replaced-150")
        rule.runOnIdle { oldSave.invoke() }
        rule.onNodeWithTag("boost-service-url").performScrollTo().assertTextContains(address)
        rule.onNodeWithTag("boost_service_cancel").performClick()
        rule.onNodeWithTag("folder_discard").performClick()
        rule.onNodeWithTag("boost_service_0").performScrollTo().performClick()
        rule.onNodeWithTag("boost-service-domains").assertTextContains("video.test")
        rule.onNodeWithTag("boost_service_cancel").performClick()
        assertEquals(null, saved)
        rule.onNodeWithTag("folder-boost-save").performClick()
        assertEquals(policy, saved)
    }

    @Test
    @Config(qualifiers = "w720dp-h360dp-land-mdpi")
    fun deletingTheOnlyManualTargetRequiresASeparateChoiceAndDoesNotBroadenCollection() {
        val existing = requireNotNull(BoostService.draft("m", "Почта", "mail.test", ""))
        val policy = FolderConnection(boost = FolderBoost(true, services = listOf(existing)))
        var saved: FolderConnection? = null
        rule.setContent {
            LerNetTheme {
                InstrumentAppearance(150, true) {
                    FolderConnectionDialog(
                        FolderSource(
                            "База",
                            members = listOf("a" to "Первый", "b" to "Второй"),
                            initial = policy,
                            autoSwap = false,
                        ),
                        session = FolderSession(folderId = "test"),
                        initialPage = FolderPage.BOOST,
                        close = {},
                    ) { _, draft -> saved = draft }
                }
            }
        }
        rule.onNodeWithTag("boost_service_0").performScrollTo().performClick()
        rule.onNodeWithTag("boost-service-url").assertTextContains("")
        rule.onNodeWithTag("boost_service_remove").performScrollTo().performClick()
        rule.onNodeWithTag("boost_service_remove_cancel").performClick()
        rule.onNodeWithTag("boost-service-domains").assertTextContains("mail.test")
        rule.onNodeWithTag("boost_service_remove").performScrollTo().performClick()
        rule.onNodeWithText("Это последний заданный", substring = true).assertExists()
        capture("android-boost-last-target-land-150")
        rule.onNodeWithTag("boost_service_remove_confirm").performClick()
        rule.onNodeWithTag("folder-boost-toggle").assertIsOff()
        assertEquals(null, saved)
        rule.onNodeWithTag("folder-boost-save").performClick()
        assertEquals(emptyList<Any>(), saved?.boost?.services)
        assertEquals(false, saved?.boost?.enabled)
    }

    @Test
    @Config(qualifiers = "w320dp-h520dp-xhdpi")
    fun aServiceChoiceCanTakeItsNetworkIntoTheReportWithoutChangingAnySubscriptionOrProbing() {
        val members = listOf("a" to "Франкфурт", "b" to "Амстердам")
        val first = BoostNetwork.identify("first", "Кабель")
        val second = BoostNetwork.identify("second", "Мобильная сеть")
        val runtime = BoostRuntime(CoroutineScope(EmptyCoroutineContext), now = { 100_000L })
        fun entry(host: String, id: String, net: BoostNetwork, outcome: BoostOutcome) = BoostObservation(
            "test", host, "https://$host/", id, net, 95_000, outcome,
            if (outcome == BoostOutcome.REPLY) 31 else null, automaticDomain = host,
        )
        repeat(5) {
            runtime.journal.record(entry("media.test", "a", first, BoostOutcome.REPLY))
            runtime.journal.record(entry("media.test", "b", first, BoostOutcome.TIMEOUT))
        }
        runtime.journal.record(entry("media.test", "a", first, BoostOutcome.ERROR))
        runtime.journal.record(entry("media.test", "b", second, BoostOutcome.REPLY))
        runtime.journal.record(entry("docs.test", "a", first, BoostOutcome.REPLY))
        val before = runtime.journal.observations.value.toList()
        rule.setContent {
            LerNetTheme {
                InstrumentAppearance(150, true) {
                    FolderConnectionDialog(
                        FolderSource(
                            "Работа",
                            members = members,
                            initial = FolderConnection(boost = FolderBoost(true)),
                            autoSwap = true,
                        ),
                        session = FolderSession(folderId = "test", boostRuntime = runtime),
                        initialPage = FolderPage.BOOST,
                        close = {},
                    ) { _, _ -> error("Read only") }
                }
            }
        }
        rule.onNodeWithTag("folder-boost-statistics").performScrollTo().performClick()
        rule.onNodeWithTag("boost_report_service").performScrollTo().performClick()
        rule.onNodeWithTag("boost_services_failures").performScrollTo().performClick()
        val list = rule.onNodeWithTag("choice_list")
        list.performScrollToNode(hasText("Выберите одну сеть", substring = true))
        rule.onNodeWithText("Выше доля", substring = true).assertDoesNotExist()
        list.performScrollToIndex(0)
        rule.onNodeWithTag("boost_services_network").performScrollTo().performClick()
        rule.onNodeWithText("Кабель").performClick()
        list.performScrollToNode(hasText("Выше доля ответов у «Франкфурт» · 5 из 6"))
        rule.onNodeWithText("Таймауты · 5", useUnmergedTree = true).assertExists()
        rule.onNodeWithText("Ошибки · 1", useUnmergedTree = true).assertExists()
        capture("android-boost-services-150")
        rule.onNodeWithText("media.test · проверок 11", substring = true).performClick()
        rule.onNodeWithTag("boost_report_network").performScrollTo().assertTextContains("Кабель")
        rule.onNodeWithTag("boost_report_service").performScrollTo().assertTextContains("media.test")
        rule.onNodeWithTag("boost_report_comparison").performScrollTo().assertTextContains("Франкфурт", substring = true)
        assertEquals(before, runtime.journal.observations.value)
    }
}
