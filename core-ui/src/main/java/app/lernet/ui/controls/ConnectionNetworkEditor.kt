package app.lernet.ui.controls

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.lernet.config.model.DisplayNames
import app.lernet.routing.ConditionKind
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
private const val UNSPECIFIED = "unspecified"

@Composable
fun ConnectionNetworkEditor(value: ConnectionNetworkSelector?, onChange: (ConnectionNetworkSelector) -> Unit) {
    val inventory = connectionNetworkInventory()
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        NetworkFields(value ?: ConnectionNetworkSelector(""), inventory, onChange)
        val current = inventory.current.asSelector()
        val identified = current.hasIdentity()
        val sameTransport = value == null || value.transport == current.transport
        if (identified && sameTransport && current.valid() && current != value) {
            InstrumentAuxKey({ onChange(current) }, Modifier.fillMaxWidth().testTag("network_use_current")) {
                val description = if (current.simSlot != null && current.subscription.isEmpty()) {
                    "любая SIM в слоте ${current.simSlot}"
                } else {
                    current.caption()
                }
                Text("Выбрать текущее подключение · $description", Modifier.testTag("network_current_label"))
            }
        }
        ConnectionAccess(inventory, value, sameTransport)
    }
}

private fun ConnectionNetworkSelector.hasIdentity(): Boolean {
    val wired = adapter.isNotEmpty() || profile.isNotEmpty()
    val mobile = subscription.isNotEmpty() || simSlot != null
    return ssid.isNotEmpty() || wired || mobile
}

@Composable
private fun ConnectionAccess(inventory: ConnectionNetworkInventory, value: ConnectionNetworkSelector?, sameTransport: Boolean) {
    val accessHint = inventory.accessHints[value?.transport]
    val hint = accessHint ?: inventory.identityHint.takeIf { sameTransport }.orEmpty()
    if (hint.isNotBlank()) {
        NetworkHint(hint)
        if (accessHint != null && value != null) {
            LocalRequestConnectionNetworkAccess.current?.let { request ->
                InstrumentAuxKey({ request(value.transport) }, Modifier.fillMaxWidth()) { Text("Доступ к сведениям о сети") }
            }
        }
    }
}

@Composable
private fun NetworkFields(
    value: ConnectionNetworkSelector,
    inventory: ConnectionNetworkInventory,
    onChange: (ConnectionNetworkSelector) -> Unit,
    simulation: Boolean = false,
    observed: Boolean = true,
    clear: () -> Unit = {}
) {
    val options = if (simulation) listOf("") + transports + UNSPECIFIED else transports
    val current = if (simulation && !observed) UNSPECIFIED else value.transport
    InstrumentSelector(
        if (simulation) "Сеть примера" else "Тип подключения", current, options,
        {
            when (it) {
                "wifi" -> "Wi-Fi"
                "ethernet" -> "Ethernet"
                "cellular" -> "Мобильная сеть"
                UNSPECIFIED -> "Не задана"
                else -> if (simulation) "Сеть не распознана" else "Выбери тип сети"
            }
        }, { if (it == UNSPECIFIED) clear() else onChange(ConnectionNetworkSelector(it)) }, "network_transport"
    )
    when (value.transport) {
        "wifi" -> WirelessFields(value, simulation, onChange)
        "ethernet" -> EthernetFields(value, inventory, simulation, onChange)
        "cellular" -> CellularFields(value, inventory, simulation, onChange)
    }
}

@Composable
private fun WirelessFields(value: ConnectionNetworkSelector, simulation: Boolean, onChange: (ConnectionNetworkSelector) -> Unit) {
    InstrumentField(
        value.ssid,
        { onChange(value.copy(ssid = it)) },
        Modifier.fillMaxWidth().testTag("network_ssid"),
        input = FieldInput(singleLine = true),
        content = FieldContent(
            label = { Text("Имя сети Wi-Fi (SSID)") },
            placeholder = { Text(if (simulation) "Имя неизвестно" else "Любая сеть Wi-Fi") },
        ),
        feedback = FieldFeedback(isError = !value.valid()),
    )
    val bytes = value.ssid.toByteArray(Charsets.UTF_8).size
    NetworkHint(
        when {
            !value.valid() -> "Имя Wi-Fi занимает $bytes из 32 байт. Убери лишние байты и управляющие символы."
            simulation -> "Пустое имя моделирует скрытый или недоступный SSID."
            else -> "Регистр важен. У разных точек доступа может быть одно имя."
        }
    )
}

@Composable
private fun EthernetFields(
    value: ConnectionNetworkSelector,
    inventory: ConnectionNetworkInventory,
    simulation: Boolean,
    onChange: (ConnectionNetworkSelector) -> Unit,
) {
    NetworkIdentity(
        "Сетевой адаптер", if (simulation) "Неизвестен" else "Любой адаптер", value.adapter,
        value.adapterName, inventory.adapters, "network_adapter"
    ) { id, label ->
        onChange(value.copy(adapter = id, adapterName = label))
    }
    NetworkIdentity(
        "Профиль сети Windows", if (simulation) "Неизвестен" else "Любой профиль", value.profile,
        value.profileName, inventory.profiles, "network_profile"
    ) { id, label ->
        onChange(value.copy(profile = id, profileName = label))
    }
    if (!simulation) NetworkHint("Для офисной сети можно выбрать и адаптер, и профиль. Тогда должны совпасть оба.")
}

@Composable
private fun CellularFields(
    value: ConnectionNetworkSelector,
    inventory: ConnectionNetworkInventory,
    simulation: Boolean,
    onChange: (ConnectionNetworkSelector) -> Unit,
) {
    SimSlotPicker(value.simSlot, simulation) { onChange(value.copy(simSlot = it)) }
    NetworkIdentity(
        "SIM или профиль eSIM", if (simulation) "Неизвестна" else "Любая SIM", value.subscription,
        value.subscriptionName, inventory.subscriptions, "network_subscription"
    ) { id, label ->
        onChange(value.copy(subscription = id, subscriptionName = label))
    }
    if (!simulation) {
        Text(
            value.simHint(inventory), Modifier.testTag("network_sim_hint"),
            style = MaterialTheme.typography.bodySmall, color = LightGuide.muted
        )
    }
}

private fun ConnectionNetworkSelector.simHint(inventory: ConnectionNetworkInventory) = when {
    simSlot?.let { it <= 0 } == true -> "Выбери номер слота, начиная с 1."
    subscription.isEmpty() && simSlot != null ->
        "Подойдёт любая SIM в слоте $simSlot. После замены карты правило продолжит действовать."
    subscription.isNotEmpty() && simSlot != null ->
        "Подойдёт только выбранная SIM в слоте $simSlot. Чтобы правило следовало за картой, выбери «Любой слот»."
    subscription.isNotEmpty() -> "Правило узнает эту SIM и в другом слоте на этом устройстве."
    inventory.subscriptions.isEmpty() -> "Сейчас подходят все мобильные сети. Можно ограничить правило одним слотом."
    else -> "Для одной SIM или eSIM выбери её по имени и оставь «Любой слот»."
}

@Composable
private fun SimSlotPicker(value: Int?, simulation: Boolean, change: (Int?) -> Unit) {
    var custom by rememberSaveable(value) { mutableStateOf(false) }
    val manual = null to "Указать номер…"
    val options = buildList<Pair<Int?, String>> {
        add(null to if (simulation) "Неизвестен" else "Любой слот")
        add(1 to "Слот 1")
        add(2 to "Слот 2")
        if (value != null && value !in 1..2) add(value to if (value > 0) "Слот $value" else "Проверь номер слота")
        add(manual)
    }
    InstrumentSelector(
        "Слот SIM для передачи данных", options.first { it.first == value }, options,
        { it.second }, { if (it == manual) custom = true else change(it.first) }, "network_sim_slot"
    )
    if (custom) {
        var number by rememberSaveable(value) { mutableStateOf(value?.takeIf { it > 0 }?.toString().orEmpty()) }
        val decision = rememberDialogDecision(value)
        val cancel = decision.once { custom = false }
        val shown = number
        val slot = shown.toIntOrNull()?.takeIf { it > 0 }
        InstrumentDialog(cancel, title = { Text("Номер слота SIM") }, text = {
            InstrumentField(
                number,
                { next ->
                    if (next.length <= 16 && next.all { it in '0'..'9' }) number = next
                },
                Modifier.fillMaxWidth().testTag("network_sim_number"),
                input = FieldInput(
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                ),
                content = FieldContent(label = { Text("Нумерация начинается с 1") }),
                feedback = FieldFeedback(isError = number.isNotEmpty() && slot == null),
            )
        }, confirmButton = {
            key(shown) {
                InstrumentCommand(
                    {
                        if (slot != null && number == shown && decision.close()) {
                            custom = false
                            change(slot)
                        }
                    }, Modifier.testTag("network_sim_apply"),
                    enabled = slot != null
                ) { Text("Выбрать") }
            }
        }, dismissButton = { InstrumentAuxKey(cancel, Modifier.testTag("network_sim_cancel")) { Text("Отмена") } })
    }
}

private fun <T> networkLabels(values: List<T>, title: (T) -> String, detail: (T) -> String): Map<T, String> {
    val counts = values.groupingBy { title(it).trim().lowercase() }.eachCount()
    val labels = values.map {
        val base = title(it)
        val extra = if (counts.getValue(base.trim().lowercase()) > 1) detail(it) else ""
        if (extra.isBlank() || extra == base) base else "$base · $extra"
    }
    return values.zip(DisplayNames.distinct(labels)).toMap()
}

@Composable
private fun NetworkIdentity(
    title: String,
    any: String,
    id: String,
    name: String,
    choices: List<ConnectionNetworkChoice>,
    tag: String,
    change: (String, String) -> Unit
) {
    val options = remember(choices, id, name, any) {
        val missing = when {
            id.isEmpty() -> null
            id.isBlank() || id.any(Char::isISOControl) -> ConnectionNetworkChoice(id, "Проверь сохранённый код")
            else -> ConnectionNetworkChoice(id, name.ifBlank { id })
        }
        (listOf(ConnectionNetworkChoice("", any)) + choices.filter { it.id.isNotBlank() } + listOfNotNull(missing))
            .distinctBy { it.id }
    }
    if (options.size == 1) {
        Text("$title · $any", Modifier.testTag(tag), color = LightGuide.muted, style = MaterialTheme.typography.bodyMedium)
        return
    }
    val selected = options.first { it.id == id }
    val labels = remember(options) {
        networkLabels(options, { it.title }) { choice ->
            if (choice.id.none(Char::isISOControl)) choice.shortId else ""
        }
    }
    InstrumentSelector(title, selected, options, labels::getValue, {
        change(it.id, if (it.id.isEmpty()) "" else it.label)
    }, tag)
}

@Composable
private fun NetworkHint(text: String) = Text(text, style = MaterialTheme.typography.bodySmall, color = LightGuide.muted)

fun ConnectionNetworkFacts.validSimulationNetwork(): Boolean =
    transport !in transports || asObservation().valid()

private fun NetworkPolicy.networkExamples(): List<ConnectionNetworkSelector> = (listOf(device) + trees)
    .flatMap { tree -> tree.nodes }
    .flatMap { node -> node.conditions.blocks }
    .filter { it.kind == ConditionKind.CONNECTION_NETWORK }
    .mapNotNull { it.connection }
    .filter { it.valid() }
    .distinctBy { it.runtimeJson() }

private fun ConnectionNetworkSelector.exampleCodes(): String = listOf(adapter, profile, subscription)
    .filter { it.isNotBlank() }
    .joinToString(" · ") { ConnectionNetworkChoice(it, "").shortId }

/** Allows replaying a saved rule from another device, including identities unavailable on this device. */
@Composable
fun SimulationNetworkEditor(
    value: ConnectionNetworkFacts,
    policy: NetworkPolicy?,
    observed: Boolean,
    onChange: (ConnectionNetworkFacts?) -> Unit
) {
    val inventory = connectionNetworkInventory()
    val selectors = remember(policy) { policy?.networkExamples().orEmpty() }
    val labels = remember(selectors) {
        networkLabels(selectors, { it.caption() }) { it.exampleCodes() }
    }
    fun choices(existing: List<ConnectionNetworkChoice>, extract: (ConnectionNetworkSelector) -> Pair<String, String>) =
        (
            existing + selectors.map(extract).filter { it.first.isNotBlank() }
                .map { (id, label) -> ConnectionNetworkChoice(id, label.ifBlank { id }) }
            ).distinctBy { it.id }
    val simulated = value.asObservation()
    fun apply(s: ConnectionNetworkSelector) = onChange(
        ConnectionNetworkFacts(
            s.transport, s.ssid, s.adapter, s.profile,
            s.simSlot, s.subscription, s.adapterName, s.profileName, s.subscriptionName
        )
    )
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (selectors.isNotEmpty()) {
            val chosen = remember(selectors, simulated) {
                val key = simulated.runtimeJson()
                selectors.firstOrNull { it.runtimeJson() == key }
            }
            InstrumentSelector<ConnectionNetworkSelector?>(
                "Подставить сеть из схемы", chosen, selectors,
                { it?.let(labels::getValue) ?: "Выбери пример" }, { it?.let(::apply) }, "network_rule_example"
            )
        }
        NetworkFields(
            simulated,
            inventory.copy(
                adapters = choices(inventory.adapters) { it.adapter to it.adapterName },
                profiles = choices(inventory.profiles) { it.profile to it.profileName },
                subscriptions = choices(inventory.subscriptions) { it.subscription to it.subscriptionName }
            ),
            ::apply, simulation = true,
            observed = observed, clear = { onChange(null) }
        )
        if (inventory.current.transport in transports && inventory.current != value) {
            InstrumentAuxKey({ onChange(inventory.current) }, Modifier.fillMaxWidth()) { Text("Подставить текущее подключение") }
        }
        if (selectors.isNotEmpty()) {
            NetworkHint(
                when {
                    !observed -> "Сеть не задана. Покажем возможные ветки. Выберите сеть, чтобы уточнить путь."
                    value.transport.isBlank() -> "Если устройство не распознало сеть, правила для конкретных сетей пропускаются."
                    else -> "Если признак сети неизвестен устройству, правило с этим признаком пропускается."
                }
            )
        }
    }
}
