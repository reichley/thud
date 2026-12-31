package io.github.avikulin.thud.service

/**
 * Temporary hide-all timeout. Stored as whole seconds.
 * Default 8s is long enough to tap a streaming control, short enough that
 * tHUD comes back before the next workout glance.
 */
object HudMinimizeTimeout {
    const val DEFAULT_SECONDS = 8
    const val MIN_SECONDS = 3
    const val MAX_SECONDS = 15

    fun clamp(seconds: Int): Int = seconds.coerceIn(MIN_SECONDS, MAX_SECONDS)

    /**
     * Parse a typed settings value. Blank, non-integer, and out-of-range
     * text is rejected so a typo cannot hide the HUD for a surprising time.
     */
    fun parse(text: String): Int? {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return null
        val value = trimmed.toIntOrNull() ?: return null
        if (value < MIN_SECONDS || value > MAX_SECONDS) return null
        return value
    }
}
