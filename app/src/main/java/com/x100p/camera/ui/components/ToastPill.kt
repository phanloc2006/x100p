package com.x100p.camera.ui.components

import android.content.Context
import android.graphics.Color
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.TextView
import kotlin.math.roundToInt

/**
 * Neutral dark-glass Toast Pill (Section 1.2):
 *  - Dark neutral glass #CC101218, white text (never accent background)
 *  - Centered 12dp above the bottom edge of the active capture frame
 *  - Auto-hides after 1.5s; newer toast replaces older immediately; max 1 line
 */
class ToastPill(ctx: Context) : TextView(ctx) {
    private val density = resources.displayMetrics.density
    private val hideRunnable = Runnable {
        animate().alpha(0f).setDuration(150).withEndAction {
            visibility = View.GONE
            alpha = 1f
        }.start()
    }

    init {
        textSize = 11.5f
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        setTextColor(Color.WHITE)
        gravity = Gravity.CENTER
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
        setPadding(dp(14), dp(6), dp(14), dp(6))
        background = GradientDrawable().apply {
            setColor(0xCC101218.toInt())
            cornerRadius = dp(14).toFloat()
            setStroke(dp(1), 0x33FFFFFF)
        }
        visibility = View.GONE
    }

    fun showMessage(msg: String) {
        removeCallbacks(hideRunnable)
        animate().cancel()
        alpha = 1f
        text = msg
        visibility = View.VISIBLE
        postDelayed(hideRunnable, 1500L)
    }

    fun alignToFrame(frameRect: RectF, screenW: Int, screenH: Int) {
        val lp = layoutParams as? FrameLayout.LayoutParams ?: return
        lp.gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
        val bottomFromScreen = if (frameRect.height() > 10f) {
            (screenH - frameRect.bottom).roundToInt().coerceAtLeast(0)
        } else 0
        lp.bottomMargin = bottomFromScreen + dp(12)
        val centerOffset = if (frameRect.width() > 10f) {
            (frameRect.centerX() - screenW * 0.5f).roundToInt()
        } else 0
        lp.leftMargin = if (centerOffset > 0) centerOffset * 2 else 0
        lp.rightMargin = if (centerOffset < 0) -centerOffset * 2 else 0
        layoutParams = lp
    }

    private fun dp(v: Int): Int = (v * density).roundToInt()
}
