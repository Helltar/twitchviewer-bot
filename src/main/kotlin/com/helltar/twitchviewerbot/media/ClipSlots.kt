package com.helltar.twitchviewerbot.media

import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

/**
 * The recording slots of one user. At most [MAX_CONCURRENT] clips record at a time, however many /clip
 * commands and menu buttons asked for them, and at most [MAX_PENDING] are recording or waiting for a slot.
 * A clip is claimed under a key, so the same clip is never queued twice.
 *
 * All users together share [total] slots: each recording is a streamlink process of its own, and memory for
 * them is limited. A clip asks for one of those only once its user has a slot free, so a user with a long
 * queue has no more than [MAX_CONCURRENT] clips in line ahead of everybody else.
 */
class ClipSlots internal constructor(private val total: Semaphore) {

    companion object {
        const val MAX_CONCURRENT = 3
        const val MAX_PENDING = 32

        // a streamlink holds about 60 MB, and the bot's container has some 270 MB to spare for them
        const val MAX_CONCURRENT_TOTAL = 3

        private val sharedTotal = Semaphore(MAX_CONCURRENT_TOTAL)

        // requests of one user finding out what to record at the same time
        private const val MAX_LOOKUPS = 3

        // one entry per user who has recorded a clip; an idle one holds a semaphore and an empty set
        private val users = ConcurrentHashMap<Long, ClipSlots>()

        fun forUser(userId: Long): ClipSlots =
            users.computeIfAbsent(userId) { ClipSlots(sharedTotal) }
    }

    // fair, as is the shared one: clips get the freed slots in the order they started waiting, across requests
    private val permits = Semaphore(MAX_CONCURRENT)
    private val lookups = Semaphore(MAX_LOOKUPS)
    private val lock = Any()
    private val claimed = HashSet<String>() // guarded by lock

    /**
     * Runs [block], a request's way from its arguments to its claim, which blocks a thread on twitch. Clip
     * requests are not limited in number, so without this a burst of them would take every thread there is.
     */
    suspend fun <T> lookup(block: suspend () -> T): T =
        lookups.withPermit { block() }

    /**
     * Claims the [keys] that are not claimed already and returns a ticket for each of them: an empty map
     * when every key is queued already, null when they would take the user past [MAX_PENDING].
     */
    fun claim(keys: Collection<String>): Map<String, Ticket>? {
        synchronized(lock) {
            val fresh = keys.distinct().filterNot { it in claimed }

            if (claimed.size + fresh.size > MAX_PENDING)
                return null

            claimed += fresh

            return fresh.associateWith { Ticket(it) }
        }
    }

    private fun unclaim(key: String) {
        synchronized(lock) {
            claimed -= key
        }
    }

    /** One claimed clip: its place in the queue, then its slot. [close] gives both back, and only once. */
    inner class Ticket internal constructor(private val key: String) : AutoCloseable {

        private val closed = AtomicBoolean()

        @Volatile
        var hasSlot = false
            private set

        /** Takes a free slot if there is one, without waiting. */
        fun tryTakeSlot(): Boolean {
            if (!permits.tryAcquire())
                return false

            hasSlot = total.tryAcquire()

            if (!hasSlot)
                permits.release()

            return hasSlot
        }

        /** Waits for a free slot; cancelling the wait leaves no slot taken. */
        suspend fun awaitSlot() {
            permits.acquire()

            try {
                total.acquire()
            } catch (e: Throwable) {
                permits.release()
                throw e
            }

            hasSlot = true
        }

        override fun close() {
            if (!closed.compareAndSet(false, true))
                return

            // the shared slot first: whoever waits for it already goes before this user's next clip
            if (hasSlot) {
                total.release()
                permits.release()
            }

            unclaim(key)
        }
    }
}
