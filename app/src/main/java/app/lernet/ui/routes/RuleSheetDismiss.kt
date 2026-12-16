package app.lernet.ui.routes

import app.lernet.routing.RuleConditions

/**
 * Dismiss-empty-sheet contract (phone freeze P0):
 *
 * 1. Back closes an unmodified sheet. Dismissal of changed content asks for explicit cancellation.
 *    Closing the last sheet always releases its input, including after a validation error.
 * 2. Cancellation restores the entire checkpoint, including any previous sheet, order and «Иначе».
 *    Closing an existing rule retains edits as a draft unless cancelled.
 * 3. Done → [RouteEditorIntent.DoneEditor]: gate errors stay in the sheet; editingId kept.
 * 4. Save → reopen the first incomplete rule's sheet; do not paint gate errors on the canvas.
 *
 * Repro: FAB → add rule → open sheet → dismiss without blocks → canvas must pan/tap/Save.
 */
object RuleSheetDismiss {
    fun shouldDiscardDraft(conditions: RuleConditions, isNewDraft: Boolean): Boolean =
        isNewDraft && RuleSheetGate.isIncomplete(conditions)
}
