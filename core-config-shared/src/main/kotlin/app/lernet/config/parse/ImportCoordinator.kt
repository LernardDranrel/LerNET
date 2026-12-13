package app.lernet.config.parse

import app.lernet.config.model.ProfileSource
import app.lernet.config.net.RemoteTextFetcher
import app.lernet.config.subscription.SubscriptionSchedule

class ImportCoordinator(
    private val fetcher: RemoteTextFetcher,
) {
    /** One share link of any supported protocol (the name stays from the time only VLESS was accepted). */
    fun importVless(link: String): ImportResult = ShareLinkParser.parse(link)

    fun importPastedJson(raw: String): ImportResult =
        JsonConfigParser.parse(raw, ProfileSource.JSON_PASTE, defaultName = "JSON")

    fun importJsonUrl(url: String): ImportResult {
        val checked = validateHttpUrl(url, field = "jsonUrl") ?: return fetchAndParseJson(url)
        return ImportResult.Failure(listOf(checked))
    }

    /** Run only on an explicit import. Classify and parse the exact same response. */
    fun importUrl(raw: String): ImportResult {
        val url = raw.trim()
        validateHttpUrl(url, field = "url")?.let { return ImportResult.Failure(listOf(it)) }
        return when (val fetched = fetcher.fetch(url)) {
            is RemoteTextFetcher.Result.Err -> ImportResult.Failure(listOf(FieldError("url", fetched.message)))
            is RemoteTextFetcher.Result.Ok -> when (ImportHint.classifyFetched(fetched.contentType, fetched.body).mode) {
                GuessedMode.JSON_URL -> JsonConfigParser.parse(fetched.body, ProfileSource.JSON_URL,
                    defaultName = "JSON", subscriptionUrl = url)
                else -> SubscriptionParser.parse(fetched.body, url,
                    SubscriptionSchedule.headerHours(fetched.headers["profile-update-interval"]))
            }
        }
    }

    fun importSubscriptionDocument(raw: String): ImportResult = SubscriptionParser.parse(raw, subscriptionUrl = "")

    fun importSubscription(url: String): ImportResult {
        val checked = validateHttpUrl(url, field = "subscriptionUrl")
        if (checked != null) return ImportResult.Failure(listOf(checked))
        return when (val fetched = fetcher.fetch(url)) {
            is RemoteTextFetcher.Result.Ok ->
                SubscriptionParser.parse(fetched.body, url, SubscriptionSchedule.headerHours(fetched.headers["profile-update-interval"]))
            is RemoteTextFetcher.Result.Err ->
                ImportResult.Failure(listOf(FieldError("subscriptionUrl", fetched.message)))
        }
    }

    private fun fetchAndParseJson(url: String): ImportResult = when (val fetched = fetcher.fetch(url)) {
        is RemoteTextFetcher.Result.Ok ->
            JsonConfigParser.parse(fetched.body, ProfileSource.JSON_URL, defaultName = "JSON", subscriptionUrl = url)
        is RemoteTextFetcher.Result.Err ->
            ImportResult.Failure(listOf(FieldError("jsonUrl", fetched.message)))
    }

    fun withDisplayName(result: ImportResult, displayName: String): ImportResult {
        val name = displayName.trim()
        if (name.isEmpty() || result !is ImportResult.Success || result.drafts.size != 1) {
            return result
        }
        return result.copy(drafts = result.drafts.map { it.copy(name = name) })
    }

    private fun validateHttpUrl(url: String, field: String): FieldError? {
        val trimmed = url.trim()
        if (trimmed.isEmpty()) return FieldError(field, "URL пуст")
        if (!trimmed.startsWith("https://", ignoreCase = true) &&
            !trimmed.startsWith("http://", ignoreCase = true)
        ) {
            return FieldError(field, "URL должен начинаться с http:// или https://")
        }
        return null
    }
}
