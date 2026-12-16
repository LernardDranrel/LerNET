package app.lernet.ui.controls

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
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
import androidx.compose.ui.text.style.TextOverflow
import app.lernet.config.model.DisplayNames
import app.lernet.routing.ConnectionNetworkSelector
import app.lernet.routing.RoutePlatform
import app.lernet.routing.TransportNetwork
import app.lernet.routing.policy.RouteTestSeries

@Composable
internal fun ProbeFields(session: ProbeSession, source: PcbProbeSource, draft: RouteTestSeries.Draft, ownerError: String?) {
    val form = session.form
    val editing = session.canEdit
    var options by remember { mutableStateOf(false) }
    Text(
        "До 32 адресов, по одному в строке. Можно указать порт и уже известный IP. Расчёт без запросов к сайтам и DNS.",
        style = MaterialTheme.typography.bodySmall
    )
    if (source.catalog?.vpn != null) {
        Text(
            "Обычный VPN · учитываются правила DNS, локальные адреса и исключения.",
            style = MaterialTheme.typography.bodySmall, color = LightGuide.muted
        )
    }
    ProbeDestination(form.destination, draft, editing) { session.form = session.form.copy(destination = it) }
    InstrumentAuxKey({ options = !options }, Modifier.fillMaxWidth().testTag("pcb-probe-options"), enabled = editing) {
        Text(
            if (options) "Свернуть свойства" else form.description.ifBlank { "Свойства пакета" } + " ▾",
            maxLines = 2, overflow = TextOverflow.Ellipsis
        )
    }
    if (source.exceptions.isNotEmpty()) {
        ProbeOwnerChoices(
            source.exceptions, form.owner, "Исключения VPN", "Выбрать из исключений VPN · " + source.exceptions.size,
            "pcb-probe-exceptions", editing,
        ) { session.form = session.form.copy(owner = it) }
    }
    if (!options && ownerError != null) {
        Text(
            ownerError, style = MaterialTheme.typography.bodySmall,
            color = LightGuide.problem
        )
    }
    if (options) {
        Text("Транспорт", style = MaterialTheme.typography.labelLarge)
        InstrumentTabs(
            listOf("") + TransportNetwork.values,
            form.transport,
            { it.uppercase().ifEmpty { "Не задан" } },
            { session.form = session.form.copy(transport = it) },
            options = TabOptions(tag = { "pcb-probe-transport-" + it }, enabled = { editing }),
            layout = TabLayout(overflow = TabOverflow.WRAP),
        )
        if (source.platform != null) {
            ProbeOwner(form.owner, source.platform, source.knownOwners, editing, ownerError) {
                session.form = session.form.copy(owner = it)
            }
        }
        ProbeCountry(form.country, editing) { session.form = session.form.copy(country = it) }
        if (source.networks.isNotEmpty()) {
            ProbeNetwork(form.selector, source.networks, editing) { session.form = session.form.copy(selector = it) }
        }
    }
}

@Composable
private fun ProbeDestination(destination: String, draft: RouteTestSeries.Draft, editing: Boolean, change: (String) -> Unit) {
    InstrumentField(
        destination,
        change,
        Modifier.fillMaxWidth().testTag("pcb-probe-destination"),
        input = FieldInput(enabled = editing, maxLines = 5, minLines = 2),
        content = FieldContent(
            label = { Text("Домен или IP назначения") },
            placeholder = { Text("example.org:443 = 192.0.2.1\n[2001:db8::1]:80") },
        ),
        feedback = FieldFeedback(
            isError = draft.error != null,
            validationMessage = draft.error,
            supportingText = {
                Text(
                    draft.error ?: if (destination.isBlank()) {
                        "Можно проверить только свойства пакета"
                    } else {
                        "Адресов в тесте · " + draft.rows.size
                    }
                )
            },
        ),
    )
}

@Composable
private fun ProbeOwner(
    owner: String,
    platform: RoutePlatform,
    knownOwners: List<String>,
    editing: Boolean,
    ownerError: String?,
    change: (String) -> Unit,
) {
    val label = if (platform == RoutePlatform.ANDROID) "Пакет приложения" else "Имя или путь программы"
    InstrumentField(
        owner,
        change,
        Modifier.fillMaxWidth().testTag("pcb-probe-owner"),
        input = FieldInput(enabled = editing, singleLine = true),
        content = FieldContent(
            label = { Text(label) },
            placeholder = { Text(if (platform == RoutePlatform.ANDROID) "app.example" else "example.exe") },
        ),
        feedback = FieldFeedback(
            isError = ownerError != null,
            validationMessage = ownerError,
        ),
    )
    if (ownerError != null) {
        Text(
            ownerError, style = MaterialTheme.typography.bodySmall,
            color = LightGuide.problem
        )
    }
    if (knownOwners.isNotEmpty()) {
        val owners = remember(knownOwners) { knownOwners.distinct() }
        ProbeOwnerChoices(owners, owner, label, "Выбрать из правил", "pcb-probe-owners", editing, change)
    }
}

@Composable
private fun ProbeOwnerChoices(
    owners: List<String>,
    owner: String,
    label: String,
    action: String,
    tag: String,
    editing: Boolean,
    change: (String) -> Unit,
) {
    var open by remember(owners) { mutableStateOf(false) }
    InstrumentAuxKey({ open = true }, Modifier.fillMaxWidth().testTag(tag), enabled = editing) { Text(action) }
    if (open) {
        ChoiceSheet(
            label, owners.mapIndexed { i, value -> i.toString() to value }, { open = false },
            chosen = owners.indexOf(owner).takeIf { it >= 0 }?.toString()
        ) { key ->
            key.toIntOrNull()?.let { owners.getOrNull(it) }?.let(change)
            open = false
        }
    }
}

@Composable
private fun ProbeCountry(country: String, editing: Boolean, change: (String) -> Unit) {
    var countryOpen by remember { mutableStateOf(false) }
    InstrumentAuxKey({ countryOpen = true }, Modifier.fillMaxWidth().testTag("pcb-probe-country"), enabled = editing) {
        val destinationCountry = if (country.isBlank()) {
            "не указана"
        } else {
            countryChoices.firstOrNull { it.first == country }?.second ?: country
        }
        Text("Страна назначения · " + destinationCountry)
    }
    if (countryOpen) {
        ChoiceSheet(
            "Страна назначения", listOf("" to "Не указана") + countryChoices,
            { countryOpen = false }, chosen = country
        ) {
            change(it)
            countryOpen = false
        }
    }
}

@Composable
private fun ProbeNetwork(
    selector: ConnectionNetworkSelector?,
    networks: List<ConnectionNetworkSelector>,
    editing: Boolean,
    change: (ConnectionNetworkSelector?) -> Unit,
) {
    var networkOpen by remember { mutableStateOf(false) }
    val networkChanged = selector != null && selector !in networks
    val networkOptions = remember(networks) {
        val titles = DisplayNames.distinct(networks.map(ConnectionNetworkSelector::caption))
        listOf("" to "Не указана") + titles.mapIndexed { index, caption -> index.toString() to caption }
    }
    val selection = selector?.let { networks.indexOf(it) }?.takeIf { it >= 0 }
    val name = selection?.let { networkOptions[it + 1].second }
    InstrumentAuxKey({ networkOpen = true }, Modifier.fillMaxWidth().testTag("pcb-probe-network"), enabled = editing) {
        Text(
            when {
                networkChanged -> "Вне схемы · " + selector.caption()
                name != null -> name
                else -> "Исходная сеть · не указана"
            }
        )
    }
    if (networkOpen) {
        ChoiceSheet(
            "Исходная сеть", networkOptions, { networkOpen = false },
            chosen = if (networkChanged) null else selection?.toString().orEmpty()
        ) { key ->
            change(key.toIntOrNull()?.let { networks.getOrNull(it) })
            networkOpen = false
        }
    }
}
