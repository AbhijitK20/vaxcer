package org.vaxcer.ksp

import org.junit.jupiter.api.Nested
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class DependencyValidatorTest {
    @Test
    fun `only explicit module IDs must match even when their registry names collide`() {
        assertEquals(registryClassName("pay-ments"), registryClassName("payments"))
        val missing = missingModules(setOf("orders", "payments"), listOf("orders", "pay-ments", "inventory"))
        assertEquals(setOf("payments"), missing)
        assertTrue(missingModules(emptySet(), listOf("orders")).isEmpty())
    }

    @Test
    fun `a missing qualified argument reports the injection path and parameter`() {
        val controller = Candidate("Controller", "controller", parameters = listOf(RequiredParameter("service", "Service")))
        val argument = RequiredParameter("repository", "Repository", qualifier = "sql")
        val service = Candidate("Service", "service", parameters = listOf(argument))
        val other = Candidate("MemoryRepository", "memory", setOf("Repository"))
        val (parameter, error) = errors(controller, service, other).single()

        assertEquals(argument, parameter)
        assertContains(error, "named 'sql'")
        assertContains(error, "parameter 'repository'")
        assertContains(error, "Controller -> Service -> Repository")
    }

    @Test
    fun `a primary candidate wins over a parameter name and closes the cycle`() {
        val catalog = Candidate("Catalog", "catalog", parameters = listOf(RequiredParameter("memory", "Store")))
        val memory = Candidate("MemoryStore", "memory", setOf("Store"))
        val back = RequiredParameter("catalog", "Catalog")
        val remote = Candidate("RemoteStore", "remote", setOf("Store"), listOf(back), primary = true)
        val (parameter, error) = errors(catalog, memory, remote).single()

        assertEquals(back, parameter)
        assertContains(error, "Catalog -> RemoteStore -> Catalog")
    }

    @Test
    fun `a conditional component can supply or change a candidate at runtime`() {
        val catalog = Candidate("Catalog", "catalog", parameters = listOf(RequiredParameter("store", "Store")))
        val remote = Candidate("RemoteStore", "remote", setOf("Store"), listOf(RequiredParameter("catalog", "Catalog")))
        val conditional = Candidate("Cache", "cache", setOf("Store"), listOf(RequiredParameter("client", "Client")), conditional = true)
        assertTrue(errors(catalog, conditional).isEmpty())
        assertTrue(errors(catalog, remote, conditional).isEmpty())
    }

    @Nested
    inner class ConditionalStores {
        private val catalog = Candidate("Catalog", "catalog", parameters = listOf(RequiredParameter("remote", "Store")))
        private val remote = Candidate("RemoteStore", "remote", setOf("Store"), listOf(RequiredParameter("catalog", "Catalog")))
        private val cache = Candidate("Cache", "cache", setOf("Store"), conditional = true)
        private val primaryCache = Candidate("Cache", "cache", setOf("Store"), conditional = true, primary = true)
        private val primaryRemote = Candidate("RemoteStore", "remote", setOf("Store"), remote.parameters, primary = true)

        @Test
        fun `a fixed primary wins even when a conditional store matches the parameter name`() {
            val byName = Candidate("Catalog", "catalog", parameters = listOf(RequiredParameter("cache", "Store")))
            assertContains(errors(byName, primaryRemote, cache).single().second, "Catalog -> RemoteStore -> Catalog")
        }

        @Test
        fun `a fixed name selects the same store with or without a conditional alternative`() {
            assertContains(errors(catalog, remote, cache).single().second, "Catalog -> RemoteStore -> Catalog")
            assertContains(errors(catalog, primaryRemote, primaryCache).single().second, "Catalog -> RemoteStore -> Catalog")
        }

        @Test
        fun `a conditional primary can override the named store`() {
            assertTrue(errors(catalog, remote, primaryCache).isEmpty())
        }

        @Test
        fun `either of two conditional primaries can be the only active primary`() {
            val memory = Candidate("Memory", "memory", setOf("Store"), conditional = true, primary = true)
            assertTrue(errors(catalog, remote, primaryCache, memory).isEmpty())
        }

        @Test
        fun `a name wins only when there cannot be exactly one other primary`() {
            val memory = Candidate("Memory", "memory", setOf("Store"), primary = true)
            val local = Candidate("Local", "local", setOf("Store"), primary = true)
            assertTrue(errors(catalog, remote, primaryCache, memory).isEmpty())
            assertContains(errors(catalog, remote, primaryCache, memory, local).single().second, "Catalog -> RemoteStore -> Catalog")
        }
    }

    @Test
    fun `an ambiguous injection is deferred unless its name selects one candidate`() {
        val catalog = Candidate("Catalog", "catalog", parameters = listOf(RequiredParameter("store", "Store")))
        val remote = Candidate("RemoteStore", "remote", setOf("Store"), listOf(RequiredParameter("catalog", "Catalog")))
        val memory = Candidate("MemoryStore", "memory", setOf("Store"))
        assertTrue(errors(catalog, remote, memory).isEmpty())
        val selected = Candidate("Catalog", "catalog", parameters = listOf(RequiredParameter("remote", "Store")))
        assertContains(errors(selected, remote, memory).single().second, "Catalog -> RemoteStore -> Catalog")
    }

    private fun errors(vararg candidates: Candidate): List<Pair<RequiredParameter, String>> =
        buildList { checkDependencies(candidates.toList()) { parameter, message -> add(parameter to message) } }
}
