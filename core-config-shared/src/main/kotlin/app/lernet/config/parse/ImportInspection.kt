package app.lernet.config.parse

import app.lernet.config.transfer.TransferCodec
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** A local intake summary. No remote call, raw URL, link, key, or profile contents in the result. */
data class ImportInspection(
    val kind: String,
    val detail: String,
    val repeated: Int = 0,
    val warning: Boolean = false,
    val remote: Boolean = false,
    val archive: Boolean = false,
) {
    companion object {
        fun read(raw: String, guess: ImportGuess? = null): ImportInspection? {
            val text = raw.trim()
            if (text.isEmpty()) return null
            if (ImportHint.isHttpUrl(text)) {
                val url = text.toHttpUrlOrNull() ?: return ImportInspection("Проверьте ссылку",
                    "Укажите адрес сервера после https:// или http://", warning = true)
                val safe = url.isHttps
                return ImportInspection("Источник · " + url.host,
                    (if (!safe) "HTTP без шифрования. " else "") +
                        "Загрузка начнётся после нажатия кнопки. Путь и параметры ссылки на табло скрыты.",
                    warning = !safe, remote = true)
            }
            if (text.startsWith('{') && text.contains("lernet-transfer") && TransferCodec.isTransfer(text)) {
                val bundle = runCatching { TransferCodec.decode(text) }.getOrNull()
                return if (bundle == null) ImportInspection("Архив LerNET", "Не удалось проверить содержимое архива.",
                    archive = true, warning = true)
                else ImportInspection("Архив LerNET", "Папок · " + bundle.groups.size + "    Кассет · " +
                    bundle.profiles.size + "    Правил · " + bundle.rules.size, archive = true)
            }
            val hint = guess ?: ImportHint.detect(text)
            val links = text.lineSequence().map { it.trim() }.filter(ShareLinkParser::isShareLink).toList()
            if (links.isNotEmpty()) {
                val types = links.mapNotNull(ShareLinkParser::scheme).distinct().joinToString(" · ") { it.uppercase() }
                val repeated = links.size - links.distinct().size
                return ImportInspection("Ссылок · " + links.size, types +
                    if (repeated > 0) "\nТочных повторов · " + repeated else "\nСодержимое будет проверено перед сохранением.",
                    repeated)
            }
            return when {
                hint.mode == GuessedMode.JSON_PASTE -> ImportInspection("Конфиг JSON", "Можно проверить и сохранить локально.")
                hint.document -> ImportInspection("Документ подписки", "Разбор списка на устройстве.")
                else -> ImportInspection("Формат не определён", "Проверьте текст или выберите формат вручную.", warning = true)
            }
        }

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
