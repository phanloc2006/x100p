package com.x100p.camera.ui.components

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import kotlin.math.roundToInt

/**
 * Shared floating PanelSheet (Section 1.6):
 *  - Portrait: slides up from bottom above the lens/shutter controls (full width with 8dp margins)
 *  - Landscape: slides in from the LEFT edge (~46% of screen width), keeping center & right viewfinder clear
 *  - Tapping outside the sheet automatically dismisses it
 */
class PanelSheet(
    ctx: Context,
    private val onDismiss: () -> Unit
) : FrameLayout(ctx) {

    private val density = resources.displayMetrics.density
    private val cardContainer: FrameLayout
    private var isLandscape = false
    private var leftSafePx = 0
    private var bottomSafePx = 0

    init {
        visibility = View.GONE
        isClickable = true
        setBackgroundColor(Color.TRANSPARENT)
        setOnClickListener { hide() }

        cardContainer = FrameLayout(ctx).apply {
            isClickable = true
            setPadding(dp(2), dp(2), dp(2), dp(2))
        }
        addView(cardContainer)
    }

    fun applyStyle(fillColor: Int, strokeColor: Int) {
        cardContainer.background = GradientDrawable().apply {
            setColor(fillColor)
            cornerRadius = dp(16).toFloat()
            setStroke(dp(1), strokeColor)
        }
    }

    fun updateLayoutMetrics(landscape: Boolean, leftRailPx: Int, portraitBottomReservePx: Int) {
        isLandscape = landscape
        leftSafePx = leftRailPx
        bottomSafePx = portraitBottomReservePx
        repositionCard()
    }

    private fun repositionCard() {
        val dm = resources.displayMetrics
        val lp = if (isLandscape) {
            val w = (dm.widthPixels * 0.46f).roundToInt().coerceIn(dp(250), dp(420))
            LayoutParams(w, LayoutParams.WRAP_CONTENT, Gravity.START or Gravity.CENTER_VERTICAL).apply {
                leftMargin = leftSafePx + dp(8)
                topMargin = dp(8)
                bottomMargin = dp(8)
            }
        } else {
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT, Gravity.BOTTOM).apply {
                leftMargin = dp(8)
                rightMargin = dp(8)
                bottomMargin = bottomSafePx + dp(6)
            }
        }
        cardContainer.layoutParams = lp
    }

    fun showContent(content: View) {
        (content.parent as? ViewGroup)?.removeView(content)
        cardContainer.removeAllViews()
        content.visibility = View.VISIBLE
        cardContainer.addView(content, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        repositionCard()

        if (visibility != View.VISIBLE) {
            visibility = View.VISIBLE
            if (isLandscape) {
                cardContainer.translationX = -dp(36).toFloat()
                cardContainer.alpha = 0f
                cardContainer.animate().translationX(0f).alpha(1f).setDuration(170).start()
            } else {
                cardContainer.translationY = dp(32).toFloat()
                cardContainer.alpha = 0f
                cardContainer.animate().translationY(0f).alpha(1f).setDuration(170).start()
            }
        }
    }

    fun hide(notify: Boolean = true) {
        if (visibility == View.GONE) return
        visibility = View.GONE
        cardContainer.removeAllViews()
        if (notify) onDismiss()
    }

    val isShowing: Boolean get() = visibility == View.VISIBLE

    private fun dp(v: Int): Int = (v * density).roundToInt()
}
