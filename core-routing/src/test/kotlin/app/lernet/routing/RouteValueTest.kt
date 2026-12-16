package app.lernet.routing

import app.lernet.routing.policy.BoardPacketPreview
import app.lernet.routing.policy.PolicyFlowMatcher
import app.lernet.routing.policy.PolicyPreviewConfidence
import app.lernet.routing.policy.PolicyScope
import app.lernet.routing.policy.PolicySimulationInput
import app.lernet.routing.policy.PolicyTarget
import app.lernet.routing.policy.RouteTestSeries
import com.google.common.truth.Truth.assertThat
import java.math.BigInteger
import java.net.Inet6Address
import java.net.InetAddress
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Test

class RouteValueTest {
    @Test fun missingParentsDuplicatesCyclesAndExcessiveDepthNeverBecomeAValidFallback() {
        val first = special(port("53"))
        val detached = first.copy(parentId = RouteTree.ORPHAN)
        assertThat(RouteCompiler.compile(listOf(detached, fallback)).isValid).isTrue()
        val broken = listOf(
            listOf(first.copy(parentId = "deleted")),
            listOf(first, first.copy(action = RouteAction.BLOCK)),
            listOf(first.copy(parentId = "self"), first.copy(id = "self", parentId = first.id)),
        )
        broken.forEach { rules ->
            val compiled = RouteCompiler.compile(rules + fallback)
            assertThat(compiled.isValid).isFalse()
            assertThat(compiled.rules).isEmpty()
        }
        val chain = (1..10_000).map { depth ->
            first.copy(id = "node-$depth", parentId = if (depth == 1) null else "node-" + (depth - 1))
        }
        for (ordered in listOf(chain, chain.reversed())) {
            assertThat(RouteTree.keepAttached(ordered)).hasSize(chain.size)
            assertThat(RouteCompiler.assignTreeOrder(ordered)["node-10000"]).isEqualTo(9999)
            assertThat(RouteCompiler.compile(ordered).errors.single().field).isEqualTo("parent")
        }
        val exact = chain.take(RouteTree.MAX_DEPTH)
        assertThat(RouteTree.hierarchyError(exact, RuleNode::id, RuleNode::parentId)).isNull()
        assertThat(RouteTree.hierarchyError(exact.reversed(), RuleNode::id, RuleNode::parentId)).isNull()
    }

    @Test fun legacyPrefixUsesTheSameDecimalMaskAndSignAsTheEditor() {
        val value = ConditionBlock(ConditionKind.CIDR, listOf("!192.000.002.39/024"))
        val route = RouteCompiler.compile(listOf(special(value), fallback))
        assertThat(route.errors).isEmpty()
        val generated = RouteCompiler.toSingBoxRules(route, "vpn").single()
        assertThat(generated["ip_cidr"]?.jsonArray?.single()?.jsonPrimitive?.content).isEqualTo("192.0.2.0/24")
        assertThat(generated["invert"]).isEqualTo(JsonPrimitive(true))
    }

    private val fallback = RuleNode("else", null, true, 1, RuleMatch(), RouteAction.PROXY)

    @Test fun anExclusionExampleMustPassTheBlockAndFailItsProposedReplacement() {
        assertThat(port("!443", "!80").exclusionExample()).isEqualTo(ExclusionExample("Порт 443", "Кроме 80"))
        assertThat(port("!8000:8100", "8000").exclusionExample()?.subject).isEqualTo("Порт 8000")
        assertThat(port("!8000:8100", "!8000:8070").exclusionExample())
            .isEqualTo(ExclusionExample("Порт 8100", "Кроме 8000–8070"))
        assertThat(port("!80", "443").exclusionExample()).isEqualTo(ExclusionExample("Порт 79", "Кроме 80"))
        assertThat(port("!443", "!443").exclusionExample()).isNull()
        assertThat(port("!443", "!80", "bad").exclusionExample()).isNull()
        assertThat(network("!tcp", "!udp").exclusionExample()?.subject).isEqualTo("Транспорт TCP")
        fun example(kind: ConditionKind, vararg tokens: String) = ConditionBlock(kind, tokens.toList()).exclusionExample()?.subject
        assertThat(example(ConditionKind.CIDR, "!192.0.2.19/24", "!2001:db8::/32")).isEqualTo("Адрес 192.0.2.0")
        assertThat(example(ConditionKind.DOMAIN, "!*.Example.org", "!example.com")).isEqualTo("Домен example.org")
        assertThat(example(ConditionKind.PROCESS, "!a.exe", "!b.exe")).isEqualTo("Процесс a.exe")
        assertThat(example(ConditionKind.APP, "!org.demo", "!org.bus")).isEqualTo("Пакет org.demo")
        assertThat(example(ConditionKind.APP, "!???", "!org.bus")).isNull()
        assertThat(ConditionBlock(ConditionKind.PORT, List(65) { "!${it + 1}" }).exclusionExample()).isNull()
    }

    @Test fun listPreviewCountsOnlyNewNetworksAndNeverCommitsAnInvalidTail() {
        val existing = listOf("192.000.002.003/024", "!2001:db8::1/32")
        val review = PrefixImport.review(existing, "192.0.2.7/24, !192.0.2.8/24\n!2001:db8::/32 10.1.1.1 10.1.1.1/32")
        assertThat(review.error).isNull()
        assertThat(review.additions).containsExactly("!192.0.2.0/24", "10.1.1.1/32").inOrder()
        assertThat(review.duplicates).isEqualTo(3)
        assertThat(existing).containsExactly("192.000.002.003/024", "!2001:db8::1/32").inOrder()
        val repeated = PrefixImport.review(existing, "192.0.2.0/24")
        assertThat(repeated.additions).isEmpty()
        assertThat(repeated.duplicates).isEqualTo(1)
        listOf("010.0.0.1", "10.0.0.1/024", "!2001:db8::1/064").forEach { padded ->
            assertThat(AddressPrefix.parse(padded)).isNotNull()
            assertThat(AddressPrefix.forInput(padded)).isNull()
            val invalid = PrefixImport.review(existing, "10.0.0.1/24\t$padded")
            assertThat(invalid.additions).isEmpty()
            assertThat(invalid.error).isEqualTo("Проверьте запись №2 · уберите ведущие нули")
        }
        val invalid = PrefixImport.review(existing, "10.0.0.1/24, ::/0\n11.0.0.1:42")
        assertThat(invalid.error).isEqualTo("Проверьте запись №3")
        assertThat(invalid.additions).isEmpty()
        assertThat(PrefixImport.review(existing, " ,\n\t").additions).isEmpty()
    }

    private fun port(vararg values: String) = ConditionBlock(ConditionKind.PORT, values.toList())
    private fun network(vararg values: String) = ConditionBlock(ConditionKind.NETWORK, values.toList())
    private fun domain(value: String) = ConditionBlock(ConditionKind.DOMAIN, listOf(value))
    private fun special(vararg values: ConditionBlock): RuleNode {
        val conditions = RuleConditions(MatchJoin.AND, values.toList())
        val restored = ConditionCodec.decodeStrict(ConditionCodec.encode(conditions))
        assertThat(restored).isEqualTo(conditions)
        return RuleNode("special", null, true, 0, RuleMatch(), RouteAction.DIRECT, conditions = restored)
    }

    @Test fun changingTransportSignsNeverLeavesTheOppositeAndRespectsImportedContradictions() {
        val old = listOf("!udp", "legacy", "tcp")
        assertThat(TransportNetwork.toggle(old, "udp", false)).containsExactly("legacy", "tcp", "udp").inOrder()
        assertThat(TransportNetwork.toggle(old, "udp", true)).containsExactly("legacy", "tcp").inOrder()
        assertThat(TransportNetwork.toggle(listOf("!tcp", "tcp"), "tcp", false)).containsExactly("!tcp")
        assertThat(TransportNetwork.toggle(listOf("udp", " !tcp "), "tcp", true)).containsExactly("udp")
        assertThat(TransportNetwork.accepted(old)).isEmpty()
    }

    @Test fun transportChoicesReportTheSameMatchesAsEveryCompiledPacketOnBothPlatforms() {
        val transports = listOf("tcp", "udp", "icmp")
        val combinations = transports.fold(listOf(emptyList<String>())) { prior, protocol ->
            prior.flatMap { listOf(it, it + protocol, it + "!$protocol") }
        }.drop(1) + listOf(listOf("tcp", "!tcp"))
        for (patterns in combinations) {
            for (platform in RoutePlatform.entries) {
                val rules = listOf(special(network(*patterns.toTypedArray())), fallback)
                val program = BoardPacketPreview.vpn(rules, PolicyScope.Device, platform)
                val matches = transports.filter { transport ->
                    val preview = PolicyFlowMatcher.preview(program, PolicySimulationInput(network = transport))
                    preview.nodeIds.single() == "special"
                }
                assertThat(TransportNetwork.accepted(patterns)).containsExactlyElementsIn(matches).inOrder()
            }
        }
    }

    @Test fun packetTransportAndPortCompileToTypedNativeFieldsAndStayOutOfFallbackOnBothPlatforms() {
        val rule = special(port("53", "5000:6000"), network("tcp", "udp"))
        for (platform in RoutePlatform.entries) {
            val nodes = listOf(rule, fallback)
            val built = RouteCompiler.compile(nodes, platform)
            assertThat(built.errors).isEmpty()
            assertThat(built.finalNodeId).isEqualTo("else")
            val generated = RouteCompiler.toSingBoxRules(built, "vpn").single()
            assertThat(generated["port"]).isEqualTo(JsonArray(listOf(JsonPrimitive(53))))
            assertThat(generated["port_range"]).isEqualTo(JsonArray(listOf(JsonPrimitive("5000:6000"))))
            assertThat(generated["network"]).isEqualTo(JsonArray(listOf(JsonPrimitive("tcp"), JsonPrimitive("udp"))))
            val program = BoardPacketPreview.vpn(nodes, PolicyScope.Profile("a"), platform)
            fun select(port: Int?, transport: String?) = PolicyFlowMatcher.preview(
                program,
                PolicySimulationInput(network = transport, destinationPort = port)
            )
            for (p in listOf(53, 5000, 5555, 6000)) assertThat(select(p, "udp").nodeIds).containsExactly("special")
            for (p in listOf(1, 4999, 6001, 65535)) assertThat(select(p, "tcp").nodeIds).containsExactly("else")
            assertThat(select(53, "icmp").nodeIds).containsExactly("else")
            assertThat(select(null, "tcp").confidence).isEqualTo(PolicyPreviewConfidence.INCOMPLETE)
            assertThat(select(null, "icmp").nodeIds).containsExactly("else")
            assertThat(select(53, null).target).isNull()
        }
    }

    @Test fun parentRangeAndChildListStayAndEvenWhenTheirWireKeysDiffer() {
        val parent = special(port("400:500"))
        val child = special(port("80", "443")).copy(id = "http", parentId = parent.id, action = RouteAction.BLOCK)
        val inner = fallback.copy(id = "other", parentId = parent.id, action = RouteAction.DIRECT)
        val nodes = listOf(parent, child, inner, fallback)
        val first = RouteCompiler.toSingBoxRules(RouteCompiler.compile(nodes), "vpn").first()
        assertThat(first["type"]?.jsonPrimitive?.content).isEqualTo("logical")
        assertThat(first["mode"]?.jsonPrimitive?.content).isEqualTo("and")
        val program = BoardPacketPreview.vpn(nodes, PolicyScope.Folder("a"), RoutePlatform.ANDROID)
        fun path(p: Int) = PolicyFlowMatcher.preview(program, PolicySimulationInput(destinationPort = p)).nodeIds
        assertThat(path(80)).containsExactly("else")
        assertThat(path(443)).containsExactly("special", "http").inOrder()
        assertThat(path(444)).containsExactly("special", "other").inOrder()
    }

    @Test fun badFiltersNeverBroadenALeafOrRemoveAnAncestor() {
        for (invalid in listOf(
            domain("*"), domain("!*."), domain("a*y.example"), domain("host:123"),
            domain("https://a.example/"), domain("!"), port("0"), port("65536"), port("-53"), port("!1:"),
            port("200:30"), port("1:2:3"), port("80", "no"), network("wifi"), network("tcp", "v2")
        )) {
            val result = RouteCompiler.compile(listOf(special(invalid), fallback))
            assertThat(result.isValid).isFalse()
            assertThat(result.rules).isEmpty()
            assertThat(RouteCompiler.validateConditions("id", RuleConditions(blocks = listOf(invalid)))).isNotEmpty()
        }
    }

    @Test fun canonicalInternationalDomainAndInvertedPortRangeMatchWireTokens() {
        val nodes = listOf(special(domain("*.ПРИМЕР.РФ."), port("!100:200")), fallback)
        val emitted = RouteCompiler.toSingBoxRules(RouteCompiler.compile(nodes), "proxy").first()
        assertThat(emitted.toString()).contains("xn--e1afmkfd.xn--p1ai")
        val program = BoardPacketPreview.vpn(nodes, PolicyScope.Profile("a"), RoutePlatform.WINDOWS)
        fun route(label: String) = RouteTestSeries.run(
            program, RouteTestSeries.parse(label, PolicySimulationInput()),
            emptyMap()
        ).single().preview.target?.target
        assertThat(route("www.пример.рф:443")).isEqualTo(PolicyTarget.Direct)
        assertThat(route("пример.рф:100")).isEqualTo(PolicyTarget.CurrentExit)
        assertThat(route("пример.рф:200")).isEqualTo(PolicyTarget.CurrentExit)
        assertThat(route("другой.рф:443")).isEqualTo(PolicyTarget.CurrentExit)
    }

    @Test fun everyPossibleMaskKeepsExactlyItsHighBitsAndDistinguishesTheNextBit() {
        for (size in listOf(4, 16)) {
            val bytes = ByteArray(size) { (0xa5 xor (it * 23)).toByte() }
            val original = InetAddress.getByAddress(bytes).hostAddress
            val address = requireNotNull(IpLiteral.parse(original))
            for (width in 0..size * 8) {
                val result = requireNotNull(AddressPrefix.parse("$original/$width"))
                val network = requireNotNull(IpLiteral.parse(result.network))
                val shift = size * 8 - width
                val expected = BigInteger(1, bytes).shiftRight(shift).shiftLeft(shift)
                assertThat(BigInteger(1, network.bytes())).isEqualTo(expected)
                assertThat(address.sharesPrefix(network, width)).isTrue()
                if (width == size * 8) continue
                val flipped = bytes.copyOf()
                val slot = width / 8
                flipped[slot] = (flipped[slot].toInt() xor (128 ushr (width % 8))).toByte()
                val peer = requireNotNull(IpLiteral.parse(InetAddress.getByAddress(flipped).hostAddress))
                assertThat(address.sharesPrefix(peer, width)).isTrue()
                assertThat(address.sharesPrefix(peer, width + 1)).isFalse()
            }
        }
    }

    @Test fun nativeSocketUnmappingMustBeExplicitAndCannotChangeTheStoredPrefix() {
        val mapped = requireNotNull(IpLiteral.parse("::ffff:192.168.1.1"))
        assertThat(mapped.asAddress()).isInstanceOf(Inet6Address::class.java)
        assertThat(mapped.routingAddress().asAddress().hostAddress).isEqualTo("192.168.1.1")
        assertThat(mapped.bits).isEqualTo(128)
        assertThat(mapped.sharesPrefix(mapped.routingAddress(), 0)).isFalse()
        assertThat(AddressPrefix.parse("::ffff:192.168.1.1/112")?.token).isEqualTo("::ffff:c0a8:0/112")
        assertThat(AddressPrefix.parse("::ffff:c0a8:101/112")?.token).isEqualTo("::ffff:c0a8:0/112")
    }

    @Test fun hostBitsAreVisibleBeforeApplyingAndTheAddressParserDoesNotLookUpNames() {
        val pairs = mapOf(
            "192.0.2.133/24" to "192.0.2.0/24", "192.0.2.133/25" to "192.0.2.128/25",
            "192.0.2.133/0" to "0.0.0.0/0", "1.2.3.4" to "1.2.3.4/32", "::1" to "::1/128",
            "2001:db8:0:1:ae00::fe/65" to "2001:db8:0:1:8000::/65", "2001:db8::1/32" to "2001:db8::/32",
            "2001:db8::/0" to "::/0", "::" to "::/128"
        )
        for ((raw, wanted) in pairs) {
            val token = AddressPrefix.parse(raw)?.token
            assertThat(token).isEqualTo(wanted)
            assertThat(
                RouteCompiler.validateConditions(
                    "id",
                    RuleConditions(
                        blocks = listOf(
                            ConditionBlock(
                                ConditionKind.CIDR,
                                listOf(requireNotNull(token))
                            )
                        )
                    )
                )
            ).isEmpty()
        }
        for (bad in listOf("localhost/8", "abc", "192.0.2.1:443", "2001::1/129", "1.2.3.4/33", "::/", "fe80::1%12", "1.2.3/24", ":://2")) {
            assertThat(AddressPrefix.parse(bad)).isNull()
        }
    }
}
