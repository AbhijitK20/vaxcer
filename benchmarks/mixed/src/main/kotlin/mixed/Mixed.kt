package mixed

import org.vaxcer.runVaxcer
import org.vaxcer.web.annotation.Blocking
import org.vaxcer.web.annotation.Controller
import org.vaxcer.web.annotation.GetMapping
import java.nio.file.Files
import java.nio.file.Path

class App

@Controller
class Controller {
    @GetMapping("/fast")
    fun fast(): String = "fast"

    @GetMapping("/direct")
    fun direct(): String = synchronousCall()

    @Blocking
    @GetMapping("/offloaded")
    fun offloaded(): String = synchronousCall()

    private fun synchronousCall(): String {
        // Simulate the wait inside a synchronous SDK call.
        Thread.sleep(50)
        return "slow"
    }
}

fun main(args: Array<String>) {
    val app = runVaxcer<App> {
        host = "127.0.0.1"
        port = 0
        ioThreads = 2
    }
    Files.writeString(Path.of(args.single()), app.port.toString())
    app.awaitTermination()
}
