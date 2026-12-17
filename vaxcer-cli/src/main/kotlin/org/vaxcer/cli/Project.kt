package org.vaxcer.cli

internal enum class Feature(val id: String, val description: String) {
    POSTGRES("postgres", "PostgreSQL with the R2DBC driver"),
    REDIS("redis", "Redis client"),
    SECURITY("security", "JWT authentication and route policies"),
    OPENAPI("openapi", "OpenAPI document and Swagger UI"),
    KSP("ksp", "Compile-time code generation"),
}

internal class Project private constructor(
    val name: String,
    val packageName: String,
    val features: Set<Feature>,
) {
    companion object {
        private val projectName = Regex("[A-Za-z][A-Za-z0-9_-]*")
        private val identifier = Regex("[A-Za-z_][A-Za-z0-9_]*")
        private val reservedPath = Regex("CON|PRN|AUX|NUL|COM[1-9]|LPT[1-9]", RegexOption.IGNORE_CASE)
        private val keywords = setOf(
            "as", "break", "class", "continue", "do", "else", "false", "for", "fun", "if", "in", "interface",
            "is", "null", "object", "package", "return", "super", "this", "throw", "true", "try", "typealias",
            "typeof", "val", "var", "when", "while",
        )

        fun parse(args: List<String>): Project {
            val name = requireNotNull(args.firstOrNull()) { "Missing project name" }
            require(projectName.matches(name) && !reservedPath.matches(name)) { "Invalid project name: $name" }
            val options = mutableMapOf<String, String>()
            for (index in 1 until args.size step 2) {
                val option = args[index]
                require(option == "--package" || option == "--features") { "Unknown option: $option" }
                require(option !in options) { "Duplicate option: $option" }
                val value = args.getOrNull(index + 1)
                require(!value.isNullOrBlank() && !value.startsWith("--")) { "Missing value for $option" }
                options[option] = value
            }
            val pkg = options["--package"] ?: "com.example"
            val parts = pkg.split('.')
            require(parts.first() !in setOf("java", "kotlin") && parts.all {
                identifier.matches(it) && it.any { c -> c != '_' } && it !in keywords && !reservedPath.matches(it)
            }) { "Invalid Kotlin package: $pkg" }
            val features = options["--features"]?.split(',').orEmpty().map { id ->
                requireNotNull(Feature.entries.find { it.id == id }) { "Unknown feature: $id. Run 'vaxcer features'." }
            }
            return Project(name, pkg, features.toSet())
        }
    }
}
