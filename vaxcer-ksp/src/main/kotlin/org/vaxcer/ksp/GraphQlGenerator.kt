package org.vaxcer.ksp

import com.google.devtools.ksp.getAllSuperTypes
import com.google.devtools.ksp.processing.CodeGenerator
import com.google.devtools.ksp.processing.Dependencies
import com.google.devtools.ksp.processing.Resolver
import com.google.devtools.ksp.symbol.ClassKind
import com.google.devtools.ksp.symbol.KSClassDeclaration
import com.google.devtools.ksp.symbol.KSFile
import com.google.devtools.ksp.symbol.KSFunctionDeclaration
import com.google.devtools.ksp.symbol.Modifier
import com.google.devtools.ksp.symbol.Nullability
import com.google.devtools.ksp.symbol.Variance

internal class GraphQlGenerator(
    private val codeGenerator: CodeGenerator,
    private val errors: Errors,
    private val options: Map<String, String>,
) {
    internal data class Binding(val owner: String, val operation: String, val field: String, val call: String)

    fun validate(resolver: Resolver): List<Binding> {
        val functions = OPERATIONS.keys.asSequence()
            .flatMap { resolver.getSymbolsWithAnnotation(it).filterIsInstance<KSFunctionDeclaration>() }
            .distinct()
        val bindings = mutableListOf<Binding>()
        val fields = HashSet<Pair<String, String>>()
        for (function in functions) {
            try {
                val binding = resolver.binding(function)
                if (!fields.add(binding.operation to binding.field)) {
                    throw Fallback("duplicate GraphQL ${binding.operation.lowercase()} field '${binding.field}'")
                }
                bindings += binding
            } catch (e: Fallback) {
                errors.report("GraphQL resolver '${function.simpleName.asString()}': ${e.message}", function)
            }
        }
        return bindings.sortedWith(compareBy(Binding::operation, Binding::field))
    }

    private fun Resolver.binding(function: KSFunctionDeclaration): Binding {
        val annotations = OPERATIONS.mapNotNull { (name, operation) -> function.annotation(name)?.let { it to operation } }
        if (annotations.size != 1) throw Fallback("use exactly one GraphQL operation annotation")
        val (annotation, operation) = annotations.single()
        val owner = function.parentDeclaration as? KSClassDeclaration
        if (owner == null || owner.classKind !in setOf(ClassKind.CLASS, ClassKind.OBJECT) ||
            Modifier.ABSTRACT in owner.modifiers || Modifier.SEALED in owner.modifiers ||
            Modifier.INNER in owner.modifiers || owner.typeParameters.isNotEmpty() || owner.qualifiedName == null
        ) {
            throw Fallback("declare the resolver on a concrete Vaxel class or object without type parameters")
        }
        checkAccessible(function)
        if (Modifier.SUSPEND !in function.modifiers) throw Fallback("declare the resolver with suspend")
        if (function.extensionReceiver != null || function.typeParameters.isNotEmpty()) {
            throw Fallback("declare a member function without an extension receiver or type parameters")
        }
        val method = function.simpleName.asString()
        val field = (annotation.argument("name") as? String).orEmpty().ifEmpty { method }
        if (!FIELD.matches(field) || field.startsWith("__")) throw Fallback("invalid GraphQL field name '$field'")
        val parameter = function.parameters.singleOrNull()
        val parameterType = parameter?.type?.resolve()
        if (function.parameters.isNotEmpty() &&
            (parameter == null || parameter.isVararg || parameterType?.nullability != Nullability.NOT_NULL ||
                actual(parameterType).qualifiedName?.asString() != "$GRAPHQL.GraphQlContext")
        ) {
            throw Fallback("use no parameters or one non-null GraphQlContext parameter")
        }
        val returns = function.returnType?.resolve() ?: throw Fallback("cannot determine the return type")
        val declaration = actual(returns) as? KSClassDeclaration ?: throw Fallback("cannot determine the return type")
        val name = declaration.qualifiedName?.asString()
        if (operation == "SUBSCRIPTION") {
            // Flow is covariant. Checking Flow<Any> also resolves inherited and substituted event types.
            val event = getTypeArgument(createKSTypeReferenceFromKSType(builtIns.anyType), Variance.INVARIANT)
            val flow = getClassDeclarationByName(getKSNameFromString(FLOW))?.asType(listOf(event))
            if (returns.nullability != Nullability.NOT_NULL || name == "kotlin.Nothing" || flow?.isAssignableFrom(returns) != true) {
                throw Fallback("return a non-null Flow with a non-null event type")
            }
        } else if (name in setOf(FLOW, "kotlin.Unit", "kotlin.Nothing") ||
            declaration.getAllSuperTypes().any { actual(it).qualifiedName?.asString() == FLOW }
        ) {
            throw Fallback("return a GraphQL field value")
        }
        val arguments = if (parameter == null) "" else "${escape(parameter.name!!.asString())} = context"
        val type = reference(owner)
        return Binding(type, operation, field, "(target as $type).${escape(method)}($arguments)")
    }

    fun generate(bindings: List<Binding>, files: List<KSFile>) {
        if (bindings.isEmpty()) return
        val className = "VaxcerGraphQl_" + (options["vaxcer.module"]
            ?: Integer.toHexString(bindings.hashCode())).filter { it.isLetterOrDigit() || it == '_' }
        val dependencies = Dependencies(aggregating = true, *files.toTypedArray())
        codeGenerator.createNewFile(dependencies, GENERATED_PACKAGE, className).bufferedWriter().use { out ->
            out.appendLine("// Generated by vaxcer-ksp. Do not edit.")
            out.appendLine("package $GENERATED_PACKAGE")
            out.appendLine()
            out.appendLine("import $GRAPHQL.GraphQlOperation")
            out.appendLine("import $GRAPHQL.GraphQlResolverBinding")
            out.appendLine("import $GRAPHQL.GraphQlResolverRegistry")
            out.appendLine()
            out.appendLine("public class $className : GraphQlResolverRegistry {")
            out.appendLine("    override val resolvers: List<GraphQlResolverBinding> = listOf(")
            for (binding in bindings) {
                val context = if (binding.call.endsWith("()")) "_" else "context"
                out.appendLine("        GraphQlResolverBinding(${binding.owner}::class, GraphQlOperation.${binding.operation}, ${str(binding.field)}) { target, $context ->")
                out.appendLine("            ${binding.call}")
                out.appendLine("        },")
            }
            out.appendLine("    )")
            out.appendLine("}")
        }
        codeGenerator.createNewFileByPath(dependencies, "META-INF/services/$GRAPHQL.GraphQlResolverRegistry", "").bufferedWriter().use {
            it.appendLine("$GENERATED_PACKAGE.$className")
        }
    }

    private companion object {
        const val GRAPHQL = "org.vaxcer.graphql"
        const val FLOW = "kotlinx.coroutines.flow.Flow"
        val OPERATIONS = mapOf("$GRAPHQL.GraphQlQuery" to "QUERY", "$GRAPHQL.GraphQlMutation" to "MUTATION", "$GRAPHQL.GraphQlSubscription" to "SUBSCRIPTION")
        val FIELD = Regex("[_A-Za-z][_0-9A-Za-z]*")
    }
}
