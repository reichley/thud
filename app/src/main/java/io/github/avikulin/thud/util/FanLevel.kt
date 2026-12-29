package io.github.avikulin.thud.util

/**
 * Console fan levels from GlassOS [com.ifit.glassos.settings.FanState].
 *
 * Physical +/- buttons step OFF → LOW → MEDIUM → HIGH and wrap.
 * AUTO is reported by some consoles; +/- leaves AUTO onto that same cycle.
 */
object FanLevel {
    const val OFF = 0
    const val LOW = 1
    const val MEDIUM = 2
    const val HIGH = 3
    const val AUTO = 4
    const val UNKNOWN = 5

    fun stepUp(current: Int): Int = when (normalize(current)) {
        OFF -> LOW
        LOW -> MEDIUM
        MEDIUM -> HIGH
        HIGH -> OFF
        AUTO -> OFF
        else -> LOW
    }

    fun stepDown(current: Int): Int = when (normalize(current)) {
        OFF -> HIGH
        HIGH -> MEDIUM
        MEDIUM -> LOW
        LOW -> OFF
        AUTO -> HIGH
        else -> HIGH
    }

    fun isCommandable(level: Int): Boolean = level in OFF..AUTO

    private fun normalize(level: Int): Int =
        if (level in OFF..UNKNOWN) level else UNKNOWN
}
