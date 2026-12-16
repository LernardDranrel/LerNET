package app.lernet.ui.controls

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import app.lernet.config.transfer.ArchiveReview

private data class RestoreOptions(val links: Boolean = false, val replace: Boolean = false)

/** The document has been read locally. Nothing is written and no subscription is fetched until acceptance. */
@Composable
fun ArchiveReviewDialog(
    review: ArchiveReview,
    allowReplacement: Boolean = false,
    dismiss: () -> Unit,
    accept: (restoreSubscriptions: Boolean, replace: Boolean) -> Unit,
) = key(review, allowReplacement) {
    val consent = rememberDialogOptions(RestoreOptions())
    val options = consent.options
    val (restore, replace) = options
    val subscriptions = review.availableSubscriptions + if (replace) review.alreadyLinked else 0
    val back = {
        if (replace) {
            consent.update(options, RestoreOptions())
        } else if (consent.options === options && consent.close()) {
            dismiss()
        }
    }
    val position = key(review, replace) { rememberScrollState() }
    InstrumentDialog(
        scroll = position, viewport = Modifier.testTag("archive_scroll"),
        onDismissRequest = back,
        title = {
            Text(
                when {
                    replace -> "Заменить библиотеку?"
                    review.workspace -> "Рабочая область"
                    else -> "Архив LerNET"
                }
            )
        },
        text = {
            key(review, replace) {
                Column(
                    Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Column(
                        Modifier.fillMaxWidth().instrumentGlass().padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            "Кассет · ${review.profiles}    Папок · ${review.folders}",
                            style = MaterialTheme.typography.titleMedium
                        )
                        Text("Правил · ${review.rules}" + if (review.templates > 0) "    Схем · ${review.templates}" else "")
                    }
                    when {
                        review.empty -> Text("Архив пуст. В нём нет кассет или папок.")
                        replace -> Text(
                            "Заменим все кассеты, папки, схемы и черновики. Вернуть их можно только из своего архива.",
                            color = MaterialTheme.colorScheme.error
                        )
                        review.hasLibrary -> Text("Добавим копии. Текущий источник останется выбранным.")
                        review.hasFolderSelection -> Text("Установим папку, выбранную в архиве. Подключение запускаете вы.")
                        review.profiles > 0 -> Text("Добавим кассеты в библиотеку. Подключение запускаете вы.")
                        else -> Text("Добавим пустые папки и их правила.")
                    }
                    if (!replace && review.matchingExits > 0) {
                        Text(
                            "Совпадений с выходами · ${review.matchingExits}\nПравила и DNS могут различаться."
                        )
                    }
                    if (review.repeatedExits > 0) Text("Повторов в архиве · ${review.repeatedExits}\nСохраним настройки каждой кассеты.")
                    if (review.workspace || allowReplacement) {
                        Text("Схему нужно применить отдельно.")
                    }
                    if (review.boosted > 0) {
                        Text("Сохраним настройки Boost. Включите его в нужной папке.")
                    }
                    if (!replace && review.alreadyLinked > 0) {
                        Text("Уже подключённых подписок · ${review.alreadyLinked}. Их копии останутся локальными.")
                    }
                    if (subscriptions > 0) {
                        PrintedDivider()
                        InstrumentToggleRow(
                            restore, { consent.update(options, options.copy(links = it)) },
                            Modifier.fillMaxWidth().testTag("archive-subscriptions")
                        ) {
                            Text("Подключить подписки · $subscriptions", Modifier.weight(1f))
                        }
                        Text(
                            if (restore) {
                                "Сохраним ссылки и включим обновления по расписанию."
                            } else {
                                "Сохраним кассеты без ссылок и автообновления."
                            }
                        )
                        if (review.unencrypted > 0) {
                            Text(
                                "В архиве есть ссылки HTTP без шифрования.",
                                color = MaterialTheme.colorScheme.error
                            )
                        }
                    }
                    if (allowReplacement && !replace && !review.empty) {
                        PrintedDivider()
                        InstrumentAuxKey(
                            { consent.update(options, RestoreOptions(replace = true)) },
                            Modifier.fillMaxWidth().testTag("archive-replace")
                        ) {
                            Text("Заменить всё…")
                        }
                    }
                }
            }
        },
        confirmButton = {
            key(options) {
                InstrumentCommand(
                    onClick = {
                        if (!review.empty && (!replace || allowReplacement) && consent.accept(options)) accept(restore, replace)
                    },
                    enabled = !review.empty,
                    modifier = Modifier.testTag(if (replace) "archive-replace-confirm" else "archive-accept")
                ) {
                    Text(
                        when {
                            replace -> "Заменить"
                            review.hasLibrary -> "Добавить копии"
                            else -> "Добавить"
                        }
                    )
                }
            }
        },
        dismissButton = {
            key(replace) {
                InstrumentAuxKey(back, Modifier.testTag("archive-back")) { Text(if (replace) "Назад" else "Отмена") }
            }
        },
    )
}
