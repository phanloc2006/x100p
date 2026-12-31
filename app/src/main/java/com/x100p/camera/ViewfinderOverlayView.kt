package com.x100p.camera

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.view.View
import android.view.animation.DecelerateInterpolator
import java.util.Locale
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

enum class FrameBorderStyle {
    CORNERS,   // Style A (Leica) & C (Familiar): 4 clean corner L-brackets only
    HAIRLINE   // Style B (Hasselblad): 1dp subtle hairline border + edge scale ticks
}

/**
 * Full-screen overlay on top of the OpenGL viewfinder (v2.2):
 *  - Exclusive frame style: either 4 corner L-brackets OR hairline + ticks (never both)
 *  - Auto-suppresses 3x3 grid & leveler for 1.5s while focusing / dragging EV / locking AF-AE
 *  - Clamped focus reticle + Sun EV slider (shown ONLY while dragging EV or when EV != 0)
 *  - Compact AF/AE lock badge ("AE/AF L" or "AE L")
 *  - Transient centered mode-switch banner (0.8s fade)
 */
class ViewfinderOverlayView(ctx: Context) : View(ctx) {
    private val density = resources.displayMetrics.density

    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0x50FFFFFF
        strokeWidth = 1f * density
        style = Paint.Style.STROKE
    }

    private val frameBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0x5EFFFFFF
        strokeWidth = 1f * density
        style = Paint.Style.STROKE
    }

    private val cornerTickPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xCCFFFFFF.toInt()
        strokeWidth = 1.7f * density
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }

    private val focusPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFE5A93B.toInt()
        strokeWidth = 1.8f * density
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        setShadowLayer(2.5f * density, 0f, 1f * density, 0x99000000.toInt())
    }

    private val sunPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFFFCA3A.toInt()
        strokeWidth = 1.6f * density
        style = Paint.Style.FILL_AND_STROKE
        strokeCap = Paint.Cap.ROUND
        setShadowLayer(2.5f * density, 0f, 1f * density, 0xAA000000.toInt())
    }

    private val railPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xCCFFFFFF.toInt()
        strokeWidth = 1.5f * density
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        setShadowLayer(2f * density, 0f, 1f * density, 0x99000000.toInt())
    }

    private val badgeBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xCC101218.toInt()
        style = Paint.Style.FILL
    }
    private val badgeStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFE5A93B.toInt()
        strokeWidth = 1f * density
        style = Paint.Style.STROKE
    }
    private val badgeTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFFFCA3A.toInt()
        textSize = 10f * density
        typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        textAlign = Paint.Align.CENTER
    }

    private val modeBannerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = 20f * density
        typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        textAlign = Paint.Align.CENTER
        setShadowLayer(6f * density, 0f, 2f * density, 0xCC000000.toInt())
    }

    private val levelRefPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0x77FFFFFF
        strokeWidth = 1.4f * density
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }

    private val levelActivePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        strokeWidth = 2.0f * density
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        setShadowLayer(3f * density, 0f, 1f * density, 0xAA000000.toInt())
    }

    private val timerBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xAA0C0E14.toInt()
        style = Paint.Style.FILL
    }
    private val timerRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFE5A93B.toInt()
        strokeWidth = 2.5f * density
        style = Paint.Style.STROKE
    }
    private val timerTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = 36f * density
        typeface = Typeface.DEFAULT_BOLD
        textAlign = Paint.Align.CENTER
    }

    private val flashPaint = Paint().apply {
        color = Color.BLACK
        alpha = 0
    }

    // v2.6 Cinema Video Monitor paints (Tally Border, REC Pill, False Color Legend)
    private val tallyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFE53935.toInt()
        strokeWidth = 2.6f * density
        style = Paint.Style.STROKE
    }
    private val recPillBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xCC101218.toInt()
        style = Paint.Style.FILL
    }
    private val recDotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFFF3B30.toInt()
        style = Paint.Style.FILL
    }
    private val recTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = 10.5f * density
        typeface = Typeface.MONOSPACE
        textAlign = Paint.Align.LEFT
    }
    private val fcSwatchPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val fcLabelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = 8.5f * density
        typeface = Typeface.DEFAULT_BOLD
        textAlign = Paint.Align.LEFT
    }

    private val frameRect = RectF()
    private val pillRect = RectF()
    private var showFrameBorder = false
    private var accentColor = 0xFFE5A93B.toInt()

    var frameBorderStyle: FrameBorderStyle = FrameBorderStyle.CORNERS
        set(value) {
            field = value
            invalidate()
        }

    var showGrid: Boolean = false
        set(value) {
            field = value
            invalidate()
        }

    var showLeveler: Boolean = false
        set(value) {
            field = value
            invalidate()
        }

    var showFalseColorLegend: Boolean = false
        set(value) {
            field = value
            invalidate()
        }

    var isRecordingVideo: Boolean = false
        set(value) {
            field = value
            invalidate()
        }

    private var recElapsedSec: Int = 0
    private var recBytesWritten: Long = 0L
    private var recInfoTag: String = ""

    fun updateRecordingStatus(recording: Boolean, elapsedSec: Int, bytesWritten: Long, infoTag: String) {
        isRecordingVideo = recording
        recElapsedSec = elapsedSec
        recBytesWritten = bytesWritten
        recInfoTag = infoTag
        invalidate()
    }

    private var rollDeg: Float = 0f
    private var pitchDeg: Float = 0f

    var countdownSec: Int = 0
        set(value) {
            field = value
            invalidate()
        }

    // Focus + Exposure Sun Slider + AF/AE Lock state
    private var focusX = -1f
    private var focusY = -1f
    private var focusVisible = false
    private var focusConverged = false
    private var afAeLocked = false
    private var lockBadgeText = "AE/AF L"
    private var evNorm = 0f
    private var evVal = 0f
    private var evDragging = false
    private var focusScale = 1f
    private var focusAlphaFactor = 1f
    private var scaleAnim: ValueAnimator? = null

    // Suppress grid & leveler temporarily while interacting with focus/EV (Section 1.1)
    private var auxSuppressed = false
    private val restoreAuxRunnable = Runnable {
        if (!evDragging) {
            auxSuppressed = false
            invalidate()
        }
    }

    // Transient center mode banner (0.8s)
    private var modeBannerText: String? = null
    private val hideModeBannerRunnable = Runnable {
        modeBannerText = null
        invalidate()
    }

    val isFocusWidgetActive: Boolean
        get() = focusVisible

    val isAfAeLockShowing: Boolean
        get() = focusVisible && afAeLocked

    private val dimFocusRunnable = Runnable {
        if (focusVisible && !evDragging) {
            focusAlphaFactor = if (afAeLocked) 0.68f else 0.50f
            invalidate()
        }
    }

    private val hideFocusRunnable = Runnable {
        if (!afAeLocked && !evDragging) {
            focusVisible = false
            auxSuppressed = false
            invalidate()
        }
    }

    private val clearFlash = Runnable {
        flashPaint.alpha = 0
        invalidate()
    }

    fun setAccentColor(color: Int) {
        accentColor = color
        timerRingPaint.color = color
        invalidate()
    }

    fun updateLevelAngles(roll: Float, pitch: Float) {
        if (!showLeveler) return
        if (abs(roll - rollDeg) > 0.12f || abs(pitch - pitchDeg) > 0.25f) {
            rollDeg = roll
            pitchDeg = pitch
            postInvalidateOnAnimation()
        }
    }

    fun setCaptureFrame(rect: RectF, showBorder: Boolean) {
        frameRect.set(rect)
        showFrameBorder = showBorder
        invalidate()
    }

    fun showModeBanner(label: String) {
        removeCallbacks(hideModeBannerRunnable)
        modeBannerText = label
        invalidate()
        postDelayed(hideModeBannerRunnable, 820L)
    }

    private fun suppressAuxTemporarily() {
        removeCallbacks(restoreAuxRunnable)
        auxSuppressed = true
        postDelayed(restoreAuxRunnable, 1500L)
    }

    fun showFocusAt(
        x: Float,
        y: Float,
        locked: Boolean,
        lockLabel: String = "AE/AF L",
        initialEvNorm: Float = 0f,
        initialEvVal: Float = 0f
    ) {
        removeCallbacks(dimFocusRunnable)
        removeCallbacks(hideFocusRunnable)
        focusX = x
        focusY = y
        focusVisible = true
        focusConverged = false
        afAeLocked = locked
        lockBadgeText = lockLabel
        evNorm = initialEvNorm.coerceIn(-1f, 1f)
        evVal = initialEvVal
        evDragging = false
        focusAlphaFactor = 1f
        suppressAuxTemporarily()

        scaleAnim?.cancel()
        val startScale = if (locked) 1.36f else 1.24f
        scaleAnim = ValueAnimator.ofFloat(startScale, 1.0f).apply {
            duration = if (locked) 220L else 170L
            interpolator = DecelerateInterpolator()
            addUpdateListener {
                focusScale = it.animatedValue as Float
                invalidate()
            }
            start()
        }

        postDelayed(dimFocusRunnable, 1900L)
        if (!locked) {
            postDelayed(hideFocusRunnable, 4600L)
        }
        invalidate()
    }

    fun updateFocusExposure(norm: Float, evValue: Float, dragging: Boolean) {
        if (!focusVisible) return
        evNorm = norm.coerceIn(-1f, 1f)
        evVal = evValue
        evDragging = dragging
        focusAlphaFactor = 1f
        removeCallbacks(dimFocusRunnable)
        removeCallbacks(hideFocusRunnable)
        if (dragging) {
            removeCallbacks(restoreAuxRunnable)
            auxSuppressed = true
        } else {
            suppressAuxTemporarily()
            postDelayed(dimFocusRunnable, 1800L)
            if (!afAeLocked) {
                postDelayed(hideFocusRunnable, 4400L)
            }
        }
        invalidate()
    }

    fun clearFocusAndLock() {
        removeCallbacks(dimFocusRunnable)
        removeCallbacks(hideFocusRunnable)
        removeCallbacks(restoreAuxRunnable)
        afAeLocked = false
        focusVisible = false
        evDragging = false
        auxSuppressed = false
        invalidate()
    }

    fun markFocusResult(locked: Boolean) {
        if (!focusVisible) return
        focusConverged = locked
        invalidate()
    }

    fun triggerShutterBlink() {
        removeCallbacks(clearFlash)
        flashPaint.alpha = 180
        invalidate()
        postDelayed(clearFlash, 90L)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val l = if (frameRect.width() > 1f) frameRect.left else 0f
        val t = if (frameRect.height() > 1f) frameRect.top else 0f
        val r = if (frameRect.width() > 1f) frameRect.right else width.toFloat()
        val b = if (frameRect.height() > 1f) frameRect.bottom else height.toFloat()
        val fw = r - l
        val fh = b - t
        val cx = l + fw * 0.5f
        val cy = t + fh * 0.5f

        if (showGrid && !auxSuppressed) {
            canvas.drawLine(l + fw / 3f, t, l + fw / 3f, b, gridPaint)
            canvas.drawLine(l + fw * 2f / 3f, t, l + fw * 2f / 3f, b, gridPaint)
            canvas.drawLine(l, t + fh / 3f, r, t + fh / 3f, gridPaint)
            canvas.drawLine(l, t + fh * 2f / 3f, r, t + fh * 2f / 3f, gridPaint)
        }

        if (showFrameBorder) {
            val inset = 0.5f * density
            if (frameBorderStyle == FrameBorderStyle.CORNERS) {
                // Only 4 clean L-brackets (Leica & Familiar styles)
                val tick = 14f * density
                canvas.drawLine(l + inset, t + inset, l + inset + tick, t + inset, cornerTickPaint)
                canvas.drawLine(l + inset, t + inset, l + inset, t + inset + tick, cornerTickPaint)
                canvas.drawLine(r - inset, t + inset, r - inset - tick, t + inset, cornerTickPaint)
                canvas.drawLine(r - inset, t + inset, r - inset, t + inset + tick, cornerTickPaint)
                canvas.drawLine(l + inset, b - inset, l + inset + tick, b - inset, cornerTickPaint)
                canvas.drawLine(l + inset, b - inset, l + inset, b - inset - tick, cornerTickPaint)
                canvas.drawLine(r - inset, b - inset, r - inset - tick, b - inset, cornerTickPaint)
                canvas.drawLine(r - inset, b - inset, r - inset, b - inset - tick, cornerTickPaint)
            } else {
                // Hairline border + subtle center graduation ticks (Hasselblad Pro style)
                canvas.drawRect(l + inset, t + inset, r - inset, b - inset, frameBorderPaint)
                val mk = 5f * density
                canvas.drawLine(cx, t + inset, cx, t + inset + mk, frameBorderPaint)
                canvas.drawLine(cx, b - inset, cx, b - inset - mk, frameBorderPaint)
                canvas.drawLine(l + inset, cy, l + inset + mk, cy, frameBorderPaint)
                canvas.drawLine(r - inset, cy, r - inset - mk, cy, frameBorderPaint)
            }
        }

        if (showLeveler && !auxSuppressed) {
            drawElectronicLeveler(canvas, cx, cy)
        }

        if (focusVisible && focusX >= 0f && focusY >= 0f) {
            drawFocusAndExposureWidget(canvas, l, t, r, b)
        }

        modeBannerText?.let { title ->
            val fm = modeBannerPaint.fontMetrics
            canvas.drawText(title, cx, cy - (fm.ascent + fm.descent) * 0.5f, modeBannerPaint)
        }

        if (countdownSec > 0) {
            val rad = 38f * density
            canvas.drawCircle(cx, cy, rad, timerBgPaint)
            canvas.drawCircle(cx, cy, rad, timerRingPaint)
            val fm = timerTextPaint.fontMetrics
            val ty = cy - (fm.ascent + fm.descent) * 0.5f
            canvas.drawText(countdownSec.toString(), cx, ty, timerTextPaint)
        }

        if (isRecordingVideo) {
            val ti = 1.3f * density
            canvas.drawRect(l + ti, t + ti, r - ti, b - ti, tallyPaint)
            drawRecordingBadge(canvas, cx, t + 10f * density)
        }

        if (showFalseColorLegend) {
            drawFalseColorLegend(canvas, l + 8f * density, b - 10f * density)
        }

        if (flashPaint.alpha > 0) {
            canvas.drawRect(l, t, r, b, flashPaint)
        }
    }

    private fun drawRecordingBadge(canvas: Canvas, cx: Float, topY: Float) {
        val min = recElapsedSec / 60
        val sec = recElapsedSec % 60
        val mb = recBytesWritten / (1024f * 1024f)
        val mbTxt = if (mb >= 0.1f) String.format(Locale.US, " • %.1fMB", mb) else ""
        val tagPart = if (recInfoTag.isNotBlank()) " • $recInfoTag" else ""
        val label = String.format(Locale.US, "%02d:%02d%s%s", min, sec, tagPart, mbTxt)

        val textW = recTextPaint.measureText(label)
        val dotR = 4f * density
        val padH = 10f * density
        val pillH = 22f * density
        val pillW = padH * 2f + dotR * 2f + 6f * density + textW
        pillRect.set(cx - pillW * 0.5f, topY, cx + pillW * 0.5f, topY + pillH)
        canvas.drawRoundRect(pillRect, pillH * 0.5f, pillH * 0.5f, recPillBgPaint)

        // Pulsing red REC dot
        recDotPaint.alpha = if ((recElapsedSec % 2) == 0) 255 else 155
        canvas.drawCircle(pillRect.left + padH + dotR, pillRect.centerY(), dotR, recDotPaint)

        val fm = recTextPaint.fontMetrics
        val ty = pillRect.centerY() - (fm.ascent + fm.descent) * 0.5f
        canvas.drawText(label, pillRect.left + padH + dotR * 2f + 6f * density, ty, recTextPaint)
    }

    private fun drawFalseColorLegend(canvas: Canvas, leftX: Float, bottomY: Float) {
        val items = arrayOf(
            0xFF5E2BFF.toInt() to "Đen",
            0xFF2979FF.toInt() to "Tối",
            0xFF2ECC71.toInt() to "18%",
            0xFFFF80AB.toInt() to "Da",
            0xFFFFD600.toInt() to "Cao",
            0xFFFF1744.toInt() to "Cháy"
        )
        val pillH = 18f * density
        val dotR = 3.5f * density
        val gap = 6f * density
        var totalW = 8f * density
        for ((_, txt) in items) {
            totalW += dotR * 2f + 3f * density + fcLabelPaint.measureText(txt) + gap
        }
        pillRect.set(leftX, bottomY - pillH, leftX + totalW, bottomY)
        canvas.drawRoundRect(pillRect, 9f * density, 9f * density, recPillBgPaint)
        var x = leftX + 6f * density
        val cy = pillRect.centerY()
        val fm = fcLabelPaint.fontMetrics
        val ty = cy - (fm.ascent + fm.descent) * 0.5f
        for ((col, txt) in items) {
            fcSwatchPaint.color = col
            canvas.drawCircle(x + dotR, cy, dotR, fcSwatchPaint)
            x += dotR * 2f + 3f * density
            canvas.drawText(txt, x, ty, fcLabelPaint)
            x += fcLabelPaint.measureText(txt) + gap
        }
    }

    private fun drawFocusAndExposureWidget(canvas: Canvas, fl: Float, ft: Float, fr: Float, fb: Float) {
        val alphaInt = (255 * focusAlphaFactor).toInt().coerceIn(80, 255)
        val baseColor = when {
            afAeLocked -> 0xFFFFB830.toInt()
            focusConverged -> accentColor
            else -> Color.WHITE
        }
        focusPaint.color = baseColor
        focusPaint.alpha = alphaInt

        val baseHalf = 27f * density
        val rad = baseHalf * focusScale
        val margin = baseHalf + 6f * density
        val fx = focusX.coerceIn((fl + margin).coerceAtMost((fl + fr) * 0.5f), (fr - margin).coerceAtLeast((fl + fr) * 0.5f))
        val fy = focusY.coerceIn((ft + margin).coerceAtMost((ft + fb) * 0.5f), (fb - margin).coerceAtLeast((ft + fb) * 0.5f))

        // Rounded focus box + inward center ticks (all anchored strictly to clamped fx, fy)
        val cornerRad = 5f * density
        pillRect.set(fx - rad, fy - rad, fx + rad, fy + rad)
        canvas.drawRoundRect(pillRect, cornerRad, cornerRad, focusPaint)

        val tick = 5.5f * density
        canvas.drawLine(fx - rad, fy, fx - rad + tick, fy, focusPaint)
        canvas.drawLine(fx + rad - tick, fy, fx + rad, fy, focusPaint)
        canvas.drawLine(fx, fy - rad, fx, fy - rad + tick, focusPaint)
        canvas.drawLine(fx, fy + rad - tick, fx, fy + rad, focusPaint)

        if (afAeLocked) {
            val inOff = 4.5f * density
            val arm = 8f * density
            val il = fx - rad + inOff
            val it = fy - rad + inOff
            val ir = fx + rad - inOff
            val ib = fy + rad - inOff
            canvas.drawLine(il, it, il + arm, it, focusPaint)
            canvas.drawLine(il, it, il, it + arm, focusPaint)
            canvas.drawLine(ir, it, ir - arm, it, focusPaint)
            canvas.drawLine(ir, it, ir, it + arm, focusPaint)
            canvas.drawLine(il, ib, il + arm, ib, focusPaint)
            canvas.drawLine(il, ib, il, ib - arm, focusPaint)
            canvas.drawLine(ir, ib, ir - arm, ib, focusPaint)
            canvas.drawLine(ir, ib, ir, ib - arm, focusPaint)
        }

        // Section 1.1: Sun Exposure Slider ONLY appears when dragging EV or EV != 0
        val showEvSlider = evDragging || abs(evVal) >= 0.08f
        if (showEvSlider) {
            val railOffset = baseHalf + 18f * density
            val placeOnLeft = (fx + railOffset + 14f * density) > fr
            val railX = if (placeOnLeft) fx - railOffset else fx + railOffset
            val railHalfH = (42f * density).coerceAtMost(((fb - ft) * 0.42f).coerceAtLeast(18f * density))
            val railCy = fy.coerceIn(
                (ft + railHalfH + 6f * density).coerceAtMost((ft + fb) * 0.5f),
                (fb - railHalfH - 6f * density).coerceAtLeast((ft + fb) * 0.5f)
            )
            val railTop = railCy - railHalfH
            val railBot = railCy + railHalfH
            val sunY = (railCy - evNorm * (railHalfH - 6f * density)).coerceIn(railTop + 4f * density, railBot - 4f * density)
            val sunGap = 10.5f * density

            railPaint.color = if (afAeLocked) 0xFFFFB830.toInt() else 0xFFE8ECF2.toInt()
            railPaint.alpha = alphaInt
            if (sunY - sunGap > railTop + 2f * density) {
                canvas.drawLine(railX, railTop, railX, sunY - sunGap, railPaint)
            }
            if (sunY + sunGap < railBot - 2f * density) {
                canvas.drawLine(railX, sunY + sunGap, railX, railBot, railPaint)
            }

            sunPaint.color = if (afAeLocked) 0xFFFFB830.toInt() else 0xFFFFCA3A.toInt()
            sunPaint.alpha = alphaInt
            sunPaint.style = Paint.Style.FILL
            canvas.drawCircle(railX, sunY, 3.2f * density, sunPaint)
            sunPaint.style = Paint.Style.STROKE
            val rayIn = 5.2f * density
            val rayOut = 7.8f * density
            for (i in 0 until 8) {
                val ang = i * (Math.PI / 4.0)
                val cs = cos(ang).toFloat()
                val sn = sin(ang).toFloat()
                canvas.drawLine(railX + cs * rayIn, sunY + sn * rayIn, railX + cs * rayOut, sunY + sn * rayOut, sunPaint)
            }
        }

        // Compact Lock Badge ("AE/AF L") & EV tag
        val badgeLabel = when {
            afAeLocked && showEvSlider -> String.format(Locale.US, "%s  %+.1f", lockBadgeText, evVal)
            afAeLocked -> lockBadgeText
            showEvSlider -> String.format(Locale.US, "%+.1f EV", evVal)
            else -> null
        }
        if (badgeLabel != null) {
            badgeTextPaint.color = if (afAeLocked) 0xFFFFB830.toInt() else 0xFFFFCA3A.toInt()
            badgeTextPaint.alpha = alphaInt
            badgeStrokePaint.color = badgeTextPaint.color
            badgeStrokePaint.alpha = (alphaInt * 0.7f).toInt()
            badgeBgPaint.alpha = (205 * focusAlphaFactor).toInt().coerceIn(115, 220)

            val tw = badgeTextPaint.measureText(badgeLabel)
            val padH = 8f * density
            val pillH = 18f * density
            val pillW = tw + padH * 2f
            val placeBelow = (fy - baseHalf - 8f * density - pillH) < ft + 4f * density
            val pillTop = if (placeBelow) (fy + baseHalf + 7f * density) else (fy - baseHalf - 7f * density - pillH)
            val pillLeft = (fx - pillW * 0.5f).coerceIn(fl + 6f * density, (fr - pillW - 6f * density).coerceAtLeast(fl + 6f * density))
            pillRect.set(pillLeft, pillTop, pillLeft + pillW, pillTop + pillH)
            canvas.drawRoundRect(pillRect, pillH * 0.5f, pillH * 0.5f, badgeBgPaint)
            canvas.drawRoundRect(pillRect, pillH * 0.5f, pillH * 0.5f, badgeStrokePaint)
            val fm = badgeTextPaint.fontMetrics
            val ty = pillRect.centerY() - (fm.ascent + fm.descent) * 0.5f
            canvas.drawText(badgeLabel, pillRect.centerX(), ty, badgeTextPaint)
        }
    }

    private fun drawElectronicLeveler(canvas: Canvas, cx: Float, cy: Float) {
        val isLevel = abs(rollDeg) <= 1.0f
        val isOverhead = abs(pitchDeg) > 72f
        levelActivePaint.color = if (isLevel) 0xFF4CD964.toInt() else Color.WHITE

        val outerOuter = 54f * density
        val outerInner = 40f * density
        val wingOuter = 35f * density
        val wingInner = 10f * density

        canvas.drawLine(cx - outerOuter, cy, cx - outerInner, cy, levelRefPaint)
        canvas.drawLine(cx + outerInner, cy, cx + outerOuter, cy, levelRefPaint)

        if (!isOverhead) {
            val pitchOffsetPx = (pitchDeg.coerceIn(-25f, 25f) / 25f) * (16f * density)
            canvas.drawCircle(cx, cy + pitchOffsetPx, 2.2f * density, levelRefPaint)
        }

        canvas.save()
        canvas.rotate(rollDeg, cx, cy)
        canvas.drawLine(cx - wingOuter, cy, cx - wingInner, cy, levelActivePaint)
        canvas.drawLine(cx + wingInner, cy, cx + wingOuter, cy, levelActivePaint)
        canvas.drawCircle(cx, cy, if (isLevel) 2.8f * density else 2.0f * density, levelActivePaint)
        canvas.restore()
    }
}
