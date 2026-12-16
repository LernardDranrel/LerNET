package app.lernet.desktop

import app.lernet.config.model.FolderConnection
import app.lernet.config.model.NormalizedOutbound
import app.lernet.config.parse.ImportedProfileDraft
import app.lernet.engine.compile.ConfigAssembler
import app.lernet.engine.compile.EngineDefaults
import app.lernet.engine.compile.RealityKeyShare
import app.lernet.engine.compile.XhttpMode
import app.lernet.engine.policy.HealthEndpoint
import app.lernet.routing.BoardShift
import java.io.IOException
import java.lang.Boolean.getBoolean
import java.nio.file.Files
import java.nio.file.Path
import java.util.UUID
import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable

@Serializable
data class StoredOutbound(
    val id: String,
    val tag: String,
    val type: String,
    val singBoxJson: String,
) {
    override fun toString(): String = "StoredOutbound(…)"

    fun model() = NormalizedOutbound(id, tag, type, singBoxJson)
}

@Serializable
data class StoredProfile(
    val id: String,
    val name: String,
    val source: String,
    val outbounds: List<StoredOutbound>,
    val selectedOutboundId: String,
    val dnsJson: String? = null,
    val dnsPolicy: String = "SYSTEM",
    val modeOverride: String? = null,
    val groupId: String? = null,
    val subscriptionUrl: String? = null,
    val canvasLayout: String? = null,
    val extensionsJson: String? = null,
) {
    override fun toString(): String = "StoredProfile(exits=${outbounds.size})"

    val selectedOutbound: NormalizedOutbound?
        get() = outbounds.firstOrNull { it.id == selectedOutboundId }?.model()

    companion object {
        fun fromDraft(draft: ImportedProfileDraft): StoredProfile {
            val ids = draft.outbounds.associate { it.id to UUID.randomUUID().toString() }
            require(ids.size == draft.outbounds.size && draft.selectedOutboundId in ids) { "Не удалось определить выход конфига" }
            return StoredProfile(
                id = UUID.randomUUID().toString(),
                name = draft.name,
                source = draft.source.name,
                outbounds = draft.outbounds.map { StoredOutbound(ids.getValue(it.id), it.tag, it.type, it.singBoxJson) },
                selectedOutboundId = ids.getValue(draft.selectedOutboundId),
                dnsJson = draft.dnsJson, extensionsJson = draft.extensionsJson,
                subscriptionUrl = draft.subscriptionUrl,
            )
        }
    }
}

@Serializable
data class StoredGroup(
    val id: String,
    val name: String,
    val autoSwap: Boolean = false,
    val canvasLayout: String? = null,
    /** Set when the folder is a live subscription. The remote list owns its configs. */
    val subscriptionUrl: String? = null,
    val connection: FolderConnection = FolderConnection(),
) {
    override fun toString(): String = "StoredGroup(…)"
}

@Serializable
data class StoredRule(
    val id: String,
    val profileId: String,
    val parentId: String? = null,
    val sortIndex: Int,
    val title: String = "",
    val enabled: Boolean = true,
    val action: String = "PROXY",
    val pipeName: String = "",
    val join: String = "AND",
    val domains: List<String> = emptyList(),
    val domainSuffixes: List<String> = emptyList(),
    val cidrs: List<String> = emptyList(),
    val countries: List<String> = emptyList(),
    val processes: List<String> = emptyList(),
    val apps: List<String> = emptyList(),
    val blocksJson: String = "",
)

@Serializable
data class RulePosition @JvmOverloads constructor(
    val x: Float,
    val y: Float,
    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val shift: BoardShift? = null,
)

@Serializable
data class StoredState(
    val profiles: List<StoredProfile> = emptyList(),
    val groups: List<StoredGroup> = emptyList(),
    val rules: List<StoredRule> = emptyList(),
    val selectedProfileId: String? = null,
    val mode: String = "FULL_VPN",
    val rulePositions: Map<String, RulePosition> = emptyMap(),
    val tunMtu: Int = 1500,
    /** Written by builds before the XHTTP channel setting; kept so old files load, not used. */
    val xmuxConcurrency: String = "",
    /** XHTTP connections per server when a config has no xmux of its own: 2, or 1 with «Один канал». */
    val xmuxChannels: Int = XhttpMode.DEFAULT_CHANNELS,
    val directDnsServer: String = "1.1.1.1",
    /** Same defaults as Android: fewer details about your connections in the journal, the same check address. */
    val logLevel: String = "warn",
    val healthUrl: String = ConfigAssembler.ANDROID_PROBE_URL,
    val defaultDnsPolicy: String = "TUNNEL",
    val journalMaxMb: Int = 100,
    /** VPN mode: Windows keeps traffic closed outside LerNET while the core restarts. */
    val crashGuard: Boolean = true,
    /** «Запускать при входе в систему»: start in the tray at sign-in and bring back a VPN left on. */
    val autostart: Boolean = true,
    /** VPN mode: Windows may not ask DNS or use IPv6 past the VPN adapter. */
    val strictRoute: Boolean = true,
    /** Own login/password for the local proxy; empty means a new random pair for every connection. */
    val proxyUsername: String = "",
    val proxyPassword: String = "",
    /** Opt-in: split the first TLS message into TLS records (core `record_fragment`). */
    val tlsRecordFragment: Boolean = false,
    /** Reality key exchange: "" (as the fingerprint), "hybrid" or "classical". */
    val realityKeyShare: String = "",
    /** Audit R3: programs (chrome.exe) that go past the VPN in VPN mode, chosen in «Программы через VPN». */
    val bypassApps: List<String> = emptyList(),
    val selectedFolderId: String? = null,
    val edgeAlert: Boolean = false,
    val interfaceScale: Int = 100,
    val reduceMotion: Boolean = false,
    val quickAttempts: Int = 5,
    val backoffCapSeconds: Int = 30,
) {
    override fun toString(): String = "StoredState(profiles=${profiles.size}, groups=${groups.size}, rules=${rules.size})"
}

/** One place that turns stored preferences into assembler defaults (VPN, Expert and probes alike). */
internal fun StoredState.withValidSource(): StoredState {
    val selected = selectedFolderId ?: return this
    if (groups.none { it.id == selected }) return copy(selectedFolderId = null)
    if (profiles.any { it.id == selectedProfileId && it.groupId == selected }) return this
    return copy(selectedProfileId = profiles.firstOrNull { it.groupId == selected }?.id)
}

fun StoredState.engineDefaults(strict: Boolean = strictRoute) = EngineDefaults(
    tunMtu = tunMtu, xmuxChannels = xmuxChannels.coerceIn(1, 2), directDnsServer = directDnsServer, strictRoute = strict,
    tlsRecordFragment = tlsRecordFragment,
    realityKeyShare = RealityKeyShare.fromStorage(realityKeyShare).storage,
    bypassApps = bypassApps,
)

class DesktopStore(private val directory: Path = defaultDirectory()) {
    private val files = DesktopLibraryFiles(directory)
    val recoveredFromBackup: Boolean get() = files.recovered

    var recoveredHealthUrl: Boolean = false
        private set

    internal fun inspect(approval: LibraryAccess.Previous? = null): LibraryAccess {
        val result = files.inspect(approval)
        return if (result is LibraryAccess.Open) LibraryAccess.Open(normalize(result.saved)) else result
    }

    /** Non-interactive clients explicitly request recovery. Desktop startup reviews the offer first. */
    fun load(): StoredState {
        val first = inspect()
        val result = if (first is LibraryAccess.Previous) inspect(first) else first
        return (result as? LibraryAccess.Open)?.saved ?: throw IOException("Library unavailable")
    }

    private fun normalize(state: StoredState): StoredState {
        val endpoint = HealthEndpoint.saved(state.healthUrl)
        recoveredHealthUrl = endpoint == null
        return state.copy(
            healthUrl = endpoint?.url ?: HealthEndpoint.DEFAULT,
            quickAttempts = state.quickAttempts.coerceIn(1, 20),
            backoffCapSeconds = state.backoffCapSeconds.coerceIn(5, 120),
            journalMaxMb = state.journalMaxMb.coerceIn(1, 500),
            interfaceScale = state.interfaceScale.coerceIn(85, 150),
        )
    }

    fun save(state: StoredState) = files.save(state)

    /** Recovery can inspect protection despite a directory it must not try to create. */
    internal val recoveryDirectory: Path get() = directory

    /** Reading the shelf must not create the data directory. SubscriptionBook creates it on first write. */
    internal val subscriptionFile: Path get() = directory.resolve("subscriptions.json")

    fun workDirectory(): Path = directory.also(Files::createDirectories)

    companion object {
        internal val cassettePreview: Boolean get() = getBoolean("lernet.preview") &&
            System.getProperty("lernet.preview.channel") == "cassette"
        internal val tapePreview: Boolean get() = getBoolean("lernet.preview") &&
            System.getProperty("lernet.preview.channel") == "tape"
        internal val studioPreview: Boolean get() = getBoolean("lernet.preview") &&
            System.getProperty("lernet.preview.channel") == "studio"

        internal val windowLabel: String get() = when {
            studioPreview -> "LerNET Студия"
            tapePreview -> "LerNET Лента"
            cassettePreview -> "LerNET Кассеты"
            getBoolean("lernet.preview") -> "LerNET Preview"
            else -> "LerNET"
        }

        internal fun initialState(): StoredState =
            if (cassettePreview || tapePreview || studioPreview) StoredState(mode = "PROXY", autostart = false) else StoredState()

        fun defaultDirectory(): Path = Path.of(
            System.getenv("APPDATA")?.takeIf { it.isNotBlank() }
                ?: Path.of(System.getProperty("user.home"), "AppData", "Roaming").toString(),
            when {
                studioPreview -> "LerNET Studio Preview"
                tapePreview -> "LerNET Tape Preview"
                cassettePreview -> "LerNET Cassette Preview"
                getBoolean("lernet.preview") -> "LerNET Preview"
                else -> "LerNET"
            },
        )
    }
}
