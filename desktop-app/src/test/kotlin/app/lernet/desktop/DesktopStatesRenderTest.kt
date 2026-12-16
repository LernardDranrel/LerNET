package app.lernet.desktop

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.unit.dp
import app.lernet.engine.policy.TunnelReachability
import app.lernet.engine.policy.VpnStatus
import app.lernet.engine.text.StatusWords
import com.google.common.truth.Truth.assertThat
import org.junit.Test

@OptIn(ExperimentalComposeUiApi::class)
internal class DesktopStatesRenderTest : DesktopStatesFixture() {
    @Test
    fun importingWhileOfflineKeepsTheVpnStatusOff() {
        val stopped = TunnelSnapshot(TunnelStatus.STOPPED)
        val importing = DesktopUiState(archiveBusy = true)
        val both = importing.copy(connectionWork = ConnectionWork.PREPARING)
        assertThat(both.copy(connectionWork = ConnectionWork.IDLE).busy).isTrue()
        assertThat(both.copy(archiveBusy = false).busy).isTrue()
        assertThat(both.copy(connectionWork = ConnectionWork.IDLE, archiveBusy = false).busy).isFalse()
        val cancelling = both.copy(connectionWork = ConnectionWork.STOPPING, archiveBusy = false)
        assertThat(cancelling.busy).isTrue()
        assertThat(cancelling.vpnStatus(stopped)).isEqualTo(VpnStatus.STOPPING)
        assertThat(workspaceStatus(null, stopped, importing).text).isEqualTo(StatusWords.OFF)
        assertThat(workspaceStatus(null, stopped, importing.copy(connectionWork = ConnectionWork.PREPARING)).text)
            .isEqualTo(StatusWords.CONNECTING)
    }

    @Test fun jammedWide() = render(RenderTarget("win-hold-jammed-wide", 1440, 900), preview = jammed)

    @Test fun silentWide() = render(RenderTarget("win-hold-silent-wide", 1440, 900), preview = silent)

    @Test fun silentNarrow() = render(RenderTarget("win-hold-silent-1024", 1024, 720), preview = silent)

    @Test fun budgetWaitWide() = render(RenderTarget("win-budget-wait-wide", 1440, 900), preview = budgetWait)

    @Test fun errorBarWide() = render(RenderTarget("win-error-bar-wide", 1440, 900), preview = errorBar)

    @Test fun deletedBar() = render(RenderTarget("win-deleted-bar", 1440, 900), preview = off) {
        val shelf = it.state.value.saved
        it.library.delete(DesktopProfileRemoval(shelf.profiles.single { row -> row.id == "solo" }, shelf))
    }

    @Test fun journalTechnical() = render(RenderTarget("win-journal-1024", 1024, 720), preview = connected.copy(page = "DIAGNOSTICS"))

    @Test fun offWide() = render(RenderTarget("win-off-wide", 1440, 900), preview = off)

    @Test fun offNarrow() = render(RenderTarget("win-off-1024", 1024, 720), preview = off)

    @Test fun off1100() = render(RenderTarget("win-off-1100", 1100, 760), preview = off)

    @Test fun connectingWide() = render(RenderTarget("win-connecting-wide", 1440, 900), preview = connecting)

    @Test fun connectedWide() = render(RenderTarget("win-connected-wide", 1440, 900), preview = connected)

    @Test fun checkingPowerIsAmber() = render(
        RenderTarget("win-checking", 1024, 720),
        preview = DesktopScreenPreview(TunnelSnapshot(TunnelStatus.RUNNING)),
        expectedPower = VpnStatus.CHECKING,
    )

    @Test fun timeoutPowerIsRed() = render(
        RenderTarget("win-no-reply", 1024, 720),
        preview =
        DesktopScreenPreview(TunnelSnapshot(TunnelStatus.RUNNING), { it.copy(reachability = TunnelReachability.NO_REPLY) }),
        expectedPower = VpnStatus.NO_REPLY,
    )

    @Test fun atlasTransitionsAtTheSameViewport() {
        val running = TunnelSnapshot(TunnelStatus.RUNNING)
        val cases = listOf(
            Triple("checking", VpnStatus.CHECKING, DesktopScreenPreview(running)),
            Triple("timeout", VpnStatus.NO_REPLY, DesktopScreenPreview(running, { it.copy(reachability = TunnelReachability.NO_REPLY) })),
            Triple("offline", VpnStatus.WAITING_NETWORK, DesktopScreenPreview(running, { it.copy(waitingForNetwork = true) })),
            Triple("stopping", VpnStatus.STOPPING, DesktopScreenPreview(TunnelSnapshot(TunnelStatus.STOPPING))),
            Triple(
                "stopFailed", VpnStatus.STOP_FAILED,
                DesktopScreenPreview(
                    TunnelSnapshot(
                        TunnelStatus.FAILED, failure = TunnelFailure.STOP_UNCONFIRMED
                    )
                )
            ),
        )
        for ((key, expected, state) in cases) {
            render(RenderTarget("atlas-profile-$key", 1440, 900), preview = state, expectedPower = expected)
        }
        render(
            RenderTarget("atlas-profile-folderSource", 1440, 900),
            state = sample().copy(selectedFolderId = "work"),
            preview = off,
        )
        val permission = "Windows не разрешила открыть сетевой адаптер VPN."
        render(
            RenderTarget("atlas-permission", 1440, 900),
            preview = DesktopScreenPreview(
                TunnelSnapshot(TunnelStatus.FAILED, permission, failure = TunnelFailure.TUN_PERMISSION),
                { it.copy(connectionError = ConnectionError(permission, "nl")) }
            ),
        )
    }

    @Test fun connectedNarrow() = render(RenderTarget("win-connected-1024", 1024, 720), preview = connected)

    @Test fun holdingWide() = render(RenderTarget("win-holding-wide", 1440, 900), withSkipped(), holding())

    @Test fun holdingNarrow() = render(RenderTarget("win-holding-1024", 1024, 720), withSkipped(), holding())

    @Test fun failedWide() = render(RenderTarget("win-error-wide", 1440, 900), preview = failed)

    @Test fun failedNarrow() = render(RenderTarget("win-error-1024", 1024, 720), preview = failed)

    @Test fun laptopShelfFitsTheDefaultNamesAndKeepsManualResizing() {
        val settings = WorkspacePaneSettings()
        val laptop = DesktopPaneWidths(1024.dp, settings)
        assertThat(laptop.library.value).isAtLeast(250f)
        assertThat((1024.dp - laptop.library - 10.dp - laptop.contentPadding * 2).value).isAtLeast(566f)
        laptop.resize(left = true, proposed = 218.dp)
        assertThat(DesktopPaneWidths(1024.dp, settings).library.value).isEqualTo(218f)
        assertThat(DesktopPaneWidths(1440.dp, settings).library.value).isEqualTo(218f)
    }

    @Test fun jumpToFailureOnSmallLaptop() =
        render(RenderTarget("win-error-explained", 1024, 720), preview = failed, revealFailure = true)

    @Test fun aConnectionFailureHidesSecretsInTheDetailsAndTheirCopy() {
        val raw = "dial tcp feed.test:443 · https://sample:private-marker@feed.test/list/private-marker"
        render(
            RenderTarget("win-error-details", 1024, 720),
            preview = DesktopScreenPreview(
                TunnelSnapshot(TunnelStatus.FAILED, raw),
                { it.copy(connectionError = ConnectionError("Ошибка запроса · token=private-marker")) }
            ),
            revealFailure = true,
            copyDetail = "dial tcp feed.test:443 · https://feed.test/***",
        )
    }

    /** The pair of the phone's proxy-connected-full: the same note under the config line. */
    @Test fun proxyConnected() = render(RenderTarget("win-proxy-connected-wide", 1440, 900), sample().copy(mode = "PROXY"), connected)

    @Test fun noConfigs() = render(RenderTarget("win-no-configs", 1280, 800), StoredState(), off)

    @Test fun rules() = render(RenderTarget("win-rules", 1440, 900), preview = off.copy(page = "ROUTES"))

    @Test fun journal() = render(RenderTarget("win-journal", 1440, 900), preview = connected.copy(page = "DIAGNOSTICS"))

    @Test fun settings() = render(RenderTarget("win-settings", 1440, 900), preview = off.copy(page = "SETTINGS"))

    @Test fun settingsNarrow() = render(RenderTarget("win-settings-1024", 1024, 720), preview = off.copy(page = "SETTINGS"))
}
