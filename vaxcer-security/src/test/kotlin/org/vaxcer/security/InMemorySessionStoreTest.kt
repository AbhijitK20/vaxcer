package org.vaxcer.security

import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TestTimeSource

class InMemorySessionStoreTest {
    private val time = TestTimeSource()
    private val store = InMemorySessionStore(time)

    @Test
    fun `when the time to live passes without an update then the session is gone`() = runBlocking {
        store.create("a", mapOf("k" to "v"), 10.seconds)
        time += 9.seconds
        assertTrue(store.update("a", emptyMap(), 10.seconds))
        time += 9.seconds
        assertEquals(mapOf("k" to "v"), store.load("a"))

        time += 1.seconds
        assertNull(store.load("a"))
    }

    @Test
    fun `when changes are applied then only the changed names are written`() = runBlocking {
        store.create("a", mapOf("cart" to "1", "user" to "alice"), 10.seconds)

        assertTrue(store.update("a", mapOf("cart" to "2"), 10.seconds))
        assertTrue(store.update("a", mapOf("user" to null, "theme" to "dark"), 10.seconds))

        assertEquals(mapOf("cart" to "2", "theme" to "dark"), store.load("a"))
    }

    @Test
    fun `when the session is deleted or expired then an update does not bring it back`() = runBlocking {
        store.create("a", mapOf("k" to "v"), 10.seconds)
        store.delete("a")
        assertFalse(store.update("a", mapOf("k" to "w"), 10.seconds))
        assertNull(store.load("a"))

        store.create("b", mapOf("k" to "v"), 10.seconds)
        time += 10.seconds
        assertFalse(store.update("b", emptyMap(), 10.seconds))
        assertEquals(0, store.size)
    }

    @Test
    fun `when sessions expire without another read then a later create removes them`() = runBlocking {
        store.create("a", emptyMap(), 10.seconds)
        time += 2.minutes

        store.create("b", emptyMap(), 10.seconds)

        assertEquals(1, store.size)
    }
}
