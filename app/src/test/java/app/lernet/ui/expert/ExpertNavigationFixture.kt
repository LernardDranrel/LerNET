package app.lernet.ui.expert

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.view.inspector.WindowInspector
import androidx.activity.ComponentActivity
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import app.lernet.config.transfer.TransferBundle
import app.lernet.config.transfer.TransferOutbound
import app.lernet.config.transfer.TransferProfile
import app.lernet.engine.policy.ExpertIntent
import app.lernet.engine.policy.ExpertRuntimeState
import app.lernet.review.recordFrame
import app.lernet.routing.ConditionBlock
import app.lernet.routing.ConditionKind
import app.lernet.routing.RuleConditions
import app.lernet.routing.policy.NetworkPolicy
import app.lernet.routing.policy.PolicyNode
import app.lernet.ui.theme.LerNetTheme
import java.io.File
import org.junit.Rule
import org.robolectric.annotation.Config

abstract class ExpertNavigationFixture {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    protected val intents = mutableListOf<ExpertIntent>()
    protected val office = TransferProfile(
        "office", "Москва · офис", "VLESS",
        listOf(TransferOutbound("main", "proxy", "vless", """{"type":"vless","server":"office.example","server_port":443}""")), "main"
    )
    protected val bundle = TransferBundle(scope = "all", groups = emptyList(), profiles = listOf(office), rules = emptyList())

    protected fun node(id: String, title: String, parent: String? = null, order: Int = 0, domain: String = "*.corp.example") =
        PolicyNode(
            id, parentId = parent, sortIndex = order, title = title,
            conditions = RuleConditions(blocks = listOf(ConditionBlock(ConditionKind.DOMAIN, listOf(domain))))
        )

    protected fun openSchema(policy: NetworkPolicy, save: (NetworkPolicy, NetworkPolicy) -> Unit = { _, _ -> error("Unexpected write") }) {
        val runtime = mutableStateOf(ExpertRuntimeState(saved = policy))
        compose.setContent {
            LerNetTheme {
                ExpertScreen(
                    ExpertUiState(runtime.value, bundle),
                    remember { SnackbarHostState() },
                    navigation = ExpertNavigation(onVpn = {}),
                    session = ExpertSessionActions(
                        onIntent = intents::add,
                        onStart = {},
                        onExport = {},
                        onAndroidSettings = {},
                        permissionDenied = false,
                    ),
                    edits = ExpertWorkspaceEdits(
                        onSaveDraft = { base, next ->
                            save(base, next)
                            runtime.value = runtime.value.copy(draft = next)
                            null
                        },
                    ),
                )
            }
        }
        compose.onNodeWithTag("expert_tab_schema").performClick()
    }

    protected fun capture(name: String, dialog: Boolean = false) {
        val file = File("build/reports/ui/android-$name.png")
        file.parentFile?.mkdirs()
        compose.runOnIdle {
            val activity = compose.activity.window.decorView
            val view = if (dialog) {
                WindowInspector.getGlobalWindowViews().last {
                    it !== activity && it.visibility == View.VISIBLE && it.width > 0 && it.height > 0
                }
            } else {
                activity
            }
            val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            try {
                view.draw(Canvas(bitmap))
                recordFrame(file.name, view)
                file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            } finally {
                bitmap.recycle()
            }
        }
    }
}
