package com.x100p.camera.ui

import android.content.Context
import android.graphics.Color
import android.graphics.RectF
import android.graphics.Typeface
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import com.x100p.camera.AppConfig
import com.x100p.camera.AspectRatioOption
import com.x100p.camera.FlashOption
import com.x100p.camera.FrameBorderStyle
import com.x100p.camera.R
import com.x100p.camera.ui.components.CameraIconButton
import com.x100p.camera.ui.components.LensCapsule
import com.x100p.camera.ui.components.ModeCarouselView
import com.x100p.camera.ui.components.ShutterCluster
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.roundToInt

/**
 * Style C — Quen thuộc kiểu vivo (Section 4):
 *  - Left rail (60dp): 5 icons (Đèn, Tỷ lệ, RAW, LUT/Phim, Cài đặt) with optional 9sp captions
 *  - Small 1-line EXIF strip (toggleable)
 *  - Bottom ModeCarouselView: Tự nhiên · CHUẨN · Đường phố · Sân khấu · Macro · Pro
 *  - Optional Zoom SeekBar controlled by showZoomSlider setting
 */
class FamiliarChrome(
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
    private lateinit var exifText: TextView
    private lateinit var middleWrap: FrameLayout
    private lateinit var zoomSliderWrap: LinearLayout
    private lateinit var zoomSeekBar: SeekBar
    private lateinit var modeCarousel: ModeCarouselView
    private lateinit var lensWrap: FrameLayout

    private lateinit var flashBtn: CameraIconButton
    private lateinit var aspectBtn: CameraIconButton
    private lateinit var rawBtn: CameraIconButton
    private lateinit var lutBtn: CameraIconButton
    private lateinit var settingsBtn: CameraIconButton
    private lateinit var lensCapsule: LensCapsule
    private lateinit var shutterCluster: ShutterCluster

    private var touchAreaRef: View? = null
    private var histViewRef: View? = null
    private var isLand = false
    private var lastState: ChromeState? = null
    private var updatingSlider = false

    override fun attach(host: ViewGroup, touchArea: View, histogramView: View) {
        this.host = host
        this.touchAreaRef = touchArea
        this.histViewRef = histogramView

        rootRow = LinearLayout(ctx)
        toolRail = LinearLayout(ctx).apply { gravity = Gravity.CENTER }
        centerCol = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        middleWrap = FrameLayout(ctx)
        lensWrap = FrameLayout(ctx)

        flashBtn = CameraIconButton(ctx, R.drawable.ic_flash_off, "Đèn") { actions.onCycleFlash() }
        aspectBtn = CameraIconButton(ctx, R.drawable.ic_aspect, "4:3") { actions.onCycleAspect() }
        rawBtn = CameraIconButton(ctx, R.drawable.ic_raw, "JPG") { actions.onToggleRaw() }
        lutBtn = CameraIconButton(ctx, R.drawable.ic_lut, "LUT") { actions.onToggleLut(0) }
        settingsBtn = CameraIconButton(ctx, R.drawable.ic_settings, "Cài đặt") { actions.onOpenSettings() }

        exifText = TextView(ctx).apply {
            textSize = 10f
            fontFeatureSettings = "tnum"
            typeface = Typeface.MONOSPACE
            gravity = Gravity.CENTER
            setTextColor(0xCCFFFFFF.toInt())
            setShadowLayer(3f, 0f, 1f, Color.BLACK)
            maxLines = 1
            setPadding(dp(8), dp(2), dp(8), dp(2))
        }

        zoomSliderWrap = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(18), dp(2), dp(18), dp(2))
        }
        zoomSeekBar = SeekBar(ctx).apply {
            max = 100
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                    if (fromUser && !updatingSlider) {
                        val lens = lastState?.activeLens ?: return
                        val maxZ = lens.maxZoom.coerceAtLeast(1f)
                        val z = if (p <= 0 || maxZ <= 1f) 1f else exp((p / 100.0) * ln(maxZ.toDouble())).toFloat().coerceIn(1f, maxZ)
                        actions.onApplyZoom(z)
                    }
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
        }
        zoomSliderWrap.addView(zoomSeekBar, LinearLayout.LayoutParams(-1, LinearLayout.LayoutParams.WRAP_CONTENT))

        modeCarousel = ModeCarouselView(
            ctx = ctx,
            onSelectMode = { mode ->
                actions.onSelectShootingMode(mode)
                if (mode == com.x100p.camera.ShootingMode.STREET ||
                    mode == com.x100p.camera.ShootingMode.STAGE ||
                    mode == com.x100p.camera.ShootingMode.MACRO
                ) {
                    actions.onToggleModePanel()
                }
            },
            onTogglePro = { actions.onTogglePro() }
        )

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
        listOf(toolRail, centerCol, exifText, middleWrap, zoomSliderWrap, modeCarousel, lensWrap, lensCapsule, shutterCluster,
            flashBtn, aspectBtn, rawBtn, lutBtn, settingsBtn).forEach { detachChild(it) }
        detachChild(touchAreaRef)
        detachChild(histViewRef)

        touchAreaRef?.let { middleWrap.addView(it, FrameLayout.LayoutParams(-1, -1)) }
        histViewRef?.let {
            middleWrap.addView(it, FrameLayout.LayoutParams(dp(90), dp(40), Gravity.TOP or Gravity.END).apply {
                topMargin = dp(8); rightMargin = dp(10)
            })
        }

        lensCapsule.setOrientationMode(isLandscape)
        shutterCluster.setOrientationMode(isLandscape)

        val tools = listOf(flashBtn, aspectBtn, rawBtn, lutBtn, settingsBtn)
        if (!isLandscape) {
            rootRow.orientation = LinearLayout.VERTICAL
            toolRail.orientation = LinearLayout.HORIZONTAL
            toolRail.setPadding(dp(6), dp(2), dp(6), dp(2))
            val railH = if (config.showIconLabels) dp(54) else dp(44)
            for (b in tools) {
                toolRail.addView(b, LinearLayout.LayoutParams(0, railH, 1f))
            }
            rootRow.addView(toolRail, LinearLayout.LayoutParams(-1, railH + dp(4)))
            rootRow.addView(exifText, LinearLayout.LayoutParams(-1, dp(20)))
            rootRow.addView(middleWrap, LinearLayout.LayoutParams(-1, 0, 1f))
            rootRow.addView(zoomSliderWrap, LinearLayout.LayoutParams(-1, dp(28)))

            lensWrap.addView(lensCapsule, FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER
            ))
            rootRow.addView(lensWrap, LinearLayout.LayoutParams(-1, dp(52)))
            rootRow.addView(modeCarousel, LinearLayout.LayoutParams(-1, dp(32)))
            rootRow.addView(shutterCluster, LinearLayout.LayoutParams(-1, dp(76)))
        } else {
            rootRow.orientation = LinearLayout.HORIZONTAL
            toolRail.orientation = LinearLayout.VERTICAL
            toolRail.setPadding(dp(2), dp(8), dp(2), dp(8))
            for (b in tools) {
                toolRail.addView(b, LinearLayout.LayoutParams(dp(56), 0, 1f))
            }
            rootRow.addView(toolRail, LinearLayout.LayoutParams(dp(60), -1))

            centerCol.addView(exifText, LinearLayout.LayoutParams(-1, dp(20)))
            centerCol.addView(middleWrap, LinearLayout.LayoutParams(-1, 0, 1f))
            centerCol.addView(zoomSliderWrap, LinearLayout.LayoutParams(-1, dp(28)))
            centerCol.addView(modeCarousel, LinearLayout.LayoutParams(-1, dp(32)))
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
        val showLabels = cfg.showIconLabels

        val flashOn = state.settings.flash != FlashOption.OFF && lens?.supportsFlash == true
        flashBtn.setIcon(ChromeFormat.flashIconRes(state.settings.flash, lens?.supportsFlash == true))
        flashBtn.setCaption(
            when (state.settings.flash) {
                FlashOption.OFF -> "Đèn"
                FlashOption.AUTO -> "Tự động"
                FlashOption.ON -> "Bật"
                FlashOption.TORCH -> "Pin"
            },
            showLabels
        )
        flashBtn.setActive(flashOn, accent, if (lens?.supportsFlash == true) 1f else 0.35f)

        aspectBtn.setCaption(cfg.aspectRatio.label, showLabels)
        aspectBtn.setActive(cfg.aspectRatio != AspectRatioOption.RATIO_4_3, accent)

        val rawOn = state.settings.rawEnabled && lens?.supportsRaw == true
        rawBtn.setCaption(if (rawOn) "RAW+J" else "JPG", showLabels)
        rawBtn.setActive(rawOn, accent, if (lens?.supportsRaw == true) 1f else 0.35f)

        lutBtn.setCaption(state.styleBadge?.take(7) ?: "LUT", showLabels)
        lutBtn.setActive(state.lutPanelOpen || state.styleBadge != null, accent)

        settingsBtn.setCaption("Cài đặt", showLabels)
        settingsBtn.setActive(state.settingsOpen, accent)

        updateTelemetry(state)

        zoomSliderWrap.visibility = if (cfg.showZoomSlider) View.VISIBLE else View.GONE
        if (cfg.showZoomSlider && lens != null && !zoomSeekBar.isPressed) {
            updatingSlider = true
            val maxZ = lens.maxZoom.coerceAtLeast(1f)
            zoomSeekBar.progress = if (state.settings.zoomRatio <= 1f || maxZ <= 1f) 0 else {
                ((ln(state.settings.zoomRatio.toDouble()) / ln(maxZ.toDouble())).coerceIn(0.0, 1.0) * 100.0).roundToInt()
            }
            updatingSlider = false
        }

        modeCarousel.updateState(state.shootingMode, state.proPanelOpen, accent)

        lensCapsule.setStyle(accent, onAccent, cfg.glassOpacityPct)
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
        exifText.visibility = if (cfg.showTelemetry) View.VISIBLE else View.GONE
        val t = state.telemetry
        if (lens != null && t != null) {
            val eqMm = (lens.focal35mm * t.zoomRatio).roundToInt()
            val lockTag = if (state.isAfAeLocked) " • AE/AF L" else ""
            exifText.text = "${eqMm}mm  ${ChromeFormat.formatAperture(lens.aperture)}  ISO${t.iso}  ${ChromeFormat.formatShutter(t.exposureNs)}$lockTag"
        }
    }

    override fun safeInsetsDp(isLandscape: Boolean, config: AppConfig): ChromeInsetsDp {
        val zoomExtra = if (config.showZoomSlider) 28 else 0
        val exifExtra = if (config.showTelemetry) 20 else 0
        return if (isLandscape) {
            ChromeInsetsDp(left = 60, top = exifExtra + 4, right = 56 + 72, bottom = 32 + zoomExtra)
        } else {
            val topRail = if (config.showIconLabels) 58 else 48
            ChromeInsetsDp(left = 0, top = topRail + exifExtra, right = 0, bottom = 32 + 52 + 76 + zoomExtra)
        }
    }

    override fun onCaptureFrameChanged(
        frameRect: RectF,
        screenW: Int,
        screenH: Int,
        hostLeftInsetPx: Int,
        hostRightInsetPx: Int
    ) {
        if (!::modeCarousel.isInitialized || !::exifText.isInitialized) return
        val targets = listOf(exifText, zoomSliderWrap, modeCarousel)
        if (!isLand) {
            for (v in targets) {
                (v.layoutParams as? LinearLayout.LayoutParams)?.let { lp ->
                    if (lp.leftMargin != 0 || lp.rightMargin != 0) {
                        lp.leftMargin = 0; lp.rightMargin = 0; v.layoutParams = lp
                    }
                }
            }
            return
        }
        val colLeft = (hostLeftInsetPx + dp(60)).toFloat()
        val colRight = (screenW - hostRightInsetPx - dp(56 + 72)).toFloat()
        if (colRight <= colLeft + dp(80)) return
        val targetCx = frameRect.centerX().coerceIn(colLeft + dp(40), colRight - dp(40))
        val halfW = (minOf(targetCx - colLeft, colRight - targetCx) - dp(4)).coerceAtLeast(dp(100).toFloat())
        val leftM = (targetCx - halfW - colLeft).roundToInt().coerceAtLeast(0)
        val rightM = (colRight - (targetCx + halfW)).roundToInt().coerceAtLeast(0)
        for (v in targets) {
            (v.layoutParams as? LinearLayout.LayoutParams)?.let { lp ->
                if (lp.leftMargin != leftM || lp.rightMargin != rightM) {
                    lp.leftMargin = leftM; lp.rightMargin = rightM; v.layoutParams = lp
                }
            }
        }
    }

    override fun portraitSheetBottomDp(config: AppConfig): Int =
        32 + 52 + 76 + if (config.showZoomSlider) 28 else 0

    override fun landscapeLeftRailDp(): Int = 60

    private fun detachChild(v: View?) {
        (v?.parent as? ViewGroup)?.removeView(v)
    }

    private fun dp(v: Int): Int = (v * density).roundToInt()
}
