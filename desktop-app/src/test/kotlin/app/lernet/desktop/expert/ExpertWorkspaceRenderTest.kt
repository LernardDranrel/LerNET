package app.lernet.desktop.expert

import androidx.compose.foundation.layout.Box
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import app.lernet.desktop.DesktopController
import app.lernet.desktop.DesktopModeTabs
import app.lernet.desktop.DesktopSettingActions
import app.lernet.desktop.DesktopStore
import app.lernet.desktop.Settings
import app.lernet.desktop.desktopColors
import app.lernet.desktop.desktopTypography
import app.lernet.engine.policy.ExpertPult
import app.lernet.engine.policy.ExpertTunnelHealth
import app.lernet.review.recordFrame
import app.lernet.routing.policy.NetworkPolicy
import com.google.common.truth.Truth.assertThat
import java.io.File
import java.nio.file.Files
import org.jetbrains.skia.EncodedImageFormat
import org.junit.Test

/** Production chrome rendered without any controller, native library, process or network. */
@OptIn(ExperimentalComposeUiApi::class)
class ExpertWorkspaceRenderTest {
    @Test
    fun expertOpensApplicationSettingsAndReturnsToThePult() {
        val directory = Files.createTempDirectory("lernet-expert-settings")
        val controller = DesktopController(DesktopStore(directory))
        val intents = mutableListOf<ExpertIntent>()
        val scene = ImageComposeScene(1040, 760, Density(1f, 1.15f)) {
            MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                Surface(color = desktopColors.background, contentColor = desktopColors.onBackground) {
                    DesktopExpert(
                        ExpertUiState(NetworkPolicy(), administrator = true, reducedMotion = true),
                        intents::add,
                        chrome = DesktopExpertChrome(
                            appSettings = { area ->
                                Box(area) {
                                    Settings(
                                        controller.state.value.saved,
                                        controller,
                                        DesktopSettingActions({ error("elevation") }),
                                    )
                                }
                            },
                            topChrome = { DesktopModeTabs(true, {}, reducedMotion = true) },
                        ),
                    )
                }
            }
        }
        fun tagged(id: String) = nodes(scene).first { it.config.getOrNull(SemanticsProperties.TestTag) == id }
        fun render() {
            repeat(6) { scene.render(0).close() }
        }
        try {
            render()
            tagged("top_settings").config[SemanticsActions.OnClick].action!!.invoke()
            render()
            assertThat(tagged("settings_search").boundsInRoot.width).isGreaterThan(0f)
            screenshot(scene, "workspace-settings")
            tagged("settings_open_runtime").config[SemanticsActions.OnClick].action!!.invoke()
            render()
            assertThat(tagged("settings_run_mode").boundsInRoot.width).isGreaterThan(0f)
            tagged("settings_back").config[SemanticsActions.OnClick].action!!.invoke()
            render()
            val home = nodes(scene).first { "Пульт" in texts(it) && it.config.getOrNull(SemanticsActions.OnClick) != null }
            home.config[SemanticsActions.OnClick].action!!.invoke()
            render()
            assertThat(nodes(scene).flatMap(::texts)).contains("Правила устройства")
            assertThat(intents).isEmpty()
        } finally {
            scene.close()
            controller.close()
            directory.toFile().deleteRecursively()
        }
    }

    @Test
    fun atlasSessionStates() {
        val saved = NetworkPolicy()
        val on = ExpertUiState(
            saved, administrator = true, desiredEnabled = true, reducedMotion = true,
            phase = ExpertPhase.RUNNING, tunnelHealth = ExpertTunnelHealth.HEALTHY, appliedRevision = saved.revision
        )
        val cases = mapOf(
            "ready" to on,
            "starting" to on.copy(phase = ExpertPhase.STARTING),
            "checking" to on.copy(tunnelHealth = ExpertTunnelHealth.PENDING),
            "timeout" to on.copy(tunnelHealth = ExpertTunnelHealth.ERROR, networkReason = "Проверка пути не получила ответа"),
            "applying" to on.copy(phase = ExpertPhase.APPLYING, tunnelHealth = ExpertTunnelHealth.PENDING),
            "offline" to on.copy(tunnelHealth = ExpertTunnelHealth.PENDING, networkReason = "Исходная сеть недоступна"),
            "stopping" to on.copy(phase = ExpertPhase.STOPPING, desiredEnabled = false),
            "stopFailed" to on.copy(
                phase = ExpertPhase.FAILED, desiredEnabled = false,
                networkReason = "Остановка туннеля не подтверждена"
            ),
        )
        for ((key, state) in cases) {
            val scene = ImageComposeScene(1440, 900, Density(1f)) {
                MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                    DesktopExpert(state, {})
                }
            }
            try {
                screenshot(scene, "atlas-expert-$key")
                val headline = if (key == "stopFailed") {
                    "Остановка туннеля не подтверждена"
                } else if (key == "offline") {
                    "Туннель включён · ждём сеть"
                } else {
                    ExpertPult.headline(state.pultStatus)
                }
                assertThat(nodes(scene).flatMap(::texts)).contains(headline)
            } finally {
                scene.close()
            }
        }
    }

    @Test
    fun `workspace navigation stays inside the window and never starts networking`() {
        listOf(1040 to 760, 1440 to 900).forEach { (width, height) ->
            val intents = mutableListOf<ExpertIntent>()
            val modes = mutableListOf<Boolean>()
            val scene = ImageComposeScene(width, height, Density(1f)) {
                MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                    Surface(color = desktopColors.background, contentColor = desktopColors.onBackground) {
                        DesktopExpert(
                            ExpertUiState(NetworkPolicy(), administrator = true, reducedMotion = true),
                            intents::add,
                            chrome = DesktopExpertChrome(
                                topChrome = { DesktopModeTabs(true, modes::add, reducedMotion = true) },
                            ),
                        )
                    }
                }
            }
            try {
                screenshot(scene, "workspace-$width-overview")
                // Sidebar flush to window top (same nesting as VPN): brand sits above the mode-tab strip height.
                val brand = nodes(scene).first { "для Windows" in texts(it) }
                assertThat(brand.boundsInRoot.top).isAtMost(40f)
                val vpnTab = nodes(scene).first { "VPN" in texts(it) && it.config.getOrNull(SemanticsActions.OnClick) != null }
                assertThat(vpnTab.boundsInRoot.left).isAtLeast(196f)
                val heading = nodes(scene).first { "Правила устройства" in texts(it) }
                assertThat(heading.boundsInRoot.left).isAtLeast(218f)
                assertThat(heading.boundsInRoot.right).isAtMost(width - 22f)
                listOf("Схема", "Проверка пути", "Пульт", "Выходы", "Диагностика", "Защита и DNS").forEach { title ->
                    val inMenu = title == "Защита и DNS" && openExpertNavigation(scene)
                    val navigation = nodes(scene).first {
                        (
                            title in texts(it) ||
                                title == "Выходы" &&
                                it.config.getOrNull(SemanticsProperties.TestTag) == "expert_exits_open"
                            ) &&
                            it.config.getOrNull(SemanticsActions.OnClick) != null
                    }
                    assertThat(navigation.boundsInRoot.left).isAtLeast(if (inMenu) 0f else 196f)
                    assertThat(navigation.boundsInRoot.right).isAtMost(width.toFloat())
                    navigation.config[SemanticsActions.OnClick].action!!.invoke()
                    screenshot(scene, "workspace-$width-${title.hashCode()}")
                }
                vpnTab.config[SemanticsActions.OnClick].action!!.invoke()
                assertThat(modes).containsExactly(false)
                assertThat(intents).isEmpty()
            } finally {
                scene.close()
            }
        }
    }

    @Test
    fun `stopped intermediary does not claim ordinary internet when persistent guard is enabled`() {
        val scene = ImageComposeScene(1180, 760, Density(1f, 1.25f)) {
            MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                Surface(color = desktopColors.background, contentColor = desktopColors.onBackground) {
                    DesktopExpert(
                        ExpertUiState(
                            NetworkPolicy(), reducedMotion = true,
                            protection = ExpertProtection(systemGuardEnforced = true)
                        ),
                        {},
                    )
                }
            }
        }
        try {
            screenshot(scene, "workspace-scaled-guard")
            assertThat(nodes(scene).any { "Выключено" in texts(it) }).isTrue()
            assertThat(nodes(scene).any { "Защита Windows блокирует обычный выход" in texts(it) }).isTrue()
            assertThat(nodes(scene).any { "Сеть работает как обычно" in texts(it) }).isFalse()
        } finally {
            scene.close()
        }
    }

    @Test
    fun workspaceLoadingHidesSchemaUntilReady() {
        val scene = ImageComposeScene(1040, 720, Density(1f)) {
            MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                DesktopExpert(
                    ExpertUiState(NetworkPolicy(), administrator = true, reducedMotion = true, workspaceReady = false),
                    {},
                )
            }
        }
        try {
            repeat(2) { scene.render(0).close() }
            val all = nodes(scene).flatMap { texts(it) }
            assertThat(all).contains("Читаем настройки и конфиги…")
            assertThat(all.any { "Добавить правило" in it }).isFalse()
        } finally {
            scene.close()
        }
    }

    @Test
    fun workspaceFailShowsOneBannerNotDualGap() {
        // Live beta6 bug: refreshInventory catch set both error and workspaceError → two red banners
        // and a huge empty Box(weight(1f), Center) between them.
        val scene = ImageComposeScene(1040, 720, Density(1f)) {
            MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                DesktopExpert(
                    ExpertUiState(
                        NetworkPolicy(), administrator = true, reducedMotion = true,
                        workspaceReady = false,
                        workspaceError = "Не удалось прочитать рабочую область.",
                        error = "Не удалось прочитать рабочую область.",
                    ),
                    {},
                )
            }
        }
        try {
            screenshot(scene, "workspace-fail-one-banner")
            val all = nodes(scene).flatMap { texts(it) }
            val joined = all.joinToString("\n")
            assertThat(joined).contains("Повторить")
            assertThat(joined).contains("Не удалось прочитать рабочую область")
            val operationBanners = all.count { it == "Операция не завершена" }
            val workspaceBanners = all.count { it == "Рабочая область не загрузилась" }
            assertThat(operationBanners + workspaceBanners).isEqualTo(1)
            assertThat(joined).doesNotContain("ещё загружается")
        } finally {
            scene.close()
        }
    }

    @Test
    fun workspaceErrorOffersRetryInsteadOfStillLoading() {
        val scene = ImageComposeScene(1040, 720, Density(1f)) {
            MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                DesktopExpert(
                    ExpertUiState(
                        NetworkPolicy(), administrator = true, reducedMotion = true,
                        workspaceReady = false, workspaceError = "Файл схемы повреждён",
                    ),
                    {},
                )
            }
        }
        try {
            repeat(2) { scene.render(0).close() }
            val all = nodes(scene).flatMap { texts(it) }.joinToString("\n")
            assertThat(all).contains("Рабочая область не загрузилась")
            assertThat(all).contains("Файл схемы повреждён")
            assertThat(all).contains("Повторить")
            assertThat(all).doesNotContain("ещё загружается")
        } finally {
            scene.close()
        }
    }

    private fun screenshot(scene: ImageComposeScene, name: String) {
        repeat(3) { scene.render(0).close() }
        scene.render(0).use { image ->
            val bytes = requireNotNull(image.encodeToData(EncodedImageFormat.PNG)).use { it.bytes }
            File("build/expert-ui-review").apply { mkdirs() }.resolve("$name.png").writeBytes(bytes)
            recordFrame("$name.png", scene)
        }
    }

    private fun nodes(scene: ImageComposeScene): List<SemanticsNode> {
        fun flatten(node: SemanticsNode): List<SemanticsNode> = listOf(node) + node.children.flatMap(::flatten)
        return scene.semanticsOwners.flatMap { flatten(it.rootSemanticsNode) }
    }

    private fun texts(node: SemanticsNode): List<String> =
        node.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text }
}
