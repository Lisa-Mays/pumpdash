package com.pumpdash.app.ui

import android.annotation.SuppressLint
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebStorage
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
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
import com.pumpdash.core.tandem.TandemCredentials
import com.pumpdash.core.tandem.TandemSignInScripts
import kotlinx.coroutines.delay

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
    var busy by remember { mutableStateOf(false) }
    // Signing back in by itself: the kept sign-in is typed in and the page is
    // covered until it finishes or stalls. Read once; the screen keeps it.
    val autoFill = remember { vm.autoSignInCredentials() }
    var autoCover by remember { mutableStateOf(autoFill != null) }
    val typed = remember { TypedSignIn { msg -> vm.noteSignInProgress(msg) } }
    // The country/consent choices remembered from a past sign-in, as cookies.
    // Null until loaded; the web view waits so they are set before Tandem's page loads.
    var prefCookies by remember { mutableStateOf<Map<String, String>?>(null) }
    LaunchedEffect(Unit) { prefCookies = vm.loadSignInPrefsMap() }

    // The automatic sign-in gets a dozen seconds. After that Tandem's page is
    // shown as it stands, usually already filled in, for the user to finish.
    LaunchedEffect(autoCover) {
        if (autoCover) {
            delay(12_000)
            if (!busy) autoCover = false
        }
    }
    DisposableEffect(Unit) { onDispose { vm.tandemSignInDismissed() } }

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
            val prefs = prefCookies
            if (prefs == null) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = Palette.accent, strokeWidth = 2.dp)
                }
            } else {
            SignInWebViewHost(
                vm = vm,
                autoFill = autoFill,
                prefCookies = prefs,
                typed = typed,
                onBusy = { busy = true },
                onFailed = { vm.tandemSignInFailed(it) },
                modifier = Modifier.fillMaxSize(),
            )
            }
            if (busy) FinishingSignIn("Finishing sign-in")
            else if (autoCover) FinishingSignIn("Signing back in", opaque = true)
        }
    }
}

/** How the capture script hands what was typed to [TypedSignIn]. */
private val PREF_COOKIE_NAMES = setOf("td_origin_country", "td_data_center", "td_cookie_consent")

/**
 * Drop just the signed-in session cookies, keeping the remembered country and
 * consent, so the next sign-in goes to the Tandem login (not the country
 * screen). For the debug End-session button and a real session expiry.
 */
fun clearTandemSessionCookies() {
    runCatching {
        val cookies = CookieManager.getInstance()
        val hosts = listOf("https://sso.tandemdiabetes.com", "https://tdcservices.tandemdiabetes.com", "https://source.tandemdiabetes.com")
        val names = listOf("idsrv.session", ".AspNetCore.Identity.Application", ".AspNetCore.Identity.ApplicationC1", ".AspNetCore.Identity.ApplicationC2", "ASLBSA", "ASLBSACORS", "ai_session")
        for (host in hosts) for (n in names) {
            cookies.setCookie(host, "$n=; Expires=Thu, 01 Jan 1970 00:00:00 GMT; Path=/")
            cookies.setCookie(host, "$n=; Domain=tandemdiabetes.com; Expires=Thu, 01 Jan 1970 00:00:00 GMT; Path=/")
        }
        cookies.flush()
    }
}

private const val CAPTURE_SINK = "function (u, p) { window.pumpdashSignIn.typed(u, p); }"
private const val REPORT_SINK = "function (m) { window.pumpdashSignIn.log(m); }"

/** What the user typed on Tandem's page, reported by the shared capture script. Never logged. */
internal class TypedSignIn(private val onLog: (String) -> Unit) {
    @Volatile private var username = ""
    @Volatile private var password = ""

    @JavascriptInterface
    fun typed(u: String?, p: String?) {
        if (!u.isNullOrEmpty()) username = u
        if (!p.isNullOrEmpty()) password = p
    }

    @JavascriptInterface
    fun log(m: String?) { if (!m.isNullOrEmpty()) onLog("Auto-fill: $m") }

    fun snapshot(): Map<String, String> = mapOf("username" to username, "password" to password)
}

/**
 * The page out of reach with a message on a tile, as on the iPhone: dimmed
 * while the code is exchanged; opaque while signing back in by itself, so
 * Tandem's page stays hidden unless that stalls and it is revealed.
 */
@Composable
private fun FinishingSignIn(label: String, opaque: Boolean = false) {
    Box(
        Modifier
            .fillMaxSize()
            .background(Palette.page.copy(alpha = if (opaque) 1f else 0.6f))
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
            RoleText(label, TextRole.Callout, color = Palette.textPrimary)
        }
    }
}


/**
 * Tandem's sign-in page in a WebView, shared by the full screen and the silent
 * background host. Owns the SignInFlow, runs the shared capture/dismiss/auto-fill
 * scripts, and on the redirect hands the code and session cookies to the view
 * model. [onBusy] fires when the code is being exchanged; [onFailed] on a real
 * failure (the retry-without-offline-access hop is handled here).
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
internal fun SignInWebViewHost(
    vm: AppViewModel,
    autoFill: TandemCredentials?,
    prefCookies: Map<String, String>,
    typed: TypedSignIn,
    onBusy: () -> Unit,
    onFailed: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    // No offline_access: Tandem refuses it for this client and shows its
    // "Link not working" page. Renewal uses the sign-in session instead.
    var flow by remember { mutableStateOf(vm.startTandemSignIn(offlineAccess = false)) }
    AndroidView(
        modifier = modifier,
        factory = { ctx ->
            WebView(ctx).apply {
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true
                addJavascriptInterface(typed, "pumpdashSignIn")
                webViewClient = object : WebViewClient() {
                    override fun onPageFinished(view: WebView, url: String?) {
                        // Same scripts as the iPhone, from the shared module.
                        view.evaluateJavascript(TandemSignInScripts.captureScript(CAPTURE_SINK, REPORT_SINK), null)
                        view.evaluateJavascript(TandemSignInScripts.dismissCookiesScript(REPORT_SINK), null)
                        autoFill?.let { view.evaluateJavascript(TandemSignInScripts.autoFillScript(it.username, it.password, REPORT_SINK), null) }
                    }

                    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                        val url = request.url.toString()
                        return when (val decision = flow.onNavigation(url)) {
                            is NavigationDecision.Allow -> false
                            is NavigationDecision.Redirect -> { view.loadUrl(decision.url); true }
                            is NavigationDecision.Complete -> {
                                onBusy()
                                // Tandem's sign-in session, so the 30-minute token can renew in the
                                // background. Copied to the Keystore, then cleared from the WebView.
                                val cookies = CookieManager.getInstance()
                                val session = vm.tandemSessionCookieUrls().associateWith { cookies.getCookie(it).orEmpty() }
                                // Remember the country/consent cookies before wiping, to skip those screens next time.
                                val savedPrefs = HashMap<String, String>()
                                vm.tandemSessionCookieUrls().forEach { u ->
                                    cookies.getCookie(u).orEmpty().split(";").forEach { part ->
                                        val eq = part.indexOf('=')
                                        if (eq > 0) {
                                            val n = part.substring(0, eq).trim()
                                            val v = part.substring(eq + 1).trim()
                                            if (n in PREF_COOKIE_NAMES && v.isNotEmpty()) savedPrefs[n] = v
                                        }
                                    }
                                }
                                vm.saveSignInPrefs(savedPrefs)
                                cookies.flush()
                                vm.completeTandemSignIn(flow, decision.code, session, typed.snapshot())
                                true
                            }
                            is NavigationDecision.Failed -> {
                                if (decision.retryWithoutOfflineAccess) {
                                    flow = vm.startTandemSignIn(offlineAccess = false)
                                    view.loadUrl(flow.authorizeUrl)
                                } else {
                                    onFailed(decision.description ?: decision.error)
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
                // Persistent WebView storage: Tandem's country/consent screens are
                // remembered (localStorage and cookies) and shown only the first time.
                val cookies = CookieManager.getInstance()
                val region = flow.region
                cookies.setCookie(region.loginPage, region.countryCookieHeader)
                prefCookies.forEach { (name, value) ->
                    cookies.setCookie("https://${region.countryCookieDomain}", "$name=$value; Domain=${region.countryCookieDomain}; Path=/; Secure")
                }
                cookies.flush()
                loadUrl(flow.authorizeUrl)
            }
        },
        // Keep the WebView's remembered country/consent between sign-ins;
        // only Sign out and Delete all data clear it.
        onRelease = { view -> view.destroy() },
    )
}

/**
 * Signs back in with no screen: the same WebView as the sign-in screen, held
 * off-view behind the app (full size so Tandem's page lays out and its script
 * runs) with only a small note elsewhere. MainActivity mounts this while
 * [UiState.backgroundSignIn] is set; it hands back to the screen if it stalls.
 */
@Composable
fun TandemSilentSignIn(vm: AppViewModel) {
    val autoFill = remember { vm.autoSignInCredentials() }
    val typed = remember { TypedSignIn { msg -> vm.noteSignInProgress("Silent: $msg") } }
    var prefCookies by remember { mutableStateOf<Map<String, String>?>(null) }
    LaunchedEffect(Unit) { prefCookies = vm.loadSignInPrefsMap() }
    // The silent attempt gets a short window; then hand to the normal screen.
    LaunchedEffect(Unit) {
        delay(14_000)
        vm.backgroundSignInFailed("timed out")
    }
    val prefs = prefCookies
    if (autoFill != null && prefs != null) {
        SignInWebViewHost(
            vm = vm,
            autoFill = autoFill,
            prefCookies = prefs,
            typed = typed,
            onBusy = {},
            onFailed = { vm.backgroundSignInFailed(it) },
            modifier = Modifier.fillMaxSize(),
        )
    }
}

/** The only thing on screen while the silent sign-in runs. */
@Composable
fun SigningBackInNote() {
    Box(Modifier.fillMaxWidth().padding(top = Spacing.m), contentAlignment = Alignment.TopCenter) {
        Row(
            Modifier
                .background(Palette.elevated, RoundedCornerShape(Metrics.tileRadius))
                .padding(Spacing.m)
                .semantics(mergeDescendants = true) {},
            horizontalArrangement = Arrangement.spacedBy(Spacing.s),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CircularProgressIndicator(Modifier.size(18.dp), color = Palette.accent, strokeWidth = 2.dp)
            RoleText("Signing back in", TextRole.Callout, color = Palette.textPrimary)
        }
    }
}
