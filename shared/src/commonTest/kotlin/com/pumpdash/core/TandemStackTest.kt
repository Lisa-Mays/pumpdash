package com.pumpdash.core

import com.pumpdash.core.tandem.NavigationDecision
import com.pumpdash.core.tandem.TandemStack
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TandemStackTest {

    @Test
    fun constructsWithPlatformDefaultsAndStartsSignedOut() = runTest {
        val stack = TandemStack(regionId = "us", keychainGroup = null, userAgent = "PumpDash/test", pumpZoneId = "America/Chicago")
        assertEquals("US", stack.region.id)
        stack.signOut()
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
        assertEquals("US", TandemStack("mars", null, "x", null).region.id)
        assertEquals("EU", TandemStack("eu", null, "x", "not/a/zone").region.id)
    }
}
