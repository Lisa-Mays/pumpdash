package com.pumpdash.core.tandem

import io.ktor.http.Url

/**
 * Endpoints for one Tandem Source deployment. These are the same values the
 * Source web app uses; PumpDash has no client of its own, so it signs in
 * exactly as that web app does, with the user typing their password into
 * Tandem's page, never into ours.
 */
data class TandemRegion(
    val id: String,
    /** Where the sign-in page lives. */
    val loginPage: String,
    /** OIDC authorize endpoint. */
    val authorizeEndpoint: String,
    /** OIDC token endpoint. */
    val tokenEndpoint: String,
    /** Public client id of the Source web app. */
    val clientId: String,
    /** Where the authorize endpoint sends the browser with the code. */
    val redirectUri: String,
    /** Base for data calls, with trailing slash. */
    val sourceBase: String,
    /** The `Origin` the web app sends; some endpoints check it. */
    val origin: String,
    /** Scopes the Source web app asks for beyond openid, profile and email. */
    val extraScopes: List<String> = emptyList(),
) {
    /** The `Origin` of the page that makes the token request: where the callback lives. */
    val tokenOrigin: String get() = Url(redirectUri).let { "${it.protocol.name}://${it.host}" }

    // Tandem's sign-in page will not continue a sign-in it did not start
    // ("this Login page link is not active") until it knows the user's
    // country, which it reads from the td_origin_country cookie set by its
    // country picker on any *.tandemdiabetes.com page. A fresh, private web
    // view has no such cookie, so the app sets one before loading the page.
    // Only the data centre matters for signing in: US and Canada are the US
    // data centre; the EU data centre takes any of its countries.

    /** Name of Tandem's country cookie. */
    val countryCookieName: String get() = "td_origin_country"

    /** Country to sign in under: one in this region's data centre. */
    val countryCookieValue: String get() = if (id.equals("EU", ignoreCase = true)) "GB" else "US"

    /** The cookie's domain: every Tandem host shares it. */
    val countryCookieDomain: String get() = "tandemdiabetes.com"

    /** The cookie in Set-Cookie form, for web views that take a string (Android). */
    val countryCookieHeader: String
        get() = "$countryCookieName=$countryCookieValue; Domain=$countryCookieDomain; Path=/; Max-Age=31536000; Secure"

    companion object {
        val US = TandemRegion(
            id = "US",
            loginPage = "https://sso.tandemdiabetes.com/",
            authorizeEndpoint = "https://tdcservices.tandemdiabetes.com/accounts/api/connect/authorize",
            tokenEndpoint = "https://tdcservices.tandemdiabetes.com/accounts/api/connect/token",
            // Tandem Source 3.38 (October 2026) moved to this client, callback and
            // scope; the older sso.tandemdiabetes.com/auth/callback client kept
            // dropping sign-ins after a short time.
            clientId = "0oa4wnbvtladeyVZX4h7",
            redirectUri = "https://source.tandemdiabetes.com/authorize/callback",
            sourceBase = "https://source.tandemdiabetes.com/",
            origin = "https://tconnect.tandemdiabetes.com",
            extraScopes = listOf("tandem.devices.assign"),
        )

        val EU = TandemRegion(
            id = "EU",
            loginPage = "https://sso.eu.tandemdiabetes.com/",
            authorizeEndpoint = "https://tdcservices.eu.tandemdiabetes.com/accounts/api/connect/authorize",
            tokenEndpoint = "https://tdcservices.eu.tandemdiabetes.com/accounts/api/connect/token",
            clientId = "1519e414-eeec-492e-8c5e-97bea4815a10",
            redirectUri = "https://source.eu.tandemdiabetes.com/authorize/callback",
            sourceBase = "https://source.eu.tandemdiabetes.com/",
            origin = "https://source.eu.tandemdiabetes.com",
        )

        val all: List<TandemRegion> get() = listOf(US, EU)

        fun byId(id: String): TandemRegion = all.firstOrNull { it.id.equals(id, ignoreCase = true) } ?: US
    }
}
