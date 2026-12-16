package app.lernet.desktop

import app.lernet.config.net.AppTraffic
import app.lernet.desktop.observation.ObservationConnectionSlot
import app.lernet.desktop.observation.WindowsNetworkObservation
import app.lernet.desktop.observation.WindowsObservationEvents
import app.lernet.desktop.observation.WindowsObservationTrace
import app.lernet.engine.net.observation.NetworkSnapshot
import app.lernet.engine.net.observation.ObservationSource
import java.awt.Frame
import java.io.File
import java.nio.file.Path

internal class DesktopObservationAccess(
    val snapshot: () -> NetworkSnapshot = { WindowsNetworkObservation().collect() },
    val select: (owner: Frame?, suggested: String?) -> Path? = ::chooseReportFile,
    val trace: () -> WindowsObservationTrace = {
        WindowsObservationTrace(DesktopStore.defaultDirectory().resolve("network-observation").toFile())
    },
    val readEvents: (File) -> ObservationSource = { WindowsObservationEvents().readTrace(it) },
    val publicIp: (AppTraffic.Binding, ObservationConnectionSlot, Long) -> String = { path, slot, request ->
        ObservationExternalIp.read(
            path,
            onConnection = { slot.attach(it, request) },
            onCall = { slot.attach(it, request) },
        )
    },
)

private fun chooseReportFile(owner: Frame?, suggested: String?) = DesktopDocument.report(suggested).choose(owner)
