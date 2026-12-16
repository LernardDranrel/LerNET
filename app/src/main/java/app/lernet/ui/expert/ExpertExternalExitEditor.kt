package app.lernet.ui.expert

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import app.lernet.R
import app.lernet.config.policy.ExternalExitKind
import app.lernet.config.policy.ExternalExitProfiles
import app.lernet.config.policy.ExternalExitRequest
import app.lernet.config.transfer.TransferProfile
import app.lernet.routing.RoutePlatform
import app.lernet.ui.controls.InstrumentAuxKey
import app.lernet.ui.controls.InstrumentChoice
import app.lernet.ui.controls.InstrumentCommand
import app.lernet.ui.controls.InstrumentDialog
import app.lernet.ui.controls.InstrumentField
import app.lernet.ui.controls.InstrumentNumberField
import app.lernet.ui.controls.NetworkHostField
import app.lernet.ui.controls.rememberExpertDismiss

@Composable
internal fun ExpertExternalExitEditor(
    existing: TransferProfile?,
    onDismiss: () -> Unit,
    formMemory: ExpertFormMemory = remember { ExpertFormMemory() },
    onSave: suspend (ExternalExitRequest, TransferProfile?) -> String?,
) {
    val initial = remember(existing) { existing?.let(ExternalExitProfiles::describe) }
    var kind by formMemory.rememberField(existing?.id) { initial?.kind ?: ExternalExitKind.SOCKS5 }
    var name by formMemory.rememberField(existing?.id) { initial?.name.orEmpty() }
    var host by formMemory.rememberField(existing?.id) { initial?.host.orEmpty() }
    var port by formMemory.rememberField(existing?.id) { initial?.port?.takeIf { it > 0 }?.toString() ?: "1080" }
    var portEdited by formMemory.rememberField(existing?.id) { false }
    var authenticated by formMemory.rememberField(existing?.id) { initial?.username?.isNotEmpty() == true }
    var username by formMemory.rememberField(existing?.id) { initial?.username.orEmpty() }
    var password by remember(existing?.id) {
        formMemory.passwords.getOrPut(existing?.id ?: "new") { mutableStateOf(initial?.password.orEmpty()) }
    }
    var tls by formMemory.rememberField(existing?.id) { initial?.tls == true }
    val writing by formMemory.externalWrite
    val busy = writing != null
    var saveError by formMemory.rememberField<String?>(existing?.id) { null }
    val scope = rememberCoroutineScope()
    val dismiss by rememberUpdatedState(onDismiss)
    LaunchedEffect(writing) {
        val pending = writing ?: return@LaunchedEffect
        val error = pending.await()
        if (formMemory.externalWrite.value === pending) {
            formMemory.externalWrite.value = null
            saveError = error
            if (error == null) dismiss()
        }
    }
    val request = ExternalExitRequest(
        kind = kind, name = name, host = host.trim(), port = port.toIntOrNull() ?: 0,
        username = if (authenticated) username else "", password = if (authenticated) password else "",
        tls = kind == ExternalExitKind.HTTP && tls,
    )
    val errors = ExternalExitProfiles.validateEditor(request, authenticated)
    val dirty = kind != (initial?.kind ?: ExternalExitKind.SOCKS5) || name != initial?.name.orEmpty() ||
        host != initial?.host.orEmpty() || port != (initial?.port?.takeIf { it > 0 }?.toString() ?: "1080") ||
        authenticated != (initial?.username?.isNotEmpty() == true) || username != initial?.username.orEmpty() ||
        password != initial?.password.orEmpty() || tls != (initial?.tls == true)
    val close = rememberExpertDismiss(dirty, busy, onDismiss)
    InstrumentDialog(
        onDismissRequest = close,
        title = { Text(stringResource(if (existing == null) R.string.expert_external_add else R.string.expert_external_edit)) },
        scroll = rememberScrollState(), viewport = Modifier.heightIn(max = 500.dp),
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                ExpertHint(R.string.expert_external_hint)
                if (existing != null) {
                    Text(
                        stringResource(
                            if (kind == ExternalExitKind.SOCKS5) {
                                R.string.expert_external_socks
                            } else {
                                R.string.expert_external_http
                            }
                        ),
                        style = MaterialTheme.typography.titleSmall
                    )
                    ExpertHint(R.string.expert_external_transport_fixed)
                } else {
                    listOf(ExternalExitKind.SOCKS5, ExternalExitKind.HTTP).forEach { choice ->
                        InstrumentChoice(
                            selected = kind == choice,
                            onClick = {
                                if (!portEdited) port = if (choice == ExternalExitKind.HTTP) "8080" else "1080"
                                kind = choice
                                saveError = null
                            }, enabled = !busy, modifier = Modifier.testTag("external_kind_" + choice.name),
                            label = {
                                Text(
                                    stringResource(
                                        if (choice == ExternalExitKind.SOCKS5) {
                                            R.string.expert_external_socks
                                        } else {
                                            R.string.expert_external_http
                                        }
                                    )
                                )
                            },
                        )
                    }
                }
                InstrumentField(
                    name, {
                        name = it
                        saveError = null
                    }, label = { Text(stringResource(R.string.expert_external_name)) },
                    enabled = !busy, singleLine = true, modifier = Modifier.fillMaxWidth().testTag("external_name")
                )
                NetworkHostField(stringResource(R.string.expert_external_host), host, {
                    host = it
                    saveError = null
                }, enabled = !busy)
                InstrumentNumberField(stringResource(R.string.expert_external_port), port, {
                    port = it
                    portEdited = true
                    saveError = null
                }, 1..65535, enabled = !busy, initial = if (kind == ExternalExitKind.HTTP) 8080 else 1080)
                if (kind == ExternalExitKind.HTTP) {
                    ExpertCheckRow(R.string.expert_external_tls, tls, !busy) {
                        tls = it
                        saveError = null
                    }
                    ExpertHint(R.string.expert_external_http_hint)
                }
                ExpertCheckRow(R.string.expert_external_auth, authenticated, !busy) {
                    authenticated = it
                    saveError = null
                }
                if (authenticated) {
                    InstrumentField(
                        username, {
                            username = it
                            saveError = null
                        },
                        label = { Text(stringResource(R.string.expert_external_username)) }, enabled = !busy, singleLine = true,
                        modifier = Modifier.fillMaxWidth().testTag("external_username"),
                        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false)
                    )
                    InstrumentField(
                        password, {
                            password = it
                            saveError = null
                        },
                        label = { Text(stringResource(R.string.expert_external_password)) }, enabled = !busy, singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Password),
                        modifier = Modifier.fillMaxWidth().testTag("external_password")
                    )
                }
                if (authenticated) {
                    Text(
                        "Учётные данные сохранятся в конфиге и войдут в его экспорт.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (name.isNotBlank() && host.isNotBlank()) errors.forEach { Text(it, color = MaterialTheme.colorScheme.error) }
                saveError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                ExpertHint(R.string.expert_external_saved_hint)
            }
        },
        confirmButton = {
            InstrumentCommand(
                onClick = {
                    saveError = null
                    formMemory.saveExternal(scope) { onSave(request, existing) }
                },
                enabled = !busy && errors.isEmpty() && kind != ExternalExitKind.CORPORATE_INTERFACE,
                modifier = Modifier.fillMaxWidth().testTag("external_save"),
            ) { Text(stringResource(if (busy) R.string.expert_external_saving else R.string.expert_node_accept)) }
        },
        dismissButton = { InstrumentAuxKey(onClick = close, enabled = !busy) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
internal fun ExpertExternalExitDetails(profile: TransferProfile, onDismiss: () -> Unit, onEdit: (() -> Unit)?) {
    val description = remember(profile) { ExternalExitProfiles.describe(profile) }
    val corporate = remember(profile) {
        runCatching { ExternalExitProfiles.platformRequirement(profile) == RoutePlatform.WINDOWS }.getOrDefault(false)
    }
    val binding = remember(profile) { runCatching { ExternalExitProfiles.binding(profile) }.getOrNull() }
    if (description == null && !corporate) return
    InstrumentDialog(
        onDismissRequest = onDismiss,
        title = { Text(profile.name) },
        scroll = rememberScrollState(), viewport = Modifier.heightIn(max = 400.dp),
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                if (corporate) {
                    ExpertHint(R.string.expert_external_corporate_unavailable)
                    binding?.let { Text(it.name, style = MaterialTheme.typography.titleSmall) }
                } else {
                    val description = requireNotNull(description)
                    Text(
                        stringResource(
                            if (description.kind == ExternalExitKind.SOCKS5) {
                                R.string.expert_external_socks
                            } else {
                                R.string.expert_external_http
                            }
                        )
                    )
                    Text(description.serverAddress, style = MaterialTheme.typography.titleMedium)
                    Text(
                        stringResource(
                            if (description.username.isEmpty()) {
                                R.string.expert_external_no_auth
                            } else {
                                R.string.expert_external_has_auth
                            }
                        )
                    )
                    if (description.tls) Text(stringResource(R.string.expert_external_tls))
                    if (description.kind == ExternalExitKind.HTTP) ExpertHint(R.string.expert_external_http_hint)
                }
                ExpertHint(R.string.expert_external_saved_hint)
            }
        },
        confirmButton = { InstrumentAuxKey(onDismiss) { Text(stringResource(R.string.close)) } },
        dismissButton = {
            if (!corporate && onEdit != null) InstrumentAuxKey(onEdit) { Text(stringResource(R.string.expert_external_edit)) }
        },
    )
}
