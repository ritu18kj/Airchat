package com.aetherweb.app.hybrid

import java.util.concurrent.ConcurrentHashMap

/**
 * Pure-Kotlin per-IP sliding-window rate limiter to stop brute-force guessing
 * against AirChat's 6-digit Open Portal Room PIN (`/api/unlock`).
 */
class PinRateLimiter(
    private val maxAttempts: Int = 6,
    private val windowMs: Long = 60_000L
) {
    private val failures = ConcurrentHashMap<String, MutableList<Long>>()

    fun isBlocked(clientKey: String, nowMs: Long = System.currentTimeMillis()): Boolean {
        val list = failures[clientKey] ?: return false
        synchronized(list) {
            prune(list, nowMs)
            return list.size >= maxAttempts
        }
    }

    fun recordFailure(clientKey: String, nowMs: Long = System.currentTimeMillis()): Boolean {
        val list = failures.getOrPut(clientKey) { ArrayList() }
        synchronized(list) {
            prune(list, nowMs)
            list.add(nowMs)
            return list.size >= maxAttempts
        }
    }

    fun recordSuccess(clientKey: String) {
        failures.remove(clientKey)
    }

    fun remainingAttempts(clientKey: String, nowMs: Long = System.currentTimeMillis()): Int {
        val list = failures[clientKey] ?: return maxAttempts
        synchronized(list) {
            prune(list, nowMs)
            return (maxAttempts - list.size).coerceAtLeast(0)
        }
    }

    private fun prune(list: MutableList<Long>, nowMs: Long) {
        list.removeAll { nowMs - it > windowMs }
    }
}
