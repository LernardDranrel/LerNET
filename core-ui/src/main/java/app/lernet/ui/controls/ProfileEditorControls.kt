package app.lernet.ui.controls

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.lernet.config.model.OutboundTls
import app.lernet.engine.compile.EditorPathReview
import app.lernet.engine.compile.FieldView
import app.lernet.engine.compile.OwnedOutbound
import app.lernet.engine.compile.ProfileConflict
import app.lernet.engine.compile.ProfileDraft
import app.lernet.engine.compile.ProfileMergeSide
import app.lernet.engine.compile.ProfileOutbounds
import app.lernet.engine.compile.ProfilePart
import app.lernet.engine.compile.ProfileProblem
import app.lernet.engine.compile.TlsHandshake
import app.lernet.engine.compile.TransportField
import app.lernet.engine.compile.TruthFieldId
import app.lernet.engine.compile.XhttpMode
import app.lernet.engine.text.EditorWords
import app.lernet.engine.text.SettingsWords

@Composable
fun ProfileNameAndMode(
    name: String,
    setName: (String) -> Unit,
    mode: String?,
    setMode: (String?) -> Unit,
    defaultMode: String
) {
    val invalid = name.isBlank() || name.any(Char::isISOControl)
    val error = "Укажите название кассеты в одну строку"
    InstrumentField(
        name, setName, modifier = Modifier.fillMaxWidth().testTag("profile_name"),
        label = { Text("Название кассеты") }, singleLine = true, isError = invalid,
        validationMessage = error,
        supportingText = if (invalid) {
            { Text(error) }
        } else {
            null
        }
    )
    Text("Режим работы", style = MaterialTheme.typography.titleSmall)
    val modes = mapOf("SYSTEM" to "Как у всех", "FULL_VPN" to "VPN", "PROXY" to "Прокси")
    InstrumentTabs(
        modes.keys.toList(), mode ?: "SYSTEM", { modes.getValue(it) },
        { setMode(it.takeUnless { value -> value == "SYSTEM" }) }, tag = { "profile_mode_" + it }
    )
    Text(
        if (mode == null) {
            "Из общих настроек · " + if (defaultMode == "PROXY") "прокси" else "полный VPN"
        } else {
            "Выбор сохранится только для этой кассеты."
        },
        style = MaterialTheme.typography.bodySmall, color = LightGuide.muted
    )
}

@Composable
fun ProfileTransport(
    protocol: String,
    hasTls: Boolean,
    transport: String,
    sni: String,
    setSni: (String) -> Unit,
    fingerprint: String,
    setFingerprint: (String?) -> Unit,
    path: String,
    setPath: (String) -> Unit,
    mode: String,
    setMode: (String) -> Unit,
    reality: Boolean = false,
    imported: OwnedOutbound? = null,
    utlsDisabled: Boolean = imported?.utlsDisabled == true,
) {
    val field = TransportField.forType(transport)
    val title = listOfNotNull(
        protocol.takeIf { it.isNotBlank() }?.uppercase(),
        "TLS".takeIf { hasTls }, "Reality".takeIf { reality && hasTls },
        transport.takeIf { it.isNotBlank() }?.uppercase()
    ).joinToString(" · ")
    if (title.isBlank()) return
    InstrumentPlate {
        GroupLegend(title)
        if (hasTls) {
            val invalid = !ProfileDraft.validTlsName(sni)
            val error = "Укажите имя без протокола, пути и порта"
            InstrumentField(
                sni, setSni, Modifier.fillMaxWidth().testTag("profile_sni"),
                label = { Text("Имя сервера TLS (SNI)") }, singleLine = true, isError = invalid,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri), validationMessage = error,
                supportingText = { Text(if (invalid) error else "Имя для рукопожатия TLS. Уточните его у владельца сервера.") }
            )
            if (imported?.supportsFingerprint ?: OutboundTls.supportsFingerprint(protocol)) {
                val required = reality || imported?.reality == OwnedOutbound.REALITY_PRESENT
                ProfileChoice(
                    "profile_fingerprint", EditorWords.FINGERPRINT,
                    when {
                        !utlsDisabled -> fingerprint
                        required -> ""
                        else -> null
                    },
                    (TlsHandshake.CHOICES + imported?.fingerprint.orEmpty() + fingerprint).distinct(), setFingerprint,
                    EditorWords.fingerprintDefault(TlsHandshake.DEFAULT_FINGERPRINT),
                    turnOff = if (required) null else ({ setFingerprint(null) })
                )
                if (utlsDisabled) {
                    Text(
                        if (required) {
                            "В кассете uTLS выключен. Для Reality он необходим, поэтому LerNET включит его при подключении."
                        } else {
                            "TLS остаётся включён. Подключение не имитирует браузер. Настройки проверки сертификата сохраняются."
                        },
                        modifier = Modifier.testTag("profile_utls_status"), style = MaterialTheme.typography.bodySmall,
                        color = if (required) LightGuide.warning else LightGuide.muted
                    )
                }
            }
        } else if (imported?.inactiveTls == true) {
            Text(
                "В кассете есть раздел TLS, но он не включён.",
                Modifier.testTag("profile_tls_inactive"), style = MaterialTheme.typography.bodySmall, color = LightGuide.warning
            )
        }
        if (field != TransportField.NONE) {
            val service = field == TransportField.SERVICE
            val invalid = if (service) path.any { it.isISOControl() || it.isWhitespace() } else !ProfileDraft.validPath(path)
            val error = if (service) "Укажите сервис без пробелов" else "Введите путь без адреса, пробелов и знака #"
            InstrumentField(
                path, setPath, Modifier.fillMaxWidth().testTag(if (service) "profile_service" else "profile_path"),
                label = { Text(if (service) "Имя сервиса gRPC" else EditorWords.PATH) },
                placeholder = { Text(if (service) "ServiceName" else "/") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                singleLine = true, isError = invalid, validationMessage = error, supportingText = {
                    Text(
                        if (invalid) {
                            error
                        } else if (service) {
                            "Значение поля service_name на сервере."
                        } else {
                            "Например, /stream"
                        }
                    )
                }
            )
        }
        if (transport == "xhttp" || transport == "splithttp") {
            ProfileChoice(
                "profile_transport_mode", EditorWords.MODE, mode,
                (XhttpMode.choices(imported?.mode ?: mode) + mode).distinct(), setMode, EditorWords.SYSTEM_DEFINED
            )
            Text(EditorWords.MODE_HELP, style = MaterialTheme.typography.bodySmall, color = LightGuide.muted)
        }
        if (!hasTls && imported?.inactiveTls != true && field == TransportField.NONE) {
            Text(
                "Дополнительных параметров транспорта для этого выхода нет.",
                style = MaterialTheme.typography.bodySmall, color = LightGuide.muted
            )
        }
    }
}

@Composable
private fun ProfileChoice(
    tag: String,
    label: String,
    value: String?,
    choices: List<String>,
    set: (String) -> Unit,
    blank: String,
    turnOff: (() -> Unit)? = null,
) {
    var open by remember { mutableStateOf(false) }
    Text(label, style = MaterialTheme.typography.labelLarge)
    Box {
        InstrumentKey({ open = true }, Modifier.fillMaxWidth().testTag(tag)) {
            Text(value?.ifBlank { blank } ?: EditorWords.WITHOUT_UTLS, Modifier.weight(1f))
            Text("▾")
        }
        InstrumentMenu(open, { open = false }) {
            choices.forEachIndexed { index, option ->
                InstrumentMenuItem(
                    { Text(option.ifBlank { blank }) }, {
                        set(option)
                        open = false
                    },
                    Modifier.testTag(tag + "_option_" + index)
                )
                if (index == 0 && turnOff != null) {
                    InstrumentMenuItem(
                        { Text(EditorWords.WITHOUT_UTLS) }, {
                            turnOff()
                            open = false
                        },
                        Modifier.testTag(tag + "_native")
                    )
                }
            }
        }
    }
}

@Composable
fun ProfileChanges(changes: Set<ProfilePart>, exits: ProfileOutbounds?, restore: (ProfilePart, String?) -> Unit) {
    if (changes.isEmpty()) return
    var open by remember { mutableStateOf(false) }
    var others by remember { mutableStateOf(false) }
    InstrumentPlate {
        InstrumentJackRow(
            "В черновике · " + changes.size, "Можно вернуть каждое значение отдельно",
            if (open) "Свернуть" else "Открыть", { open = !open }, Modifier.testTag("profile_changes")
        )
        if (open) {
            changes.forEach { part ->
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(part.title, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                    if (part == ProfilePart.OTHER_EXITS) {
                        InstrumentAuxKey({ others = true }, Modifier.testTag("profile_other_exits")) { Text("Проверить") }
                    } else {
                        InstrumentAuxKey({ restore(part, null) }, Modifier.testTag("profile_restore_" + part.name)) { Text("Вернуть") }
                    }
                }
            }
        }
    }
    if (!others) return
    val entries = remember(exits) { exits?.edits.orEmpty().sortedBy { it.number } }
    if (entries.isEmpty()) {
        LaunchedEffect(Unit) { others = false }
        return
    }
    val close = { others = false }
    InstrumentDialog(close, title = { Text("Другие выходы") }, text = {
        DialogList(Modifier.fillMaxWidth().heightIn(max = 440.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
            items(entries, key = { it.id }) { row ->
                InstrumentPlate {
                    GroupLegend("Выход №" + row.number)
                    row.parts.forEach { part ->
                        Row(
                            Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                part.title, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium,
                                color = if (row.issue == part) LightGuide.problem else LightGuide.ink
                            )
                            InstrumentAuxKey(
                                { restore(part, row.id) },
                                Modifier.testTag("profile_undo_${row.number}_${part.name}")
                            ) { Text("Вернуть") }
                        }
                    }
                }
            }
        }
    }, confirmButton = { InstrumentAuxKey(close, Modifier.testTag("profile_other_close")) { Text("Назад") } })
}

/** Checking a dormant edit must never pick a different exit without an explicit decision. */
@Composable
fun ProfileInactiveIssue(
    exits: ProfileOutbounds?,
    problem: ProfileProblem?,
    close: () -> Unit,
    select: (String) -> Unit,
    restore: (ProfilePart, String) -> Unit
) {
    if (exits == null || problem == null) return
    val row = exits.edits(problem.outboundId) ?: return
    if (problem.part != row.issue) return
    InstrumentDialog(
        close, title = { Text("Выход №" + row.number) },
        scroll = rememberScrollState(), viewport = Modifier.testTag("profile_inactive_issue"),
        text = {
            Column(
                Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text("Проверьте поле «" + problem.part.title + "». Кассета ещё не сохранена.", color = LightGuide.problem)
                Text(
                    "Сейчас выбран выход №" + exits.active.number + ". Если выберете №" + row.number +
                        " для правки, он станет основным при сохранении."
                )
                if (problem.part in row.parts) {
                    InstrumentKey({
                        close()
                        restore(problem.part, row.id)
                    }, Modifier.fillMaxWidth().testTag("profile_inactive_undo")) { Text("Вернуть поле «" + problem.part.title + "»") }
                }
            }
        }, dismissButton = { InstrumentAuxKey(close, Modifier.testTag("profile_inactive_cancel")) { Text("Назад") } },
        confirmButton = {
            InstrumentCommand({
                close()
                select(row.id)
            }, Modifier.testTag("profile_inactive_select")) { Text("Выбрать №" + row.number) }
        }
    )
}

@Composable
fun SubscriptionPreview(number: Int, fields: List<FieldView>, pending: Boolean, valid: Boolean) {
    Text(
        "Подписка · выход №$number", Modifier.testTag("profile_subscription_preview"),
        color = LightGuide.accent, style = MaterialTheme.typography.titleSmall
    )
    when {
        pending -> Text("Проверяем выход…", color = LightGuide.muted)
        !valid || fields.isEmpty() -> Text("Не удалось собрать конфигурацию. Вернитесь к выбору выхода.", color = LightGuide.problem)
        else -> EffectiveConfigPanel(fields)
    }
}

private fun logLabel(value: String): String = when (value) {
    "warn" -> SettingsWords.LOG_WARN
    "info" -> SettingsWords.LOG_INFO
    "debug" -> SettingsWords.LOG_DEBUG
    else -> value
}

@Composable
fun ProfilePathDialog(
    review: EditorPathReview,
    fields: List<FieldView>,
    ready: Boolean,
    close: () -> Unit,
    inspect: () -> Unit,
) {
    var finished by remember(review) { mutableStateOf(false) }
    val changes = if (ready) review.changes(fields) else emptyList()
    fun finish(action: () -> Unit) {
        if (finished) return
        finished = true
        action()
    }
    val stay = { finish(close) }
    InstrumentDialog(
        stay, title = {
            val routing = changes.any { it.id == TruthFieldId.OTHERWISE || it.id == TruthFieldId.RUN_MODE }
            Text(if (routing) "Путь подключения изменился" else "Настройки изменились")
        },
        scroll = rememberScrollState(),
        text = {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                review.reasons.filterNot { name -> changes.any { it.id.title == name } }.forEach {
                    Text(it, color = LightGuide.accent)
                }
                for (change in changes) {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(change.id.title, color = LightGuide.accent)
                        val reading = if (change.id == TruthFieldId.LOG_LEVEL) {
                            logLabel(change.before) + " → " + logLabel(change.after)
                        } else {
                            change.before + " → " + change.after
                        }
                        Text(reading, Modifier.testTag("profile_delta_" + change.id.name))
                    }
                }
                Text("Правки остались в черновике. Проверьте новую сборку перед сохранением.")
            }
        },
        confirmButton = {
            InstrumentCommand(
                { if (ready) finish(inspect) }, Modifier.testTag("profile_inspect_path"), enabled = ready,
            ) { Text(if (ready) "Проверить" else "Ждём…") }
        },
        dismissButton = {
            InstrumentAuxKey(stay, Modifier.testTag("profile_stay_path")) { Text("К правкам") }
        },
    )
}

@Composable
fun ProfileConflictDialog(
    review: ProfileConflict,
    stay: () -> Unit,
    reload: () -> Unit,
    combine: (Map<ProfilePart, ProfileMergeSide>) -> Unit,
) {
    var decisions by remember(review) { mutableStateOf(emptyMap<ProfilePart, ProfileMergeSide>()) }
    var finished by remember(review) { mutableStateOf(false) }
    val shown = decisions
    fun finish(action: () -> Unit) {
        if (finished || decisions !== shown) return
        finished = true
        action()
    }
    val cancel = { finish(stay) }
    val reset = { finish(reload) }
    InstrumentDialog(
        cancel, title = { Text("Кассета изменилась") },
        scroll = rememberScrollState(), viewport = Modifier.testTag("profile_conflict"),
        text = {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("В библиотеке · " + review.external.joinToString { it.title }, color = LightGuide.accent)
                if (review.local.isNotEmpty()) {
                    Text("В черновике · " + review.local.joinToString { it.title })
                }
                if (review.canCombine) {
                    if (review.questions.isNotEmpty()) {
                        Text("Какой вариант оставить в черновике?", style = MaterialTheme.typography.titleSmall)
                    }
                    review.questions.forEach { part ->
                        MergeField(review, part, shown[part]) { side ->
                            if (!finished) decisions = decisions + (part to side)
                        }
                    }
                    Text("Изменится только черновик.")
                    InstrumentAuxKey(reset, Modifier.fillMaxWidth().testTag("profile_reload")) {
                        Text("Сбросить черновик и загрузить заново")
                    }
                } else if (review.local.isEmpty()) {
                    Text("Копия не создана. Загрузите актуальную версию кассеты.")
                } else {
                    if (review.overlap.isNotEmpty()) {
                        Text("Изменены с двух сторон · " + review.overlap.joinToString { it.title }, color = LightGuide.warning)
                    }
                    Text("Изменения не записаны. При повторной загрузке черновик будет потерян.")
                }
            }
        },
        dismissButton = { InstrumentAuxKey(cancel, Modifier.testTag("profile_keep_draft")) { Text("Остаться") } },
        confirmButton = {
            if (review.canCombine) {
                InstrumentCommand(
                    { if (shown.keys == review.questions) finish { combine(shown) } },
                    Modifier.testTag("profile_merge"), enabled = shown.keys == review.questions
                ) { Text("Объединить") }
            } else {
                InstrumentKey(reset, Modifier.testTag("profile_reload")) { Text("Загрузить заново") }
            }
        }
    )
}

@Composable
private fun MergeField(
    review: ProfileConflict,
    part: ProfilePart,
    selected: ProfileMergeSide?,
    choose: (ProfileMergeSide) -> Unit
) {
    Text(part.title, color = LightGuide.muted, style = MaterialTheme.typography.labelLarge)
    ProfileMergeSide.entries.forEach { side ->
        InstrumentChoice(
            side == selected, { choose(side) }, {
                Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        if (side == ProfileMergeSide.LIBRARY) "Из библиотеки" else "Из черновика",
                        style = MaterialTheme.typography.labelSmall
                    )
                    Text(review.label(part, side))
                }
            },
            Modifier.fillMaxWidth().testTag("profile_merge_${part.name}_${side.name}")
        )
    }
}

/** Only an explicit, current confirmation can reveal or put credentials on the system clipboard. */
@Composable
fun ProfileJsonPanel(raw: String, copy: (String) -> Boolean) {
    if (raw.isBlank()) return
    val large = remember(raw) { raw.length > 8_192 || raw.count { it == '\n' } > 160 }
    var reveal by remember(raw) { mutableStateOf(false) }
    var copying by remember(raw) { mutableStateOf(false) }
    var result by remember(raw) { mutableStateOf<String?>(null) }
    InstrumentPlate {
        GroupLegend(EditorWords.ENGINE)
        Text(
            "Сборка для одной кассеты. Служебный доступ LerNET и резерв папки сюда не входят.",
            color = LightGuide.muted, style = MaterialTheme.typography.bodySmall
        )
        Text(EditorWords.JSON_SECRET, color = LightGuide.muted, style = MaterialTheme.typography.bodySmall)
        InstrumentAuxKey({ reveal = !reveal }, Modifier.fillMaxWidth().testTag("profile_reveal_json")) {
            Text(if (reveal) "Скрыть полный JSON" else "Показать полный JSON с ключами")
        }
        InstrumentKey({ copying = true }, Modifier.fillMaxWidth().testTag("profile_copy_json")) { Text(EditorWords.COPY_JSON) }
        result?.let { Text(it, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, style = MaterialTheme.typography.bodySmall) }
        if (reveal && !large) {
            SelectionContainer {
                Text(
                    raw,
                    Modifier.testTag("profile_full_json"),
                    fontFamily = FontFamily.Monospace,
                    style = MaterialTheme.typography.bodySmall
                )
            }
        }
    }
    if (reveal && large) {
        ProfileJsonReader(raw, { reveal = false }) {
            reveal = false
            copying = true
        }
    }
    if (copying) {
        InstrumentDialog(
            { copying = false }, title = { Text("Скопировать вместе с ключами?") },
            scroll = rememberScrollState(),
            text = { Text("В буфер обмена попадут данные доступа. Не вставляйте этот текст в открытые чаты или отчёты.") },
            dismissButton = { InstrumentAuxKey({ copying = false }, Modifier.testTag("profile_cancel_copy")) { Text("Отмена") } },
            confirmButton = {
                InstrumentCommand({
                    copying = false
                    result = if (runCatching { copy(raw) }
                            .getOrDefault(false)
                    ) {
                        "Конфигурация скопирована"
                    } else {
                        "Буфер обмена недоступен. Попробуйте ещё раз."
                    }
                }, Modifier.testTag("profile_confirm_copy")) { Text("Скопировать") }
            }
        )
    }
}
