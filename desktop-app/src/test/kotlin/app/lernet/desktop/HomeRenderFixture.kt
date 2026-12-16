package app.lernet.desktop

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import app.lernet.review.recordFrame
import java.io.File
import org.jetbrains.skia.EncodedImageFormat

/** Mockup 03 / 10 on Windows: permanent config column, round button in the centre, cards with real data only. */
@OptIn(ExperimentalComposeUiApi::class)
internal abstract class HomeRenderFixture {
    protected fun sample(): StoredState {
        fun profile(id: String, name: String, group: String?) = StoredProfile(
            id, name, "VLESS",
            listOf(
                StoredOutbound(
                    "o-$id", "proxy", "vless",
                    """{"type":"vless","tag":"proxy","server":"$id.example.net","server_port":443,""" +
                        """"uuid":"00000000-0000-4000-8000-000000000000"}"""
                )
            ),
            "o-$id", groupId = group
        )
        return StoredState(
            groups = listOf(StoredGroup("work", "Работа", autoSwap = true), StoredGroup("home", "Дом")),
            profiles = listOf(
                profile("nl", "Нидерланды", "work"), profile("de", "Германия", "work"),
                profile("fi", "Финляндия", "home"), profile("solo", "Личный", null)
            ),
            rules = listOf(
                StoredRule("r1", "grp_work", sortIndex = 0, title = "Рабочие сайты", domainSuffixes = listOf("corp.example")),
                StoredRule(
                    "r2",
                    "grp_work",
                    sortIndex = 1,
                    title = "Банки напрямую",
                    action = "DIRECT",
                    domainSuffixes = listOf("bank.example")
                ),
                StoredRule("r3", "grp_work", sortIndex = 2, title = "Telegram с телефона", apps = listOf("org.telegram.messenger")),
            ),
            selectedProfileId = "nl",
        )
    }

    protected fun theme(content: @Composable () -> Unit) = @Composable {
        MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
            Surface(color = desktopColors.background, contentColor = desktopColors.onBackground) { content() }
        }
    }

    protected fun settle(scene: ImageComposeScene) = repeat(5) {
        Snapshot.sendApplyNotifications()
        scene.render().close()
    }

    protected fun nodeWithTag(scene: ImageComposeScene, tag: String): SemanticsNode {
        fun find(node: SemanticsNode): SemanticsNode? = if (node.config.getOrNull(SemanticsProperties.TestTag) == tag) {
            node
        } else {
            node.children.firstNotNullOfOrNull(::find)
        }
        val node = scene.semanticsOwners.firstNotNullOfOrNull { find(it.rootSemanticsNode) }
        return checkNotNull(node) { tag }
    }

    protected fun clickTag(scene: ImageComposeScene, tag: String) {
        nodeWithTag(scene, tag).config[SemanticsActions.OnClick].action!!.invoke()
        settle(scene)
    }

    protected fun shot(scene: ImageComposeScene, name: String) {
        var t = 0L
        repeat(4) {
            scene.render(t).close()
            t += 500_000_000L
        }
        scene.render(t).use { image ->
            val bytes = requireNotNull(image.encodeToData(EncodedImageFormat.PNG)).use { it.bytes }
            File("build/expert-ui-review").apply { mkdirs() }.resolve("$name.png").writeBytes(bytes)
            recordFrame("$name.png", scene)
        }
    }

    protected fun texts(scene: ImageComposeScene): List<String> {
        fun flatten(node: SemanticsNode): List<SemanticsNode> = listOf(node) + node.children.flatMap(::flatten)
        return scene.semanticsOwners.flatMap { flatten(it.rootSemanticsNode) }
            .flatMap { it.config.getOrNull(SemanticsProperties.Text).orEmpty().map { t -> t.text } }
    }
}
