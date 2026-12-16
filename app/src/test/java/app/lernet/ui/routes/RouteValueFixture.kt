package app.lernet.ui.routes

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.inspector.WindowInspector
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.Density
import app.lernet.review.recordFrame
import app.lernet.ui.theme.LerNetTheme
import java.io.File
import org.junit.Rule
import org.robolectric.annotation.Config

abstract class RouteValueFixture {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()
    protected fun capture(name: String) {
        ui.waitForIdle()
        ui.runOnUiThread {
            val activity = ui.activity.window.decorView
            val view = WindowInspector.getGlobalWindowViews().last {
                it !== activity && it.isShown && it.width > 0 && it.height > 0
            }
            val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            try {
                view.draw(Canvas(bitmap))
                recordFrame(name, view)
                check((0 until bitmap.height step 12).any { bitmap.getPixel(bitmap.width / 2, it) ushr 24 != 0 })
                val folder = File("build/reports/ui/routes").apply { mkdirs() }
                folder.resolve("$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            } finally {
                bitmap.recycle()
            }
        }
    }

    protected fun content(scale: Float = 1f, body: @Composable () -> Unit) {
        ui.setContent {
            CompositionLocalProvider(LocalDensity provides Density(1f, scale)) {
                LerNetTheme { Surface { Column(Modifier.verticalScroll(rememberScrollState())) { body() } } }
            }
        }
    }

    protected fun tag(value: String) = ui.onNodeWithTag(value)
    protected fun action(id: String) = tag(id).fetchSemanticsNode().config[SemanticsActions.OnClick].action!!
    protected fun click(value: String) = tag(value).performScrollTo().performClick()
    protected fun number(label: String, input: String) {
        ui.onNode(hasContentDescription(label) and hasSetTextAction()).performScrollTo().performTextReplacement(input)
    }
}
