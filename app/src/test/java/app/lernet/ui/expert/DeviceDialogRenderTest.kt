package app.lernet.ui.expert

import android.app.Application
import android.app.Dialog
import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import app.lernet.config.model.BoostService
import app.lernet.config.model.CountryFallback
import app.lernet.config.model.FolderBoost
import app.lernet.config.model.FolderConnection
import app.lernet.config.model.MemberMeasurement
import app.lernet.config.model.MemberOrder
import app.lernet.config.model.NormalizedOutbound
import app.lernet.config.net.RemoteTextFetcher
import app.lernet.config.parse.ImportCoordinator
import app.lernet.config.parse.ImportPlan
import app.lernet.config.subscription.RefreshReceipt
import app.lernet.config.subscription.SubscribedConfig
import app.lernet.config.subscription.SubscriptionBook
import app.lernet.config.subscription.SubscriptionEntry
import app.lernet.config.subscription.SubscriptionUpdater
import app.lernet.config.transfer.ArchiveContents
import app.lernet.config.transfer.ArchiveOptions
import app.lernet.config.transfer.ArchiveReview
import app.lernet.config.transfer.TransferBundle
import app.lernet.config.transfer.TransferCodec
import app.lernet.config.transfer.TransferGroup
import app.lernet.config.transfer.TransferOutbound
import app.lernet.config.transfer.TransferProfile
import app.lernet.engine.boost.BoostAccess
import app.lernet.engine.boost.BoostAutoPlan
import app.lernet.engine.boost.BoostCandidate
import app.lernet.engine.boost.BoostIssue
import app.lernet.engine.boost.BoostNetwork
import app.lernet.engine.boost.BoostObservation
import app.lernet.engine.boost.BoostOutcome
import app.lernet.engine.boost.BoostPlan
import app.lernet.engine.boost.BoostRuntime
import app.lernet.engine.boost.BoostTraffic
import app.lernet.engine.boost.BoostTrafficSample
import app.lernet.engine.policy.FolderReadings
import app.lernet.engine.policy.VpnStatus
import app.lernet.review.BoostInventoryReplay
import app.lernet.review.BoostVersionReplay
import app.lernet.review.BoostWatchReplay
import app.lernet.review.recordFrame
import app.lernet.ui.controls.ArchiveExportDialog
import app.lernet.ui.controls.ArchiveReviewDialog
import app.lernet.ui.controls.BoostSession
import app.lernet.ui.controls.ChoiceSheet
import app.lernet.ui.controls.ClearRequestHistory
import app.lernet.ui.controls.FolderConnectionDialog
import app.lernet.ui.controls.FolderPage
import app.lernet.ui.controls.InstrumentAppearance
import app.lernet.ui.controls.ModeChangeDialog
import app.lernet.ui.controls.MoveProfileDialog
import app.lernet.ui.controls.NameplateDialog
import app.lernet.ui.controls.PatchBayDialog
import app.lernet.ui.controls.RemoveProfileDialog
import app.lernet.ui.controls.SubscriptionDetails
import app.lernet.ui.controls.SubscriptionReviewHost
import app.lernet.ui.theme.LerNetTheme
import java.io.File
import java.nio.file.Files
import kotlin.coroutines.EmptyCoroutineContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = Application::class, qualifiers = "w360dp-h720dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DeviceDialogRenderTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private fun labelAction(text: String) = rule.onNodeWithText(text)
        .fetchSemanticsNode().config[SemanticsActions.OnClick].action!!

    @Test
    fun cancellingADeletionInvalidatesTheButtonEvenBeforeRecomposition() {
        var visible by mutableStateOf(true)
        var removals = 0
        rule.setContent {
            LerNetTheme { if (visible) RemoveProfileDialog("Север", 1, true, { visible = false }) { removals++ } }
        }
        val cancel = labelAction("Отмена")
        val approve = tagAction("library_confirm_delete")
        rule.runOnIdle {
            check(cancel())
            check(approve())
            assertEquals(0, removals)
        }
        rule.onNodeWithTag("library_confirm_delete").assertDoesNotExist()
        rule.runOnIdle { visible = true }
        val fresh = tagAction("library_confirm_delete")
        rule.runOnIdle {
            check(approve())
            assertEquals(0, removals)
            check(fresh())
            check(fresh())
            assertEquals(1, removals)
        }
    }

    @Test
    fun anOldSaveCannotRenameTheNextCassette() {
        var initial by mutableStateOf("Первая")
        val saved = mutableListOf<String>()
        rule.setContent {
            LerNetTheme { NameplateDialog("Имя", initial, "Сохранить", {}) { saved.add(it) } }
        }
        val old = labelAction("Сохранить")
        rule.runOnIdle { initial = "Вторая" }
        val fresh = labelAction("Сохранить")
        rule.runOnIdle {
            check(old())
            assertEquals(0, saved.size)
            check(fresh())
            check(fresh())
            assertEquals(listOf("Вторая"), saved)
        }
    }

    @Test
    fun aPreviousDestinationCannotApproveMovingToAnotherFolder() {
        val places = listOf("one" to "Работа", "two" to "Дома")
        val moves = mutableListOf<String?>()
        rule.setContent {
            LerNetTheme { MoveProfileDialog("Север", null, places, {}, { moves.add(it) }) }
        }
        rule.onNodeWithTag("destination_folder_one").performClick()
        val expired = labelAction("Переместить")
        val chooseOther = tagAction("destination_folder_two")
        rule.runOnIdle {
            check(chooseOther())
            check(expired())
            assertEquals(0, moves.size)
        }
        rule.onNodeWithTag("destination_folder_two").assertIsSelected()
        rule.runOnIdle {
            check(expired())
            assertEquals(0, moves.size)
        }
        rule.onNodeWithTag("destination_folder_one").performClick()
        val fresh = labelAction("Переместить")
        rule.runOnIdle {
            check(expired())
            assertEquals(0, moves.size)
            check(fresh())
            check(fresh())
            assertEquals(listOf("one"), moves)
        }
    }

    @Test
    fun anOldPermissionToEnableTheProxyCannotEnableVpn() {
        var proxy by mutableStateOf(true)
        val answers = mutableListOf<Boolean>()
        rule.setContent {
            LerNetTheme { ModeChangeDialog(proxy, {}) { answers.add(proxy) } }
        }
        val approveProxy = labelAction("Включить")
        rule.runOnIdle { proxy = false }
        rule.onNodeWithText("Включить VPN?").assertIsDisplayed()
        val approveVpn = labelAction("Включить")
        rule.runOnIdle {
            check(approveProxy())
            assertEquals(0, answers.size)
            check(approveVpn())
            check(approveVpn())
            assertEquals(listOf(false), answers)
        }
    }

    @Test
    fun twoOptionsNeedAnUpdatedClearPromptWithoutLosingEitherChoice() {
        val cleared = mutableListOf<Pair<Set<String>, Boolean>>()
        rule.setContent {
            LerNetTheme {
                ClearRequestHistory(listOf("a", "b", "live"), listOf("a"), { it != "live" }, 4, {}) { keys, recording ->
                    cleared.add(keys to recording)
                }
            }
        }
        val approve = tagAction("journal_clear_yes")
        val includeHidden = tagAction("journal_clear_hidden")
        val includeRecording = tagAction("journal_clear_recording")
        rule.runOnIdle {
            check(includeRecording())
            check(includeHidden())
            check(approve())
            assertEquals(0, cleared.size)
        }
        rule.onNodeWithTag("journal_clear_recording").assertIsOn()
        rule.onNodeWithTag("journal_clear_hidden").assertIsOn()
        val fresh = tagAction("journal_clear_yes")
        rule.runOnIdle {
            check(approve())
            assertEquals(0, cleared.size)
            check(fresh())
            check(fresh())
            assertEquals(listOf(setOf("a", "b") to true), cleared)
        }
    }

    @Test
    @Config(qualifiers = "w320dp-h568dp-xhdpi")
    fun anExportPressBetweenFramesCannotRestoreLinksOrOpenTwoPickers() {
        val approved = mutableListOf<ArchiveOptions>()
        val contents = ArchiveContents(null, folders = 2, profiles = 3, subscriptions = 1, templates = 0, rules = 2)
        rule.setContent {
            LerNetTheme { ArchiveExportDialog(contents, {}) { approved.add(it) } }
        }
        val confirmWithLinks = tagAction("archive_export_choose")
        val disableLinks = tagAction("archive_export_subscriptions")
        val disableTemplates = tagAction("archive_export_templates")
        rule.runOnIdle {
            check(disableLinks())
            check(disableTemplates())
            check(confirmWithLinks())
            assertEquals(0, approved.size)
        }
        rule.onNodeWithTag("archive_export_subscriptions").performScrollTo().assertIsOff()
        rule.onNodeWithTag("archive_export_templates").assertIsOff()
        capture("android-archive-export-detached-320")
        val confirm = tagAction("archive_export_choose")
        rule.runOnIdle {
            check(confirm())
            check(confirm())
            assertEquals(listOf(ArchiveOptions(templates = false, subscriptions = false)), approved)
        }
    }

    private fun tagAction(tag: String) = rule.onNodeWithTag(tag)
        .fetchSemanticsNode().config[SemanticsActions.OnClick].action!!

    @Test
    @Config(qualifiers = "w320dp-h568dp-xhdpi")
    fun archiveMakesLinkConsentAndReplacementSeparateAndReversible() {
        val url = "https://sub.example/private-value"
        val outbound = TransferOutbound("out", "private", "socks", """{"server":"hidden.example"}""")
        val item = TransferProfile(
            "a", "secret", "SUBSCRIPTION", listOf(outbound), "out",
            subscriptionUrl = url
        )
        val folder = TransferGroup(
            "g", "Secret folder", listOf("a"), true, subscriptionUrl = url,
            connection = FolderConnection(boost = FolderBoost(enabled = true))
        )
        val raw = TransferCodec.encode(
            TransferBundle(
                scope = "all", groups = listOf(folder), profiles = listOf(item), rules = emptyList()
            )
        )
        val review = ArchiveReview.read(
            raw,
            listOf(
                NormalizedOutbound("local", "else", "socks", outbound.singBoxJson)
            ),
            emptySet()
        )
        val choices = mutableListOf<Pair<Boolean, Boolean>>()
        rule.setContent {
            LerNetTheme {
                ArchiveReviewDialog(review, true, {}) { links, replace ->
                    choices.add(links to replace)
                }
            }
        }
        rule.onNodeWithText("private-value", substring = true).assertDoesNotExist()
        rule.onNodeWithText("secret", substring = true).assertDoesNotExist()
        rule.onNodeWithText("Совпадений с выходами", substring = true).assertIsDisplayed()
        rule.onNodeWithTag("archive_scroll").assert(hasScrollAction())
        capture("android-archive-review-320")
        rule.onNodeWithTag("archive-subscriptions").performScrollTo().assertIsOff().performTouchInput { click(center) }.assertIsOn()
        val before = tagAction("archive-accept")
        rule.onNodeWithTag("archive-replace").performScrollTo()
        val open = tagAction("archive-replace")
        rule.runOnIdle {
            check(open())
            check(before())
            assertEquals(0, choices.size)
        }
        rule.onNodeWithTag("archive-replace-confirm").assertIsDisplayed()
        capture("android-archive-replace-320")
        rule.onNodeWithTag("archive-subscriptions").performScrollTo().assertIsOff()
        val old = tagAction("archive-replace-confirm")
        val back = tagAction("archive-back")
        rule.runOnIdle {
            check(back())
            check(old())
            check(before())
            assertEquals(0, choices.size)
        }
        rule.onNodeWithTag("archive-subscriptions").performScrollTo().assertIsOff()
        rule.onNodeWithTag("archive-accept").performClick()
        assertEquals(listOf(false to false), choices)
    }

    @Test
    @Config(qualifiers = "w320dp-h568dp-xhdpi")
    fun subscriptionHistoryAndManualScheduleStayLocalWithoutStartingARefresh() {
        val url = "https://sub.example/private-value"
        var stored = SubscriptionEntry(
            url, lastSuccessMs = 1_744_950_370_000,
            lastMessage = "private-value", intervalHours = 6,
            history = listOf(
                RefreshReceipt(
                    1_744_951_370_000, needsReview = true,
                    reviewCounts = mapOf("KEYS_CHANGED" to 2, "TLS_DISABLED" to 1)
                ),
                RefreshReceipt(1_744_950_370_000, added = 2, skipped = 1, kept = true),
                RefreshReceipt(1_744_940_370_000, readFailed = true)
            )
        )
        var refreshes = 0
        rule.setContent {
            LerNetTheme {
                SubscriptionDetails(
                    "Моя подписка", url, 5, { stored },
                    { refreshes++ }, { _, hours -> stored.copy(localHours = hours).also { stored = it } },
                    { _, enabled -> stored.copy(waitForLerNet = enabled).also { stored = it } }, close = {}
                )
            }
        }
        rule.waitUntil(15_000) { rule.onAllNodesWithTag("subscription_history").fetchSemanticsNodes().isNotEmpty() }
        val details = ShadowDialog.getLatestDialog()
        rule.onNodeWithText("private-value", substring = true).assertDoesNotExist()
        rule.onNodeWithTag("subscription_review_pending").assertTextContains("отключится TLS · 1", substring = true)
            .assertTextContains("отпечатки открытых ключей · 2", substring = true).performScrollTo().assertIsDisplayed()
        capture("android-subscription-review-pending", details)
        rule.onNodeWithTag("subscription_schedule").performScrollTo().performClick()
        capture("android-subscription-schedule")
        rule.onNodeWithTag("subscription_wait_connection").performScrollTo().performClick()
        rule.waitUntil(15_000) { rule.onAllNodesWithTag("subscription_path_status").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithTag("subscription_path_status").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("private-value", substring = true).assertDoesNotExist()
        capture("android-subscription-path", details)
        assertEquals(true, stored.waitForLerNet)
        assertEquals(0, refreshes)
        rule.onNodeWithTag("subscription_schedule").performScrollTo().performClick()
        rule.onNodeWithTag("subscription_hours_0").performScrollTo().performClick()
        rule.waitUntil(15_000) { rule.onAllNodesWithText("Папка останется", substring = true).fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithTag("subscription_history").performScrollTo().performClick()
        rule.onNodeWithText("Отложено до проверки", substring = true)
            .assertTextContains("отпечатки открытых ключей · 2", substring = true).performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Старые кассеты", substring = true).performScrollTo().assertIsDisplayed()
        capture("android-subscription-history", details)
        assertEquals(0, stored.localHours)
        assertEquals(true, stored.waitForLerNet)
        assertEquals(0, refreshes)
        rule.onNodeWithTag("subscription_refresh").performClick()
        assertEquals(1, refreshes)
    }

    @Test
    @Config(qualifiers = "w320dp-h568dp-xhdpi")
    fun aChangedPinRequiresTheCheckedAnswerOnASmallPhone(): Unit = runBlocking {
        val url = "https://sub.example/PRIVATE"
        val prefix = "hy2://PRIVATE@127.0.0.1:3340?pinSHA256="
        val old = ImportPlan.review(prefix + "0a".repeat(32))!!.ready!!.drafts.single()
        val existing = SubscribedConfig("one", old.name, old.outbounds, old.selectedOutboundId)
        val reply = prefix + "013F".repeat(16) + "&insecure=1"
        val coordinator = ImportCoordinator { _, _ -> RemoteTextFetcher.Result.Ok(reply, "text/plain", emptyMap()) }
        val book = SubscriptionBook(Files.createTempDirectory("lernet-certs").resolve("sub.json"))
        val updater = SubscriptionUpdater(coordinator, book)
        rule.setContent {
            LerNetTheme {
                InstrumentAppearance(150, true) {
                    SubscriptionReviewHost(updater.approval)
                }
            }
        }
        rule.waitForIdle()
        val read = async(Dispatchers.IO) { requireNotNull(updater.begin(url, listOf(existing))).use { it.prepare() } }
        try {
            rule.waitUntil(15_000) { rule.onAllNodesWithTag("subscription_approval").fetchSemanticsNodes().isNotEmpty() }
            rule.onNodeWithText("PRIVATE", substring = true).assertDoesNotExist()
            rule.onNodeWithText("0A0A", substring = true).assertDoesNotExist()
            capture("android-subscription-certificates-150")
            rule.onNodeWithTag("subscription_certificate_changes").performScrollTo().performClick()
            rule.onNodeWithText("013F", substring = true).performScrollTo().assertIsDisplayed()
            rule.onNodeWithText("PRIVATE", substring = true).assertDoesNotExist()
            capture("android-subscription-pins-150")
            rule.onNodeWithTag("subscription_exit_close").performClick()
            rule.onNodeWithTag("subscription_accept").assertIsDisplayed().performClick()
            val ready = withTimeout(12_000) { read.await() } as SubscriptionUpdater.Prepared.Ready
            assertEquals(1, ready.plan.certificates.size)
            assertEquals("013f".repeat(16), ready.plan.certificates.single().after?.sha256)
        } finally {
            read.cancel()
        }
    }

    @Test
    @Config(qualifiers = "w320dp-h568dp-xhdpi")
    fun aPublicKeyRotationCanBeComparedOnASmallPhoneAndPostponed(): Unit = runBlocking {
        val url = "https://sub.example/PRIVATE"
        fun feed(byte: Byte): String {
            val encoded = java.util.Base64.getEncoder().encodeToString(ByteArray(32) { byte })
            return """{"name":"work","outbounds":[{"type":"trojan","tag":"edge","server":"one.example",
                "server_port":443,"password":"PRIVATE","tls":{"enabled":true,"certificate_public_key_sha256":"$encoded"}}]}"""
        }
        val old = ImportPlan.review(feed(17))!!.ready!!.drafts.single()
        val existing = SubscribedConfig("one", old.name, old.outbounds, old.selectedOutboundId)
        val coordinator = ImportCoordinator { _, _ -> RemoteTextFetcher.Result.Ok(feed(34), "application/json", emptyMap()) }
        val book = SubscriptionBook(Files.createTempDirectory("lernet-keys").resolve("sub.json"))
        val updater = SubscriptionUpdater(coordinator, book)
        rule.setContent {
            LerNetTheme { InstrumentAppearance(150, true) { SubscriptionReviewHost(updater.approval) } }
        }
        rule.waitForIdle()
        val read = async(Dispatchers.IO) { requireNotNull(updater.begin(url, listOf(existing))).use { it.prepare() } }
        try {
            rule.waitUntil(15_000) { rule.onAllNodesWithTag("subscription_approval").fetchSemanticsNodes().isNotEmpty() }
            rule.onNodeWithTag("subscription_certificate_changes").performScrollTo().performClick()
            rule.onNodeWithText("11111111", substring = true).assertDoesNotExist()
            rule.onNodeWithTag("old_keys_1_1").performScrollTo().performClick()
            rule.onNodeWithTag("public_key_0").assertTextContains("11111111", substring = true)
            rule.onNodeWithTag("public_keys_close").performClick()
            rule.onNodeWithTag("new_keys_1_1").performScrollTo().performClick()
            rule.onNodeWithTag("public_key_0").assertTextContains("22222222", substring = true).assertIsDisplayed()
            rule.onNodeWithText("PRIVATE", substring = true).assertDoesNotExist()
            rule.onNodeWithText("11111111", substring = true).assertDoesNotExist()
            capture("android-subscription-public-key-150")
            rule.onNodeWithTag("public_keys_close").performClick()
            rule.onNodeWithTag("subscription_exit_close").performClick()
            rule.onNodeWithTag("subscription_postpone").assertIsDisplayed().performClick()
            val deferred = withTimeout(12_000) { read.await() } as SubscriptionUpdater.Prepared.NeedsReview
            assertEquals(mapOf("KEYS_CHANGED" to 1), deferred.counts)
        } finally {
            read.cancel()
        }
    }

    @Test fun reconnectRequiresASeparateExplicitActionForTheSelectedLiveFolder() {
        val policy = FolderConnection(boost = FolderBoost(enabled = true))
        val members = listOf("a" to "Германия", "b" to "Нидерланды")
        var applied = 0
        var saves = 0
        rule.setContent {
            LerNetTheme {
                Surface(Modifier.fillMaxSize()) {
                    FolderConnectionDialog(
                        "База", members, policy, true, folderId = "base", initialPage = FolderPage.BOOST,
                        boostSession = BoostSession("base", VpnStatus.ONLINE), close = {},
                        applyNow = { _, settings ->
                            assertEquals(policy, settings)
                            applied++
                        }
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
                        "Работа", members, policy, true, readings = { evidence },
                        liveProfileId = "a", close = {}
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
                        "Работа", listOf("a" to "Первый", "b" to "Второй"), policy, true,
                        folderId = "test", initialPage = FolderPage.BOOST, close = { error("Lost the folder") }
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
                        "База", listOf("a" to "Первый", "b" to "Второй"), policy, true,
                        folderId = "test", initialPage = FolderPage.BOOST, close = {}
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
                        "База", listOf("a" to "Первый", "b" to "Второй"), policy, false,
                        folderId = "test", initialPage = FolderPage.BOOST, close = {}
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
    @Config(qualifiers = "w320dp-h640dp-xhdpi")
    fun aLongReportFindsTheExactExitAndNeverMixesThePreviousProbeOrAnotherNetwork() {
        val members = (1..120).map { "p$it" to "Выход $it" }
        val service = requireNotNull(BoostService.draft("mail", "Почта", "mail.test", "https://mail.test/health"))
        val policy = FolderConnection(boost = FolderBoost(true, services = listOf(service)))
        val runtime = BoostRuntime(CoroutineScope(EmptyCoroutineContext), now = { 100_000L })
        val network = BoostNetwork.identify("alpha", "Кабель")
        val alternate = BoostNetwork.identify("beta", "Мобильная сеть")
        fun add(id: String, ok: Boolean, url: String = service.probeUrl, source: BoostNetwork = network) {
            runtime.journal.record(
                BoostObservation(
                    "test", service.id, url, id, source, 96_000,
                    if (ok) BoostOutcome.REPLY else BoostOutcome.TIMEOUT, if (ok) 27 else null
                )
            )
        }
        members.forEach { (id, _) -> add(id, true) }
        repeat(5) { tick ->
            add("p1", tick > 1)
            add("p2", true)
        }
        add("p2", false, source = alternate)
        add("p2", false, "https://mail.test/private-test-only")
        for (n in 1..16) {
            runtime.journal.record(
                BoostObservation(
                    "test", "auto-$n", "https://video$n.test/",
                    "p1", network, 97_000, BoostOutcome.REPLY, 24, automaticDomain = "video$n.test"
                )
            )
        }
        runtime.journal.record(BoostObservation("keep", service.id, service.probeUrl, "other", network, 90_000, BoostOutcome.TIMEOUT))
        rule.setContent {
            LerNetTheme {
                InstrumentAppearance(125, true) {
                    FolderConnectionDialog(
                        "Работа", members, policy, true, folderId = "test", initialPage = FolderPage.BOOST,
                        boostRuntime = runtime, close = {}
                    ) { _, _ -> error("Read only") }
                }
            }
        }
        rule.onNodeWithTag("folder-boost-statistics").performScrollTo().performClick()
        rule.onNodeWithTag("boost_report_service").assertTextContains("Почта")
        rule.onNodeWithTag("boost_report_comparison").assertDoesNotExist()
        rule.onNodeWithTag("boost_report_service").performScrollTo().performClick()
        rule.onNodeWithTag("boost_services_network").assertTextContains("Все сети").performClick()
        rule.onNodeWithText("Кабель").performClick()
        rule.onNodeWithTag("boost_services_failures").assertTextContains("Только со сбоями · 2").performClick()
        rule.onNodeWithText("Выше доля ответов у «Выход 2» · 6 из 6", useUnmergedTree = true)
            .performScrollTo().assertIsDisplayed()
        rule.onAllNodesWithText("video", substring = true, useUnmergedTree = true).assertCountEquals(0)
        capture("android-boost-services-125")
        rule.onNodeWithTag("boost_services_back").performClick()
        rule.onNodeWithTag("boost_report_network").performScrollTo().assertTextContains("Все сети")
        rule.onNodeWithTag("boost_report_network").performScrollTo().performClick()
        rule.onNodeWithText("Кабель").performClick()
        rule.onNodeWithTag("boost_report_comparison").performScrollTo().assertTextContains("Выход 2", substring = true)
        capture("android-boost-one-network-125")
        rule.onNodeWithTag("boost_report_exits").performScrollTo().performClick()
        rule.onNodeWithTag("boost_report_search").performTextReplacement("Выход 120")
        rule.onNodeWithText("Ответы · 1 из 1", useUnmergedTree = true).assertIsDisplayed()
        rule.onNodeWithText("Выход 12", useUnmergedTree = true).assertDoesNotExist()
        capture("android-boost-last-exit-125")
        rule.onNodeWithTag("boost_report_back").performClick()
        rule.onNodeWithTag("boost_report_service").performScrollTo().performClick()
        val initial = searchOffset()
        rule.onNodeWithTag("choice_search").performTextReplacement("mail.test")
        assertEquals(initial, searchOffset(), 1f)
        rule.onNodeWithText("Прежний · mail.test · проверок 1").performClick()
        rule.onNodeWithText("История прежнего адреса", substring = true).performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Ответы · 0 из 1", useUnmergedTree = true).assertExists()
        rule.onAllNodesWithText("private-test-only", substring = true, useUnmergedTree = true).assertCountEquals(0)
        capture("android-boost-previous-endpoint-125")
        rule.onNodeWithTag("boost_report_service").performClick()
        rule.onNodeWithTag("choice_search").performTextReplacement("video13.test")
        rule.onNodeWithText("video13.test · проверок 1").performClick()
        rule.onNodeWithText("История прежнего адреса", substring = true).assertDoesNotExist()
        rule.onNodeWithTag("boost-clear").performScrollTo().performClick()
        val beforeClearing = runtime.journal.observations.value
        val back = labelAction("Назад")
        val expired = tagAction("boost_clear_confirm")
        rule.runOnIdle {
            check(back())
            check(expired())
        }
        rule.onNodeWithTag("boost-clear").performScrollTo().performClick()
        val fresh = tagAction("boost_clear_confirm")
        rule.runOnIdle {
            check(expired())
            assertEquals(beforeClearing, runtime.journal.observations.value)
            check(fresh())
            check(fresh())
        }
        rule.waitUntil(5000) { runtime.journal.observations.value.size == 1 }
        assertEquals("keep", runtime.journal.observations.value.single().folderId)
        rule.onNodeWithTag("boost_report_service").assertTextContains("Почта")
        rule.onNodeWithTag("boost-clear").assertDoesNotExist()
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
                        "Работа", members, FolderConnection(boost = FolderBoost(true)), true,
                        folderId = "test", initialPage = FolderPage.BOOST, boostRuntime = runtime, close = {}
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

    @Test
    @Config(qualifiers = "w320dp-h690dp-xhdpi")
    fun hostNamesArePrivateUntilOpenedAndTheFrozenListNeverSendsAProbe() {
        val replay = BoostWatchReplay()
        val list = rule.onNodeWithTag("boost_recent_list")
        fun awaitSheet() {
            rule.onNodeWithText("Открываем список…").assertIsDisplayed()
            rule.onNodeWithText(".example", substring = true).assertDoesNotExist()
            rule.runOnIdle { replay.finishInspection() }
            list.assertExists()
        }
        try {
            replay.observeHosts()
            rule.setContent { LerNetTheme { InstrumentAppearance(125, true) { replay.Dialog() } } }
            rule.onNodeWithText(".example", substring = true).assertDoesNotExist()
            val open = rule.onNodeWithTag("boost_recent_open")
            val reveal = tagAction("boost_recent_open")
            open.performScrollTo().performClick()
            awaitSheet()
            list.performScrollToNode(hasText("video.example"))
            rule.onNodeWithText("video.example").assertTextContains("С ответом · 0  Без ответа · 1")
            rule.onNodeWithText("private-", substring = true).assertDoesNotExist()
            capture("android-boost-recent-125")
            list.performScrollToNode(hasTestTag("boost_recent_search"))
            rule.onNodeWithTag("boost_recent_search").performTextReplacement("MUSIC")
            list.performScrollToNode(hasText("music.example"))
            rule.onNodeWithText("video.example").assertDoesNotExist()
            list.performScrollToNode(hasTestTag("boost_recent_search"))
            rule.onNodeWithTag("boost_recent_search").performTextReplacement("")
            rule.onNodeWithTag("boost_recent_unanswered").performScrollTo().performClick()
            rule.onNodeWithText("music.example").assertDoesNotExist()
            list.performScrollToNode(hasText("video.example"))
            capture("android-boost-recent-filtered-125")
            replay.lateReply()
            rule.onNodeWithText("video.example").assertTextContains("С ответом · 0  Без ответа · 1")
            rule.onNodeWithTag("boost_recent_refresh").performClick()
            awaitSheet()
            list.performScrollToNode(hasText("video.example"))
            rule.onNodeWithText("video.example").assertTextContains("С ответом · 1  Без ответа · 0")
            val previousRefresh = tagAction("boost_recent_refresh")
            rule.mainClock.advanceTimeBy(91_000, ignoreFrameDuration = true)
            rule.onNodeWithText("Список скрыт.", substring = true).assertIsDisplayed()
            rule.onNodeWithText(".example", substring = true).assertDoesNotExist()
            rule.runOnIdle { previousRefresh() }
            rule.waitForIdle()
            rule.runOnIdle { replay.finishInspection() }
            rule.onNodeWithText("Список скрыт.", substring = true).assertIsDisplayed()
            rule.onNodeWithText(".example", substring = true).assertDoesNotExist()
            rule.onNodeWithTag("boost_recent_refresh").performClick()
            awaitSheet()
            rule.onNodeWithTag("boost_recent_done").performClick()
            rule.onNodeWithText(".example", substring = true).assertDoesNotExist()
            rule.runOnIdle { reveal() }
            rule.waitForIdle()
            rule.runOnIdle { replay.finishInspection() }
            rule.onNodeWithText("Статистика Boost").assertExists()
            rule.onNodeWithText(".example", substring = true).assertDoesNotExist()
            open.performScrollTo().performClick()
            awaitSheet()
            replay.close()
            rule.onNodeWithTag("boost_recent_list").assertDoesNotExist()
            rule.onNodeWithText(".example", substring = true).assertDoesNotExist()
        } finally {
            replay.close()
        }
    }

    @Test
    @Config(qualifiers = "w320dp-h690dp-xhdpi")
    fun quietHoursOpenOnTheDayAndStillAllowInspectingTheLastHour() {
        val replay = BoostWatchReplay()
        try {
            replay.runQuarterHour()
            replay.waitTwoHours()
            rule.setContent { LerNetTheme { InstrumentAppearance(150, true) { replay.Dialog() } } }
            rule.onNodeWithTag("boost_last_period", useUnmergedTree = true)
                .performScrollTo().assertTextEquals("24 ч · 6 из 6 с ответом")
            rule.onNodeWithText("media.test").assertDoesNotExist()
            capture("android-boost-extended")
            rule.onNodeWithTag("boost-traffic").performScrollTo().performClick()
            val replies = rule.onNodeWithTag("boost-volume-replied")
            replies.assertTextEquals("С ответом · 6")
            capture("android-boost-extended-day")
            rule.onNodeWithTag("boost-volume-bars").performSemanticsAction(SemanticsActions.SetProgress) { it(21f) }
            rule.onNodeWithTag("boost_minute_open").performScrollTo().performClick()
            rule.onNodeWithTag("boost_minutes_summary").assertTextEquals("За интервал с ответом · 6   Без ответа · 0")
            val minutes = rule.onNodeWithTag("boost_minutes_list")
            val event = "boost_minute_${replay.trafficMinute}"
            minutes.performScrollToNode(hasTestTag(event))
            rule.onNodeWithTag(event).performTouchInput { click(center) }
            minutes.performScrollToNode(hasText("Берлин"))
            rule.onNodeWithText("Берлин").assertIsDisplayed()
            capture("android-boost-minutes-day-150")
            minutes.performScrollToNode(hasTestTag("boost_minutes_issues"))
            rule.onNodeWithTag("boost_minutes_issues").performClick().assertIsOn()
            rule.onNodeWithText("Берлин").assertDoesNotExist()
            minutes.performScrollToNode(hasText("Перерыв в наблюдении"))
            rule.onNodeWithText("Перерыв в наблюдении").assertIsDisplayed()
            rule.onNodeWithText("Часть замеров пропущена из-за нагрузки").assertExists()
            rule.onNodeWithText("media.test", substring = true).assertDoesNotExist()
            capture("android-boost-minutes-gaps-150")
            rule.onNodeWithTag("boost_minutes_back").performClick()
            replies.assertTextEquals("С ответом · 6")
            rule.onNodeWithTag("boost_volume_list").performScrollToNode(hasText("1 час"))
            rule.onNodeWithText("1 час").performScrollTo().performClick()
            replies.assertTextEquals("С ответом · 0")
            rule.onNodeWithText("24 часа").performScrollTo().performClick()
            replies.assertTextEquals("С ответом · 6")
        } finally {
            replay.close()
        }
    }

    @Test
    @Config(qualifiers = "w320dp-h568dp-xhdpi")
    fun aDetectedDomainOpensItsCurrentExitWithoutReorderingTheSettingsOrSavingAnything() {
        val replay = BoostWatchReplay()
        try {
            replay.fillQueue()
            rule.setContent { LerNetTheme { InstrumentAppearance(125, true) { replay.Dialog(settings = true) } } }
            val open = rule.onNodeWithTag("boost_detected_services")
            open.performScrollTo().assertTextContains("автоматически · 128", substring = true).performClick()
            rule.onNodeWithText("Найденные домены").assertIsDisplayed()
            rule.onNodeWithTag("boost_services_back").performClick()
            open.assertIsDisplayed().performClick()
            rule.onNodeWithTag("choice_search").performTextReplacement("site-127.")
            val row = rule.onNodeWithText("site-127.example", substring = true)
            row.performScrollTo().assertTextContains("Сейчас · Берлин", substring = true)
            capture("android-boost-discovered")
            row.performClick()
            val active = rule.onNodeWithTag("boost_report_service")
            active.assertIsDisplayed().assertTextContains("site-127.example")
            active.assertTextContains("Сейчас · Берлин · Ждём проверки")
            capture("android-boost-current")
            rule.onNodeWithText("Назад").performClick()
            open.assertIsDisplayed()
            rule.runOnIdle { replay.finishQueue() }
            open.assertTextContains("автоматически · 37", substring = true)
            open.performClick()
            rule.onNodeWithTag("choice_search").performTextReplacement("site-127.")
            rule.onNodeWithText("Совпадений нет").assertExists()
        } finally {
            replay.close()
        }
    }

    @Test
    @Config(qualifiers = "w320dp-h690dp-xhdpi")
    fun aFullProbeQueueStillShowsAllPassiveCountsAndExplainsExpiredChecks() {
        val replay = BoostWatchReplay()
        try {
            replay.fillQueue()
            rule.setContent { LerNetTheme { InstrumentAppearance(125, true) { replay.Dialog() } } }
            rule.onNodeWithTag("boost_skipped").assertTextContains("автопроверок · 1.", substring = true)
            rule.onNodeWithTag("boost_expired").assertDoesNotExist()
            rule.onNodeWithText("С ответом · 0   Без ответа · 258").assertExists()
            rule.runOnIdle { replay.finishQueue() }
            rule.onNodeWithTag("boost_expired").performScrollTo().assertTextContains("Снято с очереди · 91.", substring = true)
            capture("android-boost-queue")
            rule.onNodeWithTag("boost_report_service").performScrollTo().performClick()
            rule.onNodeWithTag("choice_search").performTextReplacement("site-36.")
            rule.onNodeWithText("site-36.example", substring = true).assertExists()
            rule.onNodeWithText("site-37.example", substring = true).assertDoesNotExist()
        } finally {
            replay.close()
        }
    }

    @Test fun aQuietCounterAndMissingObservationsCanBeToldApartBeforeAnyHttpsChecks() {
        val replay = BoostWatchReplay()
        try {
            rule.setContent { LerNetTheme { InstrumentAppearance(125, true) { replay.Dialog() } } }
            rule.onNodeWithTag("boost-traffic").performScrollTo().performClick()
            val bars = rule.onNodeWithTag("boost-volume-bars")
            val note = rule.onNodeWithTag("boost-volume-note")
            fun select(index: Int, expected: String) {
                bars.performSemanticsAction(SemanticsActions.SetProgress) { it(index.toFloat()) }
                note.assertTextContains(expected, substring = true)
            }
            bars.performSemanticsAction(SemanticsActions.SetProgress) { check(!it(Float.NaN)) }
            val minutes = rule.onNodeWithTag("boost-volume-minutes")
            minutes.assertTextEquals("Минут с данными · 1 из 60")
            select(11, "Счётчик работал")
            minutes.assertTextEquals("Минут с данными · 1 из 5")
            capture("android-boost-quiet-125")
            rule.runOnIdle { replay.runQuarterHour() }
            note.assertTextContains("Счётчик работал", substring = true)
            rule.onNodeWithTag("boost-volume-replied").assertTextEquals("С ответом · 0")
            rule.onNodeWithTag("boost_volume_live").performScrollTo().performClick()
            rule.onNodeWithTag("boost-volume-replied").assertTextEquals("С ответом · 6")
            minutes.assertTextEquals("Минут с данными · 16 из 60")
            select(3, "наблюдений нет")
            minutes.assertDoesNotExist()
            select(8, "Счётчик работал")
            minutes.assertTextEquals("Минут с данными · 1 из 5")
            select(9, "был перерыв")
            capture("android-boost-gap-125")
            select(10, "нагрузки")
            capture("android-boost-limit-125")
            rule.onNodeWithTag("boost-volume-replied").assertTextEquals("С ответом · 0")
            rule.onNodeWithText("media.test", substring = true).assertDoesNotExist()
        } finally {
            replay.close()
        }
    }

    @Test
    @Config(qualifiers = "w320dp-h640dp-xhdpi")
    fun aFolderExplainsSkippedCassettesAndNeverReusesConsentForAReplacementPrimary() {
        val replay = BoostInventoryReplay()
        fun awaitText(text: String) {
            rule.waitUntil(5_000) {
                rule.onAllNodesWithText(text, substring = true, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
            }
        }
        try {
            rule.setContent { LerNetTheme { InstrumentAppearance(135, true) { replay.Dialog() } } }
            awaitText("Подходят для Boost · 2 из 5")
            rule.onNodeWithTag("boost-reconnect").assertDoesNotExist()
            rule.onNodeWithTag("boost_inventory").performScrollTo().performClick()
            val list = rule.onNodeWithTag("boost_inventory_list")
            list.performScrollToNode(hasText("Не выбран выход"))
            list.performScrollToNode(hasText("Зависит от другого выхода"))
            list.performScrollToNode(hasText("Этот тип выхода не подходит для Boost"))
            rule.onNodeWithText("private", substring = true).assertDoesNotExist()
            rule.onNodeWithText("secret-other-hop", substring = true).assertDoesNotExist()
            capture("android-boost-candidates-135")
            rule.onNodeWithTag("boost_inventory_back").performClick()
            rule.runOnIdle { replay.addReserve() }
            awaitText("Подходят для Boost · 3 из 5")
            val restart = rule.onNodeWithTag("boost-reconnect")
            restart.performScrollTo().assertIsEnabled()
            capture("android-boost-added-reserve")
            restart.performClick()
            val confirm = rule.onNodeWithTag("boost-reconnect-confirm")
            confirm.assertIsEnabled()
            rule.runOnIdle { replay.replacePrimary() }
            awaitText("Сеанс уже изменился")
            confirm.assertIsNotEnabled()
            rule.onNodeWithText("Назад").performClick()
            awaitText("Основной выход изменился")
            restart.assertDoesNotExist()
            rule.onNodeWithText("Основной выход изменился", substring = true).performScrollTo().assertIsDisplayed()
            rule.onNodeWithText("Выход изменён или удалён из папки", substring = true).assertDoesNotExist()
            capture("android-boost-different-primary")
        } finally {
            replay.close()
        }
    }

    @Test fun changingARecordInASubscriptionKeepsTheInspectedMinuteAndUpdatesTheLiveVersionLabels() {
        val replay = BoostVersionReplay()
        try {
            rule.setContent { LerNetTheme { InstrumentAppearance(125, true) { replay.Dialog() } } }
            rule.onNodeWithTag("folder-boost-statistics").performScrollTo().performClick()
            rule.onNodeWithTag("boost-traffic").performScrollTo().performClick()
            val bars = rule.onNodeWithTag("boost-volume-bars")
            val total = rule.onNodeWithTag("boost-volume-replied")
            val list = rule.onNodeWithTag("boost_volume_list")
            fun row(name: String, count: Int) {
                list.performScrollToNode(hasText(name))
                rule.onNodeWithText(name).assertTextContains("С ответом · $count   Без ответа · 0")
            }
            bars.performSemanticsAction(SemanticsActions.SetProgress) { it(11f) }
            rule.runOnIdle { replay.replace() }
            total.assertTextEquals("С ответом · 3")
            row("Берлин", 3)
            rule.onNodeWithText("прежняя версия", substring = true).assertDoesNotExist()
            capture("android-boost-revision-held")
            rule.onNodeWithTag("boost_volume_live").performScrollTo().performClick()
            list.performScrollToNode(hasTestTag("boost-volume-replied"))
            total.assertTextEquals("С ответом · 9")
            row("Берлин", 6)
            row("Берлин · прежняя версия 1", 3)
            rule.onNodeWithText("private-version", substring = true).assertDoesNotExist()
            capture("android-boost-revisions")
            list.performScrollToNode(hasTestTag("boost-volume-bars"))
            bars.performSemanticsAction(SemanticsActions.SetProgress) { it(11f) }
            total.assertTextEquals("С ответом · 9")
            row("Берлин", 6)
            row("Берлин · прежняя версия 1", 3)
            list.performScrollToNode(hasTestTag("boost_minute_open"))
            rule.onNodeWithTag("boost_minute_open").performClick()
            rule.onNodeWithTag("boost_minute_${replay.trafficMinute}").performScrollTo().performClick()
            rule.onNodeWithTag("boost_minutes_list").performScrollToNode(hasText("Берлин · прежняя версия 1"))
            rule.onNodeWithText("Берлин").assertTextContains("С ответом · 6   Без ответа · 0")
            rule.onNodeWithText("Берлин · прежняя версия 1").assertTextContains("С ответом · 3   Без ответа · 0")
            capture("android-boost-minutes-revisions")
            rule.onNodeWithTag("boost_minutes_back").performClick()
            rule.onNodeWithTag("boost_volume_back").performClick()
            val layout = mutableListOf<TextLayoutResult>()
            rule.onNodeWithText("Берлин · прежняя версия 1", useUnmergedTree = true)
                .performScrollTo().assertIsDisplayed()
                .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layout) }
            val name = layout.single()
            assertEquals(1, name.lineCount)
            assertEquals(false, name.isLineEllipsized(0))
            assertEquals(name.layoutInput.text.length, name.getLineEnd(0, visibleEnd = true))
            capture("android-boost-table-revisions")
        } finally {
            replay.close()
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun expiredSelectionCannotShowAnotherNetworksProbesOrMoveTheBarBeingInspected() {
        var clock = 1_790_000_000_000L
        val cable = BoostNetwork.identify("alpha", "Кабель")
        val mobile = BoostNetwork.identify("beta", "Мобильная сеть")
        var current = cable
        val dispatcher = StandardTestDispatcher()
        val runtime = BoostRuntime(CoroutineScope(dispatcher), now = { clock }, dispatcher = dispatcher)
        val members = listOf("de" to "Германия", "nl" to "Нидерланды")
        val service = requireNotNull(BoostService.draft("mail", "Почта", "mail.test", "https://mail.test/"))
        val policy = FolderConnection(boost = FolderBoost(true, services = listOf(service)))
        fun record(on: BoostNetwork) = runtime.journal.record(
            BoostObservation("test", service.id, service.probeUrl, "de", on, clock, BoostOutcome.REPLY, 30)
        )
        record(cable)
        record(mobile)
        val plan = BoostPlan(
            "test", emptyList(), members.map { (id, _) -> BoostCandidate(id, id, null, id, null) },
            "block", true, BoostAutoPlan("proxy", emptyList())
        )
        runtime.attach(
            "test", plan,
            BoostAccess(
                { true }, { true }, { current },
                probe = { _, _ -> error("No active checks") }, select = { _, _ -> error("No switches") },
                traffic = {
                    BoostTrafficSample(
                        List(if (current == cable) 2 else 7) {
                            BoostTraffic("$clock-$it", "video.test", "proxy", clock, null, 24, 72)
                        }
                    )
                }
            )
        )
        try {
            dispatcher.scheduler.runCurrent()
            rule.setContent {
                LerNetTheme {
                    FolderConnectionDialog(
                        "Работа", members, policy, true, "test", runtime,
                        initialPage = FolderPage.BOOST, close = {}
                    ) { _, _ -> error("Read only") }
                }
            }
            rule.onNodeWithTag("folder-boost-statistics").performScrollTo().performClick()
            rule.onNodeWithTag("boost_report_network").performScrollTo().performClick()
            rule.onNodeWithTag("choice:").assertIsSelected()
            rule.onNodeWithText("Кабель").performClick()
            rule.onNodeWithTag("boost-traffic").performScrollTo().performClick()
            val active = rule.onNodeWithTag("boost-volume-network")
            val total = rule.onNodeWithTag("boost-volume-replied")
            active.assertTextContains("Кабель")
            total.assertTextEquals("С ответом · 2")
            rule.onNodeWithTag("boost-volume-bars").performSemanticsAction(SemanticsActions.SetProgress) { it(11f) }
            val interval = rule.onNodeWithTag("boost-volume-interval")
            val label = interval.fetchSemanticsNode().config[SemanticsProperties.Text].single().text
            rule.runOnIdle {
                clock += 86_460_000L
                current = mobile
                record(mobile)
                dispatcher.scheduler.advanceTimeBy(3000)
                dispatcher.scheduler.runCurrent()
            }
            assertEquals(7L, runtime.history.record.value.periods.sumOf { it.counts.replied })
            interval.assertTextEquals(label)
            total.assertTextEquals("С ответом · 2")
            rule.onNodeWithText("Снимок на ", substring = true).assertExists()
            capture("android-boost-fixed-interval")
            rule.onNodeWithTag("boost_minute_open").performScrollTo().performClick()
            rule.onNodeWithTag("boost_minutes_summary").assertTextEquals("За интервал с ответом · 2   Без ответа · 0")
            rule.onNodeWithText("Кабель").assertExists()
            rule.onNodeWithTag("boost_minutes_back").performClick()
            interval.assertTextEquals(label)
            rule.onNodeWithText("Весь период").performScrollTo().performClick()
            total.assertTextEquals("С ответом · 0")
            rule.onNodeWithText("За сутки в этой сети нет наблюдений", substring = true).assertExists()
            active.performScrollTo().performClick()
            rule.onNodeWithText("Все сети").performClick()
            total.assertTextEquals("С ответом · 7")
            rule.onNodeWithText("Назад").performClick()
            rule.onNodeWithTag("boost_report_network").performScrollTo().assertTextContains("Кабель")
            rule.onNodeWithText("За сутки в этой сети нет проверок", substring = true).performScrollTo()
            capture("android-boost-network-expired")
            rule.onNodeWithTag("boost_report_network").performClick()
            rule.onNodeWithText("Мобильная сеть").performClick()
            rule.onNodeWithText("За сутки в этой сети нет проверок", substring = true).assertDoesNotExist()
            rule.onNodeWithTag("boost-recent").performScrollTo().assertTextContains("Последние проверки · 1")
        } finally {
            runtime.detach()
        }
    }

    @Test fun explicitlySelectedDomainDoesNotTurnIntoADifferentOneWhenHistoryRollsOver() {
        var clock = 1_790_000_000_000L
        val network = BoostNetwork.identify("wifi", "Wi-Fi")
        val runtime = BoostRuntime(CoroutineScope(EmptyCoroutineContext), now = { clock })
        fun domain(host: String) = runtime.journal.record(
            BoostObservation(
                "test", host, "https://$host/", "de",
                network, clock, BoostOutcome.REPLY, 24, automaticDomain = host
            )
        )
        domain("old.test")
        domain("news.test")
        rule.setContent {
            LerNetTheme {
                FolderConnectionDialog(
                    "Работа", listOf("de" to "Берлин"), FolderConnection(boost = FolderBoost(true)),
                    true, "test", runtime, initialPage = FolderPage.BOOST, close = {}
                ) { _, _ -> error("Read only") }
            }
        }
        rule.onNodeWithTag("folder-boost-statistics").performScrollTo().performClick()
        val pick = rule.onNodeWithTag("boost_report_service")
        pick.performScrollTo().performClick()
        rule.onNodeWithText("old.test · проверок 1", substring = true).performClick()
        pick.assertTextContains("old.test")
        rule.runOnIdle {
            clock += 86_460_000L
            domain("new.test")
        }
        pick.performScrollTo().assertTextContains("Выбрать другой сервис")
        rule.onNodeWithText("new.test").assertDoesNotExist()
        pick.performClick()
        rule.onNodeWithText("new.test · проверок 1").performClick()
        pick.assertTextContains("new.test")
    }

    private fun searchOffset(): Float {
        val top = rule.onNodeWithTag("choice_search").fetchSemanticsNode().boundsInWindow.top
        return rule.runOnIdle { top - checkNotNull(ShadowDialog.getLatestDialog().window).decorView.height / 2f }
    }

    @Test
    @Config(qualifiers = "w568dp-h184dp-land-mdpi")
    fun aShallowPickerCanReachEveryFilteredResultAndItsSearchField() {
        var selected: String? = null
        val rows = (1..180).map { "id$it" to "Площадка $it" }
        rule.setContent {
            LerNetTheme {
                InstrumentAppearance(150, true) {
                    ChoiceSheet("Какой выход использовать для этой сети", rows, {}, chosen = "id1") { selected = it }
                }
            }
        }
        rule.onNodeWithTag("choice_search").assertIsDisplayed().performTextReplacement("180")
        capture("android-choice-shallow-search-150")
        rule.onNodeWithTag("choice_list").performTouchInput { swipeUp() }
        val result = rule.onNodeWithTag("choice:id180").assertIsNotSelected().assertIsDisplayed().fetchSemanticsNode()
        capture("android-choice-shallow-result-150")
        check(result.boundsInRoot.height >= 38f) { "Result has only ${result.boundsInRoot.height} of ${result.size.height} px" }
        rule.onNodeWithTag("choice:id180").performTouchInput { click() }
        assertEquals("id180", selected)
    }

    @Test fun folderSettingsSurviveOpeningTheCountryList() {
        val members = listOf("a" to "Амстердам", "b" to "Роттердам", "c" to "Хельсинки")
        val policy = FolderConnection(
            order = MemberOrder.STABILITY, country = CountryFallback.PREFER_PREVIOUS,
            countries = mapOf("a" to "NL", "b" to "NL", "c" to "FI")
        )
        var saved: FolderConnection? = null
        rule.setContent {
            LerNetTheme {
                Surface(Modifier.fillMaxSize()) {
                    FolderConnectionDialog("Работа", members, policy, true, close = {}) { _, draft -> saved = draft }
                }
            }
        }
        val layouts = mutableListOf<TextLayoutResult>()
        rule.onNodeWithText("Стабильность", useUnmergedTree = true)
            .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        capture("android-folder-policy")
        val label = layouts.single()
        assertEquals(false, label.isLineEllipsized(0))
        assertEquals(label.layoutInput.text.length, label.getLineEnd(0, visibleEnd = true))
        rule.onNodeWithText("Страны выходов · 3").performClick()
        rule.onNodeWithText("Роттердам · NL").assertIsDisplayed()
        capture("android-folder-countries")
        rule.onNodeWithText("Роттердам · NL").performClick()
        rule.onNodeWithText("Страна выхода · Роттердам").assertIsDisplayed()
        rule.onNodeWithTag("choice:NL").assertIsSelected().assertIsDisplayed()
        capture("android-folder-country-current")
        val initial = searchOffset()
        rule.onNodeWithTag("choice_search").performTextReplacement("de")
        rule.onNodeWithTag("choice:DE").assertIsNotSelected().performClick()
        rule.onNodeWithText("Роттердам · DE").performClick()
        rule.onNodeWithTag("choice:DE").assertIsSelected()
        rule.onNodeWithTag("choice_search").performTextReplacement("Нидерланды")
        capture("android-folder-country-match")
        assertEquals(initial, searchOffset(), 1f)
        rule.onNodeWithTag("choice:NL").performClick()
        rule.onNodeWithText("Роттердам · NL").assertIsDisplayed()
        rule.onNodeWithText("Назад").performClick()
        rule.onNodeWithText("Сохранить").performClick()
        assertEquals(policy, saved)
    }

    @Test
    @Config(qualifiers = "w320dp-h568dp-mdpi")
    fun openingBoostShowsTheActualSessionAndReportBeforeAdvancedOptions() {
        val members = listOf("de" to "Германия", "nl" to "Нидерланды")
        val enabled = FolderConnection(boost = FolderBoost(enabled = true))
        rule.setContent {
            LerNetTheme {
                InstrumentAppearance(150, true) {
                    FolderConnectionDialog(
                        "База", members, enabled, true, "base", initialPage = FolderPage.BOOST,
                        boostSession = BoostSession("base", VpnStatus.ONLINE), close = {},
                    ) { _, _ -> error("Opening the report must not edit the folder") }
                }
            }
        }
        capture("android-boost-first-look-150")
        rule.onNodeWithText("В этом сеансе Boost не запущен").assertIsDisplayed()
        rule.onNodeWithTag("folder-boost-statistics").assertIsDisplayed().performClick()
        rule.onNodeWithText("Статистика Boost").assertIsDisplayed()
        rule.onNodeWithText("В этом сеансе Boost не запущен").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w568dp-h280dp-land-mdpi")
    fun longFolderNamesInLandscapeLeaveBothActionsAndTheBodyReachable() {
        val label = "Архив домашних сетей и мастерских в разных городах ".repeat(5).trim()
        val members = listOf("de" to "Запад", "nl" to "Восток")
        val enabled = FolderConnection(boost = FolderBoost(enabled = true))
        var saved: FolderConnection? = null
        rule.setContent {
            LerNetTheme {
                InstrumentAppearance(150, true) {
                    FolderConnectionDialog(
                        label, members, enabled, true, "workshop", initialPage = FolderPage.BOOST,
                        boostSession = BoostSession("workshop", VpnStatus.OFF), close = {},
                    ) { _, connection -> saved = connection }
                }
            }
        }
        capture("android-boost-long-heading-150")
        val heading = rule.onNodeWithText("Boost · $label", useUnmergedTree = true)
        val layouts = mutableListOf<TextLayoutResult>()
        heading.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        val visibleHeight = heading.fetchSemanticsNode().boundsInRoot.height
        assertEquals(layouts.single().getLineBottom(1), visibleHeight, 1f)
        rule.onNodeWithTag("folder-boost-toggle").assertIsDisplayed()
        rule.onNodeWithTag("folder-boost-save").assertIsDisplayed().assertHeightIsAtLeast(32.dp)
        rule.onNodeWithText("Назад").assertIsDisplayed()
        rule.onNodeWithTag("folder-boost-statistics").performScrollTo().assertIsDisplayed().performClick()
        rule.onNodeWithText("Статистика Boost").assertIsDisplayed()
        rule.onNodeWithText("Назад").performClick()
        rule.onNodeWithTag("folder-boost-save").assertIsDisplayed().performClick()
        assertEquals(enabled, saved)
    }

    @Test
    @Config(qualifiers = "w320dp-h690dp-xhdpi")
    fun anOpenReportStopsCreditingTheRunningExitImmediatelyAfterStop() {
        val replay = BoostVersionReplay()
        try {
            rule.setContent { LerNetTheme { replay.Dialog() } }
            rule.onNodeWithTag("folder-boost-statistics").performScrollTo().performClick()
            rule.onNodeWithText("93 мс", useUnmergedTree = true).performScrollTo().assertIsDisplayed()
            val previous = "Берлин · прежняя версия 1"
            rule.onNodeWithText(previous, useUnmergedTree = true).assertDoesNotExist()
            rule.runOnIdle { replay.stopBeforeFinalEvent() }
            rule.onNodeWithText("Нет подключения").performScrollTo().assertIsDisplayed()
            rule.waitUntil(5_000) {
                rule.onAllNodesWithText(previous, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
            }
            rule.onNodeWithText(previous, useUnmergedTree = true).performScrollTo().assertIsDisplayed()
            rule.onNodeWithTag("boost-traffic").performScrollTo().performClick()
            rule.onNodeWithTag("boost_volume_list").performScrollToNode(hasText(previous))
            rule.onNodeWithText(previous).assertTextContains("С ответом · 3   Без ответа · 0")
        } finally {
            replay.close()
        }
    }

    @Test
    @Config(qualifiers = "w320dp-h690dp-xhdpi")
    fun boostReportDistinguishesAnOldSessionFromQuietObservationWithoutReopening() {
        val members = listOf("de" to "Германия", "nl" to "Нидерланды")
        val saved = FolderConnection(boost = FolderBoost(enabled = true))
        var source by mutableStateOf(BoostSession(null, VpnStatus.ONLINE))
        val dispatcher = StandardTestDispatcher()
        val runtime = BoostRuntime(CoroutineScope(dispatcher), now = { 10_000 }, dispatcher = dispatcher)
        rule.setContent {
            LerNetTheme {
                FolderConnectionDialog(
                    "База", members, saved, true, "base", runtime,
                    initialPage = FolderPage.BOOST, boostSession = source, close = {}
                ) { _, _ -> error("Read only") }
            }
        }
        rule.onNodeWithText("Папка не выбрана источником").assertIsDisplayed()
        rule.onNodeWithText("Указать страны выходов").assertIsDisplayed()
        rule.runOnIdle { source = source.copy(selectedFolderId = "base") }
        rule.onNodeWithText("В этом сеансе Boost не запущен").assertIsDisplayed()
        capture("android-boost-reconnect")
        rule.onNodeWithTag("folder-boost-statistics").performScrollTo().performClick()
        rule.onNodeWithText("В этом сеансе Boost не запущен").assertIsDisplayed()
        rule.onNodeWithText("Проверок пока нет").assertIsDisplayed()
        val plan = BoostPlan(
            "base", emptyList(), members.map { (id, _) -> BoostCandidate(id, id, null, id, null) },
            "block", true, BoostAutoPlan("proxy", emptyList())
        )
        val network = BoostNetwork.identify("fixture", "Мобильная сеть")
        runtime.attach(
            "test", plan,
            BoostAccess(
                { true }, { true }, { network },
                probe = { _, _ -> error("No active checks") }, select = { _, _ -> error("No switches") },
                traffic = { BoostTrafficSample(List(120) { BoostTraffic("id-$it", "video.example", "proxy", 10_000, null, 24, 72) }) }
            )
        )
        dispatcher.scheduler.runCurrent()
        rule.onNodeWithText("Boost запущен · Мобильная сеть").assertIsDisplayed()
        rule.onNodeWithText("С ответом · 120   Без ответа · 0").assertIsDisplayed()
        rule.onNodeWithText("Проверок пока нет").assertIsDisplayed()
        rule.onNodeWithText("video.example").assertDoesNotExist()
        rule.onNodeWithTag("boost_last_period", useUnmergedTree = true).assertTextEquals("1 ч · 120 из 120 с ответом")
        capture("android-boost-observing")
        rule.onNodeWithTag("boost-traffic").performScrollTo().performClick()
        rule.onNodeWithTag("boost-volume-replied").assertTextEquals("С ответом · 120")
        rule.onNodeWithText("video.example").assertDoesNotExist()
        capture("android-boost-traffic")
        rule.onNodeWithTag("boost-volume-bars").performTouchInput { swipeLeft() }
        rule.onNodeWithTag("boost-volume-replied").assertTextEquals("С ответом · 0")
        rule.onNodeWithText("Весь период").performScrollTo().performClick()
        rule.onNodeWithTag("boost-volume-replied").assertTextEquals("С ответом · 120")
        rule.onNodeWithText("Назад").performClick()
        runtime.detach()
        rule.onNodeWithText("В этом сеансе Boost не запущен").assertIsDisplayed()
        rule.onNodeWithText("С ответом · 120   Без ответа · 0").assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "w320dp-h760dp-xhdpi")
    fun boostSavesWithNoSitesAndShowsAutomaticallyDetectedDomains() {
        val members = listOf("primary" to "Франкфурт", "reserve" to "Амстердам")
        val runtime = BoostRuntime(CoroutineScope(EmptyCoroutineContext))
        var saved by mutableStateOf(FolderConnection())
        var visible by mutableStateOf(true)
        rule.setContent {
            LerNetTheme {
                Surface(Modifier.fillMaxSize()) {
                    if (visible) {
                        FolderConnectionDialog(
                            "Работа", members, saved, false, "work", runtime,
                            initialPage = FolderPage.BOOST, close = { visible = false }
                        ) { _, draft ->
                            saved = draft
                            visible = false
                        }
                    }
                }
            }
        }
        rule.onNodeWithTag("folder-boost-toggle").performClick()
        rule.onNodeWithText("Смена выходного IP").assertIsDisplayed()
        rule.onNodeWithText("Включить Boost").performClick()
        rule.onNodeWithText("Домены определяются автоматически").assertIsDisplayed()
        rule.onNodeWithText("Сначала нажмите «Сохранить».").assertIsDisplayed()
        capture("android-boost-auto-320")
        rule.onNodeWithTag("folder-boost-statistics").performScrollTo().performClick()
        rule.onNodeWithText("Вернитесь в настройки Boost и нажмите «Сохранить».").assertIsDisplayed()
        rule.onNodeWithText("Назад").performClick()
        rule.onNodeWithTag("folder-boost-save").performClick()
        rule.runOnIdle {
            check(saved.boost.enabled && saved.boost.discoversDomains && saved.boost.services.isEmpty())
            val domain = "video.example"
            runtime.journal.record(
                BoostObservation(
                    "work", "auto-video", "https://$domain/", "reserve",
                    BoostNetwork.identify("wifi", "Тестовая Wi-Fi"), System.currentTimeMillis(), BoostOutcome.REPLY,
                    delayMs = 42, automaticDomain = domain
                )
            )
            visible = true
        }
        rule.onNodeWithTag("folder-boost-statistics").performClick()
        rule.onNodeWithText("video.example").assertIsDisplayed()
        rule.onNodeWithText("42 мс").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w320dp-h760dp-xhdpi")
    fun boostConsentServiceAndNetworkReportFitTheNarrowDialog() {
        val members = listOf("frankfurt" to "Франкфурт", "reserve" to "Амстердам")
        val runtime = BoostRuntime(CoroutineScope(EmptyCoroutineContext))
        var saved by mutableStateOf(FolderConnection())
        var visible by mutableStateOf(true)
        rule.setContent {
            LerNetTheme {
                Surface(Modifier.fillMaxSize()) {
                    if (visible) {
                        FolderConnectionDialog(
                            "Медиа", members, saved, false, "media", runtime,
                            initialPage = FolderPage.BOOST, close = { visible = false }
                        ) { _, draft ->
                            saved = draft
                            visible = false
                        }
                    }
                }
            }
        }
        rule.onNodeWithTag("folder-boost-toggle").performClick()
        rule.onNodeWithText("Смена выходного IP").assertIsDisplayed()
        rule.onNodeWithText("Отмена").performClick()
        rule.onNodeWithText("Сначала та же страна").assertDoesNotExist()
        rule.onNodeWithTag("folder-boost-toggle").performClick()
        rule.onNodeWithText("Включить Boost").performClick()
        rule.onNodeWithTag("folder-boost-add").performClick()
        rule.onNodeWithTag("boost-service-name").performTextInput("Видео")
        rule.onNodeWithTag("boost-service-domains").performTextInput("video.example")
        rule.onNodeWithText("Готово").performClick()
        rule.onNodeWithText("Видео").assertIsDisplayed()
        capture("android-boost-narrow")
        rule.onNodeWithTag("folder-boost-save").performClick()
        rule.runOnIdle {
            check(saved.boost.enabled)
            val service = saved.boost.services.single()
            val now = System.currentTimeMillis()
            runtime.journal.record(
                BoostObservation(
                    "media", service.id, service.probeUrl, "frankfurt",
                    BoostNetwork.identify("wifi", "Тестовая Wi-Fi"), now, BoostOutcome.REPLY, delayMs = 42
                )
            )
            runtime.journal.record(
                BoostObservation(
                    "media", service.id, service.probeUrl, "reserve",
                    BoostNetwork.identify("mobile", "Мобильная сеть"), now, BoostOutcome.ERROR,
                    issue = BoostIssue.CERTIFICATE
                )
            )
            visible = true
        }
        rule.onNodeWithTag("folder-boost-statistics").performClick()
        rule.onNodeWithText("Сертификат не прошёл проверку", substring = true).performScrollTo().assertIsDisplayed()
        capture("android-boost-reason-320")
        rule.onNodeWithText("Все сети").performClick()
        rule.onNodeWithText("Тестовая Wi-Fi").performClick()
        listOf("Конфиг", "Ответы", "Сбои", "Отклик").forEach { heading ->
            val layouts = mutableListOf<TextLayoutResult>()
            rule.onNodeWithText(heading, useUnmergedTree = true)
                .assertIsDisplayed()
                .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
            val layout = layouts.single()
            assertEquals(1, layout.lineCount)
            assertEquals(false, layout.isLineEllipsized(0))
            assertEquals(heading.length, layout.getLineEnd(0, visibleEnd = true))
        }
        rule.onNodeWithText("Сертификат не прошёл проверку", substring = true).assertDoesNotExist()
        rule.onNodeWithText("42 мс").assertIsDisplayed()
        rule.onNodeWithText("Нет замеров").assertIsDisplayed()
        capture("android-boost-report-320")
        rule.onNodeWithTag("boost-recent").performScrollTo().performClick()
        rule.onNodeWithText("Франкфурт · 42 мс", substring = true).performScrollTo().assertIsDisplayed()
        rule.onNodeWithTag("boost-clear").performScrollTo().performClick()
        rule.onNodeWithText("папки «Медиа»", substring = true).assertIsDisplayed()
        rule.onNodeWithText("Назад").performClick()
        assertEquals(2, runtime.journal.observations.value.size)
    }

    @Test
    @Config(qualifiers = "w640dp-h320dp-land-mdpi")
    fun aShortPhoneShowsTheActualConnectionAndCanReturnFromAFilteredList() {
        val choices = (1..180).map { it to "Резерв $it" }
        val selections = mutableListOf<Int>()
        rule.setContent {
            LerNetTheme {
                InstrumentAppearance(150, true) {
                    PatchBayDialog("Куда направить", choices, 180, { it != 7 }, {}, selections::add)
                }
            }
        }
        capture("android-patch-short-active")
        rule.onNodeWithText("Резерв 180").assertIsSelected().assertIsDisplayed()
        val chosen = rule.onNode(
            hasText("Резерв 180", substring = true) and hasClickAction() and
                SemanticsMatcher.keyNotDefined(SemanticsProperties.Selected)
        )
        chosen.assertIsDisplayed()
        rule.onNode(hasSetTextAction()).performTextInput("Резерв 7")
        rule.onNodeWithTag("patch_port:6").assertIsDisplayed().assertIsNotEnabled()
        capture("android-patch-short-filtered")
        chosen.assertIsDisplayed().performClick()
        rule.onNodeWithText("Резерв 180").assertIsDisplayed().assertIsSelected()
        assertEquals(emptyList<Int>(), selections)
    }

    @Test
    @Config(qualifiers = "w360dp-h718dp-mdpi")
    fun aFingerCanGrabTheBottomOfTheCableAndDropItOverTheExactPort() {
        val choices = (0..5).map { it to "Гнездо $it" }
        val selections = mutableListOf<Int>()
        rule.setContent {
            LerNetTheme {
                PatchBayDialog("Выход", choices, 2, { it != 3 }, {}, { selections += it })
            }
        }
        fun control(id: String) = rule.onNodeWithTag(id)
        val cable = control("patch_cable")
        val box = cable.fetchSemanticsNode().boundsInRoot
        fun drag(index: Int, outside: Boolean = false, cancelGesture: Boolean = false, keep: Boolean = false) {
            val port = control("patch_port:$index").fetchSemanticsNode().boundsInRoot
            val socket = Offset(if (outside) box.left - 10 else port.left + 4f, port.top + 6f)
            val end = socket - box.topLeft
            cable.performTouchInput {
                val start = Offset(4f, height - 4f)
                down(start)
                moveTo((start + end) / 2f, 85)
                moveTo(end, 120)
                if (keep) moveTo(end + Offset(2f, 4f), 60)
                if (cancelGesture) {
                    cancel()
                } else if (!keep) {
                    up()
                }
            }
        }
        drag(1, cancelGesture = true)
        drag(1, outside = true)
        drag(3)
        assertEquals(emptyList<Int>(), selections)
        rule.mainClock.autoAdvance = false
        try {
            drag(4, keep = true)
            rule.mainClock.advanceTimeBy(80)
            capture("android-patch-cable-held")
            assertEquals(emptyList<Int>(), selections)
            cable.performTouchInput { up() }
            rule.mainClock.advanceTimeBy(80)
        } finally {
            rule.mainClock.autoAdvance = true
        }
        assertEquals(listOf(4), selections)
    }

    @Test fun patchPanelKeepsAScrollableViewportAndConnectsAFilteredPort() {
        val names = listOf("Рабочий VPN", "Напрямую", "Блокировка", "Папка «Работа»", "Канал «Офис»", "Внешний прокси") +
            (7..180).map { "Резерв $it" }
        val choices = names.mapIndexed { index, name -> index to name }
        var chosen: Int? = null
        rule.setContent {
            LerNetTheme {
                Surface(Modifier.fillMaxSize()) {
                    PatchBayDialog("Выбор выхода", choices, 0, { true }, {}, { chosen = it })
                }
            }
        }
        rule.onNodeWithText("Рабочий VPN").assertIsSelected()
        capture("android-patch-panel")
        rule.onNode(hasSetTextAction()).performTextInput("180")
        rule.onNodeWithText("Резерв 180").performClick()
        assertEquals(179, chosen)
    }

    private fun capture(name: String, dialog: Dialog? = null) {
        rule.waitForIdle()
        rule.runOnUiThread {
            val showing = requireNotNull(dialog ?: ShadowDialog.getLatestDialog())
            check(showing.isShowing) { "Closed dialog for $name" }
            val view = requireNotNull(showing.window).decorView
            val image = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            view.draw(Canvas(image))
            recordFrame(name, view)
            check((0 until image.height step 12).any { row -> image.getPixel(image.width / 2, row) ushr 24 != 0 }) {
                "Empty dialog for $name"
            }
            val destination = File("build/reports/ui/$name.png")
            destination.parentFile?.mkdirs()
            destination.outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
            image.recycle()
        }
    }
}
