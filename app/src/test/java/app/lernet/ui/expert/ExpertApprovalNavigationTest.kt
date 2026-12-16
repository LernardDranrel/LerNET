package app.lernet.ui.expert

import android.app.Application
import android.content.ActivityNotFoundException
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import app.lernet.R
import app.lernet.config.transfer.ArchiveContents
import app.lernet.config.transfer.ArchiveOptions
import app.lernet.engine.ConnectionState
import app.lernet.engine.EngineCleanup
import app.lernet.engine.RunMode
import app.lernet.engine.SimpleModeOrigin
import app.lernet.engine.policy.ExpertRuntimeState
import app.lernet.routing.policy.NetworkPolicy
import app.lernet.ui.controls.ArchiveExportDialog
import app.lernet.ui.controls.InstrumentAppearance
import app.lernet.ui.controls.WorkspaceExportDialog
import app.lernet.ui.launchSystemActivity
import app.lernet.ui.theme.LerNetTheme
import app.lernet.vpn.expert.AndroidExpertEnvironmentState
import app.lernet.vpn.expert.AndroidVpnLockdown
import app.lernet.vpn.expert.AndroidVpnUse
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = Application::class, qualifiers = "w360dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ExpertApprovalNavigationTest : ExpertNavigationFixture() {
    private fun startOrigin() = SimpleModeOrigin(
        4L, office.id, "main", RunMode.FULL_VPN,
        ConnectionState.CONNECTED, EngineCleanup.NONE, 45L
    )

    @Test
    @Config(qualifiers = "w640dp-h320dp-land-mdpi")
    fun aShortPhoneCanReviewTheExactHandoverAndDeclineOrKeepTheActiveVpn() {
        val ui = ExpertUiState(ExpertRuntimeState(saved = NetworkPolicy()), bundle)
        val offer = requireNotNull(ExpertStartRequest.capture(ui, startOrigin(), 8L))
        var selected by mutableStateOf(false)
        var approval: ExpertStartRequest.Approval? = null
        compose.setContent {
            LerNetTheme {
                InstrumentAppearance(150, true) {
                    ExpertStartDialog(
                        offer,
                        ui,
                        true,
                        selected,
                        { selected = it },
                        actions = ExpertStartActions(
                            dismiss = { error("dismissed") },
                            start = { approval = offer.confirm(selected) },
                            openSettings = { error("no conflict") },
                            retry = { error("already checked") },
                        ),
                    )
                }
            }
        }
        compose.onNodeWithTag("expert_start_accept").assertIsDisplayed()
        compose.onNodeWithTag("expert_start_cancel").assertIsDisplayed()
        compose.onNodeWithText(compose.activity.getString(R.string.expert_direct_switch_body)).performScrollTo().assertIsDisplayed()
        capture("expert-start-direct-wide", dialog = true)
        compose.onNodeWithTag("expert_start_keep").performScrollTo().assertIsDisplayed().performClick()
        compose.onNodeWithText(compose.activity.getString(R.string.expert_keep_vpn_body)).performScrollTo().assertIsDisplayed()
        capture("expert-start-keep-wide", dialog = true)
        compose.onNodeWithTag("expert_start_accept").assertIsDisplayed().performClick()
        compose.runOnIdle {
            assertThat(approval?.handoverId).isEqualTo(office.id)
            assertThat(offer.confirm(false)).isNull()
        }
    }

    @Test
    @Config(qualifiers = "w320dp-h640dp-mdpi")
    fun externalVpnAndChangedArchiveNeverUseTheOldStartConfirmation() {
        val ui = ExpertUiState(ExpertRuntimeState(saved = NetworkPolicy()), bundle)
        val offer = requireNotNull(ExpertStartRequest.capture(ui, startOrigin(), 9L))
        val occupied = AndroidExpertEnvironmentState(
            AndroidVpnUse.OTHER, AndroidVpnLockdown.UNKNOWN, false,
        )
        val state = mutableStateOf(ui.copy(environment = occupied))
        var settings = 0
        var retries = 0
        var dismissed = false
        compose.setContent {
            LerNetTheme {
                InstrumentAppearance(150, true) {
                    ExpertStartDialog(
                        offer,
                        state.value,
                        true,
                        false,
                        {},
                        actions = ExpertStartActions(
                            dismiss = {
                                dismissed = true
                                offer.dismiss()
                            },
                            start = { error("withdrawn consent") },
                            openSettings = {
                                settings++
                                launchSystemActivity { throw SecurityException() }
                            },
                            retry = {
                                retries++
                                state.value = ui
                            },
                        ),
                    )
                }
            }
        }
        compose.onNodeWithTag("expert_start_accept").assertDoesNotExist()
        compose.onNodeWithTag("expert_start_settings").assertIsDisplayed().performClick()
        compose.onNodeWithText(compose.activity.getString(R.string.expert_settings_missing)).performScrollTo().assertIsDisplayed()
        capture("expert-start-occupied", dialog = true)
        compose.runOnIdle {
            state.value = ui.copy(environment = occupied.copy(vpn = AndroidVpnUse.UNKNOWN))
        }
        compose.onNodeWithTag("expert_start_accept").assertDoesNotExist()
        compose.onNodeWithTag("expert_start_settings").assertDoesNotExist()
        compose.onNodeWithText(compose.activity.getString(R.string.expert_vpn_unavailable)).assertIsDisplayed()
        capture("expert-start-unknown-vpn", dialog = true)
        compose.onNodeWithTag("expert_start_retry").assertIsDisplayed().performClick()
        compose.runOnIdle { assertThat(retries).isEqualTo(1) }
        compose.onNodeWithTag("expert_start_keep").performScrollTo().assertIsDisplayed()
        capture("expert-start-narrow", dialog = true)
        compose.runOnIdle { state.value = ui.copy(inventory = bundle.copy(profiles = emptyList())) }
        compose.onNodeWithTag("expert_start_accept").assertIsNotEnabled()
        compose.onNodeWithTag("expert_start_keep").assertDoesNotExist()
        capture("expert-start-stale", dialog = true)
        compose.onNodeWithTag("expert_start_cancel").assertIsDisplayed().performClick()
        compose.runOnIdle {
            assertThat(dismissed).isTrue()
            assertThat(settings).isEqualTo(1)
            assertThat(offer.confirm(false)).isNull()
            assertThat(launchSystemActivity { throw ActivityNotFoundException() }).isFalse()
            assertThat(launchSystemActivity { }).isTrue()
        }
    }

    @Test
    @Config(qualifiers = "w340dp-h680dp-mdpi")
    fun expertWorkspaceMenuAsksBeforeWritingSecretsAndCanOpenAnImportSeparately() {
        val url = "https://sub.example/private-value"
        val linked = bundle.copy(profiles = listOf(office.copy(subscriptionUrl = url)))
        val state = ExpertUiState(ExpertRuntimeState(saved = NetworkPolicy()), linked)
        val offer = ExpertExportOffer(state)
        var prompt by mutableStateOf(false)
        var imports = 0
        val exports = mutableListOf<ArchiveOptions>()
        compose.setContent {
            LerNetTheme {
                ExpertScreen(
                    state,
                    remember { SnackbarHostState() },
                    navigation = ExpertNavigation(onVpn = {}),
                    session = ExpertSessionActions(
                        onIntent = intents::add,
                        onStart = {},
                        onExport = { prompt = true },
                        onAndroidSettings = {},
                        permissionDenied = false,
                        onImport = { imports++ },
                    ),
                )
                if (prompt) {
                    WorkspaceExportDialog(offer.contents, { prompt = false }) {
                        exports.add(it)
                        prompt = false
                    }
                }
            }
        }
        fun openMenu(item: String) {
            compose.onNodeWithTag("expert_more").performClick()
            compose.waitForIdle()
            compose.onNodeWithTag(item).performScrollTo().performClick()
            compose.waitForIdle()
        }
        openMenu("expert_menu_import")
        openMenu("expert_menu_export")
        compose.onNodeWithText("секреты конфигов", substring = true).assertIsDisplayed()
        compose.onNodeWithText("private-value", substring = true).assertDoesNotExist()
        compose.onNodeWithTag("archive_export_workspace").assertIsDisplayed()
        compose.onNodeWithTag("archive_export_templates").assertDoesNotExist()
        capture("expert-archive-secrets", dialog = true)
        compose.onNodeWithTag("expert_export_cancel").performClick()
        compose.runOnIdle { assertThat(exports).isEmpty() }
        openMenu("expert_menu_export")
        compose.onNodeWithTag("archive_export_subscriptions").performScrollTo().performClick()
        compose.onNodeWithTag("archive_export_detached").performScrollTo().assertIsDisplayed()
        capture("expert-archive-workspace-detached", dialog = true)
        compose.onNodeWithTag("expert_export_accept").performClick()
        compose.runOnIdle {
            assertThat(exports).containsExactly(ArchiveOptions(true, false))
            assertThat(imports).isEqualTo(1)
            assertThat(intents).isEmpty()
        }
    }

    @Test
    @Config(qualifiers = "w320dp-h686dp-mdpi")
    fun anArchiveListsSensitivePartsAndRequiresAnExplicitChoiceWhenTemplatesCannotBeRead() {
        var contents by mutableStateOf(ArchiveContents(null, 3, 5, 2, 4, rules = 8))
        var choice: ArchiveOptions? = null
        var dismissed = false
        compose.setContent {
            LerNetTheme {
                InstrumentAppearance(150, true) {
                    ArchiveExportDialog(contents, { dismissed = true }) { choice = it }
                }
            }
        }
        compose.onNodeWithTag("archive_export_scope").assertIsDisplayed()
        capture("archive-all", dialog = true)
        compose.onNodeWithTag("archive_export_subscriptions").performScrollTo().performClick()
        compose.onNodeWithTag("archive_export_detached").performScrollTo().assertIsDisplayed()
        capture("archive-detached", dialog = true)
        compose.onNodeWithTag("archive_export_choose").performClick()
        compose.runOnIdle {
            assertThat(choice).isEqualTo(ArchiveOptions(true, false))
            contents = ArchiveContents(null, 1, 2, 0, null, rules = 8)
        }
        compose.onNodeWithTag("archive_export_choose").assertIsNotEnabled()
        compose.onNodeWithTag("archive_export_unavailable").performScrollTo().assertIsDisplayed()
        capture("archive-unavailable", dialog = true)
        compose.onNodeWithTag("archive_export_templates").performScrollTo().performClick()
        compose.onNodeWithTag("archive_export_choose").performClick()
        compose.runOnIdle {
            assertThat(choice).isEqualTo(ArchiveOptions(false, false))
            contents = ArchiveContents("Редакция", 1, 7, 0, null, rules = 8)
        }
        compose.onNodeWithTag("archive_export_scope").performScrollTo().assertTextContains("Редакция", substring = true)
        capture("archive-folder", dialog = true)
        compose.onNodeWithTag("archive_export_cancel").performClick()
        compose.runOnIdle { assertThat(dismissed).isTrue() }
    }
}
