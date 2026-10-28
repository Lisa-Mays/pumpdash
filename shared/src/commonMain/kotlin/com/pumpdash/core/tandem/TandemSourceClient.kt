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
    /** Counts every request and its size for the debug report. */
    val traffic: TandemTraffic = TandemTraffic(),
) {
    val region: TandemRegion get() = auth.region

    /**
     * The pumper profile: glucose thresholds, and one entry per pump with
     * assignmentId (the device id pump-logs takes), lastUploadDate,
     * maxDateOfEvents, model and serial, and settings.details.reminders.
     */
    suspend fun pumperProfile(pumperId: String): JsonObject =
        getJson(region.sourceUrl("api/reports/bff/pumper/$pumperId"), REQUEST_TIMEOUT_MS, TandemTraffic.PROFILE) as? JsonObject
            ?: throw TandemApiException(200, "Pumper profile was not a JSON object")

    /**
     * Raw pump-logs events for [assignmentId] between two ISO datetimes. The
     * endpoint filters on pumpDateTime (naive pump-local), so pump-local
     * bounds go in as-is, with the Z its validator wants.
     *
     * [codes] goes out as the eventCodes filter (what Tandem Source's own
     * site sends), so only those types come back; unfiltered, the endpoint
     * returns every type, roughly 1,200 a day. If Tandem ever refuses the
     * filter (a 400, as the older eventIds name got in October 2026), the
     * pull is retried once without it and later pulls skip it; the result is
     * then narrowed to [codes] here. [kind] labels the pull in the traffic
     * counter.
     */
    suspend fun pumpLogs(
        assignmentId: String,
        pumperId: String,
        startDate: String,
        endDate: String,
        kind: String = TandemTraffic.EVENTS,
        codes: Set<Int>? = null,
    ): List<JsonObject> {
        val filter = codes?.takeIf { !filterRefused }?.sorted()?.joinToString(",")
        val events = try {
            pumpLogsPage(assignmentId, pumperId, startDate, endDate, kind, filter)
        } catch (e: TandemApiException) {
            if (filter == null || e.status != 400) throw e
            // Refused only if the same pull works without it; any other 400 stands.
            pumpLogsPage(assignmentId, pumperId, startDate, endDate, kind, null).also { filterRefused = true }
        }
        return if (codes == null) events else events.filter { PumpLogEvent.codeOf(it) in codes }
    }

    /** Tandem refused the eventCodes filter this run; pulls go out unfiltered. */
    var filterRefused: Boolean = false
        private set

    private suspend fun pumpLogsPage(
        assignmentId: String, pumperId: String, startDate: String, endDate: String, kind: String, filter: String?,
    ): List<JsonObject> {
        val params = linkedMapOf("pumperId" to pumperId, "startDate" to startDate, "endDate" to endDate)
        if (filter != null) params["eventCodes"] = filter
        val url = region.sourceUrl("api/reports/bff/pump-logs/$assignmentId", params)
        val body = getJson(url, EVENTS_TIMEOUT_MS, kind)
        val events = (body as? JsonObject)?.get("events") as? JsonArray ?: return emptyList()
        return events.mapNotNull { it as? JsonObject }
    }

    // --- plumbing ------------------------------------------------------------

    private suspend fun getJson(url: String, timeoutMs: Long, kind: String): JsonElement {
        val text = getText(url, timeoutMs, kind)
        return runCatching { Json.parseToJsonElement(text) }.getOrElse {
            throw TandemApiException(200, "Expected JSON from $url, got: ${text.take(120)}")
        }
    }

    private suspend fun getText(url: String, timeoutMs: Long, kind: String): String {
        var token = auth.validAccessToken()
        var response = send(url, token, timeoutMs)
        // 401 is a bad or expired token; 403 is the WAF or a stale session. One renewal covers both.
        if (response.status.value == 401 || response.status.value == 403) {
            auth.logRejected(kind, response, retried = false)
            token = auth.forceRefresh("data call '$kind' got HTTP ${response.status.value}")
            response = send(url, token, timeoutMs)
            if (response.status.value == 401 || response.status.value == 403) auth.logRejected(kind, response, retried = true)
        }
        val body = response.bodyAsText()
        traffic.record(kind, body.length.toLong())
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
