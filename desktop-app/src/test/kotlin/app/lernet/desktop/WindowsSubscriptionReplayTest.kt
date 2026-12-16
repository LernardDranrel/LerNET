package app.lernet.desktop

import app.lernet.config.parse.ImportCoordinator
import app.lernet.config.parse.ImportPlan
import app.lernet.desktop.protection.SimpleTunnelGuard
import app.lernet.engine.policy.ExpertExitKey
import app.lernet.engine.policy.ExpertRuntimeState
import app.lernet.engine.policy.ExpertSessionPhase
import app.lernet.review.SubscriptionReplay
import app.lernet.routing.policy.NetworkPolicy
import kotlinx.coroutines.runBlocking
import org.junit.Test

class WindowsSubscriptionReplayTest {
    private class Harness : SubscriptionReplay() {
        private val store = DesktopStore(bookPath.parent).also {
            it.save(StoredState(mode = "PROXY", autostart = false, crashGuard = false))
        }
        private val controller = DesktopController(
            store,
            SimpleTunnelGuard({ error("No firewall") }, { error("No adapters") }, { error("No DHCP") }),
            readDiagnostics = { CoreDiagnostics() }, coreExecutable = { error("No native process") },
            networkSignature = { "fixture" }, physicalConnected = { true }, importer = ImportCoordinator(source)
        ).also {
            it.expertLibrary = {
                mountedId?.let { id ->
                    ExpertRuntimeState(
                        phase = ExpertSessionPhase.RUNNING, saved = NetworkPolicy(),
                        admittedFolderExits = setOf(ExpertExitKey(id, folderId = "group"))
                    )
                }
            }
        }
        override suspend fun preview(plan: ImportPlan) = controller.downloadImport(plan)
        override suspend fun save(plan: ImportPlan) = controller.saveImport(plan, null, "") === DesktopImportResult.Saved
        override suspend fun configs() = DesktopSubscriptions.configs(store.load(), url)
        override suspend fun remove() {
            val state = controller.state.value.saved
            controller.deleteGroup(DesktopLibrary.removal(state, state.groups.single { it.subscriptionUrl == url }))
        }
        override suspend fun waitForConnection(enabled: Boolean) {
            controller.waitForSubscriptionConnection(url, enabled)
        }
        override suspend fun schedule(hours: Int?) {
            controller.scheduleSubscription(url, hours)
        }
        override val approval get() = controller.subscriptionApproval
        override suspend fun refresh(automatic: Boolean) = controller.refreshSubscriptionNow(url, automatic)
        override fun close() = controller.close()
    }

    @Test fun certificateConsent() = runBlocking { Harness().use { it.aBackgroundUpdateCannotRemoveTheLastCertificateCheck() } }

    @Test fun reviewedPinChange() = runBlocking { Harness().use { it.confirmOnlyTheCheckedCertificateChange() } }

    @Test fun closedApproval() = runBlocking { Harness().use { it.closingTheReviewKeepsProtectionAndReturnsTheUpdateSlot() } }

    @Test fun delayedDeletion() = runBlocking { Harness().use { it.deletionBeatsFailureAndSuccess() } }

    @Test fun consentWhileReading() = runBlocking { Harness().use { it.connectionRequirementCanBeEnabledDuringADirectUpdate() } }

    @Test fun savedConnectionChoice() = runBlocking {
        Harness().use { it.connectionRequirementIsLocalAndSurvivesAChangeOfInterval() }
    }

    @Test fun scheduledPath() = runBlocking { Harness().use { it.anAutomaticRequestCannotFollowTheConnectionThroughARebuild() } }

    @Test fun scheduleConsent() = runBlocking { Harness().use { it.manualModeBeatsScheduledResult() } }

    @Test fun protectedExit() = runBlocking { Harness().use { it.disappearanceOfActiveMemberIsDeferredAsOneUpdate() } }

    @Test fun reviewedDelta() = runBlocking { Harness().use { it.previewCommitsOnlyTheReviewedDelta() } }
}
