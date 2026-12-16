package app.lernet.ui.expert

import android.app.Application
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import app.lernet.config.policy.PolicyTemplateChoice
import app.lernet.engine.policy.DirectFamilyAvailability
import app.lernet.engine.policy.ExpertDirectNetworkFacts
import app.lernet.engine.policy.ExpertIntent
import app.lernet.engine.policy.ExpertRuntimeState
import app.lernet.engine.policy.ExpertSessionPhase
import app.lernet.engine.policy.PolicyControlCapabilities
import app.lernet.engine.policy.TunIdentity
import app.lernet.routing.policy.NetworkPolicy
import app.lernet.ui.controls.ExpertTemplatePicker
import app.lernet.ui.controls.InstrumentAppearance
import app.lernet.ui.controls.TemplateAction
import app.lernet.ui.controls.TemplateChoices
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = Application::class, qualifiers = "w390dp-h844dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ExpertTemplateTest : ExpertScreenFixture() {
    @Test
    @Config(qualifiers = "w360dp-h800dp-xxhdpi")
    fun templateSwitchKeepsRunningPolicyUntilApply() {
        val general = NetworkPolicy(revision = 4)
        val work = general.copy(revision = 5)
        val commands = mutableListOf<ExpertIntent>()
        val snapshot = ExpertRuntimeState(
            saved = general, phase = ExpertSessionPhase.RUNNING, desiredEnabled = true,
            appliedPolicy = general, appliedRevision = general.revision,
            capabilities = PolicyControlCapabilities(true, true, true),
        )
        val ui = mutableStateOf(
            ExpertUiState(
                snapshot, bundle, templates = listOf(PolicyTemplateChoice("general", "Общий"), PolicyTemplateChoice("work", "Рабочий")),
                appliedTemplateId = "general",
            )
        )
        rule.setContent {
            FixtureTheme {
                ExpertScreen(
                    ui.value,
                    remember { SnackbarHostState() },
                    navigation = ExpertNavigation(onVpn = {}),
                    session = ExpertSessionActions(
                        onIntent = commands::add,
                        onStart = {},
                        onExport = {},
                        onAndroidSettings = {},
                        permissionDenied = false,
                    ),
                    edits = ExpertWorkspaceEdits(
                        onTemplateChange = { action ->
                            assertThat(action).isEqualTo(TemplateAction.Select("work"))
                            ui.value = ui.value.copy(selectedTemplateId = "work", runtime = snapshot.copy(saved = work, draft = work))
                            null
                        },
                    ),
                )
            }
        }
        rule.onNodeWithTag("expert_template_picker").performClick()
        rule.onNodeWithText("Рабочий").performClick()
        rule.onNodeWithText("Сейчас работает «Общий»").assertIsDisplayed()
        rule.runOnIdle { assertThat(commands).isEmpty() }
        capture("android-expert-template-switch.png")
        rule.onNodeWithText("Применить шаблон").performClick()
        rule.runOnIdle { assertThat(commands).containsExactly(ExpertIntent.ApplySaved) }
    }

    @Test
    @Config(qualifiers = "w320dp-h640dp-xhdpi")
    fun aLocalAddressDoesNotConfirmARouteAndANewNetworkDropsTheOldReading() {
        val facts = ExpertDirectNetworkFacts(
            DirectFamilyAvailability.UNKNOWN,
            DirectFamilyAvailability.UNAVAILABLE,
            "platform_underlay_addresses", "wlan0", 8, 1200, sourceIpv4 = true, sourceIpv6 = false
        )
        val session = ExpertRuntimeState(
            saved = NetworkPolicy(), phase = ExpertSessionPhase.RUNNING, desiredEnabled = true,
            tun = TunIdentity("qa"), appliedPolicy = NetworkPolicy(), appliedRevision = 0,
            directNetwork = facts
        )
        val runtime = mutableStateOf(session)
        rule.setContent {
            FixtureTheme {
                InstrumentAppearance(140, true) {
                    ExpertScreen(
                        ExpertUiState(runtime.value, bundle),
                        remember { SnackbarHostState() },
                        navigation = ExpertNavigation(onVpn = {}),
                        session = ExpertSessionActions(
                            onIntent = { error("Unexpected action") },
                            onStart = {},
                            onExport = {},
                            onAndroidSettings = {},
                            permissionDenied = false,
                        ),
                    )
                }
            }
        }
        fun expand() = rule.onNodeWithTag("expert_tunnel_details").performScrollTo().performClick()
        rule.onNodeWithTag("direct_families").assertDoesNotExist()
        expand()
        rule.onNodeWithTag("direct_families").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("есть адрес", useUnmergedTree = true).assertIsDisplayed()
        rule.onNodeWithText("нет подходящего адреса", useUnmergedTree = true).assertIsDisplayed()
        rule.onNodeWithText("маршрут есть", useUnmergedTree = true).assertDoesNotExist()
        capture("android-expert-address-families.png")
        rule.runOnIdle {
            runtime.value = session.copy(
                directNetwork = facts.copy(
                    networkEpoch = 9, interfaceName = "rmnet0",
                    sourceIpv4 = null, sourceIpv6 = null
                )
            )
        }
        rule.onNodeWithTag("direct_families").assertDoesNotExist()
        expand()
        rule.onNodeWithText("Основной интерфейс · rmnet0").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("есть адрес", useUnmergedTree = true).assertDoesNotExist()
        rule.runOnIdle { runtime.value = session.copy(directNetwork = null) }
        rule.onNodeWithTag("expert_tunnel_details").assertDoesNotExist()
    }

    @Test
    fun templateCopyRetainsTheEnteredNameWhenSavingFails() {
        rule.setContent {
            FixtureTheme {
                ExpertTemplatePicker(
                    TemplateChoices(listOf("general" to "Общий"), selectedId = "general"),
                    enabled = true,
                    onChange = {
                        assertThat(it).isEqualTo(TemplateAction.Create("Рабочий"))
                        "Ошибка сохранения"
                    },
                )
            }
        }
        rule.onNodeWithTag("expert_template_picker").performClick()
        rule.onNodeWithText("Создать копию…").performClick()
        rule.onNodeWithTag("expert_template_name").performTextInput("Рабочий")
        rule.onNodeWithText("Создать").performClick()
        rule.onNodeWithText("Ошибка сохранения").assertIsDisplayed()
        rule.onNodeWithText("Рабочий").assertIsDisplayed()
    }

    @Test fun templateActionsRequireAUniqueNameAndRevokeAStaleDeletion() {
        val records = listOf("general" to "Общий", "work" to "Рабочий", "temp" to "Черновой")
        val version = mutableStateOf(1)
        val changes = mutableListOf<TemplateAction>()
        val restore = StateRestorationTester(rule)
        restore.setContent {
            FixtureTheme {
                ExpertTemplatePicker(
                    TemplateChoices(
                        records,
                        selectedId = "general",
                        protectedId = "work",
                        catalog = listOf(version.value),
                    ),
                    enabled = true,
                    onChange = {
                        changes += it
                        null
                    },
                )
            }
        }
        fun manage(action: String) {
            rule.onNodeWithTag("expert_template_actions").performClick()
            rule.onNodeWithText(action).performClick()
        }
        manage("Переименовать…")
        rule.onNodeWithTag("expert_template_submit").assertIsNotEnabled()
        val field = rule.onNodeWithTag("expert_template_name")
        field.performTextReplacement("  РАБОЧИЙ  ")
        rule.onNodeWithText("Шаблон с таким названием уже есть").assertIsDisplayed()
        rule.onNodeWithTag("expert_template_submit").assertIsNotEnabled()
        capture("android-expert-template-duplicate.png", dialog = true)
        field.performTextReplacement("Личная сеть")
        restore.emulateSavedInstanceStateRestore()
        rule.onNodeWithText("Личная сеть").assertIsDisplayed()
        rule.onNodeWithText("Отмена").performClick()
        rule.onNodeWithTag("expert_edit_stay").performClick()
        rule.onNodeWithTag("expert_template_submit").assertIsEnabled().performClick()
        rule.runOnIdle { assertThat(changes).containsExactly(TemplateAction.Rename("general", "Личная сеть")) }
        manage("Создать копию…")
        rule.onNodeWithText("Отмена").performClick()
        fun request() {
            manage("Удалить другой шаблон…")
            rule.onNodeWithText("Рабочий").assertDoesNotExist()
            rule.onNodeWithText("Черновой").performClick()
            rule.onNodeWithText("Удалить шаблон?").assertIsDisplayed()
        }
        request()
        capture("android-expert-template-forget.png", dialog = true)
        fun submit() = rule.onNodeWithTag("expert_template_submit").fetchSemanticsNode().config[SemanticsActions.OnClick].action!!
        val stale = submit()
        val cancel = rule.onNodeWithText("Отмена").fetchSemanticsNode().config[SemanticsActions.OnClick].action!!
        rule.runOnIdle {
            check(cancel())
            check(stale())
        }
        request()
        rule.runOnIdle { check(stale()) }
        rule.onNodeWithText("Удалить шаблон?").assertIsDisplayed()
        restore.emulateSavedInstanceStateRestore()
        rule.onNodeWithText("Удалить шаблон?").assertDoesNotExist()
        rule.runOnIdle { assertThat(changes).hasSize(1) }
        request()
        rule.runOnIdle { version.value++ }
        rule.onNodeWithText("Удалить шаблон?").assertDoesNotExist()
        rule.runOnIdle { assertThat(changes).hasSize(1) }
        request()
        val confirm = submit()
        rule.runOnIdle {
            check(confirm())
            check(confirm())
        }
        rule.runOnIdle {
            assertThat(changes).containsExactly(TemplateAction.Rename("general", "Личная сеть"), TemplateAction.Delete("temp"))
        }
    }

    @Test
    @Config(qualifiers = "w640dp-h320dp-xxhdpi")
    fun aLongTemplateCatalogIsSearchableInLandscape() {
        val records = (1..150).map { "row-$it" to "Схема $it" }
        val changes = mutableListOf<TemplateAction>()
        rule.setContent {
            FixtureTheme {
                ExpertTemplatePicker(
                    TemplateChoices(records, selectedId = "row-1", protectedId = "row-2"),
                    enabled = true,
                    onChange = {
                        changes += it
                        null
                    },
                )
            }
        }
        rule.onNodeWithTag("expert_template_picker").performClick()
        rule.onNodeWithTag("choice_search").performTextReplacement("нет такого")
        rule.onNodeWithText("Совпадений нет").performScrollTo().assertIsDisplayed()
        rule.onNodeWithTag("choice_search").performTextReplacement("150")
        rule.onNodeWithTag("choice:row-150").performScrollTo().assertIsDisplayed()
        capture("android-expert-template-wide.png", dialog = true)
        rule.onNodeWithTag("choice:row-150").performClick()
        rule.runOnIdle { assertThat(changes.single()).isEqualTo(TemplateAction.Select("row-150")) }
        rule.onNodeWithTag("expert_template_actions").performClick()
        rule.onNodeWithText("Удалить другой шаблон…").performClick()
        rule.onNodeWithTag("choice_search").performTextReplacement("149")
        rule.onNodeWithText("Схема 149").performScrollTo().performClick()
        rule.onNodeWithText("Отмена").performClick()
        rule.runOnIdle { assertThat(changes).hasSize(1) }
    }
}
