package app.lernet.config.transfer

import app.lernet.config.policy.PolicyWorkspace
import app.lernet.config.policy.PolicyWorkspaceCodec
import app.lernet.config.redact.SecretRedactor
import java.text.BreakIterator
import java.util.Locale

private const val LABEL_LIMIT = 40
private const val GENERIC_FOLDER = "папка"
private val fileControls = Regex("""[\\/:*?"<>|\p{Cc}\p{Cs}\u061c\u200e\u200f\u2028-\u202e\u2066-\u2069]""")

/** Suggested names are visible outside the app. Keep the extension intact and omit links or credentials. */
private fun String.archiveLabel(): String {
    if (contains("://") || SecretRedactor.redact(this) != this) return GENERIC_FOLDER
    val safe = replace(fileControls, "_").trim { it.isWhitespace() || it == '.' }
    if (safe.codePointCount(0, safe.length) <= LABEL_LIMIT) return safe.ifBlank { GENERIC_FOLDER }
    val limit = safe.offsetByCodePoints(0, LABEL_LIMIT)
    val characters = BreakIterator.getCharacterInstance(Locale.ROOT).apply { setText(safe) }
    val end = if (characters.isBoundary(limit)) limit else characters.preceding(limit).coerceAtLeast(0)
    return safe.take(end).trimEnd().ifBlank { GENERIC_FOLDER }
}

/** No profile, rule or subscription contents should escape to the UI or a saved state bundle. */
class ArchiveContents(
    val folder: String?,
    val folders: Int,
    val profiles: Int,
    val subscriptions: Int,
    val templates: Int?,
    val rules: Int,
) {
    val wholeLibrary get() = folder == null

    fun fileName(options: ArchiveOptions): String {
        val label = folder?.archiveLabel() ?: if (options.templates) "all" else "library"
        return "LerNET-$label.lernet.json"
    }

    fun allows(options: ArchiveOptions): Boolean =
        (!options.templates || wholeLibrary && templates != null) &&
            (options.templates || folders > 0 || profiles > 0)
}

data class ArchiveOptions(val templates: Boolean, val subscriptions: Boolean) {
    /** Reject a scope change before a destination stream is opened, especially after returning from a file picker. */
    fun encode(library: TransferBundle, workspace: PolicyWorkspace? = null): String {
        check(templates == (workspace != null)) { CHANGED }
        if (workspace != null) {
            check(library.scope == "all" && workspace.legacy == library) { CHANGED }
        }
        val copy = if (subscriptions) library else library.detachSubscriptions(library.subscriptionAddresses())
        return if (workspace == null) {
            TransferCodec.encode(copy)
        } else {
            PolicyWorkspaceCodec.encode(workspace.copy(legacy = copy))
        }
    }

    companion object {
        const val CHANGED = "Состав архива изменился. Открой экспорт заново и проверь, что попадёт в файл."
    }
}
