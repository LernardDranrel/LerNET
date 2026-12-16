package app.lernet.subscription

import android.app.Application
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.lernet.config.db.LerNetDatabase
import app.lernet.config.model.DnsPolicy
import app.lernet.config.model.FolderRemoval
import app.lernet.config.parse.ImportCoordinator
import app.lernet.config.parse.ImportPlan
import app.lernet.config.repo.ConfigRepository
import app.lernet.config.subscription.SubscriptionChanged
import app.lernet.config.subscription.SubscriptionInUse
import app.lernet.review.SubscriptionReplay
import app.lernet.settings.SettingsStore
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = Application::class)
class SubscriptionReplayTest {
    private class Harness : SubscriptionReplay() {
        private val app = ApplicationProvider.getApplicationContext<Application>()
        private val db = Room.inMemoryDatabaseBuilder(app, LerNetDatabase::class.java).build()
        private val repo = ConfigRepository(
            db.profileDao(), db.outboundDao(), db.ruleNodeDao(), db.groupDao(),
            db.groupMemberDao(), database = db
        )
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        private val settings = SettingsStore(
            PreferenceDataStoreFactory.create(scope = scope) {
                app.cacheDir.resolve("sub-${UUID.randomUUID()}.preferences_pb")
            }
        )
        private val writes = Mutex()
        private val service = SubscriptionAutoRefresh(ImportCoordinator(source), repo, settings, bookPath.toFile(), writes) {
            setOfNotNull(mountedId)
        }

        override suspend fun preview(plan: ImportPlan) = service.download(plan)
        override suspend fun save(plan: ImportPlan): Boolean = try {
            service.install(plan, DnsPolicy.TUNNEL).notice == null
        } catch (_: SubscriptionChanged) {
            false
        } catch (_: SubscriptionInUse) {
            false
        }
        override suspend fun configs() = repo.subscriptions.configs(url)
        override suspend fun remove() {
            writes.withLock {
                val group = repo.groups.first().single { it.subscriptionUrl == url }
                check(service.removeLocked(FolderRemoval(group)).removed)
            }
        }
        override suspend fun waitForConnection(enabled: Boolean) {
            service.waitForConnection(url, enabled)
        }
        override suspend fun schedule(hours: Int?) {
            service.schedule(url, hours)
        }
        override val approval get() = service.approval
        override suspend fun refresh(automatic: Boolean) = service.refresh(url, automatic)
        override fun close() {
            scope.cancel()
            db.close()
        }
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
