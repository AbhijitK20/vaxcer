package org.vaxcer.data.rabbitmq

import com.rabbitmq.client.AMQP
import org.vaxcer.core.container.VaxelContainer
import org.vaxcer.core.env.Environment
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

class RabbitMqModuleTest {
    @Test
    fun `without OpenTelemetry the codec leaves the coroutine context empty`() {
        assertEquals(EmptyCoroutineContext, deliveryContext(ClassLoader.getPlatformClassLoader()))
    }

    @Test
    fun `the API alone does not enable context propagation`() {
        val apiOnly = object : ClassLoader(javaClass.classLoader) {
            override fun loadClass(name: String): Class<*> {
                if (name.startsWith("io.opentelemetry.extension.kotlin.")) throw ClassNotFoundException(name)
                return super.loadClass(name)
            }
        }
        assertEquals(EmptyCoroutineContext, deliveryContext(apiOnly))
    }

    @Test
    fun `the API and Kotlin extension enable context propagation`() {
        assertNotEquals(EmptyCoroutineContext, deliveryContext(javaClass.classLoader))
    }

    private fun deliveryContext(loader: ClassLoader): CoroutineContext {
        val environment = Environment.of("vaxcer.messaging.rabbitmq.uri" to "amqp://localhost")
        return VaxelContainer(environment).use { container ->
            RabbitMqModule().configure(container, loader)
            container.refresh()
            container.get<RabbitMqMessageCodec>().context(AMQP.BasicProperties.Builder().build())
        }
    }
}
