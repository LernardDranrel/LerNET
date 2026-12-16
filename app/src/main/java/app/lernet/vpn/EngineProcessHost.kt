package app.lernet.vpn

import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import app.lernet.engine.EngineHostPlanner
import app.lernet.engine.HostAction
import app.lernet.engine.HostCommand
import app.lernet.engine.HostTarget
import app.lernet.engine.RunMode
import app.lernet.engine.log.CrashTrail
import app.lernet.engine.redact.LerNetLog
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton

interface EngineProcessHost {
    fun start(mode: RunMode)

    fun stop()
}

@Singleton
class AndroidEngineProcessHost @Inject constructor(
    @param:ApplicationContext private val context: Context,
) : EngineProcessHost {
    private val vpnRunning = AtomicBoolean(false)
    private val proxyRunning = AtomicBoolean(false)

    @Synchronized
    override fun start(mode: RunMode) {
        val commands = EngineHostPlanner.start(mode, vpnRunning.get(), proxyRunning.get())
        LerNetLog.i(TAG, "host.start $mode commands=$commands")
        commands.forEach(::execute)
        when (mode) {
            RunMode.FULL_VPN -> {
                vpnRunning.set(true)
                proxyRunning.set(false)
            }
            RunMode.PROXY -> {
                proxyRunning.set(true)
                vpnRunning.set(false)
            }
        }
    }

    @Synchronized
    override fun stop() {
        val commands = EngineHostPlanner.stopAll(vpnRunning.get(), proxyRunning.get())
        LerNetLog.i(TAG, "host.stop commands=$commands")
        var firstFailure: Exception? = null
        for (command in commands) {
            try {
                execute(command)
            } catch (failure: Exception) {
                LerNetLog.e(TAG, "host.stop ${command.target}: ${failure.javaClass.simpleName}", failure)
                if (firstFailure == null) firstFailure = failure
            }
        }
        firstFailure?.let { throw it }
        vpnRunning.set(false)
        proxyRunning.set(false)
    }

    private fun execute(command: HostCommand) {
        val service = serviceOf(command.target)
        when (command.action) {
            HostAction.START_FOREGROUND -> {
                CrashTrail.mark("host START_FOREGROUND ${command.target}")
                checkNotNull(ContextCompat.startForegroundService(context, Intent(context, service).setAction(ACTION_SIMPLE_START))) {
                    "Foreground service could not be started: ${command.target}"
                }
            }
            HostAction.SIGNAL_STOP ->
                runCatching { context.startService(Intent(context, service).setAction(ACTION_HARD_STOP)) }
                    .onFailure { LerNetLog.w(TAG, "signal stop ${command.target} failed: ${it.message}", it) }
            HostAction.STOP_SERVICE -> context.stopService(Intent(context, service))
        }
    }

    private fun serviceOf(target: HostTarget): Class<*> =
        when (target) {
            HostTarget.VPN -> LerNetVpnService::class.java
            HostTarget.PROXY -> LerNetProxyService::class.java
        }

    companion object {
        const val ACTION_HARD_STOP = "app.lernet.action.HARD_STOP"
        const val ACTION_SIMPLE_START = "app.lernet.action.SIMPLE_START"
        private const val TAG = "LerNet.Host"
    }
}
