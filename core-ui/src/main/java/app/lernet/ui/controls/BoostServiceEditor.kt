package app.lernet.ui.controls

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.lernet.config.model.BoostInputProblem
import app.lernet.config.model.BoostService
import app.lernet.config.model.FolderBoost

@Composable
internal fun DiscardFolderDraft(title: String, description: String, stay: () -> Unit, discard: () -> Unit) {
    val decision = rememberDialogDecision(title to description)
    val cancel = decision.once(stay)
    key(decision) {
        InstrumentDialog(cancel, title = { Text(title) }, scroll = rememberScrollState(), text = {
            Text(description)
        }, confirmButton = {
            InstrumentAuxKey(decision.once(discard), Modifier.testTag("folder_discard")) {
                Text("Не сохранять", color = LightGuide.problem)
            }
        }, dismissButton = {
            InstrumentKey(cancel, Modifier.testTag("folder_stay")) { Text("Остаться") }
        })
    }
}

@Composable
private fun ChangedServiceDraft(removed: Boolean, name: String, domains: String, url: String, close: () -> Unit) {
    InstrumentDialog(
        close, title = { Text(if (removed) "Сервис удалён" else "Сервис изменился") },
        scroll = rememberScrollState(),
        text = {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    "Папка обновилась. Сохранить этот черновик уже нельзя. " +
                        "Можно скопировать нужные поля и вернуться к списку.",
                    Modifier.testTag("boost_service_changed")
                )
                InstrumentField(
                    domains, {}, Modifier.fillMaxWidth().testTag("boost-service-domains"),
                    readOnly = true, label = { Text("Домены и их поддомены") }
                )
                if (name.isNotEmpty()) {
                    InstrumentField(
                        name, {}, Modifier.fillMaxWidth().testTag("boost-service-name"),
                        readOnly = true, label = { Text("Название") }
                    )
                }
                if (url.isNotEmpty()) {
                    InstrumentField(
                        url, {}, Modifier.fillMaxWidth().testTag("boost-service-url"),
                        readOnly = true, label = { Text("HTTPS-адрес проверки") }
                    )
                }
            }
        },
        confirmButton = {
            InstrumentKey(close, Modifier.testTag("boost_service_cancel")) { Text("К списку") }
        }
    )
}

@Composable
internal fun BoostServiceDialog(
    service: BoostService,
    settings: FolderBoost,
    changed: Boolean,
    onBack: () -> Unit,
    onSave: (BoostService) -> Unit,
    onRemove: () -> Unit,
) {
    val existing = settings.services.any { it.id == service.id }
    val original = service.domains.joinToString("\n")
    // Keep an implicit address tied to the first domain while the list changes.
    val custom = service.probeUrl.takeUnless { it == "https://${service.domains.firstOrNull()}/" }.orEmpty()
    var name by remember(service) { mutableStateOf(service.name) }
    var domains by remember(service) { mutableStateOf(original) }
    var address by remember(service) { mutableStateOf(custom) }
    var removing by remember(service, settings) { mutableStateOf(false) }
    var leaving by remember(service) { mutableStateOf(false) }
    fun close() {
        if (name != service.name || domains != original || address != custom) leaving = true else onBack()
    }
    if (leaving) {
        DiscardFolderDraft(
            "Закрыть сервис?", "Не перенесём изменения этого сервиса в настройки папки.",
            { leaving = false }, onBack
        )
        return
    }
    if (changed) {
        ChangedServiceDraft(!existing, name, domains, address, ::close)
        return
    }
    if (removing) {
        val decision = rememberDialogDecision(service to settings)
        val cancel = decision.once { removing = false }
        val turnsOff = settings.enabled && !settings.withoutService(service.id).enabled
        key(decision) {
            InstrumentDialog(cancel, title = { Text("Удалить сервис?") }, scroll = rememberScrollState(), text = {
                Text(
                    "«${service.name}» исчезнет из списка после сохранения папки. " + when {
                        turnsOff ->
                            "Это последний заданный сервис. Выключим Boost, чтобы не начинать " +
                                "автоматические проверки других доменов."
                        settings.enabled && settings.discoversDomains -> "Автоопределение доменов останется включено."
                        else -> "Остальные настройки сохранятся."
                    }
                )
            }, confirmButton = {
                InstrumentAuxKey({ if (removing && decision.close()) onRemove() }, Modifier.testTag("boost_service_remove_confirm")) {
                    Text(if (turnsOff) "Удалить и выключить" else "Удалить", color = LightGuide.problem)
                }
            }, dismissButton = {
                InstrumentKey(cancel, Modifier.testTag("boost_service_remove_cancel")) { Text("Отмена") }
            })
        }
        return
    }
    val review = remember(service.id, name, domains, address, settings.services) {
        BoostService.review(service.id, name, domains, address, settings.services)
    }
    val problem = review.problem
    val nameError = problem?.takeIf { it == BoostInputProblem.NAME }?.hint
    val urlError = when (problem) {
        BoostInputProblem.ADDRESS, BoostInputProblem.FOREIGN, BoostInputProblem.ADDRESS_SIZE -> problem.hint
        else -> null
    }
    val domainError = problem?.takeIf { nameError == null && urlError == null && domains.isNotEmpty() }?.hint
    val first = review.hosts.firstOrNull()
    val addressHint = first?.let { "https://$it/" }
    InstrumentDialog(
        ::close, title = { Text(if (existing) "Сервис Boost" else "Новый сервис") },
        scroll = rememberScrollState(),
        text = {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                InstrumentField(
                    domains, { domains = it }, Modifier.fillMaxWidth().testTag("boost-service-domains"),
                    minLines = 2, maxLines = 6, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                    label = { Text("Домены и их поддомены") }, placeholder = { Text("video.example") },
                    supportingText = {
                        Text(
                            domainError ?: "По одному в строке или через запятую. До 24 доменов.",
                            style = MaterialTheme.typography.bodySmall
                        )
                    }, isError = domainError != null, validationMessage = domainError
                )
                review.pastedHost?.let { host ->
                    InstrumentAuxKey({ domains = host }, Modifier.fillMaxWidth().testTag("boost_extract_host")) {
                        Text("Взять только домен · $host")
                    }
                }
                InstrumentField(
                    name, { name = it }, Modifier.fillMaxWidth().testTag("boost-service-name"),
                    singleLine = true, label = { Text("Название") },
                    placeholder = { Text(first ?: "По первому домену") },
                    supportingText = nameError?.let { { Text(it, style = MaterialTheme.typography.bodySmall) } },
                    isError = nameError != null, validationMessage = nameError
                )
                InstrumentField(
                    address, { address = it }, Modifier.fillMaxWidth().testTag("boost-service-url"),
                    singleLine = true, label = { Text("HTTPS-адрес проверки") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                    placeholder = { Text(addressHint ?: "https://video.example/") },
                    supportingText = {
                        Text(
                            urlError ?: if (address.isEmpty()) {
                                "По умолчанию проверим первый домен."
                            } else {
                                "Проверим только этот адрес через выходы папки."
                            },
                            style = MaterialTheme.typography.bodySmall
                        )
                    }, isError = urlError != null, validationMessage = urlError
                )
                if (address.isNotEmpty()) {
                    InstrumentAuxKey(
                        { address = "" },
                        Modifier.fillMaxWidth().testTag("boost_default_url")
                    ) { Text("Вернуть адрес по умолчанию") }
                }
                if (existing) {
                    InstrumentAuxKey(
                        { removing = true },
                        Modifier.fillMaxWidth().testTag("boost_service_remove")
                    ) { Text("Удалить из папки", color = LightGuide.problem) }
                }
            }
        }, confirmButton = {
            InstrumentCommand(
                { if (!leaving && !removing) review.service?.let(onSave) }, Modifier.testTag("boost_service_done"),
                enabled = review.service != null
            ) { Text("Готово") }
        }, dismissButton = { InstrumentAuxKey(::close, Modifier.testTag("boost_service_cancel")) { Text("Отмена") } }
    )
}
