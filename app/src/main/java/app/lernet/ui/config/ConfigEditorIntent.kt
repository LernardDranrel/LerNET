package app.lernet.ui.config

import app.lernet.config.model.ServerCertificate
import app.lernet.engine.compile.DnsServerDraft
import app.lernet.engine.compile.EditorPathReview
import app.lernet.engine.compile.ProfileConflict
import app.lernet.engine.compile.ProfileMergeSide
import app.lernet.engine.compile.ProfilePart

sealed class ConfigEditorIntent {
    // Input may contain a private link, a document URI or a complete configuration.
    final override fun toString(): String = "ConfigEditorIntent(${javaClass.simpleName})"

    data class Restore(val part: ProfilePart, val exitId: String? = null) : ConfigEditorIntent()
    data class SelectExit(val outboundId: String) : ConfigEditorIntent()

    sealed class Review : ConfigEditorIntent()
    data object DismissInactiveIssue : Review()
    data object Reload : Review()
    class DismissPathReview(val shown: EditorPathReview) : Review()
    sealed class Answer(val review: ProfileConflict) : Review() {
        class Stay(review: ProfileConflict) : Answer(review)
        class Reload(review: ProfileConflict) : Answer(review)
        class Combine(review: ProfileConflict, choices: Map<ProfilePart, ProfileMergeSide>) : Answer(review) {
            val selection = review.combine(choices)
        }
    }

    sealed class Field : ConfigEditorIntent()
    data class Name(val value: String) : Field()
    data class OverrideMode(val value: String?) : Field()
    data class Extensions(val value: String) : Field()
    data class Server(val value: String) : Field()
    data class Port(val value: String) : Field()
    data class Sni(val value: String) : Field()
    data class Path(val value: String) : Field()
    data class Mode(val value: String) : Field()
    data class Fingerprint(val value: String?) : Field()
    data class Certificate(val value: ServerCertificate?) : Field()

    sealed class Dns : ConfigEditorIntent()

    data class DnsRows(val rows: List<DnsServerDraft>) : Dns()
    data class DnsServer(val index: Int, val value: String) : Dns()
    data class DnsType(val index: Int, val value: String) : Dns()
    data object KeepSystemDns : Dns()
    data object TunnelDns : Dns()
    data object RequestProfileDns : Dns()
    data object ConfirmProfileDns : Dns()
    data object DismissProfileDns : Dns()

    data object Save : ConfigEditorIntent()

    data object RefreshSubscription : ConfigEditorIntent()

    data object CopySubscription : ConfigEditorIntent()
}

sealed class ConfigEditorEvent {
    data object Saved : ConfigEditorEvent()

    data object SaveFailed : ConfigEditorEvent()

    data class Copied(val profileId: String) : ConfigEditorEvent()
    data object CopyFailed : ConfigEditorEvent()
}
