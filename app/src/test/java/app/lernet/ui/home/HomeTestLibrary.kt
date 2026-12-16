package app.lernet.ui.home

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.room.Room
import app.lernet.LerNetApp
import app.lernet.LibraryMonitor
import app.lernet.config.db.LerNetDatabase
import app.lernet.di.AppModule
import app.lernet.engine.ConnectionController
import app.lernet.settings.SettingsStore
import java.util.UUID
import kotlinx.coroutines.CoroutineScope

/** Real Room and DataStore for one controlled connection. No dependency on private Activity or ViewModel fields. */
internal class HomeTestLibrary(private val app: LerNetApp, private val scope: CoroutineScope) : AutoCloseable {
    private val db = Room.inMemoryDatabaseBuilder(app, LerNetDatabase::class.java).build()
    val repository = AppModule.repository(db)
    val settings = SettingsStore(
        PreferenceDataStoreFactory.create(scope = scope) {
            app.cacheDir.resolve("activation-${UUID.randomUUID()}.preferences_pb")
        }
    )

    fun home(controller: ConnectionController) = HomeViewModel(
        app, repository, settings, controller, app.expertCoordinator, app.subscriptions, LibraryMonitor(repository, settings, scope)
    )

    override fun close() = db.close()
}
