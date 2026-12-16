package app.lernet.engine

/**
 * Final non-suspending step of a session write. Prepare and flush new contents before calling
 * [publish]. A false result leaves the previous session intact, including its generation.
 */
fun interface SessionPublication {
    fun publish(replace: () -> Unit): Boolean

    companion object {
        val Always = SessionPublication { replace ->
            replace()
            true
        }
    }
}

/** The expensive part of the write is complete. Only final publication is left. */
fun interface SessionCommit {
    suspend fun apply(publication: SessionPublication): Boolean
}

fun interface SessionPersistence {
    suspend fun write(config: SimpleSessionConfig?, publication: SessionPublication): Boolean

    /** File stores stage and flush before entering [ready]. In-memory stores have nothing to stage. */
    suspend fun prepare(config: SimpleSessionConfig, ready: suspend (SessionCommit) -> Unit) {
        ready { publication -> write(config, publication) }
    }

    companion object {
        val None = SessionPersistence { _, publication -> publication.publish {} }
    }
}
