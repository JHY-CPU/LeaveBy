package com.aidaily.server.auth

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.security.MessageDigest
import java.security.SecureRandom
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Base64
import java.util.UUID
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * Stateless short-lived session tokens.
 *
 * Token format (not a JWT, deliberately small and self-contained):
 *
 *     v1.<base64url(payload JSON)>.<base64url(HMAC-SHA256("v1.<payload>"))>
 *
 * The payload contains `sub` (clientId), `iat`, `exp` (epoch seconds) and a random `jti`.
 * The server keeps no session table; a token is valid while its signature matches and
 * `exp > now`. Tokens are invalidated by rotating [SESSION_SECRET] or when they expire.
 */
class SessionTokens(
    secret: ByteArray,
    private val clock: Clock,
    val ttlSeconds: Long = 900L,
    private val sessionTimeZone: ZoneId = ZoneId.of("Asia/Shanghai"),
) {
    private val key = secret.copyOf()
    private val base64 = Base64.getUrlEncoder().withoutPadding()
    private val decoder = Base64.getUrlDecoder()
    private val json = Json {
        encodeDefaults = true
        explicitNulls = false
        ignoreUnknownKeys = true
    }

    init {
        require(key.isNotEmpty()) { "session secret must not be empty" }
        require(ttlSeconds >= 1) { "ttlSeconds must be positive" }
    }

    @Serializable
    private data class TokenPayload(
        val v: Int = 1,
        val sub: String,
        val iat: Long,
        val exp: Long,
        val jti: String,
    )

    data class IssuedToken(
        val token: String,
        val expiresAt: String,
        val expiresIn: Long,
    )

    data class Principal(
        val clientId: String,
        val issuedAtEpochSeconds: Long,
        val expiresAtEpochSeconds: Long,
        val tokenId: String,
    )

    fun issue(clientId: String): IssuedToken {
        val now = clock.instant().epochSecond
        val expiresAtEpoch = now + ttlSeconds
        val payload = TokenPayload(
            sub = clientId,
            iat = now,
            exp = expiresAtEpoch,
            jti = UUID.randomUUID().toString(),
        )
        val payloadB64 = base64.encodeToString(json.encodeToString(TokenPayload.serializer(), payload).toByteArray(Charsets.UTF_8))
        val signingInput = "v1.$payloadB64"
        val signature = base64.encodeToString(hmac(signingInput))
        val token = "$signingInput.$signature"
        val expiresAt = Instant.ofEpochSecond(expiresAtEpoch).atZone(sessionTimeZone).format(EXPIRES_AT_FORMAT)
        return IssuedToken(token = token, expiresAt = expiresAt, expiresIn = ttlSeconds)
    }

    /** Returns the principal for a valid, unexpired token, otherwise null. Never throws. */
    fun verify(token: String): Principal? {
        if (token.isEmpty() || token.length > MAX_TOKEN_LENGTH) return null
        val parts = token.split('.')
        if (parts.size != 3 || parts[0] != "v1" || parts[1].isEmpty() || parts[2].isEmpty()) return null
        val signingInput = "v1.${parts[1]}"
        val provided = try {
            decoder.decode(parts[2])
        } catch (e: IllegalArgumentException) {
            return null
        }
        if (!MessageDigest.isEqual(hmac(signingInput), provided)) return null
        val payload = try {
            val bytes = decoder.decode(parts[1])
            json.decodeFromString(TokenPayload.serializer(), String(bytes, Charsets.UTF_8))
        } catch (e: Exception) {
            return null
        }
        if (payload.v != 1 || payload.sub.isBlank() || payload.sub.length > MAX_CLIENT_ID_LENGTH) return null
        val now = clock.instant().epochSecond
        // exp is an exclusive boundary: at exp the token is already expired.
        if (payload.exp <= now) return null
        return Principal(
            clientId = payload.sub,
            issuedAtEpochSeconds = payload.iat,
            expiresAtEpochSeconds = payload.exp,
            tokenId = payload.jti,
        )
    }

    private fun hmac(signingInput: String): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key, "HmacSHA256"))
        return mac.doFinal(signingInput.toByteArray(Charsets.UTF_8))
    }

    companion object {
        const val MAX_TOKEN_LENGTH = 4_096
        const val MAX_CLIENT_ID_LENGTH = 64
        val EXPIRES_AT_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss")

        /** Ephemeral 256-bit key used only when SESSION_SECRET is not configured (local demos). */
        fun randomSecret(): ByteArray = ByteArray(32).also { SecureRandom().nextBytes(it) }

        fun secretFromText(text: String): ByteArray = text.toByteArray(Charsets.UTF_8)
    }
}
