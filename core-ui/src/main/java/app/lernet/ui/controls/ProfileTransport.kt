package app.lernet.ui.controls

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import app.lernet.config.model.OutboundTls
import app.lernet.engine.compile.OwnedOutbound
import app.lernet.engine.compile.ProfileDraft
import app.lernet.engine.compile.TlsHandshake
import app.lernet.engine.compile.TransportField
import app.lernet.engine.compile.XhttpMode
import app.lernet.engine.text.EditorWords

class TransportProtocol(
    val protocol: String,
    val hasTls: Boolean,
    val transport: String,
    val reality: Boolean = false,
    val imported: OwnedOutbound? = null,
) {
    val field = TransportField.forType(transport)
    val title = listOfNotNull(
        protocol.takeIf { it.isNotBlank() }?.uppercase(),
        "TLS".takeIf { hasTls }, "Reality".takeIf { reality && hasTls },
        transport.takeIf { it.isNotBlank() }?.uppercase()
    ).joinToString(" · ")

    internal val showFingerprint = imported?.supportsFingerprint ?: OutboundTls.supportsFingerprint(protocol)
    internal val requiresFingerprint = reality || imported?.reality == OwnedOutbound.REALITY_PRESENT
    internal val inactiveTls = !hasTls && imported?.inactiveTls == true
}

class TransportValues(
    val sni: String,
    val fingerprint: String,
    val path: String,
    val mode: String,
    val utlsDisabled: Boolean,
)

class TransportActions(
    val setSni: (String) -> Unit,
    val setFingerprint: (String?) -> Unit,
    val setPath: (String) -> Unit,
    val setMode: (String) -> Unit,
)

@Composable
fun ProfileTransport(protocol: TransportProtocol, values: TransportValues, actions: TransportActions) {
    val field = protocol.field
    if (protocol.title.isBlank()) return
    InstrumentPlate {
        GroupLegend(protocol.title)
        if (protocol.hasTls) {
            TlsName(values.sni, actions.setSni)
            if (protocol.showFingerprint) Fingerprint(protocol, values, actions.setFingerprint)
        } else if (protocol.inactiveTls) {
            Text(
                "В кассете есть раздел TLS, но он не включён.",
                Modifier.testTag("profile_tls_inactive"), style = MaterialTheme.typography.bodySmall, color = LightGuide.warning
            )
        }
        if (field != TransportField.NONE) TransportPath(field, values.path, actions.setPath)
        if (protocol.transport == "xhttp" || protocol.transport == "splithttp") {
            val mode = values.mode
            ProfileChoice(
                "profile_transport_mode", EditorWords.MODE, mode,
                (XhttpMode.choices(protocol.imported?.mode ?: mode) + mode).distinct(), actions.setMode, EditorWords.SYSTEM_DEFINED
            )
            Text(EditorWords.MODE_HELP, style = MaterialTheme.typography.bodySmall, color = LightGuide.muted)
        }
        if (!protocol.hasTls && !protocol.inactiveTls && field == TransportField.NONE) {
            Text(
                "Дополнительных параметров транспорта для этого выхода нет.",
                style = MaterialTheme.typography.bodySmall, color = LightGuide.muted
            )
        }
    }
}

@Composable
private fun TlsName(sni: String, setSni: (String) -> Unit) {
    val invalid = !ProfileDraft.validTlsName(sni)
    val error = "Укажите имя без протокола, пути и порта"
    InstrumentField(
        sni,
        setSni,
        Modifier.fillMaxWidth().testTag("profile_sni"),
        input = FieldInput(
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
            singleLine = true,
        ),
        content = FieldContent(label = { Text("Имя сервера TLS (SNI)") }),
        feedback = FieldFeedback(
            isError = invalid,
            validationMessage = error,
            supportingText = { Text(if (invalid) error else "Имя для рукопожатия TLS. Уточните его у владельца сервера.") },
        ),
    )
}

@Composable
private fun Fingerprint(protocol: TransportProtocol, values: TransportValues, setFingerprint: (String?) -> Unit) {
    val required = protocol.requiresFingerprint
    val fingerprint = values.fingerprint
    val utlsDisabled = values.utlsDisabled
    ProfileChoice(
        "profile_fingerprint", EditorWords.FINGERPRINT,
        when {
            !utlsDisabled -> fingerprint
            required -> ""
            else -> null
        },
        (TlsHandshake.CHOICES + protocol.imported?.fingerprint.orEmpty() + fingerprint).distinct(), setFingerprint,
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

@Composable
private fun TransportPath(field: TransportField, path: String, setPath: (String) -> Unit) {
    val service = field == TransportField.SERVICE
    val invalid = if (service) path.any { it.isISOControl() || it.isWhitespace() } else !ProfileDraft.validPath(path)
    val error = if (service) "Укажите сервис без пробелов" else "Введите путь без адреса, пробелов и знака #"
    InstrumentField(
        path,
        setPath,
        Modifier.fillMaxWidth().testTag(if (service) "profile_service" else "profile_path"),
        input = FieldInput(
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
            singleLine = true,
        ),
        content = FieldContent(
            label = { Text(if (service) "Имя сервиса gRPC" else EditorWords.PATH) },
            placeholder = { Text(if (service) "ServiceName" else "/") },
        ),
        feedback = FieldFeedback(
            isError = invalid,
            validationMessage = error,
            supportingText = {
                Text(
                    if (invalid) {
                        error
                    } else if (service) {
                        "Значение поля service_name на сервере."
                    } else {
                        "Например, /stream"
                    }
                )
            },
        ),
    )
}
