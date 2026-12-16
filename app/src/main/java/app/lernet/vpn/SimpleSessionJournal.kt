package app.lernet.vpn

import android.content.Context
import app.lernet.config.model.DnsPolicy
import app.lernet.engine.RunMode
import app.lernet.engine.SessionCommit
import app.lernet.engine.SessionPersistence
import app.lernet.engine.SessionPublication
import app.lernet.engine.SimpleSessionConfig
import app.lernet.engine.boost.BoostPause
import app.lernet.engine.boost.BoostPlan
import app.lernet.engine.compile.EngineDefaults
import app.lernet.engine.compile.XhttpMode
import app.lernet.engine.policy.HealthEndpoint
import app.lernet.vpn.expert.ExpertServiceRestorer
import app.lernet.vpn.expert.ExpertVpnSession
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.Closeable
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
internal data class StoredSimpleSession(
    val generation: String,
    val profileId: String,
    val outboundId: String,
    val compiledJson: String,
    val mode: RunMode,
    val logLevel: String,
    val tunMtu: Int,
    /** Written by builds before the XHTTP channel setting; read and ignored. */
    val xmuxConcurrency: String = "",
    val directDnsServer: String,
    val proxyTag: String?,
    val dnsPolicy: DnsPolicy,
    val xmuxChannels: Int = XhttpMode.DEFAULT_CHANNELS,
    // A restored session can fail over and compile the next config with these defaults:
    // without them the bypassed apps and the TLS settings were lost after a reboot.
    val tlsRecordFragment: Boolean = false,
    val realityKeyShare: String = "",
    val bypassApps: List<String> = emptyList(),
    val boost: BoostPlan? = null,
    val boostPause: BoostPause? = null,
    val healthUrl: String = HealthEndpoint.DEFAULT,
    val sourceDigest: String? = null,
    val routingDigest: String? = null,
) {
    override fun toString() = "StoredSimpleSession(…)"

    fun config() = SimpleSessionConfig(
        profileId, outboundId, compiledJson, mode, logLevel,
        EngineDefaults(
            tunMtu = tunMtu, xmuxChannels = xmuxChannels, directDnsServer = directDnsServer,
            tlsRecordFragment = tlsRecordFragment, realityKeyShare = realityKeyShare, bypassApps = bypassApps,
        ),
        proxyTag, dnsPolicy, boost, boostPause, healthUrl, sourceDigest, routingDigest,
    )
}

/** A single atomic journal in noBackupFilesDir. Never exported or logged. */
internal class SimpleSessionJournal(private val path: Path) {
    @Synchronized fun hasReceipt(): Boolean = !Files.notExists(path)

    @Synchronized fun read(): StoredSimpleSession? = if (Files.exists(path)) {
        Json.decodeFromString<StoredSimpleSession?>(String(Files.readAllBytes(path), Charsets.UTF_8))
    } else {
        null
    }

    private val scratch = path.resolveSibling("${path.fileName}.tmp")
    private val prefix = "${path.fileName}.pending-"
    private val owns = Regex(Regex.escape(prefix) + "[0-9a-f]{8}-(?:[0-9a-f]{4}-){3}[0-9a-f]{12}")

    @Volatile private var generation = Any()

    /** Called once on cold start by the process-wide store before the first staged write. */
    fun discardInterruptedCopies() {
        if (!Files.isDirectory(path.parent)) return
        try {
            Files.newDirectoryStream(path.parent) { owns.matches(it.fileName.toString()) }.use { entries ->
                entries.forEach(::discard)
            }
        } catch (_: IOException) {
            // A directory listing failure must not prevent Stop from clearing the actual receipt.
        }
    }

    private fun discard(file: Path) {
        try {
            if (Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) Files.deleteIfExists(file)
        } catch (_: IOException) {
            // Cold startup will check an interrupted write again. It can never become a valid receipt.
        }
    }

    @Synchronized fun write(config: SimpleSessionConfig?, publication: SessionPublication = SessionPublication.Always): Boolean =
        prepare(config).use { it.publish(publication) }

    /** Each concurrent candidate gets a distinct file. No controller or journal lock is held during fsync. */
    fun prepare(config: SimpleSessionConfig?): Pending {
        val token = generation
        val record = config?.takeIf { it.mode == RunMode.FULL_VPN }?.let {
            StoredSimpleSession(
                UUID.randomUUID().toString(), it.profileId, it.outboundId, it.compiledJson,
                it.mode, it.logLevel, it.defaults.tunMtu, directDnsServer = it.defaults.directDnsServer,
                proxyTag = it.proxyTag, dnsPolicy = it.dnsPolicy, xmuxChannels = it.defaults.xmuxChannels,
                tlsRecordFragment = it.defaults.tlsRecordFragment, realityKeyShare = it.defaults.realityKeyShare,
                bypassApps = it.defaults.bypassApps, boost = it.boost, boostPause = it.boostPause, healthUrl = it.healthUrl,
                sourceDigest = it.sourceDigest, routingDigest = it.routingDigest,
            )
        }
        if (record == null) return Pending(token, null)
        Files.createDirectories(path.parent)
        val file = path.resolveSibling(prefix + record.generation)
        // Only discard files that this write actually created. A failed CREATE_NEW owns nothing.
        val channel = FileChannel.open(file, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)
        var ready = false
        try {
            channel.use { writeSynced(it, record) }
            ready = true
        } finally {
            if (!ready) discard(file)
        }
        return Pending(token, file)
    }

    private fun writeSynced(channel: FileChannel, record: StoredSimpleSession) {
        val bytes = ByteBuffer.wrap(Json.encodeToString(record).toByteArray(Charsets.UTF_8))
        while (bytes.hasRemaining()) channel.write(bytes)
        channel.force(true)
    }

    internal inner class Pending(private val token: Any, private val file: Path?) : Closeable {
        private var closed = false

        fun publish(publication: SessionPublication = SessionPublication.Always): Boolean = synchronized(this@SimpleSessionJournal) {
            if (closed || token !== generation) return@synchronized false
            closed = true
            publication.publish {
                if (file == null) {
                    // Revocation does not require room for another file.
                    check(!Files.isDirectory(path)) { "Session record is a directory" }
                    generation = Any()
                    Files.deleteIfExists(path)
                    discard(scratch)
                } else {
                    Files.move(file, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
                    generation = Any()
                }
            }
        }

        override fun close() {
            synchronized(this@SimpleSessionJournal) { closed = true }
            file?.let(::discard)
        }
    }
}

@Singleton
class SimpleSessionStore @Inject constructor(@ApplicationContext context: Context) {
    private val journal by lazy {
        SimpleSessionJournal(context.noBackupFilesDir.resolve("simple-session.json").toPath()).apply {
            discardInterruptedCopies()
        }
    }
    private var clearedInProcess = false
    internal fun hasReceipt() = synchronized(journal) { !clearedInProcess && journal.hasReceipt() }

    internal fun read() = synchronized(journal) {
        if (clearedInProcess) null else journal.read()
    }
    private fun guarded(config: SimpleSessionConfig?, publication: SessionPublication) = SessionPublication { replace ->
        publication.publish {
            check(config == null || !ExpertVpnSession.isOwned) { "Expert owns the VPN session" }
            // A failed Stop must still revoke in-process recovery. A superseded write must not.
            if (config?.mode != RunMode.FULL_VPN) clearedInProcess = true
            replace()
            if (config?.mode == RunMode.FULL_VPN) clearedInProcess = false
        }
    }

    fun write(config: SimpleSessionConfig?, publication: SessionPublication = SessionPublication.Always): Boolean = synchronized(journal) {
        check(config == null || !ExpertVpnSession.isOwned) { "Expert owns the VPN session" }
        journal.write(config, guarded(config, publication))
    }

    internal val persistence = object : SessionPersistence {
        override suspend fun write(config: SimpleSessionConfig?, publication: SessionPublication): Boolean =
            withContext(Dispatchers.IO) { this@SimpleSessionStore.write(config, publication) }

        override suspend fun prepare(config: SimpleSessionConfig, ready: suspend (SessionCommit) -> Unit) {
            var pending: SimpleSessionJournal.Pending? = null
            try {
                val staged = withContext(Dispatchers.IO) {
                    check(!ExpertVpnSession.isOwned) { "Expert owns the VPN session" }
                    journal.prepare(config).also { pending = it }
                }
                ready { publication ->
                    withContext(Dispatchers.IO) { staged.publish(guarded(config, publication)) }
                }
            } finally {
                withContext(NonCancellable + Dispatchers.IO) { pending?.close() }
            }
        }
    }

    internal fun clearForExpert() = synchronized(journal) {
        if (ExpertVpnSession.isOwned && ExpertServiceRestorer.shouldRestore()) {
            clearedInProcess = true
            journal.write(null)
        }
    }
}
