package org.vaxcer.openapi

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class OpenApiVersionCompatibilityTest {
    @Test
    fun `keeps user data and field names in their original contexts`() {
        val payload = mapOf("query" to "value", "itemSchema" to "value", "summary" to "value", "deprecated" to true)
        val schema = mapOf(
            "properties" to payload.keys.associateWith { mapOf("type" to "string") },
            "examples" to listOf(payload), "default" to payload, "const" to payload,
            "x-extension" to mapOf("discriminator" to mapOf("defaultMapping" to "A")),
        )
        val document = mapOf(
            "info" to mapOf("summary" to "API"),
            "components" to mapOf(
                "schemas" to mapOf("kind" to schema, "otherDialect" to mapOf(
                    "\$schema" to "https://example.org/custom-dialect", "xml" to mapOf("nodeType" to "custom"),
                )),
                "responses" to mapOf("alias" to mapOf("\$ref" to "#/components/responses/A", "summary" to "Override")),
                "examples" to mapOf("dataValue" to mapOf("summary" to "Example", "value" to payload)),
                "securitySchemes" to mapOf("x-auth" to mapOf("type" to "http", "scheme" to "basic")),
            ),
            "paths" to mapOf("x-extension" to mapOf("query" to payload)),
            "security" to listOf(mapOf("x-auth" to emptyList<String>())),
            "x-extension" to mapOf("tags" to listOf(payload)),
        )
        assertEquals(OpenApiCompatibilityResult(document, emptyList()), forOpenApi31(document))
    }

    @Test
    fun `removes incompatible properties at nested OpenAPI locations and escapes their pointers`() {
        val schema = mapOf("oneOf" to listOf(mapOf("xml" to mapOf("nodeType" to "text"))),
            "discriminator" to mapOf("propertyName" to "type", "defaultMapping" to "Unknown"))
        val media = mapOf("schema" to schema, "itemSchema" to true, "prefixEncoding" to emptyList<Any>(),
            "encoding" to mapOf("part" to mapOf("itemEncoding" to mapOf("contentType" to "text/plain"))),
            "examples" to mapOf("A" to mapOf("serializedValue" to "42")))
        val response = mapOf("summary" to "Done", "content" to mapOf("application/json" to media))
        val pathItem = mapOf("query" to emptyMap<String, Any>(), "additionalOperations" to emptyMap<String, Any>(),
            "post" to mapOf("responses" to mapOf("200" to response)))
        val document = mapOf("\$self" to "api", "components" to mapOf("callbacks" to mapOf(
            "event" to mapOf("{\$request.body#/url}" to pathItem),
        )))
        val result = forOpenApi31(document)
        val item = "/components/callbacks/event/{\$request.body#~1url}"
        val code = "$item/post/responses/200"
        val type = "$code/content/application~1json"
        assertEquals(listOf("/\$self", "$item/query", "$item/additionalOperations", "$code/summary",
            "$type/itemSchema", "$type/prefixEncoding", "$type/encoding/part/itemEncoding", "$type/examples/A/serializedValue",
            "$type/schema/oneOf/0/xml/nodeType", "$type/schema/discriminator/defaultMapping").sorted(), result.omitted)
        val expectedResponse = mapOf("description" to "Done", "content" to mapOf("application/json" to mapOf(
            "schema" to mapOf("oneOf" to listOf(mapOf("xml" to emptyMap<String, Any>())),
                "discriminator" to mapOf("propertyName" to "type")),
            "encoding" to mapOf("part" to emptyMap<String, Any>()),
            "examples" to mapOf("A" to emptyMap<String, Any>()),
        )))
        assertEquals(mapOf("post" to mapOf("responses" to mapOf("200" to expectedResponse))),
            result.document.at("components", "callbacks", "event", "{\$request.body#/url}"))
        // Processing one version must not modify the same customizer's output for 3.2.
        assertTrue("\$self" in document)
        assertEquals("Done", response["summary"])
    }

    @Test
    fun `drops querystring parameters including aliases and keeps other parameters`() {
        val query = mapOf("name" to "all", "in" to "querystring", "content" to mapOf("text/plain" to emptyMap<String, Any>()))
        val alias = mapOf("\$ref" to "#/components/parameters/all")
        val ref = mapOf("\$ref" to "#/components/parameters/alias")
        val cookie = mapOf("name" to "session", "in" to "cookie", "schema" to true, "style" to "cookie")
        val document = mapOf(
            "components" to mapOf("parameters" to mapOf("all" to query, "alias" to alias)),
            "webhooks" to mapOf("new~order" to mapOf("parameters" to listOf(ref, cookie, query))),
        )
        val result = forOpenApi31(document)
        assertEquals(emptyMap<String, Any>(), result.document.at("components", "parameters"))
        assertEquals(listOf(cookie - "style"), result.document.at("webhooks", "new~order", "parameters"))
        assertEquals(listOf("/components/parameters/alias/\$ref", "/components/parameters/all/in",
            "/webhooks/new~0order/parameters/0/\$ref", "/webhooks/new~0order/parameters/1/style",
            "/webhooks/new~0order/parameters/2/in"), result.omitted)
    }

    @Test
    fun `inlines reusable media types with local references and handles cycles and external references`() {
        val record = mapOf("schema" to mapOf("type" to "object"))
        fun ref(name: String) = mapOf("\$ref" to "#/components/mediaTypes/$name")
        val content = mapOf("image/png" to ref("alias"), "text/csv" to ref("cycle"),
            "text/plain" to mapOf("\$ref" to "https://example.org/media.json"))
        val document = mapOf("components" to mapOf(
            "mediaTypes" to mapOf("alias" to ref("record"), "record" to record, "cycle" to ref("cycle")),
            "requestBodies" to mapOf("body" to mapOf("content" to content))))
        val result = forOpenApi31(document)
        assertEquals(mapOf("image/png" to record, "text/csv" to emptyMap<String, Any>(), "text/plain" to emptyMap<String, Any>()),
            result.document.at("components", "requestBodies", "body", "content"))
        assertEquals(listOf("/components/mediaTypes", "/components/requestBodies/body/content/image~1png/\$ref",
            "/components/requestBodies/body/content/text~1csv/\$ref", "/components/requestBodies/body/content/text~1plain/\$ref"),
            result.omitted)
    }

    @Test
    fun `uses component references for URI security requirements and preserves existing schemes`() {
        val uri = "auth.json#/bearer"
        val scheme = mapOf("type" to "oauth2", "deprecated" to false, "oauth2MetadataUrl" to "oauth.json",
            "flows" to mapOf("deviceAuthorization" to emptyMap<String, Any>()))
        val document = mapOf("components" to mapOf("securitySchemes" to mapOf("externalSecurity1" to scheme)),
            "security" to listOf(mapOf("externalSecurity1" to emptyList<String>(), uri to listOf("read"))))
        val result = forOpenApi31(document)
        assertEquals(mapOf("type" to "oauth2", "flows" to emptyMap<String, Any>()),
            result.document.at("components", "securitySchemes", "externalSecurity1"))
        assertEquals(mapOf("\$ref" to uri), result.document.at("components", "securitySchemes", "externalSecurity2"))
        assertEquals(listOf(mapOf("externalSecurity1" to emptyList<String>(), "externalSecurity2" to listOf("read"))),
            result.document["security"])
        assertEquals(listOf("/components/securitySchemes/externalSecurity1/deprecated",
            "/components/securitySchemes/externalSecurity1/flows/deviceAuthorization",
            "/components/securitySchemes/externalSecurity1/oauth2MetadataUrl", "/security/0/auth.json#~1bearer"), result.omitted)
    }

    @Test
    fun `preserves local schema targets beneath omitted media types and operations`() {
        fun ref(path: String) = mapOf("\$ref" to path)
        val productRef = "#/components/mediaTypes/Product/schema"
        val deletedResponse = "#/paths/~1only-query/query/responses/200/content/application~1json/schema"
        val product = mapOf("type" to "object", "properties" to mapOf("next" to ref(productRef)))
        val schema = mapOf("oneOf" to listOf(ref(productRef), ref(deletedResponse), ref("#/x-model")),
            "discriminator" to mapOf("propertyName" to "kind", "mapping" to mapOf("product" to productRef)))
        val document = mapOf("x-model" to true, "paths" to mapOf("/only-query" to mapOf("query" to
            mapOf("responses" to mapOf("200" to mapOf("content" to mapOf("application/json" to mapOf("schema" to false))))))),
            "components" to mapOf("schemas" to mapOf("Model" to schema, "retained1" to true),
                "mediaTypes" to mapOf("Product" to mapOf("schema" to product))))
        val result = forOpenApi31(document)
        val schemas = result.document.at("components", "schemas") as Map<*, *>
        val model = schemas["Model"] as Map<*, *>
        val choices = model["oneOf"] as List<*>
        val saved = (choices[0] as Map<*, *>)["\$ref"] as String
        assertTrue(saved.startsWith("#/components/schemas/"))
        assertEquals(mapOf("type" to "object", "properties" to mapOf("next" to ref(saved))),
            schemas[saved.substringAfterLast('/')])
        assertEquals(false, schemas[((choices[1] as Map<*, *>)["\$ref"] as String).substringAfterLast('/')])
        assertEquals(ref("#/x-model"), choices[2])
        assertEquals(mapOf("product" to saved), (model["discriminator"] as Map<*, *>)["mapping"])
        assertEquals(emptyMap<String, Any>(), result.document["paths"])
    }

    @Test
    fun `drops links and aliases to omitted operations and preserves external and remaining targets`() {
        val alias = mapOf("\$ref" to "#/components/links/byId")
        val links = mapOf(
            "byId" to mapOf("operationId" to "search"),
            "byRef" to mapOf("operationRef" to "#/paths/~1tunnel/additionalOperations/CONNECT"),
            "alias" to alias,
            "live" to mapOf("operationId" to "list"),
            "external" to mapOf("operationRef" to "other.json#/paths/~1search/query"),
        )
        val document = mapOf("components" to mapOf("links" to links), "paths" to mapOf(
            "/list" to mapOf("get" to mapOf("operationId" to "list", "responses" to mapOf("200" to
                mapOf("links" to mapOf("chained" to mapOf("\$ref" to "#/components/links/alias")))))),
            "/search" to mapOf("query" to mapOf("operationId" to "search")),
            "/tunnel" to mapOf("additionalOperations" to mapOf("CONNECT" to emptyMap<String, Any>())),
            "/empty" to emptyMap<String, Any>(),
        ))
        val result = forOpenApi31(document)
        assertEquals(setOf("/list", "/empty"), (result.document["paths"] as Map<*, *>).keys)
        assertEquals(links.filterKeys { it in listOf("live", "external") }, result.document.at("components", "links"))
        assertEquals(mapOf("links" to emptyMap<String, Any>(), "description" to ""),
            result.document.at("paths", "/list", "get", "responses", "200"))
        assertTrue("/paths/~1list/get/responses/200/description" in result.omitted)
    }

    private fun Map<String, Any?>.at(vararg fields: String): Any? = fields.fold(this as Any?) { value, key ->
        (value as Map<*, *>)[key]
    }
}
