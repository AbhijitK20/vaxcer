package org.vaxcer.web.client

import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import java.net.http.HttpResponse.BodySubscriber
import java.nio.ByteBuffer
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionStage
import java.util.concurrent.Flow.Subscription

/** Owns the JDK subscription for one collection, including the time spent running response interceptors. */
internal class StreamingBodySubscriber(private val lifetime: Job) : BodySubscriber<Flow<ByteArray>> {
    private val batches = Channel<List<ByteBuffer>>(1)
    @Volatile private var subscription: Subscription? = null

    init {
        lifetime.invokeOnCompletion {
            batches.cancel()
            subscription?.cancel()
        }
    }

    override fun onSubscribe(subscription: Subscription) {
        this.subscription = subscription
        if (lifetime.isActive) subscription.request(1) else subscription.cancel()
    }

    override fun onNext(item: List<ByteBuffer>) {
        batches.trySend(item)
    }

    override fun onError(throwable: Throwable) {
        batches.close(throwable)
    }

    override fun onComplete() {
        batches.close()
    }

    override fun getBody(): CompletionStage<Flow<ByteArray>> = CompletableFuture.completedFuture(flow {
        for (batch in batches) {
            for (buffer in batch) {
                val chunk = ByteArray(buffer.remaining())
                buffer.get(chunk)
                emit(chunk)
            }
            subscription?.request(1)
        }
    })
}
