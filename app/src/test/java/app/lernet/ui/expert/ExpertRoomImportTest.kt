package app.lernet.ui.expert

import android.app.Application
import android.content.ActivityNotFoundException
import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.preferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import app.lernet.LerNetApp
import app.lernet.config.db.LerNetDatabase
import app.lernet.config.model.DnsPolicy
import app.lernet.config.model.FolderBoost
import app.lernet.config.model.FolderConnection
import app.lernet.config.model.Group
import app.lernet.config.policy.ExternalExitKind
import app.lernet.config.policy.ExternalExitProfiles
import app.lernet.config.policy.ExternalExitRequest
import app.lernet.config.policy.ImportSourceChanged
import app.lernet.config.policy.PolicyWorkspaceRepository
import app.lernet.config.policy.PolicyWorkspaceStore
import app.lernet.config.repo.ConfigRepository
import app.lernet.config.repo.EditorConflictException
import app.lernet.config.repo.EditorUpdate
import app.lernet.config.repo.LibrarySnapshot
import app.lernet.config.transfer.ArchiveOptions
import app.lernet.config.transfer.TransferBundle
import app.lernet.config.transfer.TransferCodec
import app.lernet.config.transfer.TransferGroup
import app.lernet.config.transfer.TransferOutbound
import app.lernet.config.transfer.TransferPoint
import app.lernet.config.transfer.TransferProfile
import app.lernet.config.transfer.TransferRule
import app.lernet.routing.ConditionCodec
import app.lernet.routing.MatchJoin
import app.lernet.settings.SettingsStore
import app.lernet.ui.home.HomeUiState
import app.lernet.ui.home.LibraryExportOffer
import app.lernet.ui.home.LibraryExportPicker
import app.lernet.ui.importcfg.importInto
import com.google.common.truth.Truth.assertThat
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = Application::class)
class ExpertRoomImportTest {
    private fun bundle(id: String) = TransferBundle(
        scope = "all",
        profiles = listOf(
            TransferProfile(
                id, "Test profile", "JSON_PASTE",
                listOf(
                    TransferOutbound(
                        "out-$id", "proxy", "socks", "{\"type\":\"socks\",\"server\":\"example.invalid\",\"server_port\":1080}",
                    )
                ),
                "out-$id", dnsPolicy = "PROFILE", dnsJson = "{}", modeOverride = "FULL_VPN"
            )
        ),
        groups = listOf(TransferGroup("group-$id", "Test group", listOf(id), true)),
        rules = listOf(TransferRule("rule-$id", id, sortIndex = 0, action = "proxy", processes = listOf("test.exe"))),
    )

    private class SelectionWrites(private val fail: Boolean) : DataStore<Preferences> {
        override val data = MutableStateFlow<Preferences>(emptyPreferences())

        override suspend fun updateData(transform: suspend (Preferences) -> Preferences): Preferences {
            if (fail) throw IOException("synthetic write failure")
            // A different choice made in the quick panel between review and completion wins.
            val chosen = preferencesOf(stringPreferencesKey("active_profile") to "later")
            return transform(chosen).also { data.value = it }
        }
    }

    @Test
    @Config(application = LerNetApp::class)
    fun anArchiveSavedToRoomDoesNotInviteASecondImportWhenPreferencesFail(): Unit = runBlocking {
        exerciseArchiveSelection(fail = true)
    }

    @Test
    @Config(application = LerNetApp::class)
    fun aLateArchiveSelectionCannotUndoAChoiceFromTheQuickPanel(): Unit = runBlocking {
        exerciseArchiveSelection(fail = false)
    }

    private suspend fun exerciseArchiveSelection(fail: Boolean) {
        val app = ApplicationProvider.getApplicationContext<LerNetApp>()
        val db = Room.inMemoryDatabaseBuilder(app, LerNetDatabase::class.java).build()
        try {
            val repository = ConfigRepository(
                db.profileDao(), db.outboundDao(), db.ruleNodeDao(), db.groupDao(), db.groupMemberDao(), database = db,
            )
            val settings = SettingsStore(SelectionWrites(fail))
            val review = repository.archives.review(TransferCodec.encode(bundle("imported")))
            val receipt = runCatching { review.importInto(repository, settings, app.expertCoordinator, false) }
            assertThat(repository.readLibrary().profiles).hasSize(1)
            assertThat(receipt.exceptionOrNull()).isNull()
            if (fail) {
                assertThat(receipt.getOrThrow()).isEqualTo("Библиотека сохранена. Выберите источник на пульте.")
            } else {
                assertThat(receipt.getOrThrow()).isNull()
                assertThat(settings.settings.first().activeProfileId).isEqualTo("later")
            }
        } finally {
            db.close()
        }
    }

    @Test fun folderNameInTheAndroidPickerKeepsAWholeEmojiAndTheRealExtension() {
        val label = "я".repeat(39) + "📼"
        fun name(value: String): String {
            val groups = listOf(Group("id", value, emptyList()))
            val home = HomeUiState(loading = false, groups = groups)
            val snapshot = LibrarySnapshot(emptyList(), groups, emptyList())
            val offer = requireNotNull(LibraryExportOffer.capture("id", home, snapshot, ExpertUiState()))
            val calls = mutableListOf<String>()
            assertThat(LibraryExportPicker().launch(offer, ArchiveOptions(false, false)) { calls.add(it) }).isTrue()
            return calls.single()
        }
        assertThat(name("$label и ещё")).isEqualTo("LerNET-$label.lernet.json")
        assertThat(name("Ночь\u202E/день")).isEqualTo("LerNET-Ночь__день.lernet.json")
    }

    @Test fun missingConsentAndRepeatedCallbacksCannotExpandAFolderExport(): Unit = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), LerNetDatabase::class.java).build()
        try {
            val repo = ConfigRepository(
                db.profileDao(),
                db.outboundDao(),
                db.ruleNodeDao(),
                db.groupDao(),
                db.groupMemberDao(),
                database = db
            )
            val one = bundle("in")
            val other = bundle("outside")
            val link = "https://sub.example/secret"
            repo.archives.restoreExact(
                one.copy(
                    groups = listOf(one.groups.single().copy(name = "Папка/один", subscriptionUrl = link)),
                    profiles = listOf(one.profiles.single().copy(subscriptionUrl = link)) + other.profiles
                )
            )
            val library = repo.readLibrary()
            val home = HomeUiState(
                loading = false, profiles = library.profiles, groups = library.groups, routeInventory = library.rules,
            )
            val offer = requireNotNull(LibraryExportOffer.capture("group-in", home, library, ExpertUiState()))
            assertThat(offer.contents.wholeLibrary).isFalse()
            assertThat(offer.contents.subscriptions).isEqualTo(1)
            assertThat(offer.contents.profiles).isEqualTo(1)
            assertThat(offer.toString()).doesNotContain(link)
            val picker = LibraryExportPicker()
            val local = ArchiveOptions(false, false)
            assertThat(picker.take()).isNull()
            assertThat(picker.launch(offer, local.copy(templates = true)) { error("folder only") }).isFalse()
            assertThat(picker.launch(offer, local) { throw ActivityNotFoundException() }).isFalse()
            assertThat(picker.take()).isNull()
            val calls = mutableListOf<String>()
            assertThat(picker.launch(offer, local) { calls.add(it) }).isTrue()
            assertThat(picker.launch(offer, local) { calls.add(it) }).isFalse()
            assertThat(calls).containsExactly("LerNET-Папка_один.lernet.json")
            val selected = requireNotNull(picker.take())
            assertThat(picker.take()).isNull()
            assertThat(LibraryExportPicker().take()).isNull()
            val raw = selected.offer.encode(selected.options, repo, home.settings) { _, _ -> error("folder only") }
            assertThat(raw).doesNotContain(link)
            assertThat(raw).doesNotContain("outside")
            assertThat(TransferCodec.decode(raw).scope).isEqualTo("group")
            val changedRules = library.copy(rules = library.rules.map { it.copy(action = "block") })
            assertThat(changedRules).isNotEqualTo(library)
            assertThat(LibraryExportOffer.capture("group-in", home, changedRules, ExpertUiState())).isNull()
            assertThat(LibraryExportOffer.capture("gone", home, library, ExpertUiState())).isNull()
            assertThat(LibraryExportOffer.capture(null, home.copy(profiles = emptyList()), library, ExpertUiState())).isNull()
            val stale = runCatching {
                offer.encode(local, repo, home.settings.copy(activeProfileId = "outside")) { _, _ -> error("folder only") }
            }
            assertThat(stale.exceptionOrNull()?.message).isEqualTo(ArchiveOptions.CHANGED)
            repo.archives.restoreExact(one.copy(rules = emptyList()))
            val changed = runCatching { offer.encode(local, repo, home.settings) { _, _ -> error("folder only") } }
            assertThat(changed.exceptionOrNull()?.message).isEqualTo(ArchiveOptions.CHANGED)
        } finally {
            db.close()
        }
    }

    @Test
    fun repeatedReviewKeepsExistingSubscriptionAndRemapsLocalFolderSettings(): Unit = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), LerNetDatabase::class.java).build()
        try {
            val repository = ConfigRepository(
                db.profileDao(),
                db.outboundDao(),
                db.ruleNodeDao(),
                db.groupDao(),
                db.groupMemberDao(),
                database = db
            )
            val link = "https://sub.example/private"
            val data = bundle("entry")
            val settings = FolderConnection(
                countries = mapOf("entry" to "NL"), boost = FolderBoost(enabled = true)
            )
            val incoming = data.copy(
                groups = listOf(data.groups.single().copy(subscriptionUrl = link, connection = settings)),
                profiles = listOf(data.profiles.single().copy(subscriptionUrl = link)),
                selectedProfileId = "entry", selectedFolderId = "group-entry"
            )
            val review = repository.archives.review(TransferCodec.encode(incoming))
            assertThat(db.profileDao().listProfiles()).isEmpty()
            repository.archives.restoreExact(incoming)
            repository.archives.importCopy(review.accepted(true)) { _, _ -> error("The library is no longer empty") }
            val copy = TransferCodec.decode(repository.archives.export())
            assertThat(copy.profiles).hasSize(2)
            assertThat(copy.groups).hasSize(2)
            val local = copy.profiles.single { it.subscriptionUrl == null }
            val folder = copy.groups.single { it.subscriptionUrl == null }
            assertThat(folder.profileIds).containsExactly(local.id)
            assertThat(folder.connection.boost.enabled).isFalse()
            assertThat(folder.connection.countries).containsExactly(local.id, "NL")
            assertThat(repository.routes.ownerForProfile(local.id).second!!.connection).isEqualTo(folder.connection)
            assertThat(copy.groups.single { it.subscriptionUrl == link }.profileIds).containsExactly("entry")
            assertThat(copy.rules.map { it.ownerId }).containsExactly("entry", local.id)
        } finally {
            db.close()
        }
    }

    @Test
    fun aFolderCopyNeverInventsRoutesOrAdoptsAnUnrelatedSubscription(): Unit = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), LerNetDatabase::class.java).build()
        try {
            val repository = ConfigRepository(
                db.profileDao(), db.outboundDao(), db.ruleNodeDao(), db.groupDao(), db.groupMemberDao(), database = db,
            )
            repository.archives.restoreExact(bundle("local").copy(groups = emptyList()))
            val saved = db.profileDao().listProfiles().single().copy(
                subscriptionUrl = "https://old.example/import", lastRefreshEpochMs = 88L, sortIndex = 42,
            )
            db.profileDao().updateProfile(saved)
            val source = bundle("other").copy(scope = "group", rules = emptyList())
            repository.archives.importCopy(TransferCodec.encode(source)) { _, _ -> error("The library is no longer empty") }

            val imported = repository.archives.exportBundle()
            assertThat(imported.rules.map { it.ownerId }).containsExactly("local")
            assertThat(imported.groups.single().profileIds).containsExactly(imported.profiles.last().id)
            assertThat(db.profileDao().listProfiles().first()).isEqualTo(saved)
            val owner = requireNotNull(repository.getProfile(imported.profiles.last().id))
            val fallback = requireNotNull(repository.routes.failoverTarget(owner.selectedOutboundId))
            assertThat(fallback.second.single().action).isEqualTo("proxy")
            assertThat(repository.archives.exportBundle()).isEqualTo(imported)
        } finally {
            db.close()
        }
    }

    @Test
    fun anImportThatCannotAppendMustNotMoveAFolderAheadOfExistingData(): Unit = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), LerNetDatabase::class.java).build()
        try {
            val repository = ConfigRepository(
                db.profileDao(), db.outboundDao(), db.ruleNodeDao(), db.groupDao(), db.groupMemberDao(), database = db,
            )
            repository.archives.restoreExact(bundle("old"))
            val full = db.groupDao().listGroups().single().copy(sortIndex = Int.MAX_VALUE)
            db.groupDao().upsertGroup(full)
            val before = repository.archives.exportBundle()
            val failure = runCatching { repository.archives.importCopy(bundle("copy")) }.exceptionOrNull()
            assertThat(failure).isInstanceOf(IllegalStateException::class.java)
            assertThat(repository.archives.exportBundle()).isEqualTo(before)
            assertThat(db.groupDao().listGroups()).containsExactly(full)
        } finally {
            db.close()
        }
    }

    @Test
    fun editorWritesSourceAndOutboundTogetherAndDetectsStaleDrafts() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), LerNetDatabase::class.java).build()
        try {
            val repository = ConfigRepository(
                db.profileDao(),
                db.outboundDao(),
                db.ruleNodeDao(),
                db.groupDao(),
                db.groupMemberDao(),
                database = db
            )
            val packageData = bundle("editor")
            repository.archives.restoreExact(packageData)
            val item = packageData.profiles.single()
            val oldJson = item.outbounds.single().singBoxJson
            val policy = DnsPolicy.PROFILE
            val before = requireNotNull(repository.routes.profileRoutes(item.id))
            val nextJson = oldJson.replace("1080", "1081")
            val extensions = """{"experiment":{"one":true}}"""
            fun update(name: String = item.name) = EditorUpdate.Local(
                item.selectedOutboundId, name, item.modeOverride, item.dnsJson, policy, extensions,
                listOf(before.profile.outbounds.single().copy(singBoxJson = nextJson))
            )
            val invalidEdit = runCatching { repository.routes.saveEditor(before, update(" ")) }
            assertThat(invalidEdit.exceptionOrNull()).isInstanceOf(IllegalArgumentException::class.java)
            assertThat(repository.getProfile(item.id)).isEqualTo(before.profile)
            repository.cassettes.rename(item.id, "Другое имя")
            val staleName = runCatching { repository.routes.saveEditor(before, update()) }
            assertThat(staleName.exceptionOrNull()).isInstanceOf(EditorConflictException::class.java)
            assertThat(repository.getProfile(item.id)?.name).isEqualTo("Другое имя")
            val current = requireNotNull(repository.routes.profileRoutes(item.id))
            val scheme = repository.routes.open(current.owner)
            repository.routes.save(scheme, current.effective.map { it.copy(action = "direct") }, "{}")
            assertThat(repository.getProfile(item.id)).isEqualTo(current.profile)
            assertThat(repository.routes.ownerForProfile(item.id).second?.hasRoutes).isTrue()
            val stalePath = runCatching { repository.routes.saveEditor(current, update()) }
            assertThat(stalePath.exceptionOrNull()).isInstanceOf(EditorConflictException::class.java)
            assertThat(repository.getProfile(item.id)).isEqualTo(current.profile)
            val reviewed = requireNotNull(repository.routes.profileRoutes(item.id))
            val result = repository.routes.saveEditor(reviewed, update())
            assertThat(result.profile).isEqualTo(repository.getProfile(item.id))
            assertThat(result.sameRules(reviewed)).isTrue()
            val stale = runCatching { repository.routes.saveEditor(reviewed, update("Старое")) }
            assertThat(stale.exceptionOrNull()).isInstanceOf(EditorConflictException::class.java)
            val stored = TransferCodec.decode(repository.archives.export()).profiles.single()
            assertThat(stored.outbounds.single().singBoxJson).isEqualTo(nextJson)
            assertThat(stored.extensionsJson).isEqualTo(extensions)
            assertThat(stored.dnsJson).isEqualTo(item.dnsJson)
        } finally {
            db.close()
        }
    }

    @Test
    fun legacyProfilesGainAnEmptyExtensionsColumnWithoutChangingTheirDns() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val factory = FrameworkSQLiteOpenHelperFactory()
        val helper = factory.create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .callback(object : SupportSQLiteOpenHelper.Callback(13) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        db.execSQL("CREATE TABLE profiles (id TEXT PRIMARY KEY NOT NULL, dnsJson TEXT)")
                        db.execSQL("INSERT INTO profiles VALUES ('legacy','{}')")
                    }
                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                }).build()
        )
        try {
            val previous = helper.writableDatabase
            LerNetDatabase.MIGRATION_13_14.migrate(previous)
            previous.query("SELECT dnsJson,extensionsJson FROM profiles WHERE id='legacy'").use {
                assertThat(it.moveToFirst()).isTrue()
                assertThat(it.getString(0)).isEqualTo("{}")
                assertThat(it.isNull(1)).isTrue()
            }
        } finally {
            helper.close()
        }
    }

    @Test
    fun exactWorkspaceKeepsDesktopAlternativeAndCoordinatesAlongsideOtherCanvasItems(): Unit = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), LerNetDatabase::class.java).build()
        try {
            val repo = ConfigRepository(
                db.profileDao(),
                db.outboundDao(),
                db.ruleNodeDao(),
                db.groupDao(),
                db.groupMemberDao(),
                database = db
            )
            val input = bundle("bridge")
            val point = TransferPoint(115.5f, 90f)
            val incoming = input.copy(
                profiles = listOf(input.profiles.single().copy(canvasLayout = """{"exit":{"x":35,"y":88}}""")),
                rules = listOf(
                    input.rules.single().copy(
                        join = "OR", domains = listOf("demo.invalid"),
                        ipCidrs = listOf("192.0.2.0/24"), position = point
                    )
                )
            )
            repo.archives.restoreExact(incoming)
            val out = TransferCodec.decode(repo.archives.export())
            assertThat(out.rules.single().join).isEqualTo("OR")
            assertThat(out.rules.single().position).isEqualTo(point)
            assertThat(out.profiles.single().canvasLayout).contains("exit")
            val actual = ConditionCodec.decodeStrict(repo.routes.nodes("bridge").single().blocksJson)
            assertThat(actual.join).isEqualTo(MatchJoin.OR)
            assertThat(actual.blocks.size).isAtLeast(2)
        } finally {
            db.close()
        }
    }

    private suspend fun <T> withAndroidMain(block: suspend () -> T): T = kotlinx.coroutines.withTimeout(20_000) {
        val work = async { block() }
        while (!work.isCompleted) {
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            kotlinx.coroutines.delay(10)
        }
        work.await()
    }

    @Test
    @Config(application = LerNetApp::class)
    fun anOldReplacementApprovalCannotEraseAnArchiveJustInstalledByTheCoordinator(): Unit = runBlocking {
        val app = ApplicationProvider.getApplicationContext<LerNetApp>()
        val coordinator = app.expertCoordinator
        withAndroidMain {
            val ready = coordinator.state.first { it.runtime != null && it.inventory != null || it.storageError != null }
            assertThat(ready.storageError).isNull()
            val old = ExpertExportOffer(ready)
            val added = coordinator.importArchive(TransferCodec.encode(bundle("first")), replace = true, approval = old)
            assertThat(added.selectSource).isTrue()
            assertThat(added.library.profiles.single().id).isEqualTo("first")
            val stale = runCatching {
                coordinator.importArchive(TransferCodec.encode(bundle("second")), replace = true, approval = old)
            }
            assertThat(stale.exceptionOrNull()).isInstanceOf(ImportSourceChanged::class.java)
            assertThat(coordinator.state.value.inventory?.profiles?.single()?.id).isEqualTo("first")
            val merged = coordinator.importArchive(TransferCodec.encode(bundle("second")), replace = false, approval = null)
            assertThat(merged.selectSource).isFalse()
            assertThat(merged.library.profiles).hasSize(2)
            assertThat(merged.library.profiles.first().id).isEqualTo("first")
        }
    }

    @Test
    fun addingAnExpertArchivePreservesLocalRefreshHistoryAndNeverDeletesAWorkingRow() = runBlocking {
        exerciseExpertImport(race = false)
    }

    @Test
    fun aLocalEditDuringImportSurvivesAndDoesNotLeaveABrokenRecoveryJournal() = runBlocking {
        exerciseExpertImport(race = true)
        exerciseExpertImport(race = true, replace = true)
    }

    private suspend fun exerciseExpertImport(race: Boolean, replace: Boolean = false) {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val db = Room.inMemoryDatabaseBuilder(app, LerNetDatabase::class.java).build()
        try {
            val repository = ConfigRepository(
                db.profileDao(), db.outboundDao(), db.ruleNodeDao(), db.groupDao(), db.groupMemberDao(), database = db,
            )
            val store = PolicyWorkspaceStore(app.cacheDir.resolve("fixture-${UUID.randomUUID()}.json").toPath())
            val workspace = PolicyWorkspaceRepository(store)
            repository.archives.restoreExact(bundle("local"))
            val dao = db.profileDao()
            val old = requireNotNull(dao.getProfile("local")).copy(lastRefreshEpochMs = 123456L)
            dao.updateProfile(old)
            workspace.open(repository.archives.exportBundle())
            val plan = workspace.previewImported(TransferCodec.encode(bundle("imported")), replace)
            if (race) {
                repository.cassettes.rename("local", "Поздняя правка")
            } else {
                db.openHelper.writableDatabase.execSQL(
                    "CREATE TRIGGER keep_local BEFORE DELETE ON profiles WHEN OLD.id = 'local' " +
                        "BEGIN SELECT RAISE(ABORT, 'unexpected deletion of local profile'); END",
                )
            }
            val applied = runCatching {
                workspace.commitImported(plan) { incoming ->
                    runBlocking { repository.archives.restoreExact(incoming, plan.before.legacy, replace) }
                }
            }
            if (race) {
                assertThat(repository.readLibrary().profiles.map { it.name }).containsExactly("Поздняя правка")
                assertThat(applied.exceptionOrNull()).isInstanceOf(ImportSourceChanged::class.java)
            } else {
                assertThat(applied.exceptionOrNull()).isNull()
                assertThat(repository.readLibrary().profiles).hasSize(2)
                assertThat(dao.getProfile("local")).isEqualTo(old)
            }
            assertThat(store.loadPendingImport()).isNull()
            val reopened = PolicyWorkspaceRepository(store).open(repository.archives.exportBundle())
            assertThat(reopened.legacy).isEqualTo(repository.archives.exportBundle())
        } finally {
            db.close()
        }
    }

    @Test
    fun inspectingAnEmptyFolderAndEvaluatingItsReserveLeaveTheArchiveUnchanged() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val db = Room.inMemoryDatabaseBuilder(app, LerNetDatabase::class.java).build()
        try {
            val repository = ConfigRepository(
                db.profileDao(), db.outboundDao(), db.ruleNodeDao(), db.groupDao(), db.groupMemberDao(), database = db,
            )
            val source = bundle("local").copy(rules = emptyList())
            repository.archives.restoreExact(source)
            val snapshot = repository.archives.exportBundle()
            val opened = repository.routes.open("grp_group-local")
            assertThat(repository.archives.exportBundle()).isEqualTo(snapshot)
            val (profile, effective) = requireNotNull(repository.routes.failoverTarget("out-local"))
            assertThat(profile.id).isEqualTo("local")
            assertThat(effective.single().action).isEqualTo("proxy")
            assertThat(effective.single().profileId).isEqualTo(opened.owner)
            assertThat(repository.archives.exportBundle()).isEqualTo(snapshot)
            assertThat(repository.readLibrary().groups.single().hasRoutes).isFalse()
            val saved = repository.routes.save(opened, effective, "{}")
            assertThat(saved.nodes).isEqualTo(effective)
            assertThat(repository.readLibrary().groups.single().hasRoutes).isTrue()
            assertThat(repository.routes.open(opened.owner)).isEqualTo(saved)
        } finally {
            db.close()
        }
    }

    @Test
    fun exactImportRetainsIdsPlatformFieldsAndAddsNoCatchAll() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), LerNetDatabase::class.java).build()
        try {
            val repository = ConfigRepository(
                db.profileDao(), db.outboundDao(), db.ruleNodeDao(), db.groupDao(), db.groupMemberDao(), database = db,
            )
            val expected = bundle("shared-id")
            repository.archives.restoreExact(expected)
            val actual = TransferCodec.decode(repository.archives.export())
            assertThat(actual.profiles).isEqualTo(expected.profiles)
            assertThat(actual.groups).isEqualTo(expected.groups)
            assertThat(actual.rules).isEqualTo(expected.rules)
        } finally {
            db.close()
        }
    }

    @Test
    fun roomRollbackRetainsOldInventoryWhenInsertionFailsAfterDeletion() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), LerNetDatabase::class.java).build()
        try {
            val repository = ConfigRepository(
                db.profileDao(), db.outboundDao(), db.ruleNodeDao(), db.groupDao(), db.groupMemberDao(), database = db,
            )
            val original = bundle("original")
            repository.archives.restoreExact(original)
            db.openHelper.writableDatabase.execSQL(
                "CREATE TRIGGER fail_new_outbound BEFORE INSERT ON outbounds WHEN NEW.id = 'out-replacement' " +
                    "BEGIN SELECT RAISE(ABORT, 'fixture insertion failure'); END",
            )
            val result = runCatching { repository.archives.restoreExact(bundle("replacement")) }
            assertThat(result.isFailure).isTrue()
            assertThat(TransferCodec.decode(repository.archives.export())).isEqualTo(original)
        } finally {
            db.close()
        }
    }

    @Test
    fun externalEditRetainsReferencesOrderAndMetadataAndRejectsStaleEditor() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), LerNetDatabase::class.java).build()
        try {
            val repository = ConfigRepository(
                db.profileDao(), db.outboundDao(), db.ruleNodeDao(), db.groupDao(),
                db.groupMemberDao(), nowMs = { 1000L }, database = db
            )
            val original = bundle("external")
            repository.archives.restoreExact(original)
            val expected = TransferCodec.decode(repository.archives.export()).profiles.single()
            val originalEntity = requireNotNull(db.profileDao().getProfile(expected.id))
            val updated = repository.cassettes.saveExternalExit(
                ExternalExitRequest(ExternalExitKind.SOCKS5, "Changed name", "proxy.example.invalid", 2080), expected,
            )
            val after = TransferCodec.decode(repository.archives.export())
            assertThat(updated.id).isEqualTo(expected.id)
            assertThat(updated.selectedOutboundId).isEqualTo(expected.selectedOutboundId)
            assertThat(after.rules).isEqualTo(original.rules)
            assertThat(after.groups).isEqualTo(original.groups)
            assertThat(updated.dnsJson).isEqualTo(expected.dnsJson)
            assertThat(updated.modeOverride).isEqualTo(expected.modeOverride)
            val entity = requireNotNull(db.profileDao().getProfile(expected.id))
            assertThat(entity.createdAtEpochMs).isEqualTo(originalEntity.createdAtEpochMs)
            assertThat(entity.sortIndex).isEqualTo(originalEntity.sortIndex)
            assertThat(ExternalExitProfiles.describe(updated)?.port).isEqualTo(2080)
            val stale = runCatching {
                repository.cassettes.saveExternalExit(
                    ExternalExitRequest(ExternalExitKind.HTTP, "Stale name", "proxy.example.invalid", 8080), expected,
                )
            }
            assertThat(stale.isFailure).isTrue()
            assertThat(TransferCodec.decode(repository.archives.export())).isEqualTo(after)
        } finally {
            db.close()
        }
    }

    @Test
    fun failedExternalEditRollsBackProfileAndSuccessfulCreateAddsNoImplicitRules() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), LerNetDatabase::class.java).build()
        try {
            val repository = ConfigRepository(
                db.profileDao(), db.outboundDao(), db.ruleNodeDao(), db.groupDao(),
                db.groupMemberDao(), database = db
            )
            val original = bundle("external")
            repository.archives.restoreExact(original)
            db.openHelper.writableDatabase.execSQL(
                "CREATE TRIGGER fail_external_outbound BEFORE INSERT ON outbounds WHEN NEW.id = 'out-external' " +
                    "BEGIN SELECT RAISE(ABORT, 'fixture insertion failure'); END",
            )
            val failed = runCatching {
                repository.cassettes.saveExternalExit(
                    ExternalExitRequest(ExternalExitKind.SOCKS5, "Unsaved name", "proxy.example.invalid", 2080),
                    original.profiles.single()
                )
            }
            assertThat(failed.isFailure).isTrue()
            assertThat(TransferCodec.decode(repository.archives.export())).isEqualTo(original)
            val created = repository.cassettes.saveExternalExit(
                ExternalExitRequest(ExternalExitKind.SOCKS5, "New external", "127.0.0.1", 1080)
            )
            val after = TransferCodec.decode(repository.archives.export())
            assertThat(after.profiles.map { it.id }).containsExactly("external", created.id).inOrder()
            assertThat(after.rules).isEqualTo(original.rules)
            assertThat(after.groups).isEqualTo(original.groups)
        } finally {
            db.close()
        }
    }
}
