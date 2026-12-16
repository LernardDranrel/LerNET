package app.lernet.desktop

import androidx.compose.runtime.MutableState
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.lernet.config.model.DnsPolicy
import app.lernet.engine.compile.EditorPathReview
import app.lernet.engine.compile.ProfileConflict
import app.lernet.engine.compile.ProfileDraft
import app.lernet.engine.compile.ProfileEditSource
import app.lernet.engine.compile.ProfileOutbounds
import app.lernet.engine.compile.ProfileProblem
import app.lernet.engine.compile.ProfileSelection
import app.lernet.ui.controls.ProfileProperty
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal class DesktopProfileActions(
    val onClose: () -> Unit,
    val onOpenCopy: ((String) -> Unit)? = null,
    val onDirty: (Boolean) -> Unit = {},
)

internal class DesktopEditorSource(val profile: StoredProfile, val combined: ProfileSelection? = null)
internal class DesktopEditorConflict(val latest: StoredProfile?, val review: ProfileConflict)

/** A result authorizes only the library and field values that produced it. */
internal class DesktopProfileReview(
    val saved: StoredState,
    val review: ProfileDraftReview?,
    val current: () -> Boolean,
) {
    val pending get() = review == null
    val issue get() = review?.problem?.part
    val fields get() = review?.fields.orEmpty()
    val preview get() = review?.preview
}

/** A subscription refresh can replace a clean draft while the copy command is completing. */
internal class SubscriptionCopyState {
    var refreshing by mutableStateOf(false)
    var copying by mutableStateOf(false)
    var receipt by mutableStateOf<String?>(null)
    val busy get() = refreshing || copying
}

/** Lives for one source revision. Only the property page is saveable across window recreation. */
internal class DesktopProfileForm(
    source: DesktopEditorSource,
    val baseline: ProfileOutbounds,
    val controller: DesktopController,
    private val actions: State<DesktopProfileActions>,
    private val scope: CoroutineScope,
    val copy: SubscriptionCopyState,
    property: MutableState<ProfileProperty>,
    private val replace: (DesktopEditorSource) -> Unit,
) {
    val profile = source.profile
    val readOnly = !profile.subscriptionUrl.isNullOrBlank()
    var page by property
    var selection by mutableStateOf(source.combined ?: ProfileSelection(baseline, baseline.initial.draft))
        private set
    val exits get() = selection.exits
    var edit: ProfileDraft
        get() = selection.draft
        set(value) {
            if (value != selection.draft) choose(ProfileSelection(exits, value))
        }
    val changes by derivedStateOf { exits.changes(edit) }
    val changed get() = changes.isNotEmpty()

    var confirmDiscard by mutableStateOf(false)
    var askDns by mutableStateOf(false)
    var inactive by mutableStateOf<ProfileProblem?>(null)
    var conflict by mutableStateOf<DesktopEditorConflict?>(null)
    var error by mutableStateOf<String?>(null)
    var pathReview by mutableStateOf<EditorPathReview?>(null)

    fun choose(next: ProfileSelection) {
        selection = next
        inactive = null
        error = null
    }

    fun requestClose() {
        if (changed) confirmDiscard = true else close()
    }

    fun close() = actions.value.onClose()

    fun replaceProfile(next: StoredProfile, combined: ProfileSelection? = null) {
        replace(DesktopEditorSource(next, combined))
        page = ProfileProperty.DETAILS
    }

    fun save(inspection: DesktopProfileReview) {
        if (!inspection.current() || !changed || conflict != null || pathReview != null) return
        val candidate = inspection.review?.candidate ?: return
        val preview = inspection.preview?.takeIf { it.isValid } ?: return
        error = null
        when (controller.library.saveEditedProfile(profile, candidate, preview)) {
            ProfileWrite.SAVED -> close()
            ProfileWrite.PATH_CHANGED -> pathReview = EditorPathReview(
                inspection.saved.pathChanges(controller.state.value.saved, candidate), inspection.fields
            )
            ProfileWrite.PROFILE_CHANGED -> reviewConflict(controller.state.value.saved)
            ProfileWrite.FAILED -> error = controller.state.value.message.ifBlank { "Не удалось записать изменения" }
        }
    }

    private fun reviewConflict(snapshot: StoredState) {
        val latest = snapshot.profiles.firstOrNull { it.id == profile.id }
        val newer = runCatching { latest?.editorOutbounds(snapshot.defaultDnsPolicy) }.getOrNull()
        val same = !readOnly &&
            latest != null &&
            latest.subscriptionUrl.isNullOrBlank() &&
            latest.source == profile.source &&
            latest.groupId == profile.groupId
        conflict = DesktopEditorConflict(latest, ProfileConflict(selection, newer, same))
    }

    fun createCopy(inspection: DesktopProfileReview) {
        if (copy.busy || copy.receipt != null || !inspection.current() || changed) return
        copy.copying = true
        error = null
        scope.launch {
            try {
                copy.receipt = withContext(Dispatchers.IO) { controller.library.duplicateReviewedProfile(profile) }
                if (copy.receipt == null) error = controller.state.value.message.ifBlank { "Не удалось создать копию" }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                error = "Не удалось создать копию"
            } finally {
                copy.copying = false
            }
        }
    }

    fun openCopy(copyId: String, inspection: DesktopProfileReview) {
        if (!inspection.current() || copy.receipt != copyId || changed) return
        val target = controller.state.value.saved.profiles.singleOrNull { it.id == copyId && it.subscriptionUrl.isNullOrBlank() }
        copy.receipt = null
        val open = actions.value.onOpenCopy
        when {
            target == null -> error = "Копия больше недоступна"
            open != null -> open(target.id)
            else -> replaceProfile(target)
        }
    }
}

internal fun StoredProfile.editorOutbounds(defaultDnsPolicy: String): ProfileOutbounds? {
    val outbound = selectedOutbound ?: return null
    val policy = DnsPolicy.fromStorage(if (dnsPolicy == "SYSTEM") defaultDnsPolicy else dnsPolicy)
    return ProfileOutbounds(
        ProfileEditSource(
            name, outbound.id, outbound.singBoxJson, dnsJson, policy,
            extensionsJson, modeOverride
        ),
        outbounds.map(StoredOutbound::model)
    )
}
