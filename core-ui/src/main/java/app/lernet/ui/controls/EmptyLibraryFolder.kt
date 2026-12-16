package app.lernet.ui.controls

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag

/** An expanded empty folder shows what can fill it, without selecting a broken source. */
@Composable
fun EmptyLibraryFolder(id: String, subscribed: Boolean, open: (() -> Unit)?) {
    val description = when {
        open == null -> "Для подключения нужна кассета. Пополните папку в библиотеке."
        subscribed -> "Список кассет приходит от провайдера. В подписке можно проверить источник и запустить обновление."
        else -> "Добавьте кассету по ссылке или из файла. Она появится в этой папке."
    }
    EmptySignalPanel(
        "Папка пуста",
        description,
        Modifier.testTag("library_empty_place_$id"),
        if (subscribed) "Открыть подписку" else "Добавить кассету",
        open,
        media = true,
    )
}
