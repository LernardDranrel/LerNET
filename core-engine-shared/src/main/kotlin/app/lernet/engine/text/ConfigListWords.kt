package app.lernet.engine.text

/** The config list: the phone's drawer and the Windows left column (see [HomeWords]). */
object ConfigListWords {
    const val TITLE = "Конфиги"

    /** The folder tag when automatic switching is on (the phone showed an icon only). */
    const val AUTO = "АВТО"
    const val AUTO_DESCRIPTION = "Автосмена включена"

    fun configCount(n: Int): String {
        val word = when {
            n % 100 in 11..14 -> "конфигов"
            n % 10 == 1 -> "конфиг"
            n % 10 in 2..4 -> "конфига"
            else -> "конфигов"
        }
        return "$n $word"
    }

    fun folderAnswer(ok: Int, total: Int) = "С ответом $ok из $total"
    fun folderChecking(running: Int, total: Int) = "В работе $running из $total"

    /** Pending work is not a failure. The denominator always refers to the current selection. */
    fun summary(checked: Int, total: Int, ok: Int, checking: Boolean): String {
        val label = if (checking) "Проверяем · готово" else "Проверено"
        return "$label $checked из $total · с ответом $ok"
    }
}
