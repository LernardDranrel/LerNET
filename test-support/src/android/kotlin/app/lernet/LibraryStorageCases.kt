package app.lernet

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import app.lernet.config.db.LerNetDatabase
import app.lernet.config.model.DnsPolicy
import app.lernet.config.repo.ConfigRepository
import app.lernet.engine.compile.GeoRuleSetStore
import app.lernet.routing.GeoRuleSets
import java.io.File
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

/** Only random databases in the test context. Never touch the installed library. */
internal class LibraryStorageCases(private val context: Context) {
    private suspend fun scenario(run: suspend (String) -> Unit) = withContext(Dispatchers.IO) {
        val name = "test-library-${UUID.randomUUID()}.db"
        check(!context.getDatabasePath(name).exists())
        try { run(name) } finally { context.deleteDatabase(name) }
    }

    private fun seed(name: String, data: SQLiteDatabase.() -> Unit) {
        context.openOrCreateDatabase(name, Context.MODE_PRIVATE, null).use(data)
    }

    private suspend fun open(name: String): LibraryRead<app.lernet.config.repo.LibrarySnapshot> {
        val db = LerNetDatabase.create(context, name)
        val repository = ConfigRepository(db.profileDao(), db.outboundDao(), db.ruleNodeDao(), db.groupDao(),
            db.groupMemberDao(), database = db)
        return try {
            withTimeout(12_000) {
                watchLibraryData(MutableStateFlow(0L), {}, source = repository::observeLibrary).first()
            }
        } finally { db.close() }
    }

    fun checkLocalRuleSets() {
        val root = java.nio.file.Files.createTempDirectory(context.cacheDir.toPath(), "rules-").toFile()
        val local = object : android.content.ContextWrapper(context) {
            override fun getFilesDir(): File = root
        }
        val dir = File(GeoRuleSetStore.directory(local))
        GeoRuleSetStore.prepareFor(local, """{"path":"boost-routes/automatic.srs"}""")
        check(!dir.exists())
        val names = GeoRuleSets.bundled.map { GeoRuleSets.fileName(it) }
        fun asset(name: String) = context.assets.open("rule-set/$name").use { it.readBytes() }
        val valid = File(dir, names[0])
        val invalid = File(dir, names[1])
        check(dir.mkdirs())
        try {
            valid.writeBytes(asset(valid.name))
            check(valid.setLastModified(1_700_000_000_000L))
            val stamp = valid.lastModified()
            invalid.writeBytes(ByteArray(asset(invalid.name).size))
            GeoRuleSetStore.prepareFor(local, """{"path":"${invalid.name}"}""")
            check(valid.lastModified() == stamp)
            check(dir.list()?.size == names.size)
            check(names.all { name -> File(dir, name).readBytes().contentEquals(asset(name)) })
        } finally {
            names.forEach { File(dir, it).delete() }
            dir.delete()
            root.delete()
        }
    }

    suspend fun checkUnknownVersion() = scenario { name ->
        seed(name) {
            execSQL("CREATE TABLE profiles(id TEXT PRIMARY KEY NOT NULL, memo TEXT NOT NULL)")
            execSQL("INSERT INTO profiles VALUES('test', 'keep')")
            version = 100
        }
        check(open(name).failure == LibraryIssue.NEWER) { "Expected newer library" }
        seed(name) {
            check(version == 100)
            rawQuery("SELECT memo FROM profiles WHERE id='test'", null).use {
                check(it.moveToFirst() && it.getString(0) == "keep")
            }
        }
    }

    suspend fun checkDamagedFile() = scenario { name ->
        val file = context.getDatabasePath(name)
        file.parentFile?.mkdirs()
        val damaged = ByteArray(8192) { ((it % 29) + 32).toByte() }
        file.writeBytes(damaged)
        val status = open(name)
        check(status.failure == LibraryIssue.DAMAGED) { "Unexpected read outcome: ${status.failure}" }
        check(file.exists() && file.readBytes().contentEquals(damaged)) { "Corruption handler replaced the original" }
        check(open(name).failed)
        check(file.readBytes().contentEquals(damaged))
        val bytes = java.io.ByteArrayOutputStream()
        app.lernet.ui.home.writeLibraryRecovery(file, bytes)
        java.util.zip.ZipInputStream(bytes.toByteArray().inputStream()).use {
            check(it.nextEntry.name == "lernet.db")
            check(it.readBytes().contentEquals(damaged))
        }
    }

    suspend fun checkUpgrade() = scenario { name ->
        // Independent version 2 input, before per-profile DNS, pipe labels or folder settings.
        seed(name) {
            execSQL("CREATE TABLE profiles(id TEXT PRIMARY KEY NOT NULL, name TEXT NOT NULL, " +
                "createdAtEpochMs INTEGER NOT NULL, updatedAtEpochMs INTEGER NOT NULL, source TEXT NOT NULL, " +
                "selectedOutboundId TEXT NOT NULL, subscriptionUrl TEXT, lastRefreshEpochMs INTEGER, dnsJson TEXT)")
            execSQL("CREATE TABLE groups(id TEXT PRIMARY KEY NOT NULL, name TEXT NOT NULL)")
            execSQL("CREATE TABLE group_members(groupId TEXT NOT NULL, profileId TEXT NOT NULL, sortIndex INTEGER NOT NULL, " +
                "PRIMARY KEY(groupId, profileId))")
            execSQL("CREATE TABLE outbounds(id TEXT PRIMARY KEY NOT NULL, profileId TEXT NOT NULL, tag TEXT NOT NULL, " +
                "type TEXT NOT NULL, singBoxJson TEXT NOT NULL)")
            execSQL("CREATE TABLE rule_nodes(id TEXT PRIMARY KEY NOT NULL, profileId TEXT NOT NULL, parentId TEXT, " +
                "enabled INTEGER NOT NULL, sortIndex INTEGER NOT NULL, action TEXT NOT NULL, appsJson TEXT NOT NULL, " +
                "domainsJson TEXT NOT NULL, suffixesJson TEXT NOT NULL, cidrsJson TEXT NOT NULL, geoipJson TEXT NOT NULL)")
            listOf("group_members", "outbounds", "rule_nodes").forEach { table ->
                execSQL("CREATE INDEX index_${table}_profileId ON $table(profileId)")
            }
            execSQL("CREATE INDEX index_rule_nodes_parentId ON rule_nodes(parentId)")
            execSQL("INSERT INTO profiles VALUES('p','Работа',10,20,'JSON_PASTE','x',NULL,NULL,'{}')")
            execSQL("INSERT INTO outbounds VALUES('x','p','test','socks','{\"type\":\"socks\"}')")
            execSQL("INSERT INTO groups VALUES('g','Основная')")
            execSQL("INSERT INTO group_members VALUES('g','p',0)")
            execSQL("INSERT INTO rule_nodes VALUES('r','p',NULL,1,0,'proxy','[]','[\"test.example\"]','[]','[]','[]')")
            version = 2
        }
        val state = checkNotNull(open(name).current) { "Could not read the supported version" }
        val member = state.profiles.single()
        check(member.name == "Работа" && member.selectedOutbound()?.id == "x")
        check(member.dnsPolicy == DnsPolicy.UNDERLAY)
        check(state.groups.single().profileIds == listOf("p"))
        check(state.rules.single().domains == listOf("test.example"))
        check(state == open(name).current)
    }
}
