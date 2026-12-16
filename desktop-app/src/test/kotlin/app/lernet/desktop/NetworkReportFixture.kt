package app.lernet.desktop

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import app.lernet.config.net.AppTraffic
import app.lernet.engine.net.observation.EvidenceRow
import app.lernet.engine.net.observation.NetworkObservationAnalysis
import app.lernet.engine.net.observation.NetworkSnapshot
import app.lernet.engine.net.observation.ObservationSource
import app.lernet.engine.net.observation.ObservedAdapter
import app.lernet.engine.net.observation.ObservedRoute
import app.lernet.engine.net.observation.ReportContents
import app.lernet.review.recordFrame
import java.io.File
import org.jetbrains.skia.EncodedImageFormat
import org.junit.Assert.assertTrue

/** Detached render only: no window, controller, VPN service, system command or network request. */
internal abstract class NetworkReportFixture {
    protected var frameTime = 0L

    protected class Actions {
        var requests = 0
        var recordings = 0
        val files = mutableListOf<ReportContents>()
    }

    @OptIn(ExperimentalComposeUiApi::class)
    protected fun withNetworkReview(review: (ImageComposeScene, Actions) -> Unit) {
        val actions = Actions()
        val snapshot = fixtureSnapshot()
        AppTraffic.set(AppTraffic.Route.Direct)
        val scene = ImageComposeScene(920, 920) {
            MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                DesktopNetworkObservation(
                    DesktopReport(snapshot, previous = null, busy = false, error = null),
                    DesktopReportActions(onRefresh = {}, onExport = { actions.files.add(it) }),
                    DesktopAddressReading(onProbe = { actions.requests++ }, probeResult = null),
                    DesktopTraceReading(
                        onStartTrace = { actions.recordings++ },
                        onStopTrace = {},
                        traceRunning = false,
                        traceStatus = "",
                    ),
                )
            }
        }
        try {
            pumpFrames(scene)
            review(scene, actions)
        } finally {
            scene.close()
            AppTraffic.set(AppTraffic.Route.Direct)
        }
    }

    @OptIn(ExperimentalComposeUiApi::class)
    protected fun action(scene: ImageComposeScene, name: String): () -> Boolean {
        val node = allNodes(scene).single {
            it.config.contains(SemanticsActions.OnClick) &&
                (
                    tag(it) == name ||
                        it.config.getOrElseNullable(SemanticsProperties.Text) { null }?.any { text -> text.text == name } == true
                    )
        }
        return requireNotNull(node.config[SemanticsActions.OnClick].action)
    }

    @OptIn(ExperimentalComposeUiApi::class)
    protected fun allNodes(scene: ImageComposeScene) = scene.semanticsOwners.flatMap { nodes(it.rootSemanticsNode) }

    @OptIn(ExperimentalComposeUiApi::class)
    protected fun selectPage(scene: ImageComposeScene, id: String) {
        val chapter = when (id) {
            "OVERVIEW" -> "Выводы"
            "ADAPTERS", "ROUTES", "DNS", "FILTERS" -> "Путь"
            "APPS", "SYSTEM", "EVENTS" -> "Устройство"
            else -> "История"
        }
        clickTag(scene, "report-chapter-$chapter")
        if (id != "OVERVIEW") clickTag(scene, "report-page-$id")
    }

    @OptIn(ExperimentalComposeUiApi::class)
    protected fun clickTag(scene: ImageComposeScene, wanted: String, scroll: Boolean = false) {
        var match = allNodes(scene).firstOrNull { tag(it) == wanted }
        if (match == null && scroll) {
            repeat(12) {
                if (match == null) {
                    allNodes(scene).filter {
                        it.config.contains(SemanticsActions.ScrollBy) && it.config.contains(SemanticsProperties.VerticalScrollAxisRange)
                    }.maxByOrNull { it.boundsInRoot.width }?.let {
                        it.config[SemanticsActions.ScrollBy].action?.invoke(0f, 180f)
                    }
                    pumpFrames(scene)
                    match = allNodes(scene).firstOrNull { tag(it) == wanted }
                }
            }
        }
        assertTrue("Missing click target $wanted", match != null)
        assertTrue(checkNotNull(match!!.config[SemanticsActions.OnClick].action).invoke())
        pumpFrames(scene)
    }

    @OptIn(ExperimentalComposeUiApi::class)
    protected fun scroll(scene: ImageComposeScene, distance: Float) {
        allNodes(scene).filter {
            it.config.contains(SemanticsActions.ScrollBy) && it.config.contains(SemanticsProperties.VerticalScrollAxisRange)
        }.maxByOrNull { it.boundsInRoot.width }?.config?.get(SemanticsActions.ScrollBy)?.action?.invoke(0f, distance)
        pumpFrames(scene)
    }

    @OptIn(ExperimentalComposeUiApi::class)
    protected fun clickText(scene: ImageComposeScene, wanted: String) {
        val node = allNodes(scene).first {
            it.config.contains(SemanticsActions.OnClick) &&
                it.config.getOrElseNullable(SemanticsProperties.Text) { null }?.any { text -> text.text.contains(wanted) } == true
        }
        assertTrue(checkNotNull(node.config[SemanticsActions.OnClick].action).invoke())
        pumpFrames(scene)
    }

    @OptIn(ExperimentalComposeUiApi::class)
    protected fun assertText(scene: ImageComposeScene, wanted: String) {
        assertTrue(
            "Missing explanation $wanted",
            allNodes(scene).any { node ->
                node.config.getOrElseNullable(SemanticsProperties.Text) { null }?.any { it.text.contains(wanted) } == true
            }
        )
    }

    @OptIn(ExperimentalComposeUiApi::class)
    protected fun pumpFrames(scene: ImageComposeScene) {
        repeat(8) {
            Snapshot.sendApplyNotifications()
            frameTime += 50_000_000
            scene.render(frameTime).close()
        }
    }

    @OptIn(ExperimentalComposeUiApi::class)
    protected fun saveFrame(scene: ImageComposeScene, destination: File) {
        frameTime += 50_000_000
        val image = scene.render(frameTime)
        try {
            val encoded = checkNotNull(image.encodeToData(EncodedImageFormat.PNG))
            try {
                destination.writeBytes(encoded.bytes)
                recordFrame(destination.name, scene)
            } finally {
                encoded.close()
            }
        } finally {
            image.close()
        }
    }
    protected fun nodes(node: SemanticsNode): List<SemanticsNode> = listOf(node) + node.children.flatMap(::nodes)
    protected fun tag(node: SemanticsNode): String? = node.config.getOrElseNullable(SemanticsProperties.TestTag) { null }

    protected fun fixtureSnapshot(): NetworkSnapshot {
        val time = 1_790_780_000_000
        val adapters = listOf(
            ObservedAdapter(
                "wifi-guid", 8, "Wi-Fi", "Intel Wi-Fi · используемая сеть", true,
                addresses = listOf("192.0.2.22/24"), dns = listOf("192.0.2.1"), metric = 25, mtu = 1500
            ),
            ObservedAdapter(
                "ethernet-guid", 4, "Ethernet", "Intel Ethernet · кабель отключён", false,
                addresses = listOf("198.51.100.22/24"), metric = 5, mtu = 1500
            ),
        )
        val routes = listOf(
            ObservedRoute("0.0.0.0/0", "192.0.2.1", "wifi-guid", 8, 0, 25),
            ObservedRoute("0.0.0.0/0", "198.51.100.1", "ethernet-guid", 4, 0, 5),
            ObservedRoute("224.0.0.0/4", "0.0.0.0", "ethernet-guid", 4, 256, 5)
        )
        fun source(id: String, title: String, vararg rows: EvidenceRow) = ObservationSource(
            id,
            title,
            "",
            rows = rows.toList(),
            capturedAt = time
        )
        val sources = listOf(
            source(
                "adapters", "Сетевые адаптеры",
                *adapters.map {
                    EvidenceRow(
                        it.id, it.name,
                        linkedMapOf(
                            "Status" to if (it.up) "Up" else "Disconnected", "InterfaceDescription" to it.description,
                            "InterfaceIndex" to it.index.toString(), "MTU" to "1500"
                        )
                    )
                }.toTypedArray()
            ),
            source(
                "routes", "Таблица маршрутов",
                *routes.mapIndexed { index, route ->
                    EvidenceRow(
                        "route-$index", route.prefix,
                        linkedMapOf(
                            "DestinationPrefix" to route.prefix, "NextHop" to route.nextHop,
                            "InterfaceIndex" to route.interfaceIndex.toString(), "RouteMetric" to route.metric.toString()
                        )
                    )
                }.toTypedArray()
            ),
        ) + additionalSources(time)
        val base = NetworkSnapshot(
            platform = "Windows · демонстрационные данные", startedAt = time - 3000, finishedAt = time,
            elevated = true, adapters = adapters, routes = routes, sources = sources
        )
        return base.copy(findings = NetworkObservationAnalysis.analyze(base))
    }

    private fun additionalSources(time: Long): List<ObservationSource> {
        fun source(id: String, title: String, vararg rows: EvidenceRow) = ObservationSource(
            id,
            title,
            "",
            rows = rows.toList(),
            capturedAt = time
        )
        return listOf(
            source(
                "dns",
                "DNS-серверы",
                EvidenceRow("wifi-dns", "Wi-Fi", mapOf("InterfaceAlias" to "Wi-Fi", "ServerAddresses" to "192.0.2.1"))
            ),
            source(
                "vpn-user", "Профили VPN пользователя",
                EvidenceRow(
                    "office",
                    "Корпоративный VPN",
                    mapOf("TunnelType" to "Sstp", "ConnectionStatus" to "Disconnected", "SplitTunneling" to "True")
                )
            ),
            source(
                "wfp", "Фильтры Windows",
                EvidenceRow(
                    "filter",
                    "Пример фильтра",
                    mapOf("Action" to "Allow", "Direction" to "Outbound", "Conditions" to "Приложение и адрес")
                )
            ),
            source(
                "bindings", "Компоненты адаптеров",
                EvidenceRow(
                    "binding",
                    "IPv4 · Wi-Fi",
                    mapOf("InterfaceAlias" to "Wi-Fi", "Enabled" to "True", "ComponentID" to "ms_tcpip")
                )
            ),
            source(
                "events", "События сети",
                EvidenceRow(
                    "event",
                    "Смена сети",
                    mapOf("Event ID" to "10000", "Источник" to "NetworkProfile", "Время UTC" to "2026-09-30T10:00:00Z")
                )
            ),
        )
    }
}
