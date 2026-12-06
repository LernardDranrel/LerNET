package app.lernet.ui.expert

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import app.lernet.config.transfer.TransferBundle
import app.lernet.engine.policy.ExpertRuntimeState
import app.lernet.routing.*
import app.lernet.routing.policy.*
import app.lernet.ui.controls.LocalConnectionNetworkInventory
import app.lernet.ui.theme.LerNetTheme
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog

@GraphicsMode(GraphicsMode.Mode.NATIVE)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = Application::class, qualifiers = "w360dp-h800dp-xhdpi")
class ConnectionNetworkEditorTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()
    private val office = ConnectionNetworkSelector("wifi", ssid = "CompanyOffice")
    private val branch = PolicyNode("office", title = "Офис", conditions = RuleConditions(blocks = listOf(
        ConditionBlock(ConditionKind.CONNECTION_NETWORK, connection = office))), target = PolicyTarget.Direct)
    private val policy = NetworkPolicy(device = PolicyTree(PolicyScope.Device, listOf(branch), PolicyTarget.Block))
    private val bundle = TransferBundle(scope = "all", groups = emptyList(), profiles = emptyList(), rules = emptyList())
    private val inventory = ConnectionNetworkInventory(current = ConnectionNetworkFacts("cellular", simSlot = 2,
        subscription = "test-phone:7", subscriptionName = "Работа eSIM"),
        subscriptions = listOf(ConnectionNetworkChoice("test-phone:7", "Работа eSIM")))

    @Test fun editedWifiNamePersistsAsAnExactNetworkCondition() {
        var saved: PolicyNode? = null
        ui.setContent { LerNetTheme { ExpertRuleEditor(branch, PolicyScope.Device, bundle, policy,
            onCommit = { saved = it; null }, onDismiss = {}) } }
        ui.onNodeWithTag("network_ssid").performScrollTo().performTextReplacement("CompanyOffice-Guest")
        ui.onNodeWithTag("expert_rule_save_draft").performClick()
        ui.waitUntil(5_000) { saved != null }
        val restored = ConditionCodec.decodeStrict(ConditionCodec.encode(saved!!.conditions))
        assertEquals(ConnectionNetworkSelector("wifi", ssid = "CompanyOffice-Guest"), restored.blocks.single().connection)
    }

    @Test fun switchingToEthernetDiscardsTheOldWifiIdentityAndPersistsTheWiredTransport() {
        var saved: PolicyNode? = null
        ui.setContent { LerNetTheme { ExpertRuleEditor(branch, PolicyScope.Device, bundle, policy,
            onCommit = { saved = it; null }, onDismiss = {}) } }
        ui.onNodeWithTag("network_transport").performScrollTo().performTouchInput { click(center) }
        ui.onNodeWithText("Ethernet").performTouchInput { click(center) }
        ui.onNodeWithTag("network_ssid").assertDoesNotExist()
        ui.onNodeWithTag("expert_rule_save_draft").performClick()
        ui.waitUntil(5_000) { saved != null }
        val restored = ConditionCodec.decodeStrict(ConditionCodec.encode(saved!!.conditions))
        assertEquals(ConnectionNetworkSelector("ethernet"), restored.blocks.single().connection)
    }

    @Test fun currentEsimFromTheRealBranchEditorSurvivesSavingWithoutPinningItsSlot() {
        var saved: PolicyNode? = null
        ui.setContent { LerNetTheme { CompositionLocalProvider(LocalConnectionNetworkInventory provides inventory) {
            ExpertRuleEditor(branch, PolicyScope.Device, bundle, policy, onCommit = { saved = it; null }, onDismiss = {})
        } } }
        ui.onNodeWithTag("network_transport").performScrollTo().performClick()
        ui.onNodeWithText("Мобильная сеть").performClick()
        ui.onNodeWithTag("network_use_current").performScrollTo().performClick()
        ui.onNodeWithTag("network_subscription").performScrollTo().assertIsDisplayed()
        ui.onNodeWithText("Работа eSIM", useUnmergedTree = true).assertExists()
        ui.onNodeWithText(ui.activity.getString(app.lernet.R.string.expert_editor_conditions)).performScrollTo()
        capture("android-network-editor")
        ui.onNodeWithTag("expert_rule_save_draft").performClick()
        ui.waitUntil(5_000) { saved != null }
        assertEquals(ConnectionNetworkSelector("cellular", subscription = "test-phone:7", subscriptionName = "Работа eSIM"),
            ConditionCodec.decodeStrict(ConditionCodec.encode(saved!!.conditions)).blocks.single().connection)
    }

    @Test fun simulatorRunsTheSameExampleInOfficeAndPublicWifi() {
        val memory = ExpertFormMemory()
        ui.setContent { LerNetTheme { CompositionLocalProvider(LocalConnectionNetworkInventory provides inventory) {
            ExpertScreen(ExpertUiState(ExpertRuntimeState(saved = policy), bundle), remember { SnackbarHostState() },
                {}, {}, {}, {}, {}, false, formMemory = memory, selectedSection = ExpertSection.SIMULATION,
                onSectionChange = {})
        } } }
        ui.onNodeWithTag("simulation_create").performScrollTo().performClick()
        ui.onNodeWithTag("network_rule_example").performScrollTo().performClick()
        ui.onNodeWithText("Wi-Fi · CompanyOffice").performClick()
        fun run(expected: PolicyTarget) {
            ui.onNodeWithText(ui.activity.getString(app.lernet.R.string.expert_simulation_run)).performScrollTo().performClick()
            ui.waitUntil(10_000) { memory.preview.value?.second?.target?.target == expected }
        }
        run(PolicyTarget.Direct)
        ui.onNodeWithTag("simulation_result_network").performScrollTo().assertIsDisplayed().assertTextEquals("Wi-Fi · CompanyOffice")
        capture("android-network-simulation-office")
        ui.onNodeWithTag("network_ssid").performScrollTo()
        ui.onNode(hasSetTextAction() and hasText("CompanyOffice")).performTextReplacement("Public Wi-Fi")
        ui.onNodeWithTag("simulation_edit").performScrollTo().performClick()
        run(PolicyTarget.Block)
        ui.onNodeWithTag("simulation_result_network").performScrollTo().assertIsDisplayed().assertTextEquals("Wi-Fi · Public Wi-Fi")
        capture("android-network-simulation")
    }

    private fun capture(name: String) {
        ui.waitForIdle()
        ui.runOnIdle {
            val view = ShadowDialog.getLatestDialog()?.takeIf { it.isShowing }?.window?.decorView ?: ui.activity.window.decorView
            val image = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            try {
                view.draw(Canvas(image))
                val file = File("build/reports/ui/$name.png")
                requireNotNull(file.parentFile).mkdirs()
                file.outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
            } finally { image.recycle() }
        }
    }
}
