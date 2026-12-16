package app.lernet.vpn.expert

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.os.Process
import androidx.annotation.StringRes
import app.lernet.R
import app.lernet.vpn.DefaultNetworkMonitor
import app.lernet.vpn.VpnRuntime
import app.lernet.vpn.readSnapshot
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

enum class AndroidVpnLockdown {
    ENABLED,
    DISABLED,
    UNKNOWN;

    companion object {
        /** Android reports always-on lockdown only to the running VPN service (Android 10+). */
        fun read(): AndroidVpnLockdown {
            val service = VpnRuntime.current()
            return when {
                service == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.Q -> UNKNOWN
                else -> try {
                    if (service.isLockdownEnabled) ENABLED else DISABLED
                } catch (_: RuntimeException) {
                    // The service may already have lost the platform permission.
                    UNKNOWN
                }
            }
        }
    }
}

enum class AndroidVpnUse(@get:StringRes val startBlock: Int? = null) {
    AVAILABLE,
    LERNET,
    OTHER(R.string.expert_platform_other_vpn),
    UNKNOWN(R.string.expert_vpn_unavailable),
}

data class AndroidExpertEnvironmentState(
    val vpn: AndroidVpnUse,
    val lockdown: AndroidVpnLockdown,
    val packageAttributionAvailable: Boolean,
) {
    val crashProtectionVerified: Boolean
        get() = vpn == AndroidVpnUse.LERNET && lockdown == AndroidVpnLockdown.ENABLED
}

/** Do not collapse two VPNs into one just because one is ours or both have a missing name. */
internal fun vpnUse(evidence: List<AndroidVpnUse>?, serviceRunning: Boolean): AndroidVpnUse = when {
    evidence == null -> AndroidVpnUse.UNKNOWN
    AndroidVpnUse.OTHER in evidence -> AndroidVpnUse.OTHER
    AndroidVpnUse.UNKNOWN in evidence -> AndroidVpnUse.UNKNOWN
    AndroidVpnUse.LERNET !in evidence -> AndroidVpnUse.AVAILABLE
    serviceRunning -> AndroidVpnUse.LERNET
    else -> AndroidVpnUse.UNKNOWN
}

/** Inspecting networks never requests VPN permission. Only a confirmed start may call prepare. */
@Singleton
class AndroidExpertEnvironment @Inject constructor(@param:ApplicationContext private val context: Context) {
    private val manager = context.getSystemService(ConnectivityManager::class.java)

    fun inspect(): AndroidExpertEnvironmentState {
        val service = VpnRuntime.current()
        val tun = DefaultNetworkMonitor.currentTunName()
        val evidence = try {
            manager.readSnapshot { network, _ ->
                val caps = manager.getNetworkCapabilities(network) ?: return@readSnapshot AndroidVpnUse.UNKNOWN
                when {
                    !caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) -> AndroidVpnUse.AVAILABLE
                    Build.VERSION.SDK_INT >= Build.VERSION_CODES.R -> {
                        if (caps.ownerUid == Process.myUid()) AndroidVpnUse.LERNET else AndroidVpnUse.OTHER
                    }
                    tun != null && manager.getLinkProperties(network)?.interfaceName == tun -> AndroidVpnUse.LERNET
                    else -> AndroidVpnUse.OTHER
                }
            }
        } catch (_: RuntimeException) {
            // A missing service or a revoked network permission is not proof of an idle platform.
            null
        }
        val lockdown = AndroidVpnLockdown.read()
        val stable = service === VpnRuntime.current() && tun == DefaultNetworkMonitor.currentTunName()
        return AndroidExpertEnvironmentState(
            vpn = vpnUse(evidence.takeIf { stable }, service != null),
            lockdown = lockdown,
            packageAttributionAvailable = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q,
        )
    }
}
