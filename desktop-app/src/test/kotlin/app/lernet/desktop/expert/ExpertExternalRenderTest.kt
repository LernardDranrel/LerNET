package app.lernet.desktop.expert

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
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
import app.lernet.config.policy.ExternalExitKind
import app.lernet.config.policy.ExternalExitRequest
import app.lernet.config.policy.VerifiedInterfaceBinding
import app.lernet.desktop.desktopColors
import app.lernet.desktop.desktopTypography
import app.lernet.engine.policy.ExitPhase
import app.lernet.engine.text.ExpertWords
import app.lernet.routing.policy.NetworkPolicy
import app.lernet.routing.policy.PolicyScope
import app.lernet.routing.policy.PolicyTarget
import app.lernet.routing.policy.PolicyTree
import com.google.common.truth.Truth.assertThat
import org.junit.Test

@OptIn(ExperimentalComposeUiApi::class)
internal class ExpertExternalRenderTest : ExpertRenderFixture() {
    @Test
    fun `external profile edit keeps stable id and failure retains form until matching retry ack`() {
        val profile = ExpertExternalProfile(
            "stable-profile",
            ExternalExitRequest(
                ExternalExitKind.SOCKS5,
                "Локальный выход", "127.0.0.1", 1080
            ),
            fingerprint = "expected-fingerprint"
        )
        var state by mutableStateOf(ExpertUiState(NetworkPolicy(), externalProfiles = listOf(profile)))
        val intents = mutableListOf<ExpertIntent>()
        var closed = false
        val scene = ImageComposeScene(900, 900, Density(1f)) {
            MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                CompositionLocalProvider(LocalInspectionMode provides true) {
                    ExpertExternalExitEditor(profile, state, intents::add, { closed = true })
                }
            }
        }
        try {
            screenshot(scene, "external-editor")
            click(scene, "Сохранить конфиг · Ctrl+Enter")
            val first = intents.single() as ExpertIntent.SaveExternalExit
            assertThat(first.profileId).isEqualTo("stable-profile")
            assertThat(first.expectedFingerprint).isEqualTo("expected-fingerprint")
            assertThat(closed).isFalse()
            state = state.copy(
                externalSaveError = "Диск недоступен; поля сохранены в окне.",
                externalSaveErrorRequestId = first.requestId,
            )
            screenshot(scene, "external-editor-write-failed")
            assertThat(closed).isFalse()
            assertThat(nodes(scene).any { texts(it).contains("Запись не завершена") }).isTrue()
            click(scene, "Сохранить конфиг · Ctrl+Enter")
            val retry = intents.last() as ExpertIntent.SaveExternalExit
            assertThat(retry.requestId).isNotEqualTo(first.requestId)
            assertThat(retry.request.host).isEqualTo("127.0.0.1")
            assertThat(closed).isFalse()
            state = state.copy(
                externalSaveError = null,
                externalSaveErrorRequestId = null,
                externalSaveAck = retry.requestId,
            )
            repeat(3) { scene.render(0).close() }
            assertThat(closed).isTrue()
        } finally {
            scene.close()
        }
    }

    @Test
    fun `corporate form displays verified interface evidence and never invents a raw direct exit`() {
        val binding = VerifiedInterfaceBinding("12345678-1234-1234-1234-123456789abc", "Системный VPN", 17)
        val profile = ExpertExternalProfile(
            "corporate",
            ExternalExitRequest(
                ExternalExitKind.CORPORATE_INTERFACE,
                "Рабочая сеть", binding = binding, dnsServer = "192.0.2.53"
            ),
            fingerprint = "corporate-fingerprint"
        )
        val interfaces = listOf(ExpertInterface(binding, "Системный VPN", "Подключён", true))
        val state = ExpertUiState(NetworkPolicy(), interfaces = interfaces, externalProfiles = listOf(profile))
        val intents = mutableListOf<ExpertIntent>()
        val scene = ImageComposeScene(900, 900, Density(1f)) {
            MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                CompositionLocalProvider(LocalInspectionMode provides true) {
                    ExpertExternalExitEditor(profile, state, intents::add, {})
                }
            }
        }
        try {
            screenshot(scene, "corporate-editor")
            assertThat(nodes(scene).any { texts(it).contains("Подтверждённый адаптер") }).isTrue()
            click(scene, "Сохранить конфиг · Ctrl+Enter")
            val save = intents.single() as ExpertIntent.SaveExternalExit
            assertThat(save.request.kind).isEqualTo(ExternalExitKind.CORPORATE_INTERFACE)
            assertThat(save.request.binding).isEqualTo(binding)
            assertThat(save.request.dnsServer).isEqualTo("192.0.2.53")
        } finally {
            scene.close()
        }
    }

    @Test
    fun `advanced corporate import remains visible and read only without replacing credentials or selected fields`() {
        val binding = VerifiedInterfaceBinding("12345678-1234-1234-1234-123456789abc", "Рабочий адаптер", 23)
        val profile = ExpertProfile(
            "advanced-corporate", "Импортированный корпоративный профиль", protocol = "direct",
            interfaceBinding = binding
        )
        val policy = NetworkPolicy(device = PolicyTree(PolicyScope.Device, defaultTarget = PolicyTarget.Profile(profile.id)))
        val state = ExpertUiState(policy, profiles = listOf(profile))
        val intents = mutableListOf<ExpertIntent>()
        val scene = ImageComposeScene(1000, 900, Density(1f)) {
            MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                CompositionLocalProvider(LocalInspectionMode provides true) {
                    ExpertExits(state, intents::add, Modifier.fillMaxSize().padding(20.dp))
                }
            }
        }
        try {
            screenshot(scene, "advanced-interface-list")
            assertThat(nodes(scene).any { texts(it).contains(profile.name) }).isTrue()
            click(scene, "Сохранённая привязка и пути")
            screenshot(scene, "advanced-interface-details")
            assertThat(nodes(scene).any { texts(it).contains("Номер: 23") }).isTrue()
            assertThat(nodes(scene).any { texts(it).contains("GUID: ${binding.guid}") }).isTrue()
            assertThat(nodes(scene).none { texts(it).contains("Сохранить конфиг · Ctrl+Enter") }).isTrue()
            assertThat(intents).isEmpty()
        } finally {
            scene.close()
        }
    }

    @Test
    fun `constructed corporate transport never claims verified resource reachability`() {
        val binding = VerifiedInterfaceBinding("12345678-1234-1234-1234-123456789abc", "Рабочий VPN", 23)
        val profile = ExpertProfile("corporate", "Рабочий выход", interfaceBinding = binding)
        val exit = ExpertExit(
            "exit", profile.name, "Привязка к рабочему адаптеру", ExitPhase.READY,
            profileId = profile.id, reason = "Транспорт создан; проверка ресурса не проводилась."
        )
        val state = ExpertUiState(NetworkPolicy(), profiles = listOf(profile), exits = listOf(exit))
        val intents = mutableListOf<ExpertIntent>()
        val scene = ImageComposeScene(1100, 1000, Density(1f)) {
            MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                CompositionLocalProvider(LocalInspectionMode provides true) {
                    ExpertExits(state, intents::add, Modifier.fillMaxSize().padding(20.dp))
                }
            }
        }
        try {
            screenshot(scene, "corporate-transport-only")
            assertThat(nodes(scene).any { texts(it).contains("Интерфейсный выход подготовлен") }).isTrue()
            assertThat(nodes(scene).none { texts(it).contains("Работает") }).isTrue()
            assertThat(exitDisplayColor(exit, state)).isEqualTo(ExpertColors.blue)
            click(scene, "Подробнее")
            assertThat(nodes(scene).any { texts(it).contains("Готовность не равна доступности") }).isTrue()
            assertThat(intents).isEmpty()
        } finally {
            scene.close()
        }
    }

    @Test fun externalDetailsOpenTheSameEditorAndWithholdChangesWhenTheProfileIsReplaced() {
        val profile = ExpertExternalProfile(
            "web",
            ExternalExitRequest(
                ExternalExitKind.HTTP,
                "Тестовый выход", "proxy.example", 8080, tls = true
            ),
            "old"
        )
        val exit = ExpertExit("physical", profile.request.name, "Отдельный конфиг", ExitPhase.READY, profileId = profile.id)
        var state by mutableStateOf(
            ExpertUiState(
                NetworkPolicy(), externalProfiles = listOf(profile),
                profiles = listOf(ExpertProfile(profile.id, profile.request.name)), exits = listOf(exit)
            )
        )
        val commands = mutableListOf<ExpertIntent>()
        val scene = expertScene(940, 1360) { ExpertExits(state, commands::add, Modifier.fillMaxSize()) }
        fun editorName() = byTag(scene, "external_name").config[SemanticsProperties.EditableText].text
        try {
            render(scene)
            pressTag(scene, "external_edit:web")
            assertThat(editorName()).isEqualTo(profile.request.name)
            pressTag(scene, "route-modal-cancel")
            pressTag(scene, "expert_live_physical")
            click(scene, "Настройки внешнего конфига")
            state = state.copy(externalSavePending = "other-request")
            render(scene)
            assertThat(byTag(scene, "external_details_edit").config.contains(SemanticsProperties.Disabled)).isTrue()
            state = state.copy(externalSavePending = null)
            render(scene)
            pressTag(scene, "external_details_edit")
            assertThat(editorName()).isEqualTo(profile.request.name)
            state = state.copy(externalProfiles = listOf(profile.copy(fingerprint = "new")))
            render(scene)
            assertThat(byTag(scene, "route-modal-save").config.contains(SemanticsProperties.Disabled)).isTrue()
            assertThat(nodes(scene).flatMap(::texts).joinToString()).contains("Конфиг изменился или удалён")
            assertThat(commands).isEmpty()
        } finally {
            scene.close()
        }
    }

    @Test fun subscribedExitsUseCopiesAndNewHttpCredentialsWaitForTheirOwnReceipt() {
        val owned = ExpertExternalProfile(
            "owned",
            ExternalExitRequest(
                ExternalExitKind.HTTP, "Офисный", "2001:db8::8", 8080, "test-account", "test-only", tls = true,
            )
        )
        var state by mutableStateOf(
            ExpertUiState(
                NetworkPolicy(), externalProfiles = listOf(owned),
                profiles = listOf(ExpertProfile("owned", "Офисный", subscriptionUrl = "https://list.invalid/test"))
            )
        )
        val copies = mutableListOf<String>()
        val sent = mutableListOf<ExpertIntent>()
        val scene = ImageComposeScene(840, 1260, Density(1f, 1.15f)) {
            MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                CompositionLocalProvider(LocalInspectionMode provides true) {
                    ExpertExits(
                        state,
                        sent::add,
                        Modifier.fillMaxSize(),
                        library = ExpertLibraryActions(
                            onCopyProfile = {
                                copies.add(it)
                                "external-copy"
                            },
                        ),
                    )
                }
            }
        }
        try {
            screenshot(scene, "windows-expert-proxy-subscribed")
            assertThat(nodes(scene).flatMap(::texts)).doesNotContain("Изменить конфиг")
            pressTag(scene, "external_details:owned")
            assertThat(nodes(scene).flatMap(::texts)).contains("Сервер: [2001:db8::8]:8080")
            assertThat(nodes(scene).flatMap(::texts).joinToString()).doesNotContain("test-account")
            pressTag(scene, "external_details_copy")
            pressTag(scene, "external_copy:owned")
            assertThat(copies).containsExactly("owned", "owned")
            click(scene, ExpertWords.EXTERNAL_ADD)
            click(scene, "SOCKS5-прокси")
            click(scene, "HTTP-прокси")
            enterText(scene, "external_name", "Свой")
            enterText(scene, "host_address", "proxy.invalid")
            click(scene, "TLS к HTTP-прокси")
            click(scene, "Нужна авторизация")
            assertThat(byTag(scene, "route-modal-save").config.contains(SemanticsProperties.Disabled)).isTrue()
            enterText(scene, "external_username", "demo")
            enterText(scene, "external_password", "test-only")
            screenshot(scene, "windows-expert-proxy-credentials")
            pressTag(scene, "route-modal-save")
            val command = sent.filterIsInstance<ExpertIntent.SaveExternalExit>().single()
            assertThat(command.profileId).isNull()
            assertThat(command.request.tls).isTrue()
            assertThat(command.request.username).isEqualTo("demo")
            assertThat(command.request.password).isEqualTo("test-only")
            assertThat(command.request.port).isEqualTo(8080)
            state = state.copy(externalSaveAck = "unrelated")
            screenshot(scene, "windows-expert-proxy-pending")
            assertThat(byTag(scene, "host_address").config.contains(SemanticsProperties.Disabled)).isTrue()
            state = state.copy(externalSaveAck = command.requestId)
            repeat(6) { scene.render(0).close() }
            assertThat(nodes(scene).flatMap(::texts)).doesNotContain("Нужна авторизация")
        } finally {
            scene.close()
        }
    }

    @Test fun adapterPickerRevokesAListWhenTheVerifiedSetChangesUnderThePointer() {
        fun adapter(i: Int) = ExpertInterface(
            VerifiedInterfaceBinding(
                "12345678-1234-1234-1234-" + i.toString().padStart(12, '0'), "Сеть $i", i,
            ),
            "Сеть $i", "Подключён", true
        )
        val offered = (1..11).map(::adapter)
        var state by mutableStateOf(ExpertUiState(NetworkPolicy(), interfaces = offered))
        val sent = mutableListOf<ExpertIntent>()
        val scene = ImageComposeScene(860, 850, Density(1f, 1.3f)) {
            MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                CompositionLocalProvider(LocalInspectionMode provides true) {
                    ExpertExternalExitEditor(null, state, sent::add, {}, ExternalExitKind.CORPORATE_INTERFACE)
                }
            }
        }
        try {
            repeat(3) { scene.render(0).close() }
            enterText(scene, "external_name", "Сеть офиса")
            click(scene, "Выбери адаптер")
            enterText(scene, "choice_search", "Сеть 11")
            screenshot(scene, "windows-expert-adapter-search")
            state = state.copy(interfaces = offered.drop(1))
            repeat(4) { scene.render(0).close() }
            assertThat(nodes(scene).any { it.config.getOrNull(SemanticsProperties.TestTag) == "choice_search" }).isFalse()
            assertThat(byTag(scene, "route-modal-save").config.contains(SemanticsProperties.Disabled)).isTrue()
            click(scene, "Выбери адаптер")
            enterText(scene, "choice_search", "Сеть 11")
            pressTag(scene, "choice:10")
            pressTag(scene, "route-modal-save")
            val request = sent.filterIsInstance<ExpertIntent.SaveExternalExit>().single()
            assertThat(request.request.binding).isEqualTo(offered.last().binding)
        } finally {
            scene.close()
        }
    }
}
