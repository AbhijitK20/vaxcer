package org.vaxcer.web.annotation

import org.vaxcer.web.http.HttpMethod
import org.junit.jupiter.api.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class RequestMappingTest {
    @GetMapping("/items")
    @PostMapping("/items")
    private fun ambiguous() = Unit

    @Test
    fun `when one function has multiple mapping annotations then mapping resolution fails`() {
        val error = assertFailsWith<IllegalArgumentException> {
            ::ambiguous.resolveMapping { throw IllegalArgumentException(it) }
        }
        assertContains(error.message.orEmpty(), "only one mapping annotation")
    }

    @Test
    fun `when methods use string and enum declarations then the mapping includes both sets`() {
        val mapping = RequestMapping(method = arrayOf("get"), methods = arrayOf(HttpMethod.HEAD, HttpMethod.OPTIONS))
        assertEquals(listOf(HttpMethod.GET, HttpMethod.HEAD, HttpMethod.OPTIONS), mapping.resolveMethods { error(it) })
    }

    @Test
    fun `when a method occurs in both declarations then mapping resolution fails`() {
        val mapping = RequestMapping(method = arrayOf("get"), methods = arrayOf(HttpMethod.GET))
        assertFailsWith<IllegalStateException> { mapping.resolveMethods { error(it) } }
    }

    @Test
    fun `when a method string is unknown then a valid enum does not mask the error`() {
        val mapping = RequestMapping(method = arrayOf("unknown"), methods = arrayOf(HttpMethod.GET))
        assertFailsWith<IllegalStateException> { mapping.resolveMethods { error(it) } }
    }
}
