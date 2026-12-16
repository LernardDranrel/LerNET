package app.lernet.ui.routes

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.inspector.WindowInspector
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.Density
import app.lernet.R
import app.lernet.review.recordFrame
import app.lernet.routing.ConditionBlock
import app.lernet.routing.ConditionCodec
import app.lernet.routing.ConditionKind
import app.lernet.routing.ConnectionNetworkSelector
import app.lernet.routing.MatchJoin
import app.lernet.routing.RouteAction
import app.lernet.routing.RoutePlatform
import app.lernet.routing.RuleConditions
import app.lernet.routing.RuleMatch
import app.lernet.routing.RuleNode
import app.lernet.routing.policy.BoardPacketPreview
import app.lernet.routing.policy.NetworkPolicy
import app.lernet.routing.policy.PolicyCanvasPoint
import app.lernet.routing.policy.PolicyChannel
import app.lernet.routing.policy.PolicyInventory
import app.lernet.routing.policy.PolicyNode
import app.lernet.routing.policy.PolicyRoutePreview
import app.lernet.routing.policy.PolicyScope
import app.lernet.routing.policy.PolicyTarget
import app.lernet.routing.policy.PolicyTree
import app.lernet.routing.policy.VpnEntryDecision
import app.lernet.routing.policy.VpnEntryRules
import app.lernet.ui.controls.DestinationCountry
import app.lernet.ui.controls.InstrumentCommand
import app.lernet.ui.controls.InstrumentDialog
import app.lernet.ui.controls.PcbLibraryRevision
import app.lernet.ui.controls.PcbPacketDialog
import app.lernet.ui.controls.PcbProbeCatalog
import app.lernet.ui.controls.PcbProbeMemory
import app.lernet.ui.controls.PcbProbeReadout
import app.lernet.ui.controls.PcbProbeResult
import app.lernet.ui.controls.RouteCountryEditor
import app.lernet.ui.controls.RoutePatternEditor
import app.lernet.ui.controls.RouteValueEditor
import app.lernet.ui.controls.packetOwners
import app.lernet.ui.settings.AppsThroughVpnScreen
import app.lernet.ui.settings.DeviceApp
import app.lernet.ui.theme.LerNetTheme
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CancellationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@GraphicsMode(GraphicsMode.Mode.NATIVE)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = Application::class, qualifiers = "w320dp-h700dp-mdpi")
class RouteValueInteractionTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()
    private fun capture(name: String) {
        ui.waitForIdle()
        ui.runOnUiThread {
            val activity = ui.activity.window.decorView
            val view = WindowInspector.getGlobalWindowViews().last {
                it !== activity && it.isShown && it.width > 0 && it.height > 0
            }
            val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            try {
                view.draw(Canvas(bitmap))
                recordFrame(name, view)
                check((0 until bitmap.height step 12).any { bitmap.getPixel(bitmap.width / 2, it) ushr 24 != 0 })
                val folder = File("build/reports/ui/routes").apply { mkdirs() }
                folder.resolve("$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            } finally {
                bitmap.recycle()
            }
        }
    }

    private fun content(scale: Float = 1f, body: @Composable () -> Unit) {
        ui.setContent {
            CompositionLocalProvider(LocalDensity provides Density(1f, scale)) {
                LerNetTheme { Surface { Column(Modifier.verticalScroll(rememberScrollState())) { body() } } }
            }
        }
    }

    private fun tag(value: String) = ui.onNodeWithTag(value)
    private fun action(id: String) = tag(id).fetchSemanticsNode().config[SemanticsActions.OnClick].action!!
    private fun click(value: String) = tag(value).performScrollTo().performClick()
    private fun number(label: String, input: String) {
        ui.onNode(hasContentDescription(label) and hasSetTextAction()).performScrollTo().performTextReplacement(input)
    }

    @Test
    fun aBranchWithTheSameLabelStaysBoundToTheCurrentPolicy() {
        val rule = PolicyNode("desk", title = "Приложения", target = PolicyTarget.Block)
        val tree = PolicyTree(PolicyScope.Device, listOf(rule))
        val catalog = PcbProbeCatalog(tree)
        val index = RuleBranchIndex(tree.nodes)
        val selected = mutableListOf<Pair<Int, String?>>()
        var revision by mutableStateOf(1)
        ui.setContent {
            LerNetTheme {
                val shown = revision
                RuleBranchWorkspace(
                    "device", "Устройство", index, rememberBranchNavigation("device", BranchView.LIST),
                    inactive = emptySet(), targetLabel = { "Блок" }, canAdd = { true }, onAdd = {},
                    onEdit = { selected += shown to it?.id }, nodeMenu = { _, _ -> }, overlayOpen = false,
                    compilePacket = { error("Unrequested test") }, catalog = catalog, onHelp = {},
                    header = { _, _, _ -> Text("Редакция $shown") },
                    board = { _, _ -> error("Expected list") },
                )
            }
        }
        tag("branch-row:desk").assertIsDisplayed()
        ui.runOnIdle { revision = 2 }
        ui.onNodeWithText("Редакция 2").assertIsDisplayed()
        tag("branch-row:desk").performClick()
        ui.runOnIdle { assertEquals(listOf(2 to "desk"), selected) }
    }

    @Test fun anImportedExceptionCanChangeSignAndUnknownTransportCanBeRemovedAtLargeType() {
        var block by mutableStateOf(ConditionBlock(ConditionKind.NETWORK, listOf("!udp", "gre")))
        content(1.5f) {
            InstrumentDialog({}, title = { Text("Транспорт") }, text = {
                Column(Modifier.verticalScroll(rememberScrollState())) { RouteValueEditor(block) { block = it } }
            }, confirmButton = { InstrumentCommand({}) { Text("Готово") } })
        }
        tag("route_network_except_udp").assertIsSelected()
        tag("route_network_udp").assertIsNotSelected()
        click("route_remove_1")
        ui.runOnIdle { assertEquals(listOf("!udp"), block.values) }
        click("route_network_udp")
        tag("route_network_except_udp").assertIsNotSelected()
        tag("route_network_udp").assertIsSelected()
        ui.runOnIdle { assertEquals(listOf("udp"), block.values) }
        click("route_network_except_udp")
        click("route_network_except_tcp")
        ui.onNodeWithText("Через «ИЛИ» подойдут все три транспорта").performScrollTo().assertIsDisplayed()
        capture("android-transport-except-150")
        click("route_network_except_udp")
        ui.runOnIdle { assertEquals(listOf("!tcp"), block.values) }
        click("route_network_tcp")
        ui.runOnIdle { assertEquals(listOf("tcp"), block.values) }
    }

    @Test fun stepsRejectReversedPortRangeAndKeepAnExplicitException() {
        var value by mutableStateOf(ConditionBlock(ConditionKind.PORT))
        content(1.35f) { RouteValueEditor(value) { value = it } }
        click("route_value_add")
        tag("route_value_accept").assertIsNotEnabled()
        click("route_port_443")
        click("route_port_range_true")
        number("До включительно", "80")
        tag("route_value_accept").assertIsNotEnabled()
        ui.onNodeWithText("Верхняя граница меньше нижней").performScrollTo().assertIsDisplayed()
        capture("ports-invalid-320-large")
        number("От", "0")
        tag("route_value_accept").assertIsNotEnabled()
        number("От", "53")
        click("route_exclude_true")
        tag("route_value_accept").performClick()
        ui.runOnIdle { assertEquals(listOf("!53:80"), value.values) }
        click("route_value_0")
        click("route_exclude_false")
        click("route_port_range_false")
        click("route_port_443")
        tag("route_value_accept").performClick()
        ui.runOnIdle { assertEquals(listOf("443"), value.values) }
        click("route_remove_0")
        ui.runOnIdle { assertTrue(value.values.isEmpty()) }
    }

    @Test fun prefixNormalizesMaskAndNeverDropsInvalidBatchLineOrExclusion() {
        var value by mutableStateOf(ConditionBlock(ConditionKind.CIDR))
        content { RouteValueEditor(value) { value = it } }
        click("route_value_add")
        tag("host_address").performTextReplacement("!2001:db8:1::42/48")
        tag("route_prefix_normalized").performScrollTo().assertTextContains("2001:db8:1::/48", substring = true)
        capture("prefix-v6-320")
        tag("route_value_accept").performClick()
        ui.runOnIdle { assertEquals(listOf("!2001:db8:1::/48"), value.values) }
        click("route_prefix_batch")
        tag("route_prefix_values").performTextReplacement("192.0.2.7/24\ninvalid.test\n198.51.100.1")
        tag("route_batch_accept").assertIsNotEnabled()
        ui.onNodeWithText("Проверьте запись №2", substring = true).assertExists()
        val field = tag("route_prefix_values")
        field.performTextReplacement("010.0.2.7/24")
        tag("route_batch_accept").assertIsNotEnabled()
        ui.onNodeWithText("уберите ведущие нули", substring = true).assertExists()
        field.performTextReplacement("!2001:db8:1::1/48")
        tag("route_batch_duplicates").performScrollTo().assertTextContains("Повторов · 1")
        tag("route_batch_accept").assertIsNotEnabled()
        field.performTextReplacement("192.0.2.7/24\n192.0.2.0/24\n198.51.100.1\n!2001:db8:1::1/48")
        tag("route_batch_duplicates").performScrollTo().assertTextContains("Повторов · 2")
        ui.onNodeWithText("Будет добавлено · 2").assertExists()
        ui.onNodeWithText("192.0.2.0/24").assertExists()
        capture("android-prefix-batch-review")
        tag("route_batch_accept").performClick()
        ui.runOnIdle { assertEquals(listOf("!2001:db8:1::/48", "192.0.2.0/24", "198.51.100.1/32"), value.values) }
    }

    @Test fun anExclusionExampleIsLocalToOneBlockAndAClosedProposalCannotChangeIt() {
        val ports = ConditionBlock(ConditionKind.PORT, listOf("!443", "!80"))
        var conditions by mutableStateOf(RuleConditions(blocks = listOf(ports)))
        val changes = mutableListOf<RuleConditions>()
        content(1.25f) {
            InstrumentDialog({}, title = { Text("Условия правила") }, text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    ConditionsComposer(conditions, {
                        changes.add(it)
                        conditions = it
                    })
                }
            }, confirmButton = { InstrumentCommand({}) { Text("Готово") } })
        }
        tag("condition-warning-0").performScrollTo().assertTextContains("Порт 443", substring = true)
        tag("condition-split-0").performScrollTo().assertIsDisplayed()
        capture("android-route-exclusions")
        click("condition-split-0")
        tag("condition-split-example").performScrollTo().assertTextContains("Порт 443 больше не подойдёт.")
        capture("android-route-exclusions-review")
        val cancel = action("condition-split-cancel")
        val stale = action("condition-split-accept")
        ui.runOnIdle {
            cancel()
            stale()
            assertTrue(changes.isEmpty())
            assertEquals(MatchJoin.OR, conditions.join)
            assertEquals(listOf(ports), conditions.blocks)
        }
        click("condition-split-0")
        val accept = action("condition-split-accept")
        ui.runOnIdle {
            stale()
            accept()
            accept()
            assertEquals(1, changes.size)
            assertEquals(MatchJoin.AND, conditions.join)
            assertEquals(listOf("!443", "!80"), conditions.blocks.map { it.values.single() })
        }
    }

    @Test fun domainMaskIsExplicitAndARejectedPasteCannotBeLostOnTheOuterDoneKey() {
        var conditions by mutableStateOf(RuleConditions(blocks = listOf(ConditionBlock(ConditionKind.DOMAIN))))
        content(1.35f) { ConditionsComposer(conditions, { conditions = it }) }
        click("pattern_add")
        val field = tag("pattern_input")
        field.performTextReplacement("first.site\nhttps://ignored.example/path\nlast.site")
        tag("pattern_issue").performScrollTo().assertTextContains("Строка 2", substring = true)
        tag("pattern_apply").assertIsNotEnabled()
        capture("android-domains-invalid")
        tag("pattern_cancel").performClick()
        ui.runOnIdle { assertTrue(conditions.blocks.single().values.isEmpty()) }
        click("pattern_add")
        field.performTextReplacement("https://person:token@Пример.РФ:443/box?private")
        click("pattern_host")
        click("pattern_suffix_true")
        tag("pattern_summary").performScrollTo().assertTextContains("xn--e1afmkfd.xn--p1ai и всех поддоменов")
        tag("pattern_idn").performScrollTo().assertTextContains("*.пример.рф")
        capture("android-domain-suffix")
        tag("pattern_apply").performClick()
        ui.runOnIdle { assertEquals(listOf("*.xn--e1afmkfd.xn--p1ai"), conditions.blocks.single().values) }
        click("pattern_value_0")
        click("pattern_suffix_false")
        click("pattern_except_true")
        tag("pattern_apply").performClick()
        ui.runOnIdle { assertEquals(listOf("!xn--e1afmkfd.xn--p1ai"), conditions.blocks.single().values) }
        click("pattern_add")
        field.performTextReplacement("пример.рф")
        tag("pattern_apply").assertIsNotEnabled()
        field.performTextReplacement("!two.example")
        tag("pattern_apply").performClick()
        click("condition-split-0")
        capture("android-domain-exclusions")
        tag("condition-split-cancel").performClick()
        ui.runOnIdle { assertEquals(1, conditions.blocks.size) }
        click("condition-split-0")
        tag("condition-split-accept").performClick()
        ui.runOnIdle {
            assertEquals(MatchJoin.AND, conditions.join)
            assertEquals(2, conditions.blocks.size)
            assertEquals(listOf("!two.example"), conditions.blocks.last().values)
        }
    }

    @Test fun largeListsCanFindAndCorrectTheLastHostWithoutRenderingEveryValueOrChangingItsNeighbours() {
        val batch = List(600) { "app$it.example" }
        var value by mutableStateOf(ConditionBlock(ConditionKind.DOMAIN, batch))
        content { RoutePatternEditor(value) { value = it } }
        tag("pattern_value_599").assertDoesNotExist()
        click("pattern_more")
        tag("pattern_search").performTextReplacement("app599")
        capture("android-domain-600")
        tag("pattern_value_599").performClick()
        tag("pattern_input").performTextReplacement("first.example")
        tag("pattern_apply").assertIsEnabled()
        tag("pattern_input").performTextReplacement("!*.archive.example")
        tag("pattern_apply").performClick()
        ui.runOnIdle { assertEquals(batch.dropLast(1) + "!*.archive.example", value.values) }
        click("pattern_more")
        tag("pattern_search").performTextReplacement("archive")
        tag("pattern_remove_599").performClick()
        ui.onNodeWithText("Нет совпадений").assertIsDisplayed()
        tag("pattern_close").performClick()
        ui.runOnIdle { assertEquals(batch.dropLast(1), value.values) }
    }

    @Test fun pagingACompoundConditionAndEditingAnApplicationNeverUpdatesAnAdjacentBlock() {
        var conditions by mutableStateOf(
            RuleConditions(
                blocks = List(35) {
                    ConditionBlock(ConditionKind.APP, listOf("org.example.app$it"))
                }
            )
        )
        content(1.15f) { ConditionsComposer(conditions, { conditions = it }) }
        click("condition-next")
        tag("pattern_value_0").assertTextContains("org.example.app1")
        click("condition-back")
        tag("condition-contacts").performScrollToNode(hasTestTag("condition-contact-34"))
        tag("condition-contact-34").performClick()
        tag("condition-index").performScrollTo().assertTextContains("Блок 35 из 35")
        click("pattern_value_0")
        tag("pattern_input").performTextReplacement("wrong..package")
        tag("pattern_apply").assertIsNotEnabled()
        tag("pattern_input").performTextReplacement("org.example.fixed")
        tag("pattern_apply").performClick()
        click("condition-join-AND")
        ui.runOnIdle {
            assertEquals(listOf("org.example.fixed"), conditions.blocks.last().values)
            assertEquals(listOf("org.example.app33"), conditions.blocks[33].values)
            assertEquals(MatchJoin.AND, conditions.join)
        }
    }

    @Test fun delayedDomainActionsCannotReplaceOrApproveAnotherDraft() {
        val domain = ConditionBlock(ConditionKind.DOMAIN)
        val changes = mutableListOf<ConditionBlock>()
        content(1.25f) { RoutePatternEditor(domain, changes::add) }
        click("pattern_add")
        val field = tag("pattern_input")
        field.performTextReplacement("https://old.example/path")
        val extract = action("pattern_host")
        val type = field.fetchSemanticsNode().config[SemanticsActions.SetText].action!!
        ui.runOnIdle {
            type(androidx.compose.ui.text.AnnotatedString("new.example"))
            extract()
        }
        tag("pattern_summary").performScrollTo().assertTextContains("new.example")
        val approveExact = action("pattern_apply")
        val includeChildren = action("pattern_suffix_true")
        ui.runOnIdle {
            includeChildren()
            approveExact()
            assertTrue(changes.isEmpty())
        }
        tag("pattern_summary").performScrollTo().assertTextContains("new.example и всех поддоменов")
        val wildcard = action("pattern_apply")
        ui.runOnIdle {
            approveExact()
            wildcard()
            wildcard()
            assertEquals(listOf(listOf("*.new.example")), changes.map { it.values })
        }
    }

    @Test fun countriesSeparateAnObservedFactFromRuleSelectionAndRespectCaseAndExclusions() {
        var block by mutableStateOf(ConditionBlock(ConditionKind.GEOIP, listOf("DE", "!private")))
        var country by mutableStateOf<String?>("NL")
        content(1.25f) {
            RouteCountryEditor(block) { block = it }
            DestinationCountry(country) { country = it }
        }
        click("country_open")
        val query = tag("country_query")
        query.performTextReplacement("no match here")
        ui.onNodeWithText("Нет такой страны в базе IP").assertIsDisplayed()
        query.performTextReplacement("Germany")
        val select = action("country_item_de")
        val cancel = action("country_cancel")
        val stale = action("country_apply")
        ui.runOnIdle {
            select()
            stale()
            cancel()
            stale()
        }
        ui.runOnIdle { assertEquals(listOf("DE", "!private"), block.values) }
        click("country_open")
        tag("country_mode_EXCLUDE").performClick()
        query.performTextReplacement("Германия")
        tag("country_item_de").performClick()
        capture("android-rule-country")
        tag("country_mode_INCLUDE").performClick()
        query.performTextReplacement("США")
        tag("country_item_us").performClick()
        tag("country_apply").performClick()
        ui.runOnIdle { assertEquals(listOf("!private", "!de", "us"), block.values) }
        click("country_value_0")
        tag("country_item_private").performClick()
        tag("country_apply").performClick()
        ui.runOnIdle { assertEquals(listOf("!de", "us", "private"), block.values) }
        click("country_remove_2")
        click("country_fact")
        val clear = action("country_clear")
        val back = action("country_back")
        ui.runOnIdle {
            back()
            clear()
        }
        ui.runOnIdle { assertEquals("NL", country) }
        click("country_fact")
        tag("country_mode_EXCLUDE").assertDoesNotExist()
        query.performTextReplacement("КНР")
        tag("country_item_cn").performClick()
        ui.runOnIdle { assertEquals("CN", country) }
        click("country_fact")
        tag("country_clear").performClick()
        ui.runOnIdle {
            assertNull(country)
            assertEquals(listOf("!de", "us"), block.values)
        }
    }

    @Test fun anUnlistedAppCanBeReviewedAndTakenOutWithoutLosingItsNeighbour() {
        val listed = ui.activity.packageName
        val missing = "org.example.notes"
        val initial = listOf("!$listed", missing)
        var selected by mutableStateOf(initial)
        content(1.35f) { AppSelectionField(selected) { selected = it } }
        click("route_app_pick")
        ui.waitUntil(6000) { ui.onAllNodesWithTag("route_app_$listed").fetchSemanticsNodes().isNotEmpty() }
        tag("route_app_selected").assertIsDisplayed().performClick()
        val entry = tag("route_app_$missing")
        entry.assertIsDisplayed().assertIsOn().assertTextContains(ui.activity.getString(R.string.apps_missing))
        val before = entry.fetchSemanticsNode().boundsInWindow
        capture("android-rule-app-missing")
        entry.performTouchInput { click(center) }
        entry.assertIsOff()
        assertEquals(before, entry.fetchSemanticsNode().boundsInWindow)
        tag("route_app_$listed").assertIsOn().assertTextContains(ui.activity.getString(R.string.rule_except_app))
        tag("route_app_apply").performClick()
        ui.runOnIdle { assertEquals(listOf("!$listed"), selected) }
    }

    @Test fun anInterruptedAppReadCanBeRetriedWithoutClosingSettings() {
        val id = "org.example.notes"
        val calls = AtomicInteger()
        ui.setContent {
            LerNetTheme {
                AppsThroughVpnScreen(setOf(id), { error("Unexpected edit") }, {}) {
                    if (calls.incrementAndGet() == 1) throw CancellationException("Only the app lookup stopped")
                    listOf(DeviceApp("Заметки", id, false))
                }
            }
        }
        ui.waitUntil(5000) { ui.onAllNodesWithTag("apps_retry").fetchSemanticsNodes().isNotEmpty() }
        tag("apps_retry").performScrollTo().performClick()
        ui.waitUntil(5000) { ui.onAllNodesWithText("Заметки").fetchSemanticsNodes().isNotEmpty() }
        tag("app_$id").assertIsOff()
        tag("apps_retry").assertDoesNotExist()
        ui.runOnIdle { assertEquals(2, calls.get()) }
    }

    @Test fun anAppRuleKeepsItsDraftAndSearchWhenPermissionReturns() {
        val notes = "org.example.notes"
        val calls = AtomicInteger()
        val accepted = mutableListOf<List<String>>()
        content(1.35f) {
            InstalledAppDialog(listOf("!$notes"), single = false, onChange = { accepted += it }, onDismiss = {}) {
                if (calls.incrementAndGet() == 1) throw SecurityException("No list yet")
                listOf(InstalledApp("Заметки", notes), InstalledApp("Браузер", "org.example.browser"))
            }
        }
        ui.waitUntil(6000) { ui.onAllNodesWithTag("route_app_retry").fetchSemanticsNodes().isNotEmpty() }
        val row = tag("route_app_$notes")
        tag("route_app_search").performTextReplacement("notes")
        row.assertIsOn().assertTextContains(ui.activity.getString(R.string.rule_apps_saved))
        row.performClick()
        capture("android-rule-app-locked")
        tag("route_app_retry").performScrollTo().performClick()
        ui.waitUntil(6000) { ui.onAllNodesWithText("Заметки").fetchSemanticsNodes().isNotEmpty() }
        tag("route_app_retry").assertDoesNotExist()
        tag("route_app_org.example.browser").assertDoesNotExist()
        row.assertIsOff()
        capture("android-rule-app-recovered")
        tag("route_app_apply").performClick()
        ui.runOnIdle {
            assertEquals(2, calls.get())
            assertEquals(listOf(emptyList<String>()), accepted)
        }
    }

    @Test
    @Config(qualifiers = "w670dp-h320dp-land-mdpi")
    fun aSingleSimulationAppCanBeChangedInLandscape() {
        val name = "org.example.notes"
        val accepted = mutableListOf<List<String>>()
        content(1.5f) {
            InstalledAppDialog(listOf("org.other.saved"), single = true, onChange = { accepted += it }, onDismiss = {}) {
                listOf(InstalledApp("Заметки", name))
            }
        }
        ui.waitUntil(6000) { ui.onAllNodesWithTag("route_app_rows").fetchSemanticsNodes().isNotEmpty() }
        tag("route_app_search").performTextReplacement("Заметки")
        tag("route_app_selected").assertDoesNotExist()
        tag("route_app_$name").performScrollTo().assertIsDisplayed().performTouchInput { click(center) }
        tag("route_app_apply").assertIsDisplayed()
        capture("android-rule-app-landscape")
        tag("route_app_apply").performTouchInput { click(center) }
        ui.runOnIdle { assertEquals(listOf(listOf(name)), accepted) }
    }

    @Test fun installedAppSelectionCannotCreateBothSignsAndCancelLeavesTheOriginalBlockIntact() {
        val id = ui.activity.packageName
        var selected by mutableStateOf(listOf("!" + id, "org.spare.app"))
        content { AppSelectionField(selected) { selected = it } }
        fun pick() {
            click("route_app_pick")
            tag("route_app_search").performTextReplacement(id)
            ui.waitUntil(6000) { ui.onAllNodesWithTag("route_app_" + id).fetchSemanticsNodes().isNotEmpty() }
        }
        val app = tag("route_app_" + id)
        pick()
        app.assertIsOn()
        val before = app.fetchSemanticsNode().boundsInWindow
        capture("android-rule-app")
        app.performClick().assertIsOff().assertTextContains(ui.activity.getString(R.string.rule_app_removed))
        assertEquals(before, app.fetchSemanticsNode().boundsInWindow)
        tag("route_app_cancel").performClick()
        ui.runOnIdle { assertEquals(listOf("!" + id, "org.spare.app"), selected) }
        pick()
        app.performClick().performClick().assertTextContains(ui.activity.getString(R.string.rule_app_included))
        tag("route_app_apply").performClick()
        ui.runOnIdle { assertEquals(listOf("org.spare.app", id), selected) }
    }

    @Test fun aDisappearingConnectionChoiceCannotTurnIntoAProbeFromAnUnspecifiedNetwork() {
        val wifi = ConnectionNetworkSelector("wifi", ssid = "Офис")
        val branch = PolicyNode(
            "office",
            conditions = RuleConditions(
                blocks = listOf(
                    ConditionBlock(ConditionKind.CONNECTION_NETWORK, connection = wifi)
                )
            ),
            target = PolicyTarget.Direct
        )
        var tree by mutableStateOf(PolicyTree(PolicyScope.Device, listOf(branch), defaultTarget = PolicyTarget.Block))
        var sent = 0
        val memory = PcbProbeMemory()
        content(1.25f) {
            val catalog = PcbProbeCatalog(tree)
            PcbPacketDialog(catalog.networks, {
                BoardPacketPreview.vpn(
                    listOf(RuleNode("else", null, true, 0, RuleMatch(), RouteAction.BLOCK)),
                    PolicyScope.Device, RoutePlatform.ANDROID
                )
            }, { sent++ }, {}, memory, catalog = catalog)
        }
        tag("pcb-probe-destination").performTextReplacement("docs.example")
        click("pcb-probe-options")
        click("pcb-probe-network")
        ui.onNode(hasText("Wi-Fi · Офис") and hasAnyAncestor(hasTestTag("choice_list"))).performClick()
        ui.runOnIdle { tree = tree.copy(nodes = emptyList()) }
        tag("pcb-probe-run").assertIsNotEnabled()
        ui.onNodeWithText("В правилах больше нет сети «Wi-Fi · Офис».").performScrollTo().assertIsDisplayed()
        capture("android-packet-stale-network")
        val keys = listOf("", "tcp", "udp", "icmp").map { tag("pcb-probe-transport-" + it) }
        keys.last().performScrollTo()
        val areas = keys.map { it.assertIsDisplayed().fetchSemanticsNode().boundsInRoot }
        assertTrue("No horizontal scrolling is needed for transport", areas.all { it.width >= 48f })
        assertEquals(areas[0].left, areas[2].left, 1f)
        assertTrue(areas[0].bottom <= areas[2].top + 1f)
        keys[1].performTouchInput { click(center) }
        keys[1].assertIsSelected()
        keys[3].performTouchInput { click(center) }
        keys[3].assertIsSelected()
        keys[0].performClick()
        capture("android-packet-transport-grid")
        ui.runOnIdle { assertEquals(0, sent) }
        click("pcb-network-stale")
        tag("pcb-probe-destination").assertTextContains("docs.example")
        tag("pcb-probe-run").assertIsEnabled().performClick()
        ui.waitUntil(8_000) { sent == 1 }
        tag("pcb-network-stale").assertDoesNotExist()
    }

    @Test fun aChangedChannelNeverPublishesTheOldResultAndARepositionKeepsTheComparison() {
        val scope = PolicyScope.Device
        val tree = PolicyTree(scope, defaultTarget = PolicyTarget.Channel("link"))
        val channel = PolicyChannel("link", "Касса", scope, PolicyTarget.Profile("one"))
        val original = NetworkPolicy(device = tree, channels = listOf(channel))
        val moved = original.copy(device = tree.copy(positions = mapOf("root" to PolicyCanvasPoint(100f, 20f))))
        val changed = moved.copy(channels = listOf(channel.copy(target = PolicyTarget.Profile("two"))))
        val generation = PcbLibraryRevision()
        fun catalog(policy: NetworkPolicy) = PcbProbeCatalog(
            policy.device, policy, generation,
            profiles = mapOf("one" to "Север", "two" to "Юг")
        )
        assertEquals(catalog(original).revision, catalog(moved).revision)
        assertNotEquals(catalog(original).revision, catalog(changed).revision)
        assertNotEquals(catalog(original).revision, PcbProbeCatalog(tree, original, PcbLibraryRevision()).revision)
        var policy by mutableStateOf(original)
        val entered = CountDownLatch(1)
        val proceed = CountDownLatch(1)
        val history = PcbProbeMemory()
        var published: PolicyRoutePreview? = null
        content {
            val current = policy
            PcbPacketDialog(emptyList(), {
                entered.countDown()
                check(proceed.await(8, TimeUnit.SECONDS))
                BoardPacketPreview.expert(current, scope, PolicyInventory(setOf("one", "two"), emptyMap()), RoutePlatform.ANDROID)
            }, { published = it }, {}, history, catalog = catalog(current))
        }
        try {
            tag("pcb-probe-destination").performTextReplacement("docs.example\nnews.example")
            tag("pcb-probe-run").performClick()
            ui.waitUntil(5_000) { entered.count == 0L }
            ui.runOnIdle { policy = changed }
            ui.waitForIdle()
        } finally {
            proceed.countDown()
        }
        ui.waitUntil(8_000) { ui.onAllNodesWithTag("pcb-probe-stale").fetchSemanticsNodes().isNotEmpty() }
        tag("pcb-probe-destination").assertTextContains("docs.example", substring = true)
        tag("pcb-probe-run").performClick()
        ui.waitUntil(8_000) { ui.onAllNodesWithTag("pcb-series-summary").fetchSemanticsNodes().isNotEmpty() }
        tag("pcb-series-row-0").assertTextContains("Канал «Касса» → Кассета «Юг»", substring = true)
        capture("packet-series-names")
        ui.runOnIdle { policy = original }
        tag("pcb-series-row-0").assertDoesNotExist()
        tag("pcb-probe-stale").assertExists()
        tag("pcb-probe-run").performClick()
        ui.waitUntil(8_000) { ui.onAllNodesWithTag("pcb-series-summary").fetchSemanticsNodes().isNotEmpty() }
        ui.runOnIdle { policy = moved }
        tag("pcb-series-row-0").assertTextContains("Было · Выход · Канал «Касса» → Кассета «Юг»")
        tag("pcb-series-row-0").assertTextContains("Кассета «Север»", substring = true)
        assertNull(published)
        tag("pcb-series-row-0").performClick()
        assertEquals(PolicyTarget.Profile("one"), published?.target?.target)
    }

    @Test fun changingTheVpnListInvalidatesTheAnswerButKeepsTheTestAndItsComparison() {
        val tree = PolicyTree(PolicyScope.Device)
        val app = "org.example.mail"
        val exceptions = mutableStateOf(listOf(app))
        val rules = listOf(RuleNode("tail", null, true, 0, RuleMatch(), RouteAction.BLOCK))
        val preview = mutableStateOf<PolicyRoutePreview?>(null)
        val memory = PcbProbeMemory()
        content(1.25f) {
            val catalog = PcbProbeCatalog(tree, vpn = VpnEntryRules(RoutePlatform.ANDROID, exceptions.value))
            if (preview.value == null) {
                PcbPacketDialog(emptyList(), {
                    BoardPacketPreview.vpn(rules, PolicyScope.Device, RoutePlatform.ANDROID)
                }, { preview.value = it }, {}, memory, RoutePlatform.ANDROID, catalog = catalog)
            } else {
                PcbProbeReadout(
                    PcbProbeResult(requireNotNull(preview.value), 1), catalog = catalog,
                    onClear = { preview.value = null }
                )
            }
        }
        tag("pcb-probe-destination").performTextReplacement("docs.example:443")
        click("pcb-probe-options")
        tag("pcb-probe-owner").performScrollTo().performTextReplacement("!org.example.mail")
        tag("pcb-probe-run").assertIsNotEnabled()
        click("pcb-probe-options")
        tag("pcb-probe-run").assertIsNotEnabled()
        click("pcb-probe-exceptions")
        ui.onNodeWithText(app).performTouchInput { click(center) }
        tag("pcb-probe-run").assertIsEnabled().performClick()
        ui.waitUntil(8000) { preview.value != null }
        ui.runOnIdle {
            assertEquals(PolicyTarget.Block, preview.value?.target?.target)
            assertEquals(VpnEntryDecision.EXCLUDED_PACKAGE, preview.value?.beforeBoard)
            assertNull(PcbProbeResult(requireNotNull(preview.value), 1).onBoard)
        }
        tag("pcb-probe-readout").performTouchInput { click(center) }
        tag("route_decision_priority").assertTextContains("Приложения через VPN", substring = true)
        capture("android-vpn-exception-details")
        tag("route_decision_close").performClick()
        tag("pcb-clear-result").performClick()
        tag("pcb-probe-run").performClick()
        ui.waitUntil(8000) { ui.onAllNodesWithTag("pcb-series-summary").fetchSemanticsNodes().isNotEmpty() }
        ui.runOnIdle { exceptions.value = emptyList() }
        tag("pcb-probe-stale").assertExists()
        tag("pcb-probe-exceptions").assertDoesNotExist()
        tag("pcb-probe-destination").assertTextContains("docs.example:443")
        tag("pcb-probe-run").performClick()
        ui.waitUntil(8000) { ui.onAllNodesWithTag("pcb-series-summary").fetchSemanticsNodes().isNotEmpty() }
        tag("pcb-series-row-0").performScrollTo().assertTextContains("Изменилось решение до схемы")
            .assertTextContains("Было · Вне VPN", substring = true)
        capture("android-vpn-exception-delta")
        tag("pcb-series-row-0").performClick()
        ui.runOnIdle {
            assertNull(preview.value?.beforeBoard)
            assertNotNull(PcbProbeResult(requireNotNull(preview.value), 2).onBoard)
        }
    }

    @Test fun packetCanSupplyOwnerAndTransportAndOpenTheExactDecisionFromTheBoard() {
        val special = RuleConditions(
            MatchJoin.AND,
            listOf(
                ConditionBlock(ConditionKind.DOMAIN, listOf("chat.example")),
                ConditionBlock(ConditionKind.PORT, listOf("440:444")),
                ConditionBlock(ConditionKind.NETWORK, listOf("tcp")),
                ConditionBlock(ConditionKind.APP, listOf("app.private")),
            )
        )
        val rules = listOf(
            RuleNode("except", null, true, 0, RuleMatch(domains = listOf("news.example")), RouteAction.DIRECT),
            RuleNode("chat", null, true, 1, ConditionCodec.project(special), RouteAction.BLOCK, conditions = special),
            RuleNode("other", null, true, 2, RuleMatch(), RouteAction.PROXY),
        )
        val preview = mutableStateOf<PolicyRoutePreview?>(null)
        val owners = packetOwners(listOf(PolicyNode("chat", conditions = special)), RoutePlatform.ANDROID)
        assertEquals(listOf("app.private"), owners)
        var attempt = 0
        content {
            if (preview.value == null) {
                PcbPacketDialog(emptyList(), {
                    if (attempt++ == 0) error("This must never appear in the UI")
                    BoardPacketPreview.vpn(rules, PolicyScope.Device, RoutePlatform.ANDROID)
                }, { preview.value = it }, {}, platform = RoutePlatform.ANDROID, knownOwners = owners)
            } else {
                PcbProbeReadout(
                    PcbProbeResult(requireNotNull(preview.value), 1),
                    title = { if (it == "chat") "Мессенджер" else "Новости" }
                )
            }
        }
        tag("pcb-probe-destination").performTextReplacement("chat.example:443 = 192.0.2.42")
        click("pcb-probe-options")
        click("pcb-probe-transport-tcp")
        click("pcb-probe-owners")
        ui.onNodeWithText("app.private").performClick()
        tag("pcb-probe-owner").performScrollTo().assertTextContains("app.private")
        capture("packet-properties-320")
        tag("pcb-probe-run").performClick()
        ui.waitUntil(8000) { ui.onAllNodesWithTag("pcb-probe-failed").fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithText("This must never", substring = true).assertDoesNotExist()
        tag("pcb-probe-run").performClick()
        ui.waitUntil(8000) { preview.value != null }
        ui.runOnIdle {
            assertEquals(PolicyTarget.Block, preview.value?.target?.target)
            assertEquals(2, preview.value?.trace?.checked)
        }
        tag("pcb-probe-readout").performClick()
        tag("route_decision_rule_1").performClick()
        ui.onNodeWithText("Мессенджер").assertExists()
        ui.onNodeWithText("app.private").assertDoesNotExist()
        capture("decision-320")
        tag("route_decision").performScrollToNode(hasTestTag("route_decision_stop"))
        tag("route_decision_stop").assertIsDisplayed()
        tag("route_decision_close").performClick()
        tag("pcb-probe-readout").assertIsDisplayed()
    }
}
