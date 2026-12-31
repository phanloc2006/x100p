package com.x100p.camera.ui.components

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.view.Gravity
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import com.x100p.camera.ShootingMode
import kotlin.math.roundToInt

/**
 * Horizontal text Mode Carousel for Style C Familiar (Section 4.1):
 *  Tự nhiên · [ CHUẨN ] · Đường phố · Sân khấu · Macro · Pro
 */
class ModeCarouselView(
    ctx: Context,
    private val onSelectMode: (ShootingMode) -> Unit,
    private val onTogglePro: () -> Unit
) : HorizontalScrollView(ctx) {

    private val density = resources.displayMetrics.density
    private val row: LinearLayout
    private var activeMode = ShootingMode.STANDARD
    private var proActive = false
    private var accentColor = 0xFFE5A93B.toInt()

    private val orderedModes = listOf(
        ShootingMode.NATURAL,
        ShootingMode.STANDARD,
        ShootingMode.STREET,
        ShootingMode.STAGE,
        ShootingMode.MACRO
    )

    init {
        isHorizontalScrollBarEnabled = false
        overScrollMode = OVER_SCROLL_NEVER
        row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(dp(12), dp(2), dp(12), dp(2))
        }
        addView(row, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.CENTER))
        rebuild()
    }

    fun updateState(mode: ShootingMode, proOpen: Boolean, accent: Int) {
        activeMode = mode
        proActive = proOpen
        accentColor = accent
        rebuild()
    }

    private fun rebuild() {
        row.removeAllViews()
        for (m in orderedModes) {
            val sel = !proActive && m == activeMode
            val tv = TextView(context).apply {
                text = if (sel) m.label.uppercase() else m.label
                textSize = if (sel) 12f else 11.5f
                typeface = if (sel) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
                gravity = Gravity.CENTER
                setTextColor(if (sel) accentColor else 0xBBFFFFFF.toInt())
                setShadowLayer(3f, 0f, 1f, Color.BLACK)
                setPadding(dp(10), dp(4), dp(10), dp(4))
                setOnClickListener { onSelectMode(m) }
            }
            row.addView(tv)
        }

        val proTv = TextView(context).apply {
            text = if (proActive) "PRO" else "Pro"
            textSize = if (proActive) 12f else 11.5f
            typeface = if (proActive) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            gravity = Gravity.CENTER
            setTextColor(if (proActive) accentColor else 0xBBFFFFFF.toInt())
            setShadowLayer(3f, 0f, 1f, Color.BLACK)
            setPadding(dp(10), dp(4), dp(10), dp(4))
            setOnClickListener { onTogglePro() }
        }
        row.addView(proTv)
    }

    private fun dp(v: Int): Int = (v * density).roundToInt()
}
