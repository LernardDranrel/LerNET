package app.lernet.subscription

import android.app.Application
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.lernet.config.db.LerNetDatabase
import app.lernet.config.model.DnsPolicy
import app.lernet.config.model.NormalizedOutbound
import app.lernet.config.model.ProfileSource
import app.lernet.config.parse.ImportedProfileDraft
import app.lernet.config.repo.ConfigRepository
import app.lernet.config.repo.EditorConflictException
import app.lernet.config.repo.EditorUpdate
import app.lernet.config.subscription.SubscriptionChanged
import app.lernet.config.subscription.SubscriptionOrigin
import app.lernet.config.subscription.SubscriptionRefresh
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = Application::class)
class SubscriptionRepositoryTest {
    private val url = "https://sub.example/s"
    private fun draft(name: String, server: String, uuid: String = "u1"): ImportedProfileDraft {
        val o = NormalizedOutbound(
            "n-$name-$uuid",
            "proxy",
            "vless",
            """{"type":"vless","tag":"proxy","server":"$server","server_port":443,"uuid":"$uuid"}"""
        )
        return ImportedProfileDraft(name, ProfileSource.SUBSCRIPTION, listOf(o), o.id, url)
    }

    @Test fun observerNeverSeesHalfAnImportOrOldMembershipTogetherWithNewProfiles(): Unit = runBlocking {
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
            val group = repo.folders.upsert("Команда")
            val revisions = Channel<Int>(Channel.UNLIMITED)
            val job = launch(Dispatchers.IO) {
                repo.observeLibrary().collect { state ->
                    assertThat(state.profiles.map { it.id }).containsExactlyElementsIn(state.groups.single().profileIds)
                    state.profiles.forEach { assertThat(it.selectedOutbound()).isNotNull() }
                    assertThat(state.toString()).doesNotContain("token")
                    revisions.send(state.profiles.size)
                }
            }
            suspend fun awaitCount(n: Int) = withTimeout(5_000) {
                while (revisions.receive() != n) { /* allow duplicate invalidations */ }
            }
            try {
                awaitCount(0)
                for (i in 1..8) {
                    repo.importDrafts(
                        listOf(
                            draft("Тест $i", "test$i.example", "token-$i").copy(
                                source = ProfileSource.JSON_PASTE, subscriptionUrl = null
                            )
                        ),
                        destinationId = group
                    )
                    awaitCount(i)
                }
                val inventory = repo.readLibrary()
                assertThat(inventory.profiles).isEqualTo(repo.profiles.first())
                assertThat(inventory.groups).isEqualTo(repo.groups.first())
                assertThat(inventory.rules).isEqualTo(repo.ruleNodes.first())
            } finally {
                job.cancelAndJoin()
            }
        } finally {
            db.close()
        }
    }

    @Test
    fun refreshUpdatesInPlaceAddsToFolderAndRemovesGone(): Unit = runBlocking {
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
            val ids = repo.importDrafts(listOf(draft("DE", "de.example"), draft("NL", "nl.example"), draft("SE", "se.example")))
            val folderId = repo.folders.upsert("Подписка")
            repo.folders.setMembers(folderId, ids)
            repo.cassettes.rename(ids[1], "Мой NL")
            assertThat(repo.getProfile(ids[1])!!.name).isEqualTo("NL")
            assertThat(repo.cassettes.delete(ids[1])).isFalse()
            val before = repo.subscriptions.configs(url)
            val origins = mapOf(
                ids[0] to SubscriptionOrigin("DE", SubscriptionRefresh.hashOf(before.first { it.id == ids[0] }.outbounds)),
                ids[1] to SubscriptionOrigin("NL", SubscriptionRefresh.hashOf(before.first { it.id == ids[1] }.outbounds)),
                ids[2] to SubscriptionOrigin("SE", SubscriptionRefresh.hashOf(before.first { it.id == ids[2] }.outbounds)),
            )
            val plan = SubscriptionRefresh.plan(
                before,
                listOf(draft("DE", "de.example", "u2"), draft("NL", "nl.example", "u3"), draft("FI", "fi.example")),
                origins
            )
            val added = repo.subscriptions.applyPlan(url, plan, DnsPolicy.UNDERLAY)

            val de = repo.getProfile(ids[0])!!
            assertThat(de.selectedOutboundId).isEqualTo(before.first { it.id == ids[0] }.selectedOutboundId)
            assertThat(de.outbounds.single().singBoxJson).contains("u2")
            assertThat(repo.getProfile(ids[1])!!.name).isEqualTo("NL")
            assertThat(repo.getProfile(ids[2])).isNull()
            val fi = repo.getProfile(added.single())!!
            assertThat(fi.subscriptionUrl).isEqualTo(url)
            assertThat(fi.dnsPolicy).isEqualTo(DnsPolicy.UNDERLAY)
            val folder = repo.groups.first().single()
            assertThat(folder.subscriptionUrl).isEqualTo(url)
            assertThat(folder.profileIds).containsExactly(ids[0], ids[1], added.single()).inOrder()
        } finally {
            db.close()
        }
    }

    @Test fun providerDnsAndNamesRefreshWithoutRemappingTheOtherExit(): Unit = runBlocking {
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
            val one = draft("DE", "one.example")
            val two = draft("NL", "two.example").outbounds.single().copy(tag = "secondary")
            val pool = one.copy(outbounds = one.outbounds + two, selectedOutboundId = two.id, dnsJson = """{"final":"old"}""")
            val id = repo.importDrafts(listOf(pool), DnsPolicy.PROFILE, adoptUrl = url).single()
            val old = repo.subscriptions.configs(url).single()
            val next = pool.copy(dnsJson = """{"final":"new"}""")
            repo.subscriptions.applyPlan(url, SubscriptionRefresh.plan(listOf(old), listOf(next), emptyMap()))
            val saved = requireNotNull(repo.getProfile(id))
            assertThat(saved.dnsPolicy).isEqualTo(DnsPolicy.PROFILE)
            assertThat(saved.dnsJson).isEqualTo(next.dnsJson)
            assertThat(saved.outbounds.map { it.id }).containsExactlyElementsIn(old.outbounds.map { it.id })
            assertThat(saved.selectedOutboundId).isEqualTo(old.selectedOutboundId)
            val chosen = saved.outbounds.first { it.id != saved.selectedOutboundId }.id
            val stale = SubscriptionRefresh.plan(repo.subscriptions.configs(url), listOf(next.copy(dnsJson = null)), emptyMap())
            val beforeChoice = requireNotNull(repo.routes.profileRoutes(id))
            val forbidden = EditorUpdate.Local(chosen, "Новое имя", null, null, DnsPolicy.TUNNEL, null, saved.outbounds)
            assertThat(runCatching { repo.routes.saveEditor(beforeChoice, forbidden) }.exceptionOrNull())
                .isInstanceOf(EditorConflictException::class.java)
            assertThat(repo.getProfile(id)).isEqualTo(saved)
            repo.routes.saveEditor(beforeChoice, EditorUpdate.Subscription(chosen))
            val previous = EditorUpdate.Subscription(saved.selectedOutboundId)
            assertThat(runCatching { repo.routes.saveEditor(beforeChoice, previous) }.exceptionOrNull())
                .isInstanceOf(EditorConflictException::class.java)
            assertThat(runCatching { repo.subscriptions.applyPlan(url, stale) }.exceptionOrNull())
                .isInstanceOf(SubscriptionChanged::class.java)
            val rotated = next.copy(dnsJson = null, outbounds = next.outbounds.reversed())
            val plan = SubscriptionRefresh.plan(repo.subscriptions.configs(url), listOf(rotated), emptyMap())
            repo.subscriptions.applyPlan(url, plan)
            val result = requireNotNull(repo.getProfile(id))
            assertThat(result.dnsJson).isNull()
            assertThat(result.selectedOutboundId).isEqualTo(chosen)
            assertThat(result.selectedOutbound()!!.singBoxJson).contains("one.example")
            assertThat(result.outbounds.map { it.id }).containsExactlyElementsIn(saved.outbounds.map { it.id }.reversed()).inOrder()
        } finally {
            db.close()
        }
    }

    @Test fun editorChecksDormantRowsAndPreservesOrderWithoutReplacingExitIds(): Unit = runBlocking {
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
            val one = draft("DE", "one.example")
            val two = draft("NL", "two.example").outbounds.single().copy(tag = "secondary")
            val pool = one.copy(outbounds = one.outbounds + two, subscriptionUrl = null)
            val id = repo.importDrafts(listOf(pool), DnsPolicy.TUNNEL).single()
            val old = requireNotNull(repo.getProfile(id))
            val first = old.outbounds.first()
            val second = old.outbounds.last()
            val before = requireNotNull(repo.routes.profileRoutes(id))
            val preferred = first.copy(singBoxJson = first.singBoxJson.replace("one.example", "new.example"))
            val standby = second.copy(singBoxJson = second.singBoxJson.replace("two.example", "other.example"))
            fun edit(next: List<NormalizedOutbound>, selected: String) = EditorUpdate.Local(
                selected, old.name, old.modeOverride, old.dnsJson, old.dnsPolicy, old.extensionsJson, next
            )
            val current = repo.routes.saveEditor(before, edit(listOf(first, standby), first.id))
            assertThat(runCatching { repo.routes.saveEditor(before, edit(listOf(preferred, second), second.id)) }.exceptionOrNull())
                .isInstanceOf(EditorConflictException::class.java)
            assertThat(current.profile.outbounds).containsExactly(first, standby).inOrder()
            assertThat(current.profile).isEqualTo(repo.getProfile(id))
            val reordered = runCatching { repo.routes.saveEditor(current, edit(listOf(standby, first), first.id)) }
            assertThat(reordered.exceptionOrNull()).isInstanceOf(IllegalArgumentException::class.java)
            assertThat(repo.getProfile(id)).isEqualTo(current.profile)
            val finished = repo.routes.saveEditor(current, edit(listOf(preferred, standby), standby.id))
            val stored = requireNotNull(repo.getProfile(id))
            assertThat(stored.outbounds).containsExactly(preferred, standby).inOrder()
            assertThat(stored.selectedOutboundId).isEqualTo(standby.id)
            assertThat(runCatching { repo.routes.saveEditor(finished, EditorUpdate.Subscription(first.id)) }.exceptionOrNull())
                .isInstanceOf(EditorConflictException::class.java)
        } finally {
            db.close()
        }
    }

    @Test fun delayedRefreshCannotResurrectAnErasedFolderOrWriteALateAddition(): Unit = runBlocking {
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
            repo.importDrafts(listOf(draft("DE", "de.example")), adoptUrl = url)
            val plan = SubscriptionRefresh.plan(repo.subscriptions.configs(url), listOf(draft("CH", "ch.example")), emptyMap())
            repo.folders.delete(repo.groups.first().single().id)
            assertThat(runCatching { repo.subscriptions.applyPlan(url, plan) }.exceptionOrNull())
                .isInstanceOf(SubscriptionChanged::class.java)
            assertThat(repo.groups.first()).isEmpty()
            assertThat(repo.profiles.first()).isEmpty()
        } finally {
            db.close()
        }
    }

    @Test fun wholeBatchRollsBackOnFailureAndRepeatedPayloadUsesIndependentIds(): Unit = runBlocking {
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
            val de = draft("DE", "de.example")
            assertThat(
                runCatching { repo.importDrafts(listOf(de, de.copy(selectedOutboundId = "bad")), adoptUrl = url) }.isFailure
            ).isTrue()
            assertThat(repo.profiles.first()).isEmpty()
            assertThat(repo.ruleNodes.first()).isEmpty()
            assertThat(repo.groups.first()).isEmpty()
            val ids = repo.importDrafts(listOf(de, de), adoptUrl = url)
            assertThat(repo.groups.first().single().profileIds).containsExactlyElementsIn(ids).inOrder()
            assertThat(repo.profiles.first().map { it.selectedOutbound()!!.id }.distinct()).hasSize(2)
        } finally {
            db.close()
        }
    }

    @Test
    fun duplicateLeavesTheSubscription(): Unit = runBlocking {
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
            val id = repo.importDrafts(listOf(draft("DE", "de.example"))).single()
            val copy = repo.cassettes.duplicate(id)!!
            assertThat(repo.getProfile(copy)!!.subscriptionUrl).isNull()
            assertThat(repo.subscriptions.urls()).containsExactly(url)
        } finally {
            db.close()
        }
    }
}
