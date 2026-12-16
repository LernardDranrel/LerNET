package app.lernet.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.pointer.PointerButtons
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import app.lernet.engine.policy.EdgeLight
import app.lernet.engine.policy.EdgeLink
import app.lernet.engine.policy.QuickFeedback
import app.lernet.engine.policy.QuickResult
import app.lernet.engine.policy.edgeLights
import app.lernet.review.recordFrame
import app.lernet.ui.controls.CassetteControls
import app.lernet.ui.controls.CassetteReading
import app.lernet.ui.controls.CassetteSource
import app.lernet.ui.controls.InstrumentAppearance
import app.lernet.ui.controls.LightGuide
import app.lernet.ui.controls.ProfileSelector
import app.lernet.ui.controls.QuickConnectionPanel
import app.lernet.ui.controls.QuickPanelActions
import app.lernet.ui.controls.QuickPanelReading
import app.lernet.ui.controls.QuickSource
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import java.io.File
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.jetbrains.skia.EncodedImageFormat
import org.junit.Test

@OptIn(ExperimentalComposeUiApi::class)
class LightGuideQuickTest : LightGuideFixture() {
    @Test
    fun aNewSessionWithTheSameCassettesUsesTheLatestRenderedChoice() {
        val session = mutableStateOf(1)
        val rows = listOf(QuickSource("a", "Основной"), QuickSource("b", "Резерв"))
        val picked = mutableListOf<Int>()
        val window = scene(370, 460) {
            val shown = session.value
            val reading = QuickPanelReading("Подключено", "Сеанс $shown", null, EdgeLink.HEALTHY)
            QuickConnectionPanel(
                reading,
                rows,
                QuickPanelActions(pick = { picked += shown }, close = {}),
            )
        }
        fun review(frame: Long) {
            Snapshot.sendApplyNotifications()
            capture(window, frame)
        }
        try {
            review(0)
            review(350)
            session.value = 2
            review(700)
            review(1050)
            check(
                nodes(window, merged = false).any {
                    it.config.getOrNull(SemanticsProperties.Text)?.any { text -> text.text == "Сеанс 2" } == true
                }
            )
            check(tag(window, "quick_profile_b").config[SemanticsActions.OnClick].action!!.invoke())
            assertThat(picked).containsExactly(2)
        } finally {
            window.close()
        }
    }

    @Test
    @OptIn(InternalComposeUiApi::class)
    fun shortcutSearchBeforeTheFirstClickAndEscapeLeaveTheCurrentSourceAlone() {
        var closed = 0
        val window = scene(370, 460) {
            QuickConnectionPanel(
                QuickPanelReading("Подключено", null, "Резерв", EdgeLink.HEALTHY),
                listOf(QuickSource("a", "Основной")),
                QuickPanelActions(pick = { error("Unrequested choice") }, close = { closed++ }),
            )
        }
        var time = 0L
        fun frame() {
            Snapshot.sendApplyNotifications()
            capture(window, time)
            time += 350
        }
        fun press(key: Key, ctrl: Boolean = false) {
            window.sendKeyEvent(KeyEvent(key = key, type = KeyEventType.KeyDown, isCtrlPressed = ctrl))
            window.sendKeyEvent(KeyEvent(key = key, type = KeyEventType.KeyUp, isCtrlPressed = ctrl))
            frame()
            frame()
        }
        fun searching() = nodes(window, merged = false).any {
            it.config.getOrNull(SemanticsProperties.TestTag) == "quick_search"
        }
        try {
            frame()
            frame()
            assertThat(searching()).isFalse()
            press(Key.F, ctrl = true)
            assertThat(searching()).isTrue()
            press(Key.Escape)
            assertThat(searching()).isFalse()
            assertThat(closed).isEqualTo(0)
            press(Key.Escape)
            assertThat(closed).isEqualTo(1)
        } finally {
            window.close()
        }
    }

    @Test
    @OptIn(InternalComposeUiApi::class)
    fun aLongSiblingNumberAndTheRefusedChoiceRemainReadableInAShortWindow() {
        val label = "Санкт-Петербург · Междугородняя линия"
        val first = QuickSource("a", "$label · №1", group = "Работа")
        val second = QuickSource("b", "$label · №2", group = "Работа")
        val feedback = mutableStateOf<QuickFeedback?>(null)
        val picks = mutableListOf<String>()
        val window = scene(348, 496) {
            InstrumentAppearance(150, true) {
                QuickConnectionPanel(
                    QuickPanelReading("Подключено", null, "Резерв", EdgeLink.HEALTHY, feedback.value),
                    listOf(first, second),
                    QuickPanelActions(
                        pick = {
                            picks += it.id
                            feedback.value = QuickFeedback(it.name, QuickResult.Refused("Выход не отвечает"))
                        },
                        close = {},
                    ),
                )
            }
        }
        var time = 0L
        fun frame(name: String? = null) {
            Snapshot.sendApplyNotifications()
            val data = capture(window, time)
            time += 600L
            if (name != null) {
                File("build/reports/ui/quick").apply { mkdirs() }.resolve("$name.png").writeBytes(data)
                recordFrame("$name.png", window)
            }
        }
        fun complete(title: String) {
            val text = nodes(window, merged = false).first {
                it.config.getOrNull(SemanticsProperties.Text)?.any { value -> value.text == title } == true
            }
            val result = mutableListOf<TextLayoutResult>()
            check(text.config[SemanticsActions.GetTextLayoutResult].action!!.invoke(result))
            val layout = result.single()
            val measured = layout.multiParagraph
            assertWithMessage("$title · ${layout.size} / ${measured.width} × ${measured.height}, end ${layout.getLineRight(0)}")
                .that(layout.hasVisualOverflow).isFalse()
            assertThat(layout.isLineEllipsized(layout.lineCount - 1)).isFalse()
            assertThat(layout.getLineEnd(layout.lineCount - 1, visibleEnd = true)).isEqualTo(title.length)
        }
        try {
            frame()
            frame("windows-quick-siblings")
            complete(first.name)
            check(tag(window, "quick_search_open").config[SemanticsActions.OnClick].action!!.invoke())
            frame()
            val enter = tag(window, "quick_search").config[SemanticsActions.SetText].action!!
            check(enter(AnnotatedString("Работа №2")))
            frame("windows-quick-sibling-search")
            complete(second.name)
            window.sendKeyEvent(KeyEvent(key = Key.Enter, type = KeyEventType.KeyDown))
            window.sendKeyEvent(KeyEvent(key = Key.Enter, type = KeyEventType.KeyUp))
            frame()
            frame("windows-quick-sibling-refused")
            assertThat(picks).containsExactly("b")
            complete("Переход на «${second.name}»")
            complete("Сейчас · Резерв")
            check(tag(window, "quick_hide_notice").config[SemanticsActions.OnClick].action!!.invoke())
            frame()
            complete("Резерв")
            assertThat(nodes(window).none { it.config.getOrNull(SemanticsProperties.TestTag) == "quick_hide_notice" }).isTrue()
            check(tag(window, "quick_profile_b").config[SemanticsActions.OnClick].action!!.invoke())
            frame()
            complete("Выход не отвечает")
            assertThat(picks).containsExactly("b", "b")
        } finally {
            window.close()
        }
    }

    @Test fun quickPanelAndEdgeRenderAtTheirActualWindowSizes() {
        val dir = File("build/reports/ui/quick").apply { mkdirs() }
        val sources = listOf(QuickSource("office", "Работа", folder = true)) +
            (1..300).map {
                QuickSource(
                    "p$it", if (it == 1) "Основной" else "Дежурный резерв · регион $it",
                    group = "Работа", selected = it == 1
                )
            }
        val panel = scene(370, 500) {
            QuickConnectionPanel(
                QuickPanelReading("Нет ответа через VPN", "До сервера · 24 мс", "Основной", EdgeLink.LOST),
                sources,
                QuickPanelActions(pick = {}, close = {}),
            )
        }
        try {
            dir.resolve("windows-quick-library.png").writeBytes(capture(panel, 0))
            recordFrame("windows-quick-library.png", panel)
        } finally {
            panel.close()
        }
        for ((name, background) in listOf("light" to Color(0xFFF1EFEA), "dark" to LightGuide.background)) {
            val marker = scene(96, 116) {
                Box(Modifier.fillMaxSize().background(background), contentAlignment = Alignment.CenterStart) { EdgeMarker("Нет ответа") {} }
            }
            try {
                dir.resolve("windows-edge-$name.png").writeBytes(capture(marker, 0))
            } finally {
                marker.close()
            }
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun floatingMarkerReceivesPointerInputDuringItsFourSecondFade() = runTest {
        val dir = File("build/reports/ui/quick").apply { mkdirs() }
        val links = MutableStateFlow(EdgeLink.LOST)
        val light = mutableStateOf(EdgeLight.Hidden)
        edgeLights(links, flowOf(false)) { testScheduler.currentTime }.onEach { light.value = it }.launchIn(backgroundScope)
        var opens = 0
        val overlay = scene(96, 116) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.CenterStart) {
                if (light.value.visible) EdgeMarker("Нет ответа", light.value) { opens++ }
            }
        }
        try {
            for (ms in listOf(11_999L, 12_000L, 14_000L, 15_000L, 16_000L, 17_000L, 17_999L, 18_000L)) {
                advanceTimeBy(ms - testScheduler.currentTime)
                runCurrent()
                if (ms == 14_000L) {
                    links.value = EdgeLink.HEALTHY
                    runCurrent()
                }
                dir.resolve("windows-edge-$ms.png").writeBytes(capture(overlay, ms))
                recordFrame("windows-edge-$ms.png", overlay)
                if (ms == 16_000L) {
                    val point = Offset(24f, 58f)
                    overlay.sendPointerEvent(
                        PointerEventType.Press,
                        point,
                        timeMillis = ms + 480,
                        buttons = PointerButtons(isPrimaryPressed = true)
                    )
                    overlay.sendPointerEvent(PointerEventType.Release, point, timeMillis = ms + 510, buttons = PointerButtons())
                    capture(overlay, ms + 550)
                    assertThat(opens).isEqualTo(1)
                }
            }
        } finally {
            overlay.close()
        }
    }

    @Test fun exchangingAProfileAndFolderKeepsTheLastPrintedLabelOfTheOutgoingCassette() {
        data class Label(val id: String, val name: String, val detail: String, val folder: Boolean = false)
        val source = mutableStateOf(Label("a", "Первый черновик", "Исходная подпись"))
        val scene = scene(440, 290) {
            val label = source.value
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                ProfileSelector(
                    CassetteSource(
                        label.name,
                        subtitle = label.detail,
                        sourceId = label.id,
                        folder = label.folder,
                    ),
                    CassetteControls("Сменить", onChoose = {}),
                    reading = CassetteReading(latencyMs = if (label.folder) 31 else 12, verified = true),
                )
            }
        }
        var now = 0L
        fun advance(frames: Int) = repeat(frames) {
            Snapshot.sendApplyNotifications()
            now += 16_000_000L
            scene.render(now).close()
        }
        fun checkLabel(vararg expected: String) {
            val texts = nodes(scene, merged = false).flatMap { it.config.getOrNull(SemanticsProperties.Text).orEmpty() }.map { it.text }
            expected.forEach { assertThat(texts).contains(it) }
        }
        fun save(name: String) {
            scene.render(now).use { image ->
                val destination = File("build/cassette-label-review").apply { mkdirs() }.resolve("$name.png")
                requireNotNull(image.encodeToData(EncodedImageFormat.PNG)).use { destination.writeBytes(it.bytes) }
                recordFrame(destination.name, scene)
            }
        }
        try {
            advance(6)
            source.value = Label("a", "Офисный шлюз", "Папка · Студия")
            advance(3)
            checkLabel("КОНФИГ", "Офисный шлюз", "Папка · Студия", "12 мс")
            save("cassette-profile-seated")
            source.value = Label("group", "Работа", "По задержке", folder = true)
            advance(4)
            checkLabel("КОНФИГ", "Офисный шлюз", "Папка · Студия", "Смена…")
            save("cassette-profile-leaving")
            advance(4)
            save("cassette-profile-travel")
            advance(30)
            source.value = Label("group", "Работа и резерв", "По стабильности", folder = true)
            advance(3)
            checkLabel("ПАПКА", "Работа и резерв", "По стабильности", "31 мс")
            save("cassette-folder-seated")
            source.value = Label("a", "Офисный шлюз", "Папка · Студия")
            advance(4)
            checkLabel("ПАПКА", "Работа и резерв", "По стабильности", "Смена…")
            save("cassette-folder-leaving")
            advance(4)
            save("cassette-folder-travel")
            advance(30)
            checkLabel("КОНФИГ", "Офисный шлюз", "Папка · Студия", "12 мс")
        } finally {
            scene.close()
        }
    }

    @Test fun rapidCassetteChangesKeepTelemetryWithTheSeatedProfile() {
        val source = mutableStateOf(1)
        val reduced = mutableStateOf(false)
        val scene = scene(520, 270) {
            val id = source.value
            ProfileSelector(
                CassetteSource("Профиль $id", subtitle = "VLESS", sourceId = id.toString()),
                CassetteControls("Выбрать кассету", onChoose = {}),
                reading = CassetteReading(latencyMs = id * 17L, activeExit = "Выход $id", verified = true),
                reducedMotion = reduced.value,
            )
        }
        fun labels() = nodes(scene, merged = false).flatMap { it.config.getOrNull(SemanticsProperties.Text).orEmpty() }.map { it.text }
        fun telemetry() = nodes(scene, merged = false).single {
            it.config.getOrNull(SemanticsProperties.TestTag) == "source_telemetry"
        }.boundsInRoot
        fun frame(ms: Int) = scene.render(ms * 1_000_000L).close()
        try {
            for (ms in 0..96 step 16) frame(ms)
            val lcd = telemetry()
            val actions = nodes(scene).filter { it.config.contains(SemanticsActions.OnClick) }
            assertThat(actions.map { it.config.getOrNull(SemanticsProperties.TestTag) }).containsExactly("home_profile_change")
            assertThat(labels()).contains("17 мс")
            source.value = 2
            for (ms in 112..160 step 16) frame(ms)
            assertThat(labels()).contains("Смена…")
            assertThat(labels()).doesNotContain("34 мс")
            source.value = 3
            for (ms in 176..880 step 16) frame(ms)
            assertThat(labels()).containsAtLeast("Профиль 3", "51 мс", "Выход 3")
            assertThat(telemetry()).isEqualTo(lcd)
            reduced.value = true
            source.value = 4
            for (ms in 896..944 step 16) frame(ms)
            assertThat(labels()).containsAtLeast("Профиль 4", "68 мс", "Выход 4")
            assertThat(labels()).doesNotContain("Смена…")
        } finally {
            scene.close()
        }
    }
}
