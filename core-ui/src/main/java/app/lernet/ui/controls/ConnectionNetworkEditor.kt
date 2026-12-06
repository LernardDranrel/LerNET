package app.lernet.ui.controls

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.lernet.routing.ConnectionNetworkChoice
import app.lernet.routing.ConnectionNetworkFacts
import app.lernet.routing.ConnectionNetworkInventory
import app.lernet.routing.ConnectionNetworkSelector
import app.lernet.routing.policy.NetworkPolicy

val LocalConnectionNetworkInventory = staticCompositionLocalOf { ConnectionNetworkInventory() }
val LocalConnectionNetworkReader = staticCompositionLocalOf<(@Composable () -> ConnectionNetworkInventory)?> { null }
val LocalRequestConnectionNetworkAccess = staticCompositionLocalOf<((String) -> Unit)?> { null }

@Composable
fun connectionNetworkInventory(): ConnectionNetworkInventory =
    LocalConnectionNetworkReader.current?.invoke() ?: LocalConnectionNetworkInventory.current

private val transports = listOf("wifi", "ethernet", "cellular")

@Composable
fun ConnectionNetworkEditor(value: ConnectionNetworkSelector?, onChange: (ConnectionNetworkSelector) -> Unit) {
    val inventory = connectionNetworkInventory()
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        NetworkFields(value ?: ConnectionNetworkSelector(""), inventory, onChange)
        val current = inventory.current.asSelector()
        val identified = current.ssid.isNotEmpty() || current.adapter.isNotEmpty() || current.profile.isNotEmpty() ||
            current.subscription.isNotEmpty() || current.simSlot != null
        val sameTransport = value == null || value.transport == current.transport
        if (identified && sameTransport && current.valid() && current != value) {
            InstrumentAuxKey({ onChange(current) }, Modifier.fillMaxWidth().testTag("network_use_current")) {
                Text("Выбрать текущее подключение · " + current.caption())
            }
        }
        val accessHint = inventory.accessHints[value?.transport]
        val hint = accessHint ?: inventory.identityHint
        if (hint.isNotBlank()) {
            NetworkHint(hint)
            if (accessHint != null && value != null) LocalRequestConnectionNetworkAccess.current?.let { request ->
                InstrumentAuxKey({ request(value.transport) }, Modifier.fillMaxWidth()) { Text("Доступ к сведениям о сети") }
            }
        }
    }
}

@Composable
private fun NetworkFields(value: ConnectionNetworkSelector, inventory: ConnectionNetworkInventory,
                          onChange: (ConnectionNetworkSelector) -> Unit, simulation: Boolean = false) {
    val options = if (simulation) listOf("") + transports else transports
    InstrumentSelector(if (simulation) "Сеть примера" else "Тип подключения", value.transport, options,
        { when (it) {
            "wifi" -> "Wi-Fi"
            "ethernet" -> "Ethernet"
            "cellular" -> "Мобильная сеть"
            else -> if (simulation) "Неизвестна" else "Выбери тип сети"
        } }, { onChange(ConnectionNetworkSelector(it)) }, "network_transport")
    when (value.transport) {
        "wifi" -> {
            InstrumentField(value.ssid, { onChange(value.copy(ssid = it)) },
                Modifier.fillMaxWidth().testTag("network_ssid"), singleLine = true,
                label = { Text("Имя сети Wi-Fi (SSID)") },
                placeholder = { Text(if (simulation) "Имя неизвестно" else "Любая сеть Wi-Fi") },
                isError = !value.valid())
            NetworkHint(if (!value.valid()) "Имя Wi-Fi может занимать до 32 байт и не должно содержать управляющих символов."
                else if (simulation) "Пустое имя моделирует скрытый или недоступный SSID."
                else "Имя сравнивается с учётом регистра. Другие точки доступа могут использовать то же имя.")
        }
        "ethernet" -> {
            NetworkIdentity("Сетевой адаптер", if (simulation) "Неизвестен" else "Любой адаптер", value.adapter,
                value.adapterName, inventory.adapters, "network_adapter") { id, label ->
                onChange(value.copy(adapter = id, adapterName = label))
            }
            NetworkIdentity("Профиль сети Windows", if (simulation) "Неизвестен" else "Любой профиль", value.profile,
                value.profileName, inventory.profiles, "network_profile") { id, label ->
                onChange(value.copy(profile = id, profileName = label))
            }
            if (!simulation) NetworkHint("Для офисной сети можно выбрать и адаптер, и профиль. Тогда должны совпасть оба.")
        }
        "cellular" -> {
            InstrumentField(value.simSlot?.toString().orEmpty(), { raw ->
                if (raw.isEmpty()) onChange(value.copy(simSlot = null))
                else raw.toIntOrNull()?.takeIf { it > 0 }?.let { onChange(value.copy(simSlot = it)) }
            }, Modifier.fillMaxWidth().testTag("network_sim_slot"), singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                label = { Text("Слот SIM для передачи данных") }, placeholder = { Text(if (simulation) "Неизвестен" else "Любой слот") })
            NetworkIdentity("SIM или профиль eSIM", if (simulation) "Неизвестна" else "Любая SIM", value.subscription,
                value.subscriptionName, inventory.subscriptions, "network_subscription") { id, label ->
                onChange(value.copy(subscription = id, subscriptionName = label))
            }
            if (!simulation) NetworkHint("Чтобы узнавать рабочую eSIM после смены слота, выбери её по имени и оставь «Любой слот».")
        }
    }
}

@Composable
private fun NetworkIdentity(title: String, any: String, id: String, name: String, choices: List<ConnectionNetworkChoice>,
                            tag: String, change: (String, String) -> Unit) {
    val options = (listOf(ConnectionNetworkChoice("", any)) + choices +
        listOfNotNull(id.takeIf(String::isNotBlank)?.let { ConnectionNetworkChoice(it, name.ifBlank { it }) }))
        .distinctBy { it.id }
    val selected = options.first { it.id == id }
    InstrumentSelector(title, selected, options, { it.label }, { change(it.id, if (it.id.isEmpty()) "" else it.label) }, tag)
}

@Composable
private fun NetworkHint(text: String) = Text(text, style = MaterialTheme.typography.bodySmall, color = LightGuide.muted)

/** Allows replaying a saved rule from another device, including identities unavailable on this device. */
@Composable
fun SimulationNetworkEditor(value: ConnectionNetworkFacts, policy: NetworkPolicy?, onChange: (ConnectionNetworkFacts) -> Unit) {
    val inventory = connectionNetworkInventory()
    val selectors = remember(policy) {
        policy?.let { (listOf(it.device) + it.trees).flatMap { tree ->
            tree.nodes.flatMap { node -> node.conditions.blocks.mapNotNull { block -> block.connection } }
        }.filter { selector -> selector.valid() }.distinct() }.orEmpty()
    }
    fun choices(existing: List<ConnectionNetworkChoice>, extract: (ConnectionNetworkSelector) -> Pair<String, String>) =
        (existing + selectors.map(extract).filter { it.first.isNotBlank() }
            .map { (id, label) -> ConnectionNetworkChoice(id, label.ifBlank { id }) }).distinctBy { it.id }
    val simulated = value.asSelector().copy(simSlot = value.simSlot)
    fun apply(s: ConnectionNetworkSelector) = onChange(ConnectionNetworkFacts(s.transport, s.ssid, s.adapter, s.profile,
        s.simSlot, s.subscription, s.adapterName, s.profileName, s.subscriptionName))
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (selectors.isNotEmpty()) {
            InstrumentSelector<ConnectionNetworkSelector?>("Подставить сеть из схемы", selectors.firstOrNull { it == simulated }, selectors,
                { it?.caption() ?: "Выбери пример" }, { it?.let(::apply) }, "network_rule_example")
        }
        NetworkFields(simulated, inventory.copy(adapters = choices(inventory.adapters) { it.adapter to it.adapterName },
            profiles = choices(inventory.profiles) { it.profile to it.profileName },
            subscriptions = choices(inventory.subscriptions) { it.subscription to it.subscriptionName }), ::apply, simulation = true)
        if (inventory.current.transport in transports && inventory.current != value) {
            InstrumentAuxKey({ onChange(inventory.current) }, Modifier.fillMaxWidth()) { Text("Подставить текущее подключение") }
        }
        NetworkHint("Условия с неизвестным признаком пропускаются. Симулятор проверяет следующую ветку схемы.")
    }
}
