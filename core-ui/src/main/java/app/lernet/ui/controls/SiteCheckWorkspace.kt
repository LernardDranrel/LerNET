package app.lernet.ui.controls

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
import androidx.compose.ui.geometry.Rect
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
import app.lernet.engine.site.SiteCheckUnavailable
import app.lernet.engine.site.SiteContext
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
    readContext: () -> SiteContext?,
    readSession: suspend () -> SiteCheckSession?,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    sourceVersion: Any? = null,
    onOpenJournal: (() -> Unit)? = null,
    onOpenRules: (() -> Unit)? = null,
    reserveDrop: SiteReserveDrop? = null,
    retainedCheck: SiteCheck? = null,
) {
    val scope = rememberCoroutineScope()
    val check = retainedCheck ?: remember(firstObservation?.id) { SiteCheck(scope, firstObservation) }
    DisposableEffect(check) { onDispose(check::stop) }
    val state = check.state.collectAsState().value
    if (reserveDrop != null) {
        DisposableEffect(reserveDrop) { onDispose(reserveDrop::clear) }
        SideEffect {
            val canMount = state.address != null && !state.pastMeasurement && state.measured?.phase != SiteCheckPhase.RUNNING
            reserveDrop.bind(if (!canMount) emptySet() else state.session?.reserves.orEmpty().mapTo(mutableSetOf()) { it.id }) { id ->
                if (state == check.state.value) state.session?.reserves?.firstOrNull { it.id == id }?.let(check::chooseReserve)
            }
        }
    }
    val contextReader by rememberUpdatedState(readContext)
    val sessionReader by rememberUpdatedState(readSession)
    LaunchedEffect(check, sourceVersion) {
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
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val scroll = rememberScrollState()
    val reduced = LocalInstrumentMotionReduced.current
    fun finishEntry() {
        keyboard?.hide()
        focus.clearFocus(force = true)
    }
    fun useEntry(observation: SiteObservation) {
        finishEntry()
        check.chooseObservation(observation)
        scope.launch {
            if (reduced) scroll.scrollTo(0) else scroll.animateScrollTo(0)
        }
    }
    fun applyAddress(): Boolean {
        if (!check.applyAddress()) return false
        finishEntry()
        return true
    }
    var stage by remember(state.observation?.id) { mutableStateOf(SiteEvidenceStage.RESPONSE) }
    var showEvidence by remember(state.observation?.id) { mutableStateOf(false) }
    var reservesFor by remember(check) { mutableStateOf<SiteCheckSession?>(null) }
    var openRecent by remember(check) { mutableStateOf<List<SiteObservation>?>(null) }
    val entries = remember(recent) {
        recent.sortedByDescending { it.startedAtMs }.distinctBy { it.address.host }.take(5)
    }
    val history = remember(recent, state.address) {
        recent.filter { it.address == state.address }.sortedByDescending { it.startedAtMs }.distinctBy { it.id }
    }
    val measure = {
        if (state.measured?.phase == SiteCheckPhase.RUNNING) {
            check.stop()
        } else if (!state.enteringAddress) {
            finishEntry()
            if (state == check.state.value && state.session?.context != contextReader()) {
                check.useSession(null)
            } else {
                check.start(state)
            }
        }
    }
    val draftAddress = remember(state.draft) { SiteAddress.parse(state.draft) }
    // Never leave an old rule or a previous exit next to a different address mid-edit.
    val showEvidenceRail = state.address != null && !state.enteringAddress && state.observation != null
    val policyOnly = state.address?.httpsUrl != null && state.session != null && state.observation == null
    val openRules = onOpenRules?.let { open ->
        {
            finishEntry()
            showEvidence = false
            check.stop()
            open()
        }
    }
    val matchingRecord = remember(recent, draftAddress) {
        recent.filter { it.address == draftAddress }.maxByOrNull { it.startedAtMs ?: Long.MIN_VALUE }
    }
    val showMeasure = state.measured != null ||
        state.address != null &&
        state.session != null &&
        when (state.restriction) {
            SiteCheckUnavailable.DIRECT, SiteCheckUnavailable.BLOCK, SiteCheckUnavailable.LOCAL_NAME,
            SiteCheckUnavailable.ADDRESS_WITHOUT_DOMAIN -> false
            else -> true
        }

    BoxWithConstraints(modifier.fillMaxSize().instrumentDesk().imePadding(), contentAlignment = Alignment.TopCenter) {
        val scale = LocalDensity.current.fontScale.coerceAtLeast(1f)
        val pinMeasure = maxHeight < 645.dp * scale
        val roomForFacts = maxHeight >= 535.dp * scale
        val shortField = maxWidth < 350.dp * scale
        val chooseRecent = state.address != null && !state.enteringAddress && entries.isNotEmpty()
        Column(Modifier.widthIn(max = 1024.dp).fillMaxWidth().fillMaxHeight()) {
            Column(
                Modifier.weight(1f).fillMaxWidth().verticalScroll(scroll).padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    InstrumentIconKey({
                        finishEntry()
                        check.stop()
                        onBack()
                    }, Modifier.size(46.dp).testTag("site_check_back")) {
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
                    state.draft, check::edit,
                    Modifier.fillMaxWidth().testTag("site_check_address").semantics {
                        contentDescription = "Адрес сайта"
                    },
                    leadingIcon = addressLabel, placeholder = { Text("Домен или ссылка") },
                    wellHeight = 50.dp, singleLine = true, isError = state.invalid,
                    supportingText = if (state.invalid) {
                        (
                            { Text("Например, example.org или https://example.org без логина и пароля.") }
                            )
                    } else {
                        null
                    },
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Uri,
                        imeAction = ImeAction.Done,
                        autoCorrectEnabled = false
                    ),
                    keyboardActions = KeyboardActions(onDone = { applyAddress() }),
                    trailingIcon = {
                        InstrumentIconKey({
                            if (chooseRecent) {
                                finishEntry()
                                openRecent = entries.toList()
                            } else {
                                applyAddress()
                            }
                        }, Modifier.size(44.dp).testTag("site_check_apply"), enabled = state.draft.isNotBlank()) {
                            KeyIcon(
                                KeyGlyph.Next, Modifier.rotate(if (chooseRecent) 90f else 0f),
                                description = if (chooseRecent) "Выбрать недавний адрес" else "Использовать адрес"
                            )
                        }
                    }
                )

                BoxWithConstraints(Modifier.fillMaxWidth()) {
                    val wide = maxWidth >= 730.dp * scale
                    val inlineFacts = !wide && !showMeasure && roomForFacts && showEvidenceRail
                    val body: @Composable () -> Unit = {
                        InstrumentPlate(fasteners = true) {
                            SiteStatusDisplay(state, entries.isNotEmpty())
                            if (showEvidenceRail) {
                                SiteEvidenceRail(state.observation, stage) { chosen ->
                                    finishEntry()
                                    stage = chosen
                                    if (!wide && !inlineFacts) showEvidence = true
                                }
                            }
                            if (showMeasure) {
                                SiteCheckHardware(state, {
                                    finishEntry()
                                    reservesFor = state.session
                                }, reserveDrop)
                                if (!pinMeasure) SiteMeasureKey(state, measure, check::useCurrentExits)
                            }
                        }
                    }
                    val evidence: @Composable () -> Unit = {
                        if (policyOnly) {
                            InstrumentPlate { SitePolicyReading(state, openRules) }
                        } else {
                            SiteEvidenceDetails(state, stage, openRules, showTitle = wide || inlineFacts)
                        }
                    }
                    if (wide && (showEvidenceRail || policyOnly)) {
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Box(Modifier.weight(1f)) { body() }
                            Box(Modifier.weight(.54f)) { evidence() }
                        }
                    } else {
                        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            body()
                            if (inlineFacts || policyOnly) evidence()
                        }
                    }
                    if (!wide && !inlineFacts && showEvidence && showEvidenceRail) {
                        InstrumentDialog(
                            onDismissRequest = { showEvidence = false },
                            title = { Text(stage.label) }, scroll = rememberScrollState(), text = {
                                Column { evidence() }
                            },
                            confirmButton = { InstrumentCommand({ showEvidence = false }) { Text("Закрыть") } }
                        )
                    }
                }
                val record = state.observation
                state.address?.let { host ->
                    SiteAddressHistory(host, history, record, state.measured?.phase == SiteCheckPhase.RUNNING) {
                        useEntry(it)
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
                        suggestions, ::useEntry,
                        onOpenJournal?.let { open ->
                            {
                                finishEntry()
                                check.stop()
                                open()
                            }
                        }
                    )
                }
            }
            if (pinMeasure && showMeasure && (state.session != null || !state.pastMeasurement)) {
                Column(Modifier.fillMaxWidth().instrumentPlate().padding(10.dp)) { SiteMeasureKey(state, measure, check::useCurrentExits) }
            }
        }
    }
    reservesFor?.let { proposed ->
        val changed = state.session !== proposed || state.address == null || state.pastMeasurement
        SiteReservePicker(
            proposed.reserves, state.reserve, changed,
            onDismiss = { reservesFor = null }, onChoose = { chosen ->
                val latest = check.state.value
                if (latest.session === proposed &&
                    proposed.context == contextReader() &&
                    latest.address == state.address &&
                    !latest.pastMeasurement &&
                    latest.measured?.phase != SiteCheckPhase.RUNNING
                ) {
                    check.chooseReserve(chosen)
                    reservesFor = null
                }
            }
        )
    }
    openRecent?.let { snapshot ->
        InstrumentDialog(
            onDismissRequest = { openRecent = null }, title = { Text("Недавние соединения") },
            scroll = rememberScrollState(), text = {
                SiteRecentRows(snapshot) {
                    useEntry(it)
                    openRecent = null
                }
            }, confirmButton = { InstrumentCommand({ openRecent = null }) { Text("Закрыть") } },
            dismissButton = onOpenJournal?.let { open ->
                {
                    InstrumentAuxKey({
                        openRecent = null
                        check.stop()
                        open()
                    }) { Text("Журнал") }
                }
            }
        )
    }
}

/** Supplies the desktop library with the current B socket, independent of the VPN's live cassette. */
class SiteReserveDrop {
    var bounds by mutableStateOf<Rect?>(null)
        internal set
    var highlighted by mutableStateOf(false)
    private var allowed by mutableStateOf(emptySet<String>())
    private var mount: (String) -> Unit = {}

    fun accepts(id: String) = id in allowed

    fun drop(id: String) {
        if (accepts(id)) mount(id)
    }

    internal fun bind(ids: Set<String>, mount: (String) -> Unit) {
        allowed = ids
        if (ids.isEmpty()) highlighted = false
        this.mount = mount
    }

    internal fun clear() {
        bounds = null
        highlighted = false
        allowed = emptySet()
        mount = {}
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
