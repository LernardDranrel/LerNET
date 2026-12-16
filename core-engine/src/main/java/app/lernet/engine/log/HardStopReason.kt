package app.lernet.engine.log

import app.lernet.engine.ConnectionCause

object HardStopReason {
    fun crumb(cause: ConnectionCause): String = "HARD_STOP reason=${tag(cause)}"

    fun tag(cause: ConnectionCause): String = cause.stopTag
}
