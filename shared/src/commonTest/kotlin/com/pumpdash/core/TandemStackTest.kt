package com.pumpdash.core

import com.pumpdash.core.auth.InMemoryTokenStore
import com.pumpdash.core.tandem.NavigationDecision
import com.pumpdash.core.tandem.TandemStack
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.TimeZone
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TandemStackTest {

    @Test
    fun constructsAndStartsSignedOut() = runTest {
        // Hermetic: in-memory stores and a mock engine, so the suite never
        // touches ~/.pumpdash or deletes a developer's real Tandem sign-in.
        val http = HttpClient(MockEngine { respond("", HttpStatusCode.NotFound) })
        val stack = TandemStack(
            region = com.pumpdash.core.tandem.TandemRegion.US,
            store = InMemoryTokenStore(),
            http = http,
            userAgent = "PumpDash/test",
            zone = TimeZone.UTC,
            clock = { T0 },
        )
        assertEquals("US", stack.region.id)
        assertEquals(false, stack.isSignedIn())
        assertNull(stack.identity())
        assertNull(stack.cached())
        assertTrue(stack.mayRefreshNow())
        val flow = stack.startSignIn(offlineAccess = true)
        assertTrue(flow.authorizeUrl.startsWith(stack.region.authorizeEndpoint))
        assertIs<NavigationDecision.Allow>(flow.onNavigation(stack.region.loginPage))
    }

    @Test
    fun unknownRegionFallsBackToUs() {
        // The public constructor only resolves the region here; it never reads
        // or writes the token store, so no disk is touched.
        assertEquals("US", TandemStack("mars", null, "x", null).region.id)
        assertEquals("EU", TandemStack("eu", null, "x", "not/a/zone").region.id)
    }
}
