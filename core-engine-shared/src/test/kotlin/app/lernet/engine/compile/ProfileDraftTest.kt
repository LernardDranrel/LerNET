package app.lernet.engine.compile

import app.lernet.config.model.DnsPolicy
import app.lernet.config.model.NormalizedOutbound
import app.lernet.config.model.ServerCertificate
import app.lernet.engine.compile.OutboundPatch.FingerprintEdit
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class ProfileDraftTest {
    private val raw = """{"type":"vless","tag":"vpn","server":"node.example","server_port":443,
        "tls":{"enabled":true,"reality":{"public_key":"NOT_A_KEY","enabled":true}},
        "transport":{"type":"grpc","service_name":"old","idle_timeout":"4m"},"uuid":"PRIVATE_ID"}"""
    private val dns = """{"servers":[{"type":"https","tag":"dns","server":"192.0.2.1","server_port":443,
        "tls":{"server_name":"resolver.example","x":{"future":true}},"method":"POST","path":"/dns-query",
        "headers":{"private":"DO_NOT_SHOW"},"x":1}],"final":"dns","extra":3}"""
    private fun source(json: String = raw, policy: DnsPolicy = DnsPolicy.PROFILE) =
        ProfileEditSource("Work", "id", json, dns, policy, """{"note":"PRIVATE_NOTE"}""", null)

    private val other = """{"type":"trojan","tag":"b","server":"two.example","server_port":444,
        "password":"PRIVATE","tls":{"enabled":true},"transport":{"type":"ws","path":"/b"}}"""
    private fun exits() = ProfileOutbounds(
        source(),
        listOf(
            NormalizedOutbound("id", "PRIVATE-TAG", "vless", raw), NormalizedOutbound("b", "b", "trojan", other),
        )
    )

    private fun revised(
        name: String = "Работа",
        mode: String? = null,
        policy: DnsPolicy = DnsPolicy.PROFILE,
        rows: List<NormalizedOutbound> = exits().originals,
    ): ProfileOutbounds {
        val base = source()
        val latest = ProfileEditSource(
            name, base.outboundId, rows.single { it.id == base.outboundId }.singBoxJson,
            base.dnsJson, policy, base.extensions, mode,
        )
        return ProfileOutbounds(latest, rows)
    }

    @Test fun anOutsideRenameKeepsAllLocalExitSelectionAndUndoUsesTheNewBaseline() {
        val old = exits()
        val second = old.select("b", old.initial.draft.copy(path = "new", name = "Моё"))
        val pending = ProfileSelection(second.exits, second.draft.copy(path = "/new"))
        val review = ProfileConflict(pending, revised(mode = "PROXY", policy = DnsPolicy.TUNNEL), true)
        assertTrue(review.canCombine)
        assertEquals(setOf(ProfilePart.NAME), review.questions)
        assertEquals("Моё", review.label(ProfilePart.NAME, ProfileMergeSide.DRAFT))
        assertEquals("Работа", review.label(ProfilePart.NAME, ProfileMergeSide.LIBRARY))
        assertNull(review.combine(emptyMap()))
        assertNull(review.combine(mapOf(ProfilePart.DNS to ProfileMergeSide.DRAFT)))
        val mine = requireNotNull(review.combine(mapOf(ProfilePart.NAME to ProfileMergeSide.DRAFT)))
        assertEquals("Моё", mine.draft.name)
        assertEquals("PROXY", mine.draft.modeOverride)
        assertEquals(DnsPolicy.TUNNEL, mine.draft.dnsPolicy)
        assertEquals("b", mine.exits.current.id)
        assertEquals(setOf("id"), mine.exits.changedIds)
        assertEquals("Работа", mine.exits.restore(ProfilePart.NAME, mine.draft).draft.name)
        val ready = mine.exits.prepare(mine.draft)
        assertTrue("new" in ready.outbounds.first().singBoxJson)
        assertTrue("/new" in ready.outbounds.last().singBoxJson)
        assertTrue("PRIVATE_ID" in ready.outbounds.first().singBoxJson)
        val first = mine.exits.select("id", mine.draft)
        assertEquals("new", first.draft.path)
        assertEquals("Моё", first.draft.name)
        assertEquals(DnsPolicy.TUNNEL, first.draft.dnsPolicy)
        assertFalse("PRIVATE_ID" in review.toString())
        assertTrue(runCatching { review.label(ProfilePart.EXTENSIONS, ProfileMergeSide.DRAFT) }.isFailure)
    }

    @Test fun aDifferentSourceSecretOrderOrDoubleDnsEditDoesNotOfferCombination() {
        val old = exits()
        val pending = ProfileSelection(old, old.initial.draft.copy(name = "Моё", dnsPolicy = DnsPolicy.UNDERLAY))
        val sources = listOf(
            null,
            revised(policy = DnsPolicy.TUNNEL),
            revised(rows = old.originals.reversed()),
            revised(rows = old.originals.map { it.copy(singBoxJson = it.singBoxJson.replace("PRIVATE_ID", "NEW_ID")) }),
            revised(rows = old.originals.map { it.copy(singBoxJson = it.singBoxJson.replace("PRIVATE", "NEW")) }),
            revised(rows = listOf(old.originals.first())),
        )
        for (latest in sources) {
            val review = ProfileConflict(pending, latest, true)
            assertFalse(review.canCombine)
            assertNull(review.combine(emptyMap()))
        }
        assertFalse(ProfileConflict(pending, revised(), false).canCombine)
    }

    @Test fun agreeingEditsNeedNoChoiceAndEveryOverlappingFieldMustBeAnswered() {
        val old = exits()
        val pending = ProfileSelection(old, old.initial.draft.copy(name = "Моё", modeOverride = "FULL_VPN"))
        val agreed = ProfileConflict(pending, revised(name = "Моё", mode = "FULL_VPN"), true)
        assertTrue(agreed.questions.isEmpty())
        val same = requireNotNull(agreed.combine(emptyMap()))
        assertTrue(same.exits.changes(same.draft).isEmpty())
        val review = ProfileConflict(pending, revised(mode = "PROXY"), true)
        assertEquals(setOf(ProfilePart.NAME, ProfilePart.RUN_MODE), review.questions)
        val partial = mapOf(ProfilePart.RUN_MODE to ProfileMergeSide.DRAFT)
        assertNull(review.combine(partial))
        val selected = requireNotNull(review.combine(partial + (ProfilePart.NAME to ProfileMergeSide.LIBRARY)))
        assertEquals("Работа", selected.draft.name)
        assertEquals("FULL_VPN", selected.draft.modeOverride)
        assertEquals(setOf(ProfilePart.RUN_MODE), selected.exits.changes(selected.draft))
    }

    @Test fun certificateEditsFollowTheirOwnExitAndRemovingThePinRestoresNormalVerification() {
        val raw = """{"type":"hysteria2","server":"one.example","server_port":443,"password":"PRIVATE",
            "tls":{"enabled":true,"insecure":true,"server_name":"one.example","alpn":["h3"]}}"""
        val original = source(raw)
        val exits = ProfileOutbounds(
            original,
            listOf(
                NormalizedOutbound("id", "main", "hysteria2", raw),
                NormalizedOutbound("b", "b", "trojan", other),
            )
        )
        val hash = "ab".repeat(32)
        val desired = requireNotNull(ServerCertificate.fromLink(hash, pinOnly = true))
        assertEquals(ServerCertificate.Check.UNVERIFIED, original.owned.certificate?.check)
        assertFalse(hash in desired.toString())
        val pinned = original.draft.copy(certificate = desired)
        val second = exits.select("b", pinned)
        assertNull(second.draft.certificate)
        assertEquals(setOf(ProfilePart.CERTIFICATE), second.exits.edits.single().parts)
        assertEquals(ProfilePart.CERTIFICATE, second.draft.copy(certificate = desired).issue(second.exits.source.owned))
        val encoded = second.exits.prepare(second.draft)
        val changed = encoded.outbounds.first().singBoxJson
        assertEquals(other, encoded.active.outboundJson)
        assertEquals(desired, ServerCertificate.read(changed))
        assertFalse("insecure" in changed)
        assertTrue("PRIVATE" in changed && "h3" in changed)
        val undo = second.exits.restore(ProfilePart.CERTIFICATE, second.draft, "id")
        assertEquals(raw, undo.exits.prepare(undo.draft).outbounds.first().singBoxJson)

        val saved = source(changed)
        assertEquals(changed, saved.prepare(saved.draft.copy(name = "New")).outboundJson)
        val unpinned = saved.prepare(saved.draft.copy(certificate = null, port = "444"))
        val obj = Json.parseToJsonElement(unpinned.outboundJson).jsonObject
        assertFalse("insecure" in obj.getValue("tls").jsonObject || ServerCertificate.FIELD in obj)
        assertEquals(444, obj.getValue("server_port").jsonPrimitive.int)
        assertEquals(true, obj.getValue("tls").jsonObject.getValue("enabled").jsonPrimitive.boolean)
        assertEquals(ProfilePart.CERTIFICATE, saved.draft.copy(certificate = original.owned.certificate).issue(saved.owned))
    }

    @Test fun changingTheExitAndItsParametersIsOneReversibleDecision() {
        val base = exits()
        val a = base.source.draft.copy(path = "SERVICE", name = "Work 2", modeOverride = "PROXY")
        val b = base.select("b", a)
        assertEquals("Work 2", b.draft.name)
        assertEquals("PROXY", b.draft.modeOverride)
        assertEquals("/b", b.draft.path)
        assertEquals(
            setOf(ProfilePart.NAME, ProfilePart.RUN_MODE, ProfilePart.SELECTION, ProfilePart.OTHER_EXITS),
            b.exits.changes(b.draft)
        )
        val otherChanges = b.draft.copy(path = "/socket", port = "9443", dnsPolicy = DnsPolicy.TUNNEL)
        val returnToA = b.exits.restore(ProfilePart.SELECTION, otherChanges)
        assertEquals(DnsPolicy.TUNNEL, returnToA.draft.dnsPolicy)
        assertEquals("SERVICE", returnToA.draft.path)
        assertEquals("id", returnToA.exits.source.outboundId)
        val back = returnToA.exits.select("b", returnToA.draft)
        assertEquals(otherChanges, back.draft)
        val result = back.exits.prepare(back.draft)
        assertTrue("SERVICE" in result.outbounds.first().singBoxJson)
        assertTrue("PRIVATE_ID" in result.outbounds.first().singBoxJson)
        assertTrue("idle_timeout" in result.outbounds.first().singBoxJson)
        assertTrue("/socket" in result.active.outboundJson)
        assertTrue("PRIVATE" in result.active.outboundJson)
        assertEquals(result.active.outboundJson, result.outbounds.last().singBoxJson)
        assertEquals(listOf("id", "b"), result.outbounds.map { it.id })
        assertEquals(raw, base.originals.first().singBoxJson)
        val committed = back.exits.committed(result)
        assertTrue(committed.changes(committed.source.draft).isEmpty())
        assertEquals("b", committed.active.id)
        assertEquals(DnsPolicy.TUNNEL, committed.source.policy)
        assertFalse("PRIVATE" in (committed.choices.joinToString { it.title + it.address } + committed.originals))
        val revert = b.exits.restore(ProfilePart.SERVICE, b.draft, "id")
        val unchanged = revert.exits.prepare(revert.draft)
        assertEquals(raw, unchanged.outbounds.first().singBoxJson)
        assertEquals(other, unchanged.outbounds.last().singBoxJson)
    }

    @Test fun onlyModifiedAdditionalExitsBlockSavingAndPointToTheOffendingField() {
        val base = exits()
        val invalid = base.select("b", base.source.draft.copy(port = "65536"))
        val issue = requireNotNull(invalid.exits.issue(invalid.draft))
        assertEquals("id", issue.outboundId)
        assertEquals(ProfilePart.PORT, issue.part)
        assertTrue(runCatching { invalid.exits.prepare(invalid.draft) }.isFailure)
        val restored = invalid.exits.restore(ProfilePart.PORT, invalid.draft, "id")
        assertNull(restored.exits.issue(restored.draft))
        val broken = raw.replace("node.example", "bad host")
        val initial = ProfileOutbounds(
            source(broken),
            listOf(
                base.originals.first().copy(singBoxJson = broken), base.originals.last()
            )
        )
        val chosen = initial.select("b", initial.source.draft)
        assertNull(chosen.exits.issue(chosen.draft))
        assertEquals(broken, chosen.exits.prepare(chosen.draft).outbounds.first().singBoxJson)
        assertEquals(
            setOf(ProfilePart.OTHER_EXITS),
            ProfileOutbounds(
                base.source,
                listOf(
                    base.originals.first(), base.originals.last().copy(singBoxJson = other.replace("444", "443"))
                )
            )
                .changedSince(base)
        )
        assertSame(initial, initial.select("deleted", initial.source.draft).exits)
    }

    @Test fun restoreOfAnInactiveFieldDoesNotChangeTheChosenExitOrDiscardOtherFields() {
        val base = exits()
        val a = base.source.draft.copy(sni = "wrong:/", path = "correct", name = "Кассета", modeOverride = "PROXY")
        val b = base.select("b", a)
        val edit = b.exits.edits.single()
        assertEquals(1, edit.number)
        assertEquals(setOf(ProfilePart.SNI, ProfilePart.SERVICE), edit.parts)
        assertEquals(ProfilePart.SNI, edit.issue)
        assertSame(b.exits, b.exits.restore(ProfilePart.OTHER_EXITS, b.draft).exits)
        assertSame(b.exits, b.exits.restore(ProfilePart.SNI, b.draft, "gone").exits)
        val restored = b.exits.restore(ProfilePart.SNI, b.draft, "id")
        assertEquals(b.draft, restored.draft)
        assertNull(restored.exits.issue(restored.draft))
        assertEquals(setOf(ProfilePart.SERVICE), restored.exits.edits.single().parts)
        val saved = restored.exits.prepare(restored.draft)
        assertTrue("correct" in saved.outbounds.first().singBoxJson)
        assertFalse("wrong:" in saved.outbounds.first().singBoxJson)
        assertEquals("b", restored.exits.active.id)
        assertEquals("Кассета", saved.active.name)
    }

    @Test fun changingOneThingDoesNotInjectDefaultValuesAndRestoringIsPerField() {
        val base = source()
        val renamed = base.draft.copy(name = " Extra ")
        val saved = base.prepare(renamed)
        assertEquals("Extra", saved.name)
        assertEquals(raw, saved.outboundJson)
        assertEquals(dns, saved.dnsJson)
        assertEquals(setOf(ProfilePart.NAME), renamed.changesFrom(base.draft, base.owned))
        val moved = renamed.copy(port = "55000")
        assertEquals(renamed, moved.restore(ProfilePart.PORT, base.draft))
        val edited = Json.parseToJsonElement(base.prepare(moved).outboundJson).jsonObject
        assertEquals(
            Json.parseToJsonElement(raw).jsonObject.filterKeys { it != "server_port" },
            edited.filterKeys { it != "server_port" }
        )
        assertFalse(edited["server_port"]!!.jsonPrimitive.isString)
        assertFalse("PRIVATE" in base.draft.toString())
    }

    @Test fun transportUsesTheActualWireFieldAndNeverAddsTlsOrPathsToIncompatibleProtocols() {
        val grpc = source()
        assertEquals(TransportField.SERVICE, grpc.owned.transportField)
        assertEquals("old", grpc.draft.path)
        val edited = grpc.prepare(grpc.draft.copy(path = "new", server = "  пример.рф  "))
        val root = Json.parseToJsonElement(edited.outboundJson).jsonObject
        assertEquals("xn--e1afmkfd.xn--p1ai", root["server"]!!.jsonPrimitive.content)
        assertEquals("new", root["transport"]!!.jsonObject["service_name"]!!.jsonPrimitive.content)
        assertEquals("4m", root["transport"]!!.jsonObject["idle_timeout"]!!.jsonPrimitive.content)
        assertFalse(root["transport"]!!.jsonObject.containsKey("path"))
        val plain = """{"type":"socks","tag":"a","server":"old.example","server_port":1080}"""
        val patched = OutboundPatch.write(
            plain,
            "1.02.3.4",
            1081,
            "sni.example",
            "/foo",
            "auto",
            fingerprint = FingerprintEdit.Use("ios"),
        )
        assertEquals("1.2.3.4", OutboundPatch.read(patched).server)
        assertFalse("tls" in patched)
        assertFalse("transport" in patched)
        val quic = """{"type":"hysteria2","server":"node.example","server_port":443,"tls":{"enabled":true},"transport":{"type":"quic"}}"""
        assertFalse(OutboundPatch.read(quic).supportsFingerprint)
        val noExtra = OutboundPatch.write(
            quic,
            "2001:db8::1",
            443,
            "host.example",
            "/p",
            "mode",
            fingerprint = FingerprintEdit.Use("ios"),
        )
        assertTrue("host.example" in noExtra)
        assertFalse("utls" in noExtra || "path" in noExtra || "mode" in noExtra)
        assertEquals("2001:db8::1", OutboundPatch.read(noExtra).server)
    }

    @Test fun errorsReferToTheEditableFieldAndDoNotDependOnAStalePreview() {
        val base = source()
        val draft = base.draft
        val changes = mapOf(
            draft.copy(name = "  ") to ProfilePart.NAME,
            draft.copy(port = "65536") to ProfilePart.PORT,
            draft.copy(port = "") to ProfilePart.PORT,
            draft.copy(server = "http://host") to ProfilePart.SERVER,
            draft.copy(server = "example.net:443") to ProfilePart.SERVER,
            draft.copy(sni = "https://a.example/") to ProfilePart.SNI,
            draft.copy(path = "space here") to ProfilePart.SERVICE,
            draft.copy(modeOverride = "error") to ProfilePart.RUN_MODE,
            draft.copy(dnsRows = emptyList()) to ProfilePart.DNS,
            draft.copy(dnsRows = draft.dnsRows + draft.dnsRows) to ProfilePart.DNS,
            draft.copy(extensions = """{"outbounds":[]}""") to ProfilePart.EXTENSIONS,
        )
        for ((edit, issue) in changes) {
            assertEquals(issue, edit.issue(base.owned))
            assertTrue(runCatching { base.prepare(edit) }.isFailure)
        }
        assertNull(draft.copy(server = "2001:db8:0::2", sni = " ", port = "1").issue(base.owned))
        val other = draft.copy(dnsRows = emptyList(), dnsPolicy = DnsPolicy.UNDERLAY)
        assertEquals(dns, base.prepare(other).dnsJson)
    }

    @Test fun onlyAffectedPropertiesAreNamedInRevisionConflicts() {
        val base = source()
        assertEquals(setOf(ProfilePart.PORT), source(raw.replace("443", "9443")).changedSince(base))
        assertEquals(setOf(ProfilePart.SERVICE), source(raw.replace("\"old\"", "\"new\"")).changedSince(base))
        val secret = source(raw.replace("PRIVATE_ID", "REPLACEMENT").replace("443", "8843"))
        assertEquals(setOf(ProfilePart.OUTBOUND, ProfilePart.PORT), secret.changedSince(base))
        assertEquals(setOf(ProfilePart.DNS), source(policy = DnsPolicy.UNDERLAY).changedSince(base))
        assertFalse("REPLACEMENT" in secret.changedSince(base).toString())
    }

    private fun handshakeRow(raw: String): FieldView? {
        val outbound = Json.parseToJsonElement(raw).jsonObject
        val compiled = TlsHandshake.apply(outbound, EngineDefaults())
        val config = buildJsonObject { put("outbounds", JsonArray(listOf(compiled))) }
        return ConfigTruth.fields(TruthInput(raw, null, DnsPolicy.TUNNEL, "warn", config.toString(), emptyList()))
            .singleOrNull { it.id == TruthFieldId.FINGERPRINT }
    }

    @Test fun aDisabledHandshakeIsNotSilentlyEnabledOrReportedAsItsDormantFingerprint() {
        val imported = other.replace(
            """"enabled":true""",
            """"enabled":true,"utls":{"enabled":false,"fingerprint":"from-source","future":12}"""
        )
        val outbound = Json.parseToJsonElement(imported).jsonObject
        val compiled = TlsHandshake.apply(outbound, EngineDefaults())
        assertEquals(outbound["tls"], compiled["tls"])
        val row = requireNotNull(handshakeRow(imported))
        assertEquals("Без uTLS", row.profileValue)
        assertEquals(row.profileValue, row.effectiveValue)
        assertEquals(FieldSource.PROFILE, row.source)
        assertFalse(row.overridden)
    }

    @Test fun optingOutKeepsImportedFieldsAndRestoresWithoutEnablingAnOldChoice() {
        val imported = other.replace(
            """"enabled":true""",
            """"enabled":true,"utls":{"enabled":true,"fingerprint":"chrome","future":12},
                "server_name":"name.example","certificate_public_key_sha256":["ERERERERERERERERERERERERERERERERERERERERERE="]"""
        )
        val input = source(imported)
        assertEquals(ServerCertificate.Check.PUBLIC_KEYS, input.owned.certificate?.check)
        assertFalse(input.owned.accepts(null))
        val off = input.draft.copy(utlsDisabled = true)
        assertEquals(setOf(ProfilePart.FINGERPRINT), off.changesFrom(input.draft, input.owned))
        assertEquals(input.draft, off.restore(ProfilePart.FINGERPRINT, input.draft))
        assertEquals(imported, input.prepare(input.draft).outboundJson)
        val stored = input.prepare(off).outboundJson
        val expected = imported.replace(""""utls":{"enabled":true""", """"utls":{"enabled":false""")
        assertEquals(Json.parseToJsonElement(expected), Json.parseToJsonElement(stored))
        val disabled = source(stored)
        assertTrue(disabled.draft.utlsDisabled)
        val renamed = disabled.prepare(disabled.draft.copy(sni = "new.example")).outboundJson
        assertEquals("Без uTLS", handshakeRow(renamed)?.effectiveValue)
        assertEquals(Json.parseToJsonElement(expected.replace("name.example", "new.example")), Json.parseToJsonElement(renamed))
        val on = disabled.draft.copy(fingerprint = "", utlsDisabled = false)
        val reset = disabled.prepare(on).outboundJson
        val tls = Json.parseToJsonElement(reset).jsonObject.getValue("tls").jsonObject
        val client = tls.getValue("utls").jsonObject
        assertTrue(client.getValue("enabled").jsonPrimitive.boolean)
        assertEquals(12, client.getValue("future").jsonPrimitive.int)
        assertFalse("fingerprint" in client)
        assertEquals(TlsHandshake.DEFAULT_FINGERPRINT, handshakeRow(reset)?.effectiveValue)
        assertEquals(off, on.restore(ProfilePart.FINGERPRINT, disabled.draft))
    }

    @Test fun aParkedChoiceOnlyDisablesItsOwnExitAndCannotBeAppliedToReality() {
        val base = exits()
        val a = base.source.draft
        assertFalse(base.source.owned.canDisableUtls)
        assertEquals(ProfilePart.FINGERPRINT, a.copy(utlsDisabled = true).issue(base.source.owned))
        val b = base.select("b", a)
        val off = b.draft.copy(utlsDisabled = true)
        val back = b.exits.select("id", off)
        assertEquals(a, back.draft)
        val saved = back.exits.prepare(back.draft)
        assertEquals(raw, saved.outbounds.first().singBoxJson)
        assertEquals("Без uTLS", handshakeRow(saved.outbounds.last().singBoxJson)?.effectiveValue)
        assertEquals(off, back.exits.select("b", back.draft).draft)
        val restored = back.exits.restore(ProfilePart.FINGERPRINT, back.draft, "b")
        assertEquals(emptySet<ProfilePart>(), restored.exits.changes(restored.draft))
        assertEquals(other, restored.exits.prepare(restored.draft).outbounds.last().singBoxJson)
    }

    @Test fun theRequiredRealityClientIsDisclosedAndTheOriginalIsPreserved() {
        val imported = raw.replace(""""reality":""", """"utls":{"enabled":false,"future":7},"reality":""")
        val row = requireNotNull(handshakeRow(imported))
        assertEquals("Без uTLS", row.profileValue)
        assertEquals(TlsHandshake.DEFAULT_FINGERPRINT, row.effectiveValue)
        assertTrue(row.overridden)
        assertEquals(FieldSource.SYSTEM, row.source)
        val source = source(imported)
        assertEquals(imported, source.prepare(source.draft).outboundJson)
        val compiled = TlsHandshake.apply(Json.parseToJsonElement(imported).jsonObject, EngineDefaults())
        assertEquals(7, compiled.getValue("tls").jsonObject.getValue("utls").jsonObject.getValue("future").jsonPrimitive.int)
    }

    @Test fun disabledAndIncompleteTlsSectionsDoNotShowActiveControlsOrChangeOnAnotherEdit() {
        for (fields in listOf("", """"enabled":false,""", """"enabled":"true",""")) {
            val imported = other.replace(
                """"enabled":true""",
                """$fields"server_name":"inactive.example","reality":{"enabled":true},"utls":{"enabled":true}"""
            )
            val source = source(imported)
            val inbound = Json.parseToJsonElement(imported).jsonObject
            assertFalse(source.owned.hasTls)
            assertFalse(source.owned.supportsFingerprint)
            assertEquals(OwnedOutbound.REALITY_ABSENT, source.owned.reality)
            assertNull(handshakeRow(imported))
            assertEquals(inbound, TlsHandshake.apply(inbound, EngineDefaults()))
            val saved = source.prepare(source.draft.copy(port = "8888")).outboundJson
            assertEquals(inbound["tls"], Json.parseToJsonElement(saved).jsonObject["tls"])
        }
    }

    @Test fun platformTlsEngineDoesNotAcceptOrReportABrowserFingerprint() {
        val imported = other.replace(""""enabled":true""", """"enabled":true,"engine":"windows"""")
        val outbound = Json.parseToJsonElement(imported).jsonObject
        assertTrue(source(imported).owned.hasTls)
        assertFalse(source(imported).owned.supportsFingerprint)
        assertNull(handshakeRow(imported))
        assertEquals(outbound, TlsHandshake.apply(outbound, EngineDefaults()))
    }

    @Test fun effectiveViewReadsTheInstalledTagAndShowsOnlyTheActualBrowserFingerprint() {
        val source = source()
        val config = Json.parseToJsonElement(raw).jsonObject
        val compiled = TlsHandshake.apply(config, EngineDefaults())
        val assembled = buildJsonObject { put("outbounds", JsonArray(listOf(compiled))) }
        val fields = ConfigTruth.fields(TruthInput(raw, null, DnsPolicy.TUNNEL, "warn", assembled.toString(), emptyList()))
        assertEquals("grpc", fields.single { it.id == TruthFieldId.TRANSPORT }.effectiveValue)
        val row = fields.single { it.id == TruthFieldId.FINGERPRINT }
        assertEquals("", row.profileValue)
        assertEquals(TlsHandshake.DEFAULT_FINGERPRINT, row.effectiveValue)
        assertEquals(FieldSource.SYSTEM, row.source)
        assertFalse("NOT_A_KEY" in fields.toString())
        assertFalse("PRIVATE_ID" in fields.toString())
        assertTrue(source.owned.supportsFingerprint)
    }

    @Test fun changingDnsTransportShowsOnlyIncompatibleOptionsAndPreservesTheRest() {
        val row = DnsDraft.read(dns).single()
        assertEquals("resolver.example", row.tlsName)
        assertEquals("/dns-query", row.path)
        assertTrue(DnsDraft.valid(row))
        assertFalse(DnsDraft.valid(row.copy(path = "https://dns.example/query")))
        assertFalse(DnsDraft.valid(row.copy(tlsName = "a b")))
        fun save(next: DnsServerDraft) = Json.parseToJsonElement(requireNotNull(DnsDraft.writeAll(dns, listOf(next))))
            .jsonObject["servers"]!!.jsonArray.single().jsonObject
        val tls = row.copy(type = "tls", port = "", tlsName = "new.example")
        assertEquals(setOf("method", "headers", "path"), DnsDraft.removedOptions(tls))
        val encrypted = save(tls)
        assertEquals("new.example", encrypted["tls"]!!.jsonObject["server_name"]!!.jsonPrimitive.content)
        assertTrue("x" in encrypted["tls"]!!.jsonObject)
        assertFalse("server_port" in encrypted || "method" in encrypted || "headers" in encrypted || "path" in encrypted)
        val simple = save(row.copy(type = "udp"))
        assertFalse("tls" in simple)
        assertTrue("x" in simple)
        assertEquals("192.0.2.1", simple["server"]!!.jsonPrimitive.content)
        assertEquals(setOf("type", "tag", "x"), save(row.copy(type = "local")).keys)
        assertEquals(Json.parseToJsonElement(dns).jsonObject["servers"]!!.jsonArray.first(), save(row))
    }
}
