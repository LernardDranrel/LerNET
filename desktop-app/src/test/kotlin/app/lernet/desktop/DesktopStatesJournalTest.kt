package app.lernet.desktop

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.lernet.review.recordFrame
import com.google.common.truth.Truth.assertThat
import java.io.File
import java.nio.file.Files
import org.jetbrains.skia.EncodedImageFormat
import org.junit.Test

@OptIn(ExperimentalComposeUiApi::class)
internal class DesktopStatesJournalTest : DesktopStatesFixture() {
    @Test
    fun journalSelectionUsesOneCloseAndReturnsToTheRequest() {
        val controller = DesktopController(DesktopStore(Files.createTempDirectory("lernet-inspector-journal")))
        val history = listOf(
            LiveConnection(
                "a", "office.example", "192.0.2.1:443", "", "rule", listOf("direct"),
                20, 40, "", "tcp"
            )
        )
        try {
            for (width in listOf(760, 1440)) {
                val docked = width == 1440
                val expanded = mutableStateOf(false)
                val host = DesktopInspectorHost { expanded.value = true }
                val scene = ImageComposeScene(
                    width, 830, Density(1f),
                    content = theme {
                        CompositionLocalProvider(LocalDesktopInspector provides host) {
                            Row(Modifier.fillMaxSize()) {
                                Column(Modifier.weight(1f)) {
                                    Diagnostics(
                                        TunnelSnapshot(TunnelStatus.RUNNING),
                                        CoreDiagnostics(connections = history),
                                        history,
                                        controller
                                    )
                                }
                                DesktopInspector(
                                    "Сеанс",
                                    emptyList(),
                                    InspectionActions(null),
                                    expanded.value,
                                    { expanded.value = false },
                                    docked,
                                    320.dp,
                                )
                            }
                        }
                    }
                )
                fun render() = repeat(6) {
                    Snapshot.sendApplyNotifications()
                    scene.render().close()
                }
                fun actions(text: String) = nodes(scene).filter { node ->
                    node.config.getOrNull(SemanticsActions.OnClick) != null &&
                        node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { text in it.text }
                }
                try {
                    render()
                    val caller = actions("office.example").single()
                    caller.config[SemanticsActions.RequestFocus].action!!.invoke()
                    render()
                    caller.config[SemanticsActions.OnClick].action!!.invoke()
                    render()
                    val close = actions("Закрыть").single()
                    assertThat(close.config.getOrNull(SemanticsProperties.TestTag) == "panel_close").isEqualTo(!docked)
                    close.config[SemanticsActions.OnClick].action!!.invoke()
                    render()
                    assertThat(actions("Закрыть")).isEmpty()
                    assertThat(actions("office.example").single().config.getOrNull(SemanticsProperties.Focused)).isTrue()
                } finally {
                    scene.close()
                }
            }
        } finally {
            controller.close()
        }
    }

    @Test
    fun journalWithRows() {
        val dir = Files.createTempDirectory("lernet-journal")
        DesktopStore(dir).save(sample())
        val controller = DesktopController(DesktopStore(dir))
        val now = System.currentTimeMillis()
        val history = listOf(
            LiveConnection(
                "1", "mail.corp.example", "10.0.0.1:443", "chrome.exe", "rule", listOf("proxy"),
                12_000, 480_000, "", "tcp", lastSeenAt = now
            ),
            LiveConnection(
                "2", "bank.example", "10.0.0.2:443", "msedge.exe", "rule", listOf("direct"), 3_000, 52_000, "", "tcp",
                lastSeenAt = now - 4_000
            ),
            LiveConnection(
                "3", "ads.example", "10.0.0.3:443", "Telegram.exe", "rule", listOf("block"), 0, 0, "", "tcp",
                active = false, lastSeenAt = now - 9_000
            ),
            LiveConnection(
                "4", "api.example", "10.0.0.4:443", "", "final", listOf("proxy"), 900, 4_100, "", "udp",
                lastSeenAt = now - 15_000
            ),
        )
        val scene = ImageComposeScene(
            1180, 760, Density(1f),
            content = theme {
                Column(Modifier.fillMaxSize().padding(22.dp)) {
                    Diagnostics(
                        TunnelSnapshot(TunnelStatus.RUNNING), CoreDiagnostics(connections = history), history, controller,
                        initialSelectedId = "1"
                    )
                }
            }
        )
        try {
            var t = 0L
            repeat(3) {
                scene.render(t).close()
                t += 500_000_000L
            }
            scene.render(t).use { image ->
                val bytes = requireNotNull(image.encodeToData(EncodedImageFormat.PNG)).use { it.bytes }
                File("build/ux-states").apply { mkdirs() }.resolve("win-journal-rows.png").writeBytes(bytes)
                recordFrame("win-journal-rows.png", scene)
            }
            val all = texts(scene)
            assertThat(all).contains("mail.corp.example")
            // «TCP» допустим только в карточке выбранной строки (как «Вид связи» на телефоне), не в самом списке.
            assertThat(all).contains("Вид связи")
            listOf("Exception", "null.").forEach { word -> assertThat(all.filter { word in it }).isEmpty() }
        } finally {
            scene.close()
            controller.close()
        }
    }
}
