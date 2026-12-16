package app.lernet.desktop

import app.lernet.engine.text.ImportWords
import java.awt.Dialog
import java.awt.FileDialog
import java.awt.Frame
import java.awt.KeyboardFocusManager
import java.awt.Window
import java.io.File
import java.nio.file.Path
import java.time.LocalDate

/** A suggestion or a search mask is never a selection. Use only a single native result. */
internal class DesktopDocument private constructor(val title: String, val mode: Int, val initial: String? = null) {
    fun choose(owner: Window? = null, picker: (Window?, DesktopDocument) -> Array<File> = ::showPicker): Path? =
        picker(owner, this).singleOrNull()?.toPath()

    companion object {
        fun input(picture: Boolean) =
            DesktopDocument(if (picture) ImportWords.FROM_QR else "Выбрать конфигурацию", FileDialog.LOAD)

        fun program() = DesktopDocument("Выберите исполняемый файл программы", FileDialog.LOAD, "*.exe")

        fun archive(name: String?) = if (name == null) {
            DesktopDocument("Импорт архива LerNET", FileDialog.LOAD)
        } else {
            DesktopDocument("Экспорт архива LerNET", FileDialog.SAVE, name)
        }

        fun report(name: String?) = if (name == null) {
            DesktopDocument("Открыть отчёт сети LerNET", FileDialog.LOAD, "*.json")
        } else {
            DesktopDocument("Сохранить локальный отчёт сети", FileDialog.SAVE, name)
        }

        fun scheme(save: Boolean) = if (save) {
            DesktopDocument("Выгрузить схему", FileDialog.SAVE, "LerNET-route.json")
        } else {
            DesktopDocument("Загрузить схему", FileDialog.LOAD)
        }

        fun journal(date: LocalDate = LocalDate.now()) =
            DesktopDocument("Сохранить журнал", FileDialog.SAVE, "LerNET-журнал-$date.txt")
    }
}

private fun showPicker(owner: Window?, request: DesktopDocument): Array<File> {
    val parent = owner ?: KeyboardFocusManager.getCurrentKeyboardFocusManager().activeWindow?.takeIf { it.isShowing }
    val dialog = when (parent) {
        is Dialog -> FileDialog(parent, request.title, request.mode)
        else -> FileDialog(parent as? Frame, request.title, request.mode)
    }
    return try {
        request.initial?.let { dialog.file = it }
        dialog.isVisible = true
        dialog.files
    } finally {
        dialog.dispose()
    }
}
