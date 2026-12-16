package app.lernet.engine.compile

import app.lernet.config.model.DnsPolicy
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class CompilationDescriptionTest {
    @Test fun diagnosticDescriptionsCannotExpandAFullConfigurationOrApplicationList() {
        val body = """{"password":"PRIVATE-AUTH","server":"PRIVATE-HOST"}"""
        val defaults = EngineDefaults(bypassApps = listOf("org.example.PRIVATE"))
        val source = TruthInput(body, body, DnsPolicy.PROFILE, "warn", body, emptyList(), defaults)
        val field = FieldView(TruthFieldId.SERVER, "PRIVATE-HOST", null, "PRIVATE-HOST", FieldSource.PROFILE, false, null, null)
        val preview = ConfigPreview(listOf(field), "{}", emptyList(), body)
        val effective = AssembledConfig(body, "PRIVATE-TAG", emptyList(), guardedSiteJson = body)
        val dns = PreparedDns(Json.parseToJsonElement(body).jsonObject, emptyList())
        val stamped = StampedConfig(body, emptyList())
        assertEquals(body, preview.fullEngineJson)
        assertEquals(body, effective.json)
        for (item in listOf(defaults, source, field, preview, effective, dns, stamped)) {
            assertFalse(item.javaClass.simpleName, item.toString().contains("PRIVATE"))
        }
    }
}
