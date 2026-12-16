package app.lernet.ui.expert

import android.app.Application
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import app.lernet.R
import app.lernet.config.policy.ExternalExitKind
import app.lernet.config.policy.ExternalExitProfiles
import app.lernet.config.policy.ExternalExitRequest
import app.lernet.config.policy.VerifiedInterfaceBinding
import app.lernet.engine.policy.ExpertRuntimeState
import app.lernet.routing.policy.ExitLifecyclePolicy
import app.lernet.routing.policy.NetworkPolicy
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CompletableDeferred
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = Application::class, qualifiers = "w390dp-h844dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ExpertExitEditorTest : ExpertScreenFixture() {
    @Test
    @Config(qualifiers = "w320dp-h568dp-xhdpi")
    fun exitTimingAcceptsMillisecondsAndKeepsTheQueueGuardWhenCollapsed() {
        val policy = ExitLifecyclePolicy(true, 1_234, 2_500, 35_000, 15)
        var saved: ExitLifecyclePolicy? = null
        rule.setContent {
            FixtureTheme {
                ExpertLifecycleEditor(policy, {}, {
                    saved = it
                    null
                })
            }
        }
        val apply = rule.onNodeWithTag("exit_timing_save")
        val limits = rule.onNodeWithTag("exit_limits")
        val queue = rule.onNodeWithContentDescription("Запросов в очереди")
        rule.onNodeWithTag("exit_cold").assertIsOn()
        rule.onNodeWithTag("exit_idle_7200").performScrollTo().performClick()
        capture("android-expert-exit-idle.png", dialog = true)
        limits.performScrollTo().performClick()
        rule.onNodeWithContentDescription("Время на запуск, с").performScrollTo().performTextReplacement("1,125")
        queue.performScrollTo().performTextReplacement("1001")
        apply.assertIsNotEnabled()
        limits.performScrollTo().performClick()
        apply.assertIsNotEnabled()
        rule.onNodeWithText("Исправить ограничения").performScrollTo().performClick()
        queue.performScrollTo().performTextReplacement("1000")
        capture("android-expert-exit-limits.png", dialog = true)
        apply.assertIsEnabled().performClick()
        rule.runOnIdle {
            assertThat(saved).isEqualTo(
                policy.copy(
                    idleTimeoutMs = 7_200_000, startupTimeoutMs = 1_125,
                    maxPendingFlows = 1_000
                )
            )
        }
    }

    @Test
    @Config(qualifiers = "w360dp-h720dp-xhdpi")
    fun aProfileCanSleepOnItsOwnWithoutChangingTheExternalProxy() {
        val profile = ExternalExitProfiles.build(
            ExternalExitRequest(
                ExternalExitKind.HTTP, "Офисный",
                "2001:db8::8", 8080, "test-account", "test-only", tls = true
            )
        )
        val library = bundle.copy(profiles = listOf(profile))
        val source = mutableStateOf(NetworkPolicy())
        val changes = mutableListOf<NetworkPolicy>()
        var rename: ExternalExitRequest? = null
        rule.setContent {
            FixtureTheme {
                ExpertExits(
                    ExpertRuntimeState(saved = source.value),
                    library,
                    { error("Unexpected action") },
                    edits = ExpertWorkspaceEdits(
                        onSaveExternal = { request, expected ->
                            check(expected == profile)
                            rename = request
                            null
                        },
                        onSaveDraft = { before, after ->
                            check(before == source.value)
                            changes += after
                            if (changes.size == 1) {
                                "Запись не подтверждена"
                            } else {
                                source.value = after
                                null
                            }
                        },
                    ),
                )
            }
        }

        saveTimingAfterRejection(profile.id, changes)
        rule.runOnIdle {
            assertThat(changes[0]).isEqualTo(changes[1])
            val settings = source.value.profilePolicies.single()
            assertThat(settings.profileId).isEqualTo(profile.id)
            assertThat(settings.lifecycle.coldStart).isTrue()
            assertThat(settings.lifecycle.idleTimeoutMs).isEqualTo(7_200_000L)
            assertThat(source.value.folderPolicies).isEmpty()
            assertThat(rename).isNull()
        }
        rule.onNodeWithTag("exit_timing_save").assertDoesNotExist()
        capture("android-expert-profile-sleep.png", true)
        renameFromDetails()
        rule.waitUntil(5_000) { rename != null }
        rule.runOnIdle {
            val updated = requireNotNull(rename)
            val original = requireNotNull(ExternalExitProfiles.describe(profile))
            assertThat(updated.name).isEqualTo("Офисный запасной")
            assertThat(updated.kind).isEqualTo(original.kind)
            assertThat(updated.host).isEqualTo(original.host)
            assertThat(updated.port).isEqualTo(original.port)
            assertThat(updated.tls).isEqualTo(original.tls)
            assertThat(updated.binding).isEqualTo(original.binding)
            assertThat(updated.dnsServer).isEqualTo(original.dnsServer)
            assertThat(updated.username == original.username && updated.password == original.password).isTrue()
        }
    }

    @Test fun theSleepEditorCannotAttachAPolicyToARemovedProfile() {
        val profile = ExternalExitProfiles.build(ExternalExitRequest(ExternalExitKind.SOCKS5, "Резерв", "127.0.0.1", 1080))
        val inventory = mutableStateOf(bundle.copy(profiles = listOf(profile)))
        rule.setContent {
            FixtureTheme {
                ExpertExits(
                    ExpertRuntimeState(saved = NetworkPolicy()),
                    inventory.value,
                    { error("Unexpected action") },
                    edits = ExpertWorkspaceEdits(onSaveDraft = { _, _ -> error("The profile was removed") }),
                )
            }
        }
        rule.onNodeWithTag("expert_config_row_" + profile.id).performClick()
        rule.onNodeWithTag("exit_timing_open").performScrollTo().performClick()
        rule.onNodeWithTag("exit_cold").performClick()
        rule.runOnIdle { inventory.value = bundle }
        rule.onNodeWithTag("exit_timing_save").assertIsNotEnabled()
        rule.onNodeWithText("Кассета недоступна", substring = true).assertIsDisplayed()
        capture("android-expert-exit-removed.png", true)
    }

    @Test fun anAuthenticatedProxyCannotFallBackToAnonymousAndRotationDoesNotWriteTwice() {
        val mounted = mutableStateOf(true)
        val pending = CompletableDeferred<String?>()
        val requests = mutableListOf<ExternalExitRequest>()
        var closes = 0
        rule.setContent {
            val owner = rememberCoroutineScope()
            val memory = remember { ExpertFormMemory(owner) }
            val saved = rememberSaveableStateHolder()
            FixtureTheme {
                if (mounted.value) {
                    saved.SaveableStateProvider("proxy") {
                        ExpertExternalExitEditor(null, { closes++ }, memory) { request, _ ->
                            requests += request
                            pending.await()
                        }
                    }
                }
            }
        }
        fun tap(tag: String) = rule.onNodeWithTag(tag).performScrollTo().performClick()
        fun enter(tag: String, text: String) = rule.onNodeWithTag(tag).performScrollTo().performTextReplacement(text)
        tap("external_kind_HTTP")
        enter("external_name", "Личный выход")
        enter("host_address", "2001:db8::7")
        val port = rule.onNodeWithContentDescription("Порт сервера")
        port.performScrollTo().assertTextContains("8080")
        port.performTextReplacement("100000")
        val save = rule.onNodeWithTag("external_save")
        save.assertIsNotEnabled()
        port.performTextReplacement("1080")
        tap("external_kind_SOCKS5")
        tap("external_kind_HTTP")
        port.performScrollTo().assertTextContains("1080")
        rule.onNodeWithText("TLS до HTTP-прокси").performScrollTo().performClick()
        rule.onNodeWithText("Сервер требует имя и пароль").performScrollTo().performClick()
        save.assertIsNotEnabled()
        rule.onNodeWithText("Введите имя пользователя или выключите авторизацию.").performScrollTo().assertIsDisplayed()
        enter("external_username", "bad:login")
        save.assertIsNotEnabled()
        enter("external_username", "demo")
        enter("external_password", "test-only")
        capture("android-expert-proxy-credentials.png", dialog = true)
        save.assertIsEnabled().performClick()
        rule.runOnIdle {
            assertThat(requests).hasSize(1)
            assertThat(requests.single().serverAddress).isEqualTo("[2001:db8::7]:1080")
            assertThat(requests.single().tls).isTrue()
            assertThat(requests.single().password).isEqualTo("test-only")
            mounted.value = false
        }
        rule.runOnIdle { mounted.value = true }
        save.assertIsNotEnabled()
        rule.onNodeWithTag("host_address").performScrollTo().assertIsNotEnabled()
        port.assertIsNotEnabled()
        capture("android-expert-proxy-pending.png", dialog = true)
        rule.runOnIdle { pending.complete(null) }
        rule.waitUntil(5_000) { closes == 1 }
        rule.runOnIdle { assertThat(requests).hasSize(1) }
    }

    @Test
    fun externalProxyCanBeSavedFromVisibleButtonWithoutKeyboardDone() {
        var committed: ExternalExitRequest? = null
        var dismissed = false
        rule.setContent {
            FixtureTheme {
                ExpertExternalExitEditor(null, { dismissed = true }) { request, existing ->
                    assertThat(existing).isNull()
                    committed = request
                    null
                }
            }
        }
        rule.onNodeWithText("Название выхода").performTextInput("Local corporate relay")
        rule.onNodeWithText("Сервер или IP без схемы и порта").assertExists()
        rule.onNodeWithContentDescription("Сервер или IP без схемы и порта").performScrollTo().performTextInput("127.0.0.1")
        rule.onNodeWithText("✓ Готово").assertIsDisplayed()
        capture("android-expert-external-editor.png", dialog = true)
        rule.onNodeWithText("✓ Готово").performClick()
        rule.runOnIdle {
            assertThat(dismissed).isTrue()
            assertThat(committed?.host).isEqualTo("127.0.0.1")
            assertThat(ExternalExitProfiles.validate(requireNotNull(committed))).isEmpty()
        }
    }

    @Test
    fun corporateProfileWithAdvancedDnsRemainsVisibleAndReadOnly() {
        val profile = ExternalExitProfiles.build(
            ExternalExitRequest(
                ExternalExitKind.CORPORATE_INTERFACE, "Corporate interface",
                binding = VerifiedInterfaceBinding("d2267390-8548-4d79-9e3f-f1a1c593fb9a", "Fixture adapter", 17),
            )
        ).copy(dnsJson = "{}")
        assertThat(ExternalExitProfiles.describe(profile)).isNull()
        rule.setContent {
            FixtureTheme { ExpertExternalExitDetails(profile, {}, {}) }
        }
        rule.onNodeWithText("Fixture adapter").assertIsDisplayed()
        rule.onNodeWithText("Изменить внешний выход").assertDoesNotExist()
        capture("android-expert-corporate-unavailable.png", dialog = true)
    }

    @Test
    fun existingExternalProxyEditorKeepsItsTransportKind() {
        val profile = ExternalExitProfiles.build(ExternalExitRequest(ExternalExitKind.SOCKS5, "Fixture proxy", "127.0.0.1", 1080))
        rule.setContent {
            FixtureTheme { ExpertExternalExitEditor(profile, {}) { _, _ -> null } }
        }
        rule.onNodeWithText("SOCKS5").assertIsDisplayed()
        rule.onNodeWithText("HTTP-прокси").assertDoesNotExist()
        rule.onNodeWithText("✓ Готово").assertIsDisplayed()
        capture("android-expert-external-edit.png", dialog = true)
    }

    private fun saveTimingAfterRejection(id: String, changes: List<NetworkPolicy>) {
        rule.onNodeWithTag("expert_config_row_" + id).performScrollTo().performClick()
        rule.onNodeWithTag("exit_timing_open").performScrollTo().performClick()
        rule.onNodeWithTag("exit_cold").performScrollTo().performClick()
        rule.onNodeWithTag("exit_idle_7200").performScrollTo().performClick()
        rule.onNodeWithTag("exit_timing_save").assertIsEnabled().performClick()
        rule.waitUntil(5_000) { changes.isNotEmpty() }
        rule.onNodeWithText("Запись не подтверждена").assertIsDisplayed()
        capture("android-expert-profile-sleep-retry.png", true)
        rule.onNodeWithTag("exit_cold").assertIsOn()
        rule.onNodeWithTag("exit_timing_save").performClick()
        rule.waitUntil(5_000) { changes.size == 2 }
    }

    private fun renameFromDetails() {
        rule.onNodeWithText(rule.activity.getString(R.string.expert_external_details)).performScrollTo().performClick()
        rule.onNodeWithText("test-account", substring = true).assertDoesNotExist()
        rule.onNodeWithText(rule.activity.getString(R.string.expert_external_edit)).assertIsDisplayed().performClick()
        rule.onNodeWithTag("external_name").performScrollTo().performTextReplacement("Офисный запасной")
        capture("android-expert-profile-rename.png", true)
        rule.onNodeWithTag("external_save").performClick()
    }
}
