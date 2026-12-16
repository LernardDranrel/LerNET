package app.lernet

import android.database.sqlite.SQLiteDatabaseCorruptException
import app.lernet.config.db.LibraryVersionException
import app.lernet.config.repo.ConfigRepository
import app.lernet.config.repo.LibrarySnapshot
import app.lernet.engine.redact.LerNetLog
import app.lernet.settings.AppSettings
import app.lernet.settings.SettingsStore
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.retryWhen
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update

/** The UI can keep its drafts over the last good revision. Only a fresh revision drives services. */
internal data class LibraryRead<T : Any>(
    val latest: T? = null,
    val pending: Boolean = latest == null,
    val failure: LibraryIssue? = null,
) {
    val failed get() = failure != null
    val current get() = latest.takeUnless { pending || failed }
    override fun toString() = "LibraryRead(available=${current != null}, pending=$pending, failed=$failed)"
}

enum class LibraryIssue { CONFIGS, PREFERENCES, RETRYING, NEWER, LEGACY, DAMAGED }

private fun Exception.kind(default: LibraryIssue): LibraryIssue {
    var error: Throwable? = this
    repeat(8) {
        when (val current = error) {
            is LibraryVersionException ->
                return if (current.newer) LibraryIssue.NEWER else LibraryIssue.LEGACY
            is SQLiteDatabaseCorruptException -> return LibraryIssue.DAMAGED
            null -> return default
            else -> error = current.cause
        }
    }
    return default
}

internal fun <T : Any> watchLibraryData(
    retries: StateFlow<Long>,
    onFailure: (Exception) -> Unit,
    fallback: LibraryIssue = LibraryIssue.CONFIGS,
    source: () -> Flow<T>,
): Flow<LibraryRead<T>> = flow {
    var last: T? = null
    // Include construction of the Room observer itself. Opening the database can fail before the first row.
    flow {
        source().collect {
            last = it
            emit(LibraryRead(it))
        }
    }.retryWhen { failure, _ ->
        if (failure is CancellationException || failure !is Exception) throw failure
        val attempt = retries.value
        onFailure(failure)
        emit(LibraryRead(last, pending = false, failure = failure.kind(fallback)))
        retries.first { it != attempt }
        emit(LibraryRead(last, pending = true))
        true
    }.collect { emit(it) }
}

/** One read subscription per store for the process. Manual retries never replay a write or a connection. */
@Singleton
class LibraryMonitor @Inject constructor(
    repository: ConfigRepository,
    settings: SettingsStore,
    private val scope: CoroutineScope,
) {
    private val retries = MutableStateFlow(0L)

    private fun <T : Any> read(name: String, kind: LibraryIssue, source: () -> Flow<T>): StateFlow<LibraryRead<T>> =
        watchLibraryData(retries, { error ->
            LerNetLog.w("LerNet.Library", "cannot read $name (${error.javaClass.simpleName})")
        }, kind, source).flowOn(Dispatchers.IO).stateIn(scope, SharingStarted.Lazily, LibraryRead())

    internal val inventory = read<LibrarySnapshot>("configurations", LibraryIssue.CONFIGS, repository::observeLibrary)
    internal val preferences = read<AppSettings>("preferences", LibraryIssue.PREFERENCES) { settings.settings }
    internal val savedSettings = preferences.mapNotNull { it.current }

    fun retry() = retries.update { it + 1 }
}
