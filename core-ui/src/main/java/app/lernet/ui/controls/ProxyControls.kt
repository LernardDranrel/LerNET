package app.lernet.ui.controls

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import app.lernet.config.net.LocalProxyAccess
import app.lernet.engine.text.SettingsWords
import kotlinx.coroutines.delay

/** The running listener and the next connection's credentials are intentionally separate. */
@Composable
fun RunningProxyPanel(access: LocalProxyAccess, copy: (String) -> Unit) {
    var reveal by remember(access) { mutableStateOf(false) }
    if (reveal) LaunchedEffect(access) {
        delay(12_000)
        reveal = false
    }
    Column(Modifier.fillMaxWidth().phosphorDisplay().padding(12.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
        Text("Текущий прокси", style = MaterialTheme.typography.labelLarge, color = LightGuide.phosphor)
        SelectionContainer {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(access.address, style = MaterialTheme.typography.titleMedium, color = LightGuide.ink)
                Text(SettingsWords.LOGIN + " · " + access.username, color = LightGuide.ink)
                Text(SettingsWords.PASSWORD + " · " + if (reveal) access.password else "••••••••", color = LightGuide.ink)
            }
        }
        InstrumentActions(listOf(
            InstrumentAction(if (reveal) "Скрыть пароль" else "Показать пароль", { reveal = !reveal }, tag = "proxy_reveal"),
            InstrumentAction("Копировать адрес", { copy(access.address) }, tag = "proxy_copy_address"),
        ))
        InstrumentKey({ copy(access.url()) }, Modifier.fillMaxWidth().testTag("proxy_copy_url")) {
            Text("Копировать ссылку с паролем")
        }
    }
}

@Composable
fun ProxyCredentialsEditor(savedUser: String, savedPassword: String, commit: (String, String) -> Unit) {
    // Drafts stay in memory. Never carry the raw password in a saveable instance state.
    var user by remember { mutableStateOf(savedUser) }
    var password by remember { mutableStateOf(savedPassword) }
    val cleared = user.isBlank() && password.isEmpty()
    val userError = !cleared && !LocalProxyAccess.valid(user.trim())
    val passwordError = !cleared && !LocalProxyAccess.valid(password)
    var sent by remember { mutableStateOf(savedUser to savedPassword) }
    val flush by rememberUpdatedState {
        val draft = user.trim() to password
        if (!userError && !passwordError && draft != sent) {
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
            InstrumentField(user, { user = it }, width.testTag("proxy_username"),
                singleLine = true, label = { Text(SettingsWords.LOGIN) }, isError = userError,
                validationMessage = if (user.isBlank()) "Укажите логин" else SettingsWords.PROXY_RULES)
        }
        val secret: @Composable (Modifier) -> Unit = { width ->
            InstrumentField(password, { password = it }, width.testTag("proxy_password"),
                singleLine = true, label = { Text(SettingsWords.PASSWORD) }, isError = passwordError,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                visualTransformation = PasswordVisualTransformation(),
                validationMessage = if (password.isEmpty()) "Укажите пароль" else SettingsWords.PROXY_RULES)
        }
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            if (maxWidth >= 456.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    login(Modifier.weight(1f))
                    secret(Modifier.weight(1f))
                }
            } else Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                login(Modifier.fillMaxWidth())
                secret(Modifier.fillMaxWidth())
            }
        }
        val reason = when {
            userError && user.isBlank() -> "Укажите логин или очистите оба поля."
            passwordError && password.isEmpty() -> "Укажите пароль или очистите оба поля."
            user.trim().length > 64 || password.length > 64 -> "Не более 64 символов в каждом поле. Изменения не сохранены."
            userError || passwordError -> "Проверьте символы. Предыдущие данные сохранены."
            else -> null
        }
        if (reason != null) Text(reason, color = LightGuide.problem, style = MaterialTheme.typography.bodySmall)
        Text(SettingsWords.PROXY_RULES, style = MaterialTheme.typography.bodySmall, color = LightGuide.muted)
    }
}
