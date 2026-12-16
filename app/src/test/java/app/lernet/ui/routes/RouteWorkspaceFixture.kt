package app.lernet.ui.routes

import android.app.Dialog
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.lifecycle.SavedStateHandle
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.lernet.config.db.LerNetDatabase
import app.lernet.config.repo.ConfigRepository
import app.lernet.config.transfer.TransferBundle
import app.lernet.config.transfer.TransferGroup
import app.lernet.config.transfer.TransferOutbound
import app.lernet.config.transfer.TransferProfile
import app.lernet.config.transfer.TransferRule
import app.lernet.di.AppModule
import app.lernet.engine.ConnectionController
import app.lernet.engine.UnavailableBoxEngine
import app.lernet.review.recordFrame
import com.google.common.truth.Truth.assertThat
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog

abstract class RouteWorkspaceFixture {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    protected fun withRouteDatabase(test: (LerNetDatabase, ConfigRepository, CoroutineScope) -> Unit) {
        val database = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), LerNetDatabase::class.java).build()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            test(database, AppModule.repository(database), scope)
        } finally {
            scope.cancel()
            database.close()
        }
    }

    protected fun withNamedRoutes(
        inFolder: Boolean = false,
        transferred: TransferRule? = null,
        empty: Boolean = false,
        test: (RouteEditorViewModel, ConfigRepository) -> Unit,
    ) = withRouteDatabase { _, repo, scope ->
        val controller = ConnectionController(UnavailableBoxEngine(), scope)
        val exit = TransferOutbound("socks", "proxy", "socks", """{"type":"socks","server":"127.0.0.1","server_port":10028}""")
        val owner = "main"
        runBlocking {
            repo.archives.restoreExact(
                TransferBundle(
                    scope = "all",
                    profiles = listOf(TransferProfile(owner, "Маршруты", "JSON_PASTE", listOf(exit), exit.id)),
                    groups = if (inFolder) listOf(TransferGroup("vault", "Архив", listOf(owner), false)) else emptyList(),
                    rules = if (empty) {
                        emptyList()
                    } else {
                        listOf(
                            transferred ?: TransferRule(
                                "service", owner, sortIndex = 0, action = "proxy", title = "Работа",
                                domains = listOf("private.example"), pipeName = "Офис"
                            ),
                            TransferRule(
                                "other", owner, sortIndex = 1, action = "direct", title = "Выход",
                                domains = listOf("other.example")
                            ),
                            TransferRule(
                                "more", owner, sortIndex = 2, action = "block", title = "Выход",
                                domains = listOf("more.example")
                            ),
                            TransferRule("else", owner, sortIndex = 3, action = "proxy")
                        )
                    }
                )
            )
        }
        val model = RouteEditorViewModel(SavedStateHandle(mapOf("profileId" to owner)), repo, controller)
        awaitDatabase { !model.state.value.loading }
        if (!inFolder) assertThat(model.state.value.saved).isTrue()
        test(model, repo)
    }

    protected fun captureDialog(name: String, window: Dialog? = null) {
        rule.waitForIdle()
        rule.runOnUiThread {
            val dialog = window ?: requireNotNull(ShadowDialog.getLatestDialog())
            check(dialog.isShowing)
            val view = requireNotNull(dialog.window).decorView
            val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            try {
                view.draw(Canvas(bitmap))
                recordFrame("$name.png", view)
                val file = File("build/reports/ui/$name.png")
                file.parentFile?.mkdirs()
                file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            } finally {
                bitmap.recycle()
            }
        }
    }

    protected fun awaitDatabase(ready: () -> Boolean) {
        rule.waitUntil(15_000) {
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            ready()
        }
    }

    protected fun capture(name: String, navigationDescription: Int) {
        rule.waitForIdle()
        val navigation = rule.onNodeWithContentDescription(rule.activity.getString(navigationDescription))
            .assertIsDisplayed().fetchSemanticsNode().boundsInWindow
        rule.runOnIdle {
            val view = rule.activity.window.decorView
            val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            try {
                view.draw(Canvas(bitmap))
                recordFrame("android-$name.png", view)
                val file = File("build/reports/ui/android-$name.png")
                file.parentFile?.mkdirs()
                file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
                val xRange = navigation.left.toInt() until navigation.right.toInt()
                val yRange = navigation.top.toInt() until navigation.bottom.toInt()
                val background = bitmap.getPixel(xRange.first, yRange.first)
                assertThat(yRange.any { y -> xRange.any { x -> bitmap.getPixel(x, y) != background } }).isTrue()
            } finally {
                bitmap.recycle()
            }
        }
    }
}
