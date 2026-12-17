package org.vaxcer.test

import org.vaxcer.VaxcerApplication
import org.vaxcer.VaxcerBuilder
import org.junit.jupiter.api.extension.BeforeAllCallback
import org.junit.jupiter.api.extension.ExtendWith
import org.junit.jupiter.api.extension.ExtensionContext
import org.junit.jupiter.api.extension.ParameterContext
import org.junit.jupiter.api.extension.ParameterResolutionException
import org.junit.jupiter.api.extension.ParameterResolver
import org.junit.platform.commons.support.AnnotationSupport
import org.vaxcer.core.container.InjectionPoint
import java.lang.reflect.Constructor
import java.lang.reflect.Method
import kotlin.reflect.KClass
import kotlin.reflect.KParameter
import kotlin.reflect.jvm.kotlinFunction

/**
 * Starts an application for a test class. Constructors and test methods can receive
 * [TestClient], [TestApplication], [VaxcerApplication], and Vaxels from the container.
 *
 * Test classes with the same application, properties, profiles, and configurer share one instance.
 * The extension stops it after all tests finish.
 *
 * ```
 * @VaxcerTest(App::class, properties = ["feature.enabled=true"])
 * class UserApiTest(private val client: TestClient, private val users: UserRepository) {
 *     @Test
 *     fun `finds a user`() {
 *         client.get("/users/1").expectStatus(200).expectJson("/name", "kim")
 *     }
 * }
 * ```
 */
@Target(AnnotationTarget.CLASS)
@Retention(AnnotationRetention.RUNTIME)
@MustBeDocumented
@java.lang.annotation.Inherited // Test classes can inherit this annotation from a common base class.
@ExtendWith(VaxcerExtension::class)
public annotation class VaxcerTest(
    val application: KClass<*>,
    /** Properties in `"key=value"` format. These take the highest precedence. */
    val properties: Array<String> = [],
    val profiles: Array<String> = [],
    /** Configures the application in code, for example to replace a Vaxel. Supply an object or a class with a no-argument constructor. */
    val configurer: KClass<out VaxcerTestConfigurer> = VaxcerTestConfigurer.None::class,
)

/**
 * ```
 * class FakePayments : VaxcerTestConfigurer {
 *     override fun configure(builder: VaxcerBuilder) {
 *         builder.vaxels { replace(PaymentGateway::class, FakePaymentGateway()) }
 *     }
 * }
 * ```
 */
public fun interface VaxcerTestConfigurer {
    public fun configure(builder: VaxcerBuilder)

    public class None : VaxcerTestConfigurer {
        override fun configure(builder: VaxcerBuilder): Unit = Unit
    }
}

public class VaxcerExtension : BeforeAllCallback, ParameterResolver {
    private data class Key(
        val application: KClass<*>,
        val properties: List<String>,
        val profiles: List<String>,
        val configurer: KClass<*>,
    )

    /** Reports startup failures at the test class level. */
    override fun beforeAll(context: ExtensionContext) {
        application(context)
    }

    override fun supportsParameter(parameterContext: ParameterContext, extensionContext: ExtensionContext): Boolean {
        val type = parameterContext.parameter.type
        if (type in OWN_TYPES) return true
        if (type.name.startsWith("org.junit.") || type.isPrimitive) return false
        val container = application(extensionContext).application.container
        return container.getAll(type.kotlin).isNotEmpty()
    }

    override fun resolveParameter(parameterContext: ParameterContext, extensionContext: ExtensionContext): Any {
        val app = application(extensionContext)
        return when (val type = parameterContext.parameter.type) {
            TestClient::class.java -> app.client
            TestApplication::class.java -> app
            VaxcerApplication::class.java -> app.application
            else -> try {
                app.application.container.resolve(InjectionPoint(type.kotlin, preferredName = parameterName(parameterContext)))!!
            } catch (e: RuntimeException) {
                throw ParameterResolutionException("Cannot resolve a Vaxel for ${parameterContext.parameter}: ${e.message}", e)
            }
        }
    }

    /** When several Vaxels have the same type, match the parameter name from Kotlin metadata. */
    private fun parameterName(parameterContext: ParameterContext): String? = runCatching {
        val function = when (val executable = parameterContext.declaringExecutable) {
            is Method -> executable.kotlinFunction
            is Constructor<*> -> executable.kotlinFunction
        }
        function?.parameters?.filter { it.kind == KParameter.Kind.VALUE }?.getOrNull(parameterContext.index)?.name
    }.getOrNull()

    private fun application(context: ExtensionContext): TestApplication {
        val annotation = findAnnotation(context.requiredTestClass)
            ?: throw IllegalStateException("Missing @VaxcerTest on ${context.requiredTestClass.name}")
        val key = Key(
            annotation.application,
            annotation.properties.sorted(),
            annotation.profiles.toList(),
            annotation.configurer,
        )
        val store = context.root.getStore(NAMESPACE)
        return store.computeIfAbsent(key, { start(it) }, TestApplication::class.java)
    }

    private fun findAnnotation(testClass: Class<*>): VaxcerTest? {
        var current: Class<*>? = testClass
        while (current != null) { // @Nested classes inherit the enclosing class's settings.
            AnnotationSupport.findAnnotation(current, VaxcerTest::class.java).orElse(null)?.let { return it }
            current = current.enclosingClass
        }
        return null
    }

    private fun start(key: Key): TestApplication {
        val configurer = key.configurer.objectInstance as VaxcerTestConfigurer?
            ?: key.configurer.java.getDeclaredConstructor().apply { isAccessible = true }.newInstance() as VaxcerTestConfigurer
        val properties = key.properties.map { entry ->
            val separator = entry.indexOf('=')
            require(separator > 0) { "Expected a key=value entry in @VaxcerTest properties, got '$entry'" }
            entry.substring(0, separator).trim() to entry.substring(separator + 1).trim()
        }
        return startTestApplication(key.application) {
            properties(*properties.toTypedArray())
            profiles(*key.profiles.toTypedArray())
            configurer.configure(this)
        }
    }

    private companion object {
        val NAMESPACE: ExtensionContext.Namespace = ExtensionContext.Namespace.create(VaxcerExtension::class.java)
        val OWN_TYPES = setOf(TestClient::class.java, TestApplication::class.java, VaxcerApplication::class.java)
    }
}
