package org.vaxcer.netty

import io.netty.channel.Channel
import io.netty.util.AttributeKey

/**
 * Allows several components to pause socket reads. Reads resume only after every component releases its hold.
 * The pipelining queue and streaming body buffer can apply backpressure independently.
 * Call only on the connection's event-loop thread.
 */
internal class ReadGate private constructor(private val channel: Channel) {
    enum class Reason { PIPELINE, BODY, WEBSOCKET }

    private val reasons = java.util.EnumSet.noneOf(Reason::class.java)

    fun pause(reason: Reason) {
        if (reasons.add(reason)) channel.config().isAutoRead = false
    }

    fun resume(reason: Reason) {
        if (reasons.remove(reason) && reasons.isEmpty() && channel.isActive) {
            channel.config().isAutoRead = true
            channel.read()
        }
    }

    fun isPaused(reason: Reason): Boolean = reason in reasons

    companion object {
        private val KEY = AttributeKey.valueOf<ReadGate>("vaxcer.readGate")

        fun of(channel: Channel): ReadGate {
            val attribute = channel.attr(KEY)
            return attribute.get() ?: ReadGate(channel).also { attribute.set(it) }
        }
    }
}
