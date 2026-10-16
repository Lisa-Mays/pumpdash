package com.pumpdash.app.ui

import android.annotation.SuppressLint
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebStorage
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.semantics
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.pumpdash.app.AppViewModel
import com.pumpdash.app.Screen
import com.pumpdash.core.tandem.NavigationDecision
import com.pumpdash.core.tandem.SignInFlow

/**
 * Erases everything Tandem's sign-in page left in the WebView: cookies, page
 * storage and, given the view, its cache. Run whenever the sign-in screen
 * closes (cancelled, failed or done) and by Delete all data, so nothing from
 * the page outlives it, as the iPhone's non-persistent web view.
 */
fun eraseSignInWebData(view: WebView? = null) {
    runCatching {
        val cookies = CookieManager.getInstance()
        cookies.removeAllCookies(null)
        cookies.flush()
        WebStorage.getInstance().deleteAllData()
        view?.clearCache(true)
    }
}

/**
 * Tandem's own sign-in page in a WebView. The password goes to Tandem and
 * nowhere else; the app only sees the authorization code on the redirect,
 * which the shared SignInFlow recognises and the view model exchanges, and
 * Tandem's session cookie, which renews the token later without the user.
 * A failure closes the screen and shows its message where the sign-in
 * started, as on the iPhone.
 */
@OptIn(ExperimentalMaterial3Api::class)
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun TandemSignInScreen(vm: AppViewModel) {
    // No offline_access: Tandem refuses it for this client and shows its
    // "Link not working" page. Renewal uses the sign-in session instead.
    var flow by remember { mutableStateOf(vm.startTandemSignIn(offlineAccess = false)) }
    var busy by remember { mutableStateOf(false) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Sign in to Tandem") },
                navigationIcon = { IconButton(onClick = { vm.show(Screen.Dashboard) }) { Icon(Icons.Default.Close, "Cancel") } },
            )
        },
    ) { padding ->
        // Clear of the keyboard, so Tandem's fields and Log in button stay in view.
        Box(Modifier.padding(padding).consumeWindowInsets(padding).imePadding().fillMaxSize()) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { ctx ->
                    WebView(ctx).apply {
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        webViewClient = object : WebViewClient() {
                            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                                val url = request.url.toString()
                                return when (val decision = flow.onNavigation(url)) {
                                    is NavigationDecision.Allow -> false
                                    is NavigationDecision.Redirect -> { view.loadUrl(decision.url); true }
                                    is NavigationDecision.Complete -> {
                                        busy = true
                                        // Tandem's sign-in session, so the 30-minute token can renew in the
                                        // background. Copied to the Keystore, then cleared from the WebView.
                                        val cookies = CookieManager.getInstance()
                                        val session = vm.tandemSessionCookieUrls().associateWith { cookies.getCookie(it).orEmpty() }
                                        cookies.removeAllCookies(null)
                                        cookies.flush()
                                        vm.completeTandemSignIn(flow, decision.code, session)
                                        true
                                    }
                                    is NavigationDecision.Failed -> {
                                        if (decision.retryWithoutOfflineAccess) {
                                            flow = vm.startTandemSignIn(offlineAccess = false)
                                            view.loadUrl(flow.authorizeUrl)
                                        } else {
                                            vm.tandemSignInFailed(decision.description ?: decision.error)
                                        }
                                        true
                                    }
                                }
                            }
                        }
                        // Start clean (Tandem's session cookie is copied into the Keystore
                        // when sign-in completes and wiped from the WebView), then set the
                        // country cookie: Tandem's sign-in page refuses to continue ("this
                        // Login page link is not active") until it knows the country.
                        val cookies = CookieManager.getInstance()
                        val region = flow.region
                        cookies.removeAllCookies {
                            cookies.setCookie(region.loginPage, region.countryCookieHeader) {
                                cookies.flush()
                                loadUrl(flow.authorizeUrl)
                            }
                        }
                    }
                },
                // Tear the WebView down with the screen, leaving none of the page behind.
                onRelease = { view ->
                    eraseSignInWebData(view)
                    view.destroy()
                },
            )
            if (busy) FinishingSignIn()
        }
    }
}

/** While the code is exchanged: the page dimmed and out of reach, and "Finishing sign-in" on a tile, as on the iPhone. */
@Composable
private fun FinishingSignIn() {
    Box(
        Modifier
            .fillMaxSize()
            .background(Palette.page.copy(alpha = 0.6f))
            .pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent().changes.forEach { it.consume() } } },
        contentAlignment = Alignment.Center,
    ) {
        Column(
            Modifier
                .background(Palette.elevated, RoundedCornerShape(Metrics.tileRadius))
                .padding(Spacing.m)
                .semantics(mergeDescendants = true) {},
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(Spacing.xs),
        ) {
            CircularProgressIndicator(Modifier.size(24.dp), color = Palette.accent, strokeWidth = 2.dp)
            RoleText("Finishing sign-in", TextRole.Callout, color = Palette.textPrimary)
        }
    }
}
