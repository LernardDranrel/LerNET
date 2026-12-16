package app.lernet.engine

import android.content.ContextWrapper
import android.net.ConnectivityManager
import android.net.Network
import android.net.VpnService
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.lifecycle.viewModelScope
import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import app.lernet.LerNetApp
import app.lernet.LibraryMonitor
import app.lernet.config.db.LerNetDatabase
import app.lernet.config.model.FolderBoost
import app.lernet.config.model.FolderConnection
import app.lernet.config.model.NormalizedOutbound
import app.lernet.config.transfer.TransferBundle
import app.lernet.config.transfer.TransferGroup
import app.lernet.config.transfer.TransferOutbound
import app.lernet.config.transfer.TransferProfile
import app.lernet.di.AndroidConnectionSource
import app.lernet.di.AppModule
import app.lernet.engine.boost.BoostSource
import app.lernet.engine.boost.BoostTrafficCounts
import app.lernet.engine.boost.BoostWindow
import app.lernet.engine.policy.PathReading
import app.lernet.settings.SettingsStore
import app.lernet.ui.home.HomeEvent
import app.lernet.ui.home.HomeIntent
import app.lernet.ui.home.HomeViewModel
import app.lernet.vpn.AndroidEngineProcessHost
import app.lernet.vpn.SimpleSessionStore
import app.lernet.vpn.VpnRuntime
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue

internal const val GUEST_HEALTH_HOST = "tunnel-check.example"

/** Real Home action, preference reader, Room and AppModule wiring. No injected Boost request or network. */
internal suspend fun checkSavedBoostFolder(
    manager: ConnectivityManager,
    peers: List<NormalizedOutbound>,
    rescue: GuestReserve? = null,
    exchange: (Network) -> Unit,
) {
    val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as LerNetApp
    val root = Files.createTempDirectory(app.cacheDir.toPath(), "saved-boost-").toFile()
    val context = object : ContextWrapper(app) {
        override fun getNoBackupFilesDir() = root
        override fun getSharedPreferences(name: String, mode: Int) = app.getSharedPreferences(root.name, mode)
    }
    val scope = AppModule.appScope()
    val db = Room.inMemoryDatabaseBuilder(app, LerNetDatabase::class.java).build()
    val repo = AppModule.repository(db)
    val settings = SettingsStore(PreferenceDataStoreFactory.create(scope = scope) { root.resolve("test.preferences_pb") })
    val native = LibboxBoxEngine(app, AndroidEngineProcessHost(app))
    val starts = AtomicInteger()
    val engine = object : BoxEngine by native {
        override suspend fun start(compiledJson: String, mode: RunMode, intent: Long) {
            check(mode == RunMode.FULL_VPN)
            starts.incrementAndGet()
            val isolated = isolateTun(compiledJson)
            native.start(rescue?.engineConfig(isolated) ?: isolated, mode, intent)
        }
    }
    try {
        val members = peers.mapIndexed { index, item ->
            val outbound = TransferOutbound("out-$index", item.tag, item.type, item.singBoxJson)
            TransferProfile(item.id, if (index == 0) "Германия" else "Нидерланды", "JSON_PASTE", listOf(outbound), outbound.id)
        }
        val primary = members.first().id
        val folder = TransferGroup("lab", "База", members.map { it.id }, autoSwap = true)
        repo.archives.restoreExact(
            TransferBundle(scope = "all", selectedProfileId = primary, profiles = members, groups = listOf(folder), rules = emptyList())
        )
        suspend fun enable(value: Boolean) {
            val (profiles, groups) = repo.readLibrary()
            val connection = FolderConnection(boost = FolderBoost(enabled = value))
            check(repo.folders.setConnectionIfCurrent(groups.single(), profiles, true, connection))
        }
        enable(true)
        settings.setActiveProfile(primary, folder.id)
        settings.setMode(RunMode.FULL_VPN)
        val healthHost = rescue?.host ?: GUEST_HEALTH_HOST
        check(settings.setHealthUrl("https://$healthHost:8444/generate_204"))
        settings.markNotificationsAsked()
        settings.dismissNotificationHint()
        settings.dismissLockdownHint()
        val monitor = LibraryMonitor(repo, settings, scope)
        val store = SimpleSessionStore(context)
        val controller = AppModule.connectionController(
            engine, scope, AppModule.outboundDialer(), context, store,
            AndroidConnectionSource(context, repo, settings, monitor, scope),
        )
        val home = withContext(Dispatchers.Main) {
            HomeViewModel(app, repo, settings, controller, app.expertCoordinator, app.subscriptions, monitor)
        }
        val runtime = requireNotNull(home.diagnostics.boostRuntime)
        try {
            scope.launch { home.state.collect {} }
            rescue?.show(home)
            withTimeout(15_000L) {
                home.state.first { !it.loading && it.activeProfile?.id == primary && it.settings.selectedFolderId == folder.id }
            }
            withContext(Dispatchers.Main) { home.onIntent(HomeIntent.ToggleConnect) }
            val request = withTimeout(10_000L) { home.events.first() }
            assertEquals(HomeEvent.RequestVpnPermission, request)
            check(VpnService.prepare(app) == null)
            withContext(Dispatchers.Main) { home.onVpnPermissionResult(true) }
            withTimeout(30_000L) {
                home.state.first { it.snapshot.state == ConnectionState.CONNECTED }
                runtime.activity.first { it.folderId == folder.id && it.traffic == BoostTrafficCounts() }
            }
            val network = awaitGuestSocketRoute(manager)
            // Make the service check observable even if both ordinary replies would precede the automatic check.
            if (controller.pathReading.value !is PathReading.Result) home.diagnostics.checkPathNow()
            val health = withTimeout(20_000L) { controller.pathReading.first { it is PathReading.Result } } as PathReading.Result
            assertEquals(null, health.latencyMs)
            assertEquals(BoostTrafficCounts(), runtime.activity.value.traffic)
            if (rescue != null) {
                rescue.verify(manager, controller, home, settings, store, starts, exchange)
                return
            }
            suspend fun verifyReply(): BoostWindow {
                exchange(network)
                withTimeout(10_000L) { runtime.activity.first { it.traffic == BoostTrafficCounts(1, 1) } }
                val window = withTimeout(10_000L) { runtime.inspection.available.first { it != null } }!!
                val recent = requireNotNull(runtime.inspection.read(window))
                assertEquals(BoostTrafficCounts(1, 1), recent.total)
                assertEquals("healthy.example", recent.rows.single().domain)
                return window
            }
            suspend fun paused(window: BoostWindow) {
                withTimeout(10_000L) { runtime.activity.first { it.pauseReason == BoostSource.OFF && it.traffic == null } }
                withTimeout(10_000L) { runtime.inspection.available.first { it == null } }
                assertEquals(null, runtime.inspection.read(window))
            }
            val initial = verifyReply()
            settings.setActiveProfile(primary)
            paused(initial)
            settings.setActiveProfile(primary, folder.id)
            withTimeout(10_000L) { runtime.activity.first { it.traffic == BoostTrafficCounts() } }
            val resumed = verifyReply()
            assertTrue(resumed !== initial)
            assertEquals(null, runtime.inspection.read(initial))
            enable(false)
            paused(resumed)
            assertTrue(runtime.journal.observations.value.isEmpty())
            assertEquals(1, starts.get())
        } finally {
            home.viewModelScope.cancel()
            controller.disconnect()
            withTimeout(15_000L) { while (vpnNetwork(manager) != null || VpnRuntime.current() != null) delay(100) }
            runtime.retireRoutes()?.join()
        }
    } finally {
        scope.coroutineContext[Job]?.cancelAndJoin()
        native.stop()
        db.close()
        app.deleteSharedPreferences(root.name)
        root.deleteRecursively()
    }
}
