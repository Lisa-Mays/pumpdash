package com.pumpdash.core

import com.pumpdash.core.auth.InMemoryTokenStore
import com.pumpdash.core.auth.Pkce
import com.pumpdash.core.auth.TokenSet
import com.pumpdash.core.auth.randomState
import com.pumpdash.core.auth.secureRandomBytes
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

class AuthPrimitivesTest {

    @Test
    fun pkceMatchesRfc7636AppendixB() {
        val pkce = Pkce.fromVerifier("dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk")
        assertEquals("E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM", pkce.challenge)
        assertEquals("S256", pkce.method)
    }

    @Test
    fun generatedVerifierIsUrlSafeAndUnique() {
        val a = Pkce.generate()
        val b = Pkce.generate()
        assertEquals(43, a.verifier.length)
        assertTrue(a.verifier.all { it.isLetterOrDigit() || it == '-' || it == '_' })
        assertNotEquals(a.verifier, b.verifier)
        assertNotEquals(randomState(), randomState())
    }

    @Test
    fun secureRandomFillsEveryByte() {
        val bytes = secureRandomBytes(64)
        assertEquals(64, bytes.size)
        assertTrue(bytes.distinct().size > 8)
    }

    @Test
    fun tokenSetRoundTripsThroughJson() {
        val set = TokenSet(
            accessToken = "a", refreshToken = "r", idToken = "i", scope = "openid",
            expiresAt = T0 + 30.minutes, issuedAt = T0,
        )
        assertEquals(set, TokenSet.decode(TokenSet.encode(set)))
        assertNull(TokenSet.decode("not json"))
    }

    @Test
    fun needsRefreshUsesLeeway() {
        val set = TokenSet("a", "r", expiresAt = T0 + 10.minutes, issuedAt = T0)
        assertFalse(set.needsRefresh(T0))
        assertFalse(set.needsRefresh(T0 + 8.minutes))
        assertTrue(set.needsRefresh(T0 + 9.minutes + 1.seconds))
        assertTrue(set.needsRefresh(T0 + 11.minutes))
    }

    @Test
    fun redactedHidesSecretsButKeepsTimes() {
        val set = TokenSet("secret", "also", idToken = "id", expiresAt = T0 + 1.minutes, issuedAt = T0)
        val r = set.redacted()
        assertEquals("***", r.accessToken)
        assertEquals("***", r.refreshToken)
        assertEquals("***", r.idToken)
        assertEquals(set.expiresAt, r.expiresAt)
        assertFalse(TokenSet.encode(r).contains("secret"))
    }

    @Test
    fun inMemoryStoreSavesAndClears() = runTest {
        val store = InMemoryTokenStore()
        assertNull(store.load())
        val set = TokenSet("a", "r", expiresAt = T0, issuedAt = T0)
        store.save(set)
        assertEquals(set, store.load())
        store.clear()
        assertNull(store.load())
    }
}
