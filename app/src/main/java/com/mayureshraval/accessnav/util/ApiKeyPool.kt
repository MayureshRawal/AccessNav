package com.mayureshraval.accessnav.util

import java.util.Locale

/**
 * Pure-Kotlin helper for managing multiple on-device Google Maps API keys with
 * automatic failover whenever a key hits server rate-limit / quota errors
 * (HTTP 429, RESOURCE_EXHAUSTED, OVER_QUERY_LIMIT, OverQuotaMapError) or
 * reaches a rider-configured soft daily cap.
 */
object ApiKeyPool {

    data class RotationResult(
        val exhaustedKey: String,
        val nextKey: String?,
        val nextIndex: Int,
        val allExhausted: Boolean,
    )

    fun maskKey(key: String): String {
        val k = key.trim()
        if (k.isEmpty()) return "Empty"
        val tail = if (k.length >= 4) k.takeLast(4) else k
        return "••••$tail"
    }

    /** Parses comma/newline/whitespace-separated keys while preserving order and removing duplicates. */
    fun parseKeys(raw: String): List<String> =
        raw.split('\n', '\r', ',', ';', ' ')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()

    /** Checks HTTP status code and response body for quota/rate-limit exhaustion signals. */
    fun isRateLimitOrQuotaError(httpCode: Int, errorBody: String?): Boolean {
        if (httpCode == 429) return true
        val body = errorBody?.lowercase(Locale.US).orEmpty()
        if (httpCode == 403 || httpCode == 400 || httpCode in 200..299) {
            if (body.contains("resource_exhausted") ||
                body.contains("over_query_limit") ||
                body.contains("overquotamaperror") ||
                body.contains("rate_limit_exceeded") ||
                body.contains("quota exceeded") ||
                body.contains("daily limit") ||
                body.contains("too many requests")
            ) {
                return true
            }
        }
        return false
    }

    /** Returns the next non-exhausted key after [currentKey], wrapping around [keys]. */
    fun findNextAvailable(
        keys: List<String>,
        currentKey: String,
        exhaustedKeysToday: Set<String>,
    ): RotationResult {
        if (keys.isEmpty()) {
            return RotationResult(currentKey, null, 0, allExhausted = true)
        }
        val curIdx = keys.indexOf(currentKey).let { if (it >= 0) it else 0 }
        val updatedExhausted = exhaustedKeysToday + currentKey
        for (offset in 1..keys.size) {
            val idx = (curIdx + offset) % keys.size
            val candidate = keys[idx]
            if (candidate !in updatedExhausted) {
                return RotationResult(
                    exhaustedKey = currentKey,
                    nextKey = candidate,
                    nextIndex = idx,
                    allExhausted = false,
                )
            }
        }
        return RotationResult(
            exhaustedKey = currentKey,
            nextKey = null,
            nextIndex = curIdx,
            allExhausted = true,
        )
    }
}
