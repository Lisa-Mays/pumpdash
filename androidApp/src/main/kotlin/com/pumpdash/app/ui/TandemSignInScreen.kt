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
 * which the shared SignInFlow recognises and the view model exchanges.
 */
@OptIn(ExperimentalMaterial3Api::class)
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun TandemSignInScreen(vm: AppViewModel) {
    var flow by remember { mutableStateOf(vm.startTandemSignIn(offlineAccess = true)) }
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
                    // Session cookies only for this sign-in; tokens, not cookies, are what we keep.
                    CookieManager.getInstance().removeAllCookies(null)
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
                                        vm.completeTandemSignIn(flow, decision.code) { msg -> busy = false; error = msg }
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
                        loadUrl(flow.authorizeUrl)
                    }
                },
            )
            if (busy) CircularProgressIndicator(Modifier.align(Alignment.Center))
            error?.let { Text(it, modifier = Modifier.align(Alignment.BottomCenter).padding(16.dp), color = Zones.urgentLow) }
        }
    }
}
