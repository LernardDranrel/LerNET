package app.lernet.ui.expert

import android.app.Application
import androidx.compose.foundation.layout.height
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import app.lernet.R
import app.lernet.engine.policy.ExpertConnectionObservation
import app.lernet.engine.policy.ExpertRuntimeState
import app.lernet.engine.policy.ExpertSessionPhase
import app.lernet.engine.policy.FlowInspection
import app.lernet.engine.policy.FlowTransfer
import app.lernet.engine.policy.TunIdentity
import app.lernet.engine.text.ExpertWords
import app.lernet.routing.policy.NetworkPolicy
import app.lernet.routing.policy.PolicyHealthSettings
import com.google.common.truth.Truth.assertThat
import java.util.Base64
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = Application::class, qualifiers = "w390dp-h844dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ExpertInspectionTest : ExpertScreenFixture() {
    @Test fun activeTrafficCanBePausedForInspectionAndOlderRowsNeedExplicitRemoval() {
        FlowSession().checkInspection()
    }

    @Test fun historyRailHandlesTapsDragsAndProgressAndStopsFollowingWhenUsed() {
        val entries = (1..100).map { index ->
            ExpertConnectionObservation(
                index.toString(), application = "Телефон",
                destination = "item-$index.example", destinationPort = 443, protocol = "tcp", network = "tcp",
                startedAtMs = index * 1000L, active = false, decision = "В обход",
                detailsLimited = index == 1, closedAtMs = index * 1000L + 820L
            )
        }
        val state = mutableStateOf(ExpertRuntimeState(saved = NetworkPolicy(), connections = entries))
        rule.setContent { FixtureTheme { ExpertActivity(state.value, bundle) } }
        val rail = rule.onNodeWithTag("flow_scroll_rail").performScrollTo()
        rail.performTouchInput { click(Offset(center.x, height * .60f)) }
        rule.onNodeWithText("item-41.example:443").assertExists()
        rule.onNodeWithTag("flow_follow").assertTextContains(ExpertWords.FOLLOW_OFF_CHIP)
        rail.performTouchInput { swipe(Offset(center.x, height * .60f), Offset(center.x, height - 1f), 500) }
        rule.onNodeWithText("item-1.example:443").assertExists()
        capture("android-expert-history-bottom.png")
        rail.performSemanticsAction(SemanticsActions.SetProgress) { it(25f) }
        rule.onNodeWithText("item-75.example:443").assertExists()
        rule.runOnIdle {
            state.value = state.value.copy(
                connections = entries + entries.last().copy(
                    id = "101",
                    destination = "item-101.example", startedAtMs = 101_000L
                )
            )
        }
        rule.onNodeWithText("item-75.example:443").assertExists()
        rule.onNodeWithTag("flow_follow").performScrollTo().performClick()
        rule.onNodeWithText("item-101.example:443").assertExists()
    }

    @Test fun panelHealthPreservesInvalidTextOnCancelAndCommitsOnlyMillisecondValues() {
        val state = ExpertUiState(ExpertRuntimeState(saved = NetworkPolicy()), bundle)
        val writes = mutableListOf<PolicyHealthSettings>()
        rule.setContent {
            FixtureTheme {
                ExpertScreen(
                    state,
                    remember { SnackbarHostState() },
                    navigation = ExpertNavigation(onVpn = {}),
                    session = ExpertSessionActions(
                        onIntent = {},
                        onStart = {},
                        onExport = {},
                        onAndroidSettings = {},
                        permissionDenied = false,
                    ),
                    edits = ExpertWorkspaceEdits(
                        onSaveHealth = { before, after ->
                            assertThat(before).isEqualTo(PolicyHealthSettings())
                            writes += after
                            null
                        },
                    ),
                )
            }
        }
        rule.onNodeWithTag("expert_pult_health").performScrollTo().performClick()
        val field = rule.onNodeWithContentDescription(rule.activity.getString(R.string.expert_health_minimum))
        field.performScrollTo().performTextReplacement("1,0001")
        rule.onNodeWithText("✓ Готово").assertIsNotEnabled()
        rule.onNodeWithText(rule.activity.getString(R.string.cancel)).performClick()
        rule.onNodeWithTag("expert_edit_stay").performClick()
        rule.onNodeWithText("✓ Готово").assertIsNotEnabled()
        rule.runOnIdle { assertThat(writes).isEmpty() }
        field.performScrollTo().performTextReplacement("1,125")
        capture("android-expert-health-panel.png", true)
        rule.onNodeWithText("✓ Готово").assertIsEnabled().performClick()
        rule.waitUntil(4_000) { writes.size == 1 }
        rule.runOnIdle { assertThat(writes.single().minimumIntervalMs).isEqualTo(1125L) }
        rule.onNodeWithText("✓ Готово").assertDoesNotExist()
    }

    @Test
    fun healthSettingsStayOpenWhenDurableWriteIsRejected() {
        var dismissed = false
        var requested: PolicyHealthSettings? = null
        rule.setContent {
            FixtureTheme {
                ExpertHealthEditor(PolicyHealthSettings(), { dismissed = true }) {
                    requested = it
                    "Ошибка записи настроек"
                }
            }
        }
        rule.onNodeWithText("✓ Готово").assertIsDisplayed().performClick()
        rule.onNodeWithText("Ошибка записи настроек").assertExists()
        capture("android-expert-health-editor.png", dialog = true)
        rule.runOnIdle {
            assertThat(dismissed).isFalse()
            assertThat(requested).isEqualTo(PolicyHealthSettings())
        }
    }

    private inner class FlowSession {
        private val session = TunIdentity("qa")
        private fun encode(value: String) = Base64.getEncoder().encodeToString(value.toByteArray())
        private val now = System.currentTimeMillis()
        private val inspection = FlowInspection(
            encode("out"), encode("reply"),
            listOf(
                FlowTransfer(2, now, false, 5),
                FlowTransfer(1, now - 36, true, 3)
            ),
            2, true
        )
        private val active = ExpertConnectionObservation(
            "14", application = "Телефон",
            destination = "work.example:80", protocol = "tcp", network = "tcp", decision = "По правилу",
            destinationIp = "2001:db8::1", destinationPort = 80, startedAtMs = now - 40_000,
            active = true, identity = session, inspection = inspection, observedAtMs = now
        )
        private val closed = active.copy(
            id = "15", destination = "news.example:80", active = false, inspection = null,
            detailsLimited = true, errorReason = "system_route_changed", errorStage = "route", closeReason = "reset"
        )
        private var clears = 0
        private val runtime = mutableStateOf(
            ExpertRuntimeState(
                saved = NetworkPolicy(), tun = session,
                phase = ExpertSessionPhase.RUNNING, connections = listOf(active, closed)
            )
        )
        private var selected: String? = null

        private fun tap(tag: String) = rule.onNodeWithTag(tag).performScrollTo().performClick()
        private fun feed(atMs: Long) = rule.runOnIdle {
            runtime.value = runtime.value.copy(connections = listOf(active.copy(observedAtMs = atMs), closed))
        }

        fun checkInspection() {
            rule.setContent {
                FixtureTheme {
                    ExpertActivity(runtime.value, bundle, onSimulate = { flow, historical ->
                        selected = if (historical) flow.id else "sample"
                    }, onClear = { clears++ })
                }
            }
            filterAndResume()
            checkFreshness()
            inspectPayload()
            checkRemoval()
        }

        private fun filterAndResume() {
            rule.onNodeWithTag("flow_search").performTextReplacement("missing")
            rule.onNodeWithText("Сбросить фильтры").performScrollTo().performClick()
            tap("flow_filter_CLOSED")
            rule.onNodeWithText("news.example:80").assertExists()
            tap("flow_filter_FAILED")
            rule.onNodeWithText("news.example:80").assertExists()
            rule.onNodeWithText("work.example:80").assertDoesNotExist()
            rule.onNodeWithText("tcp · Сбой · По правилу").assertExists()
            rule.onNodeWithTag("flow_rate").assertTextContains(ExpertWords.RATE_INACTIVE)
            tap("flow_record")
            rule.onNodeWithText(rule.activity.getString(R.string.expert_error_route_changed), substring = true)
                .performScrollTo().assertIsDisplayed()
            rule.onNodeWithText(rule.activity.getString(R.string.expert_stage_route)).assertExists()
            capture("android-expert-flow-route-change.png", true)
            tap("flow_data")
            rule.onNodeWithText("У этой записи сокращены подробности", substring = true).assertExists()
            rule.onNodeWithText("Фрагменты и интервалы не переданы", substring = true).performScrollTo().assertIsDisplayed()
            rule.onNodeWithTag("flow_prefix_toggle").assertDoesNotExist()
            capture("android-expert-flow-limited.png", true)
            rule.onNodeWithText(rule.activity.getString(R.string.expert_close)).performClick()
            tap("flow_filter_LONG")
            rule.onNodeWithText("work.example:80").assertExists()
            rule.onNodeWithText("news.example:80").assertDoesNotExist()
            tap("flow_follow")
            capture("android-expert-flow-feed.png")
            rule.onNodeWithTag("flow_scroll_rail").assertDoesNotExist()
        }

        private fun checkFreshness() {
            feed(System.currentTimeMillis() - 8_000L)
            rule.onNodeWithTag("flow_rate").assertTextContains(ExpertWords.RATE_STALE)
            tap("flow_quick_data")
            rule.onNodeWithTag("flow_sample").assertTextContains("Последний снимок")
            feed(System.currentTimeMillis())
            rule.onNodeWithTag("flow_sample").assertTextContains("Сейчас")
            rule.onNodeWithTag("flow_prefix_value").assertDoesNotExist()
            rule.onNodeWithText(rule.activity.getString(R.string.expert_close)).performClick()
        }

        private fun inspectPayload() {
            tap("flow_record")
            rule.onNodeWithText("[2001:db8::1]:80", substring = true).assertExists()
            tap("flow_data")
            rule.onNodeWithTag("flow_prefix_value").assertDoesNotExist()
            tap("flow_transfer_2")
            rule.onNodeWithText("После предыдущей передачи прошло 36 мс").assertExists()
            rule.runOnIdle {
                runtime.value = runtime.value.copy(
                    connections = listOf(
                        active.copy(inspection = inspection.copy(transferCount = 5), observedAtMs = System.currentTimeMillis()), closed
                    )
                )
            }
            rule.onNodeWithTag("flow_sample").assertTextContains("ещё 3", substring = true)
            capture("android-expert-flow-paused.png", true)
            tap("flow_prefix_toggle")
            tap("flow_prefix_down")
            rule.onNodeWithTag("flow_prefix_value").performScrollTo().assertTextContains("reply")
            tap("flow_prefix_hex")
            rule.onNodeWithTag("flow_prefix_value").performScrollTo().assertTextContains("72 65 70 6c 79")
            capture("android-expert-flow-hex.png", true)
            tap("flow_prefix_up")
            tap("flow_prefix_text")
            rule.onNodeWithTag("flow_prefix_value").performScrollTo().assertTextContains("out")
            rule.runOnIdle {
                runtime.value = runtime.value.copy(
                    connections = runtime.value.connections.map { row ->
                        if (row.id == active.id) row.copy(observedAtMs = System.currentTimeMillis()) else row
                    }
                )
            }
            tap("flow_freeze")
            rule.onNodeWithTag("flow_sample").assertTextContains("Сейчас")
            tap("flow_facts")
            rule.onNodeWithText("Показать путь").performScrollTo().performClick()
            rule.runOnIdle { assertThat(selected).isEqualTo("14") }
        }

        private fun checkRemoval() {
            rule.onNodeWithTag("flow_feed").performScrollToNode(hasTestTag("flow_clear"))
            tap("flow_clear")
            capture("android-expert-clear-closed.png", true)
            rule.onNodeWithTag("flow_clear_cancel").performClick()
            rule.runOnIdle { assertThat(clears).isEqualTo(0) }
            tap("flow_clear")
            rule.onNodeWithTag("flow_clear_confirm").performClick()
            rule.runOnIdle { assertThat(clears).isEqualTo(1) }
        }
    }
}
