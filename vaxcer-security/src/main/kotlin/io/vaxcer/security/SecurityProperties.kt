package io.vaxcer.security

import io.vaxcer.web.http.HttpMethod
import io.vaxcer.web.routing.PathPattern

/** JWT verification settings for an external issuer and access policies for registered routes. */
@OptIn(ExperimentalVersionOverloading::class)
public data class SecurityProperties(
    val issuer: String,
    val audience: String,
    val jwksUri: String,
    val rolesClaim: String = "roles",
    val routes: List<SecurityRule> = emptyList(),
    /** JWS algorithms that a token can use. The JWKS must contain a key of the matching type. */
    @IntroducedAt("1.5.0") val algorithms: List<String> = listOf("RS256"),
) {
    init {
        require(issuer.isNotBlank() && audience.isNotBlank() && rolesClaim.isNotBlank()) {
            "issuer, audience, and roles-claim must be nonblank under vaxcer.security"
        }
        require(algorithms.isNotEmpty() && algorithms.all { it in SUPPORTED_ALGORITHMS }) {
            "vaxcer.security.algorithms must list one or more of ${SUPPORTED_ALGORITHMS.joinToString()}: $algorithms"
        }
    }

    private companion object {
        // Asymmetric algorithms that the JDK verifies without extra providers. A JWKS cannot carry an HMAC secret safely.
        val SUPPORTED_ALGORITHMS = setOf("RS256", "RS384", "RS512", "PS256", "PS384", "PS512", "ES256", "ES384", "ES512")
    }
}

/**
 * Sets the access policy of a controller function, or of every function in a controller class.
 * A function annotation replaces the class annotation. A rule in `vaxcer.security.routes` for the same method and path takes precedence.
 * Application startup fails if the annotation breaks the rules of [SecurityRule].
 */
@Target(AnnotationTarget.CLASS, AnnotationTarget.FUNCTION)
@Retention(AnnotationRetention.RUNTIME)
@MustBeDocumented
public annotation class AccessPolicy(
    val access: AccessMode,
    val scopes: Array<String> = [],
    val roles: Array<String> = [],
)

public enum class AccessMode { PUBLIC, AUTHENTICATED, REQUIRE }

public data class SecurityRule(
    val method: HttpMethod,
    val path: String,
    val access: AccessMode,
    val scopes: Set<String> = emptySet(),
    val roles: Set<String> = emptySet(),
) {
    init {
        PathPattern.parse(path)
        require((access == AccessMode.REQUIRE) == (scopes.isNotEmpty() || roles.isNotEmpty())) {
            "REQUIRE rules must specify at least one scope or role. Other access modes must leave both empty: $method $path"
        }
        require(scopes.none { it.isBlank() || it.any(Char::isWhitespace) } && roles.none { it.isBlank() }) {
            "Scopes and roles must be nonblank and scopes cannot contain whitespace: $method $path"
        }
    }
}
