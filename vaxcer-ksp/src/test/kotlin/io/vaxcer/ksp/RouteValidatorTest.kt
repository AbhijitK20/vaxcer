package io.vaxcer.ksp

import com.google.devtools.ksp.symbol.KSAnnotation
import com.google.devtools.ksp.symbol.KSClassDeclaration
import com.google.devtools.ksp.symbol.KSTypeAlias
import io.mockk.every
import io.mockk.mockk
import io.vaxcer.web.routing.MappingPaths
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertSame

class RouteValidatorTest {
    private val get = listOf("GET")

    @Test
    fun `when a mapping uses chained type aliases then its declaration is the original annotation class`() {
        val getMapping = mockk<KSClassDeclaration>()
        val fetch = mockk<KSTypeAlias> { every { type.resolve().declaration } returns getMapping }
        val read = mockk<KSTypeAlias> { every { type.resolve().declaration } returns fetch }
        val mapping = mockk<KSAnnotation> { every { annotationType.resolve().declaration } returns read }
        assertSame(getMapping, mapping.declarationOrNull())
    }

    @Test
    fun `a controller may ignore prefix variables but cannot bind an undeclared name`() {
        val path = MappingPaths.controllerPath("/shops/{shop}/", "/items/{id}")
        assertEquals("/shops/{shop}/items/{id}", path)
        assertEquals(listOf("shops", null, "items", null), controllerRoutes("shop", path, get, setOf("id")).single().segments)
        val error = assertFailsWith<IllegalArgumentException> { controllerRoutes("shop", path, get, setOf("itemId")) }
        assertContains(error.message.orEmpty(), "itemId")
        assertContains(error.message.orEmpty(), path)
    }

    @Test
    fun `a repeated variable across the prefix and method is invalid`() {
        val path = MappingPaths.controllerPath("/{id}", "/items/{id}")
        assertFailsWith<IllegalArgumentException> { controllerRoutes("shop", path, get, setOf("id")) }
    }

    @Test
    fun `route identity uses the method decoded literals and variable positions`() {
        fun routes(path: String, methods: List<String> = get) = controllerRoutes("files", path, methods, emptySet())
        val route = routes("/files/a+b/{id}")
        assertEquals(route, routes("//files/a%2Bb/{name}/"))
        assertNotEquals(route, routes("/files/a%20b/{id}"))
        assertNotEquals(route, routes("/files/a+b/current"))
        assertNotEquals(route, routes("/files/a+b/{id}", listOf("POST")))
        assertNotEquals(routes("/a%2Fb"), routes("/a/b"))
    }

    @Test
    fun `when packages can be scanned separately then their routes have distinct keys`() {
        fun status(packageName: String) = controllerRoutes(packageName, "/status", get, emptySet())
        assertNotEquals(status("app.publicapi"), status("app.admin"))
        assertNotEquals(status("app"), status("app.admin"))
    }

    @Test
    fun `an invalid encoded literal is reported with its complete path`() {
        for (path in listOf("/files/%zz", "/files/%FF")) {
            val error = assertFailsWith<IllegalArgumentException> { controllerRoutes("files", path, get, emptySet()) }
            assertContains(error.message.orEmpty(), path)
        }
    }

    @Test
    fun `a client must bind every variable and specify one method and at most one body`() {
        val path = MappingPaths.clientPath("/shops/{shop}", "/items/{id}.json")
        val bound = setOf("shop", "id")
        assertNull(clientRouteError(path, get, bound, 0))
        assertContains(clientRouteError(path, get, setOf("id"), 0).orEmpty(), "shop")
        assertContains(clientRouteError(path, get, bound + "extra", 0).orEmpty(), "extra")
        assertContains(clientRouteError(path, listOf("GET", "POST"), bound, 0).orEmpty(), "HTTP method")
        assertContains(clientRouteError(path, listOf("POST"), bound, 2).orEmpty(), "@RequestBody")
    }
}
