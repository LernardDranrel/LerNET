package app.lernet.ui.controls

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import app.lernet.config.model.ServerCertificate
import app.lernet.config.subscription.CertificateChange
import app.lernet.config.subscription.SubscriptionApproval

/** One host per visible app window, including refreshes initiated in Expert. */
@Composable
fun SubscriptionReviewHost(approval: SubscriptionApproval) {
    DisposableEffect(approval) {
        val registration = approval.attach()
        onDispose(registration::close)
    }
    val request by approval.pending.collectAsState()
    val offer = request ?: return
    val later = { approval.reply(offer, false) }
    InstrumentDialog(
        later, title = { Text("Обновить подписку?") },
        scroll = rememberScrollState(), layout = DialogLayout(viewport = Modifier.testTag("subscription_approval")),
        text = {
            Column(
                Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(9.dp)
            ) {
                offer.host?.let { Text(it, style = MaterialTheme.typography.titleMedium) }
                if (offer.insecureSource) Text("Список получен по HTTP без шифрования.", color = LightGuide.warning)
                Text(CertificateChange.summary(offer.changes), color = LightGuide.warning)
                CertificateChangesButton(offer.changes)
                SubscriptionTotals(offer)
                if (offer.removed > 0) Text("Вместе с удалёнными кассетами исчезнут их личные правила.", color = LightGuide.warning)
                if (offer.skipped > 0) Text("Не удалось прочитать строк · ${offer.skipped}")
                if (offer.removalHeld) Text("Некоторых кассет нет в списке. LerNET пока сохранит их в папке.")
                Text(
                    "Если вы не ожидали этих изменений, отложите обновление и уточните их у поставщика.",
                    style = MaterialTheme.typography.bodySmall, color = LightGuide.muted
                )
            }
        }, dismissButton = {
            InstrumentAuxKey(later, Modifier.testTag("subscription_postpone")) { Text("Отложить") }
        }, confirmButton = {
            InstrumentCommand({ approval.reply(offer, true) }, Modifier.testTag("subscription_accept")) { Text("Обновить") }
        }
    )
}

@Composable
internal fun CertificateChangesButton(changes: List<CertificateChange>) {
    var open by remember(changes) { mutableStateOf(false) }
    InstrumentAuxKey({ open = true }, Modifier.fillMaxWidth().testTag("subscription_certificate_changes")) {
        Text("Сверить по выходам · ${changes.size}")
    }
    if (!open) return
    val close = { open = false }
    InstrumentDialog(close, title = { Text("Проверка серверов") }, text = {
        DialogList(Modifier.fillMaxWidth().heightIn(max = 440.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
            item {
                Text(
                    "Номера кассет соответствуют новому списку без пропущенных строк.",
                    style = MaterialTheme.typography.bodySmall, color = LightGuide.muted
                )
            }
            items(changes, key = { "${it.cassette}-${it.exit}" }) { change ->
                InstrumentPlate {
                    GroupLegend("Кассета ${change.cassette} · выход ${change.exit}")
                    Text(change.reason.label, color = LightGuide.warning)
                    val id = "${change.cassette}_${change.exit}"
                    if (change.reason == CertificateChange.Reason.TLS_DISABLED) {
                        if (change.before != null) {
                            CertificateReading("Сейчас", change.before, "old_keys_$id")
                        } else {
                            Text("Сейчас · TLS включён", style = MaterialTheme.typography.bodyMedium)
                        }
                        Text("После обновления · TLS выключен", style = MaterialTheme.typography.bodyMedium)
                    } else {
                        if (change.reason != CertificateChange.Reason.NEW_UNVERIFIED) {
                            CertificateReading("Сейчас", change.before, "old_keys_$id")
                        }
                        CertificateReading("После обновления", change.after, "new_keys_$id")
                    }
                }
            }
        }
    }, confirmButton = {
        InstrumentAuxKey(close, Modifier.testTag("subscription_exit_close")) { Text("Назад") }
    })
}

@Composable
private fun CertificateReading(title: String, certificate: ServerCertificate?, tag: String) {
    val label = when (certificate?.check) {
        ServerCertificate.Check.PIN_AND_CHAIN -> "отпечаток, имя и цепочка доверия"
        ServerCertificate.Check.PIN_ONLY -> "только отпечаток"
        ServerCertificate.Check.UNVERIFIED -> "без проверки сертификата"
        ServerCertificate.Check.INVALID -> "ошибка в настройках"
        ServerCertificate.Check.PUBLIC_KEYS -> "проверка открытого ключа"
        ServerCertificate.Check.INVALID_KEYS -> "ошибка в отпечатках ключей"
        null -> "без привязки к отпечатку"
    }
    Text("$title · $label", style = MaterialTheme.typography.bodyMedium)
    certificate?.sha256?.let { CertificateFingerprint(it) }
    if (certificate?.check == ServerCertificate.Check.PUBLIC_KEYS) PublicKeyReadings(certificate.publicKeys, tag, title)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SubscriptionTotals(offer: SubscriptionApproval.Offer) {
    FlowRow(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        val style = MaterialTheme.typography.bodyMedium
        Text("Добавится · ${offer.added}", style = style)
        Text("Изменится · ${offer.updated}", style = style)
        Text("Удалится · ${offer.removed}", style = style)
    }
}
