package app.lernet.ui.expert

import android.app.Dialog
import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import app.lernet.review.recordFrame
import java.io.File
import org.junit.Rule
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog

abstract class DeviceDialogFixture {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    protected fun labelAction(text: String) = rule.onNodeWithText(text)
        .fetchSemanticsNode().config[SemanticsActions.OnClick].action!!

    protected fun tagAction(tag: String) = rule.onNodeWithTag(tag)
        .fetchSemanticsNode().config[SemanticsActions.OnClick].action!!

    protected fun capture(name: String, dialog: Dialog? = null) {
        rule.waitForIdle()
        rule.runOnUiThread {
            val showing = requireNotNull(dialog ?: ShadowDialog.getLatestDialog())
            check(showing.isShowing) { "Closed dialog for $name" }
            val view = requireNotNull(showing.window).decorView
            val image = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            view.draw(Canvas(image))
            recordFrame(name, view)
            check((0 until image.height step 12).any { row -> image.getPixel(image.width / 2, row) ushr 24 != 0 }) {
                "Empty dialog for $name"
            }
            val destination = File("build/reports/ui/$name.png")
            destination.parentFile?.mkdirs()
            destination.outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
            image.recycle()
        }
    }

    protected fun searchOffset(): Float {
        val top = rule.onNodeWithTag("choice_search").fetchSemanticsNode().boundsInWindow.top
        return rule.runOnIdle { top - checkNotNull(ShadowDialog.getLatestDialog().window).decorView.height / 2f }
    }
}
