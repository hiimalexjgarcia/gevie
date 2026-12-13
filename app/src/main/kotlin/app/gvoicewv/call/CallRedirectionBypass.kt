package app.gvoicewv.call

/**
 * Thread-safe, one-shot bypass token keyed by normalized phone number so choosing "Use carrier"
 * in [CallRedirectionPromptActivity] lets the subsequent system call pass through unmodified
 * without looping back into Gevie.
 */
internal object CallRedirectionBypass {
    internal const val DEFAULT_TTL_MS = 15_000L

    private data class BypassEntry(
        val normalizedNumber: String,
        val expiresAtMs: Long,
    )

    private val lock = Any()
    private var entry: BypassEntry? = null

    fun recordBypass(
        rawNumber: String,
        nowMs: Long = System.currentTimeMillis(),
        ttlMs: Long = DEFAULT_TTL_MS,
    ) {
        val normalized = CallRedirectionPolicy.normalizeNumber(rawNumber)
        if (normalized.isEmpty()) return
        synchronized(lock) {
            entry = BypassEntry(
                normalizedNumber = normalized,
                expiresAtMs = nowMs + ttlMs,
            )
        }
    }

    fun consumeIfMatches(
        rawNumber: String,
        nowMs: Long = System.currentTimeMillis(),
    ): Boolean {
        val normalized = CallRedirectionPolicy.normalizeNumber(rawNumber)
        if (normalized.isEmpty()) return false
        synchronized(lock) {
            val current = entry ?: return false
            if (nowMs > current.expiresAtMs) {
                entry = null
                return false
            }
            if (current.normalizedNumber == normalized) {
                entry = null
                return true
            }
            return false
        }
    }

    internal fun clear() {
        synchronized(lock) {
            entry = null
        }
    }
}
