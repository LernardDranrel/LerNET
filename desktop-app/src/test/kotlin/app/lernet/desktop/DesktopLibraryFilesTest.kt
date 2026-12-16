package app.lernet.desktop

import app.lernet.config.policy.PolicyMigration
import app.lernet.config.policy.PolicyWorkspaceStore
import com.google.common.truth.Truth.assertThat
import java.nio.file.Files
import java.nio.file.Path
import org.junit.Test

class DesktopLibraryFilesTest {
    private val dir = Files.createTempDirectory("lernet-library-start")
    private val file = dir.resolve("state.json")
    private val backup = dir.resolve("state.json.bak")
    private val store = DesktopStore(dir)
    private val first = StoredState(groups = listOf(StoredGroup("1", "Первая")), mode = "PROXY", proxyPassword = "secret")
    private val second = first.copy(groups = listOf(StoredGroup("2", "Вторая")))
    private fun seed() {
        store.save(first)
        store.save(second)
    }

    private fun preserved(): List<Path> = Files.list(dir).use { entries ->
        entries.filter { it.fileName.toString().startsWith("state.json.corrupt-") }.toList()
    }

    @Test fun startupDoesNotWriteOrResumeFromAStaleBackup() {
        seed()
        val marks = DesktopSessionMarks(dir)
        assertThat(marks.vpnWanted("a".repeat(64))).isTrue()
        Files.writeString(dir.resolve("resume-expert"), "older")
        val auto = first.copy(autostart = true)
        val legacy = DesktopSessionMarks(dir)
        assertThat(legacy.expertResumeWanted).isFalse()
        assertThat(legacy.signIn(auto, automatic = true)).isEqualTo(SignInResume.REVIEW_EXPERT)
        val policy = PolicyMigration.migrate(DesktopTransfer.bundle(auto))
        PolicyWorkspaceStore(dir.resolve("network-workspace.json")).save(policy)
        assertThat(marks.expertWanted(DesktopExpertAck.forWorkspace(policy, auto))).isTrue()
        val broken = byteArrayOf(0x7b, 0x7f, -106, -17)
        Files.write(file, broken)
        val offer = store.inspect() as LibraryAccess.Previous
        assertThat(marks.resumeWanted).isTrue()
        assertThat(DesktopSessionMarks(dir).expertResumeWanted).isTrue()
        assertThat(DesktopSessionMarks(dir).signIn(auto, automatic = true)).isEqualTo(SignInResume.EXPERT)
        assertThat(offer.groups).isEqualTo(1)
        assertThat(offer.toString()).doesNotContain("secret")
        assertThat(Files.readAllBytes(file)).isEqualTo(broken)
        assertThat(preserved()).isEmpty()
        Files.writeString(backup, """{"mode":"PROXY","tunMtu":1420}""")
        val later = store.inspect(offer) as LibraryAccess.Previous
        assertThat(later.changed).isTrue()
        assertThat(later.groups).isEqualTo(0)
        assertThat(preserved()).isEmpty()
        val restored = store.inspect(later) as LibraryAccess.Open
        assertThat(marks.resumeWanted).isFalse()
        assertThat(DesktopSessionMarks(dir).expertResumeWanted).isFalse()
        assertThat(DesktopSessionMarks(dir).signIn(auto, automatic = true)).isEqualTo(SignInResume.NONE)
        assertThat(restored.saved.tunMtu).isEqualTo(1420)
        assertThat(store.recoveredFromBackup).isTrue()
        assertThat(Files.readAllBytes(preserved().single())).isEqualTo(broken)
        assertThat(Files.readString(file)).isEqualTo(Files.readString(backup))
    }

    @Test fun repairedPrimaryWinsEvenAfterThePreviousFileWasOffered() {
        seed()
        val current = Files.readAllBytes(file)
        Files.writeString(file, "{broken")
        val before = store.inspect() as LibraryAccess.Previous
        Files.write(file, current)
        assertThat((store.inspect(before) as LibraryAccess.Open).saved).isEqualTo(second)
        assertThat(preserved()).isEmpty()
        assertThat(store.recoveredFromBackup).isFalse()
    }

    @Test fun aWriteFromAnotherReaderDoesNotLoseTheNewerRevision() {
        seed()
        val other = DesktopStore(dir)
        assertThat(other.load()).isEqualTo(second)
        store.save(second.copy(tunMtu = 1410))
        val lastGood = Files.readString(backup)
        val problem = runCatching { other.save(otherState()) }.exceptionOrNull()
        assertThat(problem).isInstanceOf(LibraryChangedOnDisk::class.java)
        assertThat(DesktopStore(dir).load().tunMtu).isEqualTo(1410)
        assertThat(Files.readString(backup)).isEqualTo(lastGood)
        assertThat(Files.list(dir).use { it.count() }).isEqualTo(2L)
    }

    private fun otherState() = first.copy(autostart = false)

    @Test fun failedReadCannotOverwriteBothCopiesOrChangeTheSignInTask() {
        Files.writeString(file, "{broken")
        Files.writeString(backup, "??")
        assertThat(store.inspect()).isEqualTo(LibraryAccess.Damaged)
        var requests = 0
        DesktopController(store).use { ui ->
            ui.settings.syncAutostart {
                requests++
                error("unreachable")
            }
            ui.settings.setTlsRecordFragment(true)
            assertThat(ui.state.value.startup).isNull()
        }
        assertThat(requests).isEqualTo(0)
        assertThat(Files.readString(file)).isEqualTo("{broken")
        assertThat(Files.readString(backup)).isEqualTo("??")
        assertThat(preserved()).isEmpty()
    }

    @Test fun temporaryAccessFailureCannotTriggerBackupRecovery() {
        Files.createDirectory(file)
        Files.writeString(backup, """{"tunMtu":1390}""")
        assertThat(store.inspect()).isEqualTo(LibraryAccess.Inaccessible)
        assertThat(Files.isDirectory(file)).isTrue()
        assertThat(preserved()).isEmpty()
    }
}
