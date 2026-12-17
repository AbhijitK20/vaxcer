package org.vaxcer.security

import com.nimbusds.jose.JOSEObjectType
import com.nimbusds.jose.JWSAlgorithm
import com.nimbusds.jose.JWSHeader
import com.nimbusds.jose.JWSSigner
import com.nimbusds.jose.crypto.ECDSASigner
import com.nimbusds.jose.crypto.RSASSASigner
import com.nimbusds.jose.jwk.Curve
import com.nimbusds.jose.jwk.JWKSet
import com.nimbusds.jose.jwk.gen.ECKeyGenerator
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator
import com.nimbusds.jose.jwk.source.ImmutableJWKSet
import com.nimbusds.jose.proc.SecurityContext
import com.nimbusds.jwt.JWTClaimsSet
import com.nimbusds.jwt.SignedJWT
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import java.time.Instant
import java.util.Date
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class JwtVerifierTest {
    private val settings = SecurityProperties("https://issuer.example", "orders", "https://issuer.example/keys")

    @Test
    fun `when an access token verifies then its subject scopes and roles form the principal`() = runBlocking {
        val verifier = JwtVerifier(settings, ImmutableJWKSet(JWKSet(key.toPublicJWK())))
        assertEquals(SecurityPrincipal("user", setOf("read", "write"), setOf("operator")), verifier.verify(token()))
    }

    @Test
    fun `when a token violates signature or claim requirements then verification rejects it`() = runBlocking {
        val verifier = JwtVerifier(settings, ImmutableJWKSet(JWKSet(key.toPublicJWK())))
        assertNull(verifier.verify(token(type = "JWT")))
        assertNull(verifier.verify(token(algorithm = JWSAlgorithm.PS256)))
        assertNull(verifier.verify(token { issuer("https://other.example") }))
        assertNull(verifier.verify(token { audience("other-api") }))
        assertNull(verifier.verify(token { expirationTime(null) }))
        assertNull(verifier.verify(token { expirationTime(Date(0)) }))
        assertNull(verifier.verify(token { notBeforeTime(Date.from(Instant.now().plusSeconds(3600))) }))
        val otherKeys = ImmutableJWKSet<SecurityContext>(JWKSet(RSAKeyGenerator(2048).generate().toPublicJWK()))
        assertNull(JwtVerifier(settings, otherKeys).verify(token()))
    }

    @Test
    fun `when ES256 is allowed then an EC signed token verifies and an RS256 token does not`() = runBlocking {
        val ecKey = ECKeyGenerator(Curve.P_256).generate()
        val keys = ImmutableJWKSet<SecurityContext>(JWKSet(listOf(ecKey.toPublicJWK(), key.toPublicJWK())))
        val verifier = JwtVerifier(settings.copy(algorithms = listOf("ES256")), keys)

        assertEquals("user", verifier.verify(token(algorithm = JWSAlgorithm.ES256, signer = ECDSASigner(ecKey)))?.subject)
        assertNull(verifier.verify(token()))
        assertNull(JwtVerifier(settings, keys).verify(token(algorithm = JWSAlgorithm.ES256, signer = ECDSASigner(ecKey))))
    }

    @Test
    fun `when algorithms list an HMAC algorithm then the settings are rejected`() {
        assertFailsWith<IllegalArgumentException> { settings.copy(algorithms = listOf("HS256")) }
        assertFailsWith<IllegalArgumentException> { settings.copy(algorithms = emptyList()) }
    }

    private fun token(
        type: String = "at+jwt",
        algorithm: JWSAlgorithm = JWSAlgorithm.RS256,
        signer: JWSSigner = RSASSASigner(key),
        configure: JWTClaimsSet.Builder.() -> Unit = {},
    ): String {
        val claims = JWTClaimsSet.Builder().issuer(settings.issuer).audience(settings.audience).subject("user")
            .expirationTime(Date.from(Instant.now().plusSeconds(3600)))
            .claim("scope", "read write").claim("roles", listOf("operator")).apply(configure).build()
        return SignedJWT(JWSHeader.Builder(algorithm).type(JOSEObjectType(type)).build(), claims)
            .apply { sign(signer) }.serialize()
    }

    private companion object {
        val key = RSAKeyGenerator(2048).generate()
    }
}
