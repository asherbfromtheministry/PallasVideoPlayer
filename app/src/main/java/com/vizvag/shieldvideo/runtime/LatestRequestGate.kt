package com.vizvag.shieldvideo.runtime

import java.util.concurrent.atomic.AtomicLong

/** Small latest-wins primitive for background work that may finish after cancellation. */
class LatestRequestGate {
    private val generation = AtomicLong(0L)

    fun next(): Long = generation.incrementAndGet()

    fun isCurrent(candidate: Long): Boolean = generation.get() == candidate
}
