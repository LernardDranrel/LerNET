package app.lernet.desktop

import app.lernet.engine.policy.BlockingDetector
import app.lernet.engine.policy.BlockingSign
import app.lernet.engine.policy.FlowSample
import app.lernet.engine.site.SiteProbeTraffic
import java.util.concurrent.atomic.AtomicReference

/** Combine passive signals from the reader and the native log. A hint can only request a budgeted check. */
internal class DesktopTrafficHints(private val checks: WindowsLinkChecks) {
    private val detector = BlockingDetector()
    private val pending = AtomicReference<BlockingSign?>(null)

    fun line(line: String) {
        if (!SiteProbeTraffic.isLogLine(line)) {
            synchronized(detector) { detector.onLogLine(checks.elapsedMs(), line) }?.let(pending::set)
        }
    }

    fun observe(online: Boolean, flows: List<FlowSample>?): BlockingSign? {
        if (!online) {
            pending.set(null)
            return null
        }
        val sign = synchronized(detector) {
            if (flows == null) {
                detector.interruptFlows()
                null
            } else {
                detector.onFlows(checks.elapsedMs(), flows)
            }
        }
        return sign ?: pending.getAndSet(null)
    }

    fun reset() {
        synchronized(detector) { detector.reset() }
        pending.set(null)
    }
}
