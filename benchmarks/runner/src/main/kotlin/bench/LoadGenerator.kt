package bench

import io.netty.bootstrap.Bootstrap
import io.netty.buffer.Unpooled
import io.netty.channel.Channel
import io.netty.channel.ChannelHandlerContext
import io.netty.channel.ChannelInitializer
import io.netty.channel.ChannelOption
import io.netty.channel.MultiThreadIoEventLoopGroup
import io.netty.channel.SimpleChannelInboundHandler
import io.netty.channel.nio.NioIoHandler
import io.netty.channel.socket.SocketChannel
import io.netty.channel.socket.nio.NioSocketChannel
import io.netty.handler.codec.http.DefaultFullHttpRequest
import io.netty.handler.codec.http.FullHttpResponse
import io.netty.handler.codec.http.HttpClientCodec
import io.netty.handler.codec.http.HttpHeaderNames
import io.netty.handler.codec.http.HttpMethod
import io.netty.handler.codec.http.HttpObjectAggregator
import io.netty.handler.codec.http.HttpVersion
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

/** Single-writer latency histogram with 10 µs buckets up to 100 ms and 1 ms buckets up to 10 s. */
class Histogram {
    private val fine = LongArray(10_000)
    private val coarse = LongArray(10_000)
    var count = 0L
        private set

    fun record(nanos: Long) {
        val micros = nanos / 1_000
        if (micros < 100_000) fine[(micros / 10).toInt()]++ else coarse[(micros / 1_000).coerceAtMost(9_999).toInt()]++
        count++
    }

    fun merge(other: Histogram) {
        for (i in fine.indices) fine[i] += other.fine[i]
        for (i in coarse.indices) coarse[i] += other.coarse[i]
        count += other.count
    }

    /** Latency in milliseconds at quantile [q] (0 to 1). */
    fun percentile(q: Double): Double {
        if (count == 0L) return 0.0
        val target = (count * q).toLong().coerceAtLeast(1)
        var seen = 0L
        for (i in fine.indices) {
            seen += fine[i]
            if (seen >= target) return (i * 10 + 10) / 1_000.0
        }
        for (i in coarse.indices) {
            seen += coarse[i]
            if (seen >= target) return (i + 1).toDouble()
        }
        return 10_000.0
    }
}

data class LoadResult(
    val requests: Long,
    val errors: Long,
    val seconds: Double,
    val latency: Histogram,
    val serverCpuSeconds: Double,
    val errorCauses: Map<String, Int> = emptyMap(),
    val backgroundRequests: Long = 0,
) {
    val rps: Double get() = requests / seconds
}

data class BackgroundPost(val path: String, val json: ByteArray, val connections: Int)

/** Sends the next request on each of the [connections] connections as soon as its response arrives. */
class LoadGenerator(private val threads: Int) : AutoCloseable {
    private val group = MultiThreadIoEventLoopGroup(threads, NioIoHandler.newFactory())
    private val histograms = ThreadLocal.withInitial { Histogram().also { all += it } }
    private val all = java.util.concurrent.CopyOnWriteArrayList<Histogram>()
    private val causes = java.util.concurrent.ConcurrentHashMap<String, Int>()

    fun run(
        host: String,
        port: Int,
        path: String,
        connections: Int,
        seconds: Int,
        json: ByteArray? = null,
        background: BackgroundPost? = null,
        readServerCpuSeconds: () -> Double = { 0.0 },
    ): LoadResult {
        all.clear()
        causes.clear()
        val errors = AtomicLong()
        val measurementStart = AtomicLong()
        val durationNanos = TimeUnit.SECONDS.toNanos(seconds.toLong())
        val backgroundRequests = AtomicLong()
        fun request(path: String, body: ByteArray?): DefaultFullHttpRequest {
            val method = if (body == null) HttpMethod.GET else HttpMethod.POST
            val content = if (body == null) Unpooled.EMPTY_BUFFER else Unpooled.wrappedBuffer(body)
            return DefaultFullHttpRequest(HttpVersion.HTTP_1_1, method, path, content).apply {
                headers().set(HttpHeaderNames.HOST, "$host:$port")
                if (body != null) {
                    headers().set(HttpHeaderNames.CONTENT_TYPE, "application/json")
                    headers().setInt(HttpHeaderNames.CONTENT_LENGTH, body.size)
                }
            }
        }
        val primary = request(path, json)
        val secondary = background?.let { request(it.path, it.json) }
        group.forEach { executor -> executor.submit { histograms.remove() }.syncUninterruptibly() }

        fun client(template: DefaultFullHttpRequest) = Bootstrap().group(group).channel(NioSocketChannel::class.java)
            .option(ChannelOption.TCP_NODELAY, true)
            .handler(object : ChannelInitializer<SocketChannel>() {
                override fun initChannel(ch: SocketChannel) {
                    ch.pipeline().addLast(HttpClientCodec(), HttpObjectAggregator(1 shl 20), object : SimpleChannelInboundHandler<FullHttpResponse>() {
                        private var sentAt = 0L

                        private fun send(channel: Channel) {
                            sentAt = System.nanoTime()
                            channel.writeAndFlush(template.retainedDuplicate())
                        }

                        override fun channelActive(ctx: ChannelHandlerContext) = send(ctx.channel())

                        override fun channelRead0(ctx: ChannelHandlerContext, msg: FullHttpResponse) {
                            val receivedAt = System.nanoTime()
                            val start = measurementStart.get()
                            if (start != 0L) {
                                if (receivedAt - start >= durationNanos) {
                                    ctx.close()
                                    return
                                }
                                if (sentAt - start >= 0) {
                                    if (template === primary) histograms.get().record(receivedAt - sentAt)
                                    else backgroundRequests.incrementAndGet()
                                    if (msg.status().code() != 200) errors.incrementAndGet()
                                }
                            }
                            send(ctx.channel())
                        }

                        @Deprecated("Deprecated in Java")
                        override fun exceptionCaught(ctx: ChannelHandlerContext, cause: Throwable) {
                            errors.incrementAndGet()
                            causes.merge("${cause.javaClass.simpleName}: ${cause.message}", 1, Int::plus)
                            ctx.close()
                        }
                    })
                }
            })

        // Connect in batches to stay within the default macOS accept backlog of 128.
        fun connect(bootstrap: Bootstrap, count: Int) = (1..count).chunked(100).flatMap { batch ->
            batch.map { bootstrap.connect(host, port) }.onEach { it.awaitUninterruptibly() }
        }
        val channels = connect(client(primary), connections).toMutableList()
        if (background != null) channels += connect(client(checkNotNull(secondary)), background.connections)
        val failed = channels.count { !it.isSuccess }
        if (failed > 0) {
            causes.merge("Connection failed: ${channels.first { !it.isSuccess }.cause()?.message}", failed, Int::plus)
            errors.addAndGet(failed.toLong())
        }
        // Sample CPU only during the timed load. Opening and draining connections also use server CPU.
        val cpuStart = readServerCpuSeconds()
        measurementStart.set(System.nanoTime())
        Thread.sleep(seconds * 1_000L)
        val serverCpuSeconds = readServerCpuSeconds() - cpuStart
        // Wait for responses to outstanding requests before closing the connections.
        val drainDeadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
        for (connection in channels) {
            val channel = connection.channel()
            val remaining = (drainDeadline - System.nanoTime()).coerceAtLeast(0)
            if (!channel.closeFuture().awaitUninterruptibly(remaining, TimeUnit.NANOSECONDS)) {
                channel.close().syncUninterruptibly()
            }
        }
        primary.release()
        secondary?.release()

        val merged = Histogram()
        all.forEach { merged.merge(it) }
        return LoadResult(merged.count, errors.get(), seconds.toDouble(), merged, serverCpuSeconds, causes.toMap(), backgroundRequests.get())
    }

    override fun close() {
        group.shutdownGracefully(0, 1, TimeUnit.SECONDS).syncUninterruptibly()
    }
}
