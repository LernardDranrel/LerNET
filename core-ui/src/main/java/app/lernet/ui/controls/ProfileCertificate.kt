package app.lernet.ui.controls

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.lernet.config.model.ServerCertificate
import app.lernet.config.model.ServerCertificate.Check
import app.lernet.engine.compile.ProfileEditSource

/** A subscription can be inspected here. Changes belong to a separate, editable copy. */
@Composable
fun ProfileCertificate(
    source: ProfileEditSource?,
    value: ServerCertificate?,
    change: ((ServerCertificate?) -> Unit)? = null,
) {
    if (source == null || !source.owned.hasTls) return
    if (value == null && (!source.owned.supportsPin || change == null)) return
    var open by remember(source, value) { mutableStateOf(false) }
    val hash = value?.sha256
    InstrumentPlate {
        GroupLegend("Сертификат сервера")
        Text(
            certificateSummary(value?.check), Modifier.testTag("profile_certificate_status"), style = MaterialTheme.typography.bodyMedium,
            color = when (value?.check) {
                Check.UNVERIFIED, Check.INVALID, Check.INVALID_KEYS -> LightGuide.warning
                else -> LightGuide.ink
            }
        )
        when {
            value?.check == Check.PUBLIC_KEYS -> PublicKeyReadings(value.publicKeys, "profile_public_keys")
            change == null -> hash?.let { ReadOnlyPin(it, open) { open = !open } }
            value?.check != Check.INVALID && value?.check != Check.INVALID_KEYS ->
                CertificateActions(value, source.owned.supportsPin, { change(null) }, { open = true })
        }
    }
    if (open && change != null) {
        CertificateDialog(value, { open = false }) {
            open = false
            change(it)
        }
    }
}

private fun certificateSummary(check: Check?): String = when (check) {
    Check.UNVERIFIED -> "Проверка сертификата отключена. Подлинность сервера не подтверждается."
    Check.PIN_ONLY -> "Сверяем только отпечаток сертификата. Имя сервера и цепочка доверия не проверяются."
    Check.PIN_AND_CHAIN -> "Проверяем имя сервера, цепочку доверия и отпечаток сертификата."
    Check.INVALID -> "Некорректный отпечаток или несовместимые настройки TLS. Проверьте исходную ссылку."
    Check.PUBLIC_KEYS -> "Сверяем открытый ключ сервера по SHA-256. При замене сертификата ключ может остаться прежним."
    Check.INVALID_KEYS -> ServerCertificate.PUBLIC_KEY_ERROR
    null -> "Действует обычная проверка имени сервера и цепочки доверия."
}

@Composable
private fun ReadOnlyPin(hash: String, open: Boolean, toggle: () -> Unit) {
    InstrumentAuxKey(toggle, Modifier.fillMaxWidth().testTag("profile_view_pin")) {
        Text(if (open) "Скрыть отпечаток" else "Показать отпечаток SHA-256")
    }
    if (open) CertificateFingerprint(hash, Modifier.testTag("profile_read_pin"))
}

@Composable
private fun CertificateActions(value: ServerCertificate?, supportsPin: Boolean, trust: () -> Unit, edit: () -> Unit) {
    if (value?.check == Check.UNVERIFIED) {
        InstrumentAuxKey(trust, Modifier.fillMaxWidth().testTag("profile_enable_trust")) {
            Text("Включить обычную проверку")
        }
    }
    if (supportsPin) {
        InstrumentAuxKey(edit, Modifier.fillMaxWidth().testTag("profile_set_pin")) {
            Text(if (value?.sha256 == null) "Указать отпечаток SHA-256" else "Проверить или изменить отпечаток")
        }
    }
}

/** Public-key hashes from native JSON stay separate from the Hysteria certificate editor. */
@Composable
internal fun PublicKeyReadings(hashes: List<String>, tag: String, title: String = "Отпечатки ключей") {
    var open by remember(hashes) { mutableStateOf(false) }
    InstrumentAuxKey({ open = true }, Modifier.fillMaxWidth().testTag(tag)) {
        Text("Сверить отпечатки ключей · ${hashes.size}")
    }
    if (!open) return
    val close = { open = false }
    InstrumentDialog(close, title = { Text(title) }, text = {
        DialogList(Modifier.fillMaxWidth().heightIn(max = 440.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
            items(hashes.size, key = { hashes[it] }) { index ->
                InstrumentPlate {
                    GroupLegend("SHA-256 · ключ ${index + 1}")
                    CertificateFingerprint(hashes[index], Modifier.testTag("public_key_$index"))
                }
            }
        }
    }, confirmButton = {
        InstrumentAuxKey(close, Modifier.testTag("public_keys_close")) { Text("Назад") }
    })
}

/** Align both SHA-256 values by byte. An eight-digit block still fits a narrow magnified screen. */
@Composable
internal fun CertificateFingerprint(hash: String, modifier: Modifier = Modifier) {
    val digest = remember(hash) { hash.uppercase().chunked(16).joinToString("\n") { it.chunked(8).joinToString(" ") } }
    SelectionContainer {
        Text(digest, modifier, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodyMedium)
    }
}

private fun grouped(value: String) = value.uppercase().chunked(4).joinToString(" ")

@Composable
private fun CertificateDialog(value: ServerCertificate?, dismiss: () -> Unit, confirm: (ServerCertificate?) -> Unit) {
    val existing = value?.sha256
    var clearing by remember { mutableStateOf(false) }
    var raw by remember { mutableStateOf(existing?.let(::grouped).orEmpty()) }
    var chain by remember { mutableStateOf(value?.check != Check.PIN_ONLY) }
    val entered = raw.filterNot(Char::isWhitespace)
    val next = ServerCertificate.fromLink(entered, pinOnly = !chain)
    val invalid = entered.isNotEmpty() && next == null
    InstrumentDialog(
        dismiss, title = { Text(if (clearing) "Снять привязку?" else "Отпечаток сертификата") },
        scroll = rememberScrollState(),
        text = {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                if (clearing) {
                    Text("После сохранения проверим имя сервера и цепочку доверия. Совпадение отпечатка больше не потребуется.")
                    return@Column
                }
                FingerprintField(raw, entered, invalid, next != null) { raw = it }
                ChainChoice(chain) { chain = it }
                if (existing != null) {
                    InstrumentAuxKey({ clearing = true }, Modifier.fillMaxWidth().testTag("profile_clear_pin")) {
                        Text("Снять привязку")
                    }
                }
            }
        }, confirmButton = {
            InstrumentCommand(
                { confirm(if (clearing) null else requireNotNull(next)) },
                Modifier.testTag("profile_apply_pin"), enabled = clearing || next != null
            ) {
                Text(if (clearing) "Снять" else "Готово")
            }
        }, dismissButton = {
            InstrumentAuxKey({ if (clearing) clearing = false else dismiss() }, Modifier.testTag("profile_cancel_pin")) {
                Text(if (clearing) "Назад" else "Отмена")
            }
        }
    )
}

@Composable
private fun FingerprintField(raw: String, entered: String, invalid: Boolean, complete: Boolean, set: (String) -> Unit) {
    Text(
        "Возьмите SHA-256 сертификата у владельца сервера. В ссылке Hysteria 2 он называется pinSHA256.",
        style = MaterialTheme.typography.bodySmall
    )
    val count = entered.count { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }
    val hint = when {
        invalid && count >= 64 -> "Проверьте знаки и разделители. Нужны 64 цифры от 0 до 9 и от A до F."
        invalid -> "Введено $count из 64. Можно вставить значение с двоеточиями или без них."
        !complete -> "64 цифры от 0 до 9 и от A до F. Можно вставить значение целиком."
        else -> "64 из 64. Формат верный."
    }
    InstrumentField(
        raw,
        set,
        Modifier.fillMaxWidth().testTag("profile_pin_digest"),
        input = FieldInput(
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii, autoCorrectEnabled = false),
            maxLines = 7,
            minLines = 2,
        ),
        content = FieldContent(label = { Text("SHA-256") }),
        feedback = FieldFeedback(
            isError = invalid,
            validationMessage = hint.takeIf { invalid },
            supportingText = { Text(hint) },
        ),
    )
}

@Composable
private fun ChainChoice(chain: Boolean, set: (Boolean) -> Unit) {
    InstrumentToggleRow(chain, set, Modifier.fillMaxWidth().testTag("profile_pin_chain")) {
        Text("Проверять имя и цепочку доверия", Modifier.weight(1f))
    }
    Text(
        if (chain) {
            "Совпадение отпечатка обязательно, даже если сертификат выдан доверенным центром."
        } else {
            "Примем только сертификат с этим отпечатком, даже если он самоподписанный или просрочен."
        },
        style = MaterialTheme.typography.bodySmall, color = if (chain) LightGuide.muted else LightGuide.warning
    )
}
