package com.pumpdash.core.tandem

import com.pumpdash.core.auth.SecretStore
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Instant

/**
 * Debug builds only: a running record of the Tandem sign-in, so a user who
 * lands back on the sign-in screen can be traced to the step that failed.
 *
 * Off unless the app turns it on in a debug build. While off it records
 * nothing and never touches its store. It never holds a token, cookie value
 * or password: only times, statuses, hosts, paths and cookie names.
 *
 * Kept in its own secure-store item so it survives restarts and sign-outs,
 * which is when it is needed.
 */
class TandemAuthLog(
    private val store: SecretStore?,
    private val clock: () -> Instant = { Clock.System.now() },
) {
    var enabled: Boolean = false

    @Serializable
    data class Entry(val at: Instant, val text: String)

    private val mutex = Mutex()
    private var entries: ArrayDeque<Entry>? = null

    suspend fun add(text: String) {
        if (!enabled) return
        mutex.withLock {
            val list = loaded()
            list.addLast(Entry(clock(), text))
            while (list.size > MAX_ENTRIES) list.removeFirst()
            runCatching { store?.save(json.encodeToString(serializer, list.toList())) }
        }
    }

    suspend fun clear() = mutex.withLock {
        entries = ArrayDeque()
        runCatching { store?.clear() }
    }

    /** Newest last, in the phone's time zone. [status] is printed above the entries. */
    suspend fun report(status: String, zone: TimeZone = TimeZone.currentSystemDefault()): String = mutex.withLock {
        val lines = mutableListOf("TANDEM SIGN-IN LOG (debug build only, no secrets kept)", status)
        val list = loaded()
        if (list.isEmpty()) {
            lines += "No sign-in events recorded yet."
        } else {
            lines += "Last ${list.size} events:"
            list.forEach { lines += "${stamp(it.at, zone)}  ${it.text}" }
        }
        lines.joinToString("\n")
    }

    private suspend fun loaded(): ArrayDeque<Entry> {
        entries?.let { return it }
        val saved = runCatching { store?.load() }.getOrNull()
            ?.let { runCatching { json.decodeFromString(serializer, it) }.getOrNull() }
            .orEmpty()
        return ArrayDeque(saved).also { entries = it }
    }

    companion object {
        const val MAX_ENTRIES = 200

        private val json = Json { ignoreUnknownKeys = true }
        private val serializer = ListSerializer(Entry.serializer())

        private fun two(n: Int) = n.toString().padStart(2, '0')

        fun stamp(at: Instant, zone: TimeZone): String {
            val t = at.toLocalDateTime(zone)
            return "${t.date.toString().substring(5)} ${two(t.hour)}:${two(t.minute)}:${two(t.second)}"
        }

        /** "12 min", "2 h 5 min", "45 s"; negative as "-3 min". */
        fun span(d: Duration): String {
            val neg = d.isNegative()
            val s = d.absoluteValue.inWholeSeconds
            val text = when {
                s < 120 -> "$s s"
                s < 7200 -> "${s / 60} min"
                else -> "${s / 3600} h ${(s % 3600) / 60} min"
            }
            return if (neg) "-$text" else text
        }
    }
}
