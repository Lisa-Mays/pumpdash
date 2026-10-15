package com.pumpdash.app.ui

import android.annotation.SuppressLint
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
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
 * Tandem's own sign-in page in a WebView. The password goes to Tandem and
 * nowhere else; the app only sees the authorization code on the redirect,
 * which the shared SignInFlow recognises and the view model exchanges, and
 * Tandem's session cookie, which renews the token later without the user.
 */
@OptIn(ExperimentalMaterial3Api::class)
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun TandemSignInScreen(vm: AppViewModel) {
    // No offline_access: Tandem refuses it for this client and shows its
    // "Link not working" page. Renewal uses the sign-in session instead.
    var flow by remember { mutableStateOf(vm.startTandemSignIn(offlineAccess = false)) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Sign in to Tandem") },
                navigationIcon = { IconButton(onClick = { vm.show(Screen.Dashboard) }) { Icon(Icons.Default.Close, "Cancel") } },
            )
        },
    ) { padding ->
        Box(Modifier.padding(padding).fillMaxSize()) {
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
                                        vm.completeTandemSignIn(flow, decision.code, session) { msg -> busy = false; error = msg }
                                        true
                                    }
                                    is NavigationDecision.Failed -> {
                                        if (decision.retryWithoutOfflineAccess) {
                                            flow = vm.startTandemSignIn(offlineAccess = false)
                                            view.loadUrl(flow.authorizeUrl)
                                        } else {
                                            error = decision.description ?: decision.error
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
                // Tear the WebView down with the screen so it never leaks the Activity.
                onRelease = { it.destroy() },
            )
            if (busy) CircularProgressIndicator(Modifier.align(Alignment.Center))
            error?.let { Text(it, modifier = Modifier.align(Alignment.BottomCenter).padding(16.dp), color = Palette.critical) }
        }
    }
}
