package com.x100p.camera.ui.components

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.roundToInt

/**
 * Circular vector icon button (Section 1.3):
 *  - Visual button: 40dp circle (borderless when OFF; 20% accent fill + accent icon when ON)
 *  - Minimum touch target: 44dp
 *  - Optional tiny 9sp caption below icon (used by Style C Familiar when showIconLabels=true)
 */
class CameraIconButton(
    ctx: Context,
    iconRes: Int,
    label: String? = null,
    onClick: () -> Unit
) : LinearLayout(ctx) {

    private val density = resources.displayMetrics.density
    private val circleWrap: FrameLayout
    private val iconView: ImageView
    private val badgeText: TextView
    private val captionView: TextView

    private var activeState = false
    private var accentColor = 0xFFE5A93B.toInt()
    private var showLabel = false

    init {
        orientation = VERTICAL
        gravity = Gravity.CENTER
        minimumWidth = dp(44)
        minimumHeight = dp(44)
        isClickable = true
        setOnClickListener { onClick() }

        circleWrap = FrameLayout(ctx)
        iconView = ImageView(ctx).apply {
            setImageResource(iconRes)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setPadding(dp(9), dp(9), dp(9), dp(9))
        }
        badgeText = TextView(ctx).apply {
            textSize = 8f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            visibility = View.GONE
            setPadding(dp(3), 0, dp(3), 0)
        }
        circleWrap.addView(iconView, FrameLayout.LayoutParams(dp(40), dp(40), Gravity.CENTER))
        circleWrap.addView(badgeText, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT,
            Gravity.BOTTOM or Gravity.END
        ).apply { rightMargin = dp(2); bottomMargin = dp(2) })

        addView(circleWrap, LayoutParams(dp(42), dp(42)))

        captionView = TextView(ctx).apply {
            text = label.orEmpty()
            textSize = 9f
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            gravity = Gravity.CENTER
            setTextColor(0xD8FFFFFF.toInt())
            setShadowLayer(3f, 0f, 1f, Color.BLACK)
            visibility = View.GONE
        }
        addView(captionView, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(1)
        })
        updateVisuals()
    }

    fun setIcon(resId: Int) {
        iconView.setImageResource(resId)
    }

    fun setCaption(text: String?, visible: Boolean) {
        captionView.text = text.orEmpty()
        showLabel = visible && !text.isNullOrEmpty()
        captionView.visibility = if (showLabel) View.VISIBLE else View.GONE
    }

    fun setMiniBadge(text: String?) {
        if (text.isNullOrEmpty()) {
            badgeText.visibility = View.GONE
        } else {
            badgeText.text = text
            badgeText.setTextColor(if (activeState) accentColor else Color.WHITE)
            badgeText.background = GradientDrawable().apply {
                setColor(0xBB101218.toInt())
                cornerRadius = dp(6).toFloat()
            }
            badgeText.visibility = View.VISIBLE
        }
    }

    fun setActive(active: Boolean, accent: Int, enabledAlpha: Float = 1f) {
        activeState = active
        accentColor = accent
        alpha = enabledAlpha
        updateVisuals()
    }

    private fun updateVisuals() {
        val fill = if (activeState) {
            Color.argb(54, Color.red(accentColor), Color.green(accentColor), Color.blue(accentColor))
        } else {
            Color.TRANSPARENT
        }
        circleWrap.background = GradientDrawable().apply {
            setColor(fill)
            cornerRadius = dp(21).toFloat()
            // Spec 1.3: NO border when OFF!
        }
        val tint = if (activeState) accentColor else Color.WHITE
        iconView.setColorFilter(tint)
        captionView.setTextColor(if (activeState) accentColor else 0xD8FFFFFF.toInt())
        if (badgeText.visibility == View.VISIBLE) {
            badgeText.setTextColor(tint)
        }
    }

    private fun dp(v: Int): Int = (v * density).roundToInt()
}
