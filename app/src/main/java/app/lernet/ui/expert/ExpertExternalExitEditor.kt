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
import app.lernet.ui.controls.DialogLayout
import app.lernet.ui.controls.FieldContent
import app.lernet.ui.controls.FieldInput
import app.lernet.ui.controls.InstrumentAuxKey
import app.lernet.ui.controls.InstrumentChoice
import app.lernet.ui.controls.InstrumentCommand
import app.lernet.ui.controls.InstrumentDialog
import app.lernet.ui.controls.InstrumentField
import app.lernet.ui.controls.InstrumentNumberField
import app.lernet.ui.controls.NetworkHostField
import app.lernet.ui.controls.NumberFormatSpec
import app.lernet.ui.controls.NumberPresentation
import app.lernet.ui.controls.rememberExpertDismiss

@Composable
internal fun ExpertExternalExitEditor(
    existing: TransferProfile?,
    onDismiss: () -> Unit,
    formMemory: ExpertFormMemory = remember { ExpertFormMemory() },
    onSave: suspend (ExternalExitRequest, TransferProfile?) -> String?,
) {
    val initial = remember(existing) { existing?.let(ExternalExitProfiles::describe) }
    val draft = rememberExternalDraft(existing, initial, formMemory)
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
    val request = draft.request()
    val errors = ExternalExitProfiles.validateEditor(request, draft.authenticated)
    val close = rememberExpertDismiss(draft.changed(initial), busy, onDismiss)
    val changed = { saveError = null }
    InstrumentDialog(
        onDismissRequest = close,
        title = { Text(stringResource(if (existing == null) R.string.expert_external_add else R.string.expert_external_edit)) },
        scroll = rememberScrollState(), layout = DialogLayout(viewport = Modifier.heightIn(max = 500.dp)),
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                ExpertHint(R.string.expert_external_hint)
                draft.ProtocolChoice(existing != null, busy, changed)
                draft.ServerFields(busy, changed)
                draft.Credentials(busy, changed)
                if (draft.name.isNotBlank() && draft.host.isNotBlank()) {
                    errors.forEach { Text(it, color = MaterialTheme.colorScheme.error) }
                }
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
                enabled = !busy && errors.isEmpty() && draft.kind != ExternalExitKind.CORPORATE_INTERFACE,
                modifier = Modifier.fillMaxWidth().testTag("external_save"),
            ) { Text(stringResource(if (busy) R.string.expert_external_saving else R.string.expert_node_accept)) }
        },
        dismissButton = { InstrumentAuxKey(onClick = close, enabled = !busy) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
private fun ExternalExitDraft.ProtocolChoice(fixed: Boolean, busy: Boolean, changed: () -> Unit) {
    fun label(value: ExternalExitKind) =
        if (value == ExternalExitKind.SOCKS5) R.string.expert_external_socks else R.string.expert_external_http
    if (fixed) {
        Text(stringResource(label(kind)), style = MaterialTheme.typography.titleSmall)
        ExpertHint(R.string.expert_external_transport_fixed)
        return
    }
    listOf(ExternalExitKind.SOCKS5, ExternalExitKind.HTTP).forEach { choice ->
        InstrumentChoice(
            selected = kind == choice,
            onClick = {
                select(choice)
                changed()
            },
            enabled = !busy, modifier = Modifier.testTag("external_kind_" + choice.name),
            label = { Text(stringResource(label(choice))) },
        )
    }
}

@Composable
private fun ExternalExitDraft.ServerFields(busy: Boolean, changed: () -> Unit) {
    InstrumentField(
        name,
        {
            name = it
            changed()
        },
        modifier = Modifier.fillMaxWidth().testTag("external_name"),
        input = FieldInput(enabled = !busy, singleLine = true),
        content = FieldContent(label = { Text(stringResource(R.string.expert_external_name)) }),
    )
    NetworkHostField(stringResource(R.string.expert_external_host), host, {
        host = it
        changed()
    }, enabled = !busy)
    InstrumentNumberField(
        stringResource(R.string.expert_external_port),
        port,
        {
            port = it
            portEdited = true
            changed()
        },
        NumberFormatSpec(
            1..65535,
            initial = if (kind == ExternalExitKind.HTTP) 8080 else 1080,
        ),
        presentation = NumberPresentation(enabled = !busy),
    )
    if (kind == ExternalExitKind.HTTP) {
        ExpertCheckRow(R.string.expert_external_tls, tls, !busy) {
            tls = it
            changed()
        }
        ExpertHint(R.string.expert_external_http_hint)
    }
}

@Composable
private fun ExternalExitDraft.Credentials(busy: Boolean, changed: () -> Unit) {
    ExpertCheckRow(R.string.expert_external_auth, authenticated, !busy) {
        authenticated = it
        changed()
    }
    if (authenticated) {
        InstrumentField(
            username,
            {
                username = it
                changed()
            },
            modifier = Modifier.fillMaxWidth().testTag("external_username"),
            input = FieldInput(
                enabled = !busy,
                keyboardOptions = KeyboardOptions(autoCorrectEnabled = false),
                singleLine = true,
            ),
            content = FieldContent(label = { Text(stringResource(R.string.expert_external_username)) }),
        )
        InstrumentField(
            password,
            {
                password = it
                changed()
            },
            modifier = Modifier.fillMaxWidth().testTag("external_password"),
            input = FieldInput(
                enabled = !busy,
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Password),
                singleLine = true,
            ),
            content = FieldContent(label = { Text(stringResource(R.string.expert_external_password)) }),
        )
        Text(
            "Учётные данные сохранятся в конфиге и войдут в его экспорт.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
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
        scroll = rememberScrollState(), layout = DialogLayout(viewport = Modifier.heightIn(max = 400.dp)),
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
