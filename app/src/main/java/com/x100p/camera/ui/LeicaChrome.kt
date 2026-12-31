package com.x100p.camera.ui

import android.content.Context
import android.graphics.Color
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.x100p.camera.AppConfig
import com.x100p.camera.AspectRatioOption
import com.x100p.camera.FlashOption
import com.x100p.camera.FrameBorderStyle
import com.x100p.camera.R
import com.x100p.camera.ShootingMode
import com.x100p.camera.ui.components.CameraIconButton
import com.x100p.camera.ui.components.LensCapsule
import com.x100p.camera.ui.components.ShutterCluster
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Style A — Leica Tối giản (Section 2):
 *  - Cleanest viewfinder: ONLY 4 icons on left rail (Flash, LUT/Film, Quick Menu 3x3, Settings)
 *  - Thin 1-line tabular EXIF strip at top of capture frame + tappable RAW badge (long-press EXIF -> Aspect picker)
 *  - Transparent LensCapsule (.6 · 1x · 4.3), NO zoom slider
 *  - Swipe horizontally on viewfinder to switch Shooting Modes
 */
class LeicaChrome(
    private val ctx: Context,
    private val actions: ChromeActions
) : CameraChrome {

    private val density = ctx.resources.displayMetrics.density
    override val frameBorderStyle = FrameBorderStyle.CORNERS
    override val supportsHorizontalModeSwipe = true

    private var host: ViewGroup? = null
    private lateinit var rootRow: LinearLayout
    private lateinit var toolRail: LinearLayout
    private lateinit var centerCol: LinearLayout
    private lateinit var exifBar: LinearLayout
    private lateinit var middleWrap: FrameLayout
    private lateinit var lensWrap: FrameLayout

    private lateinit var flashBtn: CameraIconButton
    private lateinit var lutBtn: CameraIconButton
    private lateinit var menuBtn: CameraIconButton
    private lateinit var settingsBtn: CameraIconButton
    private lateinit var exifText: TextView
    private lateinit var rawTag: TextView
    private lateinit var lensCapsule: LensCapsule
    private lateinit var shutterCluster: ShutterCluster

    private var touchAreaRef: View? = null
    private var histViewRef: View? = null
    private var isLand = false
    private var lastState: ChromeState? = null
    private var quickMenuOpen = false

    override fun attach(host: ViewGroup, touchArea: View, histogramView: View) {
        this.host = host
        this.touchAreaRef = touchArea
        this.histViewRef = histogramView

        rootRow = LinearLayout(ctx)
        toolRail = LinearLayout(ctx).apply { gravity = Gravity.CENTER }
        centerCol = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        middleWrap = FrameLayout(ctx)
        lensWrap = FrameLayout(ctx)

        flashBtn = CameraIconButton(ctx, R.drawable.ic_flash_off) { actions.onCycleFlash() }
        lutBtn = CameraIconButton(ctx, R.drawable.ic_lut) { actions.onToggleLut(0) }
        menuBtn = CameraIconButton(ctx, R.drawable.ic_menu) { openQuickMenuGrid() }
        settingsBtn = CameraIconButton(ctx, R.drawable.ic_settings) { actions.onOpenSettings() }

        exifBar = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(dp(8), dp(2), dp(8), dp(2))
            isLongClickable = true
            setOnLongClickListener {
                openAspectQuickSheet()
                true
            }
        }
        exifText = TextView(ctx).apply {
            textSize = 10.5f
            fontFeatureSettings = "tnum"
            typeface = Typeface.create("sans-serif", Typeface.NORMAL)
            setTextColor(0xB8FFFFFF.toInt())
            setShadowLayer(3f, 0f, 1f, Color.BLACK)
            maxLines = 1
            text = "23mm  f/1.75  1/50  ISO200  ±0"
        }
        rawTag = TextView(ctx).apply {
            textSize = 9.5f
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(6), dp(1), dp(6), dp(1))
            text = "JPG"
            setOnClickListener { actions.onToggleRaw() }
        }
        exifBar.addView(exifText)
        exifBar.addView(rawTag, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { leftMargin = dp(8) })

        lensCapsule = LensCapsule(
            ctx = ctx,
            onSelectLens = { actions.onSelectLens(it) },
            onResetZoom = { actions.onResetZoom() },
            onToggleCaptureMode = { actions.onToggleCaptureMode() },
            onOpenVideoPanel = { actions.onToggleVideoPanel() }
        )

        shutterCluster = ShutterCluster(
            ctx = ctx,
            onShutterSingleTap = { actions.onShutterTap() },
            onBurstStart = { actions.onBurstStart() },
            onBurstEnd = { actions.onBurstEnd() },
            onFlipCamera = { actions.onFlipCamera() },
            onOpenGallery = { actions.onOpenGallery() }
        )

        host.addView(rootRow, FrameLayout.LayoutParams(-1, -1))
    }

    override fun detach() {
        quickMenuOpen = false
        detachChild(touchAreaRef)
        detachChild(histViewRef)
        host?.removeView(rootRow)
        host = null
    }

    override fun arrange(isLandscape: Boolean, config: AppConfig) {
        isLand = isLandscape
        rootRow.removeAllViews()
        toolRail.removeAllViews()
        centerCol.removeAllViews()
        middleWrap.removeAllViews()
        lensWrap.removeAllViews()
        listOf(toolRail, centerCol, exifBar, middleWrap, lensWrap, lensCapsule, shutterCluster, flashBtn, lutBtn, menuBtn, settingsBtn)
            .forEach { detachChild(it) }
        detachChild(touchAreaRef)
        detachChild(histViewRef)

        touchAreaRef?.let { middleWrap.addView(it, FrameLayout.LayoutParams(-1, -1)) }
        histViewRef?.let {
            middleWrap.addView(it, FrameLayout.LayoutParams(dp(88), dp(40), Gravity.TOP or Gravity.END).apply {
                topMargin = dp(8); rightMargin = dp(10)
            })
        }

        lensCapsule.setOrientationMode(isLandscape)
        shutterCluster.setOrientationMode(isLandscape)

        if (!isLandscape) {
            // Portrait: Top bar (⚡ | thin EXIF | ⚙), Viewfinder, LensCapsule, ShutterCluster
            rootRow.orientation = LinearLayout.VERTICAL

            val topRow = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(4), dp(2), dp(4), dp(2))
            }
            topRow.addView(flashBtn, LinearLayout.LayoutParams(dp(44), dp(44)))
            topRow.addView(lutBtn, LinearLayout.LayoutParams(dp(44), dp(44)))
            topRow.addView(exifBar, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            topRow.addView(menuBtn, LinearLayout.LayoutParams(dp(44), dp(44)))
            topRow.addView(settingsBtn, LinearLayout.LayoutParams(dp(44), dp(44)))
            rootRow.addView(topRow, LinearLayout.LayoutParams(-1, dp(46)))

            rootRow.addView(middleWrap, LinearLayout.LayoutParams(-1, 0, 1f))

            lensWrap.addView(lensCapsule, FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER
            ))
            rootRow.addView(lensWrap, LinearLayout.LayoutParams(-1, dp(56)))
            rootRow.addView(shutterCluster, LinearLayout.LayoutParams(-1, dp(78)))
        } else {
            // Landscape: Left 52dp (4 icons) | Center (thin EXIF + Viewfinder) | LensCapsule 54dp | ShutterCluster 72dp
            rootRow.orientation = LinearLayout.HORIZONTAL

            toolRail.orientation = LinearLayout.VERTICAL
            toolRail.setPadding(dp(2), dp(14), dp(2), dp(14))
            for (btn in listOf(flashBtn, lutBtn, menuBtn, settingsBtn)) {
                toolRail.addView(btn, LinearLayout.LayoutParams(dp(46), 0, 1f))
            }
            rootRow.addView(toolRail, LinearLayout.LayoutParams(dp(52), -1))

            centerCol.addView(exifBar, LinearLayout.LayoutParams(-1, dp(24)))
            centerCol.addView(middleWrap, LinearLayout.LayoutParams(-1, 0, 1f))
            rootRow.addView(centerCol, LinearLayout.LayoutParams(0, -1, 1f))

            lensWrap.addView(lensCapsule, FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER
            ))
            rootRow.addView(lensWrap, LinearLayout.LayoutParams(dp(56), -1))
            rootRow.addView(shutterCluster, LinearLayout.LayoutParams(dp(72), -1))
        }
    }

    override fun render(state: ChromeState, showTransientZoom: Boolean) {
        lastState = state
        val cfg = state.config
        val accent = cfg.accent.color
        val onAccent = cfg.accent.onColor
        val lens = state.activeLens

        val flashOn = state.settings.flash != FlashOption.OFF && lens?.supportsFlash == true
        flashBtn.setIcon(ChromeFormat.flashIconRes(state.settings.flash, lens?.supportsFlash == true))
        flashBtn.setActive(flashOn, accent, if (lens?.supportsFlash == true) 1f else 0.35f)

        val hasLook = state.lutPanelOpen || state.styleBadge != null
        lutBtn.setActive(hasLook, accent)

        val menuHighlights = quickMenuOpen || state.proPanelOpen || state.modePanelOpen ||
            state.shootingMode != ShootingMode.STANDARD || cfg.timerSeconds > 0
        menuBtn.setActive(menuHighlights, accent)
        settingsBtn.setActive(state.settingsOpen, accent)

        // Thin EXIF line + RAW toggle
        updateTelemetry(state)

        val rawOn = state.settings.rawEnabled && lens?.supportsRaw == true
        rawTag.text = if (rawOn) "RAW" else "JPG"
        rawTag.alpha = if (lens?.supportsRaw == true) 1f else 0.35f
        rawTag.setTextColor(if (rawOn) accent else 0xAAFFFFFF.toInt())
        rawTag.background = GradientDrawable().apply {
            setColor(if (rawOn) Color.argb(48, Color.red(accent), Color.green(accent), Color.blue(accent)) else 0x33FFFFFF)
            cornerRadius = dp(6).toFloat()
        }

        lensCapsule.setStyle(accent, onAccent, cfg.glassOpacityPct, transparentCapsule = true)
        lensCapsule.updateState(state.allLenses, lens, state.settings.zoomRatio, showTransientZoom)
        val restrict60 = state.isVideoMode && cfg.videoFps == com.x100p.camera.VideoFps.FPS_60
        lensCapsule.updateVideoControls(state.isVideoMode, state.isRecordingVideo, state.videoSpecTag, state.videoPanelOpen, restrict60)

        shutterCluster.applyVisualStyle(accent, cfg.glassOpacityPct, lens?.isFront == true)
        shutterCluster.setThumbnail(state.lastThumb)
        shutterCluster.setTimerProgress(state.timerRemaining, cfg.timerSeconds)
        shutterCluster.setBurstCount(state.burstCount)
        shutterCluster.setVideoState(state.isVideoMode, state.isRecordingVideo)
    }

    override fun updateTelemetry(state: ChromeState) {
        lastState = state
        val cfg = state.config
        val lens = state.activeLens
        exifBar.visibility = if (cfg.showTelemetry) View.VISIBLE else View.INVISIBLE
        val t = state.telemetry
        if (lens != null && t != null) {
            val eqMm = (lens.focal35mm * t.zoomRatio).roundToInt()
            val evVal = state.settings.evSteps * lens.aeCompStep.toFloat()
            val evTxt = if (kotlin.math.abs(evVal) < 0.05f) "±0" else String.format(Locale.US, "%+.1f", evVal)
            val lockTxt = if (state.isAfAeLocked) "  AE/AF L" else ""
            exifText.text = if (isLand) {
                "${eqMm}mm   ${ChromeFormat.formatAperture(lens.aperture)}   ${ChromeFormat.formatShutter(t.exposureNs)}   ISO${t.iso}   $evTxt$lockTxt"
            } else {
                "${eqMm}mm ${ChromeFormat.formatAperture(lens.aperture)} ${ChromeFormat.formatShutter(t.exposureNs)} ISO${t.iso}"
            }
        }
    }

    override fun safeInsetsDp(isLandscape: Boolean, config: AppConfig): ChromeInsetsDp =
        if (isLandscape) ChromeInsetsDp(left = 52, top = 24, right = 56 + 72, bottom = 6)
        else ChromeInsetsDp(left = 0, top = 46, right = 0, bottom = 56 + 78)

    override fun onCaptureFrameChanged(
        frameRect: RectF,
        screenW: Int,
        screenH: Int,
        hostLeftInsetPx: Int,
        hostRightInsetPx: Int
    ) {
        if (!::exifBar.isInitialized) return
        val lp = exifBar.layoutParams as? LinearLayout.LayoutParams ?: return
        if (!isLand) {
            if (lp.leftMargin != 0 || lp.rightMargin != 0) {
                lp.leftMargin = 0; lp.rightMargin = 0; exifBar.layoutParams = lp
            }
            return
        }
        val colLeft = (hostLeftInsetPx + dp(52)).toFloat()
        val colRight = (screenW - hostRightInsetPx - dp(56 + 72)).toFloat()
        if (colRight <= colLeft + dp(80)) return
        val targetCx = frameRect.centerX().coerceIn(colLeft + dp(40), colRight - dp(40))
        val halfW = (minOf(targetCx - colLeft, colRight - targetCx) - dp(4)).coerceAtLeast(dp(100).toFloat())
        val leftM = (targetCx - halfW - colLeft).roundToInt().coerceAtLeast(0)
        val rightM = (colRight - (targetCx + halfW)).roundToInt().coerceAtLeast(0)
        if (lp.leftMargin != leftM || lp.rightMargin != rightM) {
            lp.leftMargin = leftM; lp.rightMargin = rightM; exifBar.layoutParams = lp
        }
    }

    override fun portraitSheetBottomDp(config: AppConfig): Int = 56 + 78
    override fun landscapeLeftRailDp(): Int = 52

    override fun dismissLocalPopups(): Boolean {
        if (quickMenuOpen) {
            quickMenuOpen = false
            actions.onHideCustomPanel()
            return true
        }
        return false
    }

    /**
     * Leica Quick Menu 3x3 grid (Section 2.3):
     * Tỷ lệ, RAW, Chế độ, Pro, Timer, Lưới, Peaking, Zebra, Cân bằng
     */
    private fun openQuickMenuGrid() {
        val st = lastState ?: return
        if (quickMenuOpen && actions.isCustomPanelOpen()) {
            quickMenuOpen = false
            actions.onHideCustomPanel()
            return
        }
        quickMenuOpen = true
        val cfg = st.config
        val accent = cfg.accent.color

        val container = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(10), dp(12), dp(10))
        }
        val title = TextView(ctx).apply {
            text = "MENU NHANH"
            textSize = 11f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(accent)
            setPadding(dp(4), 0, 0, dp(8))
        }
        container.addView(title)

        data class GridAction(val label: String, val value: String, val active: Boolean, val onClick: () -> Unit)
        val items = listOf(
            GridAction("Tỷ lệ", cfg.aspectRatio.label, cfg.aspectRatio != AspectRatioOption.RATIO_4_3) {
                actions.onCycleAspect(); openQuickMenuGridRefresh()
            },
            GridAction("Định dạng", if (st.settings.rawEnabled) "RAW+J" else "JPG", st.settings.rawEnabled) {
                actions.onToggleRaw(); openQuickMenuGridRefresh()
            },
            GridAction("Chế độ", st.shootingMode.shortTag, st.shootingMode != ShootingMode.STANDARD) {
                quickMenuOpen = false; actions.onHideCustomPanel(); actions.onToggleModePanel()
            },
            GridAction("Chỉnh tay", "Pro", st.proPanelOpen) {
                quickMenuOpen = false; actions.onHideCustomPanel(); actions.onTogglePro()
            },
            GridAction("Hẹn giờ", if (cfg.timerSeconds > 0) "${cfg.timerSeconds}s" else "Tắt", cfg.timerSeconds > 0) {
                actions.onCycleTimer(); openQuickMenuGridRefresh()
            },
            GridAction("Lưới 3×3", if (cfg.showGrid) "Bật" else "Tắt", cfg.showGrid) {
                actions.onUpdateConfig { it.copy(showGrid = !it.showGrid) }; openQuickMenuGridRefresh()
            },
            GridAction("Peaking", if (cfg.showFocusPeaking) "Bật" else "Tắt", cfg.showFocusPeaking) {
                actions.onUpdateConfig { it.copy(showFocusPeaking = !it.showFocusPeaking) }; openQuickMenuGridRefresh()
            },
            GridAction("Zebra", if (cfg.showZebra) "Bật" else "Tắt", cfg.showZebra) {
                actions.onUpdateConfig { it.copy(showZebra = !it.showZebra) }; openQuickMenuGridRefresh()
            },
            GridAction("Cân bằng", if (cfg.showLeveler) "Bật" else "Tắt", cfg.showLeveler) {
                actions.onUpdateConfig { it.copy(showLeveler = !it.showLeveler) }; openQuickMenuGridRefresh()
            }
        )

        items.chunked(3).forEachIndexed { rIdx, rowItems ->
            val row = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
            }
            rowItems.forEachIndexed { cIdx, item ->
                val cell = LinearLayout(ctx).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER
                    setPadding(dp(6), dp(9), dp(6), dp(9))
                    background = GradientDrawable().apply {
                        setColor(if (item.active) Color.argb(54, Color.red(accent), Color.green(accent), Color.blue(accent)) else 0x33FFFFFF)
                        cornerRadius = dp(12).toFloat()
                        if (item.active) setStroke(dp(1), accent)
                    }
                    setOnClickListener { item.onClick() }
                }
                val valTv = TextView(ctx).apply {
                    text = item.value
                    textSize = 12f
                    typeface = Typeface.DEFAULT_BOLD
                    gravity = Gravity.CENTER
                    setTextColor(if (item.active) accent else Color.WHITE)
                }
                val lblTv = TextView(ctx).apply {
                    text = item.label
                    textSize = 9.5f
                    gravity = Gravity.CENTER
                    setTextColor(0xBBFFFFFF.toInt())
                }
                cell.addView(valTv)
                cell.addView(lblTv)
                row.addView(cell, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (cIdx > 0) leftMargin = dp(6)
                })
            }
            container.addView(row, LinearLayout.LayoutParams(-1, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                if (rIdx > 0) topMargin = dp(6)
            })
        }

        actions.onShowCustomPanel(container)
    }

    private fun openQuickMenuGridRefresh() {
        rootRow.postDelayed({
            if (quickMenuOpen && actions.isCustomPanelOpen()) openQuickMenuGrid()
        }, 60L)
    }

    private fun openAspectQuickSheet() {
        val st = lastState ?: return
        val accent = st.config.accent.color
        val onAccent = st.config.accent.onColor
        quickMenuOpen = true

        val box = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(10), dp(12), dp(10))
        }
        val title = TextView(ctx).apply {
            text = "CHỌN TỶ LỆ KHUNG HÌNH"
            textSize = 11f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(accent)
            setPadding(dp(2), 0, 0, dp(8))
        }
        box.addView(title)

        AspectRatioOption.values().toList().chunked(3).forEachIndexed { rIdx, chunk ->
            val row = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
            chunk.forEachIndexed { cIdx, ar ->
                val sel = ar == st.config.aspectRatio
                val tv = TextView(ctx).apply {
                    text = ar.label
                    textSize = 12f
                    typeface = if (sel) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
                    gravity = Gravity.CENTER
                    setTextColor(if (sel) onAccent else Color.WHITE)
                    background = GradientDrawable().apply {
                        setColor(if (sel) accent else 0x33FFFFFF)
                        cornerRadius = dp(10).toFloat()
                    }
                    setPadding(dp(8), dp(9), dp(8), dp(9))
                    setOnClickListener {
                        quickMenuOpen = false
                        actions.onHideCustomPanel()
                        actions.onSelectAspect(ar)
                    }
                }
                row.addView(tv, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (cIdx > 0) leftMargin = dp(6)
                })
            }
            box.addView(row, LinearLayout.LayoutParams(-1, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                if (rIdx > 0) topMargin = dp(6)
            })
        }
        actions.onShowCustomPanel(box)
    }

    private fun detachChild(v: View?) {
        (v?.parent as? ViewGroup)?.removeView(v)
    }

    private fun dp(v: Int): Int = (v * density).roundToInt()
}
