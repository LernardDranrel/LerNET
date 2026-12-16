package app.lernet.config.db

import android.database.sqlite.SQLiteDatabaseCorruptException
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory

/** No default SQLite corruption recovery. The user's library is not a disposable cache. */
internal object LibraryOpenHelper : SupportSQLiteOpenHelper.Factory {
    override fun create(configuration: SupportSQLiteOpenHelper.Configuration): SupportSQLiteOpenHelper {
        val delegate = configuration.callback
        val preserving = object : SupportSQLiteOpenHelper.Callback(delegate.version) {
            override fun onConfigure(db: SupportSQLiteDatabase) = delegate.onConfigure(db)
            override fun onCreate(db: SupportSQLiteDatabase) = delegate.onCreate(db)
            override fun onOpen(db: SupportSQLiteDatabase) = delegate.onOpen(db)
            override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) {
                if (oldVersion < 2) throw LibraryVersionException(newer = false)
                delegate.onUpgrade(db, oldVersion, newVersion)
            }
            override fun onDowngrade(
                db: SupportSQLiteDatabase,
                oldVersion: Int,
                newVersion: Int
            ): Unit = throw LibraryVersionException(newer = true)
            override fun onCorruption(db: SupportSQLiteDatabase): Unit = throw SQLiteDatabaseCorruptException("Library unavailable")
        }
        val safe = SupportSQLiteOpenHelper.Configuration.builder(configuration.context)
            .name(configuration.name)
            .noBackupDirectory(configuration.useNoBackupDirectory)
            .allowDataLossOnRecovery(false)
            .callback(preserving)
            .build()
        return FrameworkSQLiteOpenHelperFactory().create(safe)
    }
}

class LibraryVersionException(val newer: Boolean) : IllegalStateException("Unsupported library version")
