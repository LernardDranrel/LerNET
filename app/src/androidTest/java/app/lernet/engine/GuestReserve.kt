package app.lernet.engine

import android.net.ConnectivityManager
import android.net.Network
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.collectAsState
import androidx.test.platform.app.InstrumentationRegistry
import app.lernet.engine.policy.TunnelReachability
import app.lernet.settings.SettingsStore
import app.lernet.ui.controls.InstrumentAppearance
import app.lernet.ui.home.HomeLibraryNavigation
import app.lernet.ui.home.HomeNavigation
import app.lernet.ui.home.HomeReadings
import app.lernet.ui.home.HomeScreen
import app.lernet.ui.home.HomeViewModel
import app.lernet.ui.theme.LerNetTheme
import app.lernet.vpn.SimpleSessionStore
import java.net.Socket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue

/** Certificate is scoped to this test engine, never to the OS, production settings or the saved receipt. */
internal class GuestReserve(private val activity: ComponentActivity) {
    val host = "video.example"
    private val tls = LoopbackTls()
    private val requested = CompletableDeferred<String>()
    private val sendReply = CountDownLatch(1)
    private val panel = GuestPanel(InstrumentationRegistry.getInstrumentation(), GuestGallery.FOLDER)

    @Volatile var replied = false
        private set

    fun engineConfig(isolated: String): String {
        val root = Json.parseToJsonElement(isolated).jsonObject
        val trust = buildJsonObject {
            put("store", "none")
            put("certificate", tls.pem)
        }
        return JsonObject(root + ("certificate" to trust)).toString()
    }

    /** Hold the candidate's actual HTTP 204 until the screen and disk have been checked. */
    fun answer(socket: Socket) {
        try {
            tls.answer(socket) { request ->
                requested.complete(request)
                check(sendReply.await(12, TimeUnit.SECONDS))
            }
            replied = true
        } catch (error: java.io.IOException) {
            // The ordinary Android health client still rejects this private test leaf.
            if (!replied) throw error
            socket.close()
        }
    }

    fun release() = sendReply.countDown()

    suspend fun show(home: HomeViewModel) = withContext(Dispatchers.Main) {
        activity.setContent {
            val state = home.state.collectAsState().value
            LerNetTheme {
                InstrumentAppearance(100, true) {
                    HomeScreen(
                        state,
                        home::onIntent,
                        HomeNavigation(
                            HomeLibraryNavigation({}, onOpenConfig = {}),
                            onOpenSettings = {},
                            onOpenDiag = {},
                        ),
                        HomeReadings({}, boostRuntime = home.diagnostics.boostRuntime),
                    )
                }
            }
        }
    }

    suspend fun verify(
        manager: ConnectivityManager,
        controller: ConnectionController,
        home: HomeViewModel,
        settings: SettingsStore,
        store: SimpleSessionStore,
        starts: AtomicInteger,
        exchange: (Network) -> Unit,
    ) {
        val original = checkNotNull(store.read())
        try {
            val request = withTimeout(85_000L) { requested.await() }
            assertTrue(request, request.startsWith("HEAD /generate_204 ") || request.startsWith("GET /generate_204 "))
            assertEquals(1, starts.get())
            assertFalse(replied)
            assertEquals("main", home.state.value.snapshot.activeProfileId)
            assertEquals("main", settings.settings.first().activeProfileId)
            assertNull(home.state.value.snapshot.banner)
            assertEquals("main", original.profileId)
            assertEquals(original.generation, store.read()?.generation)
        } finally {
            release()
        }
        withTimeout(40_000L) {
            home.state.first { it.snapshot.state == ConnectionState.CONNECTED && it.snapshot.activeProfileId == "reserve" }
            settings.settings.first { it.activeProfileId == "reserve" && it.selectedFolderId == "lab" }
        }
        val record = checkNotNull(store.read())
        assertNotEquals(original.generation, record.generation)
        assertEquals("reserve", record.profileId)
        assertFalse(record.compiledJson.contains("BEGIN CERTIFICATE"))
        assertEquals(2, starts.get())
        exchange(awaitGuestSocketRoute(manager))
        withTimeout(15_000L) { controller.snapshot.first { it.reachability == TunnelReachability.VERIFIED } }
        panel.displayed("Работает резерв")
        panel.assertHidden("Туннель активен")
        panel.capture("folder-overview")
        panel.tap("Работает резерв")
        panel.displayed("Резерв отвечает")
        panel.displayed("Германия → Нидерланды")
        panel.displayed("Скрыть")
        panel.capture("folder-replaced")
        panel.tap("Скрыть")
        withTimeout(10_000L) { controller.snapshot.first { it.banner == null } }
        assertEquals("reserve", controller.snapshot.value.activeProfileId)
        assertEquals(2, starts.get())
    }
}
