package app.lernet.vpn

import android.net.ConnectivityManager
import android.net.Network

/**
 * One-off observations for the device report and the Expert start decision only. A callback
 * has no "initial list exhausted" event. A newly registered one cannot prove that a second VPN
 * is absent. Reject a read if network membership or the active route changed underneath it.
 * The live underlay, SIM rules and libbox never use this path.
 */
@Suppress("DEPRECATION")
internal fun <R> ConnectivityManager.readSnapshot(read: (Network, Boolean) -> R): List<R>? =
    checkedNetworkRead({ activeNetwork }, { allNetworks.toSet() }, read)

internal fun <N : Any, R> checkedNetworkRead(
    active: () -> N?,
    networks: () -> Set<N>,
    read: (N, Boolean) -> R,
): List<R>? {
    repeat(2) {
        val selected = active()
        val before = networks()
        if (selected == null || selected in before) {
            val result = before.map { read(it, it == selected) }
            if (networks() == before && active() == selected) return result
        }
    }
    return null
}
