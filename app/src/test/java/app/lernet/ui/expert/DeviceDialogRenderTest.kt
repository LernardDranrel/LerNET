package app.lernet.ui.expert

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import app.lernet.config.model.FolderBoost
import app.lernet.config.model.FolderConnection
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
import app.lernet.ui.controls.ArchiveExportDialog
import app.lernet.ui.controls.ArchiveReviewDialog
import app.lernet.ui.controls.ClearRequestHistory
import app.lernet.ui.controls.InstrumentAppearance
import app.lernet.ui.controls.ModeChangeDialog
import app.lernet.ui.controls.MoveProfileDialog
import app.lernet.ui.controls.NameplateDialog
import app.lernet.ui.controls.RemoveProfileDialog
import app.lernet.ui.controls.SubscriptionActions
import app.lernet.ui.controls.SubscriptionDetails
import app.lernet.ui.controls.SubscriptionReviewHost
import app.lernet.ui.theme.LerNetTheme
import java.nio.file.Files
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = Application::class, qualifiers = "w360dp-h720dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DeviceDialogRenderTest : DeviceDialogFixture() {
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
                    "Моя подписка",
                    url,
                    5,
                    SubscriptionActions(
                        read = { stored },
                        request = { refreshes++ },
                        schedule = { _, hours -> stored.copy(localHours = hours).also { stored = it } },
                        waitForConnection = { _, enabled -> stored.copy(waitForLerNet = enabled).also { stored = it } },
                    ),
                    close = {},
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
}
