package app.lernet.ui.controls

import app.lernet.config.net.AppTraffic

/** Presentation only. Never put a binding or listener credentials into a saved report. */
enum class IpCheckPath(val title: String) {
    DEVICE("Через сеть устройства"),
    POLICY("По правилам Эксперта"),
    LISTENER("Через подключение LerNET"),
    WAIT("Подключение перестраивается"),
}

fun AppTraffic.Route.ipCheckPath(): IpCheckPath = when (this) {
    AppTraffic.Route.Direct -> IpCheckPath.DEVICE
    is AppTraffic.Route.Policy -> IpCheckPath.POLICY
    is AppTraffic.Route.Through -> IpCheckPath.LISTENER
    AppTraffic.Route.Closed -> IpCheckPath.WAIT
}
