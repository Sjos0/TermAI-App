package com.example.data.account

import kotlin.math.min
import kotlin.math.pow
import kotlin.random.Random

/**
 * Política de reconexão calma com backoff exponencial e variação aleatória (jitter),
 * substituindo rajadas de /health que causavam HTTP 403/503 na borda (CA-5).
 */
class ReconnectBackoffPolicy(
    private val initialDelayMs: Long = 2_000L,
    private val maxDelayMs: Long = 60_000L,
    private val multiplier: Double = 2.0,
    private val jitterRatio: Double = 0.2,
    private val randomUnit: () -> Double = { Random.nextDouble() }
) {
    private var attempt: Int = 0

    init {
        require(initialDelayMs > 0L) { "initialDelayMs must be positive" }
        require(maxDelayMs >= initialDelayMs) { "maxDelayMs must be >= initialDelayMs" }
        require(multiplier >= 1.0) { "multiplier must be >= 1.0" }
        require(jitterRatio in 0.0..1.0) { "jitterRatio must be in [0.0, 1.0]" }
    }

    fun currentAttempt(): Int = attempt

    fun nextDelayMs(): Long {
        val raw = initialDelayMs.toDouble() * multiplier.pow(attempt.toDouble())
        val capped = min(raw, maxDelayMs.toDouble())
        val unit = randomUnit().coerceIn(0.0, 1.0)
        val jitterOffset = ((unit * 2.0) - 1.0) * jitterRatio * capped
        val finalDelay = (capped + jitterOffset).toLong().coerceIn(initialDelayMs, maxDelayMs)
        attempt += 1
        return finalDelay
    }

    fun reset() {
        attempt = 0
    }
}
