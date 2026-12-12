package io.vaxcer.ksp

import com.google.devtools.ksp.symbol.ClassKind
import com.google.devtools.ksp.symbol.KSAnnotation
import com.google.devtools.ksp.symbol.KSClassDeclaration
import com.google.devtools.ksp.symbol.KSFunctionDeclaration
import com.google.devtools.ksp.symbol.KSName
import com.google.devtools.ksp.symbol.KSType
import io.vaxcer.web.routing.MappingPaths
import io.vaxcer.web.routing.decodePathSegment

private const val WEB = "io.vaxcer.web.annotation."
private const val REQUEST_MAPPING = "${WEB}RequestMapping"
private val shortcuts = mapOf(
    "${WEB}GetMapping" to "GET",
    "${WEB}PostMapping" to "POST",
    "${WEB}PutMapping" to "PUT",
    "${WEB}PatchMapping" to "PATCH",
    "${WEB}DeleteMapping" to "DELETE",
)
internal val MAPPING_ANNOTATIONS: Set<String> = shortcuts.keys + REQUEST_MAPPING

/** A package scan selects all unconditional controllers in a package together. */
internal class RouteValidator(private val report: (String, KSFunctionDeclaration) -> Unit) {
    private class Handler(val name: String, val function: KSFunctionDeclaration)
    private val registered = mutableMapOf<RouteKey, Handler>()

    fun controller(type: KSClassDeclaration, conditional: Boolean) {
        val packageName = type.packageName.asString()
        val prefix = type.prefix()
        for (function in type.getAllFunctions()) {
            if (function.extensionReceiver != null) continue
            val mapping = mapping(function, client = false) ?: continue
            val path = MappingPaths.controllerPath(prefix, mapping.path)
            val name = "${type.qualifiedName?.asString()}.${function.simpleName.asString()}"
            val keys = try {
                controllerRoutes(packageName, path, mapping.methods, function.bindings(client = false))
            } catch (e: IllegalArgumentException) {
                report("$name: ${e.message}", function)
                continue
            }
            if (conditional) continue
            for (key in keys) {
                val other = registered.putIfAbsent(key, Handler(name, function)) ?: continue
                val message = "Duplicate route ${key.method} $path: ${other.name} and $name"
                report(message, other.function)
                report(message, function)
            }
        }
    }

    fun client(type: KSClassDeclaration) {
        val prefix = type.prefix()
        for (function in type.getAllFunctions()) {
            // Ignore Any methods and constructors. Inherited interface methods still need a mapping.
            if ((function.parentDeclaration as? KSClassDeclaration)?.classKind != ClassKind.INTERFACE) continue
            val mapping = mapping(function, client = true) ?: continue
            val path = MappingPaths.clientPath(prefix, mapping.path)
            val bodies = function.parameters.count { it.annotation("${WEB}RequestBody") != null }
            val problem = clientRouteError(path, mapping.methods, function.bindings(client = true), bodies)
            if (problem != null) report("${type.qualifiedName?.asString()}.${function.simpleName.asString()}: $problem", function)
        }
    }

    private fun KSClassDeclaration.prefix(): String = annotation(REQUEST_MAPPING)?.argument("path") as? String ?: ""

    private fun KSFunctionDeclaration.bindings(client: Boolean): Set<String> = parameters.mapNotNull { parameter ->
        val path = parameter.annotation("${WEB}PathVariable") ?: return@mapNotNull null
        val name = path.argument("name") as? String ?: ""
        if (name.isEmpty() || (!client && name.isBlank())) parameter.name?.asString() else name
    }.toSet()

    private class Mapping(val path: String, val methods: List<String>)

    private fun mapping(function: KSFunctionDeclaration, client: Boolean): Mapping? {
        val mappings = function.annotations.filter { it.declarationOrNull()?.qualifiedName?.asString() in MAPPING_ANNOTATIONS }.toList()
        val annotation = mappings.singleOrNull()
        if (annotation == null) {
            val where = function.qualifiedName?.asString() ?: function.simpleName.asString()
            if (mappings.isNotEmpty()) report("$where: only one mapping annotation is allowed", function)
            else if (client) report("$where: missing a mapping annotation on @HttpClient method", function)
            return null
        }
        val path = annotation.argument("path") as? String ?: ""
        val shortcut = shortcuts[annotation.declarationOrNull()?.qualifiedName?.asString()]
        val methods = if (shortcut != null) listOf(shortcut) else annotation.httpMethods() ?: return null
        return Mapping(path, methods)
    }

    private fun KSAnnotation.httpMethods(): List<String>? {
        val names = (argument("method") as? List<*>).orEmpty().map { (it as? String)?.uppercase() ?: return null }
        val enums = (argument("methods") as? List<*>).orEmpty().map {
            when (it) {
                is KSType -> it.declaration.simpleName.asString()
                is KSClassDeclaration -> it.simpleName.asString()
                is KSName -> it.getShortName()
                else -> return null
            }
        }
        return names + enums
    }
}

/** A null segment is a variable. A literal, including an encoded slash, occupies one segment. */
internal data class RouteKey(val packageName: String, val method: String, val segments: List<String?>)

internal fun controllerRoutes(packageName: String, path: String, methods: List<String>, bound: Set<String>): List<RouteKey> {
    require(methods.isNotEmpty()) { "Specify an HTTP method in @RequestMapping for '$path'" }
    require(methods.distinct().size == methods.size) { "@RequestMapping contains a duplicate HTTP method for '$path'" }
    val declared = linkedSetOf<String>()
    val segments = path.split('/').filter { it.isNotEmpty() }.map { segment ->
        val variable = MappingPaths.controllerVariable(segment, path)
        if (variable == null) {
            decodePathSegment(segment) { IllegalArgumentException("$it in '$path'") }
        } else {
            require(declared.add(variable)) { "Duplicate path variable '$variable' in '$path'" }
            null
        }
    }
    for (name in bound) {
        require(name in declared) { "Path variable '$name' is not declared in '$path'. Available path variables: $declared" }
    }
    return methods.map { RouteKey(packageName, it, segments) }
}

internal fun clientRouteError(path: String, methods: List<String>, bound: Set<String>, bodies: Int): String? {
    if (methods.size != 1) return "Specify exactly one HTTP method for '$path' in @RequestMapping"
    if (bodies > 1) return "Only one @RequestBody parameter is allowed for '$path'"
    val declared = MappingPaths.clientVariables(path)
    if (declared != bound) return "Variables $declared in path '$path' do not match @PathVariable parameters $bound"
    return null
}
