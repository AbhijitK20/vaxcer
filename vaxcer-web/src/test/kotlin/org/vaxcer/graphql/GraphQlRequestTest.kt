package org.vaxcer.graphql

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class GraphQlRequestTest {
    @Test
    fun `media negotiation prefers the GraphQL type unless the client ranks legacy JSON higher`() {
        assertEquals(GRAPHQL_JSON, negotiateGraphQlMedia(emptyList()))
        assertEquals(GRAPHQL_JSON, negotiateGraphQlMedia(listOf("application/json, application/graphql-response+json")))
        assertEquals(LEGACY_JSON, negotiateGraphQlMedia(listOf("application/graphql-response+json;q=0.2", "application/json")))
        assertEquals(LEGACY_JSON, negotiateGraphQlMedia(listOf("application/graphql-response+json;q=0, */*;q=0.7")))
        assertEquals(LEGACY_JSON, negotiateGraphQlMedia(listOf("application/json, */*")))
        assertNull(negotiateGraphQlMedia(listOf("text/html, application/*;q=0")))
    }

    @Test
    fun `the request envelope distinguishes absent options from values of an invalid type`() {
        val query = "{ __typename }"
        val request = GraphQlRequest.from(mapOf("query" to query, "operationName" to null, "variables" to mapOf("optional" to null), "unknown" to 1))
        assertEquals(GraphQlRequest(query, null, mapOf("optional" to null), emptyMap()), request)
        assertFailsWith<InvalidGraphQlRequest> { GraphQlRequest.from(mapOf("query" to query, "variables" to listOf(1))) }
        assertFailsWith<InvalidGraphQlRequest> { GraphQlRequest.from(mapOf("query" to query, "operationName" to true)) }
        assertFailsWith<InvalidGraphQlRequest> { GraphQlRequest.from(mapOf("query" to query, "extensions" to "value")) }
        assertFailsWith<InvalidGraphQlRequest> { GraphQlRequest.from(mapOf("variables" to emptyMap<String, Any>())) }
    }
}
