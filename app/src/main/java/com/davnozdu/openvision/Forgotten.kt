package com.davnozdu.openvision

/** Talks that were deleted, perhaps while they still go on: nothing of them is written again, and what is said next begins a new one. */
object Forgotten {
    private val talks = HashSet<Long>()
    private var upTo = 0L

    @Synchronized fun add(startedAt: Long) { talks += startedAt }
    @Synchronized fun all(now: Long = System.currentTimeMillis()) { upTo = now }
    @Synchronized fun has(startedAt: Long) = startedAt <= upTo || startedAt in talks
}
