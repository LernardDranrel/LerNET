package app.lernet.ui.controls

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class NumberDraftTest {
    private fun draft(
        value: String,
        blank: BlankNumber = BlankNumber.REQUIRED,
        presentation: NumberPresentation = NumberPresentation(),
        commit: Boolean = false,
    ) = NumberDraft(value, NumberFormatSpec(1..65535, initial = 443, blank = blank), presentation, commit)

    @Test fun inheritedValueStepsFromTheDefaultButAnUnknownValueFirstChoosesIt() {
        val inherited = draft("", BlankNumber.DEFAULT)
        val unknown = draft("", BlankNumber.UNKNOWN)
        assertEquals("444", inherited.step(1))
        assertEquals("442", inherited.step(-1))
        assertEquals("443", unknown.step(1))
        assertEquals("443", unknown.step(-1))
        assertNull(inherited.error)
        assertNull(unknown.error)
        assertNull(unknown.fraction)
    }

    @Test fun aPastedOverflowDoesNotRenderAValidMeterOrSilentlyChangeItsDigits() {
        val outside = draft("100000")
        assertNotNull(outside.error)
        assertNull(outside.fraction)
        assertEquals("100000", outside.value)
        assertEquals("65535", outside.step(-1))
        assertFalse(outside.canIncrease)
        assertNotNull(draft("9999999999999999").error)
    }

    @Test fun aPromptOnlyReplacesMissingInputFeedbackWhileEditingADraft() {
        val options = NumberPresentation(emptyPrompt = "Исходный порт")
        assertNull(draft("", presentation = options).error)
        assertNotNull(draft("", presentation = options, commit = true).error)
        assertNotNull(draft("0", presentation = options).error)
        assertEquals("Проверьте диапазон", draft("53", presentation = NumberPresentation(error = "Проверьте диапазон")).error)
    }

    @Test fun disabledControlsAndIntegerBoundsCannotStepPastTheLimit() {
        val max = NumberDraft(Int.MAX_VALUE.toString(), NumberFormatSpec(1..Int.MAX_VALUE), NumberPresentation(), true)
        assertNull(max.step(1))
        assertEquals(1f, max.fraction)
        assertEquals((Int.MAX_VALUE - 1).toString(), max.step(-1))
        val disabled = draft("53", presentation = NumberPresentation(enabled = false))
        assertNull(disabled.step(-1))
        assertFalse(disabled.canDecrease)
        assertFalse(disabled.canIncrease)
    }
}
