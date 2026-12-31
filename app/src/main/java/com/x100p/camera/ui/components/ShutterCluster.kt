package com.x100p.camera.ui.components

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import com.x100p.camera.R
import kotlin.math.roundToInt

/**
 * Unified Shutter Cluster (Section 1.5):
 *  - Fixed order in Landscape (top -> bottom): Flip Camera -> Shutter -> Last Photo Thumbnail
 *  - Portrait (left -> right): Thumbnail -> Shutter -> Flip Camera
 *  - Thumbnail: rounded 10dp square (44dp); shows subtle ic_gallery when empty
 *  - Shutter: 3dp white outer ring; timer countdown progress ring around shutter; burst count in center
 */
class ShutterCluster(
    ctx: Context,
    private val onShutterSingleTap: () -> Unit,
    private val onBurstStart: () -> Unit,
    private val onBurstEnd: () -> Unit,
    private val onFlipCamera: () -> Unit,
    private val onOpenGallery: () -> Unit
) : LinearLayout(ctx) {

    private val density = resources.displayMetrics.density
    private val flipWrap: FrameLayout
    private val shutterWrap: FrameLayout
    private val thumbWrap: FrameLayout

    private val flipBtn: ImageView
    private val shutterView: ShutterButtonView
    private val thumbView: ImageView

    private var accentColor = 0xFFE5A93B.toInt()
    private var isFrontActive = false
    private var hasPhotoThumb = false
    private var videoMode = false
    private var recordingVideo = false

    private var holding = false
    private var burstTriggered = false
    private val holdRunnable = Runnable {
        if (holding) {
            burstTriggered = true
            onBurstStart()
        }
    }

    init {
        gravity = Gravity.CENTER

        flipBtn = ImageView(ctx).apply {
            setImageResource(R.drawable.ic_flip_camera)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setPadding(dp(10), dp(10), dp(10), dp(10))
            contentDescription = "Đổi camera trước sau"
            setOnClickListener {
                animate().rotationBy(180f).setDuration(240).start()
                onFlipCamera()
            }
        }
        flipWrap = FrameLayout(ctx).apply {
            addView(flipBtn, FrameLayout.LayoutParams(dp(44), dp(44), Gravity.CENTER))
        }

        shutterView = ShutterButtonView(ctx).apply {
            setOnTouchListener { _, ev ->
                when (ev.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        animate().scaleX(0.92f).scaleY(0.92f).setDuration(60).start()
                        if (!videoMode) {
                            holding = true
                            burstTriggered = false
                            removeCallbacks(holdRunnable)
                            postDelayed(holdRunnable, 360L)
                        }
                        true
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        animate().scaleX(1f).scaleY(1f).setDuration(90).start()
                        removeCallbacks(holdRunnable)
                        val wasBurst = burstTriggered
                        holding = false
                        burstTriggered = false
                        if (wasBurst) {
                            onBurstEnd()
                        } else if (ev.actionMasked == MotionEvent.ACTION_UP) {
                            onShutterSingleTap()
                        }
                        true
                    }
                    else -> false
                }
            }
        }
        shutterWrap = FrameLayout(ctx).apply {
            addView(shutterView, FrameLayout.LayoutParams(dp(66), dp(66), Gravity.CENTER))
        }

        thumbView = ImageView(ctx).apply {
            setImageResource(R.drawable.ic_gallery)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setPadding(dp(10), dp(10), dp(10), dp(10))
            clipToOutline = true
            contentDescription = "Ảnh vừa chụp"
            setOnClickListener { onOpenGallery() }
        }
        thumbWrap = FrameLayout(ctx).apply {
            addView(thumbView, FrameLayout.LayoutParams(dp(44), dp(44), Gravity.CENTER))
        }

        setOrientationMode(false)
        applyVisualStyle(accentColor, 38, false)
    }

    fun setOrientationMode(landscape: Boolean) {
        removeAllViews()
        if (landscape) {
            orientation = VERTICAL
            setPadding(dp(2), dp(16), dp(4), dp(16))
            // Fixed order (top -> bottom): Flip -> Shutter -> Thumbnail
            addView(flipWrap, LayoutParams(LayoutParams.WRAP_CONTENT, 0, 1f))
            addView(shutterWrap, LayoutParams(LayoutParams.WRAP_CONTENT, 0, 1.35f))
            addView(thumbWrap, LayoutParams(LayoutParams.WRAP_CONTENT, 0, 1f))
        } else {
            orientation = HORIZONTAL
            setPadding(dp(24), dp(4), dp(24), dp(6))
            addView(thumbWrap, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
            addView(shutterWrap, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1.25f))
            addView(flipWrap, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        }
    }

    fun applyVisualStyle(accent: Int, glassOpacityPct: Int, isFront: Boolean) {
        accentColor = accent
        isFrontActive = isFront
        val fillAlpha = (44 + glassOpacityPct * 155 / 100).coerceIn(44, 210)
        val fill = Color.argb(fillAlpha, 16, 18, 22)

        flipBtn.background = GradientDrawable().apply {
            setColor(if (isFront) Color.argb(60, Color.red(accent), Color.green(accent), Color.blue(accent)) else fill)
            cornerRadius = dp(22).toFloat()
        }
        flipBtn.setColorFilter(if (isFront) accent else Color.WHITE)

        thumbView.background = GradientDrawable().apply {
            setColor(fill)
            cornerRadius = dp(10).toFloat()
            setStroke(dp(1), 0x44FFFFFF)
        }
        if (!hasPhotoThumb) {
            thumbView.setColorFilter(0x88FFFFFF.toInt())
        } else {
            thumbView.clearColorFilter()
        }
        shutterView.setAccent(accent)
    }

    fun setThumbnail(bmp: Bitmap?) {
        if (bmp != null) {
            hasPhotoThumb = true
            thumbView.setPadding(0, 0, 0, 0)
            thumbView.scaleType = ImageView.ScaleType.CENTER_CROP
            thumbView.clearColorFilter()
            thumbView.setImageBitmap(bmp)
        }
    }

    fun setTimerProgress(remainingSec: Int, totalSec: Int) {
        shutterView.setTimer(remainingSec, totalSec)
    }

    fun setBurstCount(count: Int) {
        shutterView.setBurstCount(count)
    }

    fun setVideoState(isVideoMode: Boolean, isRecording: Boolean) {
        videoMode = isVideoMode
        recordingVideo = isRecording
        shutterView.setVideoState(isVideoMode, isRecording)
        flipBtn.isEnabled = !isRecording
        flipBtn.alpha = if (isRecording) 0.35f else 1f
    }

    private fun dp(v: Int): Int = (v * density).roundToInt()

    private class ShutterButtonView(ctx: Context) : View(ctx) {
        private val density = resources.displayMetrics.density
        private val ringRect = RectF()
        private var accent = 0xFFE5A93B.toInt()
        private var timerRemaining = 0
        private var timerTotal = 0
        private var burstCount = 0
        private var isVideoMode = false
        private var isRecording = false
        private val stopRect = RectF()

        private val outerRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.STROKE
            strokeWidth = 3f * density
        }
        private val timerArcPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFE5A93B.toInt()
            style = Paint.Style.STROKE
            strokeWidth = 3.5f * density
            strokeCap = Paint.Cap.ROUND
        }
        private val innerFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.FILL
        }
        private val centerTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            textSize = 18f * density
            typeface = Typeface.DEFAULT_BOLD
            textAlign = Paint.Align.CENTER
        }

        fun setAccent(color: Int) {
            accent = color
            timerArcPaint.color = color
            invalidate()
        }

        fun setTimer(remaining: Int, total: Int) {
            timerRemaining = remaining
            timerTotal = total
            invalidate()
        }

        fun setBurstCount(count: Int) {
            burstCount = count
            invalidate()
        }

        fun setVideoState(video: Boolean, recording: Boolean) {
            if (isVideoMode != video || isRecording != recording) {
                isVideoMode = video
                isRecording = recording
                invalidate()
            }
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val cx = width * 0.5f
            val cy = height * 0.5f
            val outerR = (minOf(width, height) * 0.5f) - 2.5f * density
            val innerR = outerR - 5.5f * density

            // Outer ring
            outerRingPaint.alpha = if (timerRemaining > 0) 90 else 255
            canvas.drawCircle(cx, cy, outerR, outerRingPaint)

            // Timer sweep ring around shutter
            if (timerRemaining > 0 && timerTotal > 0) {
                ringRect.set(cx - outerR, cy - outerR, cx + outerR, cy + outerR)
                val sweep = 360f * (timerRemaining.toFloat() / timerTotal.toFloat())
                canvas.drawArc(ringRect, -90f, sweep, false, timerArcPaint)
            }

            // Inner circle (Photo = White, Video Ready = Cinema Red circle, Recording = Cinema Red rounded square)
            if (isVideoMode) {
                innerFillPaint.color = 0xFFE53935.toInt()
                if (isRecording) {
                    val half = 12f * density
                    stopRect.set(cx - half, cy - half, cx + half, cy + half)
                    canvas.drawRoundRect(stopRect, 5f * density, 5f * density, innerFillPaint)
                } else {
                    canvas.drawCircle(cx, cy, innerR, innerFillPaint)
                }
            } else {
                innerFillPaint.color = if (burstCount > 0) accent else Color.WHITE
                canvas.drawCircle(cx, cy, innerR, innerFillPaint)
            }

            // Center text for Timer countdown or Burst count
            val centerText = when {
                burstCount > 0 -> burstCount.toString()
                timerRemaining > 0 -> timerRemaining.toString()
                else -> null
            }
            if (centerText != null) {
                centerTextPaint.color = if (burstCount > 0 && accent == 0xFFE03A3E.toInt()) Color.WHITE else Color.BLACK
                val fm = centerTextPaint.fontMetrics
                canvas.drawText(centerText, cx, cy - (fm.ascent + fm.descent) * 0.5f, centerTextPaint)
            }
        }
    }
}
