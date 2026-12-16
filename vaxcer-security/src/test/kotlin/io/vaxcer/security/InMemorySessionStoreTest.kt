package io.vaxcer.security

import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TestTimeSource

class InMemorySessionStoreTest {
    private val time = TestTimeSource()
    private val store = InMemorySessionStore(time)

    @Test
    fun `when the time to live passes then the session is gone`() = runBlocking {
        store.save("a", "data", 10.seconds)
        time += 9.seconds
        assertEquals("data", store.load("a"))

        time += 1.seconds
        assertNull(store.load("a"))
    }

    @Test
    fun `when sessions expire without another read then a later save removes them`() = runBlocking {
        store.save("a", "data", 10.seconds)
        time += 2.minutes

        store.save("b", "data", 10.seconds)

        assertEquals(1, store.size)
    }
}
