package app.lernet.desktop

import app.lernet.engine.RunMode
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Only mark a confirmed launch. A transient failure at sign-in must not erase the old receipt. */
internal class DesktopSignIn(private val liveSession: DesktopSession) {
    private val sessionMarks = liveSession.shelf.sessionMarks
    private var recordedLaunch: Long? = null

    fun report(issue: ResumeIssue?) {
        liveSession.shelf.mutable.update { it.copy(resumeIssue = issue) }
    }

    /** Under connectLock. A request or a validation error alone must never enable autostart. */
    fun rememberRunning(source: WindowsSimpleConnection) {
        if (recordedLaunch == source.nativeAttempt ||
            !liveSession.wants(source.intentGeneration) ||
            liveSession.tunnel.captureRunningLaunch() !== source.launch
        ) {
            return
        }
        val saved = runCatching {
            val installed = source.desiredSnapshot
            val systemTunnel = source.mode == RunMode.FULL_VPN
            if (!systemTunnel && DesktopStartup.needsElevation(installed, elevated = false)) {
                // A one-session proxy must never leave permission to restart as either a proxy or a VPN.
                sessionMarks.invalidateRestores()
                true
            } else {
                val digest = WindowsRouteApply.resumeDigest(installed, source.mode)
                digest != null && sessionMarks.vpnWanted(digest, systemTunnel)
            }
        }.getOrDefault(false)
        if (saved) recordedLaunch = source.nativeAttempt
        report(if (saved) null else ResumeIssue.WRITE)
    }

    fun forgetRunning() {
        recordedLaunch = null
        val stopped = sessionMarks.vpnStopped()
        report(if (stopped) null else ResumeIssue.STOP)
    }
}
