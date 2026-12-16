package app.lernet.ui.controls

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.lernet.ui.theme.LerNetTheme
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = Application::class, qualifiers = "w320dp-h700dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class Ipv4DrumGestureTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()

    @Test fun smallScreenCanRollCancelReverseAndPasteIntoAnyOctet() {
        var address by mutableStateOf("192.0.2.254")
        val edits = mutableListOf<String>()
        var scrollOffset: () -> Int = { -1 }
        ui.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 1.5f)) {
                LerNetTheme {
                    val scroll = rememberScrollState()
                    SideEffect { scrollOffset = { scroll.value } }
                    Surface(Modifier.fillMaxSize()) {
                        // The settings screen and its card each contribute a horizontal inset.
                        Column(Modifier.fillMaxSize().verticalScroll(scroll).padding(horizontal = 29.dp, vertical = 14.dp)) {
                            DnsIpv4Field(address, {
                                address = it
                                edits.add(it)
                            }, true)
                            Spacer(Modifier.height(800.dp))
                        }
                    }
                }
            }
        }
        val drums = (0..3).map { ui.onNodeWithTag("dns_ipv4_" + it) }
        drums.forEach { it.assertIsDisplayed() }
        val frames = drums.map { it.fetchSemanticsNode().boundsInRoot }
        assertTrue(frames.zipWithNext().all { (left, right) -> right.left > left.right && left.center.y == right.center.y })
        assertTrue("Four equally visible octets: $frames", frames.all { abs(it.width - frames.first().width) <= 1f })
        val drum = drums.last()
        drum.performTouchInput {
            down(center)
            moveBy(Offset(0f, -height * .65f))
            cancel()
        }
        ui.runOnIdle { assertTrue(edits.isEmpty()) }
        drum.assertIsNotFocused()
        drum.performTouchInput { swipe(center, center + Offset(0f, height * .8f), 250) }
        ui.runOnIdle {
            assertEquals(listOf("192.0.2.255"), edits)
            assertEquals(0, scrollOffset())
        }
        drum.performTouchInput { swipe(center, center - Offset(0f, height * .55f), 250) }
        ui.runOnIdle { assertEquals("192.0.2.254", address) }
        drums[1].performTouchInput { click(center) }
        drums[1].assertIsFocused().performTextInput("203.0.113.8")
        ui.runOnIdle { assertEquals("203.0.113.8", address) }
        drums[1].performTextReplacement("00")
        ui.onNodeWithTag("dns_ipv4_hint").assertTextContains("ведущий ноль", substring = true)
    }
}
