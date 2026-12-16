package app.lernet.ui.controls

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.lernet.engine.site.SiteAddress
import app.lernet.engine.site.SiteCheck
import app.lernet.engine.site.SiteCheckPhase
import app.lernet.engine.site.SiteCheckSession
import app.lernet.engine.site.SiteCheckState
import app.lernet.engine.site.SiteCheckUnavailable
import app.lernet.engine.site.SiteObservation
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun SiteCheckKey(onOpen: () -> Unit, modifier: Modifier = Modifier) {
    InstrumentAuxKey(onOpen, modifier.heightIn(min = 45.dp).testTag("site_check_open")) {
        SiteSocketPicture(Modifier.size(21.dp))
        Text("Проверка сайта", Modifier.padding(start = 6.dp))
    }
}

/** This screen belongs to its caller's navigation and cancels its own work when that screen leaves. */
@Composable
fun SiteCheckWorkspace(
    firstObservation: SiteObservation?,
    recent: List<SiteObservation>,
    source: SiteCheckSource,
    navigation: SiteCheckNavigation,
    modifier: Modifier = Modifier,
    reserveDrop: SiteReserveDrop? = null,
    retainedCheck: SiteCheck? = null,
) {
    val scope = rememberCoroutineScope()
    val check = retainedCheck ?: remember(firstObservation?.id) { SiteCheck(scope, firstObservation) }
    DisposableEffect(check) { onDispose(check::stop) }
    val state = check.state.collectAsState().value
    BindSiteSession(check, source)
    if (reserveDrop != null) BindReserveDrop(check, state, reserveDrop)

    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val scroll = rememberScrollState()
    val reduced = LocalInstrumentMotionReduced.current
    fun finishEntry() {
        keyboard?.hide()
        focus.clearFocus(force = true)
    }
    val dialogs = remember(check) { SiteDialogs() }
    val commands = SiteCommands(check, state, source, navigation, dialogs, ::finishEntry) {
        scope.launch {
            if (reduced) scroll.scrollTo(0) else scroll.animateScrollTo(0)
        }
    }
    SiteCheckLayout(commands, recent, reserveDrop, scroll, modifier)
    SiteCheckDialogs(commands)
}

@Composable
private fun BindSiteSession(check: SiteCheck, source: SiteCheckSource) {
    val contextReader by rememberUpdatedState(source.readContext)
    val sessionReader by rememberUpdatedState(source.readSession)
    LaunchedEffect(check, source.sourceVersion) {
        var first = true
        while (isActive) {
            val current = contextReader()
            if (first || current != check.state.value.session?.context) {
                if (current != check.state.value.session?.context) check.useSession(null)
                val next = if (current == null) null else withContext(Dispatchers.IO) { sessionReader() }
                // A slow read may finish after a switch. Never flash the obsolete sockets on screen.
                val ready = next?.takeIf { it.context == current && it.context == contextReader() }
                check.useSession(ready)
                first = false
                if (current != null && ready == null) delay(750)
            }
            delay(250)
        }
    }
}

@Composable
private fun BindReserveDrop(check: SiteCheck, state: SiteCheckState, reserveDrop: SiteReserveDrop) {
    DisposableEffect(reserveDrop) { onDispose(reserveDrop::clear) }
    SideEffect {
        val canMount = state.canMount()
        reserveDrop.bind(if (!canMount) emptySet() else state.session?.reserves.orEmpty().mapTo(mutableSetOf()) { it.id }) { id ->
            if (state == check.state.value) state.session?.reserves?.firstOrNull { it.id == id }?.let(check::chooseReserve)
        }
    }
}

private fun SiteCheckState.canMount() = address != null && !pastMeasurement && measured?.phase != SiteCheckPhase.RUNNING

private class SiteDialogs {
    var reservesFor by mutableStateOf<SiteCheckSession?>(null)
    var openRecent by mutableStateOf<List<SiteObservation>?>(null)
}

/** A click belongs to the displayed state. Recheck the live connection before using a socket. */
private class SiteCommands(
    val check: SiteCheck,
    val state: SiteCheckState,
    private val source: SiteCheckSource,
    val navigation: SiteCheckNavigation,
    val dialogs: SiteDialogs,
    val finishEntry: () -> Unit,
    private val scrollHome: () -> Unit,
) {
    fun leave(open: () -> Unit) {
        finishEntry()
        check.stop()
        open()
    }

    fun useEntry(observation: SiteObservation) {
        finishEntry()
        check.chooseObservation(observation)
        scrollHome()
    }

    fun applyAddress() {
        if (check.applyAddress()) finishEntry()
    }

    fun measure() {
        if (state.measured?.phase == SiteCheckPhase.RUNNING) {
            check.stop()
        } else if (!state.enteringAddress) {
            finishEntry()
            if (state == check.state.value && state.session?.context != source.readContext()) {
                check.useSession(null)
            } else {
                check.start(state)
            }
        }
    }

    fun reserveStillCurrent(proposed: SiteCheckSession): Boolean {
        val latest = check.state.value
        val sameSession = latest.session === proposed && proposed.context == source.readContext()
        return sameSession && latest.address == state.address && latest.canMount()
    }
}

private fun SiteCheckState.showMeasure() = measured != null ||
    address != null && session != null && when (restriction) {
        SiteCheckUnavailable.DIRECT, SiteCheckUnavailable.BLOCK, SiteCheckUnavailable.LOCAL_NAME,
        SiteCheckUnavailable.ADDRESS_WITHOUT_DOMAIN -> false
        else -> true
    }

@Composable
private fun SiteCheckLayout(
    commands: SiteCommands,
    recent: List<SiteObservation>,
    reserveDrop: SiteReserveDrop?,
    scroll: ScrollState,
    modifier: Modifier,
) {
    val state = commands.state
    val showMeasure = state.showMeasure()
    val entries = remember(recent) {
        recent.sortedByDescending { it.startedAtMs }.distinctBy { it.address.host }.take(5)
    }
    BoxWithConstraints(modifier.fillMaxSize().instrumentDesk().imePadding(), contentAlignment = Alignment.TopCenter) {
        val scale = LocalDensity.current.fontScale.coerceAtLeast(1f)
        val pinMeasure = maxHeight < 645.dp * scale
        val roomForFacts = maxHeight >= 535.dp * scale
        val shortField = maxWidth < 350.dp * scale
        Column(Modifier.widthIn(max = 1024.dp).fillMaxWidth().fillMaxHeight()) {
            Column(
                Modifier.weight(1f).fillMaxWidth().verticalScroll(scroll).padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                SiteHeading(state) { commands.leave(commands.navigation.onBack) }
                SiteAddressEntry(commands, shortField, entries)
                SiteDashboard(commands, reserveDrop, entries.isNotEmpty(), pinMeasure, roomForFacts)
                SiteHistory(commands, recent, entries)
            }
            if (pinMeasure && showMeasure && (state.session != null || !state.pastMeasurement)) {
                Column(Modifier.fillMaxWidth().instrumentPlate().padding(10.dp)) {
                    SiteMeasureKey(state, commands::measure, commands.check::useCurrentExits)
                }
            }
        }
    }
}

@Composable
private fun SiteHeading(state: SiteCheckState, back: () -> Unit) {
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        InstrumentIconKey(back, Modifier.size(46.dp).testTag("site_check_back")) {
            KeyIcon(KeyGlyph.Next, Modifier.rotate(180f), description = "Назад")
        }
        Column(Modifier.weight(1f)) {
            Text("Проверка сайта", style = MaterialTheme.typography.headlineSmall, color = LightGuide.ink)
            Text(
                state.session?.context?.network?.label ?: "Сведения о сети недоступны",
                style = MaterialTheme.typography.labelSmall, color = LightGuide.muted, maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun SiteAddressEntry(commands: SiteCommands, shortField: Boolean, entries: List<SiteObservation>) {
    val state = commands.state
    val chooseRecent = state.address != null && !state.enteringAddress && entries.isNotEmpty()
    val addressLabel: (@Composable () -> Unit)? = if (shortField) {
        null
    } else {
        (
            {
                Text("Адрес", style = MaterialTheme.typography.labelSmall, color = LightGuide.muted)
            }
            )
    }
    InstrumentField(
        state.draft,
        commands.check::edit,
        Modifier.fillMaxWidth().testTag("site_check_address").semantics {
            contentDescription = "Адрес сайта"
        },
        input = FieldInput(
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.Uri,
                imeAction = ImeAction.Done,
                autoCorrectEnabled = false
            ),
            keyboardActions = KeyboardActions(onDone = { commands.applyAddress() }),
            singleLine = true,
        ),
        content = FieldContent(
            placeholder = { Text("Домен или ссылка") },
            leadingIcon = addressLabel,
            trailingIcon = {
                InstrumentIconKey({
                    if (chooseRecent) {
                        commands.finishEntry()
                        commands.dialogs.openRecent = entries.toList()
                    } else {
                        commands.applyAddress()
                    }
                }, Modifier.size(44.dp).testTag("site_check_apply"), enabled = state.draft.isNotBlank()) {
                    KeyIcon(
                        KeyGlyph.Next, Modifier.rotate(if (chooseRecent) 90f else 0f),
                        description = if (chooseRecent) "Выбрать недавний адрес" else "Использовать адрес"
                    )
                }
            },
        ),
        feedback = FieldFeedback(
            isError = state.invalid,
            supportingText = if (state.invalid) {
                (
                    { Text("Например, example.org или https://example.org без логина и пароля.") }
                    )
            } else {
                null
            },
        ),
        well = FieldWell(height = 50.dp),
    )
}

@Composable
private fun SiteDashboard(
    commands: SiteCommands,
    reserveDrop: SiteReserveDrop?,
    hasRecent: Boolean,
    pinMeasure: Boolean,
    roomForFacts: Boolean,
) {
    val state = commands.state
    val scale = LocalDensity.current.fontScale.coerceAtLeast(1f)
    var stage by remember(state.observation?.id) { mutableStateOf(SiteEvidenceStage.RESPONSE) }
    var showEvidence by remember(state.observation?.id) { mutableStateOf(false) }
    val openRules = commands.navigation.onOpenRules?.let { open ->
        {
            showEvidence = false
            commands.leave(open)
        }
    }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val placement = state.evidencePlacement(maxWidth >= 730.dp * scale, roomForFacts)
        val showEvidenceRail = placement != EvidencePlacement.HIDDEN && state.observation != null
        val body: @Composable () -> Unit = {
            SiteMeasurements(commands, hasRecent, reserveDrop, pinMeasure, stage, showEvidenceRail) { chosen ->
                commands.finishEntry()
                stage = chosen
                if (placement == EvidencePlacement.DIALOG) showEvidence = true
            }
        }
        val evidence: @Composable () -> Unit = {
            if (state.observation == null) {
                InstrumentPlate { SitePolicyReading(state, openRules) }
            } else {
                SiteEvidenceDetails(state, stage, openRules, showTitle = placement != EvidencePlacement.DIALOG)
            }
        }
        if (placement == EvidencePlacement.SECOND_COLUMN) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(Modifier.weight(1f)) { body() }
                Box(Modifier.weight(.54f)) { evidence() }
            }
        } else {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                body()
                if (placement == EvidencePlacement.INLINE) evidence()
            }
        }
        if (placement == EvidencePlacement.DIALOG && showEvidence) {
            InstrumentDialog(
                onDismissRequest = { showEvidence = false },
                title = { Text(stage.label) }, scroll = rememberScrollState(), text = {
                    Column { evidence() }
                },
                confirmButton = { InstrumentCommand({ showEvidence = false }) { Text("Закрыть") } }
            )
        }
    }
}

private enum class EvidencePlacement { HIDDEN, SECOND_COLUMN, INLINE, DIALOG }

private fun SiteCheckState.evidencePlacement(wide: Boolean, roomForFacts: Boolean): EvidencePlacement {
    // Hide the old observation while editing, even if a different address has not been confirmed.
    val observed = address != null && !enteringAddress && observation != null
    val policyOnly = address?.httpsUrl != null && session != null && observation == null
    return when {
        !observed && !policyOnly -> EvidencePlacement.HIDDEN
        wide -> EvidencePlacement.SECOND_COLUMN
        policyOnly || (!showMeasure() && roomForFacts) -> EvidencePlacement.INLINE
        else -> EvidencePlacement.DIALOG
    }
}

@Composable
private fun SiteMeasurements(
    commands: SiteCommands,
    hasRecent: Boolean,
    reserveDrop: SiteReserveDrop?,
    pinMeasure: Boolean,
    stage: SiteEvidenceStage,
    showEvidenceRail: Boolean,
    select: (SiteEvidenceStage) -> Unit,
) {
    val state = commands.state
    InstrumentPlate(fasteners = true) {
        SiteStatusDisplay(state, hasRecent)
        if (showEvidenceRail) SiteEvidenceRail(state.observation, stage, select)
        if (state.showMeasure()) {
            SiteCheckHardware(state, {
                commands.finishEntry()
                commands.dialogs.reservesFor = state.session
            }, reserveDrop)
            if (!pinMeasure) SiteMeasureKey(state, commands::measure, commands.check::useCurrentExits)
        }
    }
}

@Composable
private fun SiteHistory(commands: SiteCommands, recent: List<SiteObservation>, entries: List<SiteObservation>) {
    val state = commands.state
    val history = remember(recent, state.address) {
        recent.filter { it.address == state.address }.sortedByDescending { it.startedAtMs }.distinctBy { it.id }
    }
    val draftAddress = remember(state.draft) { SiteAddress.parse(state.draft) }
    val matchingRecord = remember(recent, draftAddress) {
        recent.filter { it.address == draftAddress }.maxByOrNull { it.startedAtMs ?: Long.MIN_VALUE }
    }
    val record = state.observation
    state.address?.let { host ->
        SiteAddressHistory(host, history, record, state.measured?.phase == SiteCheckPhase.RUNNING) {
            commands.useEntry(it)
        }
    }
    val suggestions = when {
        state.draft.isBlank() -> entries
        matchingRecord != null && state.observation == null && state.measured == null && history.size < 2 ->
            listOf(matchingRecord)
        else -> emptyList()
    }
    if (suggestions.isNotEmpty()) {
        SiteRecentList(
            suggestions, commands::useEntry,
            commands.navigation.onOpenJournal?.let { open -> { commands.leave(open) } }
        )
    }
}

@Composable
private fun SiteCheckDialogs(commands: SiteCommands) {
    val dialogs = commands.dialogs
    val state = commands.state
    dialogs.reservesFor?.let { proposed ->
        val changed = state.session !== proposed || state.address == null || state.pastMeasurement
        SiteReservePicker(
            proposed.reserves, state.reserve, changed,
            onDismiss = { dialogs.reservesFor = null }, onChoose = { chosen ->
                if (commands.reserveStillCurrent(proposed)) {
                    commands.check.chooseReserve(chosen)
                    dialogs.reservesFor = null
                }
            }
        )
    }
    dialogs.openRecent?.let { snapshot ->
        InstrumentDialog(
            onDismissRequest = { dialogs.openRecent = null }, title = { Text("Недавние соединения") },
            scroll = rememberScrollState(), text = {
                SiteRecentRows(snapshot) {
                    commands.useEntry(it)
                    dialogs.openRecent = null
                }
            }, confirmButton = { InstrumentCommand({ dialogs.openRecent = null }) { Text("Закрыть") } },
            dismissButton = commands.navigation.onOpenJournal?.let { open ->
                {
                    InstrumentAuxKey({
                        dialogs.openRecent = null
                        commands.check.stop()
                        open()
                    }) { Text("Журнал") }
                }
            }
        )
    }
}

@Composable
private fun SiteRecentList(entries: List<SiteObservation>, choose: (SiteObservation) -> Unit, onOpenJournal: (() -> Unit)?) {
    InstrumentPlate {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Недавние соединения", Modifier.weight(1f), style = MaterialTheme.typography.titleSmall, color = LightGuide.ink)
            if (onOpenJournal != null) InstrumentAuxKey(onOpenJournal, Modifier.heightIn(min = 44.dp)) { Text("Журнал") }
        }
        SiteRecentRows(entries, choose = choose)
    }
}

@Composable
private fun SiteRecentRows(entries: List<SiteObservation>, modifier: Modifier = Modifier, choose: (SiteObservation) -> Unit) {
    Column(modifier) {
        entries.forEach { entry ->
            InstrumentJackRow(
                entry.address.host, siteObservedResponse(entry), "", { choose(entry) },
                Modifier.heightIn(min = 48.dp).testTag("site_recent_${entry.id}")
            )
        }
    }
}
