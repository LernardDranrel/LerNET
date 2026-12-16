package app.lernet.ui.home

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import app.lernet.R
import app.lernet.config.model.Group
import app.lernet.config.model.MemberOrder
import app.lernet.config.model.Profile
import app.lernet.config.model.ProfileSource
import app.lernet.config.repo.RouteOwners
import app.lernet.engine.ConnectionSnapshot
import app.lernet.engine.ConnectionState
import app.lernet.engine.RunMode
import app.lernet.engine.policy.FailoverAttempt
import app.lernet.engine.policy.FailoverReport
import app.lernet.engine.policy.TrafficBoundary
import app.lernet.engine.policy.TunnelReachability
import app.lernet.engine.policy.VpnStatus
import app.lernet.review.recordFrame
import app.lernet.ui.controls.CassetteReading
import app.lernet.ui.theme.LerNetTheme
import app.lernet.vpn.expert.AndroidVpnLockdown
import com.google.common.truth.Truth
import com.google.common.truth.Truth.assertThat
import java.io.File
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = Application::class, qualifiers = "w390dp-h844dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ConnectionHeroTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun lateMetadataStaysOnItsCassetteThroughoutBothDirectionsOfTravel() {
        data class Paper(val kind: String, val name: String, val detail: String, val country: String? = null)
        data class Frame(val name: String, val words: Set<String>, val flags: Set<String>, val top: Float)
        val basic = Paper("КОНФИГ", "До загрузки", "без папки")
        val studio = Group("studio", "Студия", listOf("a"))
        var group by mutableStateOf<Group?>(null)
        var name by mutableStateOf(basic.name)
        var country by mutableStateOf<String?>(null)
        var folder by mutableStateOf(false)
        val clock = rule.mainClock
        clock.autoAdvance = false
        rule.setContent {
            LerNetTheme {
                Box(Modifier.width(320.dp)) {
                    ProfileLine(
                        MountedProfile(
                            if (folder) group?.name else name,
                            group = group,
                            empty = false,
                            sourceId = if (folder) "folder/studio" else "profile/a",
                            folderSource = folder,
                            assignedCountry = if (folder) null else country,
                        ),
                        onChange = {},
                        reading = CassetteReading(activeExit = "Основной выход"),
                    )
                }
            }
        }
        fun frame(): Frame {
            val parts = rule.onAllNodes(hasAnyAncestor(hasTestTag("home_profile_line")), useUnmergedTree = true)
                .fetchSemanticsNodes()
            val nameplate = parts.single { it.config.getOrNull(SemanticsProperties.TestTag) == "home_profile_name" }
            val text = parts.flatMap { it.config.getOrNull(SemanticsProperties.Text).orEmpty().map { word -> word.text } }.toSet()
            val flags = parts.flatMap { it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() }
                .filter { it.startsWith("страна ") }.toSet()
            return Frame(nameplate.config[SemanticsProperties.Text].single().text, text, flags, nameplate.boundsInRoot.top)
        }
        val trace = StringBuilder("step\tclockMs\ttopPx\tkind\tname\tdetail\tflag\texchanging\n")
        fun check(step: String, shot: Frame, paper: Paper) {
            val report = Truth.assertWithMessage("$step @${clock.currentTime}ms: $shot")
            report.that(shot.name).isEqualTo(paper.name)
            report.that(shot.words).containsAtLeast(paper.kind, paper.detail)
            report.that(shot.flags).containsExactlyElementsIn(listOfNotNull(paper.country))
            trace.appendLine(
                listOf(
                    step, clock.currentTime, shot.top, paper.kind, paper.name, paper.detail,
                    paper.country.orEmpty(), "Смена…" in shot.words
                ).joinToString("\t")
            )
        }
        clock.advanceTimeBy(48)
        val rest = frame().also { check("initial", it, basic) }.top
        fun updateInPlace(previous: Paper, paper: Paper, change: () -> Unit) {
            rule.runOnIdle(change)
            var updated = false
            repeat(8) {
                clock.advanceTimeByFrame()
                val shot = frame()
                // A frame scheduled before the UI received the new metadata may still show
                // the entire old print. Once any new print appears it must stay on the carrier.
                if (!updated && shot.name == previous.name) {
                    check("before-update", shot, previous)
                } else {
                    check("in-place", shot, paper)
                    updated = true
                }
                assertThat(shot.top).isWithin(.5f).of(rest)
                assertThat(shot.words).doesNotContain("Смена…")
            }
            assertThat(updated).isTrue()
        }
        fun exchange(from: Paper, to: Paper, change: () -> Unit) {
            rule.runOnIdle(change)
            var incoming = false
            var sawMovingOld = false
            var sawMovingNew = false
            repeat(36) {
                clock.advanceTimeByFrame()
                val shot = frame()
                if (shot.name == from.name) {
                    assertThat(incoming).isFalse()
                    check("eject", shot, from)
                    sawMovingOld = sawMovingOld || shot.top < rest - 1f
                } else {
                    incoming = true
                    check("insert", shot, to)
                    sawMovingNew = sawMovingNew || shot.top < rest - 1f
                }
            }
            assertThat(sawMovingOld).isTrue()
            assertThat(sawMovingNew).isTrue()
            val mounted = frame()
            check("seated", mounted, to)
            assertThat(mounted.top).isWithin(.5f).of(rest)
            assertThat(mounted.words).doesNotContain("Смена…")
        }
        val loaded = Paper("КОНФИГ", "Studio A", "папка «Студия»", "страна конфига · DE")
        updateInPlace(basic, loaded) {
            group = studio
            name = loaded.name
            country = "DE"
        }
        val folderLabel = Paper("ПАПКА", "Студия", "По порядку")
        exchange(loaded, folderLabel) { folder = true }
        val revised = folderLabel.copy(name = "Монтажная", detail = "Стабильность")
        updateInPlace(folderLabel, revised) {
            group = studio.copy(
                name = revised.name,
                connection = studio.connection.copy(order = MemberOrder.STABILITY)
            )
        }
        exchange(revised, loaded.copy(detail = "папка «Монтажная»")) { folder = false }
        File("build/reports/ui/cassette-touch/late-label-frames.tsv").apply {
            parentFile?.mkdirs()
            writeText(trace.toString())
        }
    }

    @Test
    fun connectingPowerControlLetsUserCancelTheSession() {
        var toggles = 0
        rule.setContent {
            LerNetTheme {
                Box(Modifier.width(320.dp)) {
                    ConnectionHero(
                        HeroReading(VpnStatus.STARTING, status = "Подключение…"),
                        enabled = true,
                        onToggle = { toggles++ },
                    )
                }
            }
        }
        rule.onNodeWithContentDescription("Отключить").assertIsEnabled().performClick()
        rule.runOnIdle { assertThat(toggles).isEqualTo(1) }
    }

    @Test
    fun emptyProfileCannotStartConnection() {
        var toggles = 0
        rule.setContent {
            LerNetTheme {
                ConnectionHero(
                    HeroReading(VpnStatus.OFF, status = "Отключено"),
                    enabled = false,
                    onToggle = { toggles++ },
                )
            }
        }
        rule.onNodeWithContentDescription("Подключить").assertIsNotEnabled()
        rule.runOnIdle { assertThat(toggles).isEqualTo(0) }
    }

    @Test
    fun stoppingKeepsItsOwnStatusAndDoesNotAskForAProfile() {
        val status = VpnStatus.STOPPING
        rule.setContent {
            LerNetTheme {
                ConnectionHero(HeroReading(status, status = status.text), enabled = false, onToggle = {})
            }
        }
        rule.onNodeWithContentDescription(status.text).assertIsNotEnabled()
        rule.onNodeWithText(status.text).assertIsDisplayed()
        rule.onNodeWithText(rule.activity.getString(R.string.home_choose_before_connect)).assertDoesNotExist()
    }

    @Test
    fun confirmedTimeoutNamesTheFaultAndKeepsTheStopAction() {
        val snapshot = ConnectionSnapshot.idle().copy(state = ConnectionState.CONNECTED, reachability = TunnelReachability.NO_REPLY)
        var stopped = false
        rule.setContent {
            LerNetTheme {
                ConnectionHero(
                    HeroReading(snapshot.vpnStatus, status = snapshot.vpnStatus.text),
                    enabled = true,
                    onToggle = { stopped = true },
                )
            }
        }
        rule.onNodeWithText("Нет ответа через VPN").assertIsDisplayed()
        rule.onNodeWithContentDescription("Отключить").assertIsEnabled()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Нет ответа через VPN")).performClick()
        rule.runOnIdle { assertThat(stopped).isTrue() }
    }

    @Test
    fun mobileHomeShowsServerAndTunnelLatency() {
        var openedLibrary = 0
        var reachability by mutableStateOf(TunnelReachability.VERIFIED)
        var probeLatency by mutableStateOf<Long?>(147L)
        val profile = selectedProfile()
        rule.setContent {
            LerNetTheme {
                HomeScreen(
                    state = HomeUiState(
                        snapshot = ConnectionSnapshot.idle().copy(
                            state = ConnectionState.CONNECTED,
                            activeProfileId = profile.id,
                            serverTcpMs = 46,
                            reachability = reachability,
                        ),
                        activeProfile = profile,
                        profiles = listOf(profile),
                        engineAvailable = true,
                        probes = mapOf(
                            profile.id to ProfileProbe(tcpMs = 46, reachable = true, tunnelMs = probeLatency, tunnelChecked = true)
                        ),
                    ),
                    onIntent = {},
                    navigation = HomeNavigation(
                        HomeLibraryNavigation({ openedLibrary++ }),
                        onOpenSettings = {},
                        onOpenDiag = {},
                        onOpenExpert = {},
                    ),
                    readings = HomeReadings({}),
                )
            }
        }
        rule.onNodeWithContentDescription("Отключить").assertIsDisplayed()
        rule.onNodeWithTag("home_profile_change").performScrollTo().performTouchInput { click(center) }
        rule.runOnIdle { assertThat(openedLibrary).isEqualTo(1) }
        assertProfileFits(profile)
        // m1: one «Связь» card below the button; on a 844 dp screen it is reached by scrolling.
        rule.onNodeWithText("отвечает · 46 мс").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("работает · 147 мс").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Интернет через VPN").performScrollTo().assertIsDisplayed()
        captureMobileHome()
        rule.runOnIdle { reachability = TunnelReachability.UNCHECKED }
        rule.onNodeWithText("Проверяем соединение…").assertExists()
        rule.onNodeWithText("проверяем…").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("работает · 147 мс").assertDoesNotExist()
        rule.onNodeWithText("был ответ за 147 мс").performScrollTo().assertIsDisplayed()

        rule.runOnIdle { reachability = TunnelReachability.NO_REPLY }
        rule.onNodeWithText("Нет ответа через VPN").assertExists()
        rule.onNodeWithText("нет ответа").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("отвечает · 46 мс").assertIsDisplayed()
        rule.onNodeWithText("работает · 147 мс").assertDoesNotExist()
        rule.onNodeWithText("был ответ за 147 мс").performScrollTo().assertIsDisplayed()

        rule.runOnIdle {
            reachability = TunnelReachability.VERIFIED
            probeLatency = null
        }
        rule.onNodeWithText("Последняя проверка VPN").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("работает").assertIsDisplayed()
        rule.onNodeWithText("нет ответа").assertIsDisplayed()
    }

    @Test
    fun protectionFollowsActualModeAndRequiresSeparateAndroidEvidence() {
        val mode = RunMode.FULL_VPN
        val on = AndroidVpnLockdown.ENABLED
        val off = AndroidVpnLockdown.DISABLED
        Truth.assertThat(failoverBoundary(mode, on)).isEqualTo(TrafficBoundary.ANDROID_ON)
        Truth.assertThat(failoverBoundary(mode, off)).isEqualTo(
            TrafficBoundary.ANDROID_OFF
        )
        Truth.assertThat(failoverBoundary(RunMode.PROXY, on))
            .isEqualTo(TrafficBoundary.PROXY)
    }

    @Test
    fun allConfigsDownShowsWhatWasTriedAndWhetherLockdownIsKnown() {
        val profile = Profile(
            id = "selected", name = "Amsterdam", createdAtEpochMs = 0, updatedAtEpochMs = 0,
            source = ProfileSource.VLESS, selectedOutboundId = "main", outbounds = emptyList(),
            subscriptionUrl = null, lastRefreshEpochMs = null,
        )
        val now = System.currentTimeMillis()
        val report = FailoverReport(
            "Европа",
            listOf(
                FailoverAttempt("Frankfurt", "нет ответа · время истекло", now - 60_000),
                FailoverAttempt("Helsinki", "сервер отклонил соединение", now),
            ),
            "1 мин 10 с",
        )
        var mode by mutableStateOf(RunMode.FULL_VPN)
        rule.setContent {
            LerNetTheme {
                HomeScreen(
                    state = HomeUiState(
                        snapshot = ConnectionSnapshot.idle(mode).copy(
                            state = ConnectionState.RECONNECTING, activeProfileId = profile.id, tried = report,
                        ),
                        activeProfile = profile, profiles = listOf(profile), engineAvailable = true,
                        skippedRules = listOf("Блокнот на работе"),
                    ),
                    onIntent = {},
                    navigation = HomeNavigation(HomeLibraryNavigation({}), onOpenSettings = {}, onOpenDiag = {}),
                    readings = HomeReadings({}),
                )
            }
        }
        rule.onNodeWithText("Нет связи · ищем выход").assertExists()
        rule.onNodeWithText("Конфиг из другой папки").assertExists()
        rule.onNodeWithText("Выключить VPN").assertExists()
        // H7: one hint at a time in the attention zone; the skipped-conditions card folds behind «Ещё 1».
        rule.onNodeWithText("Ещё 1").performScrollTo().assertIsDisplayed().performClick()
        rule.onNodeWithText("Пропущенные условия").assertExists()
        rule.onNodeWithText("В папке «Европа» пока нет замены").assertExists()
        rule.onNodeWithText("Helsinki").assertExists()
        rule.onNodeWithText("Android не подтвердил блокировку", substring = true).assertExists()
        rule.onNodeWithText("трафик не уходит в обход", substring = true).assertDoesNotExist()
        val screenshot = File("build/reports/ui/mobile-home-all-configs-down.png")
        screenshot.parentFile?.mkdirs()
        rule.runOnIdle {
            val view = rule.activity.window.decorView
            val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            view.draw(Canvas(bitmap))
            recordFrame(screenshot.name, view)
            screenshot.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            bitmap.recycle()
        }
        rule.runOnIdle { mode = RunMode.PROXY }
        rule.onNodeWithText("Выключить прокси").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Выключить VPN").assertDoesNotExist()
        rule.onNodeWithText(TrafficBoundary.PROXY.description).assertExists()
        rule.onNodeWithText("Android не подтвердил блокировку", substring = true).assertDoesNotExist()
    }

    @Test
    fun routeShortcutOpensRunningProfilesGroupAndStandaloneProfile() {
        val selected = Profile(
            id = "selected",
            name = "Нидерланды",
            createdAtEpochMs = 0,
            updatedAtEpochMs = 0,
            source = ProfileSource.VLESS,
            selectedOutboundId = "main",
            outbounds = emptyList(),
            subscriptionUrl = null,
            lastRefreshEpochMs = null,
        )
        val running = selected.copy(id = "running", name = "Германия")
        val group = Group(id = "folder", name = "Европа", profileIds = listOf(running.id))
        val connected = HomeUiState(
            snapshot = ConnectionSnapshot.idle().copy(
                state = ConnectionState.CONNECTED,
                activeProfileId = running.id,
            ),
            activeProfile = selected,
            profiles = listOf(selected, running),
            groups = listOf(group),
        )
        assertThat(homeRouteOwnerId(connected)).isEqualTo(RouteOwners.group(group.id))
        assertThat(homeRouteOwnerId(connected.copy(groups = emptyList()))).isEqualTo(running.id)
        assertThat(homeRouteOwnerId(connected.copy(snapshot = ConnectionSnapshot.idle()))).isEqualTo(selected.id)
    }

    private fun assertProfileFits(profile: Profile) {
        rule.onNodeWithTag("home_profile_name", useUnmergedTree = true).assertTextEquals(profile.name).assertIsDisplayed()
        for (tag in listOf("home_profile_line", "source_telemetry")) {
            val words = rule.onAllNodes(
                hasText(profile.name) and hasAnyAncestor(hasTestTag(tag)),
                useUnmergedTree = true
            ).fetchSemanticsNodes()
            assertThat(words).isNotEmpty()
            for (word in words) {
                val layout = mutableListOf<TextLayoutResult>()
                rule.runOnIdle { word.config[SemanticsActions.GetTextLayoutResult].action!!.invoke(layout) }
                val text = layout.single()
                assertThat(text.getLineEnd(text.lineCount - 1)).isEqualTo(profile.name.length)
                assertThat(text.isLineEllipsized(text.lineCount - 1)).isFalse()
            }
        }
    }

    private fun captureMobileHome() {
        val screenshot = File("build/reports/ui/mobile-home.png")
        screenshot.parentFile?.mkdirs()
        rule.runOnIdle {
            val view = rule.activity.window.decorView
            val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            view.draw(Canvas(bitmap))
            recordFrame(screenshot.name, view)
            screenshot.outputStream().use {
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
            }
            bitmap.recycle()
        }
    }

    private fun selectedProfile(): Profile = Profile(
        id = "selected",
        name = "Amsterdam · основной",
        createdAtEpochMs = 0,
        updatedAtEpochMs = 0,
        source = ProfileSource.VLESS,
        selectedOutboundId = "main",
        outbounds = emptyList(),
        subscriptionUrl = null,
        lastRefreshEpochMs = null,
    )
}
