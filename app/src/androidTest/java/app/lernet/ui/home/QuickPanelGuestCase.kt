package app.lernet.ui.home

import android.accessibilityservice.AccessibilityServiceInfo
import android.app.Instrumentation
import android.content.Intent
import android.content.res.Configuration
import android.view.KeyEvent
import android.view.Window
import android.view.accessibility.AccessibilityWindowInfo
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.lifecycle.viewModelScope
import androidx.room.Room
import app.lernet.LerNetApp
import app.lernet.LibraryMonitor
import app.lernet.config.db.LerNetDatabase
import app.lernet.config.repo.ConfigRepository
import app.lernet.config.transfer.TransferBundle
import app.lernet.config.transfer.TransferOutbound
import app.lernet.config.transfer.TransferProfile
import app.lernet.engine.ConnectionController
import app.lernet.engine.GuestGallery
import app.lernet.engine.GuestPanel
import app.lernet.engine.RunMode
import app.lernet.engine.UnavailableBoxEngine
import app.lernet.engine.policy.QuickResult
import app.lernet.engine.policy.VpnStatus
import app.lernet.settings.SettingsStore
import app.lernet.ui.controls.InstrumentAppearance
import app.lernet.ui.theme.LerNetTheme
import app.lernet.vpn.QuickPanelActivity
import java.io.File
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse

/** Change a saved mode under a visible notification panel. The two rows and the live status stay identical. */
internal class QuickPanelGuestCase(private val inst: Instrumentation) {
    private val app = inst.targetContext.applicationContext as LerNetApp
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val file = File(app.cacheDir, "panel-${UUID.randomUUID()}.preferences_pb")

    suspend fun run() {
        val db = Room.inMemoryDatabaseBuilder(app, LerNetDatabase::class.java).build()
        try {
            val result = withTimeout(60_000L) { exercise(db) }
            scope.coroutineContext.job.cancelAndJoin()
            withTimeout(10_000L) { freshRead(result) }
        } finally {
            scope.coroutineContext.job.cancelAndJoin()
            db.close()
            check(!file.exists() || file.delete())
        }
    }

    private fun cassette(id: String, name: String, port: Int): TransferProfile {
        val outbound = TransferOutbound(
            "exit-$id", "proxy", "socks",
            """{"type":"socks","tag":"proxy","server":"127.0.0.1","server_port":$port}""",
        )
        return TransferProfile(id, name, "JSON_PASTE", listOf(outbound), "exit-$id")
    }

    private suspend fun exercise(db: LerNetDatabase): String {
        val repository = ConfigRepository(
            db.profileDao(), db.outboundDao(), db.ruleNodeDao(), db.groupDao(), db.groupMemberDao(), database = db,
        )
        val disk = CoroutineScope(scope.coroutineContext + Dispatchers.IO)
        val store = SettingsStore(PreferenceDataStoreFactory.create(scope = disk) { file })
        store.setMode(RunMode.FULL_VPN)
        store.setReduceMotion(true)
        val bundle = TransferBundle(
            scope = "all", groups = emptyList(), rules = emptyList(), selectedProfileId = "first",
            profiles = listOf(cassette("first", "Основной", 32111), cassette("second", "Резерв", 32112)),
        )
        repository.archives.importCopy(bundle, onInitialSelection = { id, folder -> store.setActiveProfile(id, folder) })
        val controller = ConnectionController(UnavailableBoxEngine(), scope)
        val library = LibraryMonitor(repository, store, scope)
        val home = withContext(Dispatchers.Main.immediate) {
            HomeViewModel(app, repository, store, controller, app.expertCoordinator, app.subscriptions, library)
        }
        try {
            return openPanel(home, store)
        } finally {
            home.viewModelScope.coroutineContext.job.cancelAndJoin()
        }
    }

    private suspend fun openPanel(home: HomeViewModel, store: SettingsStore): String {
        val shelf = inst.startActivitySync(
            Intent(app, ComponentActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        ) as ComponentActivity
        try {
            inst.runOnMainSync {
                shelf.setContent {
                    val state = home.state.collectAsState().value
                    LerNetTheme {
                        InstrumentAppearance(100, true) {
                            HomeScreen(
                                state,
                                {},
                                HomeNavigation(
                                    HomeLibraryNavigation({}, onOpenConfig = {}),
                                    onOpenSettings = {},
                                    onOpenDiag = {},
                                ),
                                HomeReadings({}),
                            )
                        }
                    }
                }
            }
            val ready = home.state.first { !it.loading && it.activeProfile?.name == "Основной" }
            val expected = ready.profiles.single { it.name == "Резерв" }.id
            assertEquals(VpnStatus.OFF, ready.snapshot.vpnStatus)
            val quick = inst.startActivitySync(QuickPanelActivity.intent(app, choose = true)) as QuickPanelActivity
            try {
                choose(quick, home, store, expected)
                return expected
            } finally {
                inst.runOnMainSync { quick.finish() }
            }
        } finally {
            inst.runOnMainSync { shelf.finish() }
            inst.waitForIdleSync()
        }
    }

    private suspend fun choose(quick: QuickPanelActivity, home: HomeViewModel, store: SettingsStore, expected: String) {
        val revised = CompletableDeferred<Unit>()
        inst.runOnMainSync {
            quick.setContent {
                val state = home.state.collectAsState().value
                quick.Panel(home)
                SideEffect {
                    if (state.settings.mode == RunMode.PROXY) revised.complete(Unit)
                }
            }
        }
        val panel = GuestPanel(inst, GuestGallery.QUICK)
        panel.displayed("Основной")
        panel.displayed("Резерв")
        store.setMode(RunMode.PROXY)
        revised.await()
        inst.waitForIdleSync()
        panel.tap("Резерв")
        val response = home.quick.progress.feedback.first { it?.result != null }
        assertEquals(QuickResult.Selected, response?.result)
        panel.displayed("Выбрано для подключения · Резерв")
        panel.capture("quick-selected")
        filter(quick, panel)
        returnFromSearch(quick, panel)
        assertFalse(quick.isFinishing)
        assertEquals(expected, home.state.value.activeProfile?.id)
        assertEquals(VpnStatus.OFF, home.state.value.snapshot.vpnStatus)
    }

    private suspend fun filter(quick: QuickPanelActivity, panel: GuestPanel) {
        val automation = inst.uiAutomation
        val initial = checkNotNull(automation.serviceInfo).flags
        val flag = AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
        automation.serviceInfo = checkNotNull(automation.serviceInfo).apply { flags = initial or flag }
        fun keyboardWindow() = automation.windows.any { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD }
        try {
            panel.tap("Найти конфиг или папку")
            panel.enter("Конфиг или папка", "Осн")
            panel.displayed("Основной")
            // During a cold keyboard launch a floating window can report no IME insets even while
            // the IME is taking Back. Observe its window independently before dispatching that key.
            val opened = withTimeoutOrNull(8_000L) {
                while (!keyboardWindow()) delay(60L)
                true
            }
            check(opened == true || app.resources.configuration.keyboard != Configuration.KEYBOARD_NOKEYS) {
                "Software keyboard was never presented"
            }
            val ime = WindowInsetsCompat.Type.ime()
            withContext(Dispatchers.Main.immediate) {
                val decor = quick.window.decorView
                WindowCompat.getInsetsController(quick.window, decor).hide(ime)
                while (ViewCompat.getRootWindowInsets(decor)?.isVisible(ime) == true || !decor.hasWindowFocus()) delay(50L)
            }
            while (keyboardWindow()) delay(60L)
            inst.waitForIdleSync()
            panel.displayed("Закрыть поиск")
            panel.capture("quick-search")
            check(!keyboardWindow()) { "Keyboard opened again before Back" }
        } finally {
            automation.serviceInfo = checkNotNull(automation.serviceInfo).apply { flags = initial }
        }
    }

    private suspend fun returnFromSearch(quick: QuickPanelActivity, panel: GuestPanel) {
        val ime = WindowInsetsCompat.Type.ime()
        val events = CopyOnWriteArrayList<String>()
        val window = quick.window
        fun focus() = "focus=${window.decorView.hasWindowFocus()} ime=${ViewCompat.getRootWindowInsets(window.decorView)?.isVisible(ime)}"
        val owner = withContext(Dispatchers.Main.immediate) {
            val current = checkNotNull(window.callback)
            events += focus()
            window.callback = object : Window.Callback by current {
                override fun dispatchKeyEvent(event: KeyEvent): Boolean {
                    val handled = current.dispatchKeyEvent(event)
                    if (event.keyCode == KeyEvent.KEYCODE_BACK) {
                        events += "action=${event.action} cancelled=${event.isCanceled} handled=$handled ${focus()}"
                    }
                    return handled
                }
            }
            current
        }
        try {
            inst.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
            panel.displayed("Найти конфиг или папку")
        } catch (failure: AssertionError) {
            val last = withContext(Dispatchers.Main.immediate) {
                "${focus()} finishing=${quick.isFinishing} enabled=${quick.onBackPressedDispatcher.hasEnabledCallbacks()}"
            }
            throw AssertionError("Search still open after one Back. $events $last", failure)
        } finally {
            withContext(Dispatchers.Main.immediate) { window.callback = owner }
        }
    }

    private suspend fun freshRead(expected: String) {
        val other = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val store = SettingsStore(PreferenceDataStoreFactory.create(scope = other) { file })
            val saved = store.settings.first()
            assertEquals(expected, saved.activeProfileId)
            assertEquals(RunMode.PROXY, saved.mode)
        } finally {
            other.coroutineContext.job.cancelAndJoin()
        }
    }
}
