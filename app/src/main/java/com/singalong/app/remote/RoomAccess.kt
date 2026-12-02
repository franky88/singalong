package com.singalong.app.remote

import android.os.SystemClock
import android.util.Base64
import com.singalong.core.singerName
import java.security.MessageDigest
import java.security.SecureRandom

internal class RoomFailure(val status: Int, override val message: String) : Exception(message)
internal data class GuestSession(val token: String, val name: String, val expiresAt: Long, var window: Long, var requests: Int = 0)

/** Secrets are memory-only; timeouts use a monotonic clock. */
internal class RoomAccess(private val changed: (Int) -> Unit, private val clock: () -> Long = SystemClock::elapsedRealtime) {
    private val random = SecureRandom()
    private val guests = mutableMapOf<String, GuestSession>()
    private val attempts = linkedMapOf<String, Pair<Long,Int>>()
    private var globalWindow = clock()
    private var globalAttempts = 0
    @Volatile var active = true; private set
    var code = ""; private set
    var codeExpiresAt = 0L; private set
    init { rotateCode() }

    @Synchronized fun rotateCode() {
        code = (100000 + random.nextInt(900000)).toString()
        codeExpiresAt = clock() + 10 * 60_000
    }

    @Synchronized fun pair(peer: String, candidate: String, name: String): GuestSession {
        prune()
        if (!active) throw RoomFailure(503, "This room is closed.")
        val now = clock()
        if (now - globalWindow >= 60_000) { globalWindow = now; globalAttempts = 0 }
        val previous = attempts[peer]?.takeIf { now - it.first < 60_000 } ?: (now to 0)
        if (previous.second >= 5 || globalAttempts >= 30) throw RoomFailure(429, "Too many pairing attempts. Wait a minute and try again.")
        if (attempts.size >= 64 && peer !in attempts) attempts.remove(attempts.keys.first())
        attempts[peer] = previous.first to previous.second + 1
        globalAttempts++
        if (now >= codeExpiresAt || !MessageDigest.isEqual(code.toByteArray(), candidate.toByteArray())) throw RoomFailure(401, "The code is incorrect or expired. Check the host screen.")
        val singer = singerName(name)
        if (singer.isBlank()) throw RoomFailure(400, "Enter your singer name.")
        if (guests.size >= 8) throw RoomFailure(429, "This room already has eight paired guests.")
        val token = Base64.encodeToString(ByteArray(32).also(random::nextBytes), Base64.NO_WRAP or Base64.NO_PADDING or Base64.URL_SAFE)
        return GuestSession(token, singer, now + 4 * 60 * 60_000L, now).also { guests[token] = it; changed(guests.size) }
    }

    @Synchronized fun guest(token: String?): GuestSession? {
        prune()
        return if (active) guests[token] else null
    }

    @Synchronized fun authorize(token: String?): GuestSession {
        val guest = guest(token) ?: throw RoomFailure(401, "Pair with this room to continue.")
        val now = clock()
        if (now - guest.window >= 60_000) { guest.window = now; guest.requests = 0 }
        if (++guest.requests > 120) throw RoomFailure(429, "Please wait before sending more requests.")
        return guest
    }

    @Synchronized fun leave(token: String?) { if (guests.remove(token) != null) changed(guests.size) }
    @Synchronized fun close() { active = false; guests.clear(); changed(0) }
    private fun prune() {
        val now = clock()
        if (guests.entries.removeAll { it.value.expiresAt <= now }) changed(guests.size)
    }
}
