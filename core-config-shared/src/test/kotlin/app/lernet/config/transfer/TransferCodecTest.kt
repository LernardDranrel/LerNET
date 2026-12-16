package app.lernet.config.transfer

import app.lernet.config.policy.PolicyMigration
import app.lernet.routing.BoardShift
import app.lernet.routing.policy.PolicyCanvasPoint
import app.lernet.routing.policy.PolicyScope
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class TransferCodecTest {
    private val sample = TransferBundle(
        scope = "group",
        groups = listOf(TransferGroup("folder", "Семья", listOf("profile"), autoSwap = true)),
        profiles = listOf(
            TransferProfile(
                "profile", "VPN", "VLESS",
                listOf(TransferOutbound("out", "proxy", "vless", "{\"server\":\"example.org\"}")), "out"
            )
        ),
        rules = listOf(TransferRule("rule", "grp_folder", sortIndex = 0, action = "direct", geoip = listOf("ru"))),
    )

    @Test fun theManualOffsetFollowsTheRuleAcrossBothArchiveFormatsAndExpertMigration() {
        val moved = TransferPoint(44f, 139f, BoardShift(8f, -4f))
        val rules = sample.rules.map { it.copy(position = moved) }
        val text = TransferCodec.encode(sample.copy(rules = rules))
        val parsed = TransferCodec.decode(text)
        assertEquals(moved, parsed.rules.single().position)
        val layout = TransferCodec.layoutFromPositions(parsed.rules, mapOf("rule" to "copy"))
        assertEquals(moved, TransferCodec.pointInLayout(layout, "copy"))
        val scheme = RouteScheme.vpn("Касса", rules, emptyMap())
        val (copies, slots) = RouteScheme.decode(scheme.encode()).forVpnOwner("grp_target")
        val key = "pin:rule:" + copies.single().id
        assertEquals(moved.point(), slots[key])
        val tree = PolicyMigration.migrate(parsed).saved.trees.single {
            it.scope == PolicyScope.Folder("folder")
        }
        assertEquals(moved.point(), tree.positions["rule"])
        assertThrows(IllegalArgumentException::class.java) {
            TransferCodec.validate(
                sample.copy(
                    rules = rules.map {
                        it.copy(
                            position =
                            moved.copy(shift = BoardShift(0f, Float.NaN))
                        )
                    }
                )
            )
        }
    }

    @Test fun explicitPinsSurviveCopyAndTakePrecedenceOverPhysicalPixels() {
        val raw = """{"pin:rule:rule":{"x":23,"y":44},"rule:rule":{"x":690,"y":1320},"pin:node-root":{"x":2,"y":3},"axis":{"x":1,"y":0}}"""
        val copied = TransferCodec.remapCanvasLayout(raw, mapOf("rule" to "copy"))!!
        assertEquals(false, copied.contains("pin:rule:rule"))
        assertEquals(TransferPoint(23f, 44f), TransferCodec.pointInLayout(copied, "copy"))
        val source = sample.copy(groups = listOf(sample.groups.single().copy(canvasLayout = raw)))
        val tree = PolicyMigration.migrate(source).saved.trees.single {
            it.scope == PolicyScope.Folder("folder")
        }
        assertEquals(PolicyCanvasPoint(23f, 44f), tree.positions["rule"])
        assertEquals(PolicyCanvasPoint(2f, 3f), tree.positions["root"])
    }

    @Test fun partialLayoutsAndPortablePositionsAreMergedOnce() {
        val layout = """{"pipe:Test":{"x":10,"y":25}}"""
        val positions = sample.rules.map { it.copy(position = TransferPoint(-43.5f, 71f)) }
        val copy = TransferCodec.layoutWithPositions(layout, positions, mapOf("rule" to "copy"))!!
        val json = Json.parseToJsonElement(copy) as JsonObject
        assertEquals(setOf("pipe:Test", "rule:copy", "pin:rule:copy"), json.keys)
        assertEquals(json["rule:copy"], json["pin:rule:copy"])
        assertEquals(TransferPoint(-43.5f, 71f), TransferCodec.pointInLayout(copy, "copy"))
        val auto = """{"axis":{"x":1,"y":0},"rule:rule":{"x":60,"y":240}}"""
        val legacy = TransferCodec.layoutWithPositions(auto, positions, mapOf("rule" to "copy"))!!
        assertEquals(false, legacy.contains("pin:rule:copy"))
    }

    @Test fun profilePropertiesSurviveArchivesAndManagedFieldsAreRejected() {
        val metadata = """{"experiment":{"level":2},"route":{"rules":[]}}"""
        val original = sample.profiles.single()
        val bundle = sample.copy(profiles = listOf(original.copy(extensionsJson = metadata)))
        assertEquals(metadata, TransferCodec.decode(TransferCodec.encode(bundle)).profiles.single().extensionsJson)
        assertThrows(IllegalArgumentException::class.java) {
            TransferCodec.encode(sample.copy(profiles = listOf(original.copy(extensionsJson = """{"dns":{}}"""))))
        }
    }

    @Test fun `round trip preserves folder routing and settings`() {
        assertEquals(sample, TransferCodec.decode(TransferCodec.encode(sample)))
    }

    @Test fun `rejects missing member and broken rule owner`() {
        assertThrows(IllegalArgumentException::class.java) {
            TransferCodec.encode(sample.copy(groups = listOf(sample.groups.single().copy(profileIds = listOf("missing")))))
        }
        assertThrows(IllegalArgumentException::class.java) {
            TransferCodec.encode(sample.copy(rules = listOf(sample.rules.single().copy(ownerId = "unknown"))))
        }
    }

    @Test fun `archives with the default dns through the vpn are accepted`() {
        listOf("TUNNEL", "UNDERLAY", "PROFILE", "SYSTEM").forEach { policy ->
            val bundle = sample.copy(profiles = listOf(sample.profiles.single().copy(dnsPolicy = policy)))
            assertEquals(policy, TransferCodec.decode(TransferCodec.encode(bundle)).profiles.single().dnsPolicy)
        }
        assertThrows(IllegalArgumentException::class.java) {
            TransferCodec.encode(sample.copy(profiles = listOf(sample.profiles.single().copy(dnsPolicy = "SOMETHING"))))
        }
    }

    @Test fun `rejects unknown schema version before import`() {
        assertThrows(IllegalArgumentException::class.java) { TransferCodec.encode(sample.copy(version = 99)) }
    }

    @Test fun `remaps canvas links to copied rule ids`() {
        val raw = """{"rule:rule":{"x":18,"y":42},"node-root":{"x":0,"y":0}}"""
        val copied = TransferCodec.remapCanvasLayout(raw, mapOf("rule" to "new-rule"))!!
        assertEquals(18f, TransferCodec.pointInLayout(copied, "new-rule")!!.x)
        assertEquals(null, TransferCodec.pointInLayout(copied, "rule"))
    }

    @Test fun `round trip preserves disconnected branches and their children`() {
        val loose = sample.rules.single().copy(parentId = "orphan")
        val child = loose.copy(id = "child", parentId = loose.id)
        val bundle = sample.copy(rules = listOf(loose, child))
        assertEquals(bundle, TransferCodec.decode(TransferCodec.encode(bundle)))
    }

    @Test fun `reserved ids and ambiguous owners are rejected`() {
        assertThrows(IllegalArgumentException::class.java) {
            TransferCodec.encode(sample.copy(rules = listOf(sample.rules.single().copy(id = "orphan"))))
        }
        val profile = sample.profiles.single().copy(id = "grp_folder")
        assertThrows(IllegalArgumentException::class.java) {
            TransferCodec.encode(
                sample.copy(
                    profiles = listOf(profile),
                    groups = listOf(sample.groups.single().copy(profileIds = listOf(profile.id)))
                )
            )
        }
    }

    @Test fun `rejects broken conditions and unknown mode without rewriting the archive`() {
        assertThrows(IllegalArgumentException::class.java) {
            TransferCodec.encode(sample.copy(rules = listOf(sample.rules.single().copy(blocksJson = "{broken"))))
        }
        assertThrows(IllegalArgumentException::class.java) {
            TransferCodec.encode(sample.copy(profiles = listOf(sample.profiles.single().copy(modeOverride = "VPN"))))
        }
    }

    @Test fun `owner remapping uses references instead of guessing from a prefix`() {
        val owners = TransferCodec.remapOwnerIds(mapOf("grp_standalone" to "p-new"), mapOf("folder" to "g-new"))
        assertEquals("p-new", owners["grp_standalone"])
        assertEquals("grp_g-new", owners["grp_folder"])
        assertEquals(null, TransferCodec.remapParentId(null, emptyMap()))
        assertEquals("orphan", TransferCodec.remapParentId("orphan", emptyMap()))
        assertEquals("orphan", TransferCodec.remapParentId("missing", emptyMap()))
        assertEquals("new-rule", TransferCodec.remapParentId("rule", mapOf("rule" to "new-rule")))
    }
}
