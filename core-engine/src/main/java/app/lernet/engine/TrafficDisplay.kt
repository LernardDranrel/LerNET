package app.lernet.engine

import app.lernet.engine.text.TrafficUnits

data class TrafficView(
    val uplinkRate: String,
    val downlinkRate: String,
    val uplinkTotal: String,
    val downlinkTotal: String,
    val showTotals: Boolean,
    val dnsHint: Boolean,
    val impliesDead: Boolean,
    val primary: String,
)

object TrafficDisplay {
    fun format(
        uplinkBps: Long,
        downlinkBps: Long,
        uplinkTotal: Long,
        downlinkTotal: Long,
        dnsOk: Boolean,
    ): TrafficView {
        val upRate = formatRate(uplinkBps)
        val downRate = formatRate(downlinkBps)
        val upTotal = formatBytes(uplinkTotal)
        val downTotal = formatBytes(downlinkTotal)
        val showTotals = uplinkTotal > 0L || downlinkTotal > 0L
        val ratesZero = uplinkBps <= 0L && downlinkBps <= 0L
        val dnsHint = dnsOk && !showTotals && ratesZero
        val impliesDead = ratesZero && !showTotals && !dnsOk
        val rates = "↑ $upRate ↓ $downRate"
        val primary = when {
            showTotals -> "$rates · ↑ $upTotal ↓ $downTotal"
            dnsHint -> "$rates · DNS"
            else -> rates
        }
        return TrafficView(
            uplinkRate = upRate,
            downlinkRate = downRate,
            uplinkTotal = upTotal,
            downlinkTotal = downTotal,
            showTotals = showTotals,
            dnsHint = dnsHint,
            impliesDead = impliesDead,
            primary = primary,
        )
    }

    fun formatRate(bytesPerSecond: Long): String = TrafficUnits.rate(bytesPerSecond)

    /** Same units as the Windows app (shared [TrafficUnits]): Б, КБ, МБ, ГБ. */
    fun formatBytes(bytes: Long): String = TrafficUnits.bytes(bytes)
}
