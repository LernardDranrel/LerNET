package app.lernet.desktop

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.sp
import app.lernet.config.model.DnsPolicy
import app.lernet.desktop.expert.ExpertSubscriptionUpdate
import app.lernet.engine.compile.ConfigNotes
import app.lernet.engine.compile.OwnedOutbound
import app.lernet.engine.compile.ProfilePart
import app.lernet.engine.compile.XhttpMode
import app.lernet.engine.text.EditorWords
import app.lernet.engine.text.SettingsWords
import app.lernet.ui.controls.DnsServersEditor
import app.lernet.ui.controls.EffectiveConfigPanel
import app.lernet.ui.controls.GroupLegend
import app.lernet.ui.controls.InstrumentKey
import app.lernet.ui.controls.InstrumentNumberField
import app.lernet.ui.controls.InstrumentPlate
import app.lernet.ui.controls.LightGuide
import app.lernet.ui.controls.NetworkHostField
import app.lernet.ui.controls.NumberFormatSpec
import app.lernet.ui.controls.NumberPresentation
import app.lernet.ui.controls.ProfileCertificate
import app.lernet.ui.controls.ProfileChanges
import app.lernet.ui.controls.ProfileDirectory
import app.lernet.ui.controls.ProfileDnsChoices
import app.lernet.ui.controls.ProfileExitChooser
import app.lernet.ui.controls.ProfileExtensionsEditor
import app.lernet.ui.controls.ProfileJsonPanel
import app.lernet.ui.controls.ProfileNameAndMode
import app.lernet.ui.controls.ProfileProperty
import app.lernet.ui.controls.ProfileTransport
import app.lernet.ui.controls.SubscriptionPreview
import app.lernet.ui.controls.TransportActions
import app.lernet.ui.controls.TransportProtocol
import app.lernet.ui.controls.TransportValues
import app.lernet.ui.controls.profileReading
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val editorMuted = LightGuide.muted

@Composable
internal fun DesktopProfileForm.PropertyPage(inspection: DesktopProfileReview, available: Boolean) {
    if (!available) {
        Text("Кассета удалена из библиотеки. Сохранить изменения в неё не получится.", color = LightGuide.problem)
    }
    if (readOnly && page == ProfileProperty.PREVIEW) {
        SubscriptionPreview(exits.active.number, inspection.fields, inspection.pending, inspection.preview?.isValid == true)
        return
    }
    if (readOnly || page == ProfileProperty.SERVER || page == ProfileProperty.DETAILS) {
        ProfileExitChooser(exits, edit.server, edit.port, available && !copy.busy, readOnly) { choose(exits.select(it, edit)) }
    }
    if (readOnly) {
        SubscriptionPage(inspection, available)
        return
    }
    when (page) {
        ProfileProperty.DETAILS -> DetailsPage(inspection)
        ProfileProperty.DNS -> DnsPage(inspection)
        ProfileProperty.EXTENSIONS -> ProfileExtensionsEditor(edit.extensions) { edit = edit.copy(extensions = it) }
        ProfileProperty.SERVER -> key(exits.source.outboundId) { ServerPage(inspection.issue) }
        ProfileProperty.PREVIEW -> PreviewPage(inspection)
    }
}

@Composable
private fun DesktopProfileForm.SubscriptionPage(inspection: DesktopProfileReview, available: Boolean) {
    val pending = inspection.pending
    val preview = inspection.preview
    val fields = inspection.fields
    val issue = inspection.issue
    ProfileChanges(changes, exits) { part, id -> choose(exits.restore(part, edit, id)) }
    InstrumentPlate {
        GroupLegend("Кассета подписки")
        Text("Параметры задаёт поставщик. Чтобы изменить их, создайте независимую копию.")
        if (changed) {
            Text(
                "Сохраните выбор выхода или верните прежний, чтобы обновить или скопировать кассету.",
                color = LightGuide.warning
            )
        }
        ExpertSubscriptionUpdate(
            profile.id, !changed && available && !copy.copying,
            onRefreshing = { copy.refreshing = it },
        ) {
            val url = requireNotNull(profile.subscriptionUrl)
            withContext(Dispatchers.IO) { controller.subscriptions.refreshNow(url) }
        }
        InstrumentKey(
            { createCopy(inspection) }, Modifier.fillMaxWidth().testTag("cfg-subscription-copy"),
            enabled = !changed && available && !copy.busy && copy.receipt == null
        ) {
            if (copy.copying) {
                Text("Копируем…", Modifier.testTag("profile_copying"))
            } else {
                Text("Создать копию")
            }
        }
    }
    ProfileCertificate(exits.source, edit.certificate)
    if (pending) {
        Text("Проверяем выход…", color = editorMuted)
    } else if (preview?.isValid == true) {
        EffectiveConfigPanel(fields)
    } else {
        Text(
            issue?.let { "Проверьте поле «" + it.title + "» в копии кассеты" }
                ?: preview?.errors?.joinToString("\n") ?: "Невозможно собрать конфигурацию",
            color = LightGuide.problem
        )
    }
}

@Composable
private fun DesktopProfileForm.DetailsPage(inspection: DesktopProfileReview) {
    val saved = inspection.saved
    ProfileChanges(changes, exits) { part, id -> choose(exits.restore(part, edit, id)) }
    ProfileDirectory({ page = it }) { part ->
        profileReading(
            part, edit.server, edit.dnsPolicy.name, edit.dnsRows.size,
            inspection.preview?.isValid == true, edit.extensions, inspection.pending
        )
    }
    InstrumentPlate {
        ProfileNameAndMode(
            edit.name, { edit = edit.copy(name = it) }, edit.modeOverride,
            { edit = edit.copy(modeOverride = it) }, saved.mode
        )
    }
    EngineSummary(saved)
}

@Composable
private fun EngineSummary(saved: StoredState) {
    InstrumentPlate {
        GroupLegend(EditorWords.ADVANCED)
        Text(EditorWords.ADVANCED_HELP, color = editorMuted, fontSize = 12.sp)
        Text(
            "MTU " + saved.tunMtu + " " + SettingsWords.BYTES + " · " + SettingsWords.XHTTP_TITLE +
                " · " +
                (
                    if (saved.xmuxChannels == XhttpMode.SINGLE_CHANNEL) {
                        SettingsWords.XHTTP_SINGLE.lowercase()
                    } else {
                        saved.xmuxChannels.toString()
                    }
                    ) + " · " + SettingsWords.LOG_LEVEL.lowercase() + " · " +
                when (saved.logLevel) {
                    "info" -> SettingsWords.LOG_INFO
                    "debug" -> SettingsWords.LOG_DEBUG
                    else -> SettingsWords.LOG_WARN
                }.lowercase(),
            color = editorMuted, fontSize = 12.sp
        )
    }
}

@Composable
private fun DesktopProfileForm.DnsPage(inspection: DesktopProfileReview) {
    InstrumentPlate {
        GroupLegend(EditorWords.DNS)
        Text(EditorWords.DNS_WHY, color = editorMuted, fontSize = 12.sp)
        ProfileDnsChoices(edit.dnsPolicy, baseline.initial.draft.dnsRows, edit.dnsRows) { value ->
            if (value == DnsPolicy.PROFILE) {
                askDns = true
            } else {
                edit = edit.copy(dnsPolicy = value, dnsRows = baseline.initial.draft.dnsRows)
            }
        }
        inspection.preview?.userChanges?.takeIf { it.isNotEmpty() }?.let { notes ->
            Text(ConfigNotes.HEADER, color = LightGuide.warning, fontSize = 12.sp)
            notes.forEach { Text("• $it", color = editorMuted, fontSize = 12.sp) }
        }
    }
    if (edit.dnsPolicy == DnsPolicy.PROFILE) {
        DnsServersEditor(edit.dnsRows) {
            edit = edit.copy(dnsRows = it)
        }
    }
}

@Composable
private fun DesktopProfileForm.ServerPage(issue: ProfilePart?) {
    val original = exits.source.owned
    InstrumentPlate {
        GroupLegend(EditorWords.NODE)
        Text(EditorWords.NODE_WHY, color = editorMuted, fontSize = 12.sp)
        NetworkHostField(EditorWords.SERVER, edit.server, { edit = edit.copy(server = it) })
        InstrumentNumberField(
            EditorWords.PORT,
            edit.port,
            { edit = edit.copy(port = it) },
            NumberFormatSpec(1..65535),
            presentation = NumberPresentation(
                error = EditorWords.PORT_ERROR.takeIf { issue == ProfilePart.PORT },
            ),
        )
    }
    ProfileTransport(
        TransportProtocol(
            original.protocol,
            hasTls = original.hasTls,
            transport = original.transportType,
            reality = original.reality == OwnedOutbound.REALITY_PRESENT,
            imported = original,
        ),
        values = TransportValues(
            sni = edit.sni,
            fingerprint = edit.fingerprint,
            path = edit.path,
            mode = edit.mode,
            utlsDisabled = edit.utlsDisabled,
        ),
        actions = TransportActions(
            setSni = { edit = edit.copy(sni = it) },
            setFingerprint = {
                edit = edit.copy(
                    fingerprint = it ?: original.fingerprint,
                    utlsDisabled = it == null,
                )
            },
            setPath = { edit = edit.copy(path = it) },
            setMode = { edit = edit.copy(mode = it) },
        ),
    )
    ProfileCertificate(exits.source, edit.certificate) { edit = edit.copy(certificate = it) }
}

@Composable
private fun PreviewPage(inspection: DesktopProfileReview) {
    val preview = inspection.preview
    val pending = inspection.pending
    val issue = inspection.issue
    if (pending) Text("Проверяем параметры…", color = editorMuted)
    if (preview?.isValid == true) {
        EffectiveConfigPanel(inspection.fields)
        ProfileJsonPanel(inspection.review?.fullJson.orEmpty(), LocalUserCopy.current)
    } else if (!pending) {
        Text(
            issue?.let { "Проверьте поле «" + it.title + "»" }
                ?: preview?.errors?.joinToString("\n") ?: "Невозможно собрать конфигурацию",
            color = LightGuide.problem
        )
    }
}
