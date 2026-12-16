package app.lernet.ui.settings

import android.app.Application
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import androidx.lifecycle.viewModelScope
import androidx.room.Room
import app.lernet.LibraryMonitor
import app.lernet.config.db.LerNetDatabase
import app.lernet.config.repo.ConfigRepository
import app.lernet.engine.ConnectionController
import app.lernet.engine.UnavailableBoxEngine
import app.lernet.engine.log.JournalCeiling
import app.lernet.settings.AppSettings
import app.lernet.settings.SettingsStore
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = Application::class)
@OptIn(ExperimentalCoroutinesApi::class)
class SettingsLifetimeTest {
    private class DelayedPreferences : DataStore<Preferences> {
        val entered = CompletableDeferred<Unit>()
        val allow = CompletableDeferred<Unit>()
        var reject = false
        var rejectNext = false
        var commits = 0
        private val serial = Mutex()
        override val data = MutableStateFlow<Preferences>(emptyPreferences())

        override suspend fun updateData(transform: suspend (Preferences) -> Preferences): Preferences = serial.withLock {
            entered.complete(Unit)
            allow.await()
            if (reject || rejectNext) {
                rejectNext = false
                throw IOException("synthetic private data")
            }
            transform(data.value).also {
                data.value = it
                commits++
            }
        }
    }

    private class Page(
        val vm: SettingsViewModel,
        val writer: SettingsWriter,
        val delayed: DelayedPreferences,
        val store: SettingsStore,
        val cap: CompletableDeferred<Int>,
        val applications: AtomicInteger,
    )

    private suspend fun TestScope.withPage(check: suspend Page.() -> Unit) {
        val app = RuntimeEnvironment.getApplication()
        val db = Room.inMemoryDatabaseBuilder(app, LerNetDatabase::class.java).build()
        val repo = ConfigRepository(
            db.profileDao(), db.outboundDao(), db.ruleNodeDao(), db.groupDao(), db.groupMemberDao(), database = db,
        )
        val delayed = DelayedPreferences()
        val store = SettingsStore(delayed)
        val controller = ConnectionController(UnavailableBoxEngine(), backgroundScope, l7UrlTestEnabled = false)
        val monitor = LibraryMonitor(repo, store, backgroundScope)
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val cap = CompletableDeferred<Int>()
        val applications = AtomicInteger()
        val writer = SettingsWriter(app, store, backgroundScope) {
            applications.incrementAndGet()
            cap.complete(it)
        }
        val vm = SettingsViewModel(writer, controller, monitor)
        try {
            Page(vm, writer, delayed, store, cap, applications).check()
        } finally {
            vm.viewModelScope.cancel()
            delayed.allow.complete(Unit)
            Dispatchers.resetMain()
            db.close()
        }
    }

    @Test fun leavingThePageDuringAWritePreservesBothCommittedTapsInOrder() = runTest {
        withPage {
            vm.onIntent(SettingsIntent.SetBypassApps(emptySet(), setOf("org.example.mail")))
            vm.onIntent(SettingsIntent.SetBypassApps(emptySet(), setOf("org.example.calendar")))
            runCurrent()
            assertTrue(delayed.entered.isCompleted)
            vm.viewModelScope.cancel()
            delayed.allow.complete(Unit)
            runCurrent()
            assertEquals(listOf("org.example.calendar", "org.example.mail"), store.settings.first().engineDefaults.bypassApps)
            assertEquals(2, delayed.commits)
        }
    }

    @Test fun twoPendingEditsShareTheLatestChoicesAndCannotEraseAConcurrentException() = runTest {
        withPage {
            val a = "org.example.mail"
            val b = "org.example.calendar"
            val other = "org.example.player"
            delayed.rejectNext = true
            vm.onIntent(SettingsIntent.SetBypassApps(emptySet(), setOf(a)))
            vm.onIntent(SettingsIntent.SetBypassApps(emptySet(), setOf(b)))
            val pending = requireNotNull(writer.status.value.pendingApps)
            assertEquals(listOf(b, a, other), pending.merge(listOf(other)))
            assertFalse(writer.status.value.toString().contains(a))
            vm.onIntent(SettingsIntent.SetBypassApps(setOf(a, b), setOf(b)))
            val last = requireNotNull(writer.status.value.pendingApps)
            assertEquals(listOf(b, other), last.merge(listOf(a, other)))
            delayed.allow.complete(Unit)
            runCurrent()
            assertEquals(listOf(b), store.settings.first().engineDefaults.bypassApps)
            assertTrue(writer.status.value.pendingApps == null)
            assertTrue(writer.status.value.issues.isEmpty())
        }
    }

    @Test fun oneFailedFieldSurvivesNavigationAndUnrelatedWritesUntilThatSpecificEditSucceeds() = runTest {
        withPage {
            val edit = SettingsIntent.SetBypassApps(emptySet(), setOf("org.example.mail"))
            delayed.reject = true
            vm.onIntent(edit)
            vm.viewModelScope.cancel()
            delayed.allow.complete(Unit)
            runCurrent()
            val first = writer.status.value.issues.single()
            assertEquals(SettingField.APPS, first.field)
            assertTrue(store.settings.first().engineDefaults.bypassApps.isEmpty())
            delayed.reject = false
            writer.submit(SettingsIntent.SetReduceMotion(true))
            runCurrent()
            assertTrue(store.settings.first().reduceMotion)
            assertEquals(listOf(first), writer.status.value.issues)
            delayed.reject = true
            writer.submit(edit)
            writer.submit(SettingsIntent.SetProxyCredentials("fixture", "example-test-password"))
            runCurrent()
            writer.acknowledge(first)
            val both = writer.status.value.issues
            assertEquals(listOf(SettingField.APPS, SettingField.PROXY), both.map { it.field })
            assertFalse(both.toString().contains("password"))
            assertFalse(both.toString().contains("synthetic"))
            delayed.reject = false
            writer.submit(edit)
            runCurrent()
            assertEquals(listOf("org.example.mail"), store.settings.first().engineDefaults.bypassApps)
            assertEquals(listOf(both.last()), writer.status.value.issues)
            writer.acknowledge(both.last())
            assertTrue(writer.status.value.issues.isEmpty())
        }
    }

    @Test fun aServiceStartCanRestoreTheJournalLimitBeforeAnyPageIsOpened() = runTest {
        val app = RuntimeEnvironment.getApplication()
        val cap = CompletableDeferred<Int>()
        val writer = SettingsWriter(app, SettingsStore(DelayedPreferences()), backgroundScope) { cap.complete(it) }
        writer.restoreJournal(flowOf(AppSettings(journalMaxMb = 4)))
        runCurrent()
        val applied = withContext(Dispatchers.IO) { withTimeout(5_000) { cap.await() } }
        assertEquals(JournalCeiling.bytes(4), applied)
    }

    @Test fun onlyTheShownJournalLimitCanBeConfirmedAndOnlyOnceEvenAfterBack() = runTest {
        withPage {
            vm.onIntent(SettingsIntent.ProposeJournal(7))
            vm.onIntent(SettingsIntent.DismissJournal)
            vm.onIntent(SettingsIntent.ConfirmJournal(7))
            vm.onIntent(SettingsIntent.ProposeJournal(12))
            vm.onIntent(SettingsIntent.ProposeJournal(21))
            vm.onIntent(SettingsIntent.ConfirmJournal(12))
            runCurrent()
            assertFalse(delayed.entered.isCompleted)
            vm.onIntent(SettingsIntent.ConfirmJournal(21))
            vm.onIntent(SettingsIntent.ConfirmJournal(21))
            assertTrue(delayed.entered.isCompleted)
            vm.viewModelScope.cancel()
            delayed.allow.complete(Unit)
            runCurrent()
            val applied = withContext(Dispatchers.IO) { withTimeout(5_000) { cap.await() } }
            runCurrent()
            assertEquals(JournalCeiling.bytes(21), applied)
            assertEquals(21, store.settings.first().journalMaxMb)
            assertEquals(1, delayed.commits)
            writer.restoreJournal(flowOf(AppSettings(journalMaxMb = 2)))
            runCurrent()
            assertEquals(1, applications.get())
        }
    }

    @Test fun aDebugDescriptionNeverIncludesProxyCredentialsHealthAddressesOrPackageNames() {
        val user = "example-test-user"
        val token = "local-test-secret"
        val url = "https://check.example/path"
        val app = "org.example.private"
        val saved = AppSettings(proxyUsername = user, proxyPassword = token, healthUrl = url)
        for (item in listOf(
            saved, SettingsUiState(settings = saved), SettingsIntent.SetProxyCredentials(user, token),
            SettingsIntent.SetHealthUrl(url), SettingsIntent.SetBypassApps(emptySet(), setOf(app)),
        )) {
            val description = item.toString()
            for (secret in listOf(user, token, url, app)) {
                assertFalse(item.javaClass.simpleName, description.contains(secret))
            }
        }
    }
}
