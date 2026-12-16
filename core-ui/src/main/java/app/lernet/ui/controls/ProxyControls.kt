package app.lernet.ui.controls

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import app.lernet.config.net.LocalProxyAccess
import app.lernet.engine.text.SettingsWords
import kotlinx.coroutines.delay

/** Home shows only the verified listener's address. Credentials never survive its replacement. */
@Composable
fun RunningProxyKey(access: LocalProxyAccess, copy: (String) -> Boolean) {
    var open by remember(access) { mutableStateOf(false) }
    InstrumentJackRow(
        "Доступ к прокси", "", access.address, { open = true },
        Modifier.testTag("home_proxy_access").instrumentPlate().padding(6.dp)
    )
    if (open) {
        InstrumentDialog(
            { open = false },
            confirmButton = {
                InstrumentCommand({ open = false }, Modifier.testTag("home_proxy_done")) { Text("Готово") }
            },
            scroll = rememberScrollState(), text = {
                Column(
                    Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    RunningProxyPanel(access, copy)
                    Text(
                        "Эти данные нужны приложениям на этом устройстве. После переподключения пароль может измениться.",
                        style = MaterialTheme.typography.bodySmall, color = LightGuide.muted
                    )
                }
            },
        )
    }
}

private data class CopyReceipt(val label: String, val success: Boolean)

/** The running listener and the next connection's credentials are intentionally separate. */
@Composable
fun RunningProxyPanel(access: LocalProxyAccess, copy: (String) -> Boolean) {
    var reveal by remember(access, LocalWindowInfo.current.isWindowFocused) { mutableStateOf(false) }
    var receipt by remember(access) { mutableStateOf<CopyReceipt?>(null) }
    fun write(text: String, message: String) {
        receipt = if (copy(text)) CopyReceipt(message, true) else CopyReceipt("Не удалось скопировать. Повторите ещё раз.", false)
    }
    LaunchedEffect(receipt) {
        if (receipt?.success == true) {
            delay(4_000)
            receipt = null
        }
    }
    if (reveal) {
        LaunchedEffect(access) {
            delay(12_000)
            reveal = false
        }
    }
    Column(Modifier.fillMaxWidth().phosphorDisplay().padding(12.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
        Text("Текущий прокси", style = MaterialTheme.typography.labelLarge, color = LightGuide.phosphor)
        SelectionContainer {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(access.address, style = MaterialTheme.typography.titleMedium, color = LightGuide.ink)
                Text(SettingsWords.LOGIN + " · " + access.username, color = LightGuide.ink)
            }
        }
        // Keep the generic selection menu from copying a password without its sensitive marker.
        Text(SettingsWords.PASSWORD + " · " + if (reveal) access.password else "••••••••", color = LightGuide.ink)
        InstrumentActions(
            listOf(
                InstrumentAction(if (reveal) "Скрыть пароль" else "Показать пароль", { reveal = !reveal }, tag = "proxy_reveal"),
                InstrumentAction("Копировать пароль", { write(access.password, "Пароль скопирован") }, tag = "proxy_copy_password"),
            )
        )
        InstrumentActions(
            listOf(
                InstrumentAction("Копировать адрес", { write(access.address, "Адрес скопирован") }, tag = "proxy_copy_address"),
                InstrumentAction("Копировать ссылку с паролем", { write(access.url(), "Ссылка скопирована") }, tag = "proxy_copy_url"),
            )
        )
        receipt?.let {
            Text(
                it.label, Modifier.testTag("proxy_copy_result").semantics { liveRegion = LiveRegionMode.Polite },
                color = if (it.success) LightGuide.accent else LightGuide.problem, style = MaterialTheme.typography.bodySmall
            )
        }
    }
}

@Composable
fun ProxyCredentialsEditor(savedUser: String, savedPassword: String, commit: (String, String) -> Unit) {
    // Drafts stay in memory. Never carry the raw password in a saveable instance state.
    var user by remember { mutableStateOf(savedUser) }
    var password by remember { mutableStateOf(savedPassword) }
    val credentials = ProxyDraft(user, password)
    var sent by remember { mutableStateOf(savedUser to savedPassword) }
    val flush by rememberUpdatedState {
        val draft = credentials.validPair()
        if (draft != null && draft != sent) {
            sent = draft
            commit(draft.first, draft.second)
        }
    }
    LaunchedEffect(user, password) {
        delay(900)
        flush()
    }
    DisposableEffect(Unit) { onDispose { flush() } }
    Column(Modifier.fillMaxWidth().testTag("settings_proxy_credentials"), verticalArrangement = Arrangement.spacedBy(7.dp)) {
        Text(SettingsWords.PROXY_ACCESS, style = MaterialTheme.typography.titleMedium)
        Text(SettingsWords.PROXY_HELP, style = MaterialTheme.typography.bodySmall, color = LightGuide.muted)
        val login: @Composable (Modifier) -> Unit = { width ->
            InstrumentField(
                user,
                { user = it },
                width.testTag("proxy_username"),
                input = FieldInput(singleLine = true),
                content = FieldContent(label = { Text(SettingsWords.LOGIN) }),
                feedback = FieldFeedback(
                    isError = credentials.userError,
                    validationMessage = if (user.isBlank()) "Укажите логин" else SettingsWords.PROXY_RULES,
                ),
            )
        }
        val secret: @Composable (Modifier) -> Unit = { width ->
            InstrumentField(
                password,
                { password = it },
                width.testTag("proxy_password"),
                input = FieldInput(
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    singleLine = true,
                ),
                content = FieldContent(label = { Text(SettingsWords.PASSWORD) }),
                feedback = FieldFeedback(
                    isError = credentials.passwordError,
                    validationMessage = if (password.isEmpty()) "Укажите пароль" else SettingsWords.PROXY_RULES,
                ),
            )
        }
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            if (maxWidth >= 456.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    login(Modifier.weight(1f))
                    secret(Modifier.weight(1f))
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                    login(Modifier.fillMaxWidth())
                    secret(Modifier.fillMaxWidth())
                }
            }
        }
        val reason = credentials.issue
        if (reason != null) Text(reason, color = LightGuide.problem, style = MaterialTheme.typography.bodySmall)
        Text(SettingsWords.PROXY_RULES, style = MaterialTheme.typography.bodySmall, color = LightGuide.muted)
    }
}

// Intentionally avoid a generated toString containing credentials.
private class ProxyDraft(private val user: String, private val password: String) {
    private val cleared = user.isBlank() && password.isEmpty()
    val userError = !cleared && !LocalProxyAccess.valid(user.trim())
    val passwordError = !cleared && !LocalProxyAccess.valid(password)
    val issue = when {
        userError && user.isBlank() -> "Укажите логин или очистите оба поля."
        passwordError && password.isEmpty() -> "Укажите пароль или очистите оба поля."
        user.trim().length > 64 || password.length > 64 -> "Не более 64 символов в каждом поле. Изменения не сохранены."
        userError || passwordError -> "Проверьте символы. Предыдущие данные сохранены."
        else -> null
    }

    fun validPair(): Pair<String, String>? = if (userError || passwordError) null else user.trim() to password
}
