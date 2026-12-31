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
import com.x100p.camera.AwbOption
import com.x100p.camera.FlashOption
import com.x100p.camera.FrameBorderStyle
import com.x100p.camera.LensInfo
import com.x100p.camera.R
import com.x100p.camera.ShootingMode
import com.x100p.camera.ui.components.CameraIconButton
import com.x100p.camera.ui.components.LensCapsule
import com.x100p.camera.ui.components.ScaleDialView
import com.x100p.camera.ui.components.ShutterCluster
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Style B — Hasselblad Pro (Section 3):
 *  - Left rail (56dp): Flash, Aspect, LUT/Film, Recipe, Timer, Settings
 *  - Fixed Parameter Bar (40dp) at bottom: MODE | ISO | Shutter | EV | WB | Focus | RAW
 *  - Tapping ISO / Shutter / EV / Focus opens an interactive horizontal ScaleDialView with inertia & CLOCK_TICK haptics
 *  - Adjusting Focus automatically triggers 2.8x GPU Focus Loupe + Focus Peaking
 *  - Live Histogram top-right of capture frame
 */
class HasselbladChrome(
    private val ctx: Context,
    private val actions: ChromeActions
) : CameraChrome {

    private companion object {
        val ISO_STOPS = intArrayOf(50, 64, 80, 100, 125, 160, 200, 250, 320, 400, 500, 640, 800, 1000, 1250, 1600, 2000, 2500, 3200, 4000, 5000, 6400, 8000, 10000, 12800)
        val SHUTTER_STOPS_NS = longArrayOf(
            250_000L, 500_000L, 1_000_000L, 2_000_000L, 4_000_000L,
            8_000_000L, 16_666_667L, 33_333_333L, 66_666_667L,
            125_000_000L, 250_000_000L, 500_000_000L,
            1_000_000_000L, 2_000_000_000L, 4_000_000_000L, 8_000_000_000L, 15_000_000_000L
        )
    }

    private val density = ctx.resources.displayMetrics.density
    override val frameBorderStyle = FrameBorderStyle.HAIRLINE
    override val supportsHorizontalModeSwipe = false

    private var host: ViewGroup? = null
    private lateinit var rootRow: LinearLayout
    private lateinit var toolRail: LinearLayout
    private lateinit var centerCol: LinearLayout
    private lateinit var middleWrap: FrameLayout
    private lateinit var dialTray: LinearLayout
    private lateinit var dialHeader: LinearLayout
    private lateinit var dialTitleText: TextView
    private lateinit var dialAutoBtn: TextView
    private lateinit var scaleDial: ScaleDialView
    private lateinit var pillChoiceRow: LinearLayout
    private lateinit var paramBar: LinearLayout
    private lateinit var lensWrap: FrameLayout

    private lateinit var flashBtn: CameraIconButton
    private lateinit var aspectBtn: CameraIconButton
    private lateinit var lutBtn: CameraIconButton
    private lateinit var recipeBtn: CameraIconButton
    private lateinit var timerBtn: CameraIconButton
    private lateinit var settingsBtn: CameraIconButton
    private lateinit var lensCapsule: LensCapsule
    private lateinit var shutterCluster: ShutterCluster

    private var touchAreaRef: View? = null
    private var histViewRef: View? = null
    private var isLand = false
    private var lastState: ChromeState? = null
    private var activeSlot: String? = null // "mode", "iso", "shutter", "ev", "wb", "focus"

    private var currentIsoStops: List<Int> = emptyList()
    private var currentShutterStops: List<Long> = emptyList()
    private var currentEvStops: List<Int> = emptyList()

    private data class SlotViews(val cell: LinearLayout, val lbl: TextView, val valTv: TextView)
    private val slotViewMap = LinkedHashMap<String, SlotViews>()
    private var builtSlotKeys: List<String> = emptyList()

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
        aspectBtn = CameraIconButton(ctx, R.drawable.ic_aspect) { actions.onCycleAspect() }
        lutBtn = CameraIconButton(ctx, R.drawable.ic_lut) { actions.onToggleLut(0) }
        recipeBtn = CameraIconButton(ctx, R.drawable.ic_recipe) { actions.onToggleLut(2) }
        timerBtn = CameraIconButton(ctx, R.drawable.ic_timer) { actions.onCycleTimer() }
        settingsBtn = CameraIconButton(ctx, R.drawable.ic_settings) { actions.onOpenSettings() }

        // Interactive Scale Dial Tray (appears directly above Parameter Bar when a slot is tapped)
        dialTray = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), dp(6), dp(10), dp(6))
            visibility = View.GONE
            isClickable = true
        }
        dialHeader = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(2), 0, dp(2), dp(2))
        }
        dialTitleText = TextView(ctx).apply {
            typeface = Typeface.MONOSPACE
            textSize = 11f
            setTextColor(Color.WHITE)
        }
        dialAutoBtn = TextView(ctx).apply {
            text = "A · Tự động"
            textSize = 10.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            setPadding(dp(9), dp(3), dp(9), dp(3))
            setOnClickListener { resetActiveSlotToAuto() }
        }
        val dialCloseBtn = TextView(ctx).apply {
            text = "✕"
            textSize = 11f
            setTextColor(0xAAFFFFFF.toInt())
            setPadding(dp(8), dp(2), dp(4), dp(2))
            setOnClickListener { closeDialTray() }
        }
        dialHeader.addView(dialTitleText, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        dialHeader.addView(dialAutoBtn)
        dialHeader.addView(dialCloseBtn)
        dialTray.addView(dialHeader)

        scaleDial = ScaleDialView(ctx)
        dialTray.addView(scaleDial, LinearLayout.LayoutParams(-1, dp(42)))

        pillChoiceRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            visibility = View.GONE
            setPadding(0, dp(4), 0, dp(2))
        }
        dialTray.addView(pillChoiceRow, LinearLayout.LayoutParams(-1, LinearLayout.LayoutParams.WRAP_CONTENT))

        // Fixed bottom Parameter Bar (40dp)
        paramBar = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(dp(4), dp(2), dp(4), dp(2))
        }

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
        activeSlot = null
        builtSlotKeys = emptyList()
        slotViewMap.clear()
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
        listOf(toolRail, centerCol, middleWrap, dialTray, paramBar, lensWrap, lensCapsule, shutterCluster,
            flashBtn, aspectBtn, lutBtn, recipeBtn, timerBtn, settingsBtn).forEach { detachChild(it) }
        detachChild(touchAreaRef)
        detachChild(histViewRef)

        touchAreaRef?.let { middleWrap.addView(it, FrameLayout.LayoutParams(-1, -1)) }
        histViewRef?.let {
            middleWrap.addView(it, FrameLayout.LayoutParams(dp(92), dp(42), Gravity.TOP or Gravity.END).apply {
                topMargin = dp(8); rightMargin = dp(10)
            })
        }
        middleWrap.addView(dialTray, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM
        ).apply { leftMargin = dp(6); rightMargin = dp(6); bottomMargin = dp(4) })

        lensCapsule.setOrientationMode(isLandscape)
        shutterCluster.setOrientationMode(isLandscape)

        val tools = listOf(flashBtn, aspectBtn, lutBtn, recipeBtn, timerBtn, settingsBtn)
        if (!isLandscape) {
            rootRow.orientation = LinearLayout.VERTICAL
            toolRail.orientation = LinearLayout.HORIZONTAL
            toolRail.setPadding(dp(4), dp(2), dp(4), dp(2))
            for (b in tools) {
                toolRail.addView(b, LinearLayout.LayoutParams(0, dp(44), 1f))
            }
            rootRow.addView(toolRail, LinearLayout.LayoutParams(-1, dp(46)))
            rootRow.addView(middleWrap, LinearLayout.LayoutParams(-1, 0, 1f))
            rootRow.addView(paramBar, LinearLayout.LayoutParams(-1, dp(44)))

            lensWrap.addView(lensCapsule, FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER
            ))
            rootRow.addView(lensWrap, LinearLayout.LayoutParams(-1, dp(52)))
            rootRow.addView(shutterCluster, LinearLayout.LayoutParams(-1, dp(76)))
        } else {
            rootRow.orientation = LinearLayout.HORIZONTAL
            toolRail.orientation = LinearLayout.VERTICAL
            toolRail.setPadding(dp(2), dp(6), dp(2), dp(6))
            for (b in tools) {
                toolRail.addView(b, LinearLayout.LayoutParams(dp(48), 0, 1f))
            }
            rootRow.addView(toolRail, LinearLayout.LayoutParams(dp(56), -1))

            centerCol.addView(middleWrap, LinearLayout.LayoutParams(-1, 0, 1f))
            centerCol.addView(paramBar, LinearLayout.LayoutParams(-1, dp(42)))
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

        aspectBtn.setActive(cfg.aspectRatio != com.x100p.camera.AspectRatioOption.RATIO_4_3, accent)
        aspectBtn.setMiniBadge(cfg.aspectRatio.label)
        lutBtn.setActive(state.lutPanelOpen || state.styleBadge != null, accent)
        recipeBtn.setActive(state.lutPanelOpen, accent)
        timerBtn.setActive(cfg.timerSeconds > 0, accent)
        timerBtn.setMiniBadge(if (cfg.timerSeconds > 0) "${cfg.timerSeconds}s" else null)
        settingsBtn.setActive(state.settingsOpen, accent)

        val trayAlpha = (155 + cfg.glassOpacityPct * 80 / 100).coerceIn(155, 238)
        dialTray.background = GradientDrawable().apply {
            setColor(Color.argb(trayAlpha, 14, 16, 22))
            cornerRadius = dp(14).toFloat()
            setStroke(dp(1), 0x44FFFFFF)
        }
        paramBar.background = GradientDrawable().apply {
            setColor(Color.argb((120 + cfg.glassOpacityPct * 110 / 100).coerceIn(120, 235), 12, 14, 18))
            cornerRadius = dp(12).toFloat()
            setStroke(dp(1), 0x2EFFFFFF)
        }
        dialAutoBtn.background = GradientDrawable().apply {
            setColor(0x33FFFFFF)
            cornerRadius = dp(10).toFloat()
        }
        scaleDial.accentColor = accent
        scaleDial.hapticsEnabled = cfg.dialHaptics

        rebuildParameterBar(state)
        if (activeSlot != null) refreshDialTray(state)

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
        rebuildParameterBar(state)
        if (activeSlot == "iso" || activeSlot == "shutter") {
            refreshDialTray(state)
        }
    }

    private fun rebuildParameterBar(state: ChromeState) {
        val cfg = state.config
        val accent = cfg.accent.color
        val lens = state.activeLens
        val s = state.settings
        val t = state.telemetry

        if (builtSlotKeys != cfg.paramBarSlots || paramBar.childCount != cfg.paramBarSlots.size) {
            paramBar.removeAllViews()
            slotViewMap.clear()
            builtSlotKeys = cfg.paramBarSlots.toList()
            for (slot in builtSlotKeys) {
                val cell = LinearLayout(ctx).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER
                    setPadding(dp(2), dp(2), dp(2), dp(2))
                    setOnClickListener { onParamSlotClicked(slot) }
                }
                val lbl = TextView(ctx).apply {
                    textSize = 7.8f
                    typeface = Typeface.DEFAULT_BOLD
                    gravity = Gravity.CENTER
                    maxLines = 1
                }
                val valTv = TextView(ctx).apply {
                    textSize = 11f
                    fontFeatureSettings = "tnum"
                    typeface = Typeface.DEFAULT_BOLD
                    gravity = Gravity.CENTER
                    maxLines = 1
                }
                cell.addView(lbl)
                cell.addView(valTv)
                paramBar.addView(cell, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f))
                slotViewMap[slot] = SlotViews(cell, lbl, valTv)
            }
        }

        for (slot in builtSlotKeys) {
            val sv = slotViewMap[slot] ?: continue
            val (topLabel, valueText, isManual) = when (slot) {
                "mode" -> Triple("MODE", state.shootingMode.shortTag, state.shootingMode != ShootingMode.STANDARD)
                "iso" -> {
                    val iso = s.manualIso
                    val autoIso = t?.iso ?: 100
                    Triple("ISO", if (iso != null) "$iso" else "${autoIso}A", iso != null)
                }
                "shutter" -> {
                    val sh = s.manualShutterNs
                    val autoSh = t?.exposureNs ?: 16_666_667L
                    Triple("TỐC", if (sh != null) ChromeFormat.formatShutter(sh) else "${ChromeFormat.formatShutter(autoSh)}A", sh != null)
                }
                "ev" -> {
                    val ev = if (lens != null) s.evSteps * lens.aeCompStep.toFloat() else 0f
                    val txt = if (abs(ev) < 0.05f) "±0.0" else String.format(Locale.US, "%+.1f", ev)
                    Triple("EV", txt, s.evSteps != 0)
                }
                "wb" -> Triple("WB", if (s.awb == AwbOption.AUTO) "A" else s.awb.label.take(4), s.awb != AwbOption.AUTO)
                "focus" -> {
                    val txt = when {
                        lens?.supportsAf != true -> "FF"
                        s.manualFocusDiopter != null -> ChromeFormat.formatFocus(s.manualFocusDiopter)
                        state.isAfAeLocked -> "AF·L"
                        else -> "AF"
                    }
                    Triple("NÉT", txt, s.manualFocusDiopter != null || state.isAfAeLocked)
                }
                "format" -> {
                    val raw = s.rawEnabled && lens?.supportsRaw == true
                    Triple("Đ.DẠNG", if (raw) "RAW" else "JPG", raw)
                }
                else -> continue
            }

            val selected = activeSlot == slot
            sv.lbl.text = topLabel
            sv.lbl.setTextColor(if (selected || isManual) accent else 0x88FFFFFF.toInt())
            sv.valTv.text = valueText
            sv.valTv.setTextColor(if (selected || isManual) accent else Color.WHITE)
            sv.cell.background = GradientDrawable().apply {
                setColor(if (selected) Color.argb(60, Color.red(accent), Color.green(accent), Color.blue(accent)) else Color.TRANSPARENT)
                cornerRadius = dp(8).toFloat()
                if (selected) setStroke(dp(1), accent)
            }
        }
    }

    private fun onParamSlotClicked(slot: String) {
        if (slot == "format") {
            actions.onToggleRaw()
            return
        }
        if (activeSlot == slot) {
            closeDialTray()
            return
        }
        activeSlot = slot
        dialTray.visibility = View.VISIBLE
        lastState?.let {
            configureDialForSlot(slot, it)
            rebuildParameterBar(it)
        }
    }

    private fun closeDialTray() {
        if (activeSlot == "focus") actions.onMfDragEnd()
        activeSlot = null
        dialTray.visibility = View.GONE
        lastState?.let { rebuildParameterBar(it) }
    }

    private fun resetActiveSlotToAuto() {
        when (activeSlot) {
            "iso" -> actions.onSetManualIso(null)
            "shutter" -> actions.onSetManualShutter(null)
            "ev" -> actions.onSetEvSteps(0)
            "focus" -> {
                actions.onMfDragEnd()
                actions.onSetManualFocus(null)
            }
            "wb" -> actions.onSetAwb(AwbOption.AUTO)
            "mode" -> actions.onSelectShootingMode(ShootingMode.STANDARD)
        }
    }

    private fun configureDialForSlot(slot: String, state: ChromeState) {
        val lens = state.activeLens ?: return
        val s = state.settings
        scaleDial.onStartInteract = null
        scaleDial.onIndexChanged = null
        scaleDial.onEndInteract = null

        when (slot) {
            "iso" -> {
                scaleDial.visibility = View.VISIBLE
                pillChoiceRow.visibility = View.GONE
                dialAutoBtn.visibility = View.VISIBLE
                currentIsoStops = ISO_STOPS.filter { it in lens.isoRange.lower..lens.isoRange.upper }
                    .ifEmpty { listOf(lens.isoRange.lower, lens.isoRange.upper) }
                val cur = s.manualIso ?: (state.telemetry?.iso ?: currentIsoStops.first())
                val idx = currentIsoStops.indices.minByOrNull { abs(currentIsoStops[it] - cur) } ?: 0
                scaleDial.setStops(currentIsoStops.map { it.toString() }, idx, majorInterval = 2, spacingDp = 24f)
                scaleDial.onIndexChanged = { i, fromUser ->
                    if (fromUser && i in currentIsoStops.indices) {
                        val v = currentIsoStops[i]
                        dialTitleText.text = "ISO: $v"
                        actions.onSetManualIso(v)
                    }
                }
            }
            "shutter" -> {
                scaleDial.visibility = View.VISIBLE
                pillChoiceRow.visibility = View.GONE
                dialAutoBtn.visibility = View.VISIBLE
                currentShutterStops = SHUTTER_STOPS_NS.filter { it in lens.exposureTimeRange.lower..lens.exposureTimeRange.upper }
                    .ifEmpty { listOf(lens.exposureTimeRange.lower, lens.exposureTimeRange.upper) }
                val cur = s.manualShutterNs ?: (state.telemetry?.exposureNs ?: 16_666_667L)
                val idx = currentShutterStops.indices.minByOrNull { abs(currentShutterStops[it] - cur) } ?: 0
                scaleDial.setStops(currentShutterStops.map { ChromeFormat.formatShutter(it) }, idx, majorInterval = 2, spacingDp = 24f)
                scaleDial.onIndexChanged = { i, fromUser ->
                    if (fromUser && i in currentShutterStops.indices) {
                        val ns = currentShutterStops[i]
                        dialTitleText.text = "Tốc độ: ${ChromeFormat.formatShutter(ns)}"
                        actions.onSetManualShutter(ns)
                    }
                }
            }
            "ev" -> {
                scaleDial.visibility = View.VISIBLE
                pillChoiceRow.visibility = View.GONE
                dialAutoBtn.visibility = View.VISIBLE
                val lo = lens.aeCompRange.lower
                val hi = lens.aeCompRange.upper
                currentEvStops = (lo..hi).toList()
                val stepF = lens.aeCompStep.toFloat()
                val labels = currentEvStops.map { st ->
                    val v = st * stepF
                    if (abs(v) < 0.05f) "0" else String.format(Locale.US, "%+.1f", v)
                }
                val idx = (s.evSteps - lo).coerceIn(0, (currentEvStops.size - 1).coerceAtLeast(0))
                scaleDial.setStops(labels, idx, majorInterval = 3, spacingDp = 16f)
                scaleDial.onIndexChanged = { i, fromUser ->
                    if (fromUser && i in currentEvStops.indices) {
                        val st = currentEvStops[i]
                        dialTitleText.text = String.format(Locale.US, "Bù sáng EV: %+.1f", st * stepF)
                        actions.onSetEvSteps(st)
                    }
                }
            }
            "focus" -> {
                pillChoiceRow.visibility = View.GONE
                dialAutoBtn.visibility = View.VISIBLE
                if (!lens.supportsAf) {
                    scaleDial.visibility = View.GONE
                    dialTitleText.text = "Tiêu cự cố định (không hỗ trợ MF)"
                } else {
                    scaleDial.visibility = View.VISIBLE
                    val total = 40
                    val labels = (0..total).map { i ->
                        val d = (i / total.toFloat()) * lens.minFocusDistance
                        if (i == 0) "∞" else ChromeFormat.formatFocus(d)
                    }
                    val curIdx = s.manualFocusDiopter?.let {
                        ((it / lens.minFocusDistance) * total).roundToInt().coerceIn(0, total)
                    } ?: 0
                    scaleDial.setStops(labels, curIdx, majorInterval = 5, spacingDp = 14f)
                    scaleDial.onStartInteract = { actions.onMfDragStart() }
                    scaleDial.onIndexChanged = { i, fromUser ->
                        if (fromUser) {
                            val d = (i / total.toFloat()) * lens.minFocusDistance
                            dialTitleText.text = "Lấy nét tay: ${ChromeFormat.formatFocus(d)}"
                            actions.onMfDragStart()
                            actions.onSetManualFocus(d)
                        }
                    }
                    scaleDial.onEndInteract = { actions.onMfDragEnd() }
                }
            }
            "wb" -> {
                scaleDial.visibility = View.GONE
                pillChoiceRow.visibility = View.VISIBLE
                dialAutoBtn.visibility = View.GONE
            }
            "mode" -> {
                scaleDial.visibility = View.GONE
                pillChoiceRow.visibility = View.VISIBLE
                dialAutoBtn.visibility = View.GONE
            }
        }
        refreshDialTray(state)
    }

    private fun refreshDialTray(state: ChromeState) {
        val lens = state.activeLens ?: return
        val s = state.settings
        val accent = state.config.accent.color
        val onAccent = state.config.accent.onColor
        dialTitleText.setTextColor(accent)

        when (activeSlot) {
            "iso" -> dialTitleText.text = if (s.manualIso == null) "ISO: Tự động (${state.telemetry?.iso ?: "--"})" else "ISO: ${s.manualIso}"
            "shutter" -> dialTitleText.text = if (s.manualShutterNs == null) "Tốc độ: Tự động (${ChromeFormat.formatShutter(state.telemetry?.exposureNs ?: 0L)})" else "Tốc độ: ${ChromeFormat.formatShutter(s.manualShutterNs)}"
            "ev" -> dialTitleText.text = String.format(Locale.US, "Bù sáng EV: %+.1f", s.evSteps * lens.aeCompStep.toFloat())
            "focus" -> dialTitleText.text = if (!lens.supportsAf) "Tiêu cự cố định" else if (s.manualFocusDiopter == null) "Lấy nét: Tự động (AF)" else "Lấy nét tay: ${ChromeFormat.formatFocus(s.manualFocusDiopter)}"
            "wb" -> {
                dialTitleText.text = "Cân bằng trắng: ${s.awb.label}"
                pillChoiceRow.removeAllViews()
                for (wb in AwbOption.values()) {
                    val sel = wb == s.awb
                    val tv = TextView(ctx).apply {
                        text = wb.label
                        textSize = 11f
                        typeface = if (sel) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
                        gravity = Gravity.CENTER
                        setTextColor(if (sel) onAccent else Color.WHITE)
                        background = GradientDrawable().apply {
                            setColor(if (sel) accent else 0x33FFFFFF)
                            cornerRadius = dp(10).toFloat()
                        }
                        setPadding(dp(6), dp(6), dp(6), dp(6))
                        setOnClickListener { actions.onSetAwb(wb) }
                    }
                    pillChoiceRow.addView(tv, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                        setMargins(dp(2), 0, dp(2), 0)
                    })
                }
            }
            "mode" -> {
                dialTitleText.text = "Chế độ: ${state.shootingMode.label}"
                pillChoiceRow.removeAllViews()
                for (m in ShootingMode.values()) {
                    val sel = m == state.shootingMode
                    val tv = TextView(ctx).apply {
                        text = m.shortTag
                        textSize = 11f
                        typeface = if (sel) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
                        gravity = Gravity.CENTER
                        setTextColor(if (sel) onAccent else Color.WHITE)
                        background = GradientDrawable().apply {
                            setColor(if (sel) accent else 0x33FFFFFF)
                            cornerRadius = dp(10).toFloat()
                        }
                        setPadding(dp(6), dp(6), dp(6), dp(6))
                        setOnClickListener {
                            actions.onSelectShootingMode(m)
                            if (m == ShootingMode.STREET || m == ShootingMode.STAGE || m == ShootingMode.MACRO) {
                                closeDialTray()
                                actions.onToggleModePanel()
                            }
                        }
                    }
                    pillChoiceRow.addView(tv, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                        setMargins(dp(2), 0, dp(2), 0)
                    })
                }
            }
        }
    }

    override fun safeInsetsDp(isLandscape: Boolean, config: AppConfig): ChromeInsetsDp =
        if (isLandscape) ChromeInsetsDp(left = 56, top = 6, right = 56 + 72, bottom = 44)
        else ChromeInsetsDp(left = 0, top = 46, right = 0, bottom = 44 + 52 + 76)

    override fun onCaptureFrameChanged(
        frameRect: RectF,
        screenW: Int,
        screenH: Int,
        hostLeftInsetPx: Int,
        hostRightInsetPx: Int
    ) {
        if (!::paramBar.isInitialized || !::dialTray.isInitialized) return
        if (!isLand) {
            (paramBar.layoutParams as? LinearLayout.LayoutParams)?.let { lp ->
                if (lp.leftMargin != dp(6) || lp.rightMargin != dp(6)) {
                    lp.leftMargin = dp(6)
                    lp.rightMargin = dp(6)
                    paramBar.layoutParams = lp
                }
            }
            (dialTray.layoutParams as? FrameLayout.LayoutParams)?.let { lp ->
                if (lp.leftMargin != dp(6) || lp.rightMargin != dp(6)) {
                    lp.leftMargin = dp(6)
                    lp.rightMargin = dp(6)
                    dialTray.layoutParams = lp
                }
            }
            return
        }

        val colLeft = (hostLeftInsetPx + dp(56)).toFloat()
        val colRight = (screenW - hostRightInsetPx - dp(56 + 72)).toFloat()
        if (colRight <= colLeft + dp(80)) return

        val targetCx = frameRect.centerX().coerceIn(colLeft + dp(40), colRight - dp(40))
        val availHalf = minOf(targetCx - colLeft, colRight - targetCx) - dp(4)
        val halfW = availHalf.coerceAtLeast(dp(100).toFloat())
        val leftM = (targetCx - halfW - colLeft).roundToInt().coerceAtLeast(0)
        val rightM = (colRight - (targetCx + halfW)).roundToInt().coerceAtLeast(0)

        (paramBar.layoutParams as? LinearLayout.LayoutParams)?.let { lp ->
            if (lp.leftMargin != leftM || lp.rightMargin != rightM) {
                lp.leftMargin = leftM
                lp.rightMargin = rightM
                paramBar.layoutParams = lp
            }
        }
        (dialTray.layoutParams as? FrameLayout.LayoutParams)?.let { lp ->
            if (lp.leftMargin != leftM || lp.rightMargin != rightM) {
                lp.leftMargin = leftM
                lp.rightMargin = rightM
                dialTray.layoutParams = lp
            }
        }
    }

    override fun portraitSheetBottomDp(config: AppConfig): Int = 44 + 52 + 76
    override fun landscapeLeftRailDp(): Int = 56

    override fun dismissLocalPopups(): Boolean {
        if (activeSlot != null) {
            closeDialTray()
            return true
        }
        return false
    }

    private fun detachChild(v: View?) {
        (v?.parent as? ViewGroup)?.removeView(v)
    }

    private fun dp(v: Int): Int = (v * density).roundToInt()
}
