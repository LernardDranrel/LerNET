package app.lernet.ui.audit

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.inspector.WindowInspector
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import app.lernet.config.model.Group
import app.lernet.config.model.Profile
import app.lernet.config.model.ProfileSource
import app.lernet.review.recordFrame
import app.lernet.ui.controls.InstrumentAppearance
import app.lernet.ui.nav.Dest
import app.lernet.ui.nav.LocalWorkspaceStatus
import app.lernet.ui.nav.SessionInspectorDrawer
import app.lernet.ui.nav.StripStatus
import app.lernet.ui.nav.StripTone
import app.lernet.ui.nav.VpnSectionBar
import app.lernet.ui.nav.WorkspaceFrame
import app.lernet.ui.nav.WorkspaceToolbar
import app.lernet.ui.theme.LerNetTheme
import java.io.File
import org.junit.Rule
import org.robolectric.annotation.Config

/** Isolated Android screens. Captures are saved to build/reports/ui/audit for visual review. */
abstract class ScreenFixture {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    protected fun profile(id: String, name: String) = Profile(
        id = id, name = name, createdAtEpochMs = 0, updatedAtEpochMs = 0, source = ProfileSource.VLESS,
        selectedOutboundId = "main", outbounds = emptyList(), subscriptionUrl = null, lastRefreshEpochMs = null,
    )
    protected val profiles = listOf(
        profile("nl", "Нидерланды"), profile("de", "Германия"), profile("fi", "Финляндия"), profile("us", "США"),
    )
    protected val groups = listOf(Group("work", "Работа", listOf("nl", "de")))

    internal fun show(
        dest: Dest,
        scale: Int = 100,
        session: (@Composable () -> StripStatus)? = null,
        secondary: () -> Boolean = { true },
        content: @Composable () -> Unit
    ) {
        rule.setContent {
            LerNetTheme {
                InstrumentAppearance(scale, false) {
                    SessionInspectorDrawer("Проверка пути", emptyList(), {}) {
                        CompositionLocalProvider(
                            LocalWorkspaceStatus provides
                                (session?.invoke() ?: StripStatus("Отключено", StripTone.OFF))
                        ) {
                            WorkspaceFrame(secondary(), true, header = {
                                WorkspaceToolbar(false, {}, null, {}, {}, {})
                            }, footer = { VpnSectionBar(dest, true) {} }) { content() }
                        }
                    }
                }
            }
        }
    }

    protected fun shot(name: String, dialog: Boolean = false) {
        val file = File("build/reports/ui/audit/$name.png")
        file.parentFile?.mkdirs()
        rule.waitForIdle()
        rule.runOnIdle {
            val activity = rule.activity.window.decorView
            val view = if (dialog) {
                WindowInspector.getGlobalWindowViews().last {
                    it !== activity && it.isShown && it.width > 0 && it.height > 0
                }
            } else {
                activity
            }
            val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            view.draw(Canvas(bitmap))
            recordFrame(file.name, view)
            file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            bitmap.recycle()
        }
    }

    protected fun SemanticsNodeInteraction.assertExistsCompat() {
        assertExists()
    }
}
