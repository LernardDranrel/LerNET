package app.lernet.desktop.expert

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.lernet.desktop.desktopColors
import app.lernet.desktop.desktopTypography
import app.lernet.engine.policy.DirectFamilyAvailability
import app.lernet.engine.policy.ExpertDirectNetworkFacts
import app.lernet.engine.policy.ExpertFlowPath
import app.lernet.engine.policy.ExpertTunnelHealth
import app.lernet.engine.policy.FlowInspection
import app.lernet.engine.policy.FlowTransfer
import app.lernet.engine.text.ExpertWords
import app.lernet.routing.ConditionBlock
import app.lernet.routing.ConditionKind
import app.lernet.routing.ConnectionNetworkSelector
import app.lernet.routing.RuleConditions
import app.lernet.routing.policy.NetworkPolicy
import app.lernet.routing.policy.PolicyNode
import app.lernet.routing.policy.PolicyScope
import app.lernet.routing.policy.PolicyTarget
import app.lernet.routing.policy.PolicyTree
import com.google.common.truth.Truth.assertThat
import java.util.Base64
import org.junit.Test

@OptIn(ExperimentalComposeUiApi::class)
internal class ExpertTrafficRenderTest : ExpertRenderFixture() {
    private inner class LiveStreams {
        val now = System.currentTimeMillis()
        fun encoded(value: String) = Base64.getEncoder().encodeToString(value.toByteArray())
        val inspection = FlowInspection(
            encoded("abc"), encoded("answer"),
            listOf(
                FlowTransfer(3, now, true, 100),
                FlowTransfer(2, now - 12, false, 800),
                FlowTransfer(1, now - 63, true, 7)
            ),
            3, true
        )
        val first = ExpertConnection(
            "42", "Браузер", "docs.example:80", "tcp", "По правилу",
            "Рабочие сервисы", active = true, inspection = inspection, network = "tcp", protected = true,
            uploadedBytes = 107L, downloadedBytes = 800L, startedAtMs = now - 42_000L, observedAtMs = now - 9_000L
        )
        val second = first.copy(
            id = "41", application = "Новости", active = false,
            destination = "news.example:80", protected = false, inspection = null
        )
        var ui by mutableStateOf(ExpertUiState(NetworkPolicy(), connections = listOf(first, second)))
        var selected: ExpertConnection? = null
        val scene = ImageComposeScene(960, 1020, Density(1f, 1.2f)) {
            MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                CompositionLocalProvider(LocalInspectionMode provides true) {
                    Surface {
                        ExpertLiveStreams(
                            ui, Modifier.fillMaxSize().padding(16.dp),
                            { error("Expected the historical path") }, { selected = it }
                        )
                    }
                }
            }
        }

        private fun inspectBothFormats() {
            screenshot(scene, "windows-expert-flow-feed")
            assertThat(texts(byTag(scene, "flow_rate"))).contains(ExpertWords.RATE_STALE)
            pressTag(scene, "flow_filter_CLOSED")
            pressTag(scene, "flow_protected")
            assertThat(nodes(scene).any { it.config.getOrNull(SemanticsProperties.TestTag) == "flow_record" }).isFalse()
            click(scene, "Сбросить фильтры")
            assertThat(nodes(scene).count { it.config.getOrNull(SemanticsProperties.TestTag) == "flow_record" }).isEqualTo(2)
            pressTag(scene, "flow_filter_LONG")
            pressTag(scene, "flow_protected")
            assertThat(nodes(scene).count { it.config.getOrNull(SemanticsProperties.TestTag) == "flow_record" }).isEqualTo(1)
            pressTag(scene, "flow_quick_data")
            assertThat(texts(byTag(scene, "flow_sample"))).contains("Последний снимок")
            ui = ui.copy(connections = listOf(first.copy(observedAtMs = System.currentTimeMillis()), second))
            render(scene)
            assertThat(texts(byTag(scene, "flow_sample"))).contains("Сейчас")
            assertThat(nodes(scene).flatMap(::texts)).doesNotContain("answer")
            pressTag(scene, "route-modal-save")
            pressTag(scene, "flow_record")
            screenshot(scene, "windows-expert-flow-details")
            pressTag(scene, "flow_data")
            assertThat(nodes(scene).flatMap(::texts)).doesNotContain("answer")
            pressTag(scene, "flow_transfer_3")
            ui = ui.copy(
                connections = listOf(
                    first.copy(inspection = inspection.copy(transferCount = 9), observedAtMs = System.currentTimeMillis()),
                    second
                )
            )
            screenshot(scene, "windows-expert-flow-paused")
            assertThat(texts(byTag(scene, "flow_sample"))).contains("Снимок · ещё 6")
            assertThat(nodes(scene).flatMap(::texts)).contains("После предыдущей передачи прошло 12 мс")
            pressTag(scene, "flow_prefix_toggle")
            pressTag(scene, "flow_prefix_down")
            assertThat(texts(byTag(scene, "flow_prefix_value"))).contains("answer")
            pressTag(scene, "flow_prefix_hex")
            assertThat(texts(byTag(scene, "flow_prefix_value"))).contains("61 6e 73 77 65 72")
            pressTag(scene, "flow_prefix_up")
            pressTag(scene, "flow_prefix_text")
            assertThat(texts(byTag(scene, "flow_prefix_value"))).contains("abc")
            pressTag(scene, "flow_freeze")
            assertThat(texts(byTag(scene, "flow_sample"))).contains("Сейчас")
            screenshot(scene, "windows-expert-flow-text")
            pressTag(scene, "flow_facts")
            click(scene, "Показать путь")
            assertThat(selected?.id).isEqualTo(first.id)
            assertThat(selected?.inspection).isNull()
        }

        fun verify() {
            try {
                inspectBothFormats()
            } finally {
                scene.close()
            }
        }
    }

    @Test fun windowsRouteDetailsDoNotPromotePartialOrMissingRoutesToInternetAccess() {
        val facts = ExpertDirectNetworkFacts(
            DirectFamilyAvailability.LIMITED,
            DirectFamilyAvailability.UNAVAILABLE,
            "windows_routes", "Ethernet", 3, 900
        )
        var ui by mutableStateOf(
            ExpertUiState(
                NetworkPolicy(), phase = ExpertPhase.RUNNING,
                desiredEnabled = true, directNetwork = facts, reducedMotion = true, tunnelIdentity = "active",
                tunnelHealth = ExpertTunnelHealth.HEALTHY
            )
        )
        val scene = expertScene(510, 1000, 1.25f) {
            ExpertLiveOverview(ui, {}, Modifier.fillMaxSize().padding(12.dp), {}, {}, {})
        }
        try {
            render(scene)
            pressTag(scene, "expert_tunnel_details")
            assertThat(nodes(scene).flatMap(::texts)).contains("есть отдельные маршруты")
            assertThat(nodes(scene).flatMap(::texts)).contains("маршрут не найден")
            screenshot(scene, "windows-expert-address-families")
            ui = ui.copy(
                directNetwork = facts.copy(
                    networkEpoch = 4, interfaceName = "Wi-Fi",
                    ipv6 = DirectFamilyAvailability.UNKNOWN
                )
            )
            render(scene)
            assertThat(nodes(scene).flatMap(::texts)).doesNotContain("маршрут не найден")
            pressTag(scene, "expert_tunnel_details")
            assertThat(nodes(scene).flatMap(::texts)).contains("недостаточно данных")
            ui = ui.copy(directNetwork = null)
            render(scene)
            assertThat(nodes(scene).none { it.config.getOrNull(SemanticsProperties.TestTag) == "expert_tunnel_details" }).isTrue()
        } finally {
            scene.close()
        }
    }

    @Test fun inspectLiveStreamsInTextAndHexWithoutRetainingPayloadInTheSimulator() {
        LiveStreams().verify()
    }

    @Test fun aRouteFailureIsDistinctFromPolicyRejectionAndAnEmptySample() {
        val ended = 1_781_100_000_000L
        val error = ExpertConnection(
            "3", "Редакция", "paper.example", "tcp", "По правилу", "",
            destinationPort = 443, startedAtMs = ended - 3500L, lastUpdateAtMs = ended, closedAtMs = ended,
            observedAtMs = ended + 240L, errorReason = "system_route_changed", errorStage = "route",
            state = "closed", active = false, detailsLimited = true
        )
        val rows = listOf(
            error,
            error.copy(
                id = "2", destination = "policy.example", state = "blocked",
                errorReason = null, errorStage = null, path = ExpertFlowPath.BLOCK
            )
        )
        val scene = expertScene(790, 820) {
            ExpertLiveStreams(ExpertUiState(NetworkPolicy(), connections = rows), Modifier.fillMaxSize(), {}, {})
        }
        try {
            render(scene)
            pressTag(scene, "flow_filter_FAILED")
            assertThat(texts(byTag(scene, "flow_rate"))).contains(ExpertWords.RATE_INACTIVE)
            assertThat(nodes(scene).count { it.config.getOrNull(SemanticsProperties.TestTag) == "flow_record" }).isEqualTo(1)
            assertThat(nodes(scene).flatMap(::texts)).contains("paper.example:443")
            assertThat(nodes(scene).flatMap(::texts)).doesNotContain("policy.example:443")
            pressTag(scene, "flow_record")
            val facts = nodes(scene).flatMap(::texts)
            assertThat(facts.any { "system_route_changed" in it && "Выбор пути" in it }).isTrue()
            assertThat(facts.any { requireNotNull(flowTimestamp(ended)) in it }).isTrue()
            assertThat(facts.any { "3 с" in it }).isTrue()
            screenshot(scene, "windows-expert-flow-route-change")
            pressTag(scene, "flow_data")
            assertThat(nodes(scene).flatMap(::texts).any { "Фрагменты и интервалы не переданы" in it }).isTrue()
            screenshot(scene, "windows-expert-flow-limited")
        } finally {
            scene.close()
        }
    }

    @Test fun purgingAnEditedHistoryExampleKeepsOnlyTheValuesTypedByTheUser() {
        val row = ExpertConnection(
            "session:3", "Браузер", "old.example", "tcp", "По правилу", "",
            domain = "old.example", destinationIp = "2001:db8::7", destinationPort = 8443, active = false,
            processName = "private.exe", processPath = """C:\Private\private.exe"""
        )
        var state by mutableStateOf(ExpertUiState(NetworkPolicy(), connections = listOf(row)))
        val scene = expertScene(790, 840) {
            ExpertRoutePreview(state, Modifier.fillMaxSize(), {}, {})
        }
        try {
            render(scene)
            pressTag(scene, "simulation_history")
            pressTag(scene, "flow_history_item_0")
            pressTag(scene, "simulation_edit")
            enterText(scene, "simulation_domain", "new.example")
            fun values() = nodes(scene).mapNotNull { it.config.getOrNull(SemanticsProperties.EditableText)?.text }
            assertThat(values()).containsAtLeast("2001:db8::7", "new.example", row.processPath)
            state = state.copy(historyChange = 1, connections = emptyList())
            render(scene)
            assertThat(values()).contains("new.example")
            assertThat(values()).containsNoneOf("old.example", "2001:db8::7", row.processPath, "private.exe")
            click(scene, "Дополнительные данные")
            assertThat(values()).doesNotContain("8443")
        } finally {
            scene.close()
        }
    }

    @Test fun simulatingAPastedUrlAndProgramNeverExecutesAnInvalidNetwork() {
        val wifi = ConnectionNetworkSelector("wifi", ssid = "Офис")
        val node = PolicyNode(
            "desk", title = "Работа", target = PolicyTarget.Direct,
            conditions = RuleConditions(
                blocks = listOf(ConditionBlock(ConditionKind.CONNECTION_NETWORK, connection = wifi))
            )
        )
        val policy = NetworkPolicy(device = PolicyTree(PolicyScope.Device, listOf(node), defaultTarget = PolicyTarget.Block))
        val scene = expertScene(790, 820) {
            ExpertRoutePreview(
                ExpertUiState(policy, reducedMotion = true), Modifier.fillMaxSize(),
                { error("Local simulation must not issue commands") }, {}
            )
        }
        try {
            render(scene)
            pressTag(scene, "simulation_create")
            pressTag(scene, "network_rule_example")
            pressTag(scene, "network_rule_example_option_0")
            enterText(scene, "network_ssid", "я".repeat(17))
            assertThat(byTag(scene, "simulation_run").config.contains(SemanticsProperties.Disabled)).isTrue()
            enterText(scene, "network_ssid", "Офис")
            enterText(scene, "simulation_domain", "https://radio.example:9443/a?key=hidden")
            enterText(scene, "simulation_process", """C:\Apps\radio.exe""")
            pressTag(scene, "simulation_transport")
            pressTag(scene, "simulation_transport:1")
            pressTag(scene, "simulation_protocol")
            pressTag(scene, "choice:1")
            val values = nodes(scene).mapNotNull { it.config.getOrNull(SemanticsProperties.EditableText)?.text }
            assertThat(values).containsAtLeast("radio.example", "9443", """C:\Apps\radio.exe""")
            assertThat(values.joinToString()).doesNotContain("hidden")
            screenshot(scene, "windows-expert-simulation-data")
            pressTag(scene, "simulation_edit")
            pressTag(scene, "simulation_run")
            val deadline = System.nanoTime() + 5_000_000_000L
            while ("Результат локального расчёта" !in nodes(scene).flatMap(::texts) &&
                System.nanoTime() < deadline
            ) {
                render(scene)
            }
            val labels = nodes(scene).flatMap(::texts)
            assertThat(labels).contains("Wi-Fi · Офис")
            assertThat(labels.joinToString()).doesNotContain("hidden")
            screenshot(scene, "windows-expert-simulation-result")
        } finally {
            scene.close()
        }
    }

    @Test fun historyPickerFreezesItsRowsAndLosesOldChoicesAfterClear() {
        val policy = NetworkPolicy()
        val row = ExpertConnection(
            "session:3", "Браузер", "2001:db8::7", "tcp", "По правилу", "",
            destinationIp = "2001:db8::7", destinationPort = 8443, active = false, startedAtMs = 8000,
            processName = "browser.exe", policyRevision = policy.revision
        )
        val old = row.copy(id = "session:2", destination = "older.example", startedAtMs = 6000)
        var ui by mutableStateOf(ExpertUiState(policy, applied = policy, connections = listOf(old, row)))
        val scene = ImageComposeScene(800, 700, Density(1f, 1.3f)) {
            MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                CompositionLocalProvider(LocalInspectionMode provides true) {
                    ExpertRoutePreview(ui, Modifier.fillMaxSize(), {}, {})
                }
            }
        }
        try {
            repeat(4) { scene.render(0).close() }
            pressTag(scene, "simulation_history")
            assertThat(texts(byTag(scene, "flow_history_item_0"))).contains("[2001:db8::7]:8443")
            ui = ui.copy(connections = ui.connections + row.copy(id = "session:4", startedAtMs = 9000, destination = "new.example"))
            enterText(scene, "flow_history_search", "NO MATCH")
            assertThat(nodes(scene).flatMap(::texts).any { it.contains("Совпадений нет") }).isTrue()
            enterText(scene, "flow_history_search", "browser.exe")
            screenshot(scene, "windows-expert-history-picker")
            pressTag(scene, "flow_history_item_0")
            assertThat(texts(byTag(scene, "simulation_history")).joinToString()).contains("[2001:db8::7]:8443")
            byTag(scene, "recorded_route_proof")
            ui = ui.copy(historyChange = 1, connections = emptyList())
            repeat(4) { scene.render(0).close() }
            assertThat(nodes(scene).flatMap(::texts).any { it.contains("2001:db8") }).isFalse()
            assertThat(nodes(scene).any { it.config.getOrNull(SemanticsProperties.TestTag) == "recorded_route_proof" }).isFalse()
        } finally {
            scene.close()
        }
    }
}
