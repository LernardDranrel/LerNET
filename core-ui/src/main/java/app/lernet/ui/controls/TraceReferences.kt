package app.lernet.ui.controls

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import app.lernet.config.net.AppTraffic
import app.lernet.engine.net.HopNetworkDetails
import app.lernet.engine.net.HopReferenceSession
import app.lernet.engine.net.LocalAsn
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val RIPE_DISCLOSURE =
    "Страну и сеть узла LerNET ищет на устройстве. " +
        "Для уточнения имени и подсети сервис RIPEstat получит выбранные публичные IP и номера сетей."

/** Ephemeral, scoped to a single trace. Import and replay never contact a registry. */
class TraceReferences internal constructor(val addresses: List<String>) {
    private var local by mutableStateOf<Map<String, HopNetworkDetails>>(emptyMap())
    private var online by mutableStateOf<Map<String, HopNetworkDetails>>(emptyMap())
    internal var status by mutableStateOf("")
        private set
    internal var busy by mutableStateOf(false)
        private set
    private var operation: HopReferenceSession? = null
    private var task: Job? = null

    /** Prefer facts recorded at this hop. Even the same IP can occur twice with different observations. */
    fun reading(ip: String?, measured: HopNetworkDetails): HopNetworkDetails? {
        if (ip == null || ip !in addresses) return null
        val known = measured.takeIf { it.asn != null || it.holder != null } ?: local[ip]
        val remote = online[ip] ?: return known ?: measured.takeIf { it.prefix != null || it.ptr != null || it.registeredTo != null }
        if (remote.asn != null || remote.holder != null || known == null) return remote.copy(source = "RIPEstat")
        return remote.copy(
            asn = known.asn, holder = known.holder,
            source = "${known.source ?: "Данные измерения"} · RIPEstat"
        )
    }

    internal suspend fun readLocal(index: LocalAsn) {
        local = localNetworks(index, addresses)
    }

    internal fun request(path: AppTraffic.Binding, chosen: List<String>, scope: CoroutineScope) {
        if (busy || chosen.isEmpty() || !addresses.containsAll(chosen)) return
        if (!path.current || path.route == AppTraffic.Route.Closed) {
            status = "Подключение изменилось. Откройте справку заново."
            return
        }
        val reading = HopReferenceSession(path)
        operation = reading
        busy = true
        status = "Запрашиваем справку · 0 из ${chosen.size}"
        online = emptyMap()
        task = scope.launch {
            try {
                reading.collect(chosen) { n, data ->
                    if (operation === reading) {
                        status = "Запрашиваем справку · $n из ${chosen.size}"
                        online = data
                    }
                }
                if (operation === reading) {
                    status = if (online.isEmpty()) {
                        "Справочных данных нет. Узлы и время их ответов остаются на карте."
                    } else {
                        "RIPEstat · получено ${online.size} из ${chosen.size}. Выберите узел, чтобы увидеть его сеть."
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (operation === reading) {
                    status = if (!path.current) {
                        "Путь изменился. При необходимости повторите запрос."
                    } else {
                        "Справка недоступна. Проверку пути можно продолжать."
                    }
                }
            } finally {
                reading.close()
                if (operation === reading) {
                    busy = false
                    operation = null
                    task = null
                }
            }
        }
    }

    internal fun cancel() {
        val request = operation ?: return
        operation = null
        request.close()
        task?.cancel()
        task = null
        busy = false
        status = "Запрос справки остановлен"
    }
}

internal suspend fun localNetworks(index: LocalAsn, addresses: List<String>): Map<String, HopNetworkDetails> {
    if (addresses.isEmpty()) return emptyMap()
    return withContext(Dispatchers.IO) {
        try {
            index.lookup(addresses).mapValues { (_, origin) ->
                HopNetworkDetails(origin.number, origin.description, null, null, null, "На устройстве · ${origin.source}")
            }
        } catch (_: IOException) {
            // Trace results remain useful even if the packaged directory is unavailable.
            emptyMap()
        }
    }
}

@Composable
fun rememberTraceReferences(target: String, finishedAt: Long?, addresses: List<String>): TraceReferences {
    val state = remember(target, finishedAt, addresses) { TraceReferences(HopReferenceSession.eligible(addresses)) }
    val directory = localInstrumentAsn()
    LaunchedEffect(state, directory) { state.readLocal(directory) }
    DisposableEffect(state) { onDispose { state.cancel() } }
    return state
}

@Composable
fun TraceReferenceControls(state: TraceReferences) {
    if (state.addresses.isEmpty()) return
    var choose by remember(state) { mutableStateOf<AppTraffic.Binding?>(null) }
    val scope = rememberCoroutineScope()
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        InstrumentAuxKey({ if (state.busy) state.cancel() else choose = AppTraffic.bind() }, Modifier.testTag("trace-registry")) {
            Text(if (state.busy) "Остановить запрос" else "Уточнить в RIPEstat")
        }
        if (state.status.isNotEmpty()) Text(state.status, color = LightGuide.muted, style = MaterialTheme.typography.bodySmall)
    }
    choose?.let { proposed ->
        ReferenceDialog(state, proposed, { choose = null }) { addresses ->
            choose = null
            state.request(proposed, addresses, scope)
        }
    }
}

@Composable
private fun ReferenceDialog(
    state: TraceReferences,
    proposed: AppTraffic.Binding,
    close: () -> Unit,
    request: (List<String>) -> Unit,
) {
    val path = AppTraffic.bindings.collectAsState().value
    val changed = path !== proposed
    val allowed = !changed && path.route != AppTraffic.Route.Closed
    var selected by remember(state) { mutableStateOf(state.addresses.toSet()) }
    val channel = path.route.channelLabel()
    InstrumentDialog(close, title = { Text("Справка об узлах") }, text = {
        DialogList(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            item {
                Text(
                    RIPE_DISCLOSURE,
                    style = MaterialTheme.typography.bodyMedium
                )
            }
            if (changed) {
                item {
                    Text(
                        "Подключение изменилось. Откройте справку заново, чтобы подтвердить новый путь.",
                        color = LightGuide.warning, modifier = Modifier.testTag("trace-registry-changed")
                    )
                }
            }
            item { Text(channel, color = LightGuide.accent, style = MaterialTheme.typography.titleSmall) }
            referenceAddresses(state.addresses, selected) { selected = it }
            item {
                Text(
                    "Регистрация сети не определяет физическое положение узла.", color = LightGuide.muted,
                    style = MaterialTheme.typography.bodySmall
                )
            }
        }
    }, confirmButton = {
        InstrumentCommand({
            if (allowed && proposed.current) {
                request(state.addresses.filter { it in selected })
            }
        }, modifier = Modifier.testTag("trace-registry-confirm"), enabled = selected.isNotEmpty() && allowed) {
            Text("Запросить · ${selected.size}")
        }
    }, dismissButton = { InstrumentKey(close) { Text("Отмена") } })
}

private fun AppTraffic.Route.channelLabel() = when (this) {
    AppTraffic.Route.Direct -> "Запрос через сеть устройства"
    is AppTraffic.Route.Policy -> "Запрос по правилам Эксперта"
    is AppTraffic.Route.Through -> "Запрос через подключение LerNET"
    AppTraffic.Route.Closed -> "Дождитесь восстановления подключения"
}

private fun LazyListScope.referenceAddresses(addresses: List<String>, selected: Set<String>, change: (Set<String>) -> Unit) {
    if (addresses.size > 1) {
        item {
            val all = selected.size == addresses.size
            InstrumentAuxKey({ change(if (all) emptySet() else addresses.toSet()) }) {
                Text(if (all) "Снять выбор" else "Выбрать все")
            }
        }
    }
    items(addresses, key = { it }) { address ->
        val checked = address in selected
        InstrumentToggleRow(checked, { keep ->
            change(if (keep) selected + address else selected - address)
        }, role = Role.Checkbox) {
            Text(address, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@Composable
fun TraceTime(finishedAt: Long?) {
    if (finishedAt != null) {
        val stamp = remember(finishedAt) { SimpleDateFormat("dd.MM · HH:mm:ss", Locale.ROOT).format(Date(finishedAt)) }
        Text("Измерение · $stamp", style = MaterialTheme.typography.labelSmall, color = LightGuide.muted)
    }
}

@Composable
internal fun TraceReferenceReading(data: HopNetworkDetails?) {
    if (data == null) return
    val summary = listOfNotNull(data.asn?.let { "AS$it" }, data.holder, data.prefix, data.ptr, data.registeredTo)
        .distinct().joinToString(" · ")
    if (summary.isNotBlank()) {
        SelectionContainer {
            Text(summary, style = MaterialTheme.typography.bodySmall, color = LightGuide.ink, modifier = Modifier.testTag("trace_network"))
        }
        Text(
            data.source ?: "Данные измерения",
            Modifier.testTag("trace_network_source"), color = LightGuide.muted, style = MaterialTheme.typography.labelSmall,
        )
    }
}
