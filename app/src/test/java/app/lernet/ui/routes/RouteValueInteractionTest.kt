package app.lernet.ui.routes

import android.app.Application
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextReplacement
import app.lernet.routing.ConditionBlock
import app.lernet.routing.ConditionKind
import app.lernet.routing.MatchJoin
import app.lernet.routing.RuleConditions
import app.lernet.routing.policy.PolicyNode
import app.lernet.routing.policy.PolicyScope
import app.lernet.routing.policy.PolicyTarget
import app.lernet.routing.policy.PolicyTree
import app.lernet.ui.controls.DestinationCountry
import app.lernet.ui.controls.InstrumentCommand
import app.lernet.ui.controls.InstrumentDialog
import app.lernet.ui.controls.PcbProbeCatalog
import app.lernet.ui.controls.RouteCountryEditor
import app.lernet.ui.controls.RoutePatternEditor
import app.lernet.ui.controls.RouteValueEditor
import app.lernet.ui.theme.LerNetTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@GraphicsMode(GraphicsMode.Mode.NATIVE)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = Application::class, qualifiers = "w320dp-h700dp-mdpi")
class RouteValueInteractionTest : RouteValueFixture() {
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
                    BranchDocument(
                        "device",
                        ownerTitle = "Устройство",
                        index = index,
                        inactive = emptySet(),
                        targetLabel = { "Блок" },
                        compilePacket = { error("Unrequested test") },
                        catalog = catalog,
                    ),
                    rememberBranchNavigation("device", BranchView.LIST),
                    actions = BranchCommands(
                        canAdd = { true },
                        onAdd = {},
                        onEdit = { selected += shown to it?.id },
                        nodeMenu = { _, _ -> },
                    ),
                    tools = BranchTools(onHelp = {}),
                    views = BranchViews(
                        header = { _, _, _ -> Text("Редакция $shown") },
                        board = { _, _ -> error("Expected list") },
                    ),
                    overlayOpen = false,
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
}
