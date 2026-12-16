package app.lernet.ui.home

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.inspector.WindowInspector
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import app.lernet.config.model.FolderBoost
import app.lernet.config.model.FolderConnection
import app.lernet.config.model.Group
import app.lernet.config.model.NormalizedOutbound
import app.lernet.config.model.Profile
import app.lernet.config.model.ProfileSource
import app.lernet.review.recordFrame
import java.io.File
import org.junit.Rule
import org.robolectric.annotation.Config

/** A new activity and fresh two-exit library per test. */
abstract class HomeScreenFixture {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()

    protected fun capture(name: String, dialog: Boolean = false) = ui.runOnIdle {
        val window = ui.activity.window.decorView
        val view = if (dialog) {
            WindowInspector.getGlobalWindowViews().last {
                it.isShown && it !== window && it.width > 0 && it.height > 0
            }
        } else {
            window
        }
        val image = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        try {
            view.draw(Canvas(image))
            recordFrame(name, view)
            File("build/reports/ui").apply { mkdirs() }.resolve("$name.png").outputStream().use {
                check(image.compress(Bitmap.CompressFormat.PNG, 100, it))
            }
        } finally {
            image.recycle()
        }
    }

    protected fun database(): HomeUiState {
        val members = listOf("de" to "Германия", "nl" to "Нидерланды").map { (id, name) ->
            val outbound = NormalizedOutbound(
                id, "proxy", "vless",
                """{"type":"vless","tag":"proxy","server":"$id.example","server_port":443,"uuid":"00000000-0000-4000-8000-000000000000"}""",
            )
            Profile(id, name, 0, 0, ProfileSource.VLESS, id, listOf(outbound), null, null)
        }
        val folder = Group(
            "base", "База", members.map { it.id }, autoFailover = true,
            connection = FolderConnection(boost = FolderBoost(enabled = true))
        )
        val home = HomeUiState(
            profiles = members, groups = listOf(folder),
            activeProfile = members.first(), engineAvailable = true, loading = false
        )
        return home.copy(settings = home.settings.copy(selectedFolderId = folder.id))
    }
}
