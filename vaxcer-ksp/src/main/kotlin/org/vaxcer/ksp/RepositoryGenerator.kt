package org.vaxcer.ksp

import com.google.devtools.ksp.ApiFeatures
import com.google.devtools.ksp.getDeclaredFunctions
import com.google.devtools.ksp.processing.CodeGenerator
import com.google.devtools.ksp.processing.Dependencies
import com.google.devtools.ksp.processing.Resolver
import com.google.devtools.ksp.symbol.ClassKind
import com.google.devtools.ksp.symbol.KSAnnotated
import com.google.devtools.ksp.symbol.KSClassDeclaration
import com.google.devtools.ksp.symbol.KSFunctionDeclaration
import com.google.devtools.ksp.symbol.KSType
import com.google.devtools.ksp.symbol.KSTypeAlias
import com.google.devtools.ksp.symbol.KSTypeParameter
import com.google.devtools.ksp.symbol.Modifier
import com.google.devtools.ksp.validate

/** Implements `@Repository` interfaces whose methods declare `@Select`. */
internal class RepositoryGenerator(private val codeGenerator: CodeGenerator, private val errors: Errors) {
    /** Returns the methods to process again when their types become resolvable. */
    fun generate(selects: List<KSFunctionDeclaration>, resolver: Resolver, apiFeatures: ApiFeatures): List<KSAnnotated> {
        val deferred = mutableListOf<KSFunctionDeclaration>()
        for ((type, methods) in selects.groupBy { it.parentDeclaration as? KSClassDeclaration }) {
            if (type == null || type.classKind != ClassKind.INTERFACE || type.annotation(REPOSITORY) == null) {
                methods.forEach { errors.report("@Select requires a method on a @Repository interface", it) }
                continue
            }
            if (methods.any { !it.validate(apiFeatures = apiFeatures) }) {
                deferred += methods
                continue
            }
            try {
                sqlRepository(type, methods, resolver)
            } catch (e: Fallback) {
                errors.report("${type.qualifiedName?.asString()}: ${e.message}", type)
            }
        }
        return deferred
    }

    private fun sqlRepository(type: KSClassDeclaration, methods: List<KSFunctionDeclaration>, resolver: Resolver) {
        checkAccessible(type)
        if (type.parentDeclaration != null || type.packageName.asString().isEmpty() ||
            type.typeParameters.isNotEmpty() || type.superTypes.any { actual(it.resolve()).qualifiedName?.asString() != "kotlin.Any" } ||
            Modifier.SEALED in type.modifiers || type.getAllProperties().any()) {
            throw Fallback("SQL repositories require a top-level non-generic interface in a package, without supertypes or properties")
        }
        val missing = type.getDeclaredFunctions().firstOrNull { it.isAbstract && it.annotation(SELECT) == null }
        if (missing != null) throw Fallback("${missing.simpleName.asString()} requires @Select or a default implementation")

        val simple = type.simpleName.asString()
        val className = "VaxcerSql_$simple"
        val name = componentName(type) ?: simple.replaceFirstChar { it.lowercase() }
        val body = methods.mapIndexed { index, function -> sqlMethod(type, function, index, resolver) }
        val dependencies = Dependencies(false, requireNotNull(type.containingFile))
        codeGenerator.createNewFile(dependencies, type.packageName.asString(), className).bufferedWriter().use { out ->
            val packageRef = type.packageName.asString().split('.').joinToString(".", transform = ::escape)
            out.appendLine("package $packageRef")
            out.appendLine()
            out.appendLine("@org.vaxcer.core.Repository(${str(name)})")
            if (type.annotation(PRIMARY) != null) out.appendLine("@org.vaxcer.core.Primary")
            type.annotation(PROFILE)?.let {
                val profiles = it.argument("value") as List<*>
                out.appendLine("@org.vaxcer.core.Profile(${profiles.joinToString { p -> str(p as String) }})")
            }
            type.annotation(CONDITIONAL_ON_PROPERTY)?.let {
                val key = str(it.argument("name") as String)
                val value = str(it.argument("havingValue") as? String ?: "")
                out.appendLine("@org.vaxcer.core.ConditionalOnProperty($key, $value, ${it.argument("matchIfMissing") == true})")
            }
            out.appendLine("internal class ${escape(className)}(db: org.vaxcer.data.DatabaseClient) : ${reference(type)} {")
            body.forEach { out.appendLine(it) }
            out.appendLine("}")
        }
    }

    private fun sqlMethod(type: KSClassDeclaration, function: KSFunctionDeclaration, index: Int, resolver: Resolver): String {
        val name = function.simpleName.asString()
        val method = "${type.qualifiedName!!.asString()}.$name"
        if (!function.isAbstract || function.extensionReceiver != null ||
            function.typeParameters.isNotEmpty() || function.parameters.any { it.isVararg }) {
            throw Fallback("$name must be an abstract query without type parameters, an extension receiver or varargs")
        }
        val sql = function.annotation(SELECT)!!.argument("sql") as String
        if (sql.isBlank()) throw Fallback("$name has empty SQL")
        val returned = function.returnType?.resolve()?.let { resolver.sqlType(it) } ?: throw Fallback("$name requires a return type")
        val returnName = actual(returned).qualifiedName?.asString()
        val streaming = returnName == "kotlinx.coroutines.flow.Flow"
        val many = streaming || returnName == "kotlin.collections.List"
        val suspending = Modifier.SUSPEND in function.modifiers
        if (!suspending && !streaming) throw Fallback("$name must be suspend unless it returns Flow<T>")
        val element = if (many) returned.arguments.singleOrNull()?.type?.resolve() else returned.makeNotNullable()
        val kind = element?.let(::actual) as? KSClassDeclaration
        if (element == null || element.isError || element.isMarkedNullable || element.arguments.isNotEmpty() ||
            (many && returned.isMarkedNullable) || kind == null || kind.classKind !in setOf(ClassKind.CLASS, ClassKind.ENUM_CLASS) ||
            kind.qualifiedName?.asString() in setOf("kotlin.Unit", "kotlin.Nothing", "kotlin.Any")) {
            throw Fallback("$name must return a mapped row T, T?, List<T> or Flow<T>")
        }

        val names = function.parameters.map { it.name!!.asString() }
        val bindingErrors = sqlBindingErrors(sql, names.toSet())
        if (bindingErrors.isNotEmpty()) errors.report("$method: ${bindingErrors.joinToString(". ")}", function)
        val types = function.parameters.map { resolver.sqlType(it.type.resolve()) }
        val arguments = names.zip(types).joinToString { (parameter, type) -> "${escape(parameter)}: ${renderType(type)}" }
        val constructor = (listOf(str(sql), str(method)) + names.map(::str)).joinToString()
        val result = when {
            streaming -> "flow()"
            many -> "list()"
            returned.isMarkedNullable -> "oneOrNull()"
            else -> "one()"
        }
        val suspendModifier = if (suspending) "suspend " else ""
        return buildString {
            appendLine("    private val __statement$index = org.vaxcer.data.RepositoryQuery(db, $constructor)")
            appendLine("    override ${suspendModifier}fun ${escape(name)}($arguments): ${renderType(returned)} =")
            appendLine("        this.__statement$index.newQuery()")
            for ((paramName, paramType) in names.zip(types)) {
                if (paramType.isMarkedNullable) {
                    appendLine("            .bindNullable<${renderType(paramType.makeNotNullable())}>(${str(paramName)}, ${escape(paramName)})")
                } else {
                    appendLine("            .bind(${str(paramName)}, ${escape(paramName)})")
                }
            }
            appendLine("            .mapTo<${renderType(element)}>().$result")
        }
    }

    /** Expand SQL aliases before selecting the cardinality, binding nullable arguments and writing override signatures. */
    private fun Resolver.sqlType(type: KSType, arguments: Map<KSTypeParameter, KSType> = emptyMap()): KSType {
        val expanded = when (val declaration = type.declaration) {
            is KSTypeParameter -> arguments[declaration] ?: throw Fallback("Unresolved SQL type parameter ${declaration.name.asString()}")
            is KSTypeAlias -> {
                val actuals = type.arguments.map {
                    sqlType(it.type?.resolve() ?: throw Fallback("SQL type alias arguments must be concrete"), arguments)
                }
                sqlType(declaration.type.resolve(), arguments + declaration.typeParameters.zip(actuals))
            }
            else -> if (type.arguments.isEmpty()) type else type.replace(type.arguments.map { argument ->
                val nested = argument.type ?: return@map argument
                getTypeArgument(createKSTypeReferenceFromKSType(sqlType(nested.resolve(), arguments)), argument.variance)
            })
        }
        return if (type.isMarkedNullable) expanded.makeNullable() else expanded
    }
}
