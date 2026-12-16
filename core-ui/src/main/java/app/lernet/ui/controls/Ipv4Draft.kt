package app.lernet.ui.controls

import androidx.compose.ui.text.input.TextFieldValue
import app.lernet.routing.policy.DnsIpv4PartIssue
import app.lernet.routing.policy.PolicyDnsSettings

/** Keep empty octets and invalid input editable. A fifth segment stays visible in the last drum. */
internal class Ipv4Draft(server: String, unicastOnly: Boolean) {
    val parts = server.split('.', limit = 4).let { split -> List(4) { split.getOrNull(it).orEmpty() } }
    val errors = parts.mapIndexed { index, part ->
        val restricted = unicastOnly && index == 0
        PolicyDnsSettings.serverPartIssue(part, first = restricted)?.message(index, restricted)?.takeIf { part.isNotEmpty() }
    }
    val firstError = errors.firstOrNull { it != null }

    fun replace(index: Int, value: String): String =
        parts.mapIndexed { i, current -> if (i == index) value else current }.joinToString(".")
}

internal sealed interface OctetEdit {
    data object Selection : OctetEdit
    data object Next : OctetEdit
    data object Replace : OctetEdit
    data class Paste(val address: String) : OctetEdit
}

internal fun octetEdit(index: Int, before: TextFieldValue, after: TextFieldValue): OctetEdit {
    if (before.text == after.text) return OctetEdit.Selection
    val inserted = insertedText(before, after).trim()
    return when {
        inserted == "." && index < 3 -> OctetEdit.Next
        inserted.contains('.') && inserted != "." -> {
            val address = if (inserted.startsWith('.') || inserted.endsWith('.')) after.text.trim() else inserted
            OctetEdit.Paste(address)
        }
        else -> OctetEdit.Replace
    }
}

/** Use the inserted range so pasting after a digit still replaces the whole address. */
private fun insertedText(before: TextFieldValue, after: TextFieldValue): String {
    val prefix = before.text.substring(0, before.selection.min)
    val suffix = before.text.substring(before.selection.max)
    if (after.text.length < prefix.length + suffix.length || !after.text.startsWith(prefix) || !after.text.endsWith(suffix)) {
        return after.text
    }
    return after.text.substring(prefix.length, after.text.length - suffix.length)
}

private fun DnsIpv4PartIssue.message(index: Int, restricted: Boolean): String {
    val part = index + 1
    return when (this) {
        DnsIpv4PartIssue.MISSING -> "Заполни все четыре части адреса."
        DnsIpv4PartIssue.DIGITS -> "В части $part нужны только цифры."
        DnsIpv4PartIssue.LEADING_ZERO -> "Убери ведущий ноль в части $part."
        DnsIpv4PartIssue.RANGE -> if (restricted) "Первая часть должна быть от 1 до 223." else "Часть $part должна быть от 0 до 255."
    }
}
