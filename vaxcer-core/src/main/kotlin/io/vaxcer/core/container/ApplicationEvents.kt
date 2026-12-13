package io.vaxcer.core.container

import io.vaxcer.core.EventListener
import io.vaxcer.core.EventPublisher
import io.vaxcer.core.Ordered
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlin.reflect.KClass
import kotlin.reflect.KFunction
import kotlin.reflect.full.callSuspend
import kotlin.reflect.full.hasAnnotation
import kotlin.reflect.full.memberFunctions
import kotlin.reflect.jvm.isAccessible

/** A listener descriptor emitted by vaxcer-ksp. The container supplies the active Vaxel at dispatch time. */
public class GeneratedEventListener(
    public val name: String,
    public val eventType: KClass<*>,
    public val invoke: suspend (target: Any, event: Any) -> Unit,
)

internal class ApplicationEvents : EventPublisher {
    private class Listener(val target: Any, val handler: GeneratedEventListener)

    @Volatile
    private var listeners: List<Listener>? = null

    /** Bind after construction so a listener can itself inject the publisher. */
    fun bind(instances: List<Any>, generated: Boolean) {
        val calls = if (generated) buildMap<KClass<*>, List<GeneratedEventListener>> {
            GeneratedRegistries.load().forEach { putAll(it.listeners) }
        } else emptyMap()
        listeners = instances.flatMap { instance ->
            val handlers = calls[instance::class] ?: reflectiveListeners(instance::class)
            handlers.sortedWith(compareBy({ it.name }, { it.eventType.java.name })).map { Listener(instance, it) }
        }.sortedBy { Ordered.orderOf(it.target) }
    }

    fun clear() {
        listeners = null
    }

    override suspend fun publish(event: Any) {
        val context = currentCoroutineContext()
        context.ensureActive()
        for (listener in checkNotNull(listeners) { "Publish events only after container refresh and before shutdown" }) {
            if (listener.handler.eventType.isInstance(event)) {
                listener.handler.invoke(listener.target, event)
                context.ensureActive()
            }
        }
    }

    private fun reflectiveListeners(type: KClass<*>): List<GeneratedEventListener> {
        // Native images may restrict Java method enumeration for framework and third-party Vaxels.
        // Use the same reflection boundary as the container's lifecycle methods.
        val functions = runCatching {
            if (!GeneratedRegistries.inNativeImage &&
                type.java.methods.none { it.isAnnotationPresent(EventListener::class.java) } &&
                type.java.declaredMethods.none { it.isAnnotationPresent(EventListener::class.java) }
            ) return emptyList()
            type.memberFunctions
        }.getOrDefault(emptyList())
        return functions.filter { it.hasAnnotation<EventListener>() }.map { listener(type, it) }
    }

    private fun listener(type: KClass<*>, function: KFunction<*>): GeneratedEventListener {
        val parameter = function.parameters.getOrNull(1)
        val eventType = parameter?.type?.classifier as? KClass<*>
        if (function.parameters.size != 2 || eventType == null || parameter.isVararg ||
            function.typeParameters.isNotEmpty() || parameter.type.arguments.any { it.type != null }
        ) {
            throw VaxelCreationException(
                "@EventListener method ${type.qualifiedName}.${function.name} must accept one event with a runtime-checkable type",
            )
        }
        function.isAccessible = true
        return GeneratedEventListener(function.name, eventType) { target, event ->
            try {
                function.callSuspend(target, event)
            } catch (e: java.lang.reflect.InvocationTargetException) {
                throw e.targetException
            }
        }
    }
}
