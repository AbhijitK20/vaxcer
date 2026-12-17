package org.vaxcer.openapi

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class OpenApiDocumentCustomizerTest {
    private val version = "3.2.1"

    @Test
    fun `customizers merge into generated operations and schemas in registration order`() {
        val response = mapOf("description" to "OK")
        val responses = mapOf("200" to response)
        val generated = mapOf(
            "openapi" to version,
            "paths" to mapOf("/orders" to mapOf("get" to mapOf("responses" to responses))),
        )
        val headers = mapOf("X-Count" to mapOf("schema" to mapOf("type" to "integer")))
        val result = customizeOpenApiDocument(generated, version, listOf(
            OpenApiDocumentCustomizer { doc ->
                doc.operation("/orders", "GET", mapOf("responses" to mapOf("200" to mapOf("headers" to headers))))
                doc.schema("Result", mapOf("oneOf" to listOf(mapOf("type" to "string"))))
            },
            OpenApiDocumentCustomizer { doc ->
                doc.merge("paths", "/orders", "get", "responses", "200", fields = mapOf("description" to "Order list"))
                doc.schema("Result", mapOf("description" to "Return value"))
            },
        ))
        assertEquals(mapOf("/orders" to mapOf("get" to mapOf("responses" to mapOf(
            "200" to mapOf("description" to "Order list", "headers" to headers),
        )))), result["paths"])
        assertEquals(mapOf("schemas" to mapOf("Result" to mapOf(
            "oneOf" to listOf(mapOf("type" to "string")), "description" to "Return value",
        ))), result["components"])
        assertEquals(mapOf("/orders" to mapOf("get" to mapOf("responses" to responses))), generated["paths"])
    }

    @Test
    fun `root replacement keeps the configured version and supports all JSON value shapes`() {
        val result = customizeOpenApiDocument(emptyMap(), version, listOf(OpenApiDocumentCustomizer { doc ->
            doc.replace(value = mapOf("info" to mapOf("title" to "A"), "tags" to listOf("old"), "x-unused" to true))
            doc.replace("info", value = mapOf("version" to "v1"))
            doc.merge(fields = mapOf("tags" to listOf(mapOf("name" to "new")), "x-example" to null))
            doc.replace("components", "schemas", "Never", value = false)
            doc.remove("x-unused")
            doc.remove("missing", "field")
        }))
        assertEquals(mapOf(
            "openapi" to version, "info" to mapOf("version" to "v1"), "tags" to listOf(mapOf("name" to "new")),
            "x-example" to null, "components" to mapOf("schemas" to mapOf("Never" to false)),
        ), result)
    }

    @Test
    fun `operation uses a fixed field for QUERY and preserves an additional HTTP method name`() {
        val fields = mapOf("description" to "Operation")
        val result = customizeOpenApiDocument(emptyMap(), version, listOf(OpenApiDocumentCustomizer { doc ->
            doc.operation("/index", "QUERY", fields)
            doc.operation("/index", "CONNECT", fields)
            doc.operation("/index", "MyMethod", fields)
        }))
        assertEquals(mapOf("/index" to mapOf(
            "query" to fields,
            "additionalOperations" to mapOf("CONNECT" to fields, "MyMethod" to fields),
        )), result["paths"])
    }

    @Test
    fun `customizers cannot declare a different document version`() {
        assertFailsWith<IllegalArgumentException> {
            customizeOpenApiDocument(mapOf("openapi" to version), version, listOf(OpenApiDocumentCustomizer {
                it.merge(fields = mapOf("openapi" to "3.1.0"))
            }))
        }
    }

    @Test
    fun `array paths edit existing parameters and append to generated lists`() {
        val id = mapOf("name" to "id", "in" to "path", "required" to true)
        val size = mapOf("name" to "size", "in" to "query")
        val header = mapOf("name" to "X-Tenant", "in" to "header")
        val parameters = listOf(id, size)
        val doc = OpenApiDocument(version, mapOf("parameters" to parameters))

        (doc["parameters", "0"] as MutableMap<*, *>).clear()
        assertEquals(id, doc["parameters", "0"])
        doc.merge("parameters", "0", fields = mapOf("description" to "Customer ID"))
        doc.replace("parameters", "1", "name", value = "pageSize")
        doc.append("parameters", value = header)
        assertEquals(listOf(id + ("description" to "Customer ID"), size + ("name" to "pageSize"), header), doc["parameters"])
        doc.remove("parameters", "1")
        assertEquals(header, doc["parameters", "1"])
        assertEquals(null, doc["parameters", "2"])
        assertEquals(listOf(id, size), parameters)

        doc.append("responses", "200", "examples", value = "OK")
        assertEquals("OK", doc["responses", "200", "examples", "0"])
        assertFailsWith<IllegalArgumentException> { doc.merge("parameters", "8", fields = id) }
        assertFailsWith<IllegalArgumentException> { doc.replace("parameters", "name", value = "bad") }
    }
}
