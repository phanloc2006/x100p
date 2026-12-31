package com.x100p.camera.ui

import android.graphics.Bitmap
import android.graphics.RectF
import android.view.View
import android.view.ViewGroup
import com.x100p.camera.AppConfig
import com.x100p.camera.AspectRatioOption
import com.x100p.camera.AwbOption
import com.x100p.camera.CameraSettings
import com.x100p.camera.FrameBorderStyle
import com.x100p.camera.LensInfo
import com.x100p.camera.R
import com.x100p.camera.ShootingMode
import com.x100p.camera.Telemetry
import com.x100p.camera.FlashOption
import java.util.Locale
import kotlin.math.roundToInt

data class ChromeInsetsDp(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int
)

data class ChromeState(
    val config: AppConfig,
    val allLenses: List<LensInfo>,
    val activeLens: LensInfo?,
    val settings: CameraSettings,
    val shootingMode: ShootingMode,
    val styleBadge: String?,
    val lutPanelOpen: Boolean,
    val proPanelOpen: Boolean,
    val modePanelOpen: Boolean,
    val settingsOpen: Boolean,
    val telemetry: Telemetry?,
    val isAfAeLocked: Boolean,
    val timerRemaining: Int,
    val burstCount: Int,
    val lastThumb: Bitmap?,
    val isVideoMode: Boolean = false,
    val isRecordingVideo: Boolean = false,
    val videoPanelOpen: Boolean = false,
    val videoSpecTag: String = "4K 30p"
)

interface ChromeActions {
    fun onCycleFlash()
    fun onCycleAspect()
    fun onSelectAspect(aspect: AspectRatioOption)
    fun onToggleRaw()
    fun onToggleLut(tabIndex: Int = 0)
    fun onTogglePro()
    fun onToggleModePanel()
    fun onSelectShootingMode(mode: ShootingMode)
    fun onCycleTimer()
    fun onOpenSettings()
    fun onSelectLens(lens: LensInfo)
    fun onResetZoom()
    fun onApplyZoom(zoom: Float)
    fun onShutterTap()
    fun onBurstStart()
    fun onBurstEnd()
    fun onFlipCamera()
    fun onOpenGallery()
    fun onToggleCaptureMode()
    fun onToggleVideoPanel()

    // Direct Pro / Scale Dial controls (used by Hasselblad Pro Parameter Bar)
    fun onSetEvSteps(steps: Int)
    fun onSetManualIso(iso: Int?)
    fun onSetManualShutter(ns: Long?)
    fun onSetManualFocus(diopter: Float?)
    fun onSetAwb(awb: AwbOption)
    fun onMfDragStart()
    fun onMfDragEnd()

    // Quick config toggle (used by Leica 3x3 Quick Menu)
    fun onUpdateConfig(transform: (AppConfig) -> AppConfig)

    // Shared floating PanelSheet control
    fun onShowCustomPanel(view: View)
    fun onHideCustomPanel()
    fun isCustomPanelOpen(): Boolean
}

interface CameraChrome {
    val frameBorderStyle: FrameBorderStyle
    val supportsHorizontalModeSwipe: Boolean

    fun attach(host: ViewGroup, touchArea: View, histogramView: View)
    fun detach()
    fun arrange(isLandscape: Boolean, config: AppConfig)
    fun render(state: ChromeState, showTransientZoom: Boolean = false)
    fun updateTelemetry(state: ChromeState)
    fun onCaptureFrameChanged(frameRect: RectF, screenW: Int, screenH: Int, hostLeftInsetPx: Int, hostRightInsetPx: Int) {}
    fun safeInsetsDp(isLandscape: Boolean, config: AppConfig): ChromeInsetsDp
    fun portraitSheetBottomDp(config: AppConfig): Int
    fun landscapeLeftRailDp(): Int
    fun dismissLocalPopups(): Boolean = false
}

object ChromeFormat {
    fun flashIconRes(flash: FlashOption, supported: Boolean): Int = when {
        !supported || flash == FlashOption.OFF -> R.drawable.ic_flash_off
        flash == FlashOption.AUTO -> R.drawable.ic_flash_auto
        flash == FlashOption.ON -> R.drawable.ic_flash_on
        else -> R.drawable.ic_flash_torch
    }

    fun formatAperture(ap: Float): String {
        val s = String.format(Locale.US, "%.2f", ap)
        return "f/" + s.trimEnd('0').let { if (it.endsWith(".")) "${it}0" else it }
    }

    fun formatShutter(ns: Long): String {
        if (ns <= 0L) return "--"
        val sec = ns / 1_000_000_000.0
        return if (sec >= 0.5) String.format(Locale.US, "%.1fs", sec)
        else "1/${(1.0 / sec).roundToInt().coerceAtLeast(1)}"
    }

    fun formatFocus(diopter: Float?): String {
        if (diopter == null) return "AF"
        if (diopter < 0.06f) return "∞"
        val m = 1.0f / diopter
        return if (m >= 1.0f) String.format(Locale.US, "%.1fm", m)
        else "${(m * 100f).roundToInt()}cm"
    }
}
