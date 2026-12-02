package com.singalong.core

const val ROOM_QUEUE_LIMIT = 200
const val RECEIPT_RETENTION_MS = 24L * 60 * 60 * 1000
const val MAX_RESERVATION_RECEIPTS = 5000

fun singerName(value: String): String {
    require(value.none { it.code < 32 || it.code in 127..159 }) { "Singer names must be on one line." }
    return value.trim().replace(Regex("\\s+"), " ").also { require(it.length <= 40) { "Singer names must be at most 40 characters." } }
}

fun List<QueueEntry>.moveReservation(id: String, direction: Int): List<QueueEntry> {
    require(direction == -1 || direction == 1)
    val from = indexOfFirst { it.id == id }
    val to = from + direction
    if (from < 0 || to !in indices) return this
    return toMutableList().apply { add(to, removeAt(from)) }
}

data class ReservationRequest(val requestId: String, val songId: String, val singer: String) {
    init {
        require(Regex("[0-9a-f]{32}").matches(requestId)) { "Invalid reservation request ID." }
        require(songId.isNotEmpty() && songId.length <= 256) { "Invalid song ID." }
        require(singer.isNotBlank() && singer == singerName(singer)) { "Enter a singer name." }
    }
}

data class ReservationReceipt(val request: ReservationRequest, val entryId: String, val acceptedAtMs: Long) {
    init { require(entryId.isNotBlank() && acceptedAtMs >= 0) }
}
