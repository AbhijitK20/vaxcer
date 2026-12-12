package io.vaxcer.samples.nativecheck

import io.vaxcer.core.Service
import io.vaxcer.openapi.ApiOperation
import io.vaxcer.openapi.ApiResponse
import io.vaxcer.openapi.Schema
import io.vaxcer.runVaxcer
import io.vaxcer.web.annotation.Controller
import io.vaxcer.web.annotation.FormField
import io.vaxcer.web.annotation.GetMapping
import io.vaxcer.web.annotation.PostMapping
import io.vaxcer.web.annotation.RequestMapping
import io.vaxcer.web.annotation.RequestParam
import io.vaxcer.web.http.FilePart
import io.vaxcer.web.routing.RouteContributor
import io.vaxcer.web.routing.RoutesBuilder
import io.vaxcer.web.websocket.WebSocketMessage
import kotlinx.coroutines.delay
import java.nio.file.Files
import java.security.MessageDigest

class NativeCheckApplication

fun main() {
    runVaxcer<NativeCheckApplication>().awaitTermination()
}

@Schema(description = "A product")
data class Product(
    @param:Schema(description = "Stock keeping unit", example = "SKU-1") val sku: String,
    @param:Schema(example = "3") val stock: Int,
)

data class Problem(val message: String)

/** Endpoints that exercise reflection, resources, and server features in a native image. */
@Controller
@RequestMapping("/verify")
class VerifyController {
    @GetMapping("/products")
    @ApiOperation(summary = "List products", tags = ["catalog"])
    @ApiResponse(status = 409, description = "Conflict", type = Problem::class)
    @ApiResponse(status = 503, description = "Unavailable")
    fun products(@RequestParam @Schema(description = "Page size", example = "20") limit: Int): List<Product> =
        List(limit) { Product("SKU-$it", it) }

    @PostMapping("/upload")
    suspend fun upload(@FormField title: String, @FormField file: FilePart): String {
        val sha = MessageDigest.getInstance("SHA-256").digest(file.bytes()).joinToString("") { "%02x".format(it) }
        val kept = Files.createTempFile("kept-", ".bin")
        file.transferTo(kept)
        return "$title ${file.size} $sha ${Files.size(kept)}"
    }

    @GetMapping("/empty")
    fun empty(): Map<String, Any> = mapOf("items" to emptyList<Product>(), "meta" to emptyMap<String, String>(), "tags" to buildSet { add("a") })

    @GetMapping("/pair")
    fun pair(): Pair<String, Int> = "a" to 1

    @GetMapping("/triple")
    fun triple(): Triple<String, Int, Boolean> = Triple("a", 1, true)

    @GetMapping("/slow")
    suspend fun slow(): String {
        delay(3000)
        return "slow done"
    }
}

@Service
class VerifyRoutes : RouteContributor {
    override fun register(routes: RoutesBuilder) {
        routes.webSocket("/verify/echo") { session ->
            for (message in session.incoming) {
                if (message is WebSocketMessage.Text) session.send("echo:" + message.text)
            }
        }
    }
}
