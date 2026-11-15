package dev.kn.robot

import java.util.concurrent.ConcurrentHashMap

/** Bounded per-identity sliding window; applies before Discord REST and SQL. */
class AttemptLimiter(private val max: Int = 5, private val window: Long = 60_000) {
    private val windows = ConcurrentHashMap<String, MutableList<Long>>()
    @Synchronized fun allow(id: String, now: Long = System.currentTimeMillis()): Boolean {
        windows.entries.removeIf { (_, times) -> times.lastOrNull()?.let { now - it >= window } != false }
        if (!windows.containsKey(id) && windows.size >= 10_000) return false
        val times = windows.computeIfAbsent(id) { mutableListOf() }
        times.removeIf { now - it >= window }
        if (times.size >= max) return false
        times.add(now); return true
    }
}
