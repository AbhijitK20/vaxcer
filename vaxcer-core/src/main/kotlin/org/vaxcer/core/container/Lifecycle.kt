package org.vaxcer.core.container

import org.vaxcer.core.PostConstruct
import org.vaxcer.core.PreDestroy
import kotlin.reflect.KFunction
import kotlin.reflect.full.hasAnnotation
import kotlin.reflect.full.memberFunctions
import kotlin.reflect.jvm.isAccessible

internal object Lifecycle {
    /** Calls `@PostConstruct` methods and returns the shutdown callbacks. */
    fun invokePostConstructAndCollectDestroy(definition: VaxelDefinition, instance: Any): List<() -> Unit> {
        // The container and environment manage their own lifecycle. JVM primitives have no lifecycle methods.
        if (instance is VaxelContainer || instance is org.vaxcer.core.env.Environment || instance::class.javaPrimitiveType != null) return emptyList()

        val functions = runCatching { instance::class.memberFunctions }.getOrDefault(emptyList())
        functions.filter { it.hasAnnotation<PostConstruct>() }.forEach { function ->
            invokeNoArg(definition, function, instance, "@PostConstruct")
        }

        val destroy = ArrayList<() -> Unit>()
        functions.filter { it.hasAnnotation<PreDestroy>() }.forEach { function ->
            validate(definition, function, "@PreDestroy")
            if (instance !is AutoCloseable || function.name != "close") {
                destroy += { invokeNoArg(definition, function, instance, "@PreDestroy") }
            }
        }
        if (instance is AutoCloseable) destroy += instance::close
        return destroy
    }

    private fun invokeNoArg(definition: VaxelDefinition, function: KFunction<*>, instance: Any, kind: String) {
        validate(definition, function, kind)
        function.isAccessible = true
        try {
            function.call(instance)
        } catch (e: Throwable) {
            val cause = unwrap(e)
            throw VaxelCreationException("$kind method ${function.name}() failed for Vaxel $definition: ${cause.message}", cause)
        }
    }

    private fun validate(definition: VaxelDefinition, function: KFunction<*>, kind: String) {
        if (function.parameters.size != 1 || function.isSuspend) {
            throw VaxelCreationException("$kind method ${function.name}() on Vaxel $definition must be a non-suspend function with no parameters")
        }
    }
}
