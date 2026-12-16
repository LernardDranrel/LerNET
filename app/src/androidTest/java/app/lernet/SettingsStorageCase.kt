package app.lernet

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.edit
import androidx.lifecycle.viewModelScope
import androidx.room.Room
import app.lernet.config.db.LerNetDatabase
import app.lernet.config.repo.ConfigRepository
import app.lernet.engine.ConnectionController
import app.lernet.engine.UnavailableBoxEngine
import app.lernet.settings.SettingsStore
import app.lernet.ui.settings.SettingsIntent
import app.lernet.ui.settings.SettingsViewModel
import app.lernet.ui.settings.SettingsWriter
import java.io.File
import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue

/** Destroy the page while an unrelated edit holds the real DataStore lock, then reopen its private test file. */
internal class SettingsStorageCase(private val app: LerNetApp) {
    private val file = File(app.cacheDir, "review-${UUID.randomUUID()}.preferences_pb")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val entered = CompletableDeferred<Unit>()
    private val release = CompletableDeferred<Unit>()

    suspend fun run() {
        val db = Room.inMemoryDatabaseBuilder(app, LerNetDatabase::class.java).build()
        try {
            withTimeout(20_000) { slowCommit(db) }
            scope.coroutineContext.job.cancelAndJoin()
            withTimeout(10_000) { verifyFreshRead() }
        } finally {
            release.complete(Unit)
            scope.coroutineContext.job.cancelAndJoin()
            db.close()
            check(!file.exists() || file.delete())
        }
    }

    private suspend fun slowCommit(db: LerNetDatabase) = coroutineScope {
        val repository = ConfigRepository(
            db.profileDao(), db.outboundDao(), db.ruleNodeDao(), db.groupDao(), db.groupMemberDao(), database = db,
        )
        val disk = CoroutineScope(scope.coroutineContext + Dispatchers.IO)
        val preferences = PreferenceDataStoreFactory.create(scope = disk) { file }
        val store = SettingsStore(preferences)
        val writer = SettingsWriter(app, store, scope) { error("Unexpected journal edit") }
        val controller = ConnectionController(UnavailableBoxEngine(), scope, l7UrlTestEnabled = false)
        val library = LibraryMonitor(repository, store, scope)
        val lock = launch {
            preferences.edit {
                entered.complete(Unit)
                release.await()
            }
        }
        try {
            entered.await()
            withContext(Dispatchers.Main.immediate) {
                val page = SettingsViewModel(writer, controller, library)
                try {
                    page.onIntent(SettingsIntent.SetBypassApps(emptySet(), setOf("org.example.mail")))
                    page.onIntent(SettingsIntent.SetBypassApps(emptySet(), setOf("org.example.calendar")))
                    check(writer.status.value.pendingApps != null)
                } finally {
                    page.viewModelScope.cancel()
                }
            }
        } finally {
            release.complete(Unit)
        }
        lock.join()
        assertTrue(writer.status.first { it.pendingApps == null }.issues.isEmpty())
        assertEquals(EXPECTED, store.settings.first().engineDefaults.bypassApps)
    }

    private suspend fun verifyFreshRead() {
        val fresh = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val reader = PreferenceDataStoreFactory.create(scope = fresh) { file }
            assertEquals(EXPECTED, SettingsStore(reader).settings.first().engineDefaults.bypassApps)
        } finally {
            fresh.coroutineContext.job.cancelAndJoin()
        }
    }

    private companion object {
        val EXPECTED = listOf("org.example.calendar", "org.example.mail")
    }
}
