package app.lernet.ui.expert

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.view.inspector.WindowInspector
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import app.lernet.config.transfer.TransferBundle
import app.lernet.review.recordFrame
import app.lernet.routing.ConditionBlock
import app.lernet.routing.ConditionKind
import app.lernet.routing.RuleConditions
import app.lernet.ui.theme.LerNetTheme
import java.io.File
import org.junit.Rule
import org.robolectric.annotation.Config

/** Isolated UI fixture. It never creates LerNetApp, a service, a native engine or a network request. */
abstract class ExpertScreenFixture {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    protected val bundle = TransferBundle(scope = "all", groups = emptyList(), profiles = emptyList(), rules = emptyList())

    protected fun host(value: String) = RuleConditions(blocks = listOf(ConditionBlock(ConditionKind.DOMAIN, listOf(value))))

    protected fun capture(name: String, dialog: Boolean = false) {
        val file = File("build/reports/ui/$name")
        file.parentFile?.mkdirs()
        rule.runOnIdle {
            val activityView = rule.activity.window.decorView
            val windows = WindowInspector.getGlobalWindowViews().filter {
                it.visibility == View.VISIBLE &&
                    it.width in 1..8192 &&
                    it.height in 1..8192 &&
                    it.width.toLong() * it.height <= 32_000_000
            }
            val view = if (dialog) {
                requireNotNull(windows.lastOrNull { it !== activityView }) {
                    "Dialog capture must draw its actual visible window"
                }
            } else {
                activityView
            }
            val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            view.draw(Canvas(bitmap))
            recordFrame(name, view)
            file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            bitmap.recycle()
        }
    }

    @Composable
    protected fun FixtureTheme(content: @Composable () -> Unit) {
        LerNetTheme {
            Surface(
                color = MaterialTheme.colorScheme.background,
                contentColor = MaterialTheme.colorScheme.onBackground,
            ) { content() }
        }
    }
}
