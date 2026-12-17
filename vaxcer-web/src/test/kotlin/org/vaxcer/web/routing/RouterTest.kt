package org.vaxcer.web.routing

import org.vaxcer.web.http.HttpMethod.DELETE
import org.vaxcer.web.http.HttpMethod.GET
import org.vaxcer.web.http.HttpMethod.HEAD
import org.vaxcer.web.http.HttpMethod.POST
import org.vaxcer.web.http.HttpMethod.PUT
import org.vaxcer.web.http.HttpResponse
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertSame

class RouterTest {
    private val ok = RouteHandler { HttpResponse.ok("") }

    @Test
    fun `when literal and variable routes are registered then each matching path selects its route`() {
        val router = Router()
        val users = router.add(GET, "/users", ok)
        val user = router.add(GET, "/users/{id}", ok)

        assertSame(users, assertIs<RouteMatch.Found>(router.match(GET, "/users")).route)
        val found = assertIs<RouteMatch.Found>(router.match(GET, "/users/42"))
        assertSame(user, found.route)
        assertEquals(mapOf("id" to "42"), found.pathVariables)
    }

    @Test
    fun `when literal and variable segments both match then the literal route wins`() {
        val router = Router()
        val me = router.add(GET, "/users/me", ok)
        router.add(GET, "/users/{id}", ok)

        assertSame(me, assertIs<RouteMatch.Found>(router.match(GET, "/users/me")).route)
    }

    @Test
    fun `when a literal branch reaches a dead end then matching retries the variable branch`() {
        val router = Router()
        router.add(GET, "/files/static/meta", ok)
        val byName = router.add(GET, "/files/{name}/raw", ok)

        val found = assertIs<RouteMatch.Found>(router.match(GET, "/files/static/raw"))
        assertSame(byName, found.route)
        assertEquals(mapOf("name" to "static"), found.pathVariables)
    }

    @Test
    fun `when a pattern has several variables then each name receives its own segment`() {
        val router = Router()
        router.add(GET, "/users/{userId}/posts/{postId}", ok)

        val found = assertIs<RouteMatch.Found>(router.match(GET, "/users/1/posts/2"))
        assertEquals(mapOf("userId" to "1", "postId" to "2"), found.pathVariables)
    }

    @Test
    fun `when a path exists for other methods then the router reports all allowed methods`() {
        val router = Router()
        router.add(GET, "/users/me", ok)
        router.add(PUT, "/users/me", ok)
        router.add(POST, "/users/{id}", ok)

        val result = assertIs<RouteMatch.MethodNotAllowed>(router.match(DELETE, "/users/me"))
        assertEquals(setOf(GET, HEAD, PUT, POST), result.allowed)
    }

    @Test
    fun `when no path matches then the router returns not found`() {
        val router = Router()
        router.add(GET, "/users/{id}", ok)

        assertEquals(RouteMatch.NotFound, router.match(GET, "/users"))
        assertEquals(RouteMatch.NotFound, router.match(GET, "/users/1/extra"))
    }

    @Test
    fun `when only GET is registered then HEAD uses the GET route`() {
        val router = Router()
        val get = router.add(GET, "/users", ok)

        assertSame(get, assertIs<RouteMatch.Found>(router.match(HEAD, "/users")).route)
    }

    @Test
    fun `when both HEAD and GET are registered then HEAD selects its own route`() {
        val router = Router()
        val head = router.add(HEAD, "/users", ok)
        router.add(GET, "/users", ok)

        val match = assertIs<RouteMatch.Found>(router.match(HEAD, "/users"))
        assertSame(head, match.route)
    }

    @Test
    fun `when a variable contains encoded characters then decoding preserves segment boundaries`() {
        val router = Router()
        router.add(GET, "/files/{name}", ok)

        val found = assertIs<RouteMatch.Found>(router.match(GET, "/files/a%2Fb%20c+d"))
        assertEquals("a/b c+d", found.pathVariables["name"])
        assertEquals(mapOf("name" to "\uD55C\uAE00"), assertIs<RouteMatch.Found>(router.match(GET, "/files/%ED%95%9C%EA%B8%80")).pathVariables)
    }

    @Test
    fun `when a segment has invalid percent encoding then matching raises InvalidPathException`() {
        val router = Router()
        router.add(GET, "/files/{name}", ok)

        assertFailsWith<InvalidPathException> { router.match(GET, "/files/%zz") }
        assertFailsWith<InvalidPathException> { router.match(GET, "/files/%ff") }
    }

    @Test
    fun `when a path contains empty segments then matching ignores the extra slashes`() {
        val router = Router()
        router.add(GET, "/users", ok)

        assertIs<RouteMatch.Found>(router.match(GET, "/users/"))
        assertIs<RouteMatch.Found>(router.match(GET, "//users"))
    }

    @Test
    fun `when routes share a variable prefix then each handler receives its declared names`() {
        val router = Router()
        router.add(POST, "/orders/{orderId}/items/{itemId}", ok)
        router.add(GET, "/orders/{id}", ok)
        router.add(GET, "/orders/{order}/history", ok)

        assertEquals(mapOf("id" to "42"),
            assertIs<RouteMatch.Found>(router.match(GET, "/orders/42")).pathVariables)
        assertEquals(mapOf("orderId" to "42", "itemId" to "7"),
            assertIs<RouteMatch.Found>(router.match(POST, "/orders/42/items/7")).pathVariables)
        assertEquals(mapOf("order" to "42"),
            assertIs<RouteMatch.Found>(router.match(GET, "/orders/42/history")).pathVariables)
    }

    @Test
    fun `when a registration would duplicate or conflict with a route then the router rejects it`() {
        val router = Router()
        router.add(GET, "/users/{id}", ok)

        assertFailsWith<IllegalStateException> { router.add(GET, "/users/{id}", ok) }
        assertFailsWith<IllegalStateException> { router.add(DELETE, "/users/{userId}", ok) }
    }

    @Test
    fun `when a route pattern has invalid variables or structure then parsing fails`() {
        assertFailsWith<IllegalArgumentException> { PathPattern.parse("users") }
        assertFailsWith<IllegalArgumentException> { PathPattern.parse("/users/a{id}") }
        assertFailsWith<IllegalArgumentException> { PathPattern.parse("/users/{1id}") }
        assertFailsWith<IllegalArgumentException> { PathPattern.parse("/a/{id}/b/{id}") }
    }

    @Test
    fun `when route prefixes are nested then the registered path includes each prefix`() {
        val router = Router().routes {
            prefix("/api") {
                prefix("v1/") {
                    get("/users") { HttpResponse.ok("") }
                }
            }
        }
        assertIs<RouteMatch.Found>(router.match(GET, "/api/v1/users"))
    }

    @Test
    fun `when versions of a route exist then the requested version selects its route and others fall back`() {
        val router = Router()
        val latest = router.add(GET, "/orders", ok)
        val v1 = router.add(GET, "/orders", "1", ok)

        assertSame(v1, assertIs<RouteMatch.Found>(router.match(GET, "/orders", "1")).route)
        assertSame(v1, assertIs<RouteMatch.Found>(router.match(HEAD, "/orders", "1")).route)
        assertSame(latest, assertIs<RouteMatch.Found>(router.match(GET, "/orders", "9")).route)
        assertSame(latest, assertIs<RouteMatch.Found>(router.match(GET, "/orders")).route)
    }

    @Test
    fun `when only versioned routes exist then a missing or unknown version is unsupported`() {
        val router = Router()
        router.add(GET, "/orders", "1", ok)
        router.add(GET, "/orders", "2", ok)

        val missing = assertIs<RouteMatch.UnsupportedVersion>(router.match(GET, "/orders"))
        assertEquals(null, missing.version)
        assertEquals(setOf("1", "2"), missing.supported)
        assertEquals("3", assertIs<RouteMatch.UnsupportedVersion>(router.match(GET, "/orders", "3")).version)
        assertIs<RouteMatch.MethodNotAllowed>(router.match(POST, "/orders", "1"))
    }

    @Test
    fun `when a version is registered twice or versions disagree on streaming then registration fails`() {
        val router = Router()
        router.add(POST, "/uploads", "1", ok)

        assertFailsWith<IllegalStateException> { router.add(POST, "/uploads", "1", ok) }
        assertFailsWith<IllegalStateException> { router.add(POST, "/uploads", "2", RouteHandler.streaming { HttpResponse.ok("") }) }
        assertFailsWith<IllegalArgumentException> { router.add(POST, "/uploads", " ", ok) }
    }

    @Test
    fun `when a literal path has no route for the version then the search does not fall back to a variable route`() {
        val router = Router()
        router.add(POST, "/files/import", "1", RouteHandler.streaming { HttpResponse.ok("") })
        router.add(POST, "/files/{id}", ok)

        assertEquals("2", assertIs<RouteMatch.UnsupportedVersion>(router.match(POST, "/files/import", "2")).version)
        assertEquals(mapOf("id" to "a"), assertIs<RouteMatch.Found>(router.match(POST, "/files/a", "2")).pathVariables)
    }

    @Test
    fun `when versions of a route spell the path differently then registration fails`() {
        val router = Router()
        router.add(GET, "/caf%C3%A9", "1", ok)

        assertFailsWith<IllegalStateException> { router.add(GET, "/café", "2", ok) }
    }
}
