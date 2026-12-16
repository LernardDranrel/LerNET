package app.lernet.ui.home

import android.app.PendingIntent
import android.content.ComponentName
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.os.Build
import android.os.SystemClock
import android.util.Log
import android.view.ViewTreeObserver
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import app.lernet.BuildConfig
import app.lernet.LerNetApp
import app.lernet.MainActivity
import app.lernet.config.model.Group
import app.lernet.config.model.Profile
import app.lernet.config.model.ProfileSource
import app.lernet.engine.GuestGallery
import app.lernet.engine.GuestPanel
import app.lernet.ui.controls.TraceSurface
import app.lernet.ui.theme.LerNetTheme
import app.lernet.vpn.AlwaysOnOffer
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Observe real ViewRoot traversals, including the drawer that Material keeps composed off screen. */
class IdleLibraryTest {
    private fun isolatedGuest() {
        assumeTrue(BuildConfig.APPLICATION_ID == "app.lernet.preview.studio")
        assumeTrue(InstrumentationRegistry.getArguments().getString("isolatedTun") == "LerNetReview33")
        check(Build.HARDWARE in setOf("ranchu", "goldfish") && Build.SUPPORTED_ABIS.first() == "x86_64")
    }

    /** Exercise Android's component resolution and delivery. Keep connection admission locked throughout. */
    @Test fun onlyAPrivateOneShotNotificationCanAskTheRunningLauncherForAnAlwaysOnConnection() {
        isolatedGuest()
        val inst = InstrumentationRegistry.getInstrumentation()
        val client = inst.targetContext.applicationContext as LerNetApp
        assertEquals(0, client.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE)
        val owner = Any()
        check(client.changingSource.tryLock(owner))
        var activity: MainActivity? = null
        try {
            val offer = AlwaysOnOffer
            val direct = Intent(client, MainActivity::class.java).setAction(offer.ACTION_CONNECT_LAST)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
            val window = inst.startActivitySync(direct) as MainActivity
            activity = window
            inst.runOnMainSync { assertEquals(offer.ACTION_CONNECT_LAST, window.intent.action) }
            val entry = ComponentName(client, "app.lernet.vpn.ConnectLast")
            val info = client.packageManager.getActivityInfo(entry, 0)
            assertFalse(info.exported)
            assertEquals(MainActivity::class.java.name, info.targetActivity)
            val action = offer.newTap(client)
            assertTrue(action.isImmutable)
            action.send()
            val until = SystemClock.elapsedRealtime() + 12_000L
            var delivered = false
            while (!delivered && SystemClock.elapsedRealtime() < until) {
                inst.runOnMainSync {
                    delivered = window.intent.component == entry &&
                        window.intent.action == Intent.ACTION_MAIN &&
                        !offer.connectRequested.value
                }
                if (!delivered) SystemClock.sleep(80)
            }
            assertTrue("The running launcher did not consume the private notification", delivered)
            assertThrows(PendingIntent.CanceledException::class.java) { action.send() }
            assertTrue(client.changingSource.holdsLock(owner))
        } finally {
            inst.runOnMainSync {
                AlwaysOnOffer.cancel(client)
                activity?.finish()
            }
            inst.waitForIdleSync()
            client.changingSource.unlock(owner)
        }
    }

    @Test
    fun oneTapAfterTheModeChangesIsSavedEvenWhenTheListLooksIdentical() = runBlocking {
        isolatedGuest()
        QuickPanelGuestCase(InstrumentationRegistry.getInstrumentation()).run()
    }

    /** Enter a stored trace through its editor. No device tracer or registry client is used on this path. */
    @Test fun pastedTraceShowsTwoBundledOriginsAcrossAGapWithoutProbing() = runBlocking {
        isolatedGuest()
        val inst = InstrumentationRegistry.getInstrumentation()
        val activity = inst.startActivitySync(
            Intent(inst.targetContext, ComponentActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        ) as ComponentActivity
        try {
            inst.runOnMainSync {
                activity.setContent {
                    LerNetTheme {
                        Surface(Modifier.fillMaxSize()) {
                            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp)) {
                                TraceSurface({}, {}) {}
                            }
                        }
                    }
                }
            }
            val panel = GuestPanel(inst, GuestGallery.TRACE)
            panel.tap("От выхода VPN")
            panel.tap("Вставить трассу")
            panel.enter(
                "Вывод traceroute или tracert",
                "1 1.1.1.1 3 ms\n2 * * *\n3 2001:4860:4860::8888 21.030 ms * 8.8.4.4 19,5 ms"
            )
            panel.displayed("Открыть карту", click = true)
            panel.revealBelow("Переходов · 3", "IPtoASN · 01.11.2026")
            panel.displayed("AS13335")
            panel.displayed("1.1.1.1 · 3 мс")
            panel.capture("trace-local-v4")
            panel.tap("Узел 3.")
            panel.displayed("AS15169")
            panel.displayed("2001:4860:4860::8888")
            panel.displayed("21,030 мс")
            panel.capture("trace-local-v6")
            panel.revealBelow("AS15169", "Все адреса и замеры")
            panel.tap("Все адреса и замеры")
            panel.displayed("Узел 3 · замеры")
            panel.displayed("21,030  ·  *")
            panel.displayed("8.8.4.4")
            panel.displayed("19,5")
            panel.capture("trace-local-samples")
        } finally {
            inst.runOnMainSync { activity.finish() }
            inst.waitForIdleSync()
        }
    }

    @Test fun changingAndClosingTheShelfReturnsTheWindowToRest() {
        isolatedGuest()
        val inst = InstrumentationRegistry.getInstrumentation()
        val activity = inst.startActivitySync(
            Intent(inst.targetContext, ComponentActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        ) as ComponentActivity
        val frames = AtomicInteger()
        val listener = ViewTreeObserver.OnPreDrawListener {
            frames.incrementAndGet()
            true
        }
        val first = CountDownLatch(1)
        lateinit var change: (Boolean, CountDownLatch) -> Unit
        val profiles = (1..360).map { Profile("p$it", "Кассета $it", 0, 0, ProfileSource.VLESS, "a", emptyList(), null, null) }
        val groups = profiles.chunked(10).mapIndexed { index, members ->
            Group("g$index", "Папка $index", members.map { it.id })
        }
        val actions = DrawerActions(
            files = DrawerFiles(
                onImport = {},
                onImportIntoGroup = {},
                onImportArchive = {},
                onExportAll = {},
                onExportGroup = {},
            ),
            profiles = DrawerProfiles(
                onSelect = {},
                onConfig = {},
                onRoutes = {},
                onDelete = {},
                onDuplicate = {},
                onRename = { _, _ -> },
                onMoveProfile = { _, _, _ -> },
                onReorderUngrouped = { _, _ -> },
            ),
            folders = DrawerFolders(
                onCreateGroup = {},
                onGroupRoutes = {},
                onRenameGroup = { _, _ -> },
                onDeleteGroup = {},
                onSetAutoFailover = { _, _ -> },
                onMoveGroup = { _, _ -> },
            ),
            onProbe = {},
        )
        fun rest(phase: String) {
            SystemClock.sleep(1200)
            val then = frames.get()
            SystemClock.sleep(1600)
            val draws = frames.get() - then
            Log.i("LerNet.Test", "shelf $phase redraws=$draws")
            assertTrue("Idle shelf $phase kept drawing $draws frames", draws <= 3)
        }
        try {
            inst.runOnMainSync {
                activity.window.decorView.viewTreeObserver.addOnPreDrawListener(listener)
                activity.setContent {
                    LerNetTheme {
                        val drawer = rememberDrawerState(DrawerValue.Closed)
                        val scope = rememberCoroutineScope()
                        SideEffect {
                            change = { open, done ->
                                scope.launch {
                                    if (open) drawer.open() else drawer.close()
                                    done.countDown()
                                }
                            }
                            first.countDown()
                        }
                        ModalNavigationDrawer(drawerState = drawer, drawerContent = {
                            ConfigDrawer(
                                DrawerCatalog(
                                    profiles,
                                    groups = groups,
                                    activeProfileId = "p1",
                                    probes = emptyMap(),
                                    activeFolderId = "g0",
                                ),
                                actions,
                                window = DrawerWindow(
                                    visible = drawer.targetValue == DrawerValue.Open,
                                    drawerState = drawer,
                                ),
                            )
                        }) { Text("Пульт") }
                    }
                }
            }
            assertTrue(first.await(20, TimeUnit.SECONDS))
            rest("closed")
            for (open in listOf(true, false)) {
                val at = frames.get()
                val done = CountDownLatch(1)
                inst.runOnMainSync { change(open, done) }
                assertTrue(done.await(10, TimeUnit.SECONDS))
                assertTrue("Drawer did not move", frames.get() > at)
                rest(if (open) "open" else "closed again")
            }
        } finally {
            inst.runOnMainSync {
                activity.window.decorView.viewTreeObserver.removeOnPreDrawListener(listener)
                activity.finish()
            }
        }
    }
}
