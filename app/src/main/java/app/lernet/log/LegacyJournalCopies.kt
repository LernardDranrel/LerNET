package app.lernet.log

import android.content.ContentResolver
import android.content.ContentUris
import android.content.Context
import android.database.Cursor
import android.os.Environment
import android.provider.MediaStore
import android.provider.MediaStore.MediaColumns
import androidx.annotation.RequiresApi

internal data class LegacyCopy(val id: Long, val name: String, val size: Long, val modifiedSeconds: Long)

internal interface LegacyJournalCopies {
    fun list(): List<LegacyCopy>

    /** Called only for a selection explicitly confirmed by its owner. Returns the number removed. */
    fun remove(selection: Set<LegacyCopy>): Int

    companion object {
        // MediaStore may have added a .txt suffix to .log and inserted a numeric duplicate suffix.
        private val pattern = Regex(
            """(?:session-ring\.log(?: \([1-9]\d*\))?(?:\.txt)?|(?:crash-last|last-crumb|crash-report)(?: \([1-9]\d*\))?\.txt)"""
        )
        fun recognized(name: String) = pattern.matches(name)
    }
}

/** Scoped storage only. We never request broader access, open log contents or enumerate the user's other files. */
@RequiresApi(29)
internal class OwnJournalDownloads(context: Context) : LegacyJournalCopies {
    private val owner = context.packageName
    private val resolver: ContentResolver = context.applicationContext.contentResolver
    private val directory = Environment.DIRECTORY_DOWNLOADS + "/LerNET/"
    private val downloads = MediaStore.Downloads.EXTERNAL_CONTENT_URI
    private val columns = arrayOf(
        MediaStore.Downloads._ID, MediaColumns.DISPLAY_NAME, MediaColumns.SIZE,
        MediaColumns.DATE_MODIFIED, MediaColumns.OWNER_PACKAGE_NAME, MediaColumns.RELATIVE_PATH
    )
    private val scope = "${MediaColumns.RELATIVE_PATH} = ? AND ${MediaColumns.OWNER_PACKAGE_NAME} = ? AND ${MediaColumns.IS_PENDING} = 0"

    override fun list(): List<LegacyCopy> =
        requireNotNull(resolver.query(downloads, columns, scope, arrayOf(directory, owner), null)).use { cursor ->
            buildList {
                while (cursor.moveToNext()) cursor.ownedCopy()?.let(::add)
            }.sortedByDescending { it.modifiedSeconds }
        }

    private fun Cursor.ownedCopy(): LegacyCopy? {
        if (getString(4) != owner || getString(5) != directory) return null
        val name = getString(1) ?: return null
        if (!LegacyJournalCopies.recognized(name) || isNull(3) || isNull(2)) return null
        return LegacyCopy(getLong(0), name, getLong(2), getLong(3))
    }

    override fun remove(selection: Set<LegacyCopy>): Int {
        if (selection.isEmpty()) return 0
        val current = list().toSet()
        return selection.count { file ->
            if (file !in current || !LegacyJournalCopies.recognized(file.name)) return@count false
            // Match the exact entry again in the delete, including its name, size, owner, path and last change.
            val predicate = "$scope AND ${MediaColumns.DISPLAY_NAME} = ? AND ${MediaColumns.SIZE} = ? AND ${MediaColumns.DATE_MODIFIED} = ?"
            val args = arrayOf(directory, owner, file.name, file.size.toString(), file.modifiedSeconds.toString())
            resolver.delete(ContentUris.withAppendedId(downloads, file.id), predicate, args) == 1
        }
    }
}
