package app.lernet.vpn

import app.lernet.config.redact.JournalRedactor
import app.lernet.engine.redact.LerNetLog
import io.nekohasekai.libbox.CommandServer
import io.nekohasekai.libbox.CommandServerHandler
import io.nekohasekai.libbox.SystemProxyStatus
import java.lang.ref.WeakReference

internal class LibboxCommandHandler(
    private val onServiceStop: (CommandServer) -> Unit = {},
) : CommandServerHandler {
    private val debugMessages = JournalRedactor()

    @Volatile
    private var owner: WeakReference<CommandServer>? = null

    /** The native server owns this callback. Do not retain it through a second JNI reference. */
    @Synchronized
    fun bind(server: CommandServer) {
        check(owner == null) { "A command handler belongs to one server" }
        owner = WeakReference(server)
    }

    override fun connectSSHAgent(): Int = error("ssh agent is not available")

    override fun getSystemProxyStatus(): SystemProxyStatus {
        val status = SystemProxyStatus()
        status.available = false
        status.enabled = false
        return status
    }

    override fun serviceReload() = Unit

    override fun serviceStop() {
        owner?.get()?.let(onServiceStop)
    }

    override fun setSystemProxyEnabled(isEnabled: Boolean) = Unit

    override fun triggerNativeCrash() = Unit

    override fun writeDebugMessage(message: String?) {
        if (!message.isNullOrBlank()) {
            LerNetLog.i(TAG, debugMessages.record(message))
        }
    }

    companion object {
        private const val TAG = "LerNet.Libbox"
    }
}
