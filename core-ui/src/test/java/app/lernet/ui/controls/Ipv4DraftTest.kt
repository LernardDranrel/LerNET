package app.lernet.ui.controls

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class Ipv4DraftTest {
    @Test fun changingOneDrumKeepsAllOtherPartsIncludingErrors() {
        val draft = Ipv4Draft("10..007.4.5", unicastOnly = false)
        assertEquals(listOf("10", "", "007", "4.5"), draft.parts)
        assertEquals("10.8.007.4.5", draft.replace(1, "8"))
        assertNull(draft.errors[1])
        assertNotNull(draft.errors[2])
        assertEquals(draft.errors[2], draft.firstError)
    }

    @Test fun unicastRestrictionOnlyAppliesToTheFirstOctet() {
        assertNull(Ipv4Draft("0.0.0.0", unicastOnly = false).firstError)
        assertNotNull(Ipv4Draft("0.1.1.1", unicastOnly = true).firstError)
        assertNull(Ipv4Draft("10.0.255.0", unicastOnly = true).firstError)
    }

    @Test fun pasteReplacesTheAddressEvenInTheMiddleOfAnOctet() {
        val before = TextFieldValue("123", TextRange(1, 2))
        val after = TextFieldValue("1203.0.113.83")
        assertEquals(OctetEdit.Paste("203.0.113.8"), octetEdit(2, before, after))
    }

    @Test fun dotNavigatesWithoutLosingSelectionOrDiscardingInvalidInputAtTheEnd() {
        val before = TextFieldValue("1", TextRange(1))
        val after = TextFieldValue("1.")
        assertEquals(OctetEdit.Next, octetEdit(0, before, after))
        assertEquals(OctetEdit.Replace, octetEdit(3, before, after))
        assertEquals(OctetEdit.Selection, octetEdit(1, before, TextFieldValue("1", TextRange(0, 1))))
        assertEquals(OctetEdit.Paste("1.2.3.4"), octetEdit(1, before, TextFieldValue("1.2.3.4")))
    }
}
