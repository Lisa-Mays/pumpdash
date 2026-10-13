package com.pumpdash.core.net

import io.ktor.client.HttpClient
import io.ktor.client.HttpClientConfig
import io.ktor.client.engine.darwin.Darwin

/**
 * NSURLSession's default configuration writes cacheable responses to the
 * shared URL cache in Library/Caches, outside the locked PumpDash folder.
 * The session here has no URL cache at all, so a Tandem pump response is
 * never copied to disk by the system. The requests themselves are unchanged.
 */
internal actual fun platformHttpClient(config: HttpClientConfig<*>.() -> Unit): HttpClient = HttpClient(Darwin) {
    engine {
        configureSession {
            setURLCache(null)
        }
    }
    config(this)
}
