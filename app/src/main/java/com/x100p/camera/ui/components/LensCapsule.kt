package com.x100p.camera.ui.components

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import com.x100p.camera.LensInfo
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Unified Lens Capsule (Section 1.4):
 *  - Single translucent capsule containing .6 · 1 · 4.3 (replaces separate C 1.0x box)
 *  - Selected button shows live real-world equivalent zoom (e.g. 1x -> 1.8x, .6 -> 1.2x)
 *  - Shows transient zoom readout pill above capsule ("23mm → 41mm · Crop 1.8×") when zoomed, auto-hiding after 1s
 *  - Tapping active lens resets zoom to 1x
 */
class LensCapsule(
    ctx: Context,
    private val onSelectLens: (LensInfo) -> Unit,
    private val onResetZoom: () -> Unit,
    private val onToggleCaptureMode: () -> Unit = {},
    private val onOpenVideoPanel: () -> Unit = {}
) : LinearLayout(ctx) {

    private val density = resources.displayMetrics.density
    private val zoomToastPill: TextView
    private val videoSpecPill: TextView
    private val capsuleBox: LinearLayout
    private val modeTogglePill: TextView
    private var isVideoMode = false
    private var isRecording = false
    private var restrictTo60Fps = false
    private var videoSpecLabel = "4K 30p"

    private var rearLenses: List<LensInfo> = emptyList()
    private var activeLens: LensInfo? = null
    private var currentZoom = 1.0f
    private var isLandscape = false
    private var accentColor = 0xFFE5A93B.toInt()
    private var onAccentColor = Color.BLACK
    private var capsuleBg = 0x66101218

    private val hideZoomReadout = Runnable {
        zoomToastPill.visibility = View.GONE
    }

    init {
        orientation = VERTICAL
        gravity = Gravity.CENTER

        zoomToastPill = TextView(ctx).apply {
            typeface = Typeface.MONOSPACE
            textSize = 9.5f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            maxLines = 1
            setPadding(dp(8), dp(3), dp(8), dp(3))
            background = GradientDrawable().apply {
                setColor(0xCC101218.toInt())
                cornerRadius = dp(10).toFloat()
                setStroke(dp(1), 0x33FFFFFF)
            }
            visibility = View.GONE
        }

        videoSpecPill = TextView(ctx).apply {
            typeface = Typeface.MONOSPACE
            textSize = 9f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            maxLines = 1
            text = videoSpecLabel
            setPadding(dp(7), dp(4), dp(7), dp(4))
            visibility = View.GONE
            setOnClickListener { onOpenVideoPanel() }
        }

        capsuleBox = LinearLayout(ctx).apply {
            gravity = Gravity.CENTER
            setPadding(dp(4), dp(4), dp(4), dp(4))
        }

        modeTogglePill = TextView(ctx).apply {
            textSize = 9.5f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            maxLines = 1
            text = "ẢNH"
            setPadding(dp(8), dp(5), dp(8), dp(5))
            setOnClickListener { if (!isRecording) onToggleCaptureMode() }
        }

        arrangeInternal()
    }

    private fun arrangeInternal() {
        listOf(videoSpecPill, zoomToastPill, capsuleBox, modeTogglePill).forEach { v ->
            (v.parent as? android.view.ViewGroup)?.removeView(v)
        }
        removeAllViews()
        if (isLandscape) {
            orientation = VERTICAL
            addView(videoSpecPill, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(6) })
            addView(zoomToastPill, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(5) })
            addView(capsuleBox, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
            addView(modeTogglePill, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8) })
        } else {
            orientation = VERTICAL
            addView(zoomToastPill, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(4) })
            val row = LinearLayout(context).apply {
                orientation = HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            row.addView(modeTogglePill, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply { rightMargin = dp(8) })
            row.addView(capsuleBox, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
            row.addView(videoSpecPill, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply { leftMargin = dp(8) })
            addView(row, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
        }
    }

    fun updateVideoControls(
        video: Boolean,
        recording: Boolean,
        specText: String,
        panelOpen: Boolean,
        restrict60Fps: Boolean = false
    ) {
        val restrictChanged = (restrictTo60Fps != restrict60Fps)
        isVideoMode = video
        isRecording = recording
        restrictTo60Fps = restrict60Fps
        videoSpecLabel = specText
        modeTogglePill.text = if (video) "VIDEO" else "ẢNH"
        modeTogglePill.alpha = if (recording) 0.4f else 1f
        val red = 0xFFE53935.toInt()
        modeTogglePill.setTextColor(if (video) Color.WHITE else 0xDDFFFFFF.toInt())
        modeTogglePill.background = GradientDrawable().apply {
            setColor(if (video) red else capsuleBg)
            cornerRadius = dp(12).toFloat()
            setStroke(dp(1), if (video) red else 0x38FFFFFF)
        }

        videoSpecPill.visibility = if (video) View.VISIBLE else View.GONE
        videoSpecPill.text = specText
        videoSpecPill.alpha = if (recording) 0.4f else 1f
        videoSpecPill.isEnabled = !recording
        videoSpecPill.setTextColor(if (panelOpen) onAccentColor else accentColor)
        videoSpecPill.background = GradientDrawable().apply {
            setColor(if (panelOpen) accentColor else 0xB8101218.toInt())
            cornerRadius = dp(10).toFloat()
            setStroke(dp(1), accentColor)
        }
        if (restrictChanged) rebuild()
    }

    fun setStyle(accent: Int, onAccent: Int, glassOpacityPct: Int, transparentCapsule: Boolean = false) {
        accentColor = accent
        onAccentColor = onAccent
        capsuleBg = if (transparentCapsule) {
            Color.argb((36 + glassOpacityPct * 110 / 100).coerceIn(36, 150), 12, 14, 18)
        } else {
            Color.argb((68 + glassOpacityPct * 145 / 100).coerceIn(68, 215), 14, 16, 22)
        }
        capsuleBox.background = GradientDrawable().apply {
            setColor(capsuleBg)
            cornerRadius = dp(24).toFloat()
            setStroke(dp(1), 0x2EFFFFFF)
        }
        rebuild()
    }

    fun setOrientationMode(landscape: Boolean) {
        isLandscape = landscape
        capsuleBox.orientation = if (landscape) VERTICAL else HORIZONTAL
        arrangeInternal()
        rebuild()
    }

    fun updateState(lenses: List<LensInfo>, active: LensInfo?, zoomRatio: Float, showTransientZoom: Boolean) {
        val zoomChanged = kotlin.math.abs(zoomRatio - currentZoom) > 0.02f
        rearLenses = lenses.filter { !it.isFront }
        activeLens = active
        currentZoom = zoomRatio.coerceAtLeast(1.0f)
        rebuild()

        if (showTransientZoom && active != null && (zoomChanged || currentZoom > 1.04f)) {
            val baseMm = active.focal35mm
            val eqMm = (baseMm * currentZoom).roundToInt()
            zoomToastPill.text = if (isLandscape) {
                "${eqMm}mm · ${String.format(Locale.US, "%.1f×", currentZoom)}"
            } else {
                "${baseMm}mm → ${eqMm}mm · Crop ${String.format(Locale.US, "%.1f×", currentZoom)}"
            }
            zoomToastPill.visibility = View.VISIBLE
            removeCallbacks(hideZoomReadout)
            postDelayed(hideZoomReadout, 1050L)
        }
    }

    private fun shortIdleLabel(lens: LensInfo): String = when {
        lens.baseZoomFactor < 0.8f -> ".6"
        lens.baseZoomFactor <= 1.3f -> "1"
        else -> {
            val v = (lens.baseZoomFactor * 10f).roundToInt() / 10f
            if (v == v.toInt().toFloat()) "${v.toInt()}" else "$v"
        }
    }

    private fun activeRealZoomLabel(lens: LensInfo, zoom: Float): String {
        val real = lens.baseZoomFactor * zoom
        return when {
            zoom <= 1.03f && lens.baseZoomFactor < 0.8f -> ".6x"
            real < 0.995f -> String.format(Locale.US, "%.1fx", real)
            real >= 10f -> String.format(Locale.US, "%.0fx", real)
            else -> {
                val r1 = (real * 10f).roundToInt() / 10f
                if (r1 == r1.toInt().toFloat()) "${r1.toInt()}x" else String.format(Locale.US, "%.1fx", r1)
            }
        }
    }

    private var lastRenderKey: String = ""

    private fun rebuild() {
        val cur = activeLens
        val key = buildString {
            append(isLandscape).append('|').append(accentColor).append('|').append(onAccentColor)
            append('|').append(cur?.idKey).append('|').append(cur?.isFront)
            append('|').append(restrictTo60Fps)
            append('|').append((currentZoom * 20f).roundToInt())
            append('|').append(rearLenses.joinToString(",") { it.idKey })
        }
        if (key == lastRenderKey && capsuleBox.childCount > 0) return
        lastRenderKey = key

        capsuleBox.removeAllViews()
        if (cur?.isFront == true) {
            val tv = TextView(context).apply {
                text = if (currentZoom > 1.03f) String.format(Locale.US, "%.1fx", currentZoom) else "1x"
                textSize = 11.5f
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                setTextColor(onAccentColor)
                background = GradientDrawable().apply {
                    setColor(accentColor)
                    cornerRadius = dp(18).toFloat()
                }
                setOnClickListener { onResetZoom() }
            }
            capsuleBox.addView(tv, LayoutParams(dp(38), dp(36)))
            return
        }

        for (lens in rearLenses) {
            val disabled = restrictTo60Fps && !lens.supports60Fps
            val selected = cur != null && lens.idKey == cur.idKey
            val tv = TextView(context).apply {
                text = if (selected) activeRealZoomLabel(lens, currentZoom) else shortIdleLabel(lens)
                textSize = if (selected) 11.5f else 11f
                typeface = if (selected) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
                gravity = Gravity.CENTER
                alpha = if (disabled) 0.28f else 1.0f
                isEnabled = !disabled
                setTextColor(if (selected) onAccentColor else 0xDDFFFFFF.toInt())
                background = GradientDrawable().apply {
                    setColor(if (selected) accentColor else Color.TRANSPARENT)
                    cornerRadius = dp(18).toFloat()
                }
                if (!disabled) {
                    setOnClickListener {
                        if (selected) onResetZoom() else onSelectLens(lens)
                    }
                }
            }
            val lp = LayoutParams(dp(38), dp(36)).apply {
                if (isLandscape) setMargins(0, dp(2), 0, dp(2))
                else setMargins(dp(3), 0, dp(3), 0)
            }
            capsuleBox.addView(tv, lp)
        }
    }

    private fun dp(v: Int): Int = (v * density).roundToInt()
}
