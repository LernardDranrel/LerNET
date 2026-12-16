package app.lernet.ui.routes

import android.app.Application
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.lernet.config.db.LerNetDatabase
import app.lernet.config.repo.ConfigRepository
import app.lernet.config.transfer.TransferBundle
import app.lernet.config.transfer.TransferOutbound
import app.lernet.config.transfer.TransferProfile
import app.lernet.engine.ConnectionController
import app.lernet.engine.ConnectionState
import app.lernet.engine.RunMode
import app.lernet.engine.UnavailableBoxEngine
import app.lernet.engine.pathOrigin
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = Application::class)
class RouteLiveApplyTest {
    @Test
    fun failedVerificationAfterCommitDoesNotInviteAnotherWriteOrStart() {
        val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), LerNetDatabase::class.java).build()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val controller = ConnectionController(UnavailableBoxEngine(), scope)
        try {
            val repo = db.repository(db)
            val exit = TransferOutbound("socks", "proxy", "socks", """{"type":"socks","server":"127.0.0.1","server_port":10028}""")
            val profile = TransferProfile("main", "Офис", "JSON_PASTE", listOf(exit), exit.id)
            val revision = runBlocking {
                repo.archives.restoreExact(
                    TransferBundle(scope = "all", profiles = listOf(profile), groups = emptyList(), rules = emptyList())
                )
                repo.routes.save(repo.routes.open(profile.id), emptyList(), "{}")
            }
            val editor = MutableStateFlow(RouteEditorUiState(profile.id, saved = true, loading = false))
            // A second reader without the transaction handle fails when it tries to verify the committed revision.
            val reader = db.repository(null).routes
            var finished = false
            val live = RouteLiveApply(reader, controller, editor, scope) { finished = true }
            val origin = controller.snapshot.value.copy(
                state = ConnectionState.CONNECTED, activeProfileId = profile.id, counterGeneration = 1L,
            ).pathOrigin(controller.intentEpoch)
            val candidate = RouteLiveApply.Candidate(profile.id, origin, RunMode.FULL_VPN)

            runBlocking { live.afterSave(candidate, revision, null) }
            live.accept()

            assertThat(editor.value.saveNote).isEqualTo(RouteSaveNote.VERIFICATION_FAILED)
            assertThat(editor.value.saved).isTrue()
            assertThat(editor.value.fieldErrors).isEmpty()
            assertThat(editor.value.question).isNull()
            assertThat(finished).isFalse()
            assertThat(runBlocking { repo.routes.open(profile.id) }).isEqualTo(revision)
        } finally {
            scope.cancel()
            db.close()
        }
    }

    private fun LerNetDatabase.repository(transactions: LerNetDatabase?) = ConfigRepository(
        profileDao(), outboundDao(), ruleNodeDao(), groupDao(), groupMemberDao(), database = transactions,
    )
}
