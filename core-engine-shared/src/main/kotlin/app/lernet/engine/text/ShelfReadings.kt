package app.lernet.engine.text

/** A completed end-to-end attempt supersedes the TCP handshake, even if TCP succeeded. */
enum class ShelfCheck {
    UNMEASURED,
    PENDING,
    SERVER_UP,
    SERVER_DOWN,
    PATH_UP,
    PATH_DOWN;

    companion object {
        fun of(checking: Boolean, server: Boolean?, path: Boolean?): ShelfCheck = when {
            checking -> PENDING
            path != null -> if (path) PATH_UP else PATH_DOWN
            server != null -> if (server) SERVER_UP else SERVER_DOWN
            else -> UNMEASURED
        }
    }
}

/** One projection feeds the shelf, its folders and their inspection windows on both platforms. */
@ConsistentCopyVisibility
data class ShelfReadings private constructor(
    val total: Int,
    val pending: Int,
    val servers: Int,
    val serverReplies: Int,
    val paths: Int,
    val pathReplies: Int,
) {
    val answered get() = serverReplies + pathReplies
    val checked get() = servers + paths
    val summary: String? get() = if (checked + pending == 0) {
        null
    } else {
        ConfigListWords.summary(checked, total, answered, pending > 0)
    }

    val folder: String? get() = when {
        pending > 0 -> ConfigListWords.folderChecking(pending, total)
        checked == 0 -> null
        checked == total -> ConfigListWords.folderAnswer(answered, checked)
        else -> "С ответом $answered из $checked проверенных"
    }

    val compact: String? get() = when {
        pending > 0 -> "В очереди и в работе · $pending"
        checked == 0 -> null
        else -> "Ответы $answered/$checked"
    }

    val detail get() = buildList {
        if (paths > 0) add("Полный путь · $pathReplies/$paths")
        if (servers > 0) add("Сервер · $serverReplies/$servers")
        if (pending > 0) add("Проверяем · $pending")
        val missing = total - checked - pending
        if (missing > 0) add("Без замера · $missing")
    }.joinToString("\n")

    companion object {
        fun <T> of(items: Iterable<T>, check: (T) -> ShelfCheck): ShelfReadings {
            val counts = IntArray(ShelfCheck.entries.size)
            for (item in items) counts[check(item).ordinal]++
            fun n(kind: ShelfCheck) = counts[kind.ordinal]
            val direct = n(ShelfCheck.SERVER_UP)
            val path = n(ShelfCheck.PATH_UP)
            return ShelfReadings(
                counts.sum(), n(ShelfCheck.PENDING),
                direct + n(ShelfCheck.SERVER_DOWN), direct, path + n(ShelfCheck.PATH_DOWN), path
            )
        }
    }
}
