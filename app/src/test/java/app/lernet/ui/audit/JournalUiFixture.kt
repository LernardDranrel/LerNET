package app.lernet.ui.audit

import app.lernet.engine.live.LiveConn
import app.lernet.engine.live.LiveConnStatus
import app.lernet.engine.live.LiveVia

abstract class JournalUiFixture : ScreenFixture() {
    private fun conn(id: String, app: String, host: String, via: LiveVia, rule: String?, status: LiveConnStatus) = LiveConn(
        id = id, app = app, uid = 10123,
        destHost = host, destPort = 443, domain = host, outbound = if (via == LiveVia.PROXY) "proxy" else "direct",
        via = via, uplink = 2400,
        downlink = 81000, rule = rule, status = status, protocol = "tls", transport = "tcp", createdAt = 1_700_000_000_000,
    )

    protected val rows = listOf(
        conn("1", "org.telegram.messenger", "149.154.167.50", LiveVia.PROXY, "Иначе", LiveConnStatus.OPEN),
        conn("2", "com.android.chrome", "youtube.com", LiveVia.PROXY, "YouTube", LiveConnStatus.CLOSED),
        conn("3", "ru.sberbankmobile", "online.sberbank.ru", LiveVia.DIRECT, "Банки напрямую", LiveConnStatus.OPEN),
        conn("4", "com.android.chrome", "ya.ru", LiveVia.DIRECT, "Страна: RU", LiveConnStatus.UNFINISHED),
    )
}
