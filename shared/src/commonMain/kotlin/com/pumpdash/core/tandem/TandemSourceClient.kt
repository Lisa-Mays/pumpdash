package com.pumpdash.core.tandem

import io.ktor.client.HttpClient
import io.ktor.client.plugins.timeout
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/**
 * Thin, authenticated access to the Source "bff" API, which replaced the
 * retired reportsfacade endpoints in August 2026. Every call goes out with a
 * bearer token from [TandemAuth], a fixed identifying User-Agent, and the
 * Origin/Referer the Source web app sends. A 401 or 403 gets one forced
 * refresh and one retry; anything else is reported, never retried here.
 * Retrying is [com.pumpdash.core.net.PollingPolicy]'s job, and it is
 * deliberately slow.
 */
class TandemSourceClient(
    val auth: TandemAuth,
    private val http: HttpClient,
    private val userAgent: String = TandemAuth.DEFAULT_USER_AGENT,
) {
    val region: TandemRegion get() = auth.region

    /**
     * The pumper profile: glucose thresholds, and one entry per pump with
     * assignmentId (the device id pump-logs takes), lastUploadDate,
     * maxDateOfEvents, model and serial, and settings.details.reminders.
     */
    suspend fun pumperProfile(pumperId: String): JsonObject =
        getJson(region.sourceUrl("api/reports/bff/pumper/$pumperId")) as? JsonObject
            ?: throw TandemApiException(200, "Pumper profile was not a JSON object")

    /**
     * Raw pump-logs events for [assignmentId] between two ISO datetimes. The
     * endpoint filters on pumpDateTime (naive pump-local), so pump-local
     * bounds go in as-is, with the Z its validator wants.
     *
     * No eventIds: since October 2026 the endpoint answers 400 to it (strict
     * validation), so it returns every event type, roughly 1,200 a day, and
     * filtering is client-side ([PumpLogEvent.EVENT_MAP]). A 12-day pull is
     * several MB, hence the longer timeout.
     */
    suspend fun pumpLogs(assignmentId: String, pumperId: String, startDate: String, endDate: String): List<JsonObject> {
        val url = region.sourceUrl(
            "api/reports/bff/pump-logs/$assignmentId",
            mapOf("pumperId" to pumperId, "startDate" to startDate, "endDate" to endDate),
        )
        val body = getJson(url, EVENTS_TIMEOUT_MS)
        val events = (body as? JsonObject)?.get("events") as? JsonArray ?: return emptyList()
        return events.mapNotNull { it as? JsonObject }
    }

    // --- plumbing ------------------------------------------------------------

    private suspend fun getJson(url: String, timeoutMs: Long = REQUEST_TIMEOUT_MS): JsonElement {
        val text = getText(url, timeoutMs)
        return runCatching { Json.parseToJsonElement(text) }.getOrElse {
            throw TandemApiException(200, "Expected JSON from $url, got: ${text.take(120)}")
        }
    }

    private suspend fun getText(url: String, timeoutMs: Long): String {
        var token = auth.validAccessToken()
        var response = send(url, token, timeoutMs)
        // 401 is a bad or expired token; 403 is the WAF or a stale session. One renewal covers both.
        if (response.status.value == 401 || response.status.value == 403) {
            token = auth.forceRefresh()
            response = send(url, token, timeoutMs)
        }
        val body = response.bodyAsText()
        val code = response.status.value
        if (code !in 200..299) {
            // The bff answers 4xx with problem-details JSON whose detail names the rejected parameter.
            throw TandemApiException(code, body.take(500), TandemAuth.retryAfterOf(response.headers[HttpHeaders.RetryAfter]))
        }
        return body
    }

    private suspend fun send(url: String, token: String, timeoutMs: Long): HttpResponse = http.get(url) {
        timeout {
            requestTimeoutMillis = timeoutMs
            socketTimeoutMillis = timeoutMs
        }
        header(HttpHeaders.Authorization, "Bearer $token")
        header(HttpHeaders.UserAgent, userAgent)
        header(HttpHeaders.Accept, "application/json, text/plain, */*")
        header(HttpHeaders.Origin, region.origin)
        header(HttpHeaders.Referrer, region.origin + "/")
    }

    companion object {
        /** Every Tandem call has one, so a hung socket cannot stall polling. */
        const val REQUEST_TIMEOUT_MS = 30_000L

        /** pump-logs returns every event type, so a full pull is large. */
        const val EVENTS_TIMEOUT_MS = 90_000L
    }
}
