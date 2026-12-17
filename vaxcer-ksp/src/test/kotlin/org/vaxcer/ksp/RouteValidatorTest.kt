package org.vaxcer.ksp

import com.google.devtools.ksp.processing.Resolver
import com.google.devtools.ksp.symbol.ClassKind
import com.google.devtools.ksp.symbol.KSAnnotation
import com.google.devtools.ksp.symbol.KSClassDeclaration
import com.google.devtools.ksp.symbol.KSFunctionDeclaration
import com.google.devtools.ksp.symbol.KSName
import com.google.devtools.ksp.symbol.KSTypeAlias
import com.google.devtools.ksp.symbol.KSValueArgument
import io.mockk.every
import io.mockk.mockk
import org.vaxcer.web.routing.MappingPaths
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
    fun `when a request method is unknown then the error identifies the declaration and full path`() {
        val controller = endpoint(ClassKind.CLASS, "GeEt")
        val client = endpoint(ClassKind.INTERFACE, "GeEt")
        val errors = mutableListOf<Pair<KSFunctionDeclaration, String>>()
        val validator = RouteValidator(resolverWithQueryMethod()) { error, source -> errors += source to error }
        validator.controller(controller, conditional = false)
        validator.client(client)
        val message = "shop.Items.find: Unknown HTTP method 'GeEt' for '/api/items'"
        assertEquals(listOf(controller, client).map { it.getAllFunctions().single() to message }, errors)
    }

    @Test
    fun `when the web module supports a method then a client can use its lowercase name`() {
        val validator = RouteValidator(resolverWithQueryMethod()) { message, _ -> error(message) }
        validator.client(endpoint(ClassKind.INTERFACE, "query"))
    }

    private fun resolverWithQueryMethod(): Resolver {
        val query = mockk<KSClassDeclaration> {
            every { classKind } returns ClassKind.ENUM_ENTRY
            every { simpleName.asString() } returns "QUERY"
        }
        val httpMethod = mockk<KSClassDeclaration> { every { declarations } returns sequenceOf(query) }
        val httpMethodName = mockk<KSName>()
        return mockk {
            every { getKSNameFromString("org.vaxcer.web.http.HttpMethod") } returns httpMethodName
            every { getClassDeclarationByName(httpMethodName) } returns httpMethod
        }
    }

    private fun endpoint(kind: ClassKind, httpMethod: String): KSClassDeclaration {
        val prefix = mapping("/api")
        val method = mapping("/items", httpMethod)
        val owner = mockk<KSClassDeclaration> {
            every { annotations } returns sequenceOf(prefix)
            every { classKind } returns kind
            every { packageName.asString() } returns "shop"
            every { qualifiedName!!.asString() } returns "shop.Items"
        }
        val function = mockk<KSFunctionDeclaration> {
            every { annotations } returns sequenceOf(method)
            every { parentDeclaration } returns owner
            every { extensionReceiver } returns null
            every { qualifiedName!!.asString() } returns "shop.Items.find"
            every { simpleName.asString() } returns "find"
            every { parameters } returns emptyList()
        }
        every { owner.getAllFunctions() } returns sequenceOf(function)
        return owner
    }

    private fun mapping(path: String, vararg methods: String): KSAnnotation {
        fun argument(key: String, item: Any) = mockk<KSValueArgument> {
            every { name!!.asString() } returns key
            every { value } returns item
        }
        val declaration = mockk<KSClassDeclaration> {
            every { qualifiedName!!.asString() } returns "org.vaxcer.web.annotation.RequestMapping"
        }
        val args = listOf(argument("path", path), argument("method", methods.toList()))
        return mockk {
            every { annotationType.resolve().declaration } returns declaration
            every { arguments } returns args
            every { defaultArguments } returns emptyList()
        }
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
    fun `when two routes declare different API versions then their keys differ`() {
        fun orders(version: String?) = controllerRoutes("shop", "/orders", get, emptySet(), version)
        assertNotEquals(orders("1"), orders("2"))
        assertNotEquals(orders(null), orders("1"))
        assertEquals(orders("1"), orders("1"))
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
