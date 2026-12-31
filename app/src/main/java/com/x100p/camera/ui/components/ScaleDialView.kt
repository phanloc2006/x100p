package com.x100p.camera.ui.components

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.widget.OverScroller
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Precision horizontal Ruler Scale Dial for Hasselblad Pro (Section 3.3):
 *  - Evenly spaced graduation ticks + major stop labels
 *  - Smooth drag + OverScroller fling inertia
 *  - Crisp CLOCK_TICK haptic feedback per tick (toggleable via dialHaptics)
 */
class ScaleDialView(ctx: Context) : View(ctx) {

    private val density = resources.displayMetrics.density
    private val scroller = OverScroller(ctx)
    private var velocityTracker: VelocityTracker? = null

    private var labels: List<String> = emptyList()
    private var majorEvery = 3
    private var tickSpacingPx = 18f * density
    private var currentScrollX = 0f
    private var selectedIndex = 0
    private var lastTouchX = 0f
    private var dragging = false

    var accentColor: Int = 0xFFF39C2B.toInt()
        set(value) {
            field = value
            needlePaint.color = value
            activeLabelPaint.color = value
            invalidate()
        }

    var hapticsEnabled: Boolean = true

    var onStartInteract: (() -> Unit)? = null
    var onIndexChanged: ((index: Int, fromUser: Boolean) -> Unit)? = null
    var onEndInteract: (() -> Unit)? = null

    private val minorTickPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0x66FFFFFF
        strokeWidth = 1.1f * density
        strokeCap = Paint.Cap.ROUND
    }
    private val majorTickPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xCCFFFFFF.toInt()
        strokeWidth = 1.6f * density
        strokeCap = Paint.Cap.ROUND
    }
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0x99FFFFFF.toInt()
        textSize = 9.5f * density
        typeface = Typeface.MONOSPACE
        textAlign = Paint.Align.CENTER
    }
    private val activeLabelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFF39C2B.toInt()
        textSize = 10.5f * density
        typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        textAlign = Paint.Align.CENTER
    }
    private val needlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFF39C2B.toInt()
        strokeWidth = 2.2f * density
        strokeCap = Paint.Cap.ROUND
    }

    fun setStops(stopLabels: List<String>, initialIndex: Int, majorInterval: Int = 3, spacingDp: Float = 18f) {
        scroller.forceFinished(true)
        labels = stopLabels
        majorEvery = majorInterval.coerceAtLeast(1)
        tickSpacingPx = spacingDp * density
        selectedIndex = initialIndex.coerceIn(0, (labels.size - 1).coerceAtLeast(0))
        currentScrollX = selectedIndex * tickSpacingPx
        invalidate()
    }

    fun setSelectedIndex(index: Int) {
        if (dragging || labels.isEmpty()) return
        scroller.forceFinished(true)
        selectedIndex = index.coerceIn(0, labels.lastIndex)
        currentScrollX = selectedIndex * tickSpacingPx
        invalidate()
    }

    private fun maxScrollX(): Float = ((labels.size - 1).coerceAtLeast(0)) * tickSpacingPx

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (labels.isEmpty()) return false
        parent?.requestDisallowInterceptTouchEvent(true)

        if (velocityTracker == null) velocityTracker = VelocityTracker.obtain()
        velocityTracker?.addMovement(event)

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                scroller.forceFinished(true)
                lastTouchX = event.x
                dragging = true
                onStartInteract?.invoke()
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = event.x - lastTouchX
                lastTouchX = event.x
                updateScroll(currentScrollX - dx, fromUser = true)
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                dragging = false
                velocityTracker?.computeCurrentVelocity(1000, 3200f)
                val vx = velocityTracker?.xVelocity ?: 0f
                velocityTracker?.recycle()
                velocityTracker = null

                if (abs(vx) > 220f) {
                    scroller.fling(
                        currentScrollX.roundToInt(), 0,
                        (-vx).roundToInt(), 0,
                        0, maxScrollX().roundToInt(),
                        0, 0
                    )
                    postInvalidateOnAnimation()
                } else {
                    snapToNearest()
                    onEndInteract?.invoke()
                }
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    override fun computeScroll() {
        if (scroller.computeScrollOffset()) {
            updateScroll(scroller.currX.toFloat(), fromUser = true)
            if (scroller.isFinished) {
                snapToNearest()
                onEndInteract?.invoke()
            } else {
                postInvalidateOnAnimation()
            }
        }
    }

    private fun snapToNearest() {
        val target = selectedIndex * tickSpacingPx
        currentScrollX = target
        invalidate()
    }

    private fun updateScroll(newScroll: Float, fromUser: Boolean) {
        currentScrollX = newScroll.coerceIn(0f, maxScrollX())
        val idx = (currentScrollX / tickSpacingPx).roundToInt().coerceIn(0, (labels.size - 1).coerceAtLeast(0))
        if (idx != selectedIndex) {
            selectedIndex = idx
            if (fromUser && hapticsEnabled) {
                performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            }
            onIndexChanged?.invoke(idx, fromUser)
        }
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (labels.isEmpty()) return
        val w = width.toFloat()
        val h = height.toFloat()
        val cx = w * 0.5f
        val tickBottom = h - 4f * density
        val minorTop = tickBottom - 10f * density
        val majorTop = tickBottom - 17f * density
        val textY = majorTop - 5f * density

        val selX = cx + (selectedIndex * tickSpacingPx - currentScrollX)
        val selHalfW = if (selectedIndex in labels.indices) activeLabelPaint.measureText(labels[selectedIndex]) * 0.5f + 6f * density else 0f
        var lastLabelRight = -1e6f

        for (i in labels.indices) {
            val x = cx + (i * tickSpacingPx - currentScrollX)
            if (x < -28f * density || x > w + 28f * density) continue
            val distFrac = (abs(x - cx) / (w * 0.5f)).coerceIn(0f, 1f)
            val edgeAlpha = ((1f - distFrac * 0.72f) * 255f).toInt().coerceIn(45, 255)

            val isMajor = (i % majorEvery == 0) || i == 0 || i == labels.lastIndex || i == selectedIndex
            val paint = if (isMajor) majorTickPaint else minorTickPaint
            paint.alpha = edgeAlpha
            canvas.drawLine(x, if (isMajor) majorTop else minorTop, x, tickBottom, paint)

            if (isMajor && labels[i].isNotEmpty()) {
                if (i == selectedIndex) {
                    activeLabelPaint.alpha = 255
                    canvas.drawText(labels[i], x, textY, activeLabelPaint)
                    lastLabelRight = x + selHalfW
                } else {
                    val halfW = labelPaint.measureText(labels[i]) * 0.5f + 5f * density
                    val overlapsPrev = (x - halfW) < lastLabelRight
                    val overlapsSel = abs(x - selX) < (halfW + selHalfW)
                    if (!overlapsPrev && !overlapsSel) {
                        labelPaint.alpha = edgeAlpha
                        canvas.drawText(labels[i], x, textY, labelPaint)
                        lastLabelRight = x + halfW
                    }
                }
            }
        }

        // Fixed center indicator needle
        canvas.drawLine(cx, tickBottom - 20f * density, cx, tickBottom + 1f * density, needlePaint)
    }
}
