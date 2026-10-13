package com.pumpdash.core.net

import io.ktor.client.HttpClient
import io.ktor.client.HttpClientConfig
import io.ktor.client.engine.okhttp.OkHttp

/**
 * OkHttp, the engine this target already used. It keeps no response cache
 * unless one is configured, and none is, so nothing fetched reaches disk.
 */
internal actual fun platformHttpClient(config: HttpClientConfig<*>.() -> Unit): HttpClient = HttpClient(OkHttp) {
    config(this)
}
