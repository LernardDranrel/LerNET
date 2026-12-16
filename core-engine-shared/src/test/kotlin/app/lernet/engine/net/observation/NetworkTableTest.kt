package app.lernet.engine.net.observation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NetworkTableTest {
    private fun snapshot(mtu: Int = 1500, proxy: String = "Не указан для этой сети", foreignVpn: Boolean = false) = NetworkSnapshot(
        platform = "Android", startedAt = 0,
        adapters = listOf(
            ObservedAdapter(
                "w",
                30,
                "wlan0",
                "Wi-Fi",
                up = true,
                addresses = listOf("192.168.1.23/24", "fe80::1/64"),
                dns = listOf("192.168.1.1"),
                mtu = mtu
            ),
        ) + if (foreignVpn) listOf(ObservedAdapter("v", 40, "tun0", "VPN", up = true, virtual = true)) else emptyList(),
        routes = listOf(ObservedRoute("0.0.0.0/0", "192.168.1.1", "w", 30, 0)),
        sources = listOf(
            ObservationSource(
                "dns",
                "DNS",
                "",
                SourceState.AVAILABLE,
                rows = listOf(EvidenceRow("w", "wlan0", mapOf("Частный DNS" to "dns.example", "Прокси" to proxy)))
            ),
            ObservationSource(
                "vpn", "VPN", "", SourceState.AVAILABLE,
                rows = if (foreignVpn) {
                    listOf(
                        EvidenceRow("v", "tun0", mapOf("Владелец" to "Android не раскрыл владельца"))
                    )
                } else {
                    emptyList()
                }
            ),
        ),
    )

    @Test
    fun ordinaryNetworkHasNothingUnusual() {
        val sections = NetworkTable.build(snapshot())
        assertEquals(0, NetworkTable.unusualCount(sections))
        assertTrue(sections.any { it.title == "Wi-Fi и мобильная сеть" && it.rows.single().collected == Collected.UNAVAILABLE })
    }

    @Test
    fun wifiSectionReadsTheRadioSourceAndMarksHiddenValues() {
        val radio = ObservationSource(
            "wlan", "Wi-Fi и мобильная сеть", "", SourceState.AVAILABLE,
            rows = listOf(
                EvidenceRow(
                    "wifi", "Wi-Fi",
                    linkedMapOf(
                        "Имя сети" to "Скрыто. Android выдаёт имя сети…",
                        "Сигнал" to "-60 дБм · хороший"
                    )
                ),
            )
        )
        val base = snapshot()
        val rows = NetworkTable.build(base.copy(sources = base.sources + radio)).first { it.title == "Wi-Fi и мобильная сеть" }.rows
        assertEquals(listOf("Имя сети", "Сигнал"), rows.map { it.name })
        assertEquals(Collected.HIDDEN, rows[0].collected)
        assertEquals(Collected.YES, rows[1].collected)
        assertFalse(rows.any { "пока не собирает" in it.value })
    }

    @Test
    fun windowsRawWlanTextStaysOffTheTable() {
        val raw = ObservationSource(
            "wlan",
            "Wi-Fi",
            "",
            SourceState.AVAILABLE,
            rows = listOf(EvidenceRow("0", "Wi-Fi", mapOf("Interfaces" to "Name : Wi-Fi")))
        )
        val windows = snapshot().copy(platform = "Windows", sources = listOf(raw))
        assertFalse(NetworkTable.build(windows).any { it.title.startsWith("Wi-Fi") })
    }

    @Test
    fun unknownVpnOwnerIsNeverCountedAsAnAnomaly() {
        val sections = NetworkTable.build(snapshot(mtu = 1400, proxy = "192.168.1.10:3128", foreignVpn = true))
        assertEquals(2, NetworkTable.unusualCount(sections))
        assertFalse(sections.first { it.title == "VPN на устройстве" }.rows.single().unusual)
        val text = NetworkTable.copyText(snapshot(), sections, "Анализ сети · Android")
        assertTrue("MTU: 1400 байт (обычно: 1500) — необычно" in text)
        assertTrue("Необычных значений: 2" in text)
    }

    @Test fun anExplicitOrDefaultVpnUsesItsOwnIpv6GatewayAndNoPhysicalMtuTarget() {
        val base = snapshot(foreignVpn = true)
        val active = ObservationSource(
            "adapters", "Сети", "",
            rows = listOf(
                EvidenceRow("v", "tun0", mapOf("Путь приложений" to "Сеть по умолчанию для LerNET"))
            )
        )
        val s = base.copy(
            adapters = base.adapters.map { if (it.id == "v") it.copy(mtu = 1300, dns = listOf("fd00::53")) else it },
            sources = base.sources + active,
            routes = base.routes + ObservedRoute("0:0:0:0:0:0:0:0/0", "fe80::a", "v", 40, 0, metricsKnown = false)
        )
        val rows = NetworkTable.build(s).flatMap { it.rows }
        assertEquals("v", NetworkTable.preferredAdapter(s)?.id)
        assertEquals("fe80::a", rows.single { it.name == "Шлюз IPv6" }.value)
        assertEquals("fd00::53", rows.single { it.name == "DNS-серверы" }.value)
        assertFalse(rows.any { it.unusual })
        val other = NetworkTable.build(s, "w").flatMap { it.rows }
        assertEquals("192.168.1.1", other.single { it.name == "DNS-серверы" }.value)
        assertFalse(other.any { it.name == "Сеть LerNET по умолчанию" })
        assertFalse(NetworkTable.build(s, "gone").flatMap { it.rows }.any { "fd00::53" in it.value })
    }

    @Test fun failedRoutesAndRadioAreGapsAndVirtualSwitchIsNeverCountedAsVpn() {
        val s = snapshot().copy(
            platform = "Windows", routes = emptyList(),
            adapters = listOf(
                ObservedAdapter("v", 88, "vSwitch", up = true, virtual = true),
                ObservedAdapter("lan", 14, "LAN", up = true)
            ),
            sources = listOf(
                ObservationSource("wlan", "Wi-Fi", "", SourceState.ACCESS_DENIED),
                ObservationSource("routes", "Таблица", "", SourceState.TIMEOUT),
                ObservationSource(
                    "vpn-user", "VPN", "",
                    rows = listOf(
                        EvidenceRow(
                            "v", "Профиль",
                            mapOf("Name" to "Работа", "ConnectionStatus" to "Connected")
                        )
                    )
                )
            )
        )
        val rows = NetworkTable.build(s, "lan").flatMap { it.rows }
        assertEquals("Работа", rows.single { it.name == "VPN" }.value)
        assertTrue(rows.single { it.name == "Доступ к данным" }.collected == Collected.HIDDEN)
        assertFalse(rows.any { it.unusual })
        assertTrue(rows.single { it.name == "Маршрут по умолчанию" }.collected == Collected.UNAVAILABLE)
        assertTrue(NetworkTable.build(s.copy(sources = emptyList())).none { "VPN" in it.title })
    }

    @Test fun theAndroidScopeNoticeIsNotACollectionFailure() {
        val base = snapshot()
        val s = base.copy(sources = base.sources + ObservationSource("platform-limits", "Границы", "", SourceState.UNSUPPORTED))
        assertTrue(SnapshotComparison(base, s).gaps.isEmpty())
        assertTrue(SnapshotComparison(base, s).changes.isEmpty())
        assertFalse(NetworkObservationAnalysis.analyze(s).any { it.code == "partial-snapshot" })
    }

    @Test
    fun freeFieldsAreNeverJudged() {
        val sections = NetworkTable.build(snapshot())
        val dns = sections.first { it.title == "DNS" }.rows
        assertFalse(dns.any { it.unusual })
    }
}
