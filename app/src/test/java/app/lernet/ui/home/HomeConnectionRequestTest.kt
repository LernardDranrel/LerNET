package app.lernet.ui.home

import app.lernet.config.model.Group
import app.lernet.config.model.Profile
import app.lernet.config.model.ProfileSource
import app.lernet.config.repo.LibrarySnapshot
import app.lernet.engine.ConnectionSnapshot
import app.lernet.engine.ConnectionState
import app.lernet.engine.EngineCleanup
import app.lernet.engine.RunMode
import app.lernet.engine.pathOrigin
import app.lernet.engine.policy.SessionSource
import app.lernet.settings.AppSettings
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeConnectionRequestTest {
    private val old = Profile("old", "Old", 0, 0, ProfileSource.VLESS, "out", emptyList(), null, null)
    private val next = old.copy(id = "next", name = "Next", modeOverride = "PROXY")

    @Test fun persistedSelectionAndExplicitSwitchTakePrecedenceOverPreviousScreen() {
        val profiles = listOf(old, next)
        val fresh = AppSettings(activeProfileId = next.id, mode = RunMode.FULL_VPN)
        assertEquals(next, homeConnectionRequest(fresh, profiles)!!.profile)
        assertEquals(next, homeConnectionRequest(fresh.copy(activeProfileId = old.id), profiles, next.id)!!.profile)
        assertNull(homeConnectionRequest(fresh, profiles, "deleted"))
    }

    @Test fun onlyAnExplicitSourceMayBeRestoredFromAnAlwaysOnOffer() {
        val missing = AppSettings(activeProfileId = "deleted")
        val request = homeConnectionRequest(missing, listOf(old))!!
        assertFalse(request.isMountedSource)
        val single = request.copy(settings = missing.copy(activeProfileId = old.id))
        assertTrue(single.isMountedSource)
        val folder = Group("group", "База", listOf(old.id))
        val selected = single.copy(settings = missing.copy(selectedFolderId = folder.id), folder = folder)
        assertTrue(selected.isMountedSource)
        assertFalse(selected.copy(profile = next).isMountedSource)
        assertFalse(selected.copy(folder = null).isMountedSource)
    }

    @Test fun importedProfileModeIsUsedByBothDisplayAndConnection() {
        val settings = AppSettings(mode = RunMode.FULL_VPN)
        val request = homeConnectionRequest(settings, listOf(next))!!
        assertEquals(RunMode.PROXY, request.mode)
        assertEquals(request.mode, HomeUiState(settings = settings, activeProfile = next).effectiveMode)
        assertEquals(RunMode.FULL_VPN, homeConnectionRequest(settings, listOf(old))!!.mode)
        assertEquals(RunMode.FULL_VPN, homeConnectionRequest(settings, listOf(old.copy(modeOverride = "unknown")))!!.mode)
    }

    @Test fun aMountedFolderResolvesNewMembersAndNeverFallsThroughToAnUnrelatedExit() {
        val all = listOf(old, next)
        val chosen = LibrarySource("old", "left")
        assertEquals(LibrarySource("next", "left"), chosen.resolve(all, listOf(Group("left", "База", listOf("gone", "next")))))
        assertEquals(LibrarySource(null, "left"), chosen.resolve(all, listOf(Group("left", "База", emptyList()))))
        assertEquals(LibrarySource("old", null), chosen.resolve(all, emptyList()))
        assertEquals(LibrarySource("next", null), chosen.resolve(listOf(next), emptyList()))
        assertEquals(LibrarySource(null, null), chosen.resolve(emptyList(), emptyList()))
    }

    @Test fun gateIsBoundToOneMemberModeAndLiveSession() {
        val group = Group("base", "База", listOf(next.id))
        val prior = AppSettings(mode = RunMode.FULL_VPN, activeProfileId = old.id)
        val live = ConnectionSnapshot.idle().copy(state = ConnectionState.CONNECTED, activeProfileId = old.id)
        val library = LibrarySnapshot(listOf(old, next), listOf(group), emptyList())
        val intent = HomeActivation(7, prior, next, group, live, library)
        fun check(
            now: Long = 7,
            session: ConnectionSnapshot = live,
            saved: AppSettings = prior,
            member: Profile = next,
            folder: Group? = group,
            selected: Boolean = false,
        ) = intent.current(now, session, saved, LibrarySnapshot(listOf(old, member), listOfNotNull(folder), emptyList()), selected)
        assertTrue(check())
        assertTrue(check(session = live.copy(downlinkTotal = 12345)))
        assertTrue(check(session = live.copy(state = ConnectionState.FAILED)))
        assertFalse(check(8))
        assertFalse(check(session = ConnectionSnapshot.idle()))
        assertFalse(check(session = live.copy(activeProfileId = next.id)))
        assertFalse(check(session = live.copy(cleanup = EngineCleanup.STOPPING)))
        assertFalse(check(session = live.copy(cleanup = EngineCleanup.UNCONFIRMED)))
        assertFalse(check(saved = prior.copy(activeProfileId = null)))
        assertFalse(check(saved = prior.copy(mode = RunMode.PROXY)))
        assertFalse(check(saved = prior.copy(engineDefaults = prior.engineDefaults.copy(bypassApps = listOf("private.chat")))))
        assertFalse(check(saved = prior.copy(proxyUsername = "updated")))
        assertFalse(check(saved = prior.copy(healthUrl = "https://alternate.example/")))
        assertTrue(check(saved = prior.copy(interfaceScale = 150, reduceMotion = true, notificationsAsked = true)))
        assertFalse(check(saved = prior.copy(selectedFolderId = "other")))
        assertFalse(check(member = next.copy(modeOverride = null)))
        assertFalse(check(member = next.copy(selectedOutboundId = "changed")))
        assertFalse(check(folder = null))
        assertFalse(check(folder = group.copy(profileIds = listOf(old.id))))
        val mounted = prior.copy(activeProfileId = next.id, selectedFolderId = group.id)
        assertFalse(check(saved = mounted))
        assertTrue(check(saved = mounted, selected = true, folder = group.copy(hasRoutes = true)))
    }

    @Test fun changingAReservesEndpointRevokesFolderApprovalButAnotherFolderDoesNot() {
        val group = Group("base", "База", listOf(next.id, old.id))
        val prior = AppSettings(activeProfileId = next.id, selectedFolderId = group.id)
        val live = ConnectionSnapshot.idle()
        val library = LibrarySnapshot(listOf(old, next), listOf(group), emptyList())
        val target = HomeActivation(7, prior, next, group, live, library)
        val changed = old.copy(selectedOutboundId = "replacement")
        assertFalse(target.current(7, live, prior, library.copy(profiles = listOf(changed, next))))
        assertTrue(target.current(7, live, prior, library.copy(profiles = listOf(old, next, old.copy(id = "new")))))
        val individual = HomeActivation(7, prior, next, null, live, library)
        assertTrue(individual.current(7, live, prior, library.copy(profiles = listOf(changed, next))))
    }

    @Test fun anApprovedRestartIsValidOnlyForTheReviewedPathEvenDuringThePermissionRequest() {
        val folder = Group("base", "База", listOf(next.id))
        val saved = AppSettings(mode = RunMode.FULL_VPN, activeProfileId = next.id, selectedFolderId = folder.id)
        val live = ConnectionSnapshot.idle().copy(
            state = ConnectionState.CONNECTED, activeProfileId = next.id, counterGeneration = 3, networkGeneration = 2,
        )
        val library = LibrarySnapshot(listOf(next), listOf(folder), emptyList())
        val target = HomeActivation(7, saved, next, folder, live, library, restartAt = live.pathOrigin(7))
        fun current(now: ConnectionSnapshot) = target.current(7, now, saved, library)
        assertTrue(current(live.copy(downlinkTotal = 1_000)))
        assertFalse(current(live.copy(counterGeneration = 4)))
        assertFalse(current(live.copy(networkGeneration = 3)))
        assertFalse(current(live.copy(waitingForNetwork = true)))
    }

    @Test fun oneBufferedPermissionCannotBeCompletedByAnUnrelatedOrRestoredLauncher() = runBlocking {
        val ask = HomePermissions()
        val vpn = HomeEvent.RequestVpnPermission
        val quick = HomeEvent.RequestQuickVpnPermission
        val notification = HomeEvent.RequestNotificationPermission
        assertFalse(ask.complete(vpn, true))
        val waiting = checkNotNull(ask.request(notification))
        assertNull(ask.request(vpn))
        assertSame(notification, ask.requests.first())
        assertFalse(ask.complete(vpn, false))
        assertTrue(ask.complete(notification, false))
        assertFalse(waiting.await())
        val result = checkNotNull(ask.request(vpn))
        assertSame(vpn, ask.requests.first())
        assertFalse(ask.complete(quick, true))
        assertFalse(ask.complete(notification, false))
        assertTrue(result.isActive)
        assertTrue(ask.complete(vpn, true))
        assertFalse(ask.complete(vpn, false))
        assertTrue(result.await())
    }

    @Test fun changingFolderMountAloneNeedsANewSessionOnlyForInstalledOrRequestedBoost() {
        val single = SessionSource("id", null, false)
        val plain = single.copy(folder = "same")
        val boosted = plain.copy(boost = true)
        assertFalse(single.needsRestartFor(plain))
        assertFalse(plain.needsRestartFor(single))
        assertTrue(boosted.needsRestartFor(single))
        assertTrue(single.needsRestartFor(boosted))
        assertTrue(boosted.needsRestartFor(boosted.copy(folder = "second")))
        assertFalse(boosted.needsRestartFor(boosted))
        assertTrue(plain.needsRestartFor(plain.copy(member = "different")))
    }
}
