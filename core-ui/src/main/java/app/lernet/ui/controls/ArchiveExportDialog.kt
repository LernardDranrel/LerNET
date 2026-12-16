package app.lernet.ui.controls

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.lernet.config.transfer.ArchiveContents
import app.lernet.config.transfer.ArchiveOptions

@Composable
fun ArchiveExportDialog(contents: ArchiveContents, dismiss: () -> Unit, choose: (ArchiveOptions) -> Unit) =
    ArchiveExportSheet(contents, false, dismiss, choose)

/** The Expert menu always exports every template. Subscription addresses are an independent choice. */
@Composable
fun WorkspaceExportDialog(contents: ArchiveContents, dismiss: () -> Unit, choose: (ArchiveOptions) -> Unit) =
    ArchiveExportSheet(contents, true, dismiss, choose)

@Composable
private fun ArchiveExportSheet(
    contents: ArchiveContents,
    workspace: Boolean,
    dismiss: () -> Unit,
    choose: (ArchiveOptions) -> Unit
) = key(contents, workspace) {
    val consent = rememberDialogOptions(ArchiveOptions(contents.wholeLibrary, contents.wholeLibrary && contents.subscriptions > 0))
    val options = consent.options
    val (templates, subscriptions) = options
    val cancel = { if (consent.close()) dismiss() }
    InstrumentDialog(
        onDismissRequest = cancel,
        title = {
            if (contents.wholeLibrary) {
                Text(
                    if (workspace) "Архив · Рабочая область" else "Архив · Вся библиотека",
                    Modifier.testTag("archive_export_scope")
                )
            } else {
                Text("Сохранить архив?")
            }
        },
        scroll = rememberScrollState(), text = {
            Column(
                Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                contents.folder?.let {
                    Text("Только папка «$it»", Modifier.testTag("archive_export_scope"), style = MaterialTheme.typography.titleMedium)
                }
                val inventory = if (contents.wholeLibrary) "Папок\u00A0·\u00A0${contents.folders}  /  " else ""
                Text(
                    "${inventory}Кассет\u00A0·\u00A0${contents.profiles}  /  Правил\u00A0·\u00A0${contents.rules}",
                    color = LightGuide.muted
                )
                if (workspace) {
                    if (contents.templates == null) {
                        Text(
                            "Не удалось прочитать шаблоны. Закрой окно и открой рабочую область ещё раз.",
                            Modifier.testTag("archive_export_unavailable"), color = LightGuide.warning
                        )
                    } else {
                        Text("Все шаблоны и черновики · ${contents.templates}", Modifier.testTag("archive_export_workspace"))
                    }
                }
                val keys = if (workspace) "секреты конфигов" else "ключи доступа"
                val secrets = if (subscriptions) "$keys и ссылки подписок" else keys
                Text(
                    "Файл не зашифрован. В нём могут быть $secrets. Делись им только с теми, кому доверяешь.",
                    color = LightGuide.warning
                )
                if (contents.wholeLibrary && !workspace) {
                    InstrumentCheckLine(
                        "Шаблоны и черновики Эксперта" + (contents.templates?.let { "\u00A0·\u00A0$it" } ?: ""),
                        templates, modifier = Modifier.testTag("archive_export_templates")
                    ) {
                        val current = consent.options
                        consent.update(current, current.copy(templates = it))
                    }
                    if (templates && contents.templates == null) {
                        Text(
                            "Шаблоны пока недоступны. Сними отметку, чтобы сохранить только библиотеку.",
                            Modifier.testTag("archive_export_unavailable"), color = LightGuide.warning
                        )
                    }
                }
                if (contents.subscriptions > 0) {
                    InstrumentCheckLine(
                        "Ссылки для обновления подписок\u00A0·\u00A0${contents.subscriptions}",
                        subscriptions, modifier = Modifier.testTag("archive_export_subscriptions")
                    ) {
                        val current = consent.options
                        consent.update(current, current.copy(subscriptions = it))
                    }
                    if (!subscriptions) {
                        Text(
                            if (contents.profiles == 0) {
                                "Папки сохранятся без ссылок на обновление."
                            } else {
                                "Кассеты останутся в файле как локальные копии с ключами доступа."
                            },
                            Modifier.testTag("archive_export_detached"), color = LightGuide.muted
                        )
                    }
                }
                if (!templates && contents.folders == 0 && contents.profiles == 0) {
                    Text("В библиотеке пока нет папок и кассет.", color = LightGuide.muted)
                }
            }
        },
        confirmButton = {
            key(options) {
                InstrumentCommand(
                    {
                        if (contents.allows(options) && consent.accept(options)) choose(options)
                    },
                    Modifier.testTag(if (workspace) "expert_export_accept" else "archive_export_choose"),
                    enabled = contents.allows(options)
                ) { Text("Выбрать файл", textAlign = TextAlign.Center) }
            }
        },
        dismissButton = {
            InstrumentAuxKey(cancel, Modifier.testTag(if (workspace) "expert_export_cancel" else "archive_export_cancel")) {
                Text("Отмена")
            }
        },
    )
}
