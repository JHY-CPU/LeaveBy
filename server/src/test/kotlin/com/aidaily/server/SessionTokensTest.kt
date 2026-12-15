package com.aidaily.server

import com.aidaily.server.auth.SessionTokens
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionTokensTest {
    private fun tokens(clock: MutableClock = MutableClock(), ttl: Long = 900L, secret: String = TEST_SECRET) =
        SessionTokens(
            secret = secret.toByteArray(Charsets.UTF_8),
            clock = clock,
            ttlSeconds = ttl,
            sessionTimeZone = java.time.ZoneId.of(TEST_TIMEZONE),
        )

    @Test
    fun issuedTokenCarriesClientIdExpiryAndIsStateless() {
        val clock = MutableClock(FIXED_INSTANT)
        val issuer = tokens(clock)
        val issued = issuer.issue("android")
        assertEquals(900L, issued.expiresIn)
        assertEquals("2026-12-10T08:25:00", issued.expiresAt)
        assertTrue(issued.token.contains("."))

        // A brand new instance with the same secret verifies the token: no server-side session table.
        val principal = tokens(clock).verify(issued.token)
        assertEquals("android", principal?.clientId)
        assertEquals(FIXED_INSTANT.epochSecond + 900L, principal?.expiresAtEpochSeconds)

        val second = issuer.issue("android")
        assertNotEquals(issued.token, second.token) // random jti
        assertEquals("android", issuer.verify(second.token)?.clientId)
    }

    @Test
    fun expiryIsExclusiveAtExpAndExpiredTokensAreRejected() {
        val clock = MutableClock(FIXED_INSTANT)
        val issuer = tokens(clock, ttl = 900L)
        val issued = issuer.issue("android")

        clock.advanceSeconds(899)
        assertEquals("android", issuer.verify(issued.token)?.clientId)
        clock.advanceSeconds(1) // now == exp
        assertNull("token must be invalid at exactly exp", issuer.verify(issued.token))

        val short = tokens(clock, ttl = 1L).issue("android")
        assertEquals("android", issuer.verify(short.token)?.clientId)
        clock.advanceSeconds(1)
        assertNull(issuer.verify(short.token))
    }

    @Test
    fun tamperedTokensDifferentSecretsAndMalformedTokensAreRejected() {
        val clock = MutableClock(FIXED_INSTANT)
        val issuer = tokens(clock)
        val issued = issuer.issue("android")
        val parts = issued.token.split(".")
        assertEquals(3, parts.size)
        assertEquals("v1", parts[0])

        // Flip the last character of the signature.
        val last = if (parts[2].endsWith("A")) "B" else "A"
        val badSig = "${parts[0]}.${parts[1]}.${parts[2].dropLast(1)}$last"
        assertNull(issuer.verify(badSig))

        // Flip a payload character; the old signature no longer matches.
        val flippedPayload = parts[1].dropLast(1) + (if (parts[1].endsWith("A")) "B" else "A")
        assertNull(issuer.verify("${parts[0]}.$flippedPayload.${parts[2]}"))

        // Same token signed by another secret is invalid.
        assertNull(tokens(clock, secret = "another-secret-0123456789abcdef").verify(issued.token))

        // Malformed / wrong-version / oversized inputs are rejected without throwing.
        val malformed = listOf(
            "", "abc", "v1", "v1.", "v1..", "v1.a.b", "v1.a.b.c", "v2.${parts[1]}.${parts[2]}",
            "${parts[0]}.${parts[1]}", "${parts[0]}.${parts[1]}.not-base64!!",
            "x".repeat(5000),
        )
        for (token in malformed) assertNull("should reject '$token'", issuer.verify(token))
    }

    @Test
    fun payloadWithExpiredExpSignedByTheSameKeyIsRejected() {
        val clock = MutableClock(FIXED_INSTANT)
        val issuer = tokens(clock)
        val issued = issuer.issue("android")
        val parts = issued.token.split(".")
        // Decode the payload to prove it contains exp; the token was issued at 08:10 with exp +900s.
        val payloadJson = String(java.util.Base64.getUrlDecoder().decode(parts[1]), Charsets.UTF_8)
        assertTrue(payloadJson.contains("\"exp\":"))
        assertTrue(payloadJson.contains("\"sub\":\"android\""))
        assertTrue(payloadJson.contains("\"v\":1"))
        // Move the clock far beyond any plausible expiry and the stateless check still rejects it.
        clock.advanceSeconds(86_400)
        assertNull(issuer.verify(issued.token))
    }

    @Test
    fun randomSecretIsEphemeralAndNonEmpty() {
        val a = SessionTokens.randomSecret()
        val b = SessionTokens.randomSecret()
        assertEquals(32, a.size)
        assertTrue(a.isNotEmpty())
        assertNotEquals(a.toList(), b.toList())
    }
}
