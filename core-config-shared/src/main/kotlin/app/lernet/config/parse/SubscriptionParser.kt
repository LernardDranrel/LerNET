package app.lernet.config.parse

import app.lernet.config.model.ProfileSource

object SubscriptionParser {
    fun parse(body: String, subscriptionUrl: String, updateIntervalHours: Int? = null): ImportResult {
        val trimmed = body.removePrefix("\uFEFF").trim()
        return when {
            trimmed.isEmpty() -> ImportResult.Failure(listOf(FieldError("subscription", "Пустой ответ подписки")))
            trimmed.startsWith("{") || trimmed.startsWith("[") ->
                JsonConfigParser.parse(trimmed, ProfileSource.SUBSCRIPTION, "Подписка", subscriptionUrl)
                    .withInterval(updateIntervalHours)
            else -> parseLines(decodeMaybeBase64(trimmed), subscriptionUrl, updateIntervalHours)
        }
    }

    private fun parseLines(decoded: String, subscriptionUrl: String, updateIntervalHours: Int?): ImportResult {
        val drafts = mutableListOf<ImportedProfileDraft>()
        val skipped = mutableListOf<SkippedLine>()
        // Index original lines, including blanks and comments. Keep the same library limit as archives.
        decoded.lineSequence().forEachIndexed { index, raw ->
            val line = raw.trim()
            if (line.isEmpty() || line.startsWith("#") || line.startsWith("//")) return@forEachIndexed
            if (drafts.size + skipped.size >= 10_000) {
                return ImportResult.Failure(listOf(FieldError("subscription", "В списке больше 10 000 записей")))
            }
            when (val result = parseLine(line, index, subscriptionUrl)) {
                is ImportResult.Success -> drafts += result.drafts
                is ImportResult.Failure -> skipped += SkippedLine(index + 1, result.errors.joinToString("; ") { it.message })
            }
        }
        return when {
            drafts.isNotEmpty() -> ImportResult.Success(drafts, skipped, updateIntervalHours)
            skipped.isEmpty() -> ImportResult.Failure(listOf(FieldError("subscription", "В подписке нет серверов")))
            else -> {
                val reason = ImportReport.skipped(skipped) ?: "Не удалось разобрать ни одного сервера"
                ImportResult.Failure(listOf(FieldError("subscription", reason)))
            }
        }
    }

    private fun parseLine(line: String, index: Int, subscriptionUrl: String): ImportResult = when {
        ShareLinkParser.isShareLink(line) ->
            ShareLinkParser.parse(line).withSubscription(subscriptionUrl)
        line.startsWith("{") ->
            JsonConfigParser.parse(
                raw = line,
                source = ProfileSource.SUBSCRIPTION,
                defaultName = "Сервер ${index + 1}",
                subscriptionUrl = subscriptionUrl,
            )
        else -> {
            val scheme = line.substringBefore("://", "").takeIf { it.matches(Regex("[a-zA-Z][a-zA-Z0-9+.-]{0,15}")) }
            ImportResult.Failure(
                listOf(
                    FieldError(
                        "line[$index]",
                        if (scheme != null) {
                            "ссылки «$scheme://» не поддерживаются"
                        } else {
                            "строка не похожа ни на ссылку на сервер, " +
                                "ни на JSON-конфиг"
                        },
                    ),
                ),
            )
        }
    }

    private fun ImportResult.withSubscription(url: String): ImportResult =
        when (this) {
            is ImportResult.Success ->
                copy(drafts = drafts.map { it.copy(source = ProfileSource.SUBSCRIPTION, subscriptionUrl = url.ifBlank { null }) })
            is ImportResult.Failure -> this
        }

    private fun ImportResult.withInterval(hours: Int?): ImportResult =
        if (this is ImportResult.Success) copy(updateIntervalHours = hours) else this

    internal fun decodeMaybeBase64(raw: String): String {
        val compact = raw.replace("\\s".toRegex(), "")
        val looksBase64 = compact.matches(Regex("^[A-Za-z0-9+/=_-]+$"))
        if (!looksBase64) return raw
        val decoded = ShareLinkParser.decodeBase64(compact)
        return decoded?.takeIf { ShareLinkParser.countLinks(it) > 0 || it.contains("{") } ?: raw
    }
}
