package app.lernet.config.parse

import app.lernet.config.subscription.CertificateChange

/** A local intake summary. No remote call, raw URL, link, key, or profile contents in the result. */
data class ImportInspection(
    val kind: String,
    val detail: String,
    val repeated: Int = 0,
    val warning: Boolean = false,
    val remote: Boolean = false,
    val archive: Boolean = false,
    val cassettes: Int = 0,
    val exits: Int = 0,
    val sourceDns: Int = 0,
    val unused: Int = 0,
    val adding: Int = cassettes,
    val addingDns: Int = sourceDns,
    val certificates: List<CertificateChange> = emptyList(),
) {
    companion object {
        fun read(raw: String, guess: ImportGuess? = null): ImportInspection? =
            ImportPlan.review(raw, hint = guess)?.inspection

        /** Delete only identical share-link lines and keep unrelated lines, comments and their order. */
        fun withoutRepeatedLinks(raw: String): String {
            val seen = hashSetOf<String>()
            val separator = if ("\r\n" in raw) "\r\n" else "\n"
            return raw.lineSequence().filter { line ->
                val trimmed = line.trim()
                !ShareLinkParser.isShareLink(trimmed) || seen.add(trimmed)
            }.joinToString(separator)
        }
    }
}
