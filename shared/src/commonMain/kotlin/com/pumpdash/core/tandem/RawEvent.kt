package com.pumpdash.core.tandem

import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import kotlin.io.encoding.Base64
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/**
 * One record from the pump's history log as Tandem Source serves it: a
 * base64 string of back-to-back 26-byte events, big-endian.
 *
 *   0..1   source (high nibble) and event id (low 12 bits)
 *   2..5   seconds since the Tandem epoch, 2008-01-01T00:00:00
 *   6..9   sequence number
 *   10..25 event-specific payload
 *
 * The timestamp is the pump's wall clock with no zone attached, so turning it
 * into an [Instant] needs the zone the pump is set to; that is [timestamp].
 */
data class RawEvent(
    val source: Int,
    val id: Int,
    val timestampRaw: Long,
    val seqNum: Long,
    val raw: ByteArray,
) {
    /** Pump wall-clock time, zone unknown. */
    val localTime: LocalDateTime
        get() = (TANDEM_EPOCH + timestampRaw.seconds).toLocalDateTime(TimeZone.UTC)

    /** The moment this happened, given the zone the pump is set to. */
    fun timestamp(zone: TimeZone): Instant = localTime.toInstant(zone)

    /** Payload after the 10-byte header. */
    val payload: ByteArray get() = raw.copyOfRange(HEADER_LEN, raw.size)

    fun u8(offset: Int): Int = payload[offset].toInt() and 0xff
    fun u16(offset: Int): Int = (u8(offset) shl 8) or u8(offset + 1)
    fun u32(offset: Int): Long = (u16(offset).toLong() shl 16) or u16(offset + 2).toLong()
    fun i32(offset: Int): Int = u32(offset).toInt()
    fun f32(offset: Int): Float = Float.fromBits(i32(offset))

    val hex: String get() = raw.joinToString("") { b -> (b.toInt() and 0xff).toString(16).padStart(2, '0') }

    override fun equals(other: Any?): Boolean =
        other is RawEvent && other.seqNum == seqNum && other.id == id && other.raw.contentEquals(raw)

    override fun hashCode(): Int = seqNum.hashCode() * 31 + id

    companion object {
        const val EVENT_LEN = 26
        const val HEADER_LEN = 10
        val TANDEM_EPOCH: Instant = Instant.parse("2008-01-01T00:00:00Z")

        fun parse(bytes: ByteArray, offset: Int = 0): RawEvent {
            require(bytes.size - offset >= EVENT_LEN) { "event needs $EVENT_LEN bytes, had ${bytes.size - offset}" }
            fun b(i: Int) = bytes[offset + i].toInt() and 0xff
            val sourceAndId = (b(0) shl 8) or b(1)
            val ts = (b(2).toLong() shl 24) or (b(3).toLong() shl 16) or (b(4).toLong() shl 8) or b(5).toLong()
            val seq = (b(6).toLong() shl 24) or (b(7).toLong() shl 16) or (b(8).toLong() shl 8) or b(9).toLong()
            return RawEvent(
                source = (sourceAndId and 0xF000) shr 12,
                id = sourceAndId and 0x0FFF,
                timestampRaw = ts,
                seqNum = seq,
                raw = bytes.copyOfRange(offset, offset + EVENT_LEN),
            )
        }

        /** Every whole event in the stream; a trailing partial record is dropped. */
        fun parseStream(bytes: ByteArray): List<RawEvent> {
            val out = ArrayList<RawEvent>(bytes.size / EVENT_LEN)
            var off = 0
            while (off + EVENT_LEN <= bytes.size) {
                out += parse(bytes, off)
                off += EVENT_LEN
            }
            return out
        }

        fun decodeBase64Stream(text: String): List<RawEvent> {
            val cleaned = text.trim().trim('"')
            if (cleaned.isEmpty()) return emptyList()
            val bytes = Base64.Default.withPadding(Base64.PaddingOption.PRESENT_OPTIONAL).decode(cleaned)
            return parseStream(bytes)
        }

        fun fromHex(hex: String): RawEvent = parse(hex.chunked(2).map { it.toInt(16).toByte() }.toByteArray())
    }
}
