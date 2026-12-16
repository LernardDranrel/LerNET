package app.lernet.ui.network

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.TelephonyNetworkSpecifier
import android.net.wifi.WifiInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.telephony.TelephonyManager
import app.lernet.engine.net.observation.EvidenceRow
import app.lernet.engine.net.observation.ObservationSource
import app.lernet.engine.net.observation.SourceState
import app.lernet.routing.ConnectionNetworkFacts
import app.lernet.vpn.DefaultNetworkMonitor
import app.lernet.vpn.locationForWifi
import app.lernet.vpn.readableSsid

/** What Android tells about the current Wi-Fi and mobile network. Read once per snapshot. Only an explicit export writes a file. */
internal data class AndroidRadio(
    val wifi: Boolean,
    /** Null while Android hides the name (no location permission or location switched off). */
    val ssid: String? = null,
    val locationGranted: Boolean = false,
    val locationOn: Boolean? = true,
    val rssiDbm: Int? = null,
    val frequencyMhz: Int? = null,
    val linkSpeedMbps: Int? = null,
    val cellular: Boolean = false,
    val operator: String? = null,
    val phoneGranted: Boolean = false,
    val radioType: String? = null,
    val signalLevel: Int? = null,
    val physicalInterface: String? = null,
    val metered: Boolean? = null,
    val roaming: Boolean? = null,
)

internal fun interface AndroidRadioReader {
    fun read(): AndroidRadio
}

/** Reject stale or ambiguous default-SIM information. No subscription identifier enters the report. */
internal fun radioSubscription(
    granted: Boolean,
    sameNetwork: Boolean,
    observed: ConnectionNetworkFacts,
    networkId: Int?,
): Int? {
    if (!granted || !sameNetwork || observed.transport != "cellular") return null
    val current = observed.subscription.substringAfterLast(':', "").toIntOrNull()?.takeIf { it >= 0 }
    val specific = networkId?.takeIf { it >= 0 }
    if (specific != null && current != null && specific != current) return null
    return specific ?: current
}

/** Report the actual data radio type. LTE plus a 5G status icon is not proof of an NR data bearer. */
@Suppress("DEPRECATION")
internal fun radioTechnology(networkType: Int): String? = when (networkType) {
    TelephonyManager.NETWORK_TYPE_GPRS -> "GPRS"
    TelephonyManager.NETWORK_TYPE_EDGE -> "EDGE"
    TelephonyManager.NETWORK_TYPE_UMTS -> "UMTS"
    TelephonyManager.NETWORK_TYPE_CDMA -> "CDMA"
    TelephonyManager.NETWORK_TYPE_EVDO_0 -> "EVDO 0"
    TelephonyManager.NETWORK_TYPE_EVDO_A -> "EVDO A"
    TelephonyManager.NETWORK_TYPE_1xRTT -> "1xRTT"
    TelephonyManager.NETWORK_TYPE_HSDPA -> "HSDPA"
    TelephonyManager.NETWORK_TYPE_HSUPA -> "HSUPA"
    TelephonyManager.NETWORK_TYPE_HSPA -> "HSPA"
    TelephonyManager.NETWORK_TYPE_IDEN -> "iDEN"
    TelephonyManager.NETWORK_TYPE_EVDO_B -> "EVDO B"
    TelephonyManager.NETWORK_TYPE_LTE -> "LTE"
    TelephonyManager.NETWORK_TYPE_EHRPD -> "eHRPD"
    TelephonyManager.NETWORK_TYPE_HSPAP -> "HSPA+"
    TelephonyManager.NETWORK_TYPE_GSM -> "GSM"
    TelephonyManager.NETWORK_TYPE_TD_SCDMA -> "TD-SCDMA"
    TelephonyManager.NETWORK_TYPE_IWLAN -> "IWLAN"
    TelephonyManager.NETWORK_TYPE_NR -> "NR · 5G"
    else -> null
}

internal class SystemRadioReader(context: Context) : AndroidRadioReader {
    private val app = context.applicationContext

    @Suppress("DEPRECATION")
    override fun read(): AndroidRadio {
        val connectivity = app.getSystemService(ConnectivityManager::class.java)
        val network = DefaultNetworkMonitor.underlyingNetwork() ?: connectivity.activeNetwork
        val caps = network?.let(connectivity::getNetworkCapabilities)?.takeIf {
            !it.hasTransport(NetworkCapabilities.TRANSPORT_VPN) && it.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        }
        val wifi = caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
        val cellular = caps?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) == true && !wifi
        val granted = app.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val locationOn = if (wifi && granted) locationForWifi(app) else null
        val info = if (wifi) {
            DefaultNetworkMonitor.currentWifiInfo(network) ?: when {
                Build.VERSION.SDK_INT < 31 -> runCatching { app.getSystemService(WifiManager::class.java)?.connectionInfo }.getOrNull()
                else -> caps.transportInfo as? WifiInfo
            }
        } else {
            null
        }
        val ssid = readableSsid(info?.ssid).takeIf { granted && locationOn == true && it.isNotEmpty() }
        val phoneGranted = app.checkSelfPermission(Manifest.permission.READ_PHONE_STATE) == PackageManager.PERMISSION_GRANTED
        fun activeSubscription(): Int? {
            if (!cellular || !phoneGranted) return null
            val sub = if (Build.VERSION.SDK_INT >= 30) {
                (connectivity.getNetworkCapabilities(network)?.networkSpecifier as? TelephonyNetworkSpecifier)?.subscriptionId
            } else {
                null
            }
            return radioSubscription(
                phoneGranted, network == DefaultNetworkMonitor.underlyingNetwork(),
                DefaultNetworkMonitor.inventory.value.current, sub
            )
        }
        val subscription = activeSubscription()
        val telephony = subscription?.let { id ->
            runCatching { app.getSystemService(TelephonyManager::class.java)?.createForSubscriptionId(id) }.getOrNull()
        }
        val operator = runCatching { telephony?.networkOperatorName?.takeIf { it.isNotBlank() } }.getOrNull()
        val radioType = if (phoneGranted) runCatching { telephony?.dataNetworkType?.let(::radioTechnology) }.getOrNull() else null
        val level = if (phoneGranted && Build.VERSION.SDK_INT >= 28) runCatching { telephony?.signalStrength?.level }.getOrNull() else null
        val iface = network?.let { connectivity.getLinkProperties(it)?.interfaceName }
        check(
            network == (DefaultNetworkMonitor.underlyingNetwork() ?: connectivity.activeNetwork) &&
                (subscription == null || subscription == activeSubscription())
        )
        val wifiAllowed = wifi &&
            granted &&
            app.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val currentSwitch = if (wifiAllowed) locationForWifi(app) else null
        val mobileAllowed = cellular &&
            phoneGranted &&
            app.checkSelfPermission(Manifest.permission.READ_PHONE_STATE) == PackageManager.PERMISSION_GRANTED
        return AndroidRadio(
            wifi = wifi,
            ssid = ssid.takeIf { wifiAllowed && currentSwitch == true },
            locationGranted = wifiAllowed,
            locationOn = currentSwitch,
            rssiDbm = info?.rssi?.takeIf { it in -127..-1 },
            frequencyMhz = info?.frequency?.takeIf { it > 0 },
            linkSpeedMbps = info?.linkSpeed?.takeIf { it > 0 },
            cellular = cellular,
            operator = operator.takeIf { mobileAllowed },
            phoneGranted = mobileAllowed,
            radioType = radioType.takeIf { mobileAllowed },
            signalLevel = level?.takeIf { mobileAllowed && it in 1..4 },
            physicalInterface = iface,
            metered = caps?.let { !it.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) },
            roaming = if (Build.VERSION.SDK_INT >= 28) {
                caps?.let {
                    !it.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_ROAMING)
                }
            } else {
                null
            },
        )
    }
}

internal object AndroidRadioText {
    const val NAME_NEEDS_PERMISSION =
        "Скрыто. Android выдаёт имя сети Wi-Fi только приложениям с доступом к геолокации. LerNET не определяет и не хранит местоположение"
    const val NAME_LOCATION_OFF = "Скрыто. Включите геолокацию, чтобы Android передала имя сети"
    const val NAME_LOCATION_UNKNOWN = "Android не сообщает, включена ли геолокация. Имя сети скрыто."
    const val TYPE_NEEDS_PERMISSION =
        "Скрыто. Чтобы узнать тип сети и уровень сигнала активной SIM, Android запрашивает доступ к состоянию телефона."
    const val TYPE_NOT_REPORTED = "Android не сообщил тип сети для этого подключения"
    fun needsPhone(source: ObservationSource): Boolean =
        source.id == "wlan" && source.rows.any { it.fields["Тип передачи данных"] == TYPE_NEEDS_PERMISSION }

    fun needsPermission(source: ObservationSource): Boolean =
        source.id == "wlan" && source.rows.any { it.fields["Имя сети"] == NAME_NEEDS_PERMISSION }

    fun source(radio: AndroidRadio, capturedAt: Long): ObservationSource {
        val visibleSsid = radio.ssid?.takeIf { radio.locationGranted && radio.locationOn == true && it.isNotBlank() }
        val type = if (!radio.phoneGranted) TYPE_NEEDS_PERMISSION else radio.radioType ?: TYPE_NOT_REPORTED
        val rows = buildList {
            if (radio.wifi) {
                add(
                    EvidenceRow(
                        "wifi", "Wi-Fi",
                        linkedMapOf(
                            "Имя сети" to when {
                                !radio.locationGranted -> NAME_NEEDS_PERMISSION
                                radio.locationOn == false -> NAME_LOCATION_OFF
                                radio.locationOn == null -> NAME_LOCATION_UNKNOWN
                                else -> visibleSsid ?: "Android не сообщила имя сети"
                            },
                            "Сигнал" to (radio.rssiDbm?.let { "$it дБм · ${signalWord(it)}" } ?: "Не передан"),
                            "Частота" to (radio.frequencyMhz?.let { "$it МГц · ${band(it)}" } ?: "Не передана"),
                            "Скорость связи с роутером" to (radio.linkSpeedMbps?.let { "$it Мбит/с" } ?: "Не передана"),
                            "Лимитная сеть" to yesNo(radio.metered),
                        ).apply { radio.physicalInterface?.let { put("Интерфейс", it) } }
                    )
                )
            }
            if (radio.cellular) {
                add(
                    EvidenceRow(
                        "cellular", "Мобильная сеть",
                        linkedMapOf(
                            "Оператор" to (if (radio.phoneGranted) radio.operator ?: "Не передан" else "Скрыто Android"),
                            "Лимитная сеть" to yesNo(radio.metered),
                            "Роуминг" to yesNo(radio.roaming),
                            "Тип передачи данных" to type,
                            "Сигнал" to (
                                if (radio.phoneGranted) {
                                    radio.signalLevel?.takeIf { it in 1..4 }?.let { "$it из 4" }
                                        ?: "Не передан"
                                } else {
                                    "Скрыто Android"
                                }
                                ),
                        ).apply { radio.physicalInterface?.let { put("Интерфейс", it) } }
                    )
                )
            }
        }
        return ObservationSource(
            "wlan", "Wi-Fi и мобильная сеть",
            "Физическое подключение телефона. Сигнал, частота и оператор попадают в файл только при экспорте снимка.",
            if (rows.isEmpty()) SourceState.EMPTY else SourceState.AVAILABLE,
            rows,
            detail = when {
                rows.isEmpty() -> "Сейчас нет подключения по Wi-Fi или мобильной сети"
                radio.wifi && visibleSsid == null -> rows.first().fields.getValue("Имя сети")
                radio.cellular && (!radio.phoneGranted || radio.radioType == null) -> type
                else -> ""
            },
            capturedAt = capturedAt,
            complete = (!radio.wifi || visibleSsid != null) &&
                (!radio.cellular || radio.phoneGranted && radio.radioType != null),
        )
    }

    private fun yesNo(value: Boolean?) = when (value) {
        true -> "Да"
        false -> "Нет"
        null -> "Не передано"
    }

    fun band(mhz: Int) = when (mhz) {
        in 2400..2500 -> "2,4 ГГц"
        in 4900..5900 -> "5 ГГц"
        in 5925..7125 -> "6 ГГц"
        else -> "другой диапазон"
    }

    fun signalWord(dbm: Int) = when {
        dbm >= -55 -> "отличный"
        dbm >= -67 -> "хороший"
        dbm >= -75 -> "средний"
        else -> "слабый"
    }
}
