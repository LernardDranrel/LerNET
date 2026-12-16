package app.lernet.engine.expert

import android.content.Context
import android.os.Build
import app.lernet.BuildConfig
import app.lernet.R
import app.lernet.config.policy.PolicyWorkspace
import app.lernet.engine.compile.EngineDefaults
import app.lernet.engine.compile.EnginePlatform
import app.lernet.engine.compile.GeoRuleSetStore
import app.lernet.engine.policy.PolicyAssembledConfig
import app.lernet.engine.policy.PolicyAssemblyOptions
import app.lernet.engine.policy.PolicyConfigAssembler
import app.lernet.engine.redact.LerNetLog
import app.lernet.routing.policy.PolicyProgram
import app.lernet.settings.SettingsStore
import app.lernet.vpn.LibboxNative
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

/** Keep the exact assembled inputs and their restart proof together until the native acknowledgement. */
internal class PreparedExpertPolicy(
    val revision: Long,
    val templateId: String,
    val config: PolicyAssembledConfig,
    val fingerprint: String,
)

/** Start and hot apply must validate the same platform constraints and fingerprint the same documents. */
internal class ExpertPolicyPreparation(
    private val context: Context,
    private val settings: SettingsStore,
    private val ruleSetDirectory: String,
) {
    private val restartJournal = ExpertRestartJournal(ExpertRestartFileStorage(context.filesDir.resolve("expert-restart.json")))
    private val mutableRestoreWarning = MutableStateFlow<String?>(null)
    val restoreWarning = mutableRestoreWarning.asStateFlow()

    fun restoreCandidate(editor: PolicyWorkspace): PolicyWorkspace? = restartJournal.restoreCandidate(editor)

    suspend fun prepare(program: PolicyProgram, source: PolicyWorkspace?): PreparedExpertPolicy {
        checkNotNull(source) { "Expert workspace has not been initialized" }
        require(source.saved.revision == program.revision) { "Expert workspace revision changed before preparation" }
        require(AndroidProtectedRuleGate.supports(program, Build.VERSION.SDK_INT)) {
            context.getString(R.string.expert_platform_package_protection_unavailable)
        }
        val preferences = settings.settings.first()
        val defaults = preferences.engineDefaults
        val assembled = withContext(Dispatchers.Default) {
            PolicyConfigAssembler.assemble(
                source,
                program,
                EnginePlatform.ANDROID,
                PolicyAssemblyOptions(
                    defaults = defaults,
                    ruleSetDirectory = ruleSetDirectory,
                    probeUrl = preferences.healthUrl,
                ),
            )
        }
        require(assembled.isValid) { assembled.errors.joinToString("; ") }
        val fingerprint = restartFingerprint(source, defaults, assembled)
        return PreparedExpertPolicy(program.revision, source.selectedTemplateId, assembled, fingerprint)
    }

    suspend fun requireRestorable(policy: PreparedExpertPolicy) {
        val matches = withContext(Dispatchers.IO) { restartJournal.matches(policy.fingerprint, policy.templateId) }
        if (!matches) {
            val explanation = context.getString(R.string.expert_platform_restart_blocked)
            mutableRestoreWarning.value = explanation
            throw IllegalStateException(explanation)
        }
    }

    fun clearWarning() {
        mutableRestoreWarning.value = null
    }

    private suspend fun restartFingerprint(
        source: PolicyWorkspace,
        defaults: EngineDefaults,
        assembled: PolicyAssembledConfig,
    ): String = withContext(Dispatchers.IO) {
        GeoRuleSetStore.install(context)
        ExpertRestartFingerprint.calculate(
            source,
            defaults,
            listOf(
                BuildConfig.VERSION_NAME, LibboxNative.PINNED_VERSION, Build.VERSION.SDK_INT.toString(),
                assembled.probeUrl, assembled.ingressJson, assembled.policyJson, assembled.exitManifestJson,
            ),
            ExpertRestartFingerprint.ruleSetDigests(ruleSetDirectory),
        )
    }

    suspend fun invalidate() {
        try {
            withContext(Dispatchers.IO) { restartJournal.invalidate() }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            LerNetLog.e(TAG, "Expert restart eligibility could not be invalidated (${failure.javaClass.simpleName})")
            val explanation = context.getString(R.string.expert_platform_restart_invalidation_failed)
            mutableRestoreWarning.value = explanation
            throw IllegalStateException(explanation)
        }
    }

    suspend fun promote(policy: PreparedExpertPolicy) {
        val durable = withContext(NonCancellable + Dispatchers.IO) {
            restartJournal.promoteActualAck(policy.fingerprint, policy.revision, policy.templateId)
        }
        if (!durable) {
            // The native ACK remains truthful. Only future automatic restoration is denied.
            mutableRestoreWarning.value = context.getString(R.string.expert_platform_restart_promotion_failed)
            LerNetLog.e(TAG, "Expert native ACK is active but its restart fingerprint was not persisted")
        }
    }

    private companion object {
        const val TAG = "LerNet.Expert"
    }
}
