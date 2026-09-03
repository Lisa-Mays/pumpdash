package com.pumpdash.core.tandem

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
) {
    companion object {
        val US = TandemRegion(
            id = "US",
            loginPage = "https://sso.tandemdiabetes.com/",
            authorizeEndpoint = "https://tdcservices.tandemdiabetes.com/accounts/api/connect/authorize",
            tokenEndpoint = "https://tdcservices.tandemdiabetes.com/accounts/api/connect/token",
            clientId = "0oa27ho9tpZE9Arjy4h7",
            redirectUri = "https://sso.tandemdiabetes.com/auth/callback",
            sourceBase = "https://source.tandemdiabetes.com/",
            origin = "https://tconnect.tandemdiabetes.com",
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
