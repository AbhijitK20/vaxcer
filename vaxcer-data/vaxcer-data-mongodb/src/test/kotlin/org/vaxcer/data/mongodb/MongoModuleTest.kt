package org.vaxcer.data.mongodb

import org.vaxcer.core.container.VaxelContainer
import org.vaxcer.core.env.Environment
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertFalse

class MongoModuleTest {
    @Test
    fun `without Prometheus the client is registered without pool metrics`() {
        val names = definitions(ClassLoader.getPlatformClassLoader())
        assertContains(names, "mongoClient")
        assertFalse("mongoMetrics" in names)
    }

    @Test
    fun `with Prometheus the module registers pool metrics`() {
        assertContains(definitions(javaClass.classLoader), "mongoMetrics")
    }

    private fun definitions(loader: ClassLoader): Set<String> {
        val environment = Environment.of(
            "vaxcer.data.mongodb.connection-string" to "mongodb://localhost",
            "vaxcer.data.mongodb.database" to "orders",
        )
        return VaxelContainer(environment).use { container ->
            MongoModule().configure(container, loader)
            container.vaxelNames
        }
    }
}
