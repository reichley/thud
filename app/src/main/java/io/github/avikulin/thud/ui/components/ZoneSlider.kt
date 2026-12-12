package io.github.avikulin.thud.ui.components

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.util.TypedValue
import android.graphics.RectF
import android.view.MotionEvent
import android.view.View
import androidx.core.content.ContextCompat
import io.github.avikulin.thud.R
import io.github.avikulin.thud.util.VentilationZones
import io.github.avikulin.thud.util.ZoneDividerMath
import java.util.Locale
import kotlin.math.abs

/**
 * Zone boundary slider.
 *
 * HR and Power: 5 zones, 4 dividers, values are % of LTHR or FTP.
 * Minute ventilation: 4 zones, 3 dividers, values are absolute vol/min.
 */
@SuppressLint("ClickableViewAccessibility")
class ZoneSlider(context: Context) : View(context) {

    companion object {
        private const val MIN_PERCENT = 50
        private const val MAX_PERCENT = 120
        private const val MIN_GAP = 3  // Minimum gap between zones in %
        private const val HANDLE_WIDTH_DP = 48f
        private const val HANDLE_HEIGHT_DP = 54f
        private const val BAR_HEIGHT_DP = 30f
        private const val HANDLE_RADIUS_DP = 4f
        private const val TEXT_SIZE_SP = 11f
    }

    /**
     * Mode determines the unit suffix for absolute value display.
     */
    enum class Mode {
        HR,     // 5 zones, % of LTHR, shows "bpm" via the threshold
        POWER,  // 5 zones, % of FTP
        VE      // 4 zones, absolute vol/min
    }

    var mode: Mode = Mode.HR
        set(value) {
            val changed = field != value
            field = value
            if (changed) {
                when (value) {
                    Mode.HR, Mode.POWER -> if (absoluteValues) applyPercentScale()
                    Mode.VE -> applyVeScale()
                }
            }
            invalidate()
        }

    // Threshold value for converting % to absolute (LTHR in bpm or FTP in watts)
    var thresholdValue: Int = 170
        set(value) {
            field = value
            updateCachedZoneValues()
            invalidate()
        }

    private var dividerCount = 4
    private var rangeMin = MIN_PERCENT.toDouble()
    private var rangeMax = MAX_PERCENT.toDouble()
    private var minGap = MIN_GAP.toDouble()
    private var absoluteValues = false

    // Divider positions in the slider's native unit (percent, or vol/min for VE).
    private val dividers = doubleArrayOf(80.0, 88.0, 95.0, 102.0)

    // Colors for each HR/Power zone (same colors for both).
    private val percentZoneColors = intArrayOf(
        ContextCompat.getColor(context, R.color.hr_zone_1),
        ContextCompat.getColor(context, R.color.hr_zone_2),
        ContextCompat.getColor(context, R.color.hr_zone_3),
        ContextCompat.getColor(context, R.color.hr_zone_4),
        ContextCompat.getColor(context, R.color.hr_zone_5)
    )

    // VE zones skip Zone 1 grey: Endurance, VT1, VT2, VO2 Max.
    private val veZoneColors = intArrayOf(
        ContextCompat.getColor(context, VentilationZones.getZoneColorResId(VentilationZones.ZONE_ENDURANCE)),
        ContextCompat.getColor(context, VentilationZones.getZoneColorResId(VentilationZones.ZONE_VT1)),
        ContextCompat.getColor(context, VentilationZones.getZoneColorResId(VentilationZones.ZONE_VT2)),
        ContextCompat.getColor(context, VentilationZones.getZoneColorResId(VentilationZones.ZONE_VO2_MAX))
    )

    // Paints
    private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val handlePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.text_primary)
        textAlign = Paint.Align.CENTER
        textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, TEXT_SIZE_SP, resources.displayMetrics)
    }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.text_primary)
        style = Paint.Style.STROKE
        strokeWidth = 2f
    }

    // Dimensions in pixels
    private val handleWidth = HANDLE_WIDTH_DP * resources.displayMetrics.density
    private val handleHeight = HANDLE_HEIGHT_DP * resources.displayMetrics.density
    private val barHeight = BAR_HEIGHT_DP * resources.displayMetrics.density
    private val handleRadius = HANDLE_RADIUS_DP * resources.displayMetrics.density

    // Layout values
    private var barLeft = 0f
    private var barRight = 0f
    private var barTop = 0f
    private var barBottom = 0f

    // Preallocated rect for handle drawing
    private val handleRect = RectF()

    // Cached zone edges for onDraw: [rangeMin, dividers..., rangeMax]
    private val zoneEdgeValues = DoubleArray(6)

    // Cached handle values for onDraw/findNearestHandle (avoids DoubleArray allocation per frame)
    private val handleValues = DoubleArray(4)

    // Cached per-handle text strings (avoids String.format per frame)
    private val handleTopTexts = Array(4) { "" }
    private val handleBottomTexts = Array(4) { "" }

    private lateinit var veSegmentLabels: Array<String>
    private lateinit var veDividerLabels: Array<String>

    // Dragging state
    private var draggingHandle = -1  // -1 = none, 0..dividerCount-1 = handle index

    // Listener for percent-mode value changes (HR and Power).
    var onZoneChangedListener: ((Double, Double, Double, Double) -> Unit)? = null

    init {
        veSegmentLabels = arrayOf(
            context.getString(R.string.ve_zone_endurance),
            context.getString(R.string.ve_zone_vt1),
            context.getString(R.string.ve_zone_vt2),
            context.getString(R.string.ve_zone_vo2max)
        )
        veDividerLabels = arrayOf(
            context.getString(R.string.ve_zone_vt1),
            context.getString(R.string.ve_zone_vt2),
            context.getString(R.string.ve_divider_vo2max)
        )
        minimumHeight = (handleHeight + 20 * resources.displayMetrics.density).toInt()
        updateCachedZoneValues()
    }

    /**
     * Set zone boundaries as percentages of threshold (zone start values for zones 2-5).
     * HR and Power only.
     */
    fun setZonesPercent(z2Start: Double, z3Start: Double, z4Start: Double, z5Start: Double) {
        val coerced = ZoneDividerMath.coerceAll(
            doubleArrayOf(z2Start, z3Start, z4Start, z5Start),
            MIN_PERCENT.toDouble(),
            MAX_PERCENT.toDouble(),
            MIN_GAP.toDouble()
        )
        for (i in coerced.indices) dividers[i] = coerced[i]
        updateCachedZoneValues()
        invalidate()
    }

    /**
     * Get zone boundaries as percentages (with 1 decimal precision).
     * HR and Power only.
     */
    fun getZonesPercent(): DoubleArray = doubleArrayOf(dividers[0], dividers[1], dividers[2], dividers[3])

    /**
     * Set the three VE thresholds (VT1, VT2, VO2 Max) in vol/min.
     */
    fun setVeThresholds(vt1: Double, vt2: Double, vo2Max: Double) {
        if (!absoluteValues || dividerCount != VentilationZones.DIVIDER_COUNT) {
            applyVeScale()
        }
        val t = VentilationZones.coerceThresholds(vt1, vt2, vo2Max)
        dividers[0] = t.vt1
        dividers[1] = t.vt2
        dividers[2] = t.vo2Max
        updateCachedZoneValues()
        invalidate()
    }

    /** VT1, VT2, VO2 Max in vol/min, already gap-checked. */
    fun getVeThresholds(): DoubleArray {
        val t = VentilationZones.coerceThresholds(dividers[0], dividers[1], dividers[2])
        return doubleArrayOf(t.vt1, t.vt2, t.vo2Max)
    }

    /**
     * Get zone boundaries as absolute values (using current threshold).
     * HR and Power only.
     */
    fun getZonesAbsolute(): IntArray = intArrayOf(
        percentToAbsolute(dividers[0]),
        percentToAbsolute(dividers[1]),
        percentToAbsolute(dividers[2]),
        percentToAbsolute(dividers[3])
    )

    private fun percentToAbsolute(percent: Double): Int = kotlin.math.round(percent * thresholdValue / 100.0).toInt()

    private fun applyPercentScale() {
        absoluteValues = false
        dividerCount = 4
        rangeMin = MIN_PERCENT.toDouble()
        rangeMax = MAX_PERCENT.toDouble()
        minGap = MIN_GAP.toDouble()
        dividers[0] = 80.0
        dividers[1] = 88.0
        dividers[2] = 95.0
        dividers[3] = 102.0
        updateCachedZoneValues()
    }

    private fun applyVeScale() {
        absoluteValues = true
        dividerCount = VentilationZones.DIVIDER_COUNT
        rangeMin = VentilationZones.MIN_VOLUME
        rangeMax = VentilationZones.MAX_VOLUME
        minGap = VentilationZones.MIN_GAP
        val t = VentilationZones.coerceThresholds(
            VentilationZones.DEFAULT_VT1,
            VentilationZones.DEFAULT_VT2,
            VentilationZones.DEFAULT_VO2_MAX
        )
        dividers[0] = t.vt1
        dividers[1] = t.vt2
        dividers[2] = t.vo2Max
        updateCachedZoneValues()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val desiredHeight = (handleHeight + 20 * resources.displayMetrics.density).toInt()
        val height = resolveSize(desiredHeight, heightMeasureSpec)
        setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), height)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        // Calculate bar bounds (leave room for handles on edges)
        val padding = handleWidth / 2
        barLeft = padding
        barRight = w - padding
        barTop = (h - barHeight) / 2
        barBottom = barTop + barHeight
    }

    private fun valueToX(value: Double): Float {
        val span = (rangeMax - rangeMin).coerceAtLeast(1.0)
        val ratio = ((value - rangeMin) / span).toFloat()
        return barLeft + ratio * (barRight - barLeft)
    }

    /**
     * Convert x position to percentage, snapping to nearest integer absolute values (BPM/watts).
     * Returns percentage with 1 decimal precision.
     */
    private fun xToPercent(x: Float): Double {
        val ratio = (x - barLeft) / (barRight - barLeft)
        val rawPercent = MIN_PERCENT + ratio * (MAX_PERCENT - MIN_PERCENT)

        // Convert to absolute, round to nearest integer, convert back to percent with 1 decimal
        val rawAbsolute = rawPercent * thresholdValue / 100.0
        val roundedAbsolute = kotlin.math.round(rawAbsolute).toInt()
        val precisePercent = roundedAbsolute * 100.0 / thresholdValue

        // Round to 1 decimal place
        return (precisePercent * 10).toInt() / 10.0
    }

    /** Snap a touch on the VE slider to a whole vol/min value. */
    private fun xToVolume(x: Float): Double {
        val width = (barRight - barLeft).coerceAtLeast(1f)
        val ratio = ((x - barLeft) / width).coerceIn(0f, 1f)
        val raw = rangeMin + ratio * (rangeMax - rangeMin)
        return kotlin.math.round(raw).toDouble()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)

        val colors = if (absoluteValues) veZoneColors else percentZoneColors
        val segments = dividerCount + 1
        for (i in 0 until segments) {
            val left = valueToX(zoneEdgeValues[i])
            val right = valueToX(zoneEdgeValues[i + 1])
            barPaint.color = colors[i]
            canvas.drawRect(left, barTop, right, barBottom, barPaint)
            if (absoluteValues) {
                drawSegmentLabel(canvas, left, right, veSegmentLabels[i])
            }
        }

        // Draw bar border
        canvas.drawRect(barLeft, barTop, barRight, barBottom, borderPaint)

        // Draw handles (each handle is colored by the zone it starts)
        for (i in 0 until dividerCount) {
            drawHandle(canvas, i, colors[i + 1])
        }
    }

    /**
     * Zone name centered in the segment, when the segment is wider than the
     * handles that overlap its ends.
     */
    private fun drawSegmentLabel(canvas: Canvas, left: Float, right: Float, label: String) {
        val textWidth = textPaint.measureText(label)
        if (right - left < textWidth + handleWidth) return
        val centerY = (barTop + barBottom) / 2f
        val baseline = centerY - (textPaint.descent() + textPaint.ascent()) / 2f
        canvas.drawText(label, (left + right) / 2f, baseline, textPaint)
    }

    private fun drawHandle(canvas: Canvas, handleIndex: Int, color: Int) {
        val x = valueToX(handleValues[handleIndex])
        val handleLeft = x - handleWidth / 2
        val handleRight = x + handleWidth / 2
        val handleTop = barTop - 5 * resources.displayMetrics.density
        val handleBottom = barBottom + 5 * resources.displayMetrics.density

        // Draw handle background
        handlePaint.color = color
        handleRect.set(handleLeft, handleTop, handleRight, handleBottom)
        canvas.drawRoundRect(handleRect, handleRadius, handleRadius, handlePaint)

        // Draw handle border
        canvas.drawRoundRect(handleRect, handleRadius, handleRadius, borderPaint)

        // Percent mode: "85.3%" over the absolute BPM/watts.
        // VE mode: "VT1" over the vol/min threshold.
        val lineHeight = textPaint.textSize * 1.2f
        val centerY = handleTop + (handleBottom - handleTop) / 2

        canvas.drawText(handleTopTexts[handleIndex], x, centerY - lineHeight / 4, textPaint)
        canvas.drawText(handleBottomTexts[handleIndex], x, centerY + lineHeight * 0.7f, textPaint)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.action) {
            MotionEvent.ACTION_DOWN -> {
                draggingHandle = findNearestHandle(event.x, event.y)
                if (draggingHandle >= 0) {
                    parent?.requestDisallowInterceptTouchEvent(true)
                    return true
                }
            }
            MotionEvent.ACTION_MOVE -> {
                if (draggingHandle >= 0) {
                    val newValue = if (absoluteValues) xToVolume(event.x) else xToPercent(event.x)
                    updateHandleValue(draggingHandle, newValue)
                    invalidate()
                    return true
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (draggingHandle >= 0) {
                    draggingHandle = -1
                    if (!absoluteValues) {
                        onZoneChangedListener?.invoke(dividers[0], dividers[1], dividers[2], dividers[3])
                    }
                    parent?.requestDisallowInterceptTouchEvent(false)
                    return true
                }
            }
        }
        return super.onTouchEvent(event)
    }

    private fun findNearestHandle(x: Float, y: Float): Int {
        // Check if touch is within vertical range of handles
        val handleTop = barTop - 10 * resources.displayMetrics.density
        val handleBottom = barBottom + 10 * resources.displayMetrics.density
        if (y < handleTop || y > handleBottom) return -1

        var nearestIndex = -1
        var nearestDist = Float.MAX_VALUE

        for (i in 0 until dividerCount) {
            val handleX = valueToX(handleValues[i])
            val dist = abs(x - handleX)
            if (dist < handleWidth && dist < nearestDist) {
                nearestDist = dist
                nearestIndex = i
            }
        }

        return nearestIndex
    }

    private fun updateHandleValue(index: Int, newValue: Double) {
        if (index !in 0 until dividerCount) return
        dividers[index] = ZoneDividerMath.clampHandle(
            index, newValue, dividers, dividerCount, rangeMin, rangeMax, minGap
        )
        updateCachedZoneValues()
    }

    private fun updateCachedZoneValues() {
        zoneEdgeValues[0] = rangeMin
        for (i in 0 until dividerCount) {
            zoneEdgeValues[i + 1] = dividers[i]
            handleValues[i] = dividers[i]
            if (absoluteValues) {
                handleTopTexts[i] = veDividerLabels[i]
                handleBottomTexts[i] = dividers[i].toInt().toString()
            } else {
                val p = dividers[i]
                handleTopTexts[i] = if (p == p.toInt().toDouble()) "${p.toInt()}%" else String.format(Locale.US, "%.1f%%", p)
                handleBottomTexts[i] = percentToAbsolute(p).toString()
            }
        }
        zoneEdgeValues[dividerCount + 1] = rangeMax
    }
}
