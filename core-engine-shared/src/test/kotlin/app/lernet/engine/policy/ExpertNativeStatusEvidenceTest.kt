package app.lernet.engine.policy

import app.lernet.routing.policy.ExitLifecyclePolicy
import app.lernet.routing.policy.FolderPolicy
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ExpertNativeStatusEvidenceTest {
    @Test fun noUnknownNetworkFailureCanBeMistakenForRecoveryOrDisplayedVerbatim() {
        fun read(reason: String) = ExpertServiceReport.read(
            Json.parseToJsonElement("""{"running":true,"network_reason":$reason}""") as JsonObject, null
        ).networkFailure
        for (invalid in listOf("true", "1", "null", "\"\"", "\"private-native-secret\"", "{}", "[]")) {
            assertEquals("expert_status_unavailable", read(invalid))
        }
        for (known in listOf("expert_underlay_unavailable", "expert_route_capture_collision")) {
            assertEquals(known, read("\"$known\""))
        }
    }

    @Test fun onlyAnExplicitCurrentBooleanCanConfirmAStopOrAdvanceThePhysicalNetwork() {
        fun read(value: String, previous: Long? = 7) =
            ExpertServiceReport.read(Json.parseToJsonElement(value) as JsonObject, previous)
        val unknown = ExpertServiceReport(ExpertServiceReport.State.UNKNOWN, 7, false)
        for (invalid in listOf("0", "1", "null", "\"false\"", "\"true\"", "{}", "[]")) {
            assertEquals(unknown, read("""{"running":$invalid,"network_epoch":99}"""))
        }
        assertEquals(unknown, read("""{"network_epoch":9}"""))
        assertEquals(ExpertServiceReport.State.OUTDATED, read("""{"running":false,"network_epoch":6}""").state)
        assertEquals(ExpertServiceReport.State.OUTDATED, read("""{"running":true,"network_epoch":6}""").state)
        val stopped = ExpertServiceReport(ExpertServiceReport.State.STOPPED, 7, false)
        assertEquals(stopped, read("""{"running":false,"network_epoch":9}"""))
        assertEquals(stopped, read("""{"running":false}"""))
        val same = ExpertServiceReport(ExpertServiceReport.State.RUNNING, 7, false)
        assertEquals(same, read("""{"running":true,"network_epoch":"12"}"""))
        assertEquals(same, read("""{"running":true,"network_epoch":-1}"""))
        assertEquals(same, read("""{"running":true,"network_epoch":7}""", null))
        assertEquals(same.copy(networkEpoch = 9, networkChanged = true), read("""{"running":true,"network_epoch":9}"""))
    }

    @Test fun `retired members and unrelated channels cannot select an exit for the new generation`() {
        val life = ExitLifecyclePolicy()
        val folder = PolicyFolderExit(
            "generated", "group", listOf("ch"), listOf("one", "two", "other"),
            null, FolderPolicy("group"), life
        )
        val member = PolicyPhysicalExit("one", "b", listOf("ch"), life, "group")
        val index = ExpertFolderIndex(
            listOf(folder),
            listOf(
                member, member.copy(tag = "two", channelPath = emptyList()),
                member.copy(tag = "other", folderId = "other"), member.copy(tag = "old")
            )
        )
        fun body(vararg selected: String): JsonObject {
            val entries = selected.joinToString { """{"tag":"generated","selected_tag":"$it"}""" }
            return Json.parseToJsonElement("""{"folders":[$entries]}""") as JsonObject
        }
        assertEquals(mapOf("generated" to member.key), index.selected(body("one")))
        listOf("two", "other", "old", "unknown", "").forEach { assertTrue(index.selected(body(it)).isEmpty()) }
        assertTrue(index.selected(body("one", "one")).isEmpty())
        assertTrue(index.selected(body("one", "other")).isEmpty())
        assertTrue(index.selected(body()).isEmpty())
    }

    @Test fun `old sockets form a subset of active sockets`() {
        fun count(raw: String) = ExpertNativeStatusEvidence.drainingFlows(
            Json.parseToJsonElement("""{"draining_flows":$raw}""") as JsonObject, 3
        )
        assertEquals(2, count("2"))
        listOf("\"1\"", "4", "-1", "3.5", "null", "0").forEach { assertEquals(0, count(it)) }
    }

    @Test fun `flow identities match the native positive int64 contract on both platforms`() {
        for (value in listOf("1", "17", "9223372036854775807")) {
            val row = Json.parseToJsonElement("{\"id\":$value}") as JsonObject
            assertEquals(value, ExpertNativeStatusEvidence.flowId(row))
        }
        for (value in listOf("0", "-1", "1.5", "9223372036854775808", "\"17\"", "true", "null", "{}", "[]")) {
            val row = Json.parseToJsonElement("{\"id\":$value}") as JsonObject
            assertEquals(null, ExpertNativeStatusEvidence.flowId(row))
        }
    }

    @Test fun `cleanup evidence requires actual numeric revision and accepts only finite reason codes`() {
        val body = Json.parseToJsonElement(
            """{"retired_cleanup_failures":[
            {"revision":0,"reason":"exit_stop_failed","exit_tags":["b","a","b",4]},
            {"revision":1,"reason":"provider secret text"},
            {"revision":-1,"reason":"generation_stop_failed"},
            {"revision":"2","reason":"generation_stop_failed"},
            {"revision":1.5,"reason":"generation_stop_failed"},null
        ]}"""
        ) as JsonObject
        assertEquals(
            listOf(
                ExpertRetiredCleanupFailure(0, "exit_stop_failed", listOf("a", "b")),
                ExpertRetiredCleanupFailure(1, "expert_cleanup_pending")
            ),
            ExpertNativeStatusEvidence.retiredCleanupFailures(body),
        )
    }

    @Test fun `cleanup parser bounds row count exit tags and string size`() {
        val rows = List(140) { revision ->
            JsonObject(
                mapOf(
                    "revision" to JsonPrimitive(revision),
                    "reason" to JsonPrimitive("generation_stop_failed"),
                    "exit_tags" to JsonArray(List(140) { JsonPrimitive("$it-" + "x".repeat(200)) }),
                )
            )
        }
        val failures = ExpertNativeStatusEvidence.retiredCleanupFailures(
            JsonObject(mapOf("retired_cleanup_failures" to JsonArray(rows))),
        )
        assertEquals(128, failures.size)
        assertEquals(128, failures.first().exitTags.size)
        assertTrue(failures.all { failure -> failure.exitTags.all { it.length <= 128 } })
    }
}
