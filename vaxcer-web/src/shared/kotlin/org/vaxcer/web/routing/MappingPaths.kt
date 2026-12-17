package org.vaxcer.web.routing

/** Path rules shared by the runtime and KSP. Client templates can use variables inside a segment. */
internal object MappingPaths {
    private val variableName = Regex("[A-Za-z_][A-Za-z0-9_]*")
    private val clientVariable = Regex("\\{([^}]+)}")

    fun controllerPath(prefix: String, path: String): String =
        "/" + listOf(prefix, path).flatMap { it.split('/') }.filter { it.isNotEmpty() }.joinToString("/")

    fun clientPath(prefix: String, path: String): String =
        "/" + listOf(prefix, path).map { it.trim('/') }.filter { it.isNotEmpty() }.joinToString("/")

    fun clientVariables(path: String): Set<String> =
        clientVariable.findAll(path).map { it.groupValues[1] }.toSet()

    fun controllerVariable(segment: String, pattern: String): String? {
        if (segment.startsWith("{") && segment.endsWith("}")) {
            val name = segment.substring(1, segment.length - 1)
            require(variableName.matches(name)) { "Invalid path variable '$name' in '$pattern'" }
            return name
        }
        require('{' !in segment && '}' !in segment) {
            "Segment '$segment' in '$pattern' cannot combine a path variable with literal text"
        }
        return null
    }
}
