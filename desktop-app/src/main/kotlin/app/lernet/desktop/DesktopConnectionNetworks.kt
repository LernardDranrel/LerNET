package app.lernet.desktop

import app.lernet.routing.ConnectionNetworkChoice
import app.lernet.routing.ConnectionNetworkFacts
import app.lernet.routing.ConnectionNetworkInventory
import java.nio.file.Path
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.runInterruptible
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** The read-only command uses the same underlay selection as the running Windows router. */
internal class DesktopConnectionNetworks(scope: CoroutineScope, resolveExecutable: () -> Path) {
    val inventory = flow {
        var executable: Path? = null
        while (currentCoroutineContext().isActive) {
            val snapshot = try {
                val checked = executable ?: resolveExecutable().also { executable = it }
                read(checked)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                ConnectionNetworkInventory(identityHint = "Windows не передала сведения о сети. Можно заполнить условие вручную.")
            }
            emit(snapshot)
            delay(5_000)
        }
    }.flowOn(Dispatchers.IO).stateIn(
        scope, SharingStarted.WhileSubscribed(stopTimeoutMillis = 0, replayExpirationMillis = 0),
        ConnectionNetworkInventory(identityHint = "Читаем сведения о подключении…"),
    )

    private suspend fun read(executable: Path): ConnectionNetworkInventory {
        val child = ProcessBuilder(executable.toString(), "lernet-network-info")
            .redirectError(ProcessBuilder.Redirect.DISCARD).start()
        return try {
            coroutineScope {
                val output = async(Dispatchers.IO) { child.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() } }
                try {
                    check(runInterruptible { child.waitFor(5, TimeUnit.SECONDS) } && child.exitValue() == 0)
                    decodeWindowsConnectionNetworks(output.await())
                } finally {
                    if (child.isAlive) child.destroyForcibly()
                }
            }
        } finally {
            child.inputStream.close()
            child.outputStream.close()
        }
    }
}

@Serializable
private data class NetworkReport(
    val current: PhysicalInterface = PhysicalInterface(),
    val interfaces: List<PhysicalInterface> = emptyList()
)

@Serializable
private data class PhysicalInterface(
    val transport: String = "",
    val name: String = "",
    val adapter: String = "",
    val ssid: String = "",
    val profile: String = "",
    @SerialName("profile_name") val profileName: String = "",
) {
    fun facts() = ConnectionNetworkFacts(
        transport = transport, ssid = ssid.takeIf { transport == "wifi" }.orEmpty(),
        adapter = guid(adapter), adapterName = name,
        profile = guid(profile), profileName = profileName,
    )

    private fun guid(raw: String): String = runCatching {
        UUID.fromString(raw.trim().removeSurrounding("{", "}")).toString()
    }.getOrDefault("")
}

private val reportJson = Json { ignoreUnknownKeys = true }

internal fun decodeWindowsConnectionNetworks(raw: String): ConnectionNetworkInventory {
    val report = reportJson.decodeFromString<NetworkReport>(raw)
    val current = report.current.facts()
    val interfaces = (listOf(current) + report.interfaces.map { it.facts() }).filter { it.transport == "ethernet" }
    return ConnectionNetworkInventory(
        current = current,
        adapters = interfaces.filter { it.adapter.isNotEmpty() }.distinctBy { it.adapter }.map {
            ConnectionNetworkChoice(it.adapter, it.adapterName.ifBlank { it.adapter })
        },
        profiles = interfaces.filter { it.profile.isNotEmpty() }.distinctBy { it.profile }.map {
            ConnectionNetworkChoice(it.profile, it.profileName.ifBlank { it.profile })
        },
        identityHint = when {
            current.transport.isEmpty() -> "Сейчас Windows не сообщает активную физическую сеть."
            current.transport == "wifi" && current.ssid.isEmpty() ->
                "Windows скрывает имя текущей сети Wi-Fi. Проверьте доступ к местоположению в параметрах Windows."
            else -> ""
        },
    )
}
