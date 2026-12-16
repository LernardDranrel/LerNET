package app.lernet.ui.controls

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import app.lernet.routing.AddressPrefix
import app.lernet.routing.ConditionBlock
import app.lernet.routing.ConditionKind
import app.lernet.routing.DestinationPorts
import app.lernet.routing.PatternSign
import app.lernet.routing.PrefixImport
import app.lernet.routing.TransportNetwork

/** A modal owns the temporary input. A partial number never becomes a silently omitted filter. */
@Composable
fun RouteValueEditor(block: ConditionBlock, change: (ConditionBlock) -> Unit) {
    val port = block.kind == ConditionKind.PORT
    val network = block.kind == ConditionKind.NETWORK
    var editing by rememberSaveable(block) { mutableStateOf<Int?>(null) }
    var batch by rememberSaveable(block) { mutableStateOf(false) }
    fun set(values: List<String>) = change(block.copy(values = values.distinct()))
    if (network) {
        TransportChoices(block, ::set)
    } else {
        RouteValueShelf(
            block.displayValues(), if (port) "Порты" else "IP и подсети", { editing = it },
            { index -> set(block.values.filterIndexed { i, _ -> i != index }) }
        )
    }
    if (block.values.size > 1 && block.values.none(PatternSign::negated)) {
        Text(
            "Достаточно одного совпадения из списка.", color = LightGuide.muted, style = MaterialTheme.typography.bodySmall
        )
    }
    if (network) return
    InstrumentKey({ editing = -1 }, Modifier.fillMaxWidth().testTag("route_value_add")) {
        Text(if (port) "Добавить порт или диапазон" else "Добавить IP или подсеть")
    }
    if (!port) InstrumentAuxKey({ batch = true }, Modifier.fillMaxWidth().testTag("route_prefix_batch")) { Text("Вставить список") }
    if (batch) {
        PrefixBatch(block.values, { batch = false }) { values ->
            set(block.values + values)
            batch = false
        }
    }
    editing?.let { index ->
        val original = block.values.getOrNull(index).orEmpty()
        val commit: (String) -> Unit = { value ->
            if (index < 0) {
                set(block.values + value)
            } else if (index in block.values.indices) {
                set(block.values.toMutableList().apply { set(index, value) })
            }
            editing = null
        }
        key(block, index) {
            if (port) PortInput(original, { editing = null }, commit) else PrefixInput(original, { editing = null }, commit)
        }
    }
}

@Composable
private fun TransportChoices(block: ConditionBlock, set: (List<String>) -> Unit) {
    Text(
        "Транспорт пакета. Для Wi-Fi, Ethernet или SIM выберите «Сеть подключения».",
        style = MaterialTheme.typography.bodySmall, color = LightGuide.muted
    )
    TransportNetwork.values.forEach { raw ->
        val note = when (raw) {
            "tcp" -> "Передача с подтверждением"
            "udp" -> "Датаграммы, включая QUIC"
            else -> "Служебные сообщения, включая ping"
        }
        fun selected(negative: Boolean) = TransportNetwork.selected(block.values, raw, negative)
        fun choose(negative: Boolean) = set(TransportNetwork.toggle(block.values, raw, negative))
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val compact = maxWidth < 306.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    InstrumentChoice(selected(false), { choose(false) }, {
                        if (compact) Text(raw.uppercase()) else Text(raw.uppercase() + " · " + note, Modifier.fillMaxWidth())
                    }, modifier = Modifier.weight(if (compact) 1f else 2f).fillMaxHeight().testTag("route_network_" + raw))
                    InstrumentChoice(
                        selected(true), { choose(true) }, { Text("Кроме " + raw.uppercase()) },
                        modifier = Modifier.weight(1f).fillMaxHeight().testTag("route_network_except_" + raw)
                    )
                }
                if (compact) Text(note, style = MaterialTheme.typography.bodySmall, color = LightGuide.muted)
            }
        }
    }
    block.values.forEachIndexed { index, value ->
        if (!TransportNetwork.valid(value)) {
            val label = "Неизвестный транспорт · " + value.trim().ifEmpty { "пустое значение" }
            InstrumentAuxKey(
                { set(block.values.filterIndexed { i, _ -> i != index }) },
                Modifier.fillMaxWidth().testTag("route_remove_" + index)
            ) {
                Text(label, Modifier.weight(1f))
                KeyIcon(KeyGlyph.Close, description = "Убрать " + label)
            }
        }
    }
    if (block.values.size > 1 && block.values.all(TransportNetwork::valid) && block.values.any(PatternSign::negated)) {
        val matches = TransportNetwork.accepted(block.values)
        val result = if (matches == TransportNetwork.values) {
            "Через «ИЛИ» подойдут все три транспорта"
        } else {
            "Через «ИЛИ» подойдут " + matches.joinToString { it.uppercase() }
        }
        Text(result, color = LightGuide.warning, style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun ValueDialog(
    title: String,
    original: String,
    token: () -> String?,
    dismiss: () -> Unit,
    commit: (String) -> Unit,
    body: @Composable ColumnScope.((Boolean) -> Unit) -> Unit,
) {
    var exclude by rememberSaveable(original) { mutableStateOf(PatternSign.negated(original)) }
    val decision = rememberDialogDecision(original)
    val cancel = decision.once(dismiss)
    InstrumentDialog(
        cancel, title = { Text(title) }, scroll = rememberScrollState(), text = {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                body { exclude = it }
                InstrumentTabs(
                    listOf(false, true),
                    exclude,
                    { if (it) "Кроме" else "Совпадает" },
                    { exclude = it },
                    options = TabOptions(tag = { "route_exclude_" + it }),
                )
            }
        }, dismissButton = { InstrumentAuxKey(cancel, Modifier.testTag("route_value_cancel")) { Text("Отмена") } },
        confirmButton = {
            val reviewed = token()
            val excluded = exclude
            key(reviewed, excluded) {
                InstrumentCommand({
                    if (reviewed != null && token() == reviewed && exclude == excluded && decision.close()) {
                        commit(PatternSign.signed(reviewed, excluded))
                    }
                }, Modifier.testTag("route_value_accept"), enabled = reviewed != null) {
                    Text(if (original.isBlank()) "Добавить" else "Готово")
                }
            }
        }
    )
}

@Composable
private fun PortInput(original: String, dismiss: () -> Unit, commit: (String) -> Unit) {
    val parsed = DestinationPorts.parse(original)
    var range by rememberSaveable { mutableStateOf(parsed?.single == false) }
    var first by rememberSaveable { mutableStateOf(parsed?.first?.toString().orEmpty()) }
    var last by rememberSaveable { mutableStateOf(parsed?.last?.toString().orEmpty()) }
    val token = { DestinationPorts.from(first, if (range) last else first)?.token }
    ValueDialog("Порт назначения", original, token, dismiss, commit) {
        InstrumentTabs(
            listOf(false, true),
            range,
            { if (it) "Диапазон" else "Один порт" },
            { range = it },
            options = TabOptions(tag = { "route_port_range_" + it }),
        )
        InstrumentNumberField(
            if (range) "От" else "Порт",
            first,
            { first = it },
            NumberFormatSpec(1..65535, initial = 443),
            Modifier.testTag("route_port_first"),
            presentation = NumberPresentation(emptyPrompt = "От 1 до 65535"),
        )
        if (range) {
            val reversed = (last.toIntOrNull() ?: 65535) < (first.toIntOrNull() ?: 1)
            InstrumentNumberField(
                "До включительно",
                last,
                { last = it },
                NumberFormatSpec(1..65535, initial = first.toIntOrNull() ?: 443),
                Modifier.testTag("route_port_last"),
                presentation = NumberPresentation(
                    error = "Верхняя граница меньше нижней".takeIf { reversed },
                    emptyPrompt = "До 65535 включительно",
                ),
            )
        } else {
            Text("Частые значения", style = MaterialTheme.typography.labelLarge)
            listOf(443 to "HTTPS", 80 to "HTTP", 53 to "DNS").forEach { (number, name) ->
                InstrumentChoice(
                    first == number.toString(), { first = number.toString() },
                    { Text("$number · $name", Modifier.fillMaxWidth()) },
                    modifier = Modifier.fillMaxWidth().testTag("route_port_" + number)
                )
            }
        }
        Text(
            "Порт проверяется независимо от протокола. Для TCP или UDP добавьте условие транспорта с «И».",
            style = MaterialTheme.typography.bodySmall, color = LightGuide.muted
        )
    }
}

@Composable
private fun PrefixInput(original: String, dismiss: () -> Unit, commit: (String) -> Unit) {
    val parsed = AddressPrefix.parse(original)
    var address by rememberSaveable { mutableStateOf(parsed?.address ?: PatternSign.body(original).substringBefore('/')) }
    var subnet by rememberSaveable { mutableStateOf(parsed?.wholeHost == false || parsed == null && '/' in original) }
    var prefix by rememberSaveable { mutableStateOf(parsed?.prefix?.toString() ?: original.substringAfter('/', "")) }
    val bits = if (':' in address) 128 else 32
    val parsedInput = remember {
        derivedStateOf {
            if (PatternSign.negated(address)) null else AddressPrefix.forInput(if (subnet) "$address/$prefix" else address)
        }
    }
    ValueDialog("IP или подсеть", original, { parsedInput.value?.token }, dismiss, commit) { exclude ->
        InstrumentTabs(
            listOf(false, true),
            subnet,
            { if (it) "Подсеть" else "Один IP" },
            {
                subnet = it
                prefix = subnetPrefix(prefix, bits, parsed)
            },
            options = TabOptions(tag = { "route_subnet_" + it }),
        )
        NetworkHostField(
            "IP-адрес",
            address,
            { input ->
                if (PatternSign.negated(input)) exclude(true)
                val token = PatternSign.body(input)
                prefix = changedPrefix(address, token, prefix)
                address = token.substringBefore('/')
                if ('/' in token) subnet = true
            },
            options = HostOptions(numericOnly = true),
        )
        if (subnet) {
            InstrumentNumberField(
                "Длина префикса",
                prefix,
                { prefix = it },
                NumberFormatSpec(0..bits, initial = suggestedPrefix(bits)),
                Modifier.testTag("route_prefix"),
            )
        }
        PrefixPreview(parsedInput.value, address, bits)
    }
}

private fun suggestedPrefix(bits: Int) = if (bits == 32) 24 else 64

private fun subnetPrefix(prefix: String, bits: Int, parsed: AddressPrefix?): String {
    val whole = parsed?.wholeHost == true && prefix == bits.toString()
    return if (prefix.isEmpty() || whole) suggestedPrefix(bits).toString() else prefix
}

@Composable
private fun PrefixBatch(existing: List<String>, dismiss: () -> Unit, commit: (List<String>) -> Unit) {
    var input by remember { mutableStateOf("") }
    val decision = rememberDialogDecision(existing)
    val cancel = decision.once(dismiss)
    val shown = input
    val batch = remember(existing, shown) { PrefixImport.review(existing, shown) }
    InstrumentDialog(
        cancel, title = { Text("IP-адреса и подсети") }, scroll = rememberScrollState(), text = {
            Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                Text("Разделите адреса запятыми или переносами строк. Знак ! перед адресом означает исключение.")
                InstrumentField(
                    input,
                    { input = it },
                    Modifier.fillMaxWidth().testTag("route_prefix_values"),
                    input = FieldInput(maxLines = 7, minLines = 3),
                    content = FieldContent(placeholder = { Text("192.0.2.1\n2001:db8::/32") }),
                    feedback = FieldFeedback(
                        isError = batch.error != null,
                        validationMessage = batch.error,
                        supportingText = { Text(batch.error ?: "Будет добавлено · " + batch.additions.size) },
                    ),
                )
                if (batch.error == null) {
                    batch.additions.take(3).forEach { value ->
                        val sign = if (PatternSign.negated(value)) "Кроме " else ""
                        Text(sign + PatternSign.body(value), color = LightGuide.accent, style = MaterialTheme.typography.bodySmall)
                    }
                    if (batch.additions.size > 3) Text("Ещё · " + (batch.additions.size - 3))
                    if (batch.duplicates > 0) Text("Повторов · " + batch.duplicates, Modifier.testTag("route_batch_duplicates"))
                }
            }
        }, dismissButton = { InstrumentAuxKey(cancel, Modifier.testTag("route_batch_cancel")) { Text("Отмена") } },
        confirmButton = {
            key(shown) {
                InstrumentCommand({
                    if (batch.additions.isNotEmpty() && input == shown && decision.close()) commit(batch.additions)
                }, Modifier.testTag("route_batch_accept"), enabled = batch.additions.isNotEmpty()) { Text("Добавить") }
            }
        }
    )
}

@Composable
private fun PrefixPreview(result: AddressPrefix?, address: String, bits: Int) {
    if (result != null) {
        Text(
            when {
                result.prefix == 0 -> "Все адреса " + if (bits == 32) "IPv4" else "IPv6"
                result.wholeHost -> "Только " + result.network
                else -> "Сеть · " + result.token
            },
            color = if (result.prefix == 0) LightGuide.warning else LightGuide.accent,
            modifier = Modifier.testTag("route_prefix_normalized")
        )
    } else if (address.isNotEmpty()) {
        Text("Проверьте IP и длину префикса. Уберите ведущие нули в десятичных числах.", color = LightGuide.problem)
    }
}

/** Keep custom lengths when changing address families. Carry over only the suggested /24 or /64. */
internal fun changedPrefix(oldAddress: String, token: String, prefix: String): String {
    if ('/' in token) return token.substringAfter('/')
    val wasV6 = ':' in oldAddress
    val isV6 = ':' in token
    val suggested = if (wasV6) "64" else "24"
    if (wasV6 == isV6 || prefix != suggested) return prefix
    return if (isV6) "64" else "24"
}
