package app.lernet.desktop

import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import app.lernet.config.model.DnsPolicy
import app.lernet.engine.compile.DnsDraft
import app.lernet.engine.compile.EditorPathReview
import app.lernet.engine.text.EditorWords
import app.lernet.ui.controls.InstrumentAuxKey
import app.lernet.ui.controls.InstrumentCommand
import app.lernet.ui.controls.InstrumentDialog
import app.lernet.ui.controls.ProfileConflictDialog
import app.lernet.ui.controls.ProfileInactiveIssue
import app.lernet.ui.controls.ProfilePathDialog
import app.lernet.ui.controls.ProfileProperty

@Composable
internal fun DesktopProfileForm.ProfileDialogs(inspection: DesktopProfileReview) {
    ProfileInactiveIssue(exits, inactive, { inactive = null }, {
        choose(exits.select(it, edit))
        page = ProfileProperty.SERVER
    }, { part, id -> choose(exits.restore(part, edit, id)) })
    if (confirmDiscard) DiscardChanges()
    pathReview?.let { PathReview(it, inspection) }
    conflict?.let { ResolveConflict(it) }
    if (askDns) DnsApproval()
}

@Composable
private fun DesktopProfileForm.DiscardChanges() {
    InstrumentDialog(
        { confirmDiscard = false },
        title = { Text("Выйти из редактора?") },
        scroll = rememberScrollState(),
        text = { Text("Изменения профиля ещё не сохранены.") },
        confirmButton = {
            InstrumentCommand(
                {
                    confirmDiscard = false
                    close()
                },
                Modifier.testTag("profile_discard")
            ) { Text("Выйти без сохранения") }
        },
        dismissButton = {
            InstrumentAuxKey(
                { confirmDiscard = false },
                Modifier.testTag("profile_stay")
            ) { Text("Продолжить правку") }
        }
    )
}

@Composable
private fun DesktopProfileForm.PathReview(shown: EditorPathReview, inspection: DesktopProfileReview) {
    val latest = controller.state.collectAsState().value.saved
    ProfilePathDialog(
        shown, inspection.fields, !inspection.pending && inspection.saved == latest,
        close = { if (pathReview === shown) pathReview = null },
        inspect = {
            if (pathReview === shown) {
                pathReview = null
                page = ProfileProperty.PREVIEW
            }
        }
    )
}

@Composable
private fun DesktopProfileForm.ResolveConflict(offer: DesktopEditorConflict) {
    fun resolve(update: () -> Unit) {
        if (conflict !== offer) return
        conflict = null
        update()
    }
    ProfileConflictDialog(
        offer.review,
        stay = { resolve {} },
        reload = {
            resolve {
                val latest = controller.state.value.saved.profiles.firstOrNull { it.id == profile.id }
                if (latest?.selectedOutbound == null) {
                    close()
                } else {
                    replaceProfile(latest)
                }
            }
        },
        combine = { choices ->
            offer.review.combine(choices)?.let { merged ->
                resolve {
                    replaceProfile(requireNotNull(offer.latest), merged)
                }
            }
        },
    )
}

@Composable
private fun DesktopProfileForm.DnsApproval() {
    InstrumentDialog(
        { askDns = false }, title = { Text("DNS из конфига") },
        scroll = rememberScrollState(), text = { Text(EditorWords.DNS_PROFILE_WARNING) },
        dismissButton = { InstrumentAuxKey({ askDns = false }, Modifier.testTag("profile_dns_cancel")) { Text("Отмена") } },
        confirmButton = {
            InstrumentCommand({
                askDns = false
                edit = edit.copy(dnsPolicy = DnsPolicy.PROFILE, dnsRows = edit.dnsRows.ifEmpty { DnsDraft.add(emptyList()) })
            }, Modifier.testTag("profile_dns_confirm")) { Text("Использовать") }
        }
    )
}
