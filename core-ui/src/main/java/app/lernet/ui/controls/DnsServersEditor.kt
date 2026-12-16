package app.lernet.ui.controls

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.lernet.config.model.DnsPolicy
import app.lernet.engine.compile.DnsDraft
import app.lernet.engine.compile.DnsGroupMode
import app.lernet.engine.compile.DnsGroupPlan
import app.lernet.engine.compile.DnsServerDraft
import app.lernet.engine.compile.ProfileDraft
import app.lernet.engine.text.SettingsWords

/** Leaving a changed list is an explicit choice. An empty auto-added row is not a user edit. */
@Composable
fun ProfileDnsChoices(
    policy: DnsPolicy,
    original: List<DnsServerDraft>,
    rows: List<DnsServerDraft>,
    select: (DnsPolicy) -> Unit
) {
    var leaving by remember(policy, original, rows) { mutableStateOf<DnsPolicy?>(null) }
    val edited = policy == DnsPolicy.PROFILE &&
        rows != original &&
        !(original.isEmpty() && rows == DnsDraft.add(emptyList()))
    listOf(
        DnsPolicy.TUNNEL to SettingsWords.DNS_TUNNEL,
        DnsPolicy.UNDERLAY to SettingsWords.DNS_DIRECT,
        DnsPolicy.PROFILE to SettingsWords.DNS_PROFILE
    ).forEach { (value, label) ->
        InstrumentRadioLine(policy == value, label, {
            if (value != policy) {
                if (edited) leaving = value else select(value)
            }
        }, Modifier.testTag("profile_dns_" + value.name))
    }
    val target = leaving ?: return
    InstrumentDialog(
        { leaving = null }, title = { Text("Вернуть сохранённый список DNS?") },
        scroll = rememberScrollState(), text = {
            Text(
                "При смене режима отменятся правки серверов в черновике. Чтобы оставить их на кассете, сначала сохраните конфиг." +
                    if (target == DnsPolicy.UNDERLAY) {
                        "\nВы выбрали DNS напрямую. Сеть может видеть имена сайтов."
                    } else {
                        "\nВы выбрали DNS через VPN."
                    }
            )
        },
        dismissButton = { InstrumentAuxKey({ leaving = null }, Modifier.testTag("profile_dns_stay")) { Text("Остаться") } },
        confirmButton = {
            InstrumentCommand({
                if (leaving == target) {
                    leaving = null
                    select(target)
                }
            }, Modifier.testTag("profile_dns_revert")) { Text("Вернуть и перейти") }
        }
    )
}

@Composable
fun DnsServersEditor(rows: List<DnsServerDraft>, set: (List<DnsServerDraft>) -> Unit) {
    var deleting by remember { mutableStateOf<Int?>(null) }
    var createGroup by rememberSaveable { mutableStateOf(false) }
    var editGroup by rememberSaveable { mutableStateOf<Int?>(null) }
    val primary = remember(rows) { DnsDraft.primary(rows) }
    val tagCounts = remember(rows) { rows.groupingBy { it.tag }.eachCount() }
    var shown by rememberSaveable { mutableStateOf<Int?>(null) }
    var locate by remember { mutableStateOf<Int?>(null) }
    val selected = rows.firstOrNull { it.index == shown } ?: primary ?: rows.firstOrNull()
    val compact = rows.size > 2
    fun show(index: Int) {
        shown = index
        locate = index
    }
    if ((createGroup && rows.size >= 2) || (editGroup != null && rows.any { it.index == editGroup && it.group != null })) {
        val plan = remember(rows, editGroup) { DnsGroupPlan(rows, editGroup) }
        fun close() {
            createGroup = false
            editGroup = null
        }
        DnsGroupEditor(plan, ::close) { updated ->
            val index = plan.target?.index ?: updated.last().index
            close()
            set(updated)
            show(index)
        }
    }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(9.dp)) {
        if (primary == null && rows.isNotEmpty()) {
            Text(
                "Основной DNS не указан. Для запросов без правила LerNET использует прямой DNS. Можно выбрать сервер ниже.",
                color = LightGuide.warning, style = MaterialTheme.typography.bodySmall
            )
        } else if (rows.size > 1) {
            Text(
                "Основной DNS · " + primary?.let { it.label(rows.indexOf(it)) }.orEmpty(),
                color = LightGuide.muted, style = MaterialTheme.typography.bodySmall
            )
        }
        if (compact && selected != null) DnsCatalogue(rows, selected, ::show)
        val visible = if (compact) listOfNotNull(selected) else rows
        visible.forEach { server ->
            val order = rows.indexOfFirst { it.index == server.index }
            key(server.index) {
                fun replace(next: DnsServerDraft) {
                    set(rows.map { if (it.index == server.index) next else it })
                }
                var menu by remember { mutableStateOf(false) }
                val target = remember { BringIntoViewRequester() }
                LaunchedEffect(locate) {
                    if (locate == server.index) {
                        target.bringIntoView()
                        if (locate == server.index) locate = null
                    }
                }
                InstrumentPlate {
                    Row(
                        Modifier.fillMaxWidth().bringIntoViewRequester(target), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(server.label(order), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                        if (server.group == null) {
                            Box {
                                InstrumentKey(
                                    { menu = true }, Modifier.testTag("dns_type_" + server.index),
                                    enabled = server.type in DnsDraft.types
                                ) {
                                    Text(
                                        server.type.uppercase().take(24) + if (server.type in DnsDraft.types) "  ▾" else ""
                                    )
                                }
                                InstrumentMenu(menu, { menu = false }) {
                                    DnsDraft.types.forEach { type ->
                                        InstrumentMenuItem(
                                            {
                                                Text(
                                                    when (type) {
                                                        "local" -> "Системный · LOCAL"
                                                        "udp", "tcp", "https", "h3", "tls", "quic" ->
                                                            type.uppercase() + " · порт " + DnsDraft.defaultPort(type)
                                                        else -> type.uppercase()
                                                    }
                                                )
                                            }, {
                                                menu = false
                                                replace(server.copy(type = type))
                                            },
                                            Modifier.testTag("dns_type_${server.index}_$type")
                                        )
                                    }
                                }
                            }
                        }
                    }
                    val group = server.group
                    if (group != null) {
                        val choice = DnsGroupMode.read(group.mode)
                        InstrumentJackRow(
                            "Группа DNS · " + group.members.size,
                            choice?.title ?: "Проверьте режим", "Настроить",
                            { editGroup = server.index }, Modifier.testTag("dns_edit_group_" + server.index)
                        )
                        Text(
                            group.members.take(4).joinToString(" · ") { it.take(44) } +
                                if (group.members.size > 4) "  +${group.members.size - 4}" else "",
                            style = MaterialTheme.typography.bodySmall, color = LightGuide.muted
                        )
                    } else if (server.type !in DnsDraft.types) {
                        Text(
                            "Особый тип из конфигурации. Его свойства сохранятся.",
                            color = LightGuide.muted, style = MaterialTheme.typography.bodySmall
                        )
                    }
                    if (server.tag.isNotBlank() && tagCounts[server.tag] != 1) {
                        Text(
                            "Имя сервера повторяется. Уберите лишнюю запись или исправьте исходный профиль.",
                            color = LightGuide.problem, style = MaterialTheme.typography.bodySmall
                        )
                    }
                    val removed = DnsDraft.removedOptions(server)
                    if (removed.isNotEmpty()) {
                        Text(
                            "После сохранения будут сняты несовместимые параметры · " + removed.sorted().joinToString(),
                            color = LightGuide.warning, style = MaterialTheme.typography.bodySmall
                        )
                    }
                    if ((rows.size > 1 || primary == null) && (server.tag.isBlank() || tagCounts[server.tag] == 1)) {
                        val chosen = primary?.index == server.index
                        InstrumentChoice(
                            chosen, { set(DnsDraft.select(rows, server.index)) },
                            { Text(if (chosen) "Основной DNS" else "Сделать основным") },
                            modifier = Modifier.testTag("dns_primary_" + server.index)
                        )
                    }
                    if (DnsDraft.needsAddress(server)) {
                        NetworkHostField("Адрес DNS", server.server, { replace(server.copy(server = it)) })
                        val defaultPort = DnsDraft.defaultPort(server.type)
                        InstrumentNumberField(
                            "Порт DNS", server.port, { replace(server.copy(port = it)) }, 1..65535,
                            hint = "По умолчанию · $defaultPort", initial = defaultPort, blankUsesDefault = true,
                            error = "Допустимый порт от 1 до 65535".takeIf {
                                server.port.isNotEmpty() && server.port.toIntOrNull() !in 1..65535
                            }
                        )
                        if (server.port.isNotBlank()) {
                            InstrumentAuxKey(
                                { replace(server.copy(port = "")) },
                                Modifier.fillMaxWidth().testTag("dns_inherit_" + server.index)
                            ) {
                                Text("Брать порт из протокола · " + defaultPort)
                            }
                        }
                        if (DnsDraft.usesTls(server)) DnsSecureSettings(server, ::replace)
                    }
                    if (server.referenced) {
                        Text(
                            "Нужен группе, другому серверу или правилу DNS",
                            style = MaterialTheme.typography.bodySmall, color = LightGuide.muted
                        )
                    } else if (rows.size > 1) {
                        InstrumentAuxKey(
                            { deleting = server.index },
                            Modifier.fillMaxWidth().testTag("dns_remove_" + server.index)
                        ) {
                            Text(if (server.group == null) "Убрать сервер" else "Убрать группу DNS", color = LightGuide.problem)
                        }
                    }
                }
            }
        }
        InstrumentKey({
            val added = DnsDraft.add(rows)
            set(added)
            show(added.last().index)
        }, Modifier.fillMaxWidth().testTag("dns_add_server")) { Text("Добавить DNS-сервер") }
        if (rows.size >= 2) {
            InstrumentAuxKey({ createGroup = true }, Modifier.fillMaxWidth().testTag("dns_add_group")) {
                Text("Объединить серверы в группу")
            }
        }
    }
    rows.firstOrNull { it.index == deleting }?.let { row ->
        val remaining = remember(rows, row) { DnsDraft.remove(rows, row.index) }
        val next = DnsDraft.primary(remaining)
        InstrumentDialog(
            { deleting = null }, title = { Text(if (row.group == null) "Убрать DNS-сервер?" else "Убрать группу DNS?") },
            scroll = rememberScrollState(), text = {
                Text(
                    row.label(rows.indexOf(row)) + " · " + row.summary() +
                        (if (row.group == null) "" else "\nСами серверы останутся.") +
                        (
                            if (primary?.index == row.index && next != null) {
                                "\nОсновным станет " + next.label(remaining.indexOf(next))
                            } else {
                                ""
                            }
                            )
                )
            },
            dismissButton = { InstrumentKey({ deleting = null }, Modifier.testTag("dns_remove_cancel")) { Text("Отмена") } },
            confirmButton = {
                InstrumentCommand({
                    deleting = null
                    if (remaining !== rows) {
                        set(remaining)
                        shown = (next ?: remaining.first()).index
                    }
                }, Modifier.testTag("dns_remove_confirm"), enabled = remaining !== rows) { Text("Убрать") }
            }
        )
    }
}

@Composable
private fun DnsSecureSettings(row: DnsServerDraft, replace: (DnsServerDraft) -> Unit) {
    val badName = !ProfileDraft.validTlsName(row.tlsName)
    val web = DnsDraft.usesHttp(row)
    val badPath = web && row.path.isNotEmpty() && (!row.path.startsWith("/") || !ProfileDraft.validPath(row.path))
    var expanded by rememberSaveable { mutableStateOf(badName || badPath) }
    val label = if (web) "Имя TLS и путь запроса" else "Имя TLS"
    val details = listOfNotNull(
        row.tlsName.takeIf { it.isNotBlank() },
        "Особый путь".takeIf { web && row.path.isNotBlank() }
    ).joinToString(" · ")
    InstrumentJackRow(
        label, details.ifBlank { "Значения протокола" }, if (expanded) "Свернуть" else "Открыть",
        { expanded = !expanded }, Modifier.testTag("dns_secure_" + row.index)
    )
    if (!expanded) {
        if (badName || badPath) Text("Проверьте параметры " + row.type.uppercase(), color = LightGuide.problem)
        return
    }
    val nameError = "Укажите только имя сервера без протокола и порта"
    InstrumentField(
        row.tlsName, { replace(row.copy(tlsName = it)) },
        Modifier.fillMaxWidth().testTag("dns_tls_name_" + row.index), label = { Text("Имя сервера TLS") },
        placeholder = { Text("Например, dns.example") }, singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri), isError = badName, validationMessage = nameError,
        supportingText = { Text(if (badName) nameError else "Если DNS задан по IP, здесь можно указать имя из сертификата.") }
    )
    if (web) {
        val error = "Начните с / и укажите путь без адреса и пробелов"
        InstrumentField(
            row.path, { replace(row.copy(path = it)) },
            Modifier.fillMaxWidth().testTag("dns_path_" + row.index), label = { Text("Путь к DNS") },
            placeholder = { Text("/dns-query") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
            isError = badPath, validationMessage = error,
            supportingText = { Text(if (badPath) error else "Пусто · стандартный путь /dns-query") }
        )
    }
}
