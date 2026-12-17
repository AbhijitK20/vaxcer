package org.vaxcer.ksp

import com.google.devtools.ksp.getAllSuperTypes
import com.google.devtools.ksp.getConstructors
import com.google.devtools.ksp.processing.Resolver
import com.google.devtools.ksp.symbol.ClassKind
import com.google.devtools.ksp.symbol.KSAnnotated
import com.google.devtools.ksp.symbol.KSClassDeclaration
import com.google.devtools.ksp.symbol.KSValueParameter
import com.google.devtools.ksp.symbol.Nullability

internal const val MODULE_INDEX = "org.vaxcer.core.container.GeneratedVaxelModule"

internal fun registryClassName(module: String): String =
    "VaxcerVaxels_" + module.filter { it.isLetterOrDigit() || it == '_' }

/** Only the application can say which dependencies must supply a registry and which packages are closed to runtime registration. */
internal class DependencyValidator(options: Map<String, String>, private val errors: Errors) {
    private val required = options.names("vaxcer.requiredModules")
    private val packages = options.names("vaxcer.closedPackages")

    fun check(resolver: Resolver, components: List<KSClassDeclaration>, clients: List<KSClassDeclaration>) {
        if (required.isEmpty() && packages.isEmpty()) return
        fun find(name: String) = resolver.getClassDeclarationByName(resolver.getKSNameFromString(name))
        val indexes = required.mapNotNull { id ->
            find("$GENERATED_PACKAGE.${registryClassName(id)}")?.annotation(MODULE_INDEX)
        }
        for (id in missingModules(required, indexes.mapNotNull { it.argument("id") as? String })) {
            errors.report("Missing component module '$id'. Add it to the application compile classpath. " +
                "Apply com.google.devtools.ksp and vaxcer-ksp to '$id' and set ksp { arg(\"vaxcer.module\", ${str(id)}) }.")
        }
        if (packages.isEmpty() || errors.count > 0) return

        val declarations = (components + clients).toMutableList()
        for (index in indexes) {
            val names = index.argument("declarations") as? List<*> ?: return
            for (name in names) {
                // An incomplete classpath cannot prove that a candidate is missing.
                declarations += find(name as String) ?: return
            }
        }
        val candidates = declarations.flatMap(::candidates)
        checkDependencies(candidates) { dependency, message ->
            errors.report(message, dependency.source)
        }
    }

    private fun checked(type: KSClassDeclaration): Boolean {
        val name = type.packageName.asString()
        return packages.any { name == it || name.startsWith("$it.") }
    }

    private fun candidates(type: KSClassDeclaration): List<Candidate> = buildList {
        val conditional = !checked(type) || type.conditional() || type.classKind == ClassKind.INTERFACE
        val parameters = if (!conditional && type.classKind == ClassKind.CLASS && type.annotation(CONFIGURATION_PROPERTIES) == null) {
            val constructor = type.primaryConstructor ?: type.getConstructors().singleOrNull()
            constructor?.parameters.orEmpty().mapNotNull(::requiredParameter)
        } else emptyList()
        val clientName = type.annotation(HTTP_CLIENT)?.argument("name") as? String
        val name = clientName?.takeIf { it.isNotEmpty() } ?: componentName(type)
            ?: type.simpleName.asString().replaceFirstChar { it.lowercase() }
        add(Candidate(type.qualifiedName!!.asString(), name, type.provides(), parameters, conditional, type.annotation(PRIMARY) != null))

        // A factory can supply a constructor argument. Its implementation stays opaque.
        if (type.annotation(CONFIGURATION) == null) return@buildList
        for (method in type.getAllFunctions()) {
            val annotation = method.annotation(VAXEL) ?: continue
            val result = method.returnType?.resolve()?.let(::actual) as? KSClassDeclaration ?: continue
            val factory = (annotation.argument("name") as? String).orEmpty().ifBlank { method.simpleName.asString() }
            add(Candidate(result.qualifiedName!!.asString(), factory, result.provides(), conditional = conditional || method.conditional(),
                primary = method.annotation(PRIMARY) != null))
        }
    }

    private fun requiredParameter(parameter: KSValueParameter): RequiredParameter? {
        if (parameter.hasDefault || parameter.isVararg || parameter.annotation(VALUE) != null) return null
        val type = parameter.type.resolve()
        if (type.isError || type.nullability != Nullability.NOT_NULL) return null
        // A type alias can hide both nullability and fixed type arguments.
        val expanded = type.configurationType()
        if (expanded.nullable || expanded.arguments.isNotEmpty()) return null
        val declaration = expanded.declaration ?: return null
        if (!checked(declaration)) return null
        val qualifier = parameter.annotation(QUALIFIER)?.argument("value") as? String
        return RequiredParameter(parameter.name?.asString() ?: return null, declaration.qualifiedName!!.asString(), qualifier, parameter)
    }

    private fun KSClassDeclaration.provides(): Set<String> = buildSet {
        add(qualifiedName!!.asString())
        for (parent in getAllSuperTypes()) actual(parent).qualifiedName?.asString()?.let(::add)
    }

    private fun KSAnnotated.conditional(): Boolean =
        annotation(PROFILE) != null || annotation(CONDITIONAL_ON_PROPERTY) != null

    private fun Map<String, String>.names(key: String): Set<String> =
        this[key].orEmpty().split(',').map { it.trim() }.filter { it.isNotEmpty() }.toSet()
}

internal fun missingModules(required: Set<String>, indexed: List<String>): Set<String> = required - indexed.toSet()

internal class RequiredParameter(
    val name: String,
    val type: String,
    val qualifier: String? = null,
    val source: KSValueParameter? = null,
)

internal class Candidate(
    val type: String,
    val name: String,
    val provides: Set<String> = setOf(type),
    val parameters: List<RequiredParameter> = emptyList(),
    val conditional: Boolean = false,
    val primary: Boolean = false,
)

private fun List<Candidate>.definiteTarget(preferredName: String): Candidate? {
    val target = singleOrNull() ?: singleOrNull { it.primary }
        ?: singleOrNull { it.name == preferredName } ?: return null
    if (target.conditional) return null
    if (target.primary || none { it.primary }) return target

    // A single active primary would override the name. Two unconditional primaries rule that out.
    return target.takeIf { count { it.primary && !it.conditional } >= 2 }
}

/** Follow only required constructor edges with one definite target. Resolve names in VaxelContainer order. */
internal fun checkDependencies(candidates: List<Candidate>, report: (RequiredParameter, String) -> Unit) {
    val providers = mutableMapOf<String, MutableList<Candidate>>()
    for (candidate in candidates) {
        for (type in candidate.provides) providers.getOrPut(type) { mutableListOf() } += candidate
    }
    val visited = mutableSetOf<Candidate>()
    val path = linkedSetOf<Candidate>()
    fun visit(owner: Candidate) {
        if (owner.conditional || !visited.add(owner)) return
        path += owner
        for (parameter in owner.parameters) {
            val matches = providers[parameter.type].orEmpty().filter { parameter.qualifier == null || it.name == parameter.qualifier }
            if (matches.isEmpty()) {
                val qualifier = parameter.qualifier?.let { " named '$it'" }.orEmpty()
                val chain = path.joinToString(" -> ") { it.type }
                report(parameter, "Missing Vaxel$qualifier for ${owner.type} constructor parameter '${parameter.name}': $chain -> ${parameter.type}")
                continue
            }
            val next = matches.definiteTarget(parameter.name) ?: continue
            if (next in path) {
                val cycle = path.dropWhile { it != next }.joinToString(" -> ") { it.type }
                report(parameter, "Circular dependency at ${owner.type} constructor parameter '${parameter.name}': $cycle -> ${next.type}")
            } else visit(next)
        }
        path.remove(owner)
    }
    candidates.forEach(::visit)
}
