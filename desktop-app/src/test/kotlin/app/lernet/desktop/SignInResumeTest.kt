package app.lernet.desktop

import app.lernet.config.policy.PolicyMigration
import app.lernet.config.policy.PolicyWorkspace
import app.lernet.config.policy.PolicyWorkspaceStore
import app.lernet.config.policy.StoredPolicyTemplate
import app.lernet.config.transfer.TransferBundle
import app.lernet.engine.RunMode
import app.lernet.routing.policy.NetworkPolicy
import com.google.common.truth.Truth.assertThat
import com.sun.nio.file.ExtendedOpenOption
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.StandardOpenOption
import org.junit.Test

class SignInResumeTest {
    private val general = PolicyWorkspace(
        legacy = TransferBundle(scope = "all", groups = emptyList(), profiles = emptyList(), rules = emptyList()),
        saved = NetworkPolicy(revision = 4),
    )
    private val preferences = StoredState()

    @Test
    fun `expert left on comes back first, as on android after a reboot`() {
        assertThat(SignInResume.decide(autostart = true, expertWanted = true, vpnWanted = true)).isEqualTo(SignInResume.EXPERT)
        assertThat(SignInResume.decide(autostart = true, expertWanted = false, vpnWanted = true)).isEqualTo(SignInResume.VPN)
        assertThat(SignInResume.decide(autostart = true, expertWanted = false, vpnWanted = false)).isEqualTo(SignInResume.NONE)
        // Declining UAC cannot substitute a proxy for the user's VPN in a hidden window.
        assertThat(SignInResume.decide(true, false, true, permissionReady = false)).isEqualTo(SignInResume.NONE)
        assertThat(SignInResume.decide(true, true, true, permissionReady = false)).isEqualTo(SignInResume.NONE)
        // A start by hand never reconnects on its own.
        assertThat(SignInResume.decide(autostart = false, expertWanted = true, vpnWanted = true)).isEqualTo(SignInResume.NONE)
    }

    @Test
    fun aDirectoryOrBrokenMarkerIsNotARequestToTurnTheVpnOn() {
        val dir = Files.createTempDirectory("lernet-marks-format")
        val resume = dir.resolve("resume-vpn")
        Files.writeString(resume, "invalid")
        assertThat(DesktopSessionMarks(dir).resumeWanted).isFalse()
        Files.delete(resume)
        Files.createDirectory(resume)
        val marks = DesktopSessionMarks(dir)
        assertThat(marks.resumeWanted).isFalse()
        marks.vpnStopped()
        assertThat(Files.isDirectory(resume)).isTrue()
    }

    @Test fun resumeReceiptFollowsAppliedInputsWithoutLeakingTheConnectionOrBindingTheWindowLayout() {
        val dir = Files.createTempDirectory("lernet-verified-basic")
        val outbound = StoredOutbound("x", "proxy", "socks", """{"type":"socks","server":"127.0.0.1","server_port":1080}""")
        val profile = StoredProfile("unique-example-id", "Кассета", "JSON_PASTE", listOf(outbound), "x")
        val rule = StoredRule("block", profile.id, sortIndex = 0, domains = listOf("private.example"), action = "BLOCK")
        val state = StoredState(
            profiles = listOf(profile), selectedProfileId = profile.id, mode = "FULL_VPN",
            rules = listOf(rule, StoredRule("else", profile.id, sortIndex = 1)), proxyPassword = "sample-secret"
        )
        val digest = requireNotNull(WindowsRouteApply.resumeDigest(state, RunMode.FULL_VPN))
        val mark = DesktopSessionMarks(dir)
        assertThat(mark.vpnWanted(digest)).isTrue()
        val raw = Files.readString(dir.resolve("resume-vpn"))
        assertThat(raw).matches("[a-f0-9]{64}")
        assertThat(mark.matchesLaunch(state, false)).isFalse()
        assertThat(mark.matchesLaunch(state, true)).isTrue()
        assertThat(
            mark.matchesLaunch(
                state.copy(
                    reduceMotion = true, interfaceScale = 150,
                    profiles = listOf(profile.copy(name = "Новое имя", canvasLayout = "layout")),
                    rules = listOf(rule.copy(title = "Заголовок"), state.rules.last())
                ),
                true
            )
        ).isTrue()
        for (different in listOf(
            state.copy(mode = "PROXY"),
            state.copy(profiles = listOf(profile.copy(dnsPolicy = "UNDERLAY"))),
            state.copy(profiles = listOf(profile.copy(outbounds = listOf(outbound.copy(singBoxJson = "{}"))))),
            state.copy(rules = listOf(rule.copy(action = "DIRECT"), state.rules.last())),
            state.copy(bypassApps = listOf("mail.exe")), state.copy(strictRoute = false),
            state.copy(defaultDnsPolicy = "UNDERLAY"), state.copy(tunMtu = 1360),
        )) {
            assertThat(mark.matchesLaunch(different, true)).isFalse()
        }
        Files.writeString(dir.resolve("resume-vpn"), "")
        assertThat(mark.matchesLaunch(state, true)).isFalse()
    }

    @Test fun aQuietSignInOnlyRequestsElevationForAnAcknowledgedSystemTunnel() {
        val dir = Files.createTempDirectory("lernet-sign-in-uac")
        val item = StoredOutbound("x", "proxy", "direct", """{"type":"direct","tag":"proxy"}""")
        val profile = StoredProfile("known", "Работа", "JSON_PASTE", listOf(item), "x")
        val saved = StoredState(
            profiles = listOf(profile), selectedProfileId = profile.id, mode = "FULL_VPN",
            autostart = true
        )
        fun planned(state: StoredState = saved) = DesktopSessionMarks(dir).signIn(state, automatic = true)
        fun elevation(state: StoredState = saved) = planned(state).needsElevation(state, elevated = false, automatic = true)
        assertThat(planned()).isEqualTo(SignInResume.NONE)
        assertThat(elevation()).isFalse()
        assertThat(planned().needsElevation(saved, elevated = false, automatic = false)).isTrue()
        val path = dir.resolve("resume-vpn")
        for (invalid in listOf("", "wrong", "a".repeat(64), "b".repeat(65))) {
            Files.writeString(path, invalid)
            assertThat(planned()).isEqualTo(SignInResume.REVIEW_VPN)
            assertThat(elevation()).isFalse()
        }
        val mark = DesktopSessionMarks(dir)
        val digest = checkNotNull(WindowsRouteApply.resumeDigest(saved, RunMode.FULL_VPN))
        assertThat(mark.vpnWanted(digest)).isTrue()
        assertThat(planned()).isEqualTo(SignInResume.VPN)
        assertThat(elevation()).isTrue()
        assertThat(planned(saved.copy(autostart = false))).isEqualTo(SignInResume.NONE)
        assertThat(mark.signIn(saved, automatic = false)).isEqualTo(SignInResume.NONE)
        assertThat(mark.signIn(saved, automatic = true, permissionReady = false)).isEqualTo(SignInResume.NONE)
        val proxy = saved.copy(mode = "PROXY")
        assertThat(planned(proxy)).isEqualTo(SignInResume.REVIEW_VPN)
        assertThat(
            mark.vpnWanted(
                checkNotNull(WindowsRouteApply.resumeDigest(proxy, RunMode.PROXY)),
                systemTunnel = false
            )
        ).isTrue()
        assertThat(planned(proxy)).isEqualTo(SignInResume.VPN)
        assertThat(elevation(proxy)).isFalse()
        assertThat(DesktopSessionMarks(dir).previousSessionCrashed).isFalse()

        // A broken Expert mark takes priority over an otherwise valid profile. Do not silently downgrade.
        val expert = dir.resolve("resume-expert")
        Files.writeString(expert, "broken")
        assertThat(planned(proxy)).isEqualTo(SignInResume.REVIEW_EXPERT)
        assertThat(elevation(proxy)).isFalse()
        val store = PolicyWorkspaceStore(dir.resolve("network-workspace.json"))
        val policy = PolicyMigration.migrate(DesktopTransfer.bundle(proxy))
        val ack = DesktopExpertAck.forWorkspace(policy, proxy)
        assertThat(mark.expertWanted(ack)).isTrue()
        assertThat(planned(proxy)).isEqualTo(SignInResume.REVIEW_EXPERT)
        store.save(policy)
        assertThat(planned(proxy)).isEqualTo(SignInResume.EXPERT)
        assertThat(elevation(proxy)).isTrue()
        assertThat(planned(proxy.copy(tunMtu = 1301))).isEqualTo(SignInResume.REVIEW_EXPERT)
        assertThat(planned(proxy.copy(profiles = listOf(profile.copy(name = "Заменена"))))).isEqualTo(SignInResume.REVIEW_EXPERT)
        assertThat(mark.expertStopped()).isTrue()
        assertThat(planned(proxy)).isEqualTo(SignInResume.VPN)
        assertThat(mark.vpnStopped()).isTrue()
        assertThat(planned(proxy)).isEqualTo(SignInResume.NONE)
    }

    @Test fun aLockedFileCannotResurrectEitherStoppedSessionOnTheNextSignIn() {
        val dir = Files.createTempDirectory("lernet-revoke-held")
        val marks = DesktopSessionMarks(dir)
        val ack = DesktopExpertAck.forWorkspace(general, preferences)
        val basic = "4".repeat(64)
        fun simulateHeld(name: String, stop: () -> Boolean) {
            val path = dir.resolve(name)
            if (System.getProperty("os.name").startsWith("Windows")) {
                FileChannel.open(
                    path, StandardOpenOption.READ,
                    ExtendedOpenOption.NOSHARE_DELETE
                ).use {
                    assertThat(stop()).isTrue()
                    assertThat(Files.exists(path)).isTrue()
                }
            } else {
                // A concurrent replacement after Stop must still lose to the independent veto.
                val original = Files.readString(path)
                Files.delete(path)
                Files.createDirectory(path)
                assertThat(stop()).isTrue()
                Files.delete(path)
                Files.writeString(path, original)
            }
        }
        assertThat(marks.vpnWanted(basic)).isTrue()
        simulateHeld("resume-vpn", marks::vpnStopped)
        assertThat(DesktopSessionMarks(dir).resumeWanted).isFalse()
        assertThat(marks.vpnWanted(basic)).isTrue()
        assertThat(DesktopSessionMarks(dir).resumeWanted).isTrue()
        assertThat(marks.vpnStopped()).isTrue()
        assertThat(marks.expertWanted(ack)).isTrue()
        simulateHeld("resume-expert", marks::expertStopped)
        assertThat(DesktopSessionMarks(dir).expertResumeWanted).isFalse()
        assertThat(marks.restoreCandidate(general, preferences)).isNull()
        assertThat(marks.expertWanted(ack)).isTrue()
        assertThat(marks.restoreCandidate(general, preferences)).isNotNull()
    }

    @Test fun cannotReportSuccessIfNeitherDeletingNorVetoingTheOldFileIsPossible() {
        val dir = Files.createTempDirectory("lernet-revoke-denied")
        Files.createDirectory(dir.resolve("resume-vpn"))
        Files.createDirectory(dir.resolve("resume-vpn.stopped"))
        val marks = DesktopSessionMarks(dir)
        assertThat(marks.vpnStopped()).isFalse()
        assertThat(marks.resumeWanted).isFalse()
        assertThat(Files.isDirectory(dir.resolve("resume-vpn.stopped"))).isTrue()
    }

    @Test
    fun `expert mark is read once at start and cleared by switching the expert off`() {
        val dir = Files.createTempDirectory("lernet-marks")
        DesktopSessionMarks(dir).expertWanted(DesktopExpertAck.forWorkspace(general, preferences))
        val next = DesktopSessionMarks(dir)
        assertThat(next.expertResumeWanted).isTrue()
        next.expertStopped()
        assertThat(next.expertResumeWanted).isTrue() // this run already decided
        assertThat(DesktopSessionMarks(dir).expertResumeWanted).isFalse()
    }

    @Test
    fun `resume uses acknowledged template when another template is selected`() {
        val marks = DesktopSessionMarks(Files.createTempDirectory("lernet-template-resume"))
        marks.expertWanted(DesktopExpertAck.forWorkspace(general, preferences))
        val work = general.copy(
            selectedTemplateId = "work", selectedTemplateName = "Рабочий", saved = NetworkPolicy(revision = 9),
            otherTemplates = listOf(StoredPolicyTemplate("general", "Общий", general.saved.copy(revision = 7))),
        )
        val candidate = marks.restoreCandidate(work, preferences)?.second
        assertThat(candidate?.selectedTemplateId).isEqualTo("general")
        assertThat(candidate?.saved).isEqualTo(general.saved)
        assertThat(work.selectedTemplateId).isEqualTo("work")
        assertThat(marks.restoreCandidate(work.copy(otherTemplates = emptyList()), preferences)).isNull()
        assertThat(marks.restoreCandidate(work, preferences.copy(tunMtu = 1400))).isNull()
        assertThat(marks.restoreCandidate(work.copy(legacy = work.legacy.copy(selectedProfileId = "changed")), preferences)).isNull()
        val replaced = work.copy(
            otherTemplates = listOf(StoredPolicyTemplate("general", "Общий", general.saved.copy(trees = listOf(general.saved.device))))
        )
        assertThat(marks.restoreCandidate(replaced, preferences)).isNull()
    }

    @Test
    fun `old boolean or malformed marker requires manual confirmation`() {
        val dir = Files.createTempDirectory("lernet-legacy-resume")
        for (raw in listOf("", "invalid")) {
            Files.writeString(dir.resolve("resume-expert"), raw)
            val marks = DesktopSessionMarks(dir)
            assertThat(marks.restoreCandidate(general, preferences)).isNull()
            assertThat(marks.expertResumeWanted).isFalse()
        }
    }

    @Test
    fun `failed promotion cannot leave the previous template eligible for restart`() {
        val dir = Files.createTempDirectory("lernet-template-promotion")
        val marks = DesktopSessionMarks(dir)
        val ack = DesktopExpertAck.forWorkspace(general, preferences)
        assertThat(marks.expertWanted(ack)).isTrue()
        marks.invalidateExpert()
        Files.createDirectory(dir.resolve("resume-expert.tmp"))
        assertThat(marks.expertWanted(ack.copy(templateId = "work"))).isFalse()
        assertThat(DesktopSessionMarks(dir).expertResumeWanted).isFalse()
    }
}
