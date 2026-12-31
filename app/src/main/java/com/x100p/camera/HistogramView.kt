package com.x100p.camera

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.View

/**
 * Compact translucent Live Luminance + RGB Histogram widget.
 * Tap to toggle between RGB+Luma and pure Luma display.
 */
class HistogramView(ctx: Context) : View(ctx) {
    private val density = resources.displayMetrics.density
    private var showRgb = true

    private var luma = FloatArray(32)
    private var red = FloatArray(32)
    private var green = FloatArray(32)
    private var blue = FloatArray(32)

    private val bgRect = RectF()
    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0x9E101218.toInt()
        style = Paint.Style.FILL
    }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0x55FFFFFF
        strokeWidth = 1f * density
        style = Paint.Style.STROKE
    }
    private val guidePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0x26FFFFFF
        strokeWidth = 0.8f * density
    }
    private val lumaFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0x58FFFFFF
        style = Paint.Style.FILL
    }
    private val lumaStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xDDFFFFFF.toInt()
        strokeWidth = 1.2f * density
        style = Paint.Style.STROKE
    }
    private val rPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xCCFF5252.toInt()
        strokeWidth = 1.1f * density
        style = Paint.Style.STROKE
    }
    private val gPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xCC4CD964.toInt()
        strokeWidth = 1.1f * density
        style = Paint.Style.STROKE
    }
    private val bPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xCC38BDF8.toInt()
        strokeWidth = 1.1f * density
        style = Paint.Style.STROKE
    }

    private val path = Path()

    init {
        setOnClickListener {
            showRgb = !showRgb
            invalidate()
        }
    }

    fun updateBins(l: FloatArray, r: FloatArray, g: FloatArray, b: FloatArray) {
        luma = l
        red = r
        green = g
        blue = b
        postInvalidateOnAnimation()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 4f || h <= 4f) return

        val rad = 8f * density
        bgRect.set(0.5f * density, 0.5f * density, w - 0.5f * density, h - 0.5f * density)
        canvas.drawRoundRect(bgRect, rad, rad, bgPaint)

        val pad = 4f * density
        val plotL = pad
        val plotR = w - pad
        val plotT = pad
        val plotB = h - pad
        val plotW = (plotR - plotL).coerceAtLeast(1f)
        val plotH = (plotB - plotT).coerceAtLeast(1f)

        // Quarter vertical exposure guides
        for (q in 1..3) {
            val gx = plotL + plotW * (q / 4f)
            canvas.drawLine(gx, plotT, gx, plotB, guidePaint)
        }

        // Luma filled curve
        buildCurvePath(luma, plotL, plotT, plotW, plotH, closeFill = true)
        canvas.drawPath(path, lumaFillPaint)
        buildCurvePath(luma, plotL, plotT, plotW, plotH, closeFill = false)
        canvas.drawPath(path, lumaStrokePaint)

        if (showRgb) {
            buildCurvePath(red, plotL, plotT, plotW, plotH, closeFill = false)
            canvas.drawPath(path, rPaint)
            buildCurvePath(green, plotL, plotT, plotW, plotH, closeFill = false)
            canvas.drawPath(path, gPaint)
            buildCurvePath(blue, plotL, plotT, plotW, plotH, closeFill = false)
            canvas.drawPath(path, bPaint)
        }

        canvas.drawRoundRect(bgRect, rad, rad, borderPaint)
    }

    private fun buildCurvePath(bins: FloatArray, l: Float, t: Float, pw: Float, ph: Float, closeFill: Boolean) {
        path.reset()
        if (bins.isEmpty()) return
        val n = bins.size
        val step = pw / (n - 1).coerceAtLeast(1)
        val bottom = t + ph
        if (closeFill) path.moveTo(l, bottom)
        for (i in 0 until n) {
            val x = l + i * step
            val y = bottom - (bins[i].coerceIn(0f, 1f) * ph)
            if (i == 0 && !closeFill) path.moveTo(x, y) else path.lineTo(x, y)
        }
        if (closeFill) {
            path.lineTo(l + pw, bottom)
            path.close()
        }
    }
}
