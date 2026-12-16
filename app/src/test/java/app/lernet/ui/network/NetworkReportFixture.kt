package app.lernet.ui.network

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.inspector.WindowInspector
import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import app.lernet.review.recordFrame
import java.io.File
import org.junit.Rule
import org.robolectric.annotation.Config

/** Detached Compose fixture. No VPN, collector or external requests. */
abstract class NetworkReportFixture {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    protected val snapshot = AndroidNetworkCollector {
        listOf(
            AndroidNetworkRecord(
                "fixture-wifi", "wlan0", listOf("Wi-Fi"), true, true, true, false, false,
                listOf("192.0.2.10/24"), listOf("1.1.1.1"), listOf(AndroidRoute("0.0.0.0/0", "192.0.2.1", 1)), 1500, "Не указан", "Активен"
            )
        )
    }.collect { 1000L }

    protected fun requestByLabel(text: String) = rule.onNodeWithText(text)
        .fetchSemanticsNode().config[SemanticsActions.OnClick].action!!

    protected fun openPage(id: String, frame: String? = null) {
        val chapter = if (id.startsWith("source-") && id != "sources") "Путь" else "История"
        rule.onNodeWithTag("report-chapter-$chapter").performTouchInput { click(center) }
        frame?.let { capture(it, dialog = true) }
        rule.onNodeWithTag("report-page-$id").assertIsDisplayed().performTouchInput { click(center) }
    }

    protected fun capture(name: String, dialog: Boolean = false, inspect: (Bitmap) -> Unit = {}) {
        val file = File("build/reports/ui/$name")
        file.parentFile?.mkdirs()
        rule.runOnIdle {
            val view = if (dialog) {
                WindowInspector.getGlobalWindowViews().last {
                    it.isShown && it.width > 0 && it.height > 0 && it !== rule.activity.window.decorView
                }
            } else {
                rule.activity.window.decorView
            }
            val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            view.draw(Canvas(bitmap))
            recordFrame(name, view)
            file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            inspect(bitmap)
            bitmap.recycle()
        }
    }
}
