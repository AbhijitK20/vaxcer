package org.vaxcer.devtools

import org.vaxcer.ApplicationObserver
import org.vaxcer.core.VaxcerModule
import org.vaxcer.core.container.VaxelContainer
import org.vaxcer.core.container.VaxelDefinition
import org.vaxcer.web.http.HttpMethod
import org.vaxcer.web.routing.Route
import org.vaxcer.web.routing.RouteMatch

/** Register a Vaxel of this type to contribute a local check to the doctor command. */
public interface DiagnosticCheck {
    public val name: String
    public suspend fun check(): DiagnosticStatus
}

public enum class DiagnosticStatus { PASS, WARN, FAIL }

public class DevToolsModule : VaxcerModule {
    override val name: String = "devtools"

    override fun configure(container: VaxelContainer) {
        if (container.environment.property<Boolean>("vaxcer.devtools.enabled") != true) return
        val startup = Startup()
        container.observer = startup
        container.register(VaxelDefinition("devToolsCommands", DevToolsCommands::class, source = "vaxcer-shell") {
            DevToolsCommands(container, startup)
        })
    }
}

/** Populated during single-threaded startup. The shell only reads these records. */
internal class Startup : ApplicationObserver {
    val dependencies = linkedMapOf<String, MutableSet<String>>()
    val definitions = mutableMapOf<VaxelDefinition, Boolean>()
    var modules: List<String>? = null
    var builderKeys: Set<String> = emptySet()
    var routes: List<Route>? = null
    var match: ((HttpMethod, String) -> RouteMatch)? = null
    var handlerReport: String? = null

    override fun configured(modules: List<String>, builderKeys: Set<String>) {
        this.modules = modules
        this.builderKeys = builderKeys
    }

    override fun definition(definition: VaxelDefinition, generated: Boolean) {
        definitions[definition] = generated
    }

    override fun dependency(owner: String, dependency: String) {
        dependencies.getOrPut(owner) { linkedSetOf() }.add(dependency)
    }

    override fun routesRegistered(
        routes: List<Route>,
        match: (HttpMethod, String) -> RouteMatch,
        handlerCount: Int,
        generatedHandlerCount: Int,
    ) {
        this.routes = routes
        this.match = match
        this.handlerReport = "generated=$generatedHandlerCount reflection=${handlerCount - generatedHandlerCount}"
    }

    fun tree(name: String): String = buildString {
        val seen = mutableSetOf<String>()
        fun visit(key: String, indent: String) {
            append(indent).append(key)
            if (!seen.add(key)) {
                appendLine(" (already shown)")
                return
            }
            appendLine()
            dependencies[key]?.forEach { visit(it, "$indent  ") }
        }
        visit(name, "")
    }.trimEnd()
}
