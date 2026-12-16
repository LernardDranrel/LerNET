package app.lernet.ui.expert

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import app.lernet.config.model.FolderRemoval
import app.lernet.config.model.Group
import app.lernet.config.model.Profile
import app.lernet.config.model.ProfileSource
import app.lernet.config.policy.PolicyMigration
import app.lernet.config.transfer.TransferBundle
import app.lernet.config.transfer.TransferGroup
import app.lernet.config.transfer.TransferOutbound
import app.lernet.config.transfer.TransferProfile
import app.lernet.engine.policy.ExitPhase
import app.lernet.engine.policy.ExpertExitKey
import app.lernet.engine.policy.ExpertExitState
import app.lernet.engine.policy.ExpertRuntimeState
import app.lernet.engine.policy.ExpertSessionPhase
import app.lernet.engine.policy.TunIdentity
import app.lernet.review.recordFrame
import app.lernet.routing.RoutePlatform
import app.lernet.routing.policy.FolderPolicy
import app.lernet.routing.policy.FolderSelection
import app.lernet.routing.policy.NetworkPolicy
import app.lernet.routing.policy.PolicyChannel
import app.lernet.routing.policy.PolicyInventory
import app.lernet.routing.policy.PolicyPathVersions
import app.lernet.routing.policy.PolicyProgramCompiler
import app.lernet.routing.policy.PolicyScope
import app.lernet.routing.policy.PolicySimulationInput
import app.lernet.routing.policy.PolicyTarget
import app.lernet.ui.controls.InstrumentAppearance
import app.lernet.ui.controls.PathComparisonKey
import app.lernet.ui.home.ConfigDrawer
import app.lernet.ui.home.DrawerCatalog
import app.lernet.ui.home.ProfileProbe
import app.lernet.ui.home.idleDrawerActions
import app.lernet.ui.theme.LerNetTheme
import com.google.common.truth.Truth.assertThat
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog

/**
 * Review shots for owner: Expert Пульт / Конфиги / События + drawer «Анализ сети».
 * Writes straight to out/android-expert-ui/ (local only; not asserted pixel-wise).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = Application::class, qualifiers = "w390dp-h844dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ExpertReviewShotsTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val outDir = File("build/reports/ui/android-expert").also { it.mkdirs() }

    private val subUrl = "https://example.com/sub"

    private fun profile(id: String, name: String, subscriptionUrl: String? = null) = TransferProfile(
        id, name, "VLESS",
        listOf(TransferOutbound("main", "proxy", "vless", """{"type":"vless","server":"ex.invalid","server_port":443}""")),
        "main",
        subscriptionUrl = subscriptionUrl,
    )

    private val work = TransferGroup("work", "Работа", listOf("nl", "de"), autoSwap = true)
    private val subscription = TransferGroup(
        "sub", "Подписка · example.com", listOf("sg", "jp", "us"),
        autoSwap = true, subscriptionUrl = subUrl,
    )
    private val bundle = TransferBundle(
        scope = "all",
        groups = listOf(work),
        profiles = listOf(profile("nl", "Нидерланды"), profile("de", "Германия"), profile("fi", "Финляндия")),
        rules = emptyList(),
    )
    private val subscriptionBundle = TransferBundle(
        scope = "all",
        groups = listOf(work, subscription),
        profiles = listOf(
            profile("nl", "Нидерланды"),
            profile("de", "Германия"),
            profile("fi", "Финляндия"),
            profile("sg", "Сингапур", subUrl),
            profile("jp", "Токио", subUrl),
            profile("us", "США", subUrl),
        ),
        rules = emptyList(),
    )
    private val channel = PolicyChannel("ch1", "Офис", PolicyScope.Device, PolicyTarget.Profile("nl"))
    private val policy = NetworkPolicy(
        channels = listOf(channel),
        folderPolicies = listOf(
            FolderPolicy(folderId = "work", selection = FolderSelection.PREFERRED, preferredProfileId = "nl", autoSwap = true),
        ),
    )
    private val subscriptionPolicy = NetworkPolicy(
        channels = listOf(channel),
        folderPolicies = listOf(
            FolderPolicy(folderId = "work", selection = FolderSelection.PREFERRED, preferredProfileId = "nl", autoSwap = true),
            FolderPolicy(folderId = "sub", selection = FolderSelection.STABLE, preferredProfileId = "sg", autoSwap = true),
        ),
    )
    private val exits = listOf(
        ExpertExitState(ExpertExitKey("nl"), ExitPhase.READY, latencyMs = 38, activeFlows = 12, pendingFlows = 0),
        ExpertExitState(ExpertExitKey("de"), ExitPhase.SLEEPING, latencyMs = 51, activeFlows = 0),
        ExpertExitState(ExpertExitKey("nl", channelId = "ch1"), ExitPhase.READY, latencyMs = 42, activeFlows = 3),
    )
    private val subscriptionExits = exits + listOf(
        ExpertExitState(ExpertExitKey("sg"), ExitPhase.READY, latencyMs = 64, activeFlows = 4, pendingFlows = 0),
        ExpertExitState(ExpertExitKey("jp"), ExitPhase.READY, latencyMs = 91, activeFlows = 1),
        ExpertExitState(ExpertExitKey("us"), ExitPhase.SLEEPING, latencyMs = 120, activeFlows = 0),
    )
    private val runtime = ExpertRuntimeState(
        saved = policy, draft = policy,
        phase = ExpertSessionPhase.RUNNING, desiredEnabled = true,
        runningSinceEpochMs = System.currentTimeMillis() - ((14 * 24 + 6) * 60 + 5) * 60_000L,
        tun = TunIdentity("tun"), appliedRevision = 1, appliedPolicy = policy,
        exits = exits, selectedFolderProfiles = mapOf("work" to "nl"),
    )
    private val subscriptionRuntime = ExpertRuntimeState(
        saved = subscriptionPolicy, draft = subscriptionPolicy,
        phase = ExpertSessionPhase.RUNNING, desiredEnabled = true,
        runningSinceEpochMs = System.currentTimeMillis() - ((14 * 24 + 6) * 60 + 5) * 60_000L,
        tun = TunIdentity("tun"), appliedRevision = 1, appliedPolicy = subscriptionPolicy,
        exits = subscriptionExits,
        selectedFolderProfiles = mapOf("work" to "nl", "sub" to "sg"),
    )

    private fun capture(name: String, waitIdle: Boolean = true) {
        val file = File(outDir, name)
        if (waitIdle) rule.waitForIdle()
        rule.runOnUiThread {
            // AlertDialog lives in its own window; prefer it when open so review shots show menus.
            val view = ShadowDialog.getLatestDialog()?.takeIf { it.isShowing }?.window?.decorView
                ?: rule.activity.window.decorView
            val bitmap = Bitmap.createBitmap(view.width.coerceAtLeast(1), view.height.coerceAtLeast(1), Bitmap.Config.ARGB_8888)
            view.draw(Canvas(bitmap))
            recordFrame(name, view)
            file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            bitmap.recycle()
        }
    }

    private fun expert(
        section: ExpertSection,
        ui: ExpertUiState = ExpertUiState(runtime, bundle),
        onCopyProfile: (suspend (String) -> String)? = { "copy-$it" },
        onRenameFolder: (suspend (String, String) -> Unit)? = { _, _ -> },
        onDeleteFolder: (suspend (FolderRemoval) -> String?)? = { null },
        onRefreshSubscription: (suspend (String) -> String)? = { "Список обновлён" },
    ) {
        rule.setContent {
            LerNetTheme {
                ExpertScreen(
                    ui,
                    remember { SnackbarHostState() },
                    navigation = ExpertNavigation(
                        onVpn = {},
                        selectedSection = section,
                        onSectionChange = {},
                        onSettings = {},
                        onOpenDiag = {},
                    ),
                    session = ExpertSessionActions(
                        onIntent = {},
                        onStart = {},
                        onExport = {},
                        onAndroidSettings = {},
                        permissionDenied = false,
                    ),
                    edits = ExpertWorkspaceEdits(
                        // Offer an external exit without creating a real profile during capture.
                        onSaveExternal = { _, _ -> null },
                        onCopyProfile = onCopyProfile,
                        onRenameFolder = onRenameFolder,
                        onDeleteFolder = onDeleteFolder,
                        onRefreshSubscription = onRefreshSubscription,
                    ),
                )
            }
        }
    }

    private fun generations(): ExpertUiState {
        val applied = policy.copy(revision = 8, device = policy.device.copy(defaultTarget = PolicyTarget.Folder("work", null)))
        val saved = policy.copy(revision = 9, device = policy.device.copy(defaultTarget = PolicyTarget.Block))
        val draft = saved.copy(device = saved.device.copy(defaultTarget = PolicyTarget.Direct))
        val chosen = ExpertExitKey("de", folderId = "work")
        val ack = PolicyProgramCompiler.compile(
            applied,
            PolicyMigration.inventory(bundle), RoutePlatform.ANDROID
        )
        check(ack.isValid)
        return ExpertUiState(
            runtime.copy(
                saved = saved, draft = draft, appliedPolicy = applied,
                appliedProgram = ack, appliedRevision = 8, selectedFolderProfiles = emptyMap(),
                exits = listOf(
                    ExpertExitState(chosen, ExitPhase.READY, latencyMs = 57),
                    ExpertExitState(ExpertExitKey("nl", folderId = "work"), ExitPhase.FAILED)
                ),
                actualFolderSelections = mapOf("native-tag-09" to chosen)
            ),
            bundle, appliedTemplateId = "default"
        )
    }

    private fun awaitTag(tag: String) {
        rule.waitUntil(7_000) { rule.onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty() }
    }

    @Test fun physicalChoiceAndThreePolicyStatesStaySeparate() {
        expert(ExpertSection.OVERVIEW, generations())
        rule.onNodeWithTag("expert_backup_notice").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Германия").assertExists()
        rule.onNodeWithText("57 мс").assertExists()
        capture("expert-folder-confirmed.png")
        rule.onNodeWithTag("expert_review_changes").performScrollTo().performClick()
        awaitTag("review_change_0")
        rule.onNodeWithTag("review_attention").assertIsDisplayed()
        capture("expert-review-combined.png")
        rule.onNodeWithTag("review_PENDING").performClick()
        awaitTag("review_change_0")
        rule.onNodeWithText("В работе · версия 8 → сохранено · версия 9").assertExists()
        rule.onNodeWithTag("review_EDITED").performClick()
        awaitTag("review_change_0")
        rule.onNodeWithText("Сохранено · версия 9 → черновик").assertExists()
        rule.onNodeWithTag("expert_review_close").performClick()
        rule.onNodeWithTag("expert_review").assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "w320dp-h568dp-xhdpi")
    fun aLocalComparisonCanBeRetriedWithoutLosingTheExample() {
        val reads = AtomicInteger()
        val saved = NetworkPolicy(revision = 8)
        val versions = PolicyPathVersions(null, saved, saved.copy(revision = 9), null, RoutePlatform.ANDROID) {
            if (reads.incrementAndGet() == 1) error("PRIVATE-READ")
            PolicyInventory(emptySet(), emptyMap())
        }
        val example = PolicySimulationInput(network = "tcp", destinationPort = 443)
        rule.setContent {
            LerNetTheme {
                InstrumentAppearance(150, true) {
                    Surface(modifier = Modifier.fillMaxSize()) {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            PathComparisonKey(versions, example, { _, _ -> "Напрямую" })
                        }
                    }
                }
            }
        }
        rule.onNodeWithTag("path_compare_open").performClick()
        awaitTag("path_retry")
        rule.onNodeWithText("PRIVATE", substring = true).assertDoesNotExist()
        val retry = rule.onNodeWithTag("path_retry").performScrollTo().assertIsDisplayed()
        capture("expert-path-retry.png")
        retry.performClick()
        awaitTag("path_versions")
        rule.onNodeWithTag("path_version_SAVED").performScrollTo().assertIsDisplayed()
        rule.onNodeWithTag("path_retry").assertDoesNotExist()
        rule.onNodeWithTag("path_compare_close").performClick()
        rule.onNodeWithTag("path_compare").assertDoesNotExist()
        check(reads.get() == 2)
    }

    @Test fun onePacketCanCompareWorkingSavedAndDraftWithoutARequest() {
        expert(ExpertSection.SIMULATION, generations())
        rule.onNodeWithText("Создать пример").performScrollTo().performClick()
        rule.onNodeWithTag("simulation_domain").performScrollTo().performTextReplacement("https://пример.рф:8443/path?token=test-token")
        rule.onNodeWithTag("simulation_domain").assertTextContains("xn--e1afmkfd.xn--p1ai")
        // Direct comparison does not need a separate calculation first.
        awaitTag("path_compare_open")
        rule.onNodeWithTag("path_compare_open").performScrollTo().performClick()
        awaitTag("path_version_RUNNING")
        rule.onNodeWithTag("path_version_SAVED").assertExists()
        rule.onNodeWithTag("path_version_DRAFT").performScrollTo().assertIsDisplayed()
        capture("expert-path-versions.png")
        rule.onNodeWithTag("path_compare_close").performClick()
        rule.onNodeWithText("Разобрать путь").performScrollTo().performClick()
        awaitTag("simulation_result_network")
    }

    @Test
    @Config(qualifiers = "w390dp-h1400dp-xxhdpi")
    fun pult() {
        expert(ExpertSection.OVERVIEW)
        rule.onNodeWithTag("expert_tab_journal").assertIsDisplayed()
        rule.onNodeWithTag("expert_settings").assertIsDisplayed()
        rule.onNodeWithTag("expert_pult_settings").assertIsDisplayed()
        capture("01-pult.png")
    }

    @Test
    @Config(qualifiers = "w390dp-h1600dp-xxhdpi")
    fun configs() {
        expert(ExpertSection.EXITS)
        rule.onNodeWithTag("expert_exits_segments").assertIsDisplayed()
        rule.onNodeWithTag("expert_exits_configs").assertIsDisplayed()
        rule.onNodeWithTag("expert_folder_work").assertIsDisplayed()
        rule.onNodeWithTag("expert_folder_header_work").assertIsDisplayed()
        rule.onNodeWithTag("expert_config_row_nl").assertIsDisplayed()
        rule.onNodeWithTag("expert_config_row_de").assertIsDisplayed()
        rule.onNodeWithTag("expert_folder_ungrouped").assertIsDisplayed()
        capture("02-configs.png")
    }

    @Test
    @Config(qualifiers = "w390dp-h1200dp-xxhdpi")
    fun configsChannels() {
        expert(ExpertSection.EXITS)
        rule.onNodeWithTag("expert_exits_segments").assertIsDisplayed()
        // Slim segment «Каналы» (second option); avoid matching other headings.
        rule.onNodeWithText("Каналы").performClick()
        rule.onNodeWithTag("expert_exits_channels").assertIsDisplayed()
        rule.onNodeWithTag("expert_channel_row_ch1").assertIsDisplayed()
        rule.onNodeWithTag("expert_channel_add").assertIsDisplayed()
        capture("02-configs-channels.png")
    }

    @Test
    fun drawer() {
        rule.mainClock.autoAdvance = false
        val actions = idleDrawerActions
        val profiles = listOf(
            Profile("nl", "Нидерланды", 0, 0, ProfileSource.VLESS, "main", emptyList(), null, null),
            Profile("de", "Германия", 0, 0, ProfileSource.VLESS, "main", emptyList(), null, null),
            Profile("fi", "Финляндия", 0, 0, ProfileSource.VLESS, "main", emptyList(), null, null),
        )
        val groups = listOf(Group("work", "Работа", listOf("nl", "de"), autoFailover = true))
        rule.setContent {
            LerNetTheme {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
                    Box {
                        ModalDrawerSheet {
                            ConfigDrawer(
                                DrawerCatalog(
                                    profiles,
                                    groups = groups,
                                    activeProfileId = "nl",
                                    probes = mapOf(
                                        "nl" to ProfileProbe(tcpMs = 38, reachable = true, tunnelMs = 142, tunnelChecked = true),
                                        "de" to ProfileProbe(tcpMs = 51, reachable = true),
                                        "fi" to ProfileProbe(tcpMs = null, reachable = false),
                                    ),
                                ),
                                actions = actions,
                            )
                        }
                    }
                }
            }
        }
        rule.mainClock.advanceTimeBy(2_000)
        rule.onNodeWithTag("drawer_network_analysis").assertDoesNotExist()
        rule.onNodeWithTag("library_folder_work").assertIsDisplayed()
        capture("03-drawer.png")
    }

    @Test
    fun events() {
        expert(ExpertSection.JOURNAL)
        capture("04-events.png")
    }

    @Test
    @Config(qualifiers = "w390dp-h1800dp-xxhdpi")
    fun configsSubscription() {
        expert(ExpertSection.EXITS, ExpertUiState(subscriptionRuntime, subscriptionBundle))
        rule.onNodeWithTag("expert_exits_configs").assertIsDisplayed()
        rule.onNodeWithTag("expert_folder_work").assertIsDisplayed()
        rule.onNodeWithTag("expert_folder_sub").assertIsDisplayed()
        rule.onNodeWithTag("expert_subscription_icon_sub").assertIsDisplayed()
        rule.onNodeWithTag("expert_config_row_sg").assertIsDisplayed()
        rule.onNodeWithTag("expert_config_row_jp").assertIsDisplayed()
        rule.onNodeWithTag("expert_config_row_us").assertIsDisplayed()
        capture("05-configs-subscription.png")
    }

    @Test
    @Config(qualifiers = "w390dp-h1000dp-xhdpi")
    fun subscriptionRefreshHandlesFailureAndRemovalAlwaysRequiresItsOwnConfirmation() {
        val calls = mutableListOf<String>()
        val gate = CompletableDeferred<Unit>()
        var attempts = 0
        expert(
            ExpertSection.EXITS, ExpertUiState(subscriptionRuntime, subscriptionBundle),
            onRenameFolder = { id, name -> calls += "rename:$id:$name" },
            onDeleteFolder = {
                calls += "delete:${it.id}"
                null
            },
            onRefreshSubscription = {
                assertThat(it).isEqualTo(subUrl)
                if (++attempts == 1) error("test failure")
                gate.await()
                "Список обновлён"
            }
        )
        rule.onNodeWithTag("expert_folder_settings_sub").performScrollTo().performClick()
        rule.onNodeWithTag("expert_subscription_rename").performTextReplacement("  Каналы  ")
        rule.onNodeWithTag("expert_subscription_rename_apply").performClick()
        rule.onNodeWithText("Имя сохранено").assertIsDisplayed()
        rule.onNodeWithTag("expert_subscription_refresh").performClick()
        rule.onNodeWithText("Не удалось обновить список", substring = true).assertIsDisplayed()
        capture("expert-subscription-retry.png")
        rule.onNodeWithTag("expert_subscription_refresh").performClick()
        rule.onNodeWithText("Подождите…").assertIsDisplayed()
        rule.runOnIdle {
            assertThat(attempts).isEqualTo(2)
            gate.complete(Unit)
        }
        rule.onNodeWithText("Список обновлён").assertIsDisplayed()
        rule.onNodeWithTag("expert_subscription_delete").performScrollTo().performClick()
        rule.onNodeWithTag("library_confirm_delete").assertIsDisplayed()
        capture("expert-subscription-remove.png")
        rule.onNodeWithText("Отмена").performClick()
        rule.runOnIdle { assertThat(calls).containsExactly("rename:sub:Каналы") }
        rule.onNodeWithTag("expert_subscription_delete").performScrollTo().performClick()
        rule.onNodeWithTag("library_confirm_delete").performClick()
        rule.runOnIdle { assertThat(calls).containsExactly("rename:sub:Каналы", "delete:sub").inOrder() }
    }

    @Test
    @Config(qualifiers = "w390dp-h1800dp-xxhdpi")
    fun configsSubscriptionConfigCopy() {
        var attempts = 0
        val saved = profile("mine", "Сингапур (копия)")
        val catalog = subscriptionBundle.copy(profiles = subscriptionBundle.profiles + saved)
        expert(
            ExpertSection.EXITS, ExpertUiState(subscriptionRuntime, catalog),
            onCopyProfile = { id ->
                assertThat(id).isEqualTo("sg")
                if (++attempts == 1) error("example private")
                saved.id
            }
        )
        rule.onNodeWithTag("expert_config_row_sg").assertIsDisplayed().performClick()
        rule.onNodeWithTag("expert_subscription_copy").assertIsDisplayed()
        rule.onNodeWithText("Этот конфиг из подписки", substring = true).assertIsDisplayed()
        capture("07-subscription-config-copy.png")
        rule.onNodeWithTag("expert_subscription_copy").performClick()
        rule.onNodeWithText("Не удалось создать копию", substring = true).assertExists()
        rule.onNodeWithText("example private", substring = true).assertDoesNotExist()
        rule.onNodeWithTag("expert_subscription_copy").performClick()
        rule.onNodeWithTag("expert_subscription_copy").assertDoesNotExist()
        rule.onNodeWithTag("library_open_copy").assertIsDisplayed()
        capture("expert-copy-ready.png")
        rule.onNodeWithTag("library_open_copy").performClick()
        rule.onNodeWithTag("library_open_copy").assertDoesNotExist()
        rule.onNodeWithTag("expert_subscription_copy").assertDoesNotExist()
        rule.onNodeWithText("Этот конфиг из подписки", substring = true).assertDoesNotExist()
        rule.runOnIdle { assertThat(attempts).isEqualTo(2) }
    }
}
