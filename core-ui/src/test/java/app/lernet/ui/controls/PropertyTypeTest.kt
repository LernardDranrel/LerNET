package app.lernet.ui.controls

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class PropertyTypeTest {
    @Test fun changingTheKindDoesNotCoerceTextOrAllowInvalidJsonNumbers() {
        assertEquals(JsonPrimitive("001"), PropertyType.TEXT.parseValue("001", false))
        listOf("001", "0.", "true", "NaN", "1e", "0x0").forEach { assertNull(PropertyType.NUMBER.parseValue(it, false)) }
        assertEquals(Json.parseToJsonElement("-2.5e+3"), PropertyType.NUMBER.parseValue(" -2.5e+3 ", false))
        assertEquals(JsonPrimitive(true), PropertyType.FLAG.parseValue("ignored", true))
    }

    @Test fun structureAcceptsObjectsListsAndExplicitNull() {
        assertEquals(JsonNull, PropertyType.STRUCTURE.parseValue("null", false))
        assertEquals(Json.parseToJsonElement("[{}]"), PropertyType.STRUCTURE.parseValue("[{}]", false))
        listOf("{", "true", "5", "\"text\"").forEach { assertNull(PropertyType.STRUCTURE.parseValue(it, false)) }
    }

    @Test fun onlyAnExistingPropertyCanReuseItsName() {
        val fields = JsonObject(mapOf("memo" to JsonPrimitive("text")))
        assertNull(propertyNameError(fields, "memo", "memo"))
        assertNotNull(propertyNameError(fields, null, "memo"))
        assertNotNull(propertyNameError(fields, null, "line\nbreak"))
    }
}
