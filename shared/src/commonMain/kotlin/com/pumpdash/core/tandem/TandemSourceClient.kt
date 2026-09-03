package com.pumpdash.core.tandem

import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import kotlinx.datetime.LocalDate
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * Thin, authenticated access to the Source API. Every call goes out with a
 * bearer token from [TandemAuth], a fixed identifying User-Agent, and the
 * Origin/Referer the Source web app sends. A 401 gets one forced refresh and
 * one retry; anything else is reported, never retried here. Retrying is
 * [com.pumpdash.core.net.PollingPolicy]'s job, and it is deliberately slow.
 */
class TandemSourceClient(
    val auth: TandemAuth,
    private val http: HttpClient,
    private val userAgent: String = TandemAuth.DEFAULT_USER_AGENT,
) {
    val region: TandemRegion get() = auth.region

    /**
     * The event ids the Source web app itself requests, plus the three the
     * dashboard needs for battery, carbs and charging. The response stays
     * about the size of one browser page view.
     */
    val defaultEventIds: List<Int> = listOf(
        229, 5, 28, 4, 26, 99, 279, 3, 16, 59, 21, 55, 20, 280, 64, 65, 66, 61, 33, 371, 171, 369,
        460, 172, 370, 461, 372, 399, 256, 213, 406, 394, 212, 404, 214, 405, 447, 313, 60, 14, 6,
        90, 230, 140, 12, 11, 53, 13, 63, 203, 307, 191,
    ) + PumpEvent.EXTRA_EVENT_IDS

    /** Account and pump summary. */
    suspend fun pumperInfo(pumperId: String): JsonElement =
        getJson(region.sourceUrl("api/pumpers/pumpers/$pumperId"))

    /** One entry per pump on the account: serial, model, lastUpload, date range with events. */
    suspend fun pumpEventMetadata(pumperId: String): JsonArray {
        val el = getJson(region.sourceUrl("api/reports/reportsfacade/$pumperId/pumpeventmetadata"))
        return when (el) {
            is JsonArray -> el
            is JsonObject -> JsonArray(listOf(el))
            else -> JsonArray(emptyList())
        }
    }

    /** Raw history-log events for [deviceId] between the two dates, inclusive. */
    suspend fun pumpEvents(
        pumperId: String,
        deviceId: String,
        minDate: LocalDate,
        maxDate: LocalDate,
        eventIds: List<Int>? = defaultEventIds,
    ): List<RawEvent> {
        val params = buildMap {
            put("minDate", minDate.toString())
            put("maxDate", maxDate.toString())
            if (!eventIds.isNullOrEmpty()) put("eventIds", eventIds.joinToString(","))
        }
        val text = getText(region.sourceUrl("api/reports/reportsfacade/pumpevents/$pumperId/$deviceId", params))
        val payload = runCatching { Json.parseToJsonElement(text) }.getOrNull()
        val base64 = when (payload) {
            is kotlinx.serialization.json.JsonPrimitive -> payload.content
            is JsonObject -> payload["data"]?.jsonPrimitive?.content ?: text
            else -> text
        }
        return RawEvent.decodeBase64Stream(base64)
    }

    // --- plumbing ------------------------------------------------------------

    private suspend fun getJson(url: String): JsonElement {
        val text = getText(url)
        return runCatching { Json.parseToJsonElement(text) }.getOrElse {
            throw TandemApiException(200, "Expected JSON from $url, got: ${text.take(120)}")
        }
    }

    private suspend fun getText(url: String): String {
        var token = auth.validAccessToken()
        var response = send(url, token)
        if (response.status.value == 401) {
            token = auth.forceRefresh()
            response = send(url, token)
        }
        val body = response.bodyAsText()
        val code = response.status.value
        if (code !in 200..299) {
            throw TandemApiException(code, body.take(500), TandemAuth.retryAfterOf(response.headers[HttpHeaders.RetryAfter]))
        }
        return body
    }

    private suspend fun send(url: String, token: String): HttpResponse = http.get(url) {
        header(HttpHeaders.Authorization, "Bearer $token")
        header(HttpHeaders.UserAgent, userAgent)
        header(HttpHeaders.Accept, "application/json, text/plain, */*")
        header(HttpHeaders.Origin, region.origin)
        header(HttpHeaders.Referrer, region.origin + "/")
    }
}
