package app.lernet.config.parse

import app.lernet.config.model.ProfileSource
import app.lernet.config.model.ServerCertificate
import app.lernet.config.subscription.CertificateChange
import app.lernet.config.subscription.RefreshPlan
import app.lernet.config.subscription.SubscribedConfig
import app.lernet.config.subscription.SubscriptionChanged
import app.lernet.config.subscription.SubscriptionOrigin
import app.lernet.config.subscription.SubscriptionRefresh
import app.lernet.config.transfer.ArchiveReview
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * One immutable decision per draft. Local inspection does no I/O. Only an explicit [download] may
 * fetch a URL and saving then consumes precisely that response. Do not put this object in saved state.
 */
class ImportPlan private constructor(
    val guess: ImportGuess,
    val inspection: ImportInspection,
    val result: ImportResult? = null,
    private val url: String? = null,
    private val mode: GuessedMode? = null,
    val reviewedChanges: RefreshPlan? = null,
    private val sourcePlan: ImportPlan? = null,
) {
    val ready: ImportResult.Success? get() = result as? ImportResult.Success
    val needsDownload: Boolean get() = url != null && ready == null
    val pendingAddress: String? get() = url?.takeIf { needsDownload }
    fun discardResponse(): ImportPlan = sourcePlan ?: this

    /** Validate even an empty baseline so an intervening import cannot silently change the decision. */
    fun requireCurrent(existing: List<SubscribedConfig>) {
        if (url == null || ready?.drafts?.all { it.subscriptionUrl == url } != true) throw SubscriptionChanged()
        if (reviewedChanges == null && existing.isNotEmpty()) throw SubscriptionChanged()
        reviewedChanges?.requireCurrent(existing)
    }
    val errors: List<FieldError> get() = (result as? ImportResult.Failure)?.errors.orEmpty()
    val canSubmit: Boolean get() = needsDownload || ready != null || (inspection.archive && !inspection.warning)
    val canName: Boolean get() = !inspection.remote && !inspection.archive && (ready?.drafts?.size ?: 1) == 1

    override fun toString() = "ImportPlan(ready=${ready != null}, remote=${inspection.remote}, archive=${inspection.archive})"

    /** A failed fetch is retryable. Never refetch a response the user has just reviewed. */
    suspend fun download(
        coordinator: ImportCoordinator,
        existing: List<SubscribedConfig> = emptyList(),
        origins: Map<String, SubscriptionOrigin> = emptyMap(),
    ): ImportPlan {
        val source = pendingAddress ?: return this
        val fetched = safely {
            when (mode) {
                GuessedMode.JSON_URL -> coordinator.importJsonUrl(source)
                GuessedMode.SUBSCRIPTION -> coordinator.importSubscription(source)
                else -> coordinator.importUrl(source)
            }
        }
        val original = discardResponse()
        if (fetched !is ImportResult.Success) return ImportPlan(guess, inspection, fetched, source, mode, sourcePlan = original)
        val changes = SubscriptionRefresh.planIfPresent(existing, fetched.drafts, origins, fetched.skipped.isNotEmpty())
        return ImportPlan(guess, inspectDownload(fetched, changes), fetched, source, mode, changes, original)
    }

    private fun inspectDownload(fetched: ImportResult.Success, changes: RefreshPlan?): ImportInspection {
        val display = summarize(fetched, inspection.kind, remote = true)
        val adding = changes?.adds ?: fetched.drafts
        val review = buildList {
            if (inspection.warning) add("HTTP без шифрования.")
            if (changes == null) {
                add("Создадим папку подписки. Имена задаёт источник.")
            } else {
                add("Добавится · ${adding.size}    Изменится · ${changes.changed}    Удалится · ${changes.removes.size}")
                if (changes.certificates.isNotEmpty()) add(CertificateChange.summary(changes.certificates))
                if (changes.removalHeld) add("Ответ неполный. Прежние кассеты останутся в папке.")
                if (changes.removes.isNotEmpty()) add("Вместе с удалёнными кассетами исчезнут их личные правила.")
            }
            add(display.detail)
        }.joinToString("\n")
        return display.copy(
            detail = review,
            warning = display.warning ||
                inspection.warning ||
                changes?.removalHeld == true ||
                !changes?.removes.isNullOrEmpty() ||
                !changes?.certificates.isNullOrEmpty(),
            certificates = changes?.certificates.orEmpty(),
            adding = adding.size, addingDns = adding.count { it.dnsJson != null },
        )
    }

    companion object {
        fun review(raw: String, forced: GuessedMode? = null, hint: ImportGuess? = null): ImportPlan? {
            val text = raw.removePrefix("\uFEFF").trim()
            if (text.isEmpty()) return null
            val guess = hint ?: ImportHint.detect(text)
            val mode = forced ?: guess.mode
            return when {
                text[0] == '{' && ArchiveReview.recognizes(text) -> archive(text, guess)
                requiresDownload(text, mode) -> remote(text, mode, guess)
                else -> local(text, mode, guess)
            }
        }

        private fun archive(text: String, guess: ImportGuess): ImportPlan {
            val bundle = runCatching { ArchiveReview.read(text, emptyList(), emptySet()) }.getOrNull()
            val inspection = if (bundle == null) {
                ImportInspection("Архив LerNET", "Не удалось проверить содержимое архива.", archive = true, warning = true)
            } else {
                ImportInspection(
                    if (bundle.workspace) "Рабочая область LerNET" else "Архив LerNET",
                    "Папок · ${bundle.folders}    Кассет · ${bundle.profiles}    Правил · ${bundle.rules}", archive = true
                )
            }
            return ImportPlan(guess, inspection)
        }

        private fun requiresDownload(text: String, mode: GuessedMode?): Boolean = when (mode) {
            GuessedMode.JSON_URL -> true
            GuessedMode.VLESS, GuessedMode.JSON_PASTE -> false
            GuessedMode.SUBSCRIPTION, null -> '\n' !in text && (text.startsWith("http://", true) || text.startsWith("https://", true))
        }

        private fun remote(text: String, mode: GuessedMode?, guess: ImportGuess): ImportPlan {
            val url = text.takeIf(ImportHint::isHttpUrl)?.toHttpUrlOrNull()
                ?: return ImportPlan(
                    guess,
                    ImportInspection(
                        "Проверьте ссылку",
                        "Введите один полный адрес HTTP или HTTPS без пробелов.", warning = true
                    )
                )
            val detail = (if (!url.isHttps) "HTTP без шифрования. " else "") +
                "По кнопке «Загрузить» получим список для просмотра. Подписку сохраним только после подтверждения."
            return ImportPlan(
                guess,
                ImportInspection(
                    "Источник · " + url.host, detail, warning = !url.isHttps,
                    remote = true
                ),
                url = text, mode = mode
            )
        }

        private fun local(text: String, mode: GuessedMode?, guess: ImportGuess): ImportPlan {
            val json = mode == GuessedMode.JSON_PASTE || (mode == null && text[0] in "[{")
            if (mode == null && !json) {
                return ImportPlan(
                    guess,
                    ImportInspection(
                        "Формат не определён",
                        "Проверьте текст или выберите формат вручную.", warning = true
                    )
                )
            }
            val parsed = safely {
                when {
                    json -> JsonConfigParser.parse(text, ProfileSource.JSON_PASTE, "JSON")
                    mode == GuessedMode.VLESS -> ShareLinkParser.parse(text)
                    else -> SubscriptionParser.parse(text, subscriptionUrl = "")
                }
            }
            val links = if (json) {
                emptyList()
            } else {
                text.lineSequence().map { it.trim() }
                    .filter(ShareLinkParser::isShareLink).toList()
            }
            val repeated = links.size - links.distinct().size
            val title = when {
                json -> "Конфиг JSON"
                links.isEmpty() -> "Документ подписки"
                else -> "Ссылок · ${links.size}     " + links.mapNotNull(ShareLinkParser::scheme).distinct()
                    .joinToString(" · ") { it.uppercase() }
            }
            val display = if (parsed is ImportResult.Success) {
                summarize(parsed, title, repeated = repeated)
            } else {
                ImportInspection(title, "Проверьте данные перед сохранением.", repeated, warning = true)
            }
            return ImportPlan(guess, display, parsed)
        }

        /** Only counts and fixed descriptions. Outbound tags, names, unknown keys and credentials stay private. */
        private fun summarize(result: ImportResult.Success, kind: String, repeated: Int = 0, remote: Boolean = false): ImportInspection {
            val drafts = result.drafts
            val exits = drafts.sumOf { it.outbounds.size }
            val dns = drafts.count { it.dnsJson != null }
            val extras = drafts.sumOf { it.unusedParts.size }
            val checks = drafts.asSequence().flatMap { it.outbounds }.mapNotNull {
                ServerCertificate.read(it.singBoxJson)?.check
            }.groupingBy { it }.eachCount()
            val unverified = checks[ServerCertificate.Check.UNVERIFIED] ?: 0
            val detail = buildList {
                add("Кассет · ${drafts.size}    Выходов · $exits")
                if (exits > drafts.size) {
                    add(
                        if (remote) {
                            "В новых кассетах выберем первый выход. В знакомых сохраним выбранный, если он остался в списке."
                        } else {
                            "В каждой кассете выберем первый выход. Его можно сменить в редакторе."
                        }
                    )
                }
                checks[ServerCertificate.Check.PIN_AND_CHAIN]?.let { add("Проверим сертификат дополнительно по отпечатку · $it") }
                checks[ServerCertificate.Check.PIN_ONLY]?.let { add("Проверим сертификат только по отпечатку · $it") }
                checks[ServerCertificate.Check.PUBLIC_KEYS]?.let { add("Проверим открытый ключ сервера по отпечатку · $it") }
                if (unverified > 0) add("Без проверки сертификата сервера · $unverified")
                if (dns > 0) add("Сохраним DNS из конфига · $dns")
                if (extras > 0) add("Вне рабочей схемы · $extras. Действуют правила и входы LerNET.")
                if (repeated > 0) add("Точных повторов · $repeated")
                if (result.skipped.isNotEmpty()) add("Пропустим строк · ${result.skipped.size}")
            }.joinToString("\n")
            return ImportInspection(
                kind, detail, repeated, warning = unverified > 0 || extras > 0 || result.skipped.isNotEmpty(),
                remote = remote, cassettes = drafts.size, exits = exits, sourceDns = dns, unused = extras
            )
        }

        private inline fun safely(parse: () -> ImportResult): ImportResult = try {
            parse()
        } catch (_: IllegalArgumentException) {
            ImportResult.Failure(listOf(FieldError("input", "Не удалось разобрать данные. Проверьте формат.")))
        } catch (_: StackOverflowError) {
            ImportResult.Failure(listOf(FieldError("input", "Слишком много вложенных разделов JSON")))
        }
    }
}
