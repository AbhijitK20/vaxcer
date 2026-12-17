@file:Suppress("DEPRECATION")

package org.vaxcer

import org.vaxcer.core.container.VaxelContainer
import org.vaxcer.web.annotation.Controller
import org.vaxcer.web.annotation.RestController
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame

class ControllerDiscoveryTest {
    @Controller("named")
    class NamedController

    @RestController
    class LegacyController

    @RestController
    @Controller
    class BothNames

    @Controller
    data class EqualController(val value: Int)

    @Test
    fun `when both controller names are in use then each annotated instance is selected once`() {
        val first = EqualController(1)
        val second = EqualController(1)
        VaxelContainer().use { container ->
            container.registerClass(NamedController::class)
            container.registerClass(LegacyController::class)
            container.registerClass(BothNames::class)
            container.registerInstance("first", first)
            container.registerInstance("second", second)
            container.refresh()

            val controllers = container.controllers()
            assertEquals(5, controllers.size)
            assertSame(container.get<NamedController>("named"), controllers.filterIsInstance<NamedController>().single())
            assertEquals(listOf(LegacyController::class, BothNames::class),
                controllers.filter { it.javaClass.isAnnotationPresent(RestController::class.java) }.map { it::class })
            val equalControllers = controllers.filterIsInstance<EqualController>()
            assertSame(first, equalControllers[0])
            assertSame(second, equalControllers[1])
        }
    }
}
