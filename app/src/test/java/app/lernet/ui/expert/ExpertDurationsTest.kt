package app.lernet.ui.expert

import app.lernet.routing.policy.ExitLifecyclePolicy
import app.lernet.ui.controls.ExitTimingDraft
import com.google.common.truth.Truth.assertThat
import org.junit.Test

class ExpertDurationsTest {
    @Test
    fun importedSubminuteValuesRemainExactDuringRenameAndWarmToggle() {
        assertThat(expertSecondsInput(1_500)).isEqualTo("1.5")
        assertThat(expertIdleMilliseconds(expertSecondsInput(1_500))).isEqualTo(1_500)
        assertThat(expertIdleMilliseconds("1,5")).isEqualTo(1_500)
        val policy = ExitLifecyclePolicy(idleTimeoutMs = 1_500)
        val form = ExitTimingDraft(policy)
        form.idle = "invalid"
        assertThat(form.value()).isEqualTo(policy)
        form.cold = true
        assertThat(form.value()).isNull()
        form.idle = "1.5"
        assertThat(form.value()).isEqualTo(policy.copy(coldStart = true))
    }

    @Test
    fun contractBoundsAndMillisecondPrecisionAreValidatedWithoutRounding() {
        assertThat(expertIdleMilliseconds("1")).isEqualTo(1_000)
        assertThat(expertIdleMilliseconds("86400")).isEqualTo(86_400_000)
        listOf("0.999", "86400.001", "1.0001", "NaN", "", "-1", "1e99999999", "2e0", "1.").forEach {
            assertThat(expertIdleMilliseconds(it)).isNull()
        }
    }

    @Test
    fun healthEditorValidatesOrderingAndActiveTimeoutSeparatelyFromManualChecks() {
        assertThat(expertHealthAfterEdit("3", "7", "4", "2")).isNotNull()
        assertThat(expertHealthAfterEdit("7", "3", "4", "2")).isNull()
        assertThat(expertHealthAfterEdit("3", "61", "4", "2")).isNull()
        assertThat(expertHealthAfterEdit("3", "7", "30", "2")).isNull()
        assertThat(expertHealthAfterEdit("3", "7", "4", "0")).isNull()
    }
}
