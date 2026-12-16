package app.lernet.desktop

import androidx.compose.runtime.cache
import app.lernet.config.net.AppTraffic
import app.lernet.config.net.LocalProxyAccess
import app.lernet.config.net.LocalProxyHttp
import app.lernet.engine.net.LocalGeoIp
import app.lernet.engine.net.observation.NetworkRouteSelection
import app.lernet.ui.controls.desktopAsn
import java.io.IOException
import java.net.HttpURLConnection
import java.net.Proxy
import java.net.URI
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request

internal object ObservationExternalIp {
    private const val URL = "https://api.ipify.org"

    private val systemClient by lazy {
        OkHttpClient.Builder().proxy(Proxy.NO_PROXY)
            .connectTimeout(30, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS)
            .followRedirects(false).followSslRedirects(false)
            .build()
    }

    fun read(
        path: AppTraffic.Binding,
        onConnection: (HttpURLConnection) -> Unit = {},
        onCall: (Call) -> Unit = {},
        routedClient: OkHttpClient? = null,
    ): String = read(
        path.proxy(), onConnection, onCall = onCall, guard = path::requireCurrent,
        policyClient = if (path.route is AppTraffic.Route.Policy) path.client(routedClient ?: systemClient) else null
    )

    /**
     * With a listener, the request always uses the authenticated local proxy. Expert uses
     * an isolated socket pool bound to the confirmed policy. Only the idle path uses the OS client.
     */
    fun read(
        access: LocalProxyAccess?,
        onConnection: (HttpURLConnection) -> Unit = {},
        openConnection: (Proxy) -> HttpURLConnection = { URI(URL).toURL().openConnection(it) as HttpURLConnection },
        onCall: (Call) -> Unit = {},
        countryLookup: (String) -> String? = { ip ->
            LocalGeoIp { requireNotNull(javaClass.getResourceAsStream("/hop-geoip.idx")) }.country(ip)
        },
        guard: () -> Unit = {},
        policyClient: OkHttpClient? = null,
    ): String {
        guard()
        require(access == null || policyClient == null)
        val bytes = when {
            policyClient != null -> readRouted(policyClient, onCall, guard)
            access != null -> readRouted(proxyClient(access), onCall, guard)
            else -> readDirect(onConnection, openConnection, guard)
        }
        val ip = bytes.toString(Charsets.UTF_8).trim()
        check(bytes.size <= 64 && NetworkRouteSelection.isNumericAddress(ip)) { "Сервис вернул неожиданный ответ" }
        val country = runCatching { countryLookup(ip) }.getOrNull()
        val network = try {
            desktopAsn.find(ip)
        } catch (_: IOException) {
            null
        }
        guard()
        val time = SimpleDateFormat("HH:mm:ss", Locale.ROOT).format(Date())
        val via = when {
            policyClient != null -> "по правилам Эксперта"
            access != null -> "через подключение LerNET"
            else -> "напрямую, по текущим маршрутам Windows"
        }
        return "Внешний ${if (':' in ip) "IPv6" else "IPv4"}: $ip${country?.let { " · страна выхода $it (локальная база)" }.orEmpty()}\n" +
            network?.let { "Сеть выхода · ${it.label}\nНа устройстве · ${it.source}\n" }.orEmpty() +
            "api.ipify.org · $time · $via. " +
            "При включённом VPN это может быть сеть сервера. По ней нельзя определить домашнего провайдера."
    }

    private fun readDirect(
        onConnection: (HttpURLConnection) -> Unit,
        openConnection: (Proxy) -> HttpURLConnection,
        guard: () -> Unit
    ): ByteArray {
        val connection = openConnection(Proxy.NO_PROXY)
        try {
            onConnection(connection)
            connection.connectTimeout = 30_000
            connection.readTimeout = 30_000
            connection.instanceFollowRedirects = false
            connection.useCaches = false
            connection.setRequestProperty("Cache-Control", "no-cache")
            connection.setRequestProperty("Accept", "text/plain")
            guard()
            check(connection.responseCode == 200) { "HTTP ${connection.responseCode}" }
            return connection.inputStream.use { it.readNBytes(65) }
        } finally {
            connection.disconnect()
        }
    }

    private fun readRouted(client: OkHttpClient, onCall: (Call) -> Unit, guard: () -> Unit): ByteArray {
        val request = Request.Builder().url(URL).header("Cache-Control", "no-cache").header("Accept", "text/plain").build()
        val call = client.newCall(request)
        try {
            onCall(call)
            guard()
            return call.execute().use { response ->
                check(response.code == 200) { "HTTP ${response.code}" }
                response.body?.byteStream()?.use { it.readNBytes(65) } ?: ByteArray(0)
            }
        } finally {
            call.cancel()
        }
    }

    private fun proxyClient(access: LocalProxyAccess): OkHttpClient =
        LocalProxyHttp.via(OkHttpClient.Builder(), access)
            .connectTimeout(30, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS)
            .followRedirects(false).followSslRedirects(false)
            .cache(null)
            .build()
}
