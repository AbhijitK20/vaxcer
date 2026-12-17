package org.vaxcer.openapi

import com.fasterxml.jackson.annotation.JsonSetter
import com.fasterxml.jackson.annotation.Nulls
import org.vaxcer.web.annotation.RequestBody
import org.vaxcer.web.http.HttpMethod
import org.vaxcer.web.routing.Router
import org.junit.jupiter.api.Test
import tools.jackson.databind.JsonNode
import tools.jackson.databind.node.ArrayNode
import tools.jackson.databind.node.BigIntegerNode
import tools.jackson.databind.node.BinaryNode
import tools.jackson.databind.node.BooleanNode
import tools.jackson.databind.node.DecimalNode
import tools.jackson.databind.node.DoubleNode
import tools.jackson.databind.node.FloatNode
import tools.jackson.databind.node.IntNode
import tools.jackson.databind.node.MissingNode
import tools.jackson.databind.node.NullNode
import tools.jackson.databind.node.ObjectNode
import tools.jackson.databind.node.POJONode
import tools.jackson.databind.node.StringNode
import kotlin.reflect.typeOf
import kotlin.test.assertEquals
import kotlin.test.assertNull

class JacksonSchemaTest {
    class Patch {
        private var supplied = false

        @JsonSetter("avatarUrl")
        fun readAvatar(value: String?) { supplied = value != null }

        @field:JsonSetter("active", nulls = Nulls.FAIL)
        private var activeFlag: Boolean? = null

        @set:JsonSetter("title")
        var caption: String = ""

        @field:JsonSetter("alias")
        var displayName: String? = null

        var count: Int = 0
            private set

        @JsonSetter("count")
        fun readCount(value: String) { count = value.toInt() }
    }

    class Controller {
        fun patch(@RequestBody body: Patch): Patch = body
    }

    @Test
    fun `tree schemas describe the JSON representation of each node type`() {
        val generator = OpenApiGenerator()
        assertEquals(mapOf("type" to "object"), generator.schema(typeOf<ObjectNode>()))
        assertEquals(mapOf("type" to "array", "items" to emptyMap<String, Any>()), generator.schema(typeOf<ArrayNode>()))
        assertEquals(mapOf("type" to "string"), generator.schema(typeOf<StringNode>()))
        assertEquals(mapOf("type" to "string", "contentEncoding" to "base64"), generator.schema(typeOf<BinaryNode>()))
        assertEquals(mapOf("type" to "boolean"), generator.schema(typeOf<BooleanNode>()))
        assertEquals(mapOf("type" to "integer"), generator.schema(typeOf<IntNode>()))
        assertEquals(mapOf("type" to "integer"), generator.schema(typeOf<BigIntegerNode>()))
        assertEquals(mapOf("type" to "number"), generator.schema(typeOf<DecimalNode>()))
        val floatingPoint = mapOf("anyOf" to listOf(mapOf("type" to "number"), mapOf("enum" to listOf("NaN", "Infinity", "-Infinity"))))
        assertEquals(floatingPoint, generator.schema(typeOf<FloatNode>()))
        assertEquals(floatingPoint, generator.schema(typeOf<DoubleNode>()))
        assertEquals(mapOf("type" to "null"), generator.schema(typeOf<NullNode>()))
        assertEquals(mapOf("type" to "null"), generator.schema(typeOf<MissingNode>()))
        assertEquals(mapOf("type" to "array", "items" to mapOf("type" to "null")), generator.schema(typeOf<List<NullNode?>>()))
        assertEquals(emptyMap(), generator.schema(typeOf<JsonNode>()))
        assertEquals(emptyMap(), generator.schema(typeOf<POJONode>()))
    }

    @Test
    fun `explicit setter properties use their wire names and access directions`() {
        val controller = Controller()
        val router = Router()
        router.documentedRoute(Controller::class, HttpMethod.PATCH, "/patch", controller::patch)
        val document = OpenApiGenerator("3.2.1").generate(router.routes)
        val schemas = (document["components"] as Map<*, *>)["schemas"] as Map<*, *>
        val patch = schemas["Patch"] as Map<*, *>
        val stringOrNull = listOf("string", "null")
        assertEquals(
            mapOf(
                "avatarUrl" to mapOf("type" to stringOrNull, "writeOnly" to true),
                "active" to mapOf("type" to "boolean", "writeOnly" to true),
                "title" to mapOf("type" to "string"),
                "alias" to mapOf("type" to stringOrNull, "writeOnly" to true),
                "displayName" to mapOf("type" to stringOrNull, "readOnly" to true),
                "count" to mapOf("anyOf" to listOf(mapOf("type" to "string"), mapOf("type" to "integer", "format" to "int32"))),
            ),
            patch["properties"],
        )
        assertNull(patch["required"])
    }
}
