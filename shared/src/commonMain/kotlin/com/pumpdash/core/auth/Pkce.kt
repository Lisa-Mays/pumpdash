package com.pumpdash.core.auth

import kotlin.io.encoding.Base64

/** Cryptographically secure random bytes. SecureRandom on the JVM, SecRandomCopyBytes on iOS. */
expect fun secureRandomBytes(count: Int): ByteArray

/**
 * One PKCE pair (RFC 7636). The verifier stays on the device; only the
 * challenge goes into the authorize URL. Tandem's SSO uses S256, which is the
 * only method worth supporting.
 */
class Pkce private constructor(val verifier: String) {
    val challenge: String = base64Url(Sha256.hash(verifier.encodeToByteArray()))
    val method: String get() = "S256"

    companion object {
        /** 32 random bytes -> 43 url-safe characters, the recommended verifier length. */
        fun generate(): Pkce = Pkce(base64Url(secureRandomBytes(32)))

        /** For tests and for rebuilding a pair from a persisted verifier. */
        fun fromVerifier(verifier: String): Pkce {
            require(verifier.length in 43..128) { "PKCE verifier must be 43-128 chars" }
            return Pkce(verifier)
        }

        internal fun base64Url(bytes: ByteArray): String =
            Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT).encode(bytes)
    }
}

/** Random `state` parameter for the authorize request; 16 bytes is plenty. */
fun randomState(): String = Pkce.base64Url(secureRandomBytes(16))
