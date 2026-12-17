package org.vaxcer.security

import com.nimbusds.jose.JOSEObjectType
import com.nimbusds.jose.JWSAlgorithm
import com.nimbusds.jose.KeySourceException
import com.nimbusds.jose.jwk.source.JWKSource
import com.nimbusds.jose.jwk.source.JWKSourceBuilder
import com.nimbusds.jose.jwk.source.RateLimitReachedException
import com.nimbusds.jose.proc.BadJOSEException
import com.nimbusds.jose.proc.DefaultJOSEObjectTypeVerifier
import com.nimbusds.jose.proc.JWSVerificationKeySelector
import com.nimbusds.jose.proc.SecurityContext
import com.nimbusds.jwt.JWTClaimsSet
import com.nimbusds.jwt.proc.DefaultJWTClaimsVerifier
import com.nimbusds.jwt.proc.DefaultJWTProcessor
import org.vaxcer.runtime.blocking
import org.vaxcer.web.error.ResponseStatusException
import org.vaxcer.web.http.HttpStatus
import java.net.URI
import java.text.ParseException

internal class JwtVerifier(
    properties: SecurityProperties,
    keys: JWKSource<SecurityContext> = remoteKeys(properties.jwksUri),
) {
    private val rolesClaim = properties.rolesClaim
    private val processor = DefaultJWTProcessor<SecurityContext>().apply {
        setJWSTypeVerifier(DefaultJOSEObjectTypeVerifier(JOSEObjectType("at+jwt"), JOSEObjectType("application/at+jwt")))
        setJWSKeySelector(JWSVerificationKeySelector(properties.algorithms.mapTo(HashSet(), JWSAlgorithm::parse), keys))
        setJWTClaimsSetVerifier(DefaultJWTClaimsVerifier(
            properties.audience,
            JWTClaimsSet.Builder().issuer(properties.issuer).build(),
            setOf("sub", "exp"),
        ))
    }

    suspend fun verify(token: String): SecurityPrincipal? = blocking {
        try {
            val claims = processor.process(token, null)
            val subject = claims.subject?.takeIf { it.isNotBlank() } ?: return@blocking null
            if (claims.expirationTime == null) return@blocking null
            val scopes = claims.getStringClaim("scope").orEmpty().split(' ').filter { it.isNotEmpty() }.toSet()
            val roles = claims.getStringListClaim(rolesClaim).orEmpty()
            if (roles.any { it.isNullOrBlank() }) return@blocking null
            SecurityPrincipal(subject, scopes, roles.toSet())
        } catch (_: ParseException) {
            null
        } catch (_: BadJOSEException) {
            null
        } catch (_: RateLimitReachedException) {
            null
        } catch (error: KeySourceException) {
            throw ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, cause = error)
        }
    }

    private companion object {
        fun remoteKeys(address: String): JWKSource<SecurityContext> {
            val uri = URI.create(address)
            require(uri.scheme.equals("https", ignoreCase = true) && uri.host != null && uri.userInfo == null && uri.fragment == null) {
                "vaxcer.security.jwks-uri must be an HTTPS URL that serves public keys"
            }
            // Refresh keys on cache expiry or when a new key is needed. This avoids a background refresh thread.
            return JWKSourceBuilder.create<SecurityContext>(uri.toURL()).refreshAheadCache(false).build()
        }
    }
}
