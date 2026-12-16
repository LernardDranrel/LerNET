package app.lernet.review

import app.lernet.config.transfer.*

/** One shared catalogue with different transport fields, deliberately sensitive tags and a long tail. */
object ProfileEditorFixture {
    const val id = "book"
    const val url = "https://updates.example.test/PRIVATE?auth=PRIVATE"
    val dns = """{"servers":[{"type":"https","tag":"secure","server":"192.0.2.1","server_port":9443,
        "tls":{"server_name":"resolver.example"},"path":"/dns-query","headers":{"fixture":"PRIVATE"}}],"final":"secure"}"""
    val rows = (1..120).map { number ->
        val tag = "PRIVATE-$number"
        val kind = if (number == 1) "vless" else if (number == 2) "trojan" else "socks"
        val options = when (number) {
            1 -> ""","uuid":"00000000-0000-4000-8000-000000000000","tls":{"enabled":true},
                "transport":{"type":"grpc","service_name":"old","idle_timeout":"4m"}"""
            2 -> ""","password":"PRIVATE","tls":{"enabled":true},"transport":{"type":"ws","path":"/private"}"""
            else -> ""","version":"5""""
        }
        TransferOutbound("o$number", tag, kind,
            """{"type":"$kind","tag":"$tag","server":"node-$number.example","server_port":${4400+number}$options}""")
    }
    fun original(subscription: Boolean) = TransferProfile(id, if (subscription) "Подписка" else "Кассета", "JSON_PASTE", rows,
        "o1", dnsJson = dns, dnsPolicy = "TUNNEL", subscriptionUrl = url.takeIf { subscription })
    val damagedDnsGroup = """{"servers":[
        {"type":"udp","tag":"secure","server":"192.0.2.1"},
        {"type":"group","tag":"pool","mode":"fastest","servers":["secure","obsolete"],
         "error_ttl":"1m5s","win_ttl":"750ms","extra":{"x":1}}
    ],"final":"pool"}"""

    fun library(subscription: Boolean) = TransferBundle(scope = "all", selectedProfileId = id,
        profiles = listOf(original(subscription)), rules = emptyList(),
        groups = if (subscription) listOf(TransferGroup("g", "Каталог", listOf(id), subscriptionUrl = url)) else emptyList())
}
