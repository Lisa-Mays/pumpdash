package com.pumpdash.core.net

import io.ktor.client.HttpClient
import io.ktor.client.HttpClientConfig

/**
 * The platform's HTTP client with [config] applied.
 *
 * Each platform names its engine and makes sure the networking layer keeps
 * nothing on disk: pump and glucose responses are health data and live only
 * where the app stores them itself, locked to the phone. What is sent to
 * Tandem and Dexcom does not depend on the platform.
 */
internal expect fun platformHttpClient(config: HttpClientConfig<*>.() -> Unit): HttpClient
