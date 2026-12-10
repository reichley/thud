package io.github.avikulin.thud.util

/**
 * Maps between the console's incline and the incline tHUD shows and commands.
 *
 * The historical default subtracted 1% so that 1% on the belt was treated as flat
 * outdoor running (no air resistance): the HUD showed console% − 1, and a command
 * of X% sent X% + 1 to GlassOS. Flat belt (0%) therefore read as −1%.
 *
 * The default is now 0, so display and commands match the console 1:1.
 * A non-zero [adjustment] is still honored: it is the console incline treated as 0%.
 */
object InclineMapping {
    /** Previous built-in default. Existing installs that still have this value migrate to 0. */
    const val LEGACY_DEFAULT_ADJUSTMENT = 1.0

    /** Console incline is shown and commanded unchanged. */
    const val DEFAULT_ADJUSTMENT = 0.0

    /** Console percent → value stored and shown. */
    fun toEffective(consolePercent: Double, adjustment: Double): Double =
        consolePercent - adjustment

    /** Shown/commanded percent → value sent to GlassOS. */
    fun toConsole(effectivePercent: Double, adjustment: Double): Double =
        effectivePercent + adjustment

    /**
     * Keep a GlassOS incline command inside the console's reported range.
     * In-range values are returned unchanged.
     */
    fun clampToConsole(consolePercent: Double, minConsole: Double, maxConsole: Double): Double {
        val lo = minOf(minConsole, maxConsole)
        val hi = maxOf(minConsole, maxConsole)
        return when {
            consolePercent < lo -> lo
            consolePercent > hi -> hi
            else -> consolePercent
        }
    }

    /**
     * One-time migration of a stored adjustment. The old default of 1% becomes 0.
     * Any other stored value is a deliberate user setting and is kept.
     */
    fun migrateStoredAdjustment(stored: Double): Double =
        if (stored == LEGACY_DEFAULT_ADJUSTMENT) DEFAULT_ADJUSTMENT else stored
}
