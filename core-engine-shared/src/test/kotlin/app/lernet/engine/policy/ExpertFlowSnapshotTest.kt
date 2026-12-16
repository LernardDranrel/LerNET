package app.lernet.engine.policy

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ExpertFlowSnapshotTest {
    private val key = ExpertExitKey("selected", folderId = "work")
    private val tun = TunIdentity("same", "abc")
    private fun read(rows: String) = ExpertFlowSnapshot.read(
        Json.parseToJsonElement("""{"flows":[$rows],"flow_dropped_count":12,"flow_history_limit":500}""").jsonObject,
        mapOf("member" to key), tun, 22, 1_000,
    )

    @Test fun reducedMetadataIsExplicitAndIdsRoundTripWithoutFloatingPointCoercion() {
        val rows = read(
            """
            {"id":9223372036854775807,"destination":"a.example","limited":true,"upload_bytes":0,"download_bytes":12},
            {"id":1,"destination":"b.example","limited":"true"}
        """
        ).connections
        assertTrue(rows.first().detailsLimited)
        assertTrue(rows.first().countersKnown)
        assertEquals(12L, rows.first().downloadedBytes)
        assertFalse(rows.last().detailsLimited)
        assertEquals(listOf(Long.MAX_VALUE, 1L), ExpertNativeStatusEvidence.nativeFlowIds(rows.map { it.id }.toSet()))
        for (invalid in listOf("-1", "01", "0", "1.0", "1e2", "+2", "18446744073709551615", " 1", "one")) {
            assertTrue(runCatching { ExpertNativeStatusEvidence.nativeFlowIds(setOf(invalid)) }.isFailure)
        }
        assertTrue(runCatching { ExpertNativeStatusEvidence.nativeFlowIds(emptySet()) }.isFailure)
        assertTrue(runCatching { ExpertNativeStatusEvidence.nativeFlowIds((1..501).mapTo(hashSetOf()) { it.toString() }) }.isFailure)
    }

    @Test fun physicalChoiceOldRevisionAndFallbackAreIndependentOfThePollRevision() {
        val batch =
            read(
                """
            {"id":1,"destination":"work.example:443","outbound":"folder","selected_outbound":"member",
             "revision":21,"state":"active","closed":false,"upload_bytes":0,"download_bytes":0,
             "packages":["test.app",22,"test.app"],"node_ids":["shared"],"started_ms":900},
            {"id":2,"destination":"direct.example:443","outbound":"direct","reason":"direct_fallback","revision":22},
            {"id":3,"destination":"blocked.example:443","outbound":"member","state":"blocked","reason":"policy_updated_block","closed":true}
        """
            )
        assertEquals(22L, batch.revision)
        assertEquals(12L, batch.droppedCount)
        assertEquals(setOf("1", "2", "3"), batch.visibleFlowIds)
        assertTrue(batch.connections.all { it.identity == tun && it.observedAtMs == 1_000L })
        val first = batch.connections[0]
        assertEquals(ExpertFlowPath.EXIT, first.path)
        assertEquals(key, first.exit)
        assertEquals(21L, first.policyRevision)
        assertEquals("test.app", first.application)
        assertTrue(first.countersKnown)
        assertEquals(ExpertFlowPath.FALLBACK, batch.connections[1].path)
        assertFalse(batch.connections[1].countersKnown)
        assertEquals(ExpertFlowPath.BLOCK, batch.connections[2].path)
        assertNull(batch.connections[2].exit)
    }

    @Test fun ambiguousIdsBrokenTypesAndProviderMessagesCannotBecomeEvidence() {
        val batch =
            read(
                """
            {"id":1,"destination":"old.example:443"},{"id":1,"destination":"new.example:443"},
            {"id":"3","destination":"ignore.example:443"},
            {"id":4,"destination":"missing.example:443","state":"private-message","outbound":"private-message",
             "error_stage":"private-message","error_reason":"private-message","close_reason":"private-message",
             "reason":"private-message","upload_bytes":"412","download_bytes":-1,"closed":"false",
             "source_port":65536,"destination_port":-1,"revision":-2,"started_ms":0,"process":["private-message"]}
        """
            )
        val row = batch.connections.single()
        assertEquals("4", row.id)
        assertEquals(null, row.startedAtMs)
        assertNull(row.policyRevision)
        assertNull(row.active)
        assertNull(row.destinationPort)
        assertNull(row.sourcePort)
        assertFalse(row.countersKnown)
        assertFalse(batch.toString().contains("private-message"))
    }

    @Test(expected = IllegalArgumentException::class)
    fun refuseOversizeBatch() {
        read(List(501) { "{}" }.joinToString(","))
    }
}
