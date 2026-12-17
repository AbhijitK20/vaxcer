package bench.ratelimit

import org.vaxcer.web.filter.RateLimitFilter
import org.vaxcer.web.http.HttpHeaders
import org.vaxcer.web.http.HttpMethod
import org.vaxcer.web.http.HttpRequest
import java.lang.management.ManagementFactory
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.Executors
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes

private const val KEYS = 4096
private val threads = ManagementFactory.getThreadMXBean()

private class Request(override val remoteAddress: String) : HttpRequest {
    override val method = HttpMethod.GET
    override val path = "/"
    override val headers = HttpHeaders()
    override val queryParameters = emptyMap<String, List<String>>()
    override val pathVariables = emptyMap<String, String>()
    override val body = ByteArray(0)
}

private val clients = Array(KEYS) { Request("client-$it") }

private enum class Workload {
    SINGLE, UNIFORM, SKEWED, RESET;

    fun request(index: Int): HttpRequest = when {
        this == SINGLE -> clients[0]
        this == SKEWED && index % 10 != 0 -> clients[0]
        this == SKEWED -> clients[index / 10 % KEYS]
        else -> clients[index % KEYS]
    }
}

private data class Sample(val start: Long, val end: Long, val blockedMillis: Long, val nanos: LongArray)

private fun run(workload: Workload, workers: Int, iterations: Int): List<Sample> {
    val window = if (workload == Workload.RESET) 1.milliseconds else 1.minutes
    val filter = RateLimitFilter(Int.MAX_VALUE, window, KEYS)
    val ready = CyclicBarrier(workers)
    return Executors.newFixedThreadPool(workers).use { pool ->
        val tasks = List(workers) { worker ->
            pool.submit<Sample> {
                val id = Thread.currentThread().threadId()
                val nanos = LongArray(iterations)
                val offset = worker * 509
                ready.await()
                val blocked = threads.getThreadInfo(id).blockedTime
                val start = System.nanoTime()
                repeat(iterations) { i ->
                    val request = workload.request(i + offset)
                    val before = System.nanoTime()
                    check(filter.rejectIfLimited(request) == null)
                    nanos[i] = System.nanoTime() - before
                }
                val end = System.nanoTime()
                Sample(start, end, threads.getThreadInfo(id).blockedTime - blocked, nanos)
            }
        }
        tasks.map { it.get() }
    }
}

/** Measures the shared filter in isolation. See benchmarks/rate-limit.md for the comparison procedure. */
fun main() {
    threads.isThreadContentionMonitoringEnabled = true
    println("workload,workers,run,ops_per_sec,p99_ns,p999_ns,blocked_ns_per_call")
    for (workers in listOf(1, 8)) {
        for (workload in Workload.entries) {
            run(workload, workers, 200_000)
            repeat(3) { round ->
                val iterations = 1_000_000
                val calls = iterations.toLong() * workers
                val samples = run(workload, workers, iterations)
                val duration = samples.maxOf { it.end } - samples.minOf { it.start }
                val nanos = LongArray(samples.sumOf { it.nanos.size })
                samples.forEachIndexed { index, sample -> sample.nanos.copyInto(nanos, index * sample.nanos.size) }
                nanos.sort()
                val p99 = nanos[nanos.lastIndex - nanos.size / 100]
                val p999 = nanos[nanos.lastIndex - nanos.size / 1000]
                val blocked = samples.sumOf { it.blockedMillis } * 1_000_000 / calls
                println("$workload,$workers,${round + 1},${calls * 1_000_000_000 / duration},$p99,$p999,$blocked")
            }
        }
    }
}
