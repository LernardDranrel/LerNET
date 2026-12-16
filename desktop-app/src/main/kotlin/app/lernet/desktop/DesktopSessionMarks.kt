package app.lernet.desktop

import app.lernet.config.policy.PolicyWorkspace
import app.lernet.config.policy.PolicyWorkspaceStore
import app.lernet.config.transfer.TransferCodec
import app.lernet.engine.compile.EngineDefaults
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.security.MessageDigest
import java.util.HexFormat
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
internal data class DesktopExpertAck(val templateId: String, val revision: Long, val digest: String) {
    companion object {
        fun forWorkspace(workspace: PolicyWorkspace, preferences: StoredState): DesktopExpertAck {
            val hash = MessageDigest.getInstance("SHA-256")
            // Bind the saved policy to its shared profile inventory and the inputs used by the Windows assembler.
            val defaults = preferences.engineDefaults(strict = EngineDefaults().strictRoute)
            listOf(Json.encodeToString(workspace.saved), Json.encodeToString(workspace.legacy), defaults.toString(), preferences.healthUrl)
                .forEach { input ->
                    hash.update(input.toByteArray(Charsets.UTF_8))
                    hash.update(0)
                }
            return DesktopExpertAck(workspace.selectedTemplateId, workspace.saved.revision, HexFormat.of().formatHex(hash.digest()))
        }
    }
}

/**
 * Local session receipts next to state.json:
 * - «session-open» lives while LerNET runs with the VPN switched on; finding it at start means LerNET itself
 *   crashed or was killed, and Windows removed the leak guard together with the process.
 * - «resume-vpn» contains a digest of a confirmed native launch. Only matching inputs may return at sign-in.
 * - «resume-expert» says the user left the Expert on; its own «Выключить» clears it. At sign-in it wins over
 *   «resume-vpn», the same order as Android after a reboot (BootRestoreDecision).
 */
class DesktopSessionMarks(private val directory: Path) {
    private val open get() = directory.resolve("session-open")
    private val resume get() = directory.resolve("resume-vpn")
    private val expert get() = directory.resolve("resume-expert")

    /** Read once at start, before this run writes its own mark. */
    val previousSessionCrashed: Boolean = emptyMarker(open)

    val resumeWanted: Boolean get() = resumeRecord() != null

    /** An old empty mark explains why autostart was requested, but cannot authorize a different library. */
    @Synchronized
    internal fun matchesLaunch(saved: StoredState, elevated: Boolean): Boolean {
        val record = resumeRecord()?.takeIf { it.isNotEmpty() } ?: return false
        val profile = saved.profiles.singleOrNull { it.id == saved.selectedProfileId } ?: return false
        val requested = profile.modeOverride ?: saved.mode
        val effective = DesktopRunMode.effective(requested, elevated)
        if (effective.name != requested) return false
        return runCatching { WindowsRouteApply.resumeDigest(saved, effective) == record }.getOrDefault(false)
    }

    private fun resumeRecord(): String? = runCatching {
        if (!eligible(resume) || Files.size(resume) > 64L) return null
        Files.readString(resume).takeIf { it.isEmpty() || it.matches(DIGEST) }
    }.getOrNull()

    /** Read once at start, before a new launch has a chance to write its receipt. */
    val expertResumeWanted: Boolean = expertRecord() != null

    private fun expertRecord(): DesktopExpertAck? = runCatching {
        if (!eligible(expert) || Files.size(expert) > 4_096L) return null
        Json.decodeFromString<DesktopExpertAck>(Files.readString(expert)).takeIf {
            it.templateId.isNotBlank() && it.revision >= 0 && it.digest.matches(DIGEST)
        }
    }.getOrNull()

    /**
     * A broken Expert receipt must not fall through to a different VPN. Check the disk copy
     * before asking for UAC, then recheck the reconciled workspace at native admission.
     */
    @Synchronized
    internal fun signIn(saved: StoredState, automatic: Boolean, permissionReady: Boolean = true): SignInResume {
        if (!automatic || !saved.autostart || !permissionReady) return SignInResume.NONE
        val request = SignInResume.decide(automatic, pending(expert), pending(resume), permissionReady)
        return when {
            request == SignInResume.EXPERT && !expertMatches(saved) -> SignInResume.REVIEW_EXPERT
            request == SignInResume.VPN && !matchesLaunch(saved, elevated = true) -> SignInResume.REVIEW_VPN
            else -> request
        }
    }

    private fun pending(path: Path): Boolean =
        !Files.notExists(path, NOFOLLOW_LINKS) && !Files.exists(veto(path), NOFOLLOW_LINKS)

    private fun expertMatches(saved: StoredState): Boolean = runCatching {
        if (!expertResumeWanted) return false
        val stored = PolicyWorkspaceStore(directory.resolve("network-workspace.json")).load() ?: return false
        stored.legacy == TransferCodec.decode(DesktopTransfer.export(saved)) && restoreCandidate(stored, saved) != null
    }.getOrDefault(false)

    private fun veto(path: Path) = path.resolveSibling("${path.fileName}.stopped")

    private fun eligible(path: Path) =
        Files.isRegularFile(path, NOFOLLOW_LINKS) && Files.notExists(veto(path), NOFOLLOW_LINKS)

    private fun emptyMarker(path: Path) = runCatching {
        Files.isRegularFile(path, NOFOLLOW_LINKS) && Files.size(path) == 0L
    }.getOrDefault(false)

    private fun touch(path: Path) = runCatching {
        if (Files.notExists(path, NOFOLLOW_LINKS)) Files.createFile(path)
        emptyMarker(path)
    }.getOrDefault(false)

    private fun remove(path: Path) = runCatching {
        Files.notExists(path, NOFOLLOW_LINKS) || (Files.isRegularFile(path, NOFOLLOW_LINKS) && Files.deleteIfExists(path))
    }.getOrDefault(false)

    /** Another process may hold the old receipt open without FILE_SHARE_DELETE. An independent
     * veto still wins on the next launch. Only publication of a new receipt may remove it. */
    private fun revoke(path: Path): Boolean {
        if (!remove(path)) return touch(veto(path))
        remove(veto(path))
        return true
    }

    private fun publish(path: Path, value: String): Boolean = runCatching {
        Files.createDirectories(directory)
        val pending = path.resolveSibling("${path.fileName}.tmp")
        if (!remove(pending)) return false
        Files.writeString(pending, value, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)
        try {
            Files.move(pending, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(pending, path, StandardCopyOption.REPLACE_EXISTING)
        }
        remove(veto(path))
    }.getOrDefault(false)

    /** The user approved a different version of the library, not automatic use of its credentials. */
    @Synchronized
    internal fun invalidateRestores() {
        check(revoke(resume)) { RESUME_ERROR }
        invalidateExpert()
    }

    /** A process exit between the native change and its acknowledgement must never replay the old template. */
    @Synchronized
    internal fun invalidateExpert() {
        check(revoke(expert)) { RESUME_ERROR }
    }

    /** Only a native-acknowledged policy can be automatically restarted at sign-in. */
    @Synchronized
    internal fun expertWanted(ack: DesktopExpertAck): Boolean =
        publish(expert, Json.encodeToString(ack))

    @Synchronized
    internal fun restoreCandidate(editor: PolicyWorkspace, preferences: StoredState): Pair<DesktopExpertAck, PolicyWorkspace>? {
        val ack = expertRecord() ?: return null
        val candidate = editor.restartCandidate(ack.templateId, ack.revision) ?: return null
        return (ack to candidate).takeIf { ack == DesktopExpertAck.forWorkspace(candidate, preferences) }
    }

    /** The user switched the Expert off: it does not come back at the next sign-in. */
    @Synchronized
    fun expertStopped(): Boolean = revoke(expert)

    @Synchronized
    internal fun vpnWanted(digest: String, systemTunnel: Boolean = true): Boolean {
        require(digest.matches(DIGEST))
        if (!revoke(expert) || !publish(resume, digest)) return false
        return if (systemTunnel) touch(open) else remove(open)
    }

    /** The user pressed «Отключить»: no crash notice and no reconnect at the next sign-in. */
    @Synchronized
    fun vpnStopped(): Boolean {
        val stopped = revoke(resume)
        remove(open)
        return stopped
    }

    /** Normal exit with the VPN still on: no crash notice, but the VPN comes back at the next start. */
    fun closedCleanly() {
        remove(open)
    }

    companion object {
        private val DIGEST = Regex("[a-f0-9]{64}")
        const val RESUME_ERROR = "Не удалось обновить запись автозапуска. Проверь доступ к папке настроек LerNET."
        const val RESUME_UNVERIFIED =
            "Автоподключение приостановлено. Не удалось подтвердить прежние настройки. Проверь кассету и подключись вручную."
        const val EXPERT_UNVERIFIED =
            "Не удалось подтвердить прежнюю схему. Проверь шаблон и включи его вручную."
        const val EXPERT_START_FAILED =
            "При входе в Windows не удалось запустить схему. Открой «Эксперт», чтобы увидеть причину и повторить запуск."
        const val RESUME_STOP_ERROR = "Не удалось отменить автоподключение. При следующем входе Windows может включить его снова. " +
            "Проверь доступ к папке настроек LerNET."
        const val CRASH_NOTICE =
            "Прошлый сеанс LerNET завершился аварийно, когда VPN был включён. После такого сбоя Windows снимает " +
                "защиту от утечек, поэтому трафик мог идти мимо VPN."
    }
}

/** One presentation for the settings page and the sign-in notice. */
enum class ResumeIssue(val message: String, val expert: Boolean = false) {
    UNVERIFIED(DesktopSessionMarks.RESUME_UNVERIFIED),
    SCHEME(DesktopSessionMarks.EXPERT_UNVERIFIED, true),
    START_FAILED(DesktopSessionMarks.EXPERT_START_FAILED, true),
    WRITE(DesktopSessionMarks.RESUME_ERROR),
    STOP(DesktopSessionMarks.RESUME_STOP_ERROR),
}

/** What «Запускать при входе в систему» brings back; the Expert first, as on Android after a reboot. */
enum class SignInResume {
    NONE,
    EXPERT,
    VPN,
    REVIEW_EXPERT,
    REVIEW_VPN;

    /** Only an active request for a system tunnel needs elevation at sign-in. */
    internal fun needsElevation(saved: StoredState, elevated: Boolean, automatic: Boolean): Boolean {
        if (elevated) return false
        if (!automatic || this == VPN) return DesktopStartup.needsElevation(saved, elevated = false)
        return this == EXPERT
    }

    companion object {
        fun decide(autostart: Boolean, expertWanted: Boolean, vpnWanted: Boolean, permissionReady: Boolean = true): SignInResume = when {
            !autostart || !permissionReady -> NONE
            expertWanted -> EXPERT
            vpnWanted -> VPN
            else -> NONE
        }
    }
}
