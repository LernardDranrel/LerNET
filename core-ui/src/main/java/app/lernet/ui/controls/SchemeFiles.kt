package app.lernet.ui.controls

import app.lernet.config.transfer.InvalidScheme
import app.lernet.config.transfer.RouteScheme

class SchemeFiles(val open: () -> Unit, val save: (RouteScheme) -> Unit, val busy: Boolean = false)

fun Throwable.schemeFileError(writing: Boolean): String = when {
    this is InvalidScheme -> issue.label
    writing -> "Не удалось записать схему. Проверьте место и доступ к файлу."
    else -> "Не удалось прочитать схему. Проверьте файл и доступ к нему."
}
