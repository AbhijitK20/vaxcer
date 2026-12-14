package io.vaxcer.ksp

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
