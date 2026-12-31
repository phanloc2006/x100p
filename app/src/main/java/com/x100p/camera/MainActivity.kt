package com.x100p.camera

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.RectF
import android.graphics.SurfaceTexture
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.net.Uri
import android.opengl.GLSurfaceView
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.view.GestureDetector
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.OrientationEventListener
import android.view.ScaleGestureDetector
import android.view.Surface
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import com.x100p.camera.ui.CameraChrome
import com.x100p.camera.ui.ChromeActions
import com.x100p.camera.ui.ChromeState
import com.x100p.camera.ui.FamiliarChrome
import com.x100p.camera.ui.HasselbladChrome
import com.x100p.camera.ui.LeicaChrome
import com.x100p.camera.ui.components.PanelSheet
import com.x100p.camera.ui.components.ToastPill
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

class MainActivity : Activity(), CameraListener, SensorEventListener {

    private companion object {
        const val REQ_CAMERA = 100
        const val REQ_IMPORT_LUT = 101
        const val REQ_RECORD_AUDIO = 102
        const val TEXT_MUTED = 0xFFAAAAAA.toInt()

        const val STREET_SHUTTER_FLOOR_NS = 4_000_000L // 1/250s
        const val STAGE_SHUTTER_FLOOR_NS = 3_125_000L  // 1/320s

        val SHUTTER_STOPS_NS = longArrayOf(
            250_000L, 500_000L, 1_000_000L, 2_000_000L, 4_000_000L,
            8_000_000L, 16_666_667L, 33_333_333L, 66_666_667L,
            125_000_000L, 250_000_000L, 500_000_000L,
            1_000_000_000L, 2_000_000_000L, 4_000_000_000L, 8_000_000_000L, 15_000_000_000L
        )
    }

    private enum class ProTab(val label: String) { EV("EV"), ISO("ISO"), SHUTTER("Tốc độ"), FOCUS("Lấy nét"), WB("WB") }
    private enum class LutStudioTab(val label: String) { LUT("Màu LUT"), FILM("Phim & Quang"), RECIPE("Công thức") }
    private enum class FilmParamTab(val label: String) {
        MIST("Sương đèn"), GRAIN("Hạt phim"), VIGNETTE("Tối góc"), CONTRAST("Tương phản"), WARMTH("Ấm/Lạnh")
    }
    private enum class OpenSheet { NONE, LUT, PRO, MODE, VIDEO, CUSTOM }

    private val uiHandler = Handler(Looper.getMainLooper())

    private lateinit var controller: CameraController
    private lateinit var glView: GLSurfaceView
    private lateinit var renderer: CameraGLRenderer
    private lateinit var overlay: ViewfinderOverlayView
    private lateinit var histogramView: HistogramView
    private lateinit var viewfinderTouchArea: View

    private lateinit var rootStack: FrameLayout
    private lateinit var viewfinderContainer: FrameLayout
    private lateinit var chromeHost: FrameLayout
    private lateinit var toastPill: ToastPill
    private lateinit var panelSheet: PanelSheet
    private lateinit var settingsHost: FrameLayout

    private lateinit var chrome: CameraChrome
    private var activeLayoutStyle: UiLayoutStyle = UiLayoutStyle.FAMILIAR
    private var openSheet: OpenSheet = OpenSheet.NONE

    // Shared floating sheet contents (hosted inside PanelSheet)
    private lateinit var modePanel: LinearLayout
    private lateinit var modePillsRow: LinearLayout
    private lateinit var modeContextContainer: LinearLayout
    private var activeShootingMode = ShootingMode.STANDARD
    private var streetSnapMeters: Float? = null // null = AF, >0 = meters, -1f = Infinity

    private lateinit var lutPanel: LinearLayout
    private lateinit var lutStudioTabRow: LinearLayout
    private lateinit var lutBodyContainer: LinearLayout
    private lateinit var filmBodyContainer: LinearLayout
    private lateinit var recipeBodyContainer: LinearLayout
    private lateinit var lutCatBtn: TextView
    private lateinit var lutHeaderText: TextView
    private lateinit var lutVaultBtn: TextView
    private lateinit var lutChipsRow: LinearLayout
    private lateinit var lutIntensityBar: SeekBar
    private lateinit var lutIntensityPctText: TextView
    private lateinit var filmParamChipsRow: LinearLayout
    private lateinit var filmMonoChip: TextView
    private lateinit var filmValueText: TextView
    private lateinit var filmSeekBar: SeekBar
    private lateinit var recipeChipsRow: LinearLayout
    private var activeLutStudioTab = LutStudioTab.LUT
    private var activeFilmParamTab = FilmParamTab.MIST
    private var activeRecipeId: String? = null
    private var activeRecipeName: String? = null

    private lateinit var proPanel: LinearLayout
    private lateinit var proTabRow: LinearLayout
    private lateinit var proValueText: TextView
    private lateinit var proAutoBtn: TextView
    private lateinit var proSeekBar: SeekBar
    private lateinit var wbRow: LinearLayout
    private lateinit var proAssistRow: LinearLayout
    private var activeProTab = ProTab.EV

    // v2.5 Cinema Video Panel & Recording State
    private lateinit var videoPanel: LinearLayout
    private var captureMode: CaptureMode = CaptureMode.PHOTO
    private var activeRecorder: VideoRecorderEngine? = null
    private var pendingRecordAfterAudioPerm = false
    private var lastSavedMime: String = "image/*"

    private var appConfig = AppConfig()
    private var leftInsetPx = 0
    private var topInsetPx = 0
    private var rightInsetPx = 0
    private var bottomInsetPx = 0
    private var isLandscape = false
    private var settingsOverlay: SettingsOverlay? = null
    private var lutVaultOverlay: LutVaultOverlay? = null
    private lateinit var lutCatalog: LutCatalog
    private lateinit var recipeCatalog: RecipeCatalog
    private var pendingImportCategoryId: String? = null

    private var allLenses: List<LensInfo> = emptyList()
    private var rearLenses: List<LensInfo> = emptyList()
    private var frontLens: LensInfo? = null
    private var activeLens: LensInfo? = null
    private var lastRearLens: LensInfo? = null
    private var currentSettings = CameraSettings()
    private var lastTelemetry: Telemetry? = null
    private var availableLuts: List<CubeLut> = emptyList()
    private var selectedLut: CubeLut? = null
    private var lutIntensity: Float = 1.0f
    private val lutIo = Executors.newSingleThreadExecutor()
    private var lastSavedUri: Uri? = null
    private var lastThumbBitmap: Bitmap? = null
    private var surfaceTexture: SurfaceTexture? = null
    private var cameraStarted = false
    private var updatingSlider = false

    // Sensors (Orientation + Electronic Leveler)
    private var orientationListener: OrientationEventListener? = null
    private var sensorManager: SensorManager? = null
    private var gravitySensor: Sensor? = null
    private var smoothedRoll = 0f
    private var smoothedPitch = 0f

    // Focus Loupe auto-hide + Self-Timer + Hold-Burst state
    private var mfDragging = false
    private var isDraggingTouchEv = false
    private val hideLoupeRunnable = Runnable {
        mfDragging = false
        renderer.focusLoupeActive = false
        renderer.focusPeakingEnabled = appConfig.showFocusPeaking
    }
    private var timerRemaining = 0
    private val timerTickRunnable = object : Runnable {
        override fun run() {
            if (timerRemaining <= 1) {
                timerRemaining = 0
                overlay.countdownSec = 0
                renderChrome()
                fireSingleCapture(burstIndex = 0)
            } else {
                timerRemaining--
                overlay.countdownSec = timerRemaining
                renderChrome()
                uiHandler.postDelayed(this, 1000L)
            }
        }
    }
    private var burstActive = false
    private var burstCount = 0
    private val burstLoopRunnable = object : Runnable {
        override fun run() {
            if (!burstActive) return
            if (!controller.isCaptureBusy()) {
                burstCount++
                renderChrome()
                fireSingleCapture(burstIndex = burstCount)
            }
            uiHandler.postDelayed(this, 180L)
        }
    }

    private val captureFrameRect = RectF()

    // --- Dynamic Theme Palette Helpers ---
    private val accentColor: Int get() = appConfig.accent.color
    private val onAccentColor: Int get() = appConfig.accent.onColor
    private val isGlassTranslucent: Boolean get() = appConfig.glassOpacityPct < 98

    private fun solidBaseBg(): Int = when (appConfig.themeStyle) {
        UiThemeStyle.SOFT_SLATE -> 0xFF141821.toInt()
        UiThemeStyle.TRANSPARENT_GLASS -> 0xFF0A0D12.toInt()
        else -> Color.BLACK
    }

    private fun pillFillColor(forGlassZone: Boolean): Int {
        val base = when (appConfig.themeStyle) {
            UiThemeStyle.SOFT_SLATE -> intArrayOf(28, 33, 43)
            else -> intArrayOf(16, 18, 22)
        }
        return if (forGlassZone) {
            val alpha = (44 + appConfig.glassOpacityPct * 180 / 100).coerceIn(44, 226)
            Color.argb(alpha, base[0], base[1], base[2])
        } else {
            Color.argb(235, base[0] + 6, base[1] + 6, base[2] + 6)
        }
    }

    private fun pillStrokeColor(forGlassZone: Boolean): Int =
        if (forGlassZone) 0x44FFFFFF else 0x33FFFFFF

    private fun activeSurfaceFill(forGlassZone: Boolean): Int {
        val c = accentColor
        val alpha = if (forGlassZone) (52 + appConfig.glassOpacityPct * 120 / 100).coerceIn(52, 185) else 0x38
        return Color.argb(alpha, Color.red(c), Color.green(c), Color.blue(c))
    }

    private fun panelCardFill(): Int {
        val alpha = (155 + appConfig.glassOpacityPct * 85 / 100).coerceIn(155, 240)
        return when (appConfig.themeStyle) {
            UiThemeStyle.SOFT_SLATE -> Color.argb(alpha, 22, 26, 34)
            else -> Color.argb(alpha, 14, 16, 20)
        }
    }

    private fun currentDisplayRotationMode(): Int = when (display?.rotation) {
        Surface.ROTATION_90 -> 1
        Surface.ROTATION_180 -> 2
        Surface.ROTATION_270 -> 3
        else -> 0
    }

    private fun applyImmersiveFullscreen() {
        @Suppress("DEPRECATION")
        window.setDecorFitsSystemWindows(false)
        window.attributes = window.attributes.apply {
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        val decor = window.peekDecorView() ?: return
        decor.windowInsetsController?.let { c ->
            c.hide(WindowInsets.Type.statusBars() or WindowInsets.Type.navigationBars())
            c.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) applyImmersiveFullscreen()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        applyImmersiveFullscreen()
        isLandscape = newConfig.orientation == Configuration.ORIENTATION_LANDSCAPE
        renderer.displayRotationMode = currentDisplayRotationMode()
        chrome.arrange(isLandscape, appConfig)
        syncPanelSheetMetrics()
        applyTheme()
        if (settingsOverlay != null) {
            closeSettings()
            openSettings()
        }
        if (lutVaultOverlay != null) {
            closeLutVault()
            openLutVault()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        @Suppress("DEPRECATION")
        window.setDecorFitsSystemWindows(false)
        appConfig = AppPrefs.load(this)
        activeLayoutStyle = appConfig.layoutStyle
        lutCatalog = LutCatalog.load(this)
        recipeCatalog = RecipeCatalog.load(this)
        controller = CameraController(this, this)
        allLenses = LensDiscovery.discover(this)
        buildLensLists()

        sensorManager = getSystemService(Context.SENSOR_SERVICE) as? SensorManager
        gravitySensor = sensorManager?.getDefaultSensor(Sensor.TYPE_GRAVITY)
            ?: sensorManager?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)

        val root = buildUi()
        setContentView(root)
        applyImmersiveFullscreen()

        isLandscape = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        renderer.displayRotationMode = currentDisplayRotationMode()

        chrome = createChrome(activeLayoutStyle)
        chrome.attach(chromeHost, viewfinderTouchArea, histogramView)
        chrome.arrange(isLandscape, appConfig)
        overlay.frameBorderStyle = chrome.frameBorderStyle
        syncPanelSheetMetrics()
        applyTheme()

        orientationListener = object : OrientationEventListener(this) {
            override fun onOrientationChanged(orientation: Int) {
                if (orientation != ORIENTATION_UNKNOWN) {
                    controller.setDeviceOrientation(orientation)
                }
            }
        }

        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.CAMERA), REQ_CAMERA)
        }
        reloadLutsAsync()
    }

    private fun buildLensLists() {
        rearLenses = allLenses.filter { !it.isFront }
        frontLens = allLenses.firstOrNull { it.isFront }
        val main = rearLenses.minByOrNull { abs(it.focal35mm - 23) } ?: rearLenses.firstOrNull()
        activeLens = main ?: rearLenses.firstOrNull() ?: frontLens
        lastRearLens = main ?: rearLenses.firstOrNull()
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).roundToInt()

    private fun pillDrawable(fill: Int, strokeColor: Int = Color.TRANSPARENT, radiusDp: Int = 18): GradientDrawable =
        GradientDrawable().apply {
            setColor(fill)
            cornerRadius = dp(radiusDp).toFloat()
            if (strokeColor != Color.TRANSPARENT) setStroke(dp(1), strokeColor)
        }

    // =========================================================================
    // Chrome Bridge & Live Layout Switching (v2.2)
    // =========================================================================

    private val chromeActions = object : ChromeActions {
        override fun onCycleFlash() = cycleFlash()
        override fun onCycleAspect() = cycleAspectRatio()
        override fun onSelectAspect(aspect: AspectRatioOption) = selectAspectRatio(aspect)
        override fun onToggleRaw() = toggleRaw()
        override fun onToggleLut(tabIndex: Int) = toggleLutPanel(tabIndex)
        override fun onTogglePro() = toggleProPanel()
        override fun onToggleModePanel() = toggleModePanel()
        override fun onSelectShootingMode(mode: ShootingMode) =
            applyShootingMode(mode, openContextIfSpecial = false, showBanner = false)
        override fun onCycleTimer() = cycleTimer()
        override fun onOpenSettings() = openSettings()
        override fun onSelectLens(lens: LensInfo) = selectRearLens(lens)
        override fun onResetZoom() = applyZoom(1.0f, showTransient = true)
        override fun onApplyZoom(zoom: Float) = applyZoom(zoom, showTransient = true)
        override fun onShutterTap() = onShutterSingleTap()
        override fun onBurstStart() = startBurstCapture()
        override fun onBurstEnd() = stopBurstCapture()
        override fun onFlipCamera() = toggleFrontBack()
        override fun onOpenGallery() = openLastPhoto()
        override fun onToggleCaptureMode() = toggleCaptureMode()
        override fun onToggleVideoPanel() = toggleVideoPanel()

        override fun onSetEvSteps(steps: Int) {
            controller.updateSettings({ s, _ ->
                s.copy(evSteps = steps, manualIso = null, manualShutterNs = null)
            })
        }
        override fun onSetManualIso(iso: Int?) {
            controller.updateSettings({ s, _ -> s.copy(manualIso = iso) })
        }
        override fun onSetManualShutter(ns: Long?) {
            controller.updateSettings({ s, _ -> s.copy(manualShutterNs = ns) })
        }
        override fun onSetManualFocus(diopter: Float?) {
            if (diopter == null) streetSnapMeters = null
            controller.updateSettings({ s, _ -> s.copy(manualFocusDiopter = diopter) })
        }
        override fun onSetAwb(awb: AwbOption) {
            controller.updateSettings({ s, _ -> s.copy(awb = awb) })
        }
        override fun onMfDragStart() = engageMfAssistLoupe()
        override fun onMfDragEnd() = scheduleHideMfAssistLoupe()

        override fun onUpdateConfig(transform: (AppConfig) -> AppConfig) {
            appConfig = transform(appConfig)
            AppPrefs.save(this@MainActivity, appConfig)
            applyTheme()
        }

        override fun onShowCustomPanel(view: View) {
            openSheet = OpenSheet.CUSTOM
            syncPanelSheetMetrics()
            panelSheet.applyStyle(panelCardFill(), pillStrokeColor(true))
            panelSheet.showContent(view)
            renderChrome()
        }

        override fun onHideCustomPanel() {
            if (openSheet == OpenSheet.CUSTOM) {
                closePanelSheet()
            }
        }

        override fun isCustomPanelOpen(): Boolean = openSheet == OpenSheet.CUSTOM && panelSheet.isShowing
    }

    private fun createChrome(style: UiLayoutStyle): CameraChrome = when (style) {
        UiLayoutStyle.LEICA_MINIMAL -> LeicaChrome(this, chromeActions)
        UiLayoutStyle.HASSELBLAD_PRO -> HasselbladChrome(this, chromeActions)
        UiLayoutStyle.FAMILIAR -> FamiliarChrome(this, chromeActions)
    }

    private fun switchLayout(style: UiLayoutStyle) {
        if (activeLayoutStyle == style) return
        closePanelSheet()
        chrome.dismissLocalPopups()
        chrome.detach()

        activeLayoutStyle = style
        chrome = createChrome(style)
        chrome.attach(chromeHost, viewfinderTouchArea, histogramView)
        chrome.arrange(isLandscape, appConfig)
        overlay.frameBorderStyle = chrome.frameBorderStyle
        syncPanelSheetMetrics()
        updateViewfinderBounds()
        renderChrome()
    }

    private fun buildChromeState(): ChromeState = ChromeState(
        config = appConfig,
        allLenses = allLenses,
        activeLens = activeLens,
        settings = currentSettings,
        shootingMode = activeShootingMode,
        styleBadge = activeStyleSummary(),
        lutPanelOpen = openSheet == OpenSheet.LUT,
        proPanelOpen = openSheet == OpenSheet.PRO,
        modePanelOpen = openSheet == OpenSheet.MODE,
        settingsOpen = settingsOverlay != null,
        telemetry = lastTelemetry,
        isAfAeLocked = controller.isAfAeLocked,
        timerRemaining = timerRemaining,
        burstCount = burstCount,
        lastThumb = lastThumbBitmap,
        isVideoMode = captureMode == CaptureMode.VIDEO,
        isRecordingVideo = activeRecorder?.isRecording == true,
        videoPanelOpen = openSheet == OpenSheet.VIDEO,
        videoSpecTag = buildVideoSpecTag()
    )

    private fun buildVideoSpecTag(): String {
        val res = appConfig.videoResolution.shortLabel
        val maxFps = if (activeLens?.supports60Fps == true) appConfig.videoFps.fps else appConfig.videoFps.fps.coerceAtMost(30)
        return "$res ${maxFps}p"
    }

    private fun usesSoftwareZoomNow(lens: LensInfo): Boolean =
        lens.useSoftwareZoom && !(captureMode == CaptureMode.VIDEO && !lens.isFront && lens.rearLogicalId != null)

    private fun ensureLensCompatibleWithVideoFps() {
        if (captureMode != CaptureMode.VIDEO || appConfig.videoFps != VideoFps.FPS_60) return
        val cur = activeLens ?: return
        if (!cur.isFront && !cur.supports60Fps) {
            val fallback = rearLenses.firstOrNull { it.supports60Fps && it.label == "1x" }
                ?: rearLenses.firstOrNull { it.supports60Fps }
                ?: return
            lastRearLens = fallback
            renderer.previewCropZoom = 1.0f
            controller.switchLens(fallback, 1.0f)
        }
    }

    private fun renderChrome(showTransientZoom: Boolean = false) {
        if (!::chrome.isInitialized) return
        chrome.render(buildChromeState(), showTransientZoom)
    }

    private fun syncPanelSheetMetrics() {
        if (!::chrome.isInitialized || !::panelSheet.isInitialized) return
        panelSheet.updateLayoutMetrics(
            landscape = isLandscape,
            leftRailPx = leftInsetPx + dp(chrome.landscapeLeftRailDp()),
            portraitBottomReservePx = bottomInsetPx + dp(chrome.portraitSheetBottomDp(appConfig))
        )
    }

    private fun openPanelSheet(kind: OpenSheet, content: View) {
        chrome.dismissLocalPopups()
        openSheet = kind
        syncPanelSheetMetrics()
        panelSheet.applyStyle(panelCardFill(), pillStrokeColor(true))
        panelSheet.showContent(content)
        renderChrome()
    }

    private fun closePanelSheet() {
        openSheet = OpenSheet.NONE
        panelSheet.hide(notify = false)
        renderChrome()
    }

    // =========================================================================
    // Root UI Hierarchy
    // =========================================================================

    private fun buildUi(): View {
        rootStack = FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
            addOnLayoutChangeListener { _, l, t, r, b, oldL, oldT, oldR, oldB ->
                if ((r - l) != (oldR - oldL) || (b - t) != (oldB - oldT)) {
                    updateViewfinderBounds()
                }
            }
        }

        // Layer 0: Camera Viewfinder (always full-screen)
        viewfinderContainer = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        glView = GLSurfaceView(this).apply {
            setEGLContextClientVersion(3)
            setEGLConfigChooser(RecordableEglConfigChooser())
        }
        renderer = CameraGLRenderer(
            glView = glView,
            onSurfaceTextureReady = { st ->
                surfaceTexture = st
                runOnUiThread { maybeStartCamera() }
            },
            onSurfaceTextureDestroyed = { surfaceTexture = null }
        )
        glView.setRenderer(renderer)
        glView.renderMode = GLSurfaceView.RENDERMODE_WHEN_DIRTY
        overlay = ViewfinderOverlayView(this)
        viewfinderContainer.addView(glView, FrameLayout.LayoutParams(-1, -1))
        viewfinderContainer.addView(overlay, FrameLayout.LayoutParams(-1, -1))
        rootStack.addView(viewfinderContainer, FrameLayout.LayoutParams(-1, -1))

        // Shared viewfinder touch layer & Live Histogram (re-parented into active CameraChrome)
        viewfinderTouchArea = View(this)
        setupViewfinderGestures()

        histogramView = HistogramView(this).apply { visibility = View.GONE }
        renderer.onHistogramData = { l, r, g, b ->
            runOnUiThread {
                if (appConfig.showHistogram) histogramView.updateBins(l, r, g, b)
            }
        }

        // Layer 1: Active CameraChrome host (padded by display cutout insets)
        chromeHost = FrameLayout(this)
        chromeHost.setOnApplyWindowInsetsListener { v, insets ->
            val cutout = insets.getInsets(WindowInsets.Type.displayCutout())
            leftInsetPx = cutout.left
            topInsetPx = cutout.top
            rightInsetPx = cutout.right
            bottomInsetPx = cutout.bottom
            v.setPadding(cutout.left, cutout.top, cutout.right, cutout.bottom)
            renderer.displayRotationMode = currentDisplayRotationMode()
            syncPanelSheetMetrics()
            updateViewfinderBounds()
            insets
        }
        rootStack.addView(chromeHost, FrameLayout.LayoutParams(-1, -1))

        // Layer 2: Neutral dark-glass Toast Pill (Section 1.2)
        toastPill = ToastPill(this)
        rootStack.addView(
            toastPill,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            )
        )

        // Layer 3: Shared Floating PanelSheet (Section 1.6)
        panelSheet = PanelSheet(this) {
            openSheet = OpenSheet.NONE
            renderChrome()
        }
        rootStack.addView(panelSheet, FrameLayout.LayoutParams(-1, -1))

        // Build reusable panel bodies hosted by PanelSheet
        modePanel = buildModePanel()
        lutPanel = buildLutPanel()
        proPanel = buildProPanel()
        videoPanel = buildVideoPanel()

        // Layer 4: Fullscreen Settings & LUT Vault Overlays
        settingsHost = FrameLayout(this)
        rootStack.addView(settingsHost, FrameLayout.LayoutParams(-1, -1))

        return rootStack
    }

    // =========================================================================
    // Shutter, Self-Timer & Continuous Burst
    // =========================================================================

    private fun startBurstCapture() {
        if (timerRemaining > 0) return
        burstActive = true
        burstCount = 0
        uiHandler.removeCallbacks(burstLoopRunnable)
        uiHandler.post(burstLoopRunnable)
    }

    private fun stopBurstCapture() {
        uiHandler.removeCallbacks(burstLoopRunnable)
        val count = burstCount
        val wasBurst = burstActive
        burstActive = false
        burstCount = 0
        renderChrome()
        if (wasBurst && count > 0) {
            showStatus("Đã chụp liên tiếp $count tấm")
        }
    }

    private fun onShutterSingleTap() {
        if (captureMode == CaptureMode.VIDEO) {
            if (activeRecorder?.isRecording == true) {
                stopVideoRecording()
            } else {
                startVideoRecordingOrRequestAudio()
            }
            return
        }
        if (timerRemaining > 0) {
            uiHandler.removeCallbacks(timerTickRunnable)
            timerRemaining = 0
            overlay.countdownSec = 0
            renderChrome()
            showStatus("Đã hủy hẹn giờ")
            return
        }
        if (appConfig.timerSeconds > 0) {
            timerRemaining = appConfig.timerSeconds
            overlay.countdownSec = timerRemaining
            renderChrome()
            showStatus("Hẹn giờ ${timerRemaining}s • chạm lại để hủy")
            uiHandler.removeCallbacks(timerTickRunnable)
            uiHandler.postDelayed(timerTickRunnable, 1000L)
        } else {
            fireSingleCapture(burstIndex = 0)
        }
    }

    private fun activeStyleSummary(): String? {
        val parts = mutableListOf<String>()
        activeRecipeName?.let { parts += it }
        selectedLut?.let { lut ->
            val name = lutCatalog.displayName(lut)
            if (activeRecipeName == null || !activeRecipeName.equals(name, ignoreCase = true)) {
                parts += name
            }
        }
        if (parts.isEmpty() && !appConfig.toFilmParams().isIdentity) {
            if (appConfig.monochromeMode) parts += "B&W"
            if (appConfig.mistPct > 0) parts += "Mist ${appConfig.mistPct}%"
            if (appConfig.grainPct > 0) parts += "Grain ${appConfig.grainPct}%"
        }
        return parts.joinToString(" + ").takeIf { it.isNotBlank() }
    }

    private fun fireSingleCapture(burstIndex: Int = 0) {
        controller.capturePhoto(
            lut = selectedLut,
            lutIntensity = lutIntensity,
            film = appConfig.toFilmParams(),
            watermarkStyle = appConfig.watermarkStyle,
            styleTag = activeStyleSummary(),
            jpegQuality = appConfig.jpegQuality,
            targetLongOverShort = resolveTargetLongOverShort(),
            forceWidescreen = appConfig.aspectRatio.forceWidescreen,
            burstIndex = burstIndex
        )
    }

    // =========================================================================
    // Viewfinder Frame Geometry (Responsive to active Chrome safe insets)
    // =========================================================================

    private fun updateViewfinderBounds() {
        if (!::chrome.isInitialized) return
        val screenW = rootStack.width.takeIf { it > 0 } ?: resources.displayMetrics.widthPixels
        val screenH = rootStack.height.takeIf { it > 0 } ?: resources.displayMetrics.heightPixels

        val ar = appConfig.aspectRatio
        val insets = chrome.safeInsetsDp(isLandscape, appConfig)

        if (ar == AspectRatioOption.RATIO_FULL) {
            captureFrameRect.set(0f, 0f, screenW.toFloat(), screenH.toFloat())
        } else if (!isLandscape) {
            val topAnchor = topInsetPx + dp(insets.top)
            val bottomReserve = bottomInsetPx + dp(insets.bottom)
            val availH = (screenH - topAnchor - bottomReserve).coerceAtLeast(dp(180))
            val availW = screenW

            val targetWOverH = when (ar) {
                AspectRatioOption.RATIO_16_9 -> 9f / 16f
                AspectRatioOption.RATIO_1_1 -> 1f
                AspectRatioOption.RATIO_CINE -> 2.39f
                AspectRatioOption.RATIO_XPAN -> 65f / 24f
                else -> 3f / 4f // 4:3 portrait
            }
            var fw = availW
            var fh = (fw / targetWOverH).roundToInt()
            if (fh > availH) {
                fh = availH
                fw = (fh * targetWOverH).roundToInt().coerceAtMost(availW)
            }
            val left = (screenW - fw) * 0.5f
            val top = topAnchor + (availH - fh) * 0.5f
            captureFrameRect.set(left, top, left + fw, top + fh)
        } else {
            val leftSafe = leftInsetPx + dp(insets.left) + dp(4)
            val rightSafe = rightInsetPx + dp(insets.right) + dp(4)
            val topSafe = topInsetPx + dp(insets.top) + dp(2)
            val bottomSafe = bottomInsetPx + dp(insets.bottom) + dp(2)

            val availW = (screenW - leftSafe - rightSafe).coerceAtLeast(dp(180))
            val availH = (screenH - topSafe - bottomSafe).coerceAtLeast(dp(120))
            val maxSide = max(leftSafe, rightSafe)
            val symmetricW = (screenW - 2 * maxSide).coerceAtLeast(dp(140))

            val targetWOverH = when (ar) {
                AspectRatioOption.RATIO_16_9 -> 16f / 9f
                AspectRatioOption.RATIO_CINE -> 2.39f
                AspectRatioOption.RATIO_XPAN -> 65f / 24f
                AspectRatioOption.RATIO_1_1 -> 1f
                else -> 4f / 3f
            }
            var fh = availH
            var fw = (fh * targetWOverH).roundToInt()
            if (fw > availW) {
                fw = availW
                fh = (fw / targetWOverH).roundToInt().coerceAtMost(availH)
            }
            // Center dead-center on physical screen when it fits cleanly inside symmetric bounds;
            // otherwise center inside the available safe zone so it never collides with the lens capsule.
            val left = if (fw <= symmetricW) {
                (screenW - fw) * 0.5f
            } else {
                leftSafe + (availW - fw) * 0.5f
            }
            val top = topSafe + (availH - fh) * 0.5f
            captureFrameRect.set(left, top, left + fw, top + fh)
        }

        renderer.setCaptureFrame(captureFrameRect, screenW, screenH)
        overlay.setCaptureFrame(
            captureFrameRect,
            showBorder = ar != AspectRatioOption.RATIO_FULL && appConfig.glassOpacityPct < 98
        )
        chrome.onCaptureFrameChanged(captureFrameRect, screenW, screenH, leftInsetPx, rightInsetPx)
        toastPill.alignToFrame(captureFrameRect, screenW, screenH)
    }

    private fun applyTheme() {
        rootStack.setBackgroundColor(solidBaseBg())
        overlay.showGrid = appConfig.showGrid
        overlay.showLeveler = appConfig.showLeveler
        overlay.showFalseColorLegend = appConfig.showFalseColor
        overlay.setAccentColor(accentColor)
        if (::chrome.isInitialized) {
            overlay.frameBorderStyle = chrome.frameBorderStyle
        }

        renderer.glassOpacity = appConfig.glassOpacityPct / 100f
        renderer.setGlassTintColor(solidBaseBg())
        renderer.setAccentColor(accentColor)
        renderer.setFilmParams(appConfig.toFilmParams())
        renderer.focusPeakingEnabled = appConfig.showFocusPeaking || (mfDragging && appConfig.autoPeakingOnMf)
        renderer.zebraEnabled = appConfig.showZebra
        renderer.histogramEnabled = appConfig.showHistogram
        renderer.falseColorEnabled = appConfig.showFalseColor
        renderer.anamorphicFactor = appConfig.videoAnamorphic.factor
        histogramView.visibility = if (appConfig.showHistogram) View.VISIBLE else View.GONE

        // Keep CameraController synced with live video settings
        if (captureMode == CaptureMode.VIDEO && activeRecorder?.isRecording != true) {
            ensureLensCompatibleWithVideoFps()
            syncVideoSettingsToController()
        }

        panelSheet.applyStyle(panelCardFill(), pillStrokeColor(isGlassTranslucent))
        syncPanelSheetMetrics()
        updateViewfinderBounds()

        lutCatBtn.setTextColor(Color.WHITE)
        lutCatBtn.background = pillDrawable(pillFillColor(true), pillStrokeColor(true), 12)
        lutHeaderText.setTextColor(accentColor)
        lutVaultBtn.setTextColor(accentColor)
        lutVaultBtn.background = pillDrawable(activeSurfaceFill(true), accentColor, 12)
        lutIntensityPctText.setTextColor(accentColor)
        filmValueText.setTextColor(accentColor)
        proValueText.setTextColor(accentColor)
        proAutoBtn.background = pillDrawable(pillFillColor(true), pillStrokeColor(true), 10)

        refreshLutStudioTabs()
        refreshLutHeader()
        rebuildLutChips()
        refreshFilmTabUi()
        rebuildRecipeChips()
        if (openSheet == OpenSheet.MODE) refreshModePanel()
        if (openSheet == OpenSheet.PRO) refreshProPanel()
        if (openSheet == OpenSheet.VIDEO) refreshVideoPanel()
        renderChrome()
    }

    // =========================================================================
    // Cinema Video Controls & Recording Lifecycle (v2.5 — V1, V2, V3, V8, V9)
    // =========================================================================

    private fun toggleCaptureMode() {
        if (activeRecorder?.isRecording == true) return
        closePanelSheet()
        captureMode = if (captureMode == CaptureMode.PHOTO) CaptureMode.VIDEO else CaptureMode.PHOTO
        if (captureMode == CaptureMode.VIDEO) {
            ensureLensCompatibleWithVideoFps()
            syncVideoSettingsToController()
            showStatus("Chế độ Video • ${buildVideoSpecTag()}")
        } else {
            controller.updateSettings({ s, _ ->
                s.copy(videoMode = false)
            })
            showStatus("Chế độ Chụp ảnh")
        }
        renderChrome()
    }

    private fun syncVideoSettingsToController() {
        val isVid = captureMode == CaptureMode.VIDEO
        val want4k = appConfig.videoResolution == VideoResolution.UHD_4K
        controller.updateSettings({ s, _ ->
            s.copy(
                videoMode = isVid,
                videoFps = appConfig.videoFps.fps,
                videoStabilization = appConfig.videoStabilization,
                prefer4kStream = want4k
            )
        })
    }

    private fun toggleVideoPanel() {
        if (openSheet == OpenSheet.VIDEO) {
            closePanelSheet()
        } else {
            refreshVideoPanel()
            openPanelSheet(OpenSheet.VIDEO, videoPanel)
        }
    }

    private fun buildVideoPanel(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(12), dp(10), dp(12), dp(10))
    }

    private fun refreshVideoPanel() {
        videoPanel.removeAllViews()
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(6))
        }
        val title = TextView(this).apply {
            text = "VIDEO ĐIỆN ẢNH • ${buildVideoSpecTag()}"
            textSize = 11.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(accentColor)
        }
        val closeBtn = TextView(this).apply {
            text = "✕"
            textSize = 11.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(TEXT_MUTED)
            background = pillDrawable(0x44000000, 0x33FFFFFF, 10)
            setPadding(dp(8), dp(3), dp(8), dp(3))
            setOnClickListener { closePanelSheet() }
        }
        header.addView(title, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        header.addView(closeBtn)
        videoPanel.addView(header)

        fun addChipRow(label: String, items: List<Pair<String, Boolean>>, onPick: (Int) -> Unit) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(3), 0, dp(3))
            }
            val lbl = TextView(this).apply {
                text = label
                textSize = 10.5f
                setTextColor(0xCCFFFFFF.toInt())
                minWidth = dp(62)
            }
            row.addView(lbl)
            items.forEachIndexed { idx, (txt, active) ->
                val chip = miniActionChip(txt, active) {
                    onPick(idx)
                    AppPrefs.save(this, appConfig)
                    applyTheme()
                }.apply {
                    maxLines = 1
                    setPadding(dp(4), dp(6), dp(4), dp(6))
                }
                row.addView(chip, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    leftMargin = dp(4)
                })
            }
            videoPanel.addView(row)
        }

        // Row 1: Resolution + FPS
        addChipRow(
            "Chuẩn:",
            listOf(
                "4K" to (appConfig.videoResolution == VideoResolution.UHD_4K),
                "1080p" to (appConfig.videoResolution == VideoResolution.FHD_1080),
                "24p" to (appConfig.videoFps == VideoFps.FPS_24),
                "30p" to (appConfig.videoFps == VideoFps.FPS_30),
                "60p" to (appConfig.videoFps == VideoFps.FPS_60)
            )
        ) { idx ->
            when (idx) {
                0 -> appConfig = appConfig.copy(videoResolution = VideoResolution.UHD_4K)
                1 -> appConfig = appConfig.copy(videoResolution = VideoResolution.FHD_1080)
                2 -> appConfig = appConfig.copy(videoFps = VideoFps.FPS_24)
                3 -> appConfig = appConfig.copy(videoFps = VideoFps.FPS_30)
                4 -> appConfig = appConfig.copy(videoFps = VideoFps.FPS_60)
            }
        }

        // Row 2: Aspect / Anamorphic De-squeeze (V3)
        addChipRow(
            "Khung:",
            listOf(
                "16:9" to (appConfig.aspectRatio == AspectRatioOption.RATIO_16_9),
                "2.39" to (appConfig.aspectRatio == AspectRatioOption.RATIO_CINE),
                "XPAN" to (appConfig.aspectRatio == AspectRatioOption.RATIO_XPAN),
                "4:3" to (appConfig.aspectRatio == AspectRatioOption.RATIO_4_3),
                "1.33×" to (appConfig.videoAnamorphic == AnamorphicOption.X1_33),
                "1.55×" to (appConfig.videoAnamorphic == AnamorphicOption.X1_55)
            )
        ) { idx ->
            when (idx) {
                0 -> appConfig = appConfig.copy(aspectRatio = AspectRatioOption.RATIO_16_9)
                1 -> appConfig = appConfig.copy(aspectRatio = AspectRatioOption.RATIO_CINE)
                2 -> appConfig = appConfig.copy(aspectRatio = AspectRatioOption.RATIO_XPAN)
                3 -> appConfig = appConfig.copy(aspectRatio = AspectRatioOption.RATIO_4_3)
                4 -> appConfig = appConfig.copy(
                    videoAnamorphic = if (appConfig.videoAnamorphic == AnamorphicOption.X1_33) AnamorphicOption.OFF else AnamorphicOption.X1_33
                )
                5 -> appConfig = appConfig.copy(
                    videoAnamorphic = if (appConfig.videoAnamorphic == AnamorphicOption.X1_55) AnamorphicOption.OFF else AnamorphicOption.X1_55
                )
            }
        }

        // Row 3: Grading, Stabilization, False Color & Codec/Bitrate
        addChipRow(
            "Quay:",
            listOf(
                "LUT" to appConfig.videoBakeLut,
                "EIS" to appConfig.videoStabilization,
                "IRE" to appConfig.showFalseColor,
                "HEVC" to (appConfig.videoCodec == VideoCodecOption.HEVC),
                appConfig.videoBitrate.label to true
            )
        ) { idx ->
            when (idx) {
                0 -> appConfig = appConfig.copy(videoBakeLut = !appConfig.videoBakeLut)
                1 -> appConfig = appConfig.copy(videoStabilization = !appConfig.videoStabilization)
                2 -> appConfig = appConfig.copy(showFalseColor = !appConfig.showFalseColor)
                3 -> appConfig = appConfig.copy(
                    videoCodec = if (appConfig.videoCodec == VideoCodecOption.HEVC) VideoCodecOption.AVC else VideoCodecOption.HEVC
                )
                4 -> {
                    val all = VideoBitrateOption.values()
                    appConfig = appConfig.copy(videoBitrate = all[(appConfig.videoBitrate.ordinal + 1) % all.size])
                }
            }
        }
    }

    private fun startVideoRecordingOrRequestAudio() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            pendingRecordAfterAudioPerm = true
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQ_RECORD_AUDIO)
            return
        }
        startVideoRecording()
    }

    private fun startVideoRecording() {
        if (activeRecorder?.isRecording == true) return
        closePanelSheet()
        chrome.dismissLocalPopups()

        val screenW = rootStack.width.takeIf { it > 0 } ?: resources.displayMetrics.widthPixels
        val screenH = rootStack.height.takeIf { it > 0 } ?: resources.displayMetrics.heightPixels
        val lens = activeLens
        val useDirectHs60 = controller.isHighSpeedSessionActive() && lens != null && !lens.isFront && appConfig.videoFps == VideoFps.FPS_60
        val (outW, outH) = if (useDirectHs60) {
            if (appConfig.videoResolution == VideoResolution.UHD_4K) {
                val hs = lens!!.highSpeedVideoSize ?: android.util.Size(3840, 2160)
                hs.width to hs.height
            } else {
                1920 to 1080
            }
        } else {
            VideoRecorderEngine.computeOutputDimensions(
                res = appConfig.videoResolution,
                aspect = appConfig.aspectRatio,
                isLandscape = isLandscape,
                screenW = screenW,
                screenH = screenH
            )
        }
        val effFps = if (lens?.supports60Fps == true) appConfig.videoFps.fps else appConfig.videoFps.fps.coerceAtMost(30)
        val hsCapFps = if (useDirectHs60) (lens?.highSpeedFpsRange?.upper ?: 120) else effFps
        val orientHint = if (useDirectHs60) {
            ((lens!!.sensorOrientation - renderer.displayRotationMode * 90) % 360 + 360) % 360
        } else 0
        val lutNote = if (!useDirectHs60 && appConfig.videoBakeLut && activeStyleSummary() != null) " • ${activeStyleSummary()}" else ""
        val specTag = "${appConfig.videoResolution.shortLabel} ${effFps}p"
        val spec = VideoRecordSpec(
            width = outW,
            height = outH,
            fps = effFps,
            bitrateBps = appConfig.videoBitrate.mbps * 1_000_000,
            codec = appConfig.videoCodec,
            bakeLutAndFilm = appConfig.videoBakeLut && !useDirectHs60,
            aspectRatio = appConfig.aspectRatio,
            summaryTag = "$specTag (${outW}×${outH})$lutNote",
            directCameraSurface = useDirectHs60,
            sourceCaptureFps = hsCapFps,
            orientationHintDeg = orientHint
        )

        val engine = VideoRecorderEngine(
            ctx = this,
            spec = spec,
            onProgress = { sec, bytes ->
                runOnUiThread {
                    overlay.updateRecordingStatus(true, sec, bytes, specTag)
                }
            },
            onSaved = { saved ->
                runOnUiThread {
                    activeRecorder = null
                    renderer.activeVideoRecorder = null
                    overlay.updateRecordingStatus(false, 0, 0L, "")
                    lastSavedUri = saved.uri
                    lastSavedMime = "video/mp4"
                    saved.thumbnail?.let { lastThumbBitmap = it }
                    renderChrome()
                    showStatus(saved.summary)
                }
            },
            onError = { msg ->
                runOnUiThread {
                    if (useDirectHs60) controller.setDirectRecordSurface(null)
                    activeRecorder = null
                    renderer.activeVideoRecorder = null
                    overlay.updateRecordingStatus(false, 0, 0L, "")
                    renderChrome()
                    showStatus(msg)
                }
            }
        )

        if (engine.start()) {
            activeRecorder = engine
            if (useDirectHs60) {
                renderer.activeVideoRecorder = null
                controller.setDirectRecordSurface(engine.inputSurface)
            } else {
                renderer.activeVideoRecorder = engine
            }
            overlay.updateRecordingStatus(true, 0, 0L, specTag)
            renderChrome()
            glView.requestRender()
        }
    }

    private fun stopVideoRecording() {
        val rec = activeRecorder ?: return
        renderer.activeVideoRecorder = null
        overlay.updateRecordingStatus(false, 0, 0L, "")
        if (rec.spec.directCameraSurface) {
            controller.setDirectRecordSurface(null) {
                rec.stopAsync { task -> glView.queueEvent(task) }
            }
        } else {
            rec.stopAsync { task -> glView.queueEvent(task) }
        }
        renderChrome()
    }

    // =========================================================================
    // Shooting Mode Deck (Standard / Natural / Street Fastshot / Stage / Macro)
    // =========================================================================

    private fun buildModePanel(): LinearLayout {
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), dp(8), dp(10), dp(8))
        }
        val topRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        modePillsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val scroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(modePillsRow)
        }
        val closeBtn = TextView(this).apply {
            text = "✕"
            textSize = 11.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(TEXT_MUTED)
            gravity = Gravity.CENTER
            background = pillDrawable(0x44000000, 0x33FFFFFF, 10)
            setPadding(dp(8), dp(4), dp(8), dp(4))
            setOnClickListener { closePanelSheet() }
        }
        topRow.addView(scroll, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        topRow.addView(closeBtn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { leftMargin = dp(6) })
        panel.addView(topRow)

        modeContextContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(6), 0, 0)
            visibility = View.GONE
        }
        panel.addView(modeContextContainer, LinearLayout.LayoutParams(-1, LinearLayout.LayoutParams.WRAP_CONTENT))
        return panel
    }

    private fun toggleModePanel() {
        if (openSheet == OpenSheet.MODE) {
            closePanelSheet()
        } else {
            refreshModePanel()
            openPanelSheet(OpenSheet.MODE, modePanel)
        }
    }

    private fun stepShootingMode(delta: Int) {
        val all = ShootingMode.values()
        val nextIdx = (activeShootingMode.ordinal + delta + all.size) % all.size
        val next = all[nextIdx]
        applyShootingMode(next, openContextIfSpecial = false, showBanner = true)
    }

    private fun applyShootingMode(
        mode: ShootingMode,
        openContextIfSpecial: Boolean = true,
        showBanner: Boolean = false
    ) {
        activeShootingMode = mode
        val lens = activeLens
        when (mode) {
            ShootingMode.STANDARD -> {
                streetSnapMeters = null
                controller.updateSettings({ s, _ ->
                    s.copy(naturalMode = false, minShutterFloorNs = null, manualFocusDiopter = null, evSteps = 0)
                })
            }
            ShootingMode.NATURAL -> {
                streetSnapMeters = null
                controller.updateSettings({ s, _ ->
                    s.copy(naturalMode = true, minShutterFloorNs = null, manualFocusDiopter = null)
                })
            }
            ShootingMode.STREET -> {
                if (streetSnapMeters == null) streetSnapMeters = 2.0f
                val diopter = metersToDiopter(streetSnapMeters, lens)
                controller.updateSettings({ s, _ ->
                    s.copy(
                        naturalMode = true,
                        minShutterFloorNs = STREET_SHUTTER_FLOOR_NS,
                        manualFocusDiopter = diopter
                    )
                })
                if (openContextIfSpecial) {
                    refreshModePanel()
                    openPanelSheet(OpenSheet.MODE, modePanel)
                }
            }
            ShootingMode.STAGE -> {
                streetSnapMeters = null
                val stageEv = lens?.let { (-0.7f / it.aeCompStep.toFloat()).roundToInt().coerceIn(it.aeCompRange.lower, 0) } ?: -2
                controller.updateSettings({ s, _ ->
                    s.copy(
                        naturalMode = true,
                        minShutterFloorNs = STAGE_SHUTTER_FLOOR_NS,
                        evSteps = stageEv,
                        manualFocusDiopter = null
                    )
                })
                if (openContextIfSpecial) {
                    refreshModePanel()
                    openPanelSheet(OpenSheet.MODE, modePanel)
                }
            }
            ShootingMode.MACRO -> {
                val tele = rearLenses.lastOrNull()
                if (tele != null && activeLens?.idKey != tele.idKey) {
                    lastRearLens = tele
                    val closeDiopter = (tele.minFocusDistance * 0.72f).coerceAtLeast(0.5f)
                    controller.switchLens(tele, 1.0f, initialFocusDiopter = closeDiopter)
                } else if (lens != null && lens.supportsAf) {
                    val closeDiopter = (lens.minFocusDistance * 0.72f).coerceAtLeast(0.5f)
                    controller.updateSettings({ s, _ -> s.copy(naturalMode = true, manualFocusDiopter = closeDiopter, minShutterFloorNs = null) })
                }
                if (openContextIfSpecial) {
                    refreshModePanel()
                    openPanelSheet(OpenSheet.MODE, modePanel)
                }
            }
        }
        if (showBanner) {
            overlay.showModeBanner(mode.label)
        }
        if (openSheet == OpenSheet.MODE) refreshModePanel()
        renderChrome()
    }

    private fun metersToDiopter(meters: Float?, lens: LensInfo?): Float? {
        if (meters == null || lens == null || !lens.supportsAf) return null
        if (meters < 0f) return 0.02f
        return (1.0f / meters).coerceIn(0f, lens.minFocusDistance)
    }

    private fun jumpToEquivalentFocalMm(targetMm: Int) {
        val rearAll = rearLenses.sortedBy { it.focal35mm }
        val rear = if (captureMode == CaptureMode.VIDEO && appConfig.videoFps == VideoFps.FPS_60) {
            rearAll.filter { it.supports60Fps }.ifEmpty { rearAll }
        } else rearAll
        if (rear.isEmpty()) return
        val bestLens = rear.lastOrNull { it.focal35mm <= targetMm + 1 } ?: rear.first()
        val zoom = (targetMm.toFloat() / bestLens.focal35mm.toFloat()).coerceIn(1.0f, bestLens.maxZoom)
        lastRearLens = bestLens
        val keepDiopter = if (activeShootingMode == ShootingMode.STREET) metersToDiopter(streetSnapMeters, bestLens) else null
        if (activeLens?.idKey == bestLens.idKey) {
            applyZoom(zoom, showTransient = true)
            if (activeShootingMode == ShootingMode.STREET) {
                controller.updateSettings({ s, _ -> s.copy(manualFocusDiopter = keepDiopter) })
            }
        } else {
            renderer.previewCropZoom = if (usesSoftwareZoomNow(bestLens)) zoom else 1.0f
            controller.switchLens(bestLens, zoom, initialFocusDiopter = keepDiopter)
        }
    }

    private fun refreshModePanel() {
        modePillsRow.removeAllViews()
        for (m in ShootingMode.values()) {
            val sel = m == activeShootingMode
            val pill = TextView(this).apply {
                text = m.label
                textSize = 11.5f
                typeface = if (sel) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
                setTextColor(if (sel) onAccentColor else Color.WHITE)
                background = pillDrawable(
                    if (sel) accentColor else pillFillColor(true),
                    if (sel) accentColor else pillStrokeColor(true),
                    14
                )
                setPadding(dp(11), dp(5), dp(11), dp(5))
                setOnClickListener { applyShootingMode(m, openContextIfSpecial = true) }
            }
            modePillsRow.addView(pill, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { rightMargin = dp(6) })
        }

        modeContextContainer.removeAllViews()
        when (activeShootingMode) {
            ShootingMode.STREET -> {
                modeContextContainer.visibility = View.VISIBLE
                val focalRow = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                val curEq = activeLens?.let { (it.focal35mm * currentSettings.zoomRatio).roundToInt() } ?: 23
                for (mm in listOf(15, 23, 28, 35, 50, 85, 100)) {
                    val active = abs(curEq - mm) <= 2
                    val chip = miniActionChip("${mm}mm", active) {
                        jumpToEquivalentFocalMm(mm)
                        uiHandler.postDelayed({ if (openSheet == OpenSheet.MODE) refreshModePanel() }, 180L)
                    }
                    focalRow.addView(chip, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                        setMargins(dp(2), 0, dp(2), 0)
                    })
                }
                modeContextContainer.addView(focalRow)

                val snapRow = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(0, dp(5), 0, 0)
                }
                val snapTitle = TextView(this).apply {
                    text = "Snap:"
                    textSize = 10.5f
                    typeface = Typeface.DEFAULT_BOLD
                    setTextColor(accentColor)
                    setPadding(dp(2), 0, dp(4), 0)
                }
                snapRow.addView(snapTitle)
                val snaps: List<Pair<String, Float?>> = listOf(
                    "AF" to null, "0.8m" to 0.8f, "1.2m" to 1.2f, "2m" to 2.0f, "5m" to 5.0f, "∞" to -1f
                )
                for ((lbl, dist) in snaps) {
                    val sel = streetSnapMeters == dist
                    val chip = miniActionChip(lbl, sel) {
                        streetSnapMeters = dist
                        val diopter = metersToDiopter(dist, activeLens)
                        controller.updateSettings({ s, _ -> s.copy(manualFocusDiopter = diopter) })
                        refreshModePanel()
                    }
                    snapRow.addView(chip, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                        setMargins(dp(2), 0, dp(2), 0)
                    })
                }
                modeContextContainer.addView(snapRow)
            }
            ShootingMode.STAGE -> {
                modeContextContainer.visibility = View.VISIBLE
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                val curEq = activeLens?.let { (it.focal35mm * currentSettings.zoomRatio).roundToInt() } ?: 100
                for (mm in listOf(23, 50, 100, 200, 300)) {
                    val active = abs(curEq - mm) <= 6
                    val chip = miniActionChip("${mm}mm", active) {
                        jumpToEquivalentFocalMm(mm)
                        uiHandler.postDelayed({ if (openSheet == OpenSheet.MODE) refreshModePanel() }, 180L)
                    }
                    row.addView(chip, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                        setMargins(dp(2), 0, dp(2), 0)
                    })
                }
                modeContextContainer.addView(row)
            }
            ShootingMode.MACRO -> {
                val lens = activeLens
                if (lens != null && lens.supportsAf) {
                    modeContextContainer.visibility = View.VISIBLE
                    val macroRow = LinearLayout(this).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                    }
                    val curMf = currentSettings.manualFocusDiopter ?: (lens.minFocusDistance * 0.7f)
                    val distLbl = TextView(this).apply {
                        typeface = Typeface.MONOSPACE
                        textSize = 10.5f
                        setTextColor(accentColor)
                        text = "Nét: ${formatFocusDistance(curMf)}"
                    }
                    val sb = SeekBar(this).apply {
                        max = 100
                        progress = ((curMf / lens.minFocusDistance) * 100f).roundToInt().coerceIn(0, 100)
                        setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                            override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                                if (fromUser) {
                                    val diopter = (p / 100f) * lens.minFocusDistance
                                    distLbl.text = "Nét: ${formatFocusDistance(diopter)}"
                                    engageMfAssistLoupe()
                                    controller.updateSettings({ st, _ -> st.copy(manualFocusDiopter = diopter) })
                                }
                            }
                            override fun onStartTrackingTouch(s: SeekBar?) { engageMfAssistLoupe() }
                            override fun onStopTrackingTouch(s: SeekBar?) { scheduleHideMfAssistLoupe() }
                        })
                    }
                    val z2Btn = miniActionChip(
                        if (currentSettings.zoomRatio > 1.8f) "200mm ✓" else "Zoom 2×",
                        currentSettings.zoomRatio > 1.8f
                    ) {
                        val nextZ = if (currentSettings.zoomRatio > 1.8f) 1.0f else 2.0f
                        applyZoom(nextZ, showTransient = true)
                        refreshModePanel()
                    }
                    macroRow.addView(distLbl)
                    macroRow.addView(sb, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                        leftMargin = dp(4); rightMargin = dp(4)
                    })
                    macroRow.addView(z2Btn)
                    modeContextContainer.addView(macroRow)
                } else {
                    modeContextContainer.visibility = View.GONE
                }
            }
            else -> modeContextContainer.visibility = View.GONE
        }
    }

    private fun miniActionChip(label: String, active: Boolean, onClick: () -> Unit): TextView =
        TextView(this).apply {
            text = label
            textSize = 10.5f
            typeface = if (active) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            gravity = Gravity.CENTER
            setTextColor(if (active) onAccentColor else Color.WHITE)
            background = pillDrawable(
                if (active) accentColor else pillFillColor(true),
                if (active) accentColor else pillStrokeColor(true),
                11
            )
            setPadding(dp(6), dp(4), dp(6), dp(4))
            setOnClickListener { onClick() }
        }

    private fun engageMfAssistLoupe() {
        uiHandler.removeCallbacks(hideLoupeRunnable)
        if (appConfig.autoPeakingOnMf) {
            mfDragging = true
            renderer.focusLoupeActive = true
            renderer.focusPeakingEnabled = true
        }
    }

    private fun scheduleHideMfAssistLoupe() {
        uiHandler.removeCallbacks(hideLoupeRunnable)
        uiHandler.postDelayed(hideLoupeRunnable, 850L)
    }

    // =========================================================================
    // Settings & LUT Vault Overlays
    // =========================================================================

    private fun openSettings() {
        if (settingsOverlay != null) return
        closePanelSheet()
        chrome.dismissLocalPopups()
        val sheet = SettingsOverlay(
            ctx = this,
            initialConfig = appConfig,
            onConfigChanged = { newCfg ->
                val layoutChanged = newCfg.layoutStyle != activeLayoutStyle
                val arrangeChanged = newCfg.showIconLabels != appConfig.showIconLabels
                appConfig = newCfg
                if (appConfig.timerSeconds == 0 && timerRemaining > 0) {
                    uiHandler.removeCallbacks(timerTickRunnable)
                    timerRemaining = 0
                    overlay.countdownSec = 0
                }
                if (layoutChanged) {
                    switchLayout(newCfg.layoutStyle)
                } else if (arrangeChanged) {
                    chrome.arrange(isLandscape, appConfig)
                    syncPanelSheetMetrics()
                }
                applyTheme()
            },
            onClose = { closeSettings() }
        )
        settingsOverlay = sheet
        settingsHost.addView(sheet, FrameLayout.LayoutParams(-1, -1))
        renderChrome()
    }

    private fun closeSettings() {
        settingsOverlay?.let {
            settingsHost.removeView(it)
            settingsOverlay = null
        }
        renderChrome()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        when {
            lutVaultOverlay != null -> closeLutVault()
            settingsOverlay != null -> closeSettings()
            openSheet != OpenSheet.NONE -> closePanelSheet()
            chrome.dismissLocalPopups() -> Unit
            else -> @Suppress("DEPRECATION") super.onBackPressed()
        }
    }

    private fun openLutVault() {
        if (lutVaultOverlay != null) return
        val vault = LutVaultOverlay(
            ctx = this,
            catalog = lutCatalog,
            accent = appConfig.accent,
            allLuts = availableLuts,
            activeLutId = selectedLut?.id,
            onSelectLut = { lut -> selectLut(lut, useSavedDefaultIntensity = true) },
            onImportIntoCategory = { catId ->
                pendingImportCategoryId = catId
                openLutPicker()
            },
            onDeleteLut = { lut ->
                if (LutLibrary.deleteUserLut(lut)) {
                    if (selectedLut?.id == lut.id) selectLut(null)
                    reloadLutsAsync()
                    showStatus("Đã xóa LUT ${lutCatalog.displayName(lut)}")
                }
            },
            onCatalogChanged = {
                rebuildLutChips()
                refreshLutHeader()
                renderChrome()
            },
            onClose = { closeLutVault() }
        )
        lutVaultOverlay = vault
        settingsHost.addView(vault, FrameLayout.LayoutParams(-1, -1))
    }

    private fun closeLutVault() {
        lutVaultOverlay?.let {
            settingsHost.removeView(it)
            lutVaultOverlay = null
        }
        rebuildLutChips()
        refreshLutHeader()
        renderChrome()
    }

    private fun cycleLutFilter() {
        val ids = lutCatalog.allFilterIds(availableLuts)
        if (ids.isEmpty()) return
        val idx = ids.indexOf(lutCatalog.activeFilterId)
        lutCatalog.activeFilterId = ids[(idx + 1) % ids.size]
        lutCatalog.save()
        rebuildLutChips()
        refreshLutHeader()
    }

    // =========================================================================
    // 3-Tab Color & Film Studio Panel (Màu LUT | Phim & Quang | Công thức)
    // =========================================================================

    private fun buildLutPanel(): LinearLayout {
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), dp(8), dp(10), dp(8))
        }

        val topTabsWrap = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(6))
        }
        lutStudioTabRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        for (tab in LutStudioTab.values()) {
            val tv = TextView(this).apply {
                text = tab.label
                textSize = 11.5f
                gravity = Gravity.CENTER
                tag = tab
                setPadding(dp(8), dp(5), dp(8), dp(5))
                setOnClickListener {
                    activeLutStudioTab = tab
                    refreshLutStudioTabs()
                }
            }
            lutStudioTabRow.addView(tv, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                setMargins(dp(2), 0, dp(2), 0)
            })
        }
        val closeBtn = TextView(this).apply {
            text = "✕"
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(TEXT_MUTED)
            gravity = Gravity.CENTER
            background = pillDrawable(0x44000000, 0x33FFFFFF, 12)
            setPadding(dp(9), dp(4), dp(9), dp(4))
            setOnClickListener { closePanelSheet() }
        }
        topTabsWrap.addView(lutStudioTabRow, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        topTabsWrap.addView(closeBtn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { leftMargin = dp(6) })
        panel.addView(topTabsWrap)

        // Sub-body 1: Màu LUT
        lutBodyContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val lutHeader = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(2), 0, dp(2), dp(5))
        }
        lutCatBtn = TextView(this).apply {
            text = "Tất cả ▾"
            textSize = 11.5f
            typeface = Typeface.DEFAULT_BOLD
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            maxWidth = dp(112)
            setPadding(dp(10), dp(4), dp(10), dp(4))
            setOnClickListener { cycleLutFilter() }
        }
        lutHeaderText = TextView(this).apply {
            typeface = Typeface.MONOSPACE
            textSize = 11f
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            text = "Gốc"
            setPadding(dp(8), 0, dp(4), 0)
        }
        lutVaultBtn = TextView(this).apply {
            text = "Kho LUT"
            textSize = 11.5f
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(10), dp(4), dp(10), dp(4))
            setOnClickListener { openLutVault() }
        }
        lutHeader.addView(lutCatBtn)
        lutHeader.addView(lutHeaderText, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        lutHeader.addView(lutVaultBtn)
        lutBodyContainer.addView(lutHeader)

        lutChipsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val lutScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            setPadding(0, dp(2), 0, dp(2))
            addView(lutChipsRow)
        }
        lutBodyContainer.addView(lutScroll, LinearLayout.LayoutParams(-1, LinearLayout.LayoutParams.WRAP_CONTENT))

        val sliderRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(2), dp(3), dp(2), 0)
        }
        val lbl = TextView(this).apply {
            text = "Cường độ"
            textSize = 11.5f
            setTextColor(0xFFCCCCCC.toInt())
        }
        lutIntensityBar = SeekBar(this).apply {
            max = 100
            progress = 100
            isEnabled = false
            setPadding(dp(10), dp(3), dp(10), dp(3))
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                    if (fromUser) {
                        activeRecipeId = null
                        activeRecipeName = null
                        lutIntensity = progress / 100f
                        renderer.setLutIntensity(lutIntensity)
                        refreshLutHeader()
                        renderChrome()
                    }
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
        }
        lutIntensityPctText = TextView(this).apply {
            typeface = Typeface.MONOSPACE
            textSize = 11.5f
            text = "100%"
            gravity = Gravity.END
            minWidth = dp(38)
        }
        sliderRow.addView(lbl)
        sliderRow.addView(lutIntensityBar, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { leftMargin = dp(4) })
        sliderRow.addView(lutIntensityPctText)
        lutBodyContainer.addView(sliderRow)
        panel.addView(lutBodyContainer)

        // Sub-body 2: Phim & Quang
        filmBodyContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
        }
        filmParamChipsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        for (ft in FilmParamTab.values()) {
            val tv = TextView(this).apply {
                text = ft.label
                textSize = 11.5f
                tag = ft
                setPadding(dp(11), dp(6), dp(11), dp(6))
                setOnClickListener {
                    activeFilmParamTab = ft
                    refreshFilmTabUi()
                }
            }
            filmParamChipsRow.addView(tv, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { rightMargin = dp(6) })
        }
        filmMonoChip = TextView(this).apply {
            text = "Đen trắng"
            textSize = 11.5f
            setPadding(dp(11), dp(6), dp(11), dp(6))
            setOnClickListener {
                activeRecipeId = null
                activeRecipeName = null
                appConfig = appConfig.copy(monochromeMode = !appConfig.monochromeMode)
                AppPrefs.save(this@MainActivity, appConfig)
                renderer.setFilmParams(appConfig.toFilmParams())
                refreshFilmTabUi()
                renderChrome()
            }
        }
        filmParamChipsRow.addView(filmMonoChip)

        val filmScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            setPadding(0, dp(2), 0, dp(4))
            addView(filmParamChipsRow)
        }
        filmBodyContainer.addView(filmScroll)

        val filmSliderRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(2), dp(2), dp(2), 0)
        }
        filmValueText = TextView(this).apply {
            typeface = Typeface.MONOSPACE
            textSize = 11.5f
            minWidth = dp(90)
        }
        filmSeekBar = SeekBar(this).apply {
            max = 100
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                    if (fromUser && !updatingSlider) {
                        activeRecipeId = null
                        activeRecipeName = null
                        appConfig = when (activeFilmParamTab) {
                            FilmParamTab.MIST -> appConfig.copy(mistPct = p)
                            FilmParamTab.GRAIN -> appConfig.copy(grainPct = p)
                            FilmParamTab.VIGNETTE -> appConfig.copy(vignettePct = p)
                            FilmParamTab.CONTRAST -> appConfig.copy(contrastOffset = p - 50)
                            FilmParamTab.WARMTH -> appConfig.copy(warmthOffset = p - 50)
                        }
                        AppPrefs.save(this@MainActivity, appConfig)
                        renderer.setFilmParams(appConfig.toFilmParams())
                        refreshFilmValueLabel()
                        refreshFilmChipsHighlight()
                        renderChrome()
                    }
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
        }
        val resetFilmBtn = miniActionChip("Đặt lại", false) {
            activeRecipeId = null
            activeRecipeName = null
            appConfig = appConfig.copy(
                mistPct = 0, grainPct = 0, vignettePct = 0,
                contrastOffset = 0, warmthOffset = 0, monochromeMode = false
            )
            AppPrefs.save(this, appConfig)
            renderer.setFilmParams(appConfig.toFilmParams())
            refreshFilmTabUi()
            renderChrome()
            showStatus("Đã đặt lại hiệu ứng Phim & Quang học")
        }
        filmSliderRow.addView(filmValueText)
        filmSliderRow.addView(filmSeekBar, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        filmSliderRow.addView(resetFilmBtn)
        filmBodyContainer.addView(filmSliderRow)
        panel.addView(filmBodyContainer)

        // Sub-body 3: Công thức (Camera Recipes)
        recipeBodyContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
        }
        val rcpHeader = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(2), 0, dp(2), dp(5))
        }
        val rcpHint = TextView(this).apply {
            text = "Chạm chọn • Giữ để chia sẻ/xóa"
            textSize = 10.5f
            setTextColor(TEXT_MUTED)
        }
        val saveRcpBtn = miniActionChip("+ Lưu", true) { promptSaveCurrentRecipe() }
        val importRcpBtn = miniActionChip("Nhập mã", false) { promptImportRecipeCode() }
        rcpHeader.addView(rcpHint, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        rcpHeader.addView(saveRcpBtn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { rightMargin = dp(6) })
        rcpHeader.addView(importRcpBtn)
        recipeBodyContainer.addView(rcpHeader)

        recipeChipsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val rcpScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            setPadding(0, dp(2), 0, dp(2))
            addView(recipeChipsRow)
        }
        recipeBodyContainer.addView(rcpScroll)
        panel.addView(recipeBodyContainer)

        return panel
    }

    private fun refreshLutStudioTabs() {
        for (i in 0 until lutStudioTabRow.childCount) {
            val tv = lutStudioTabRow.getChildAt(i) as TextView
            val tab = tv.tag as LutStudioTab
            val sel = tab == activeLutStudioTab
            tv.typeface = if (sel) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            tv.setTextColor(if (sel) onAccentColor else Color.WHITE)
            tv.background = pillDrawable(
                if (sel) accentColor else pillFillColor(true),
                if (sel) accentColor else pillStrokeColor(true),
                12
            )
        }
        lutBodyContainer.visibility = if (activeLutStudioTab == LutStudioTab.LUT) View.VISIBLE else View.GONE
        filmBodyContainer.visibility = if (activeLutStudioTab == LutStudioTab.FILM) View.VISIBLE else View.GONE
        recipeBodyContainer.visibility = if (activeLutStudioTab == LutStudioTab.RECIPE) View.VISIBLE else View.GONE
    }

    private fun refreshFilmTabUi() {
        refreshFilmChipsHighlight()
        updatingSlider = true
        when (activeFilmParamTab) {
            FilmParamTab.MIST -> { filmSeekBar.max = 100; filmSeekBar.progress = appConfig.mistPct }
            FilmParamTab.GRAIN -> { filmSeekBar.max = 100; filmSeekBar.progress = appConfig.grainPct }
            FilmParamTab.VIGNETTE -> { filmSeekBar.max = 100; filmSeekBar.progress = appConfig.vignettePct }
            FilmParamTab.CONTRAST -> { filmSeekBar.max = 100; filmSeekBar.progress = appConfig.contrastOffset + 50 }
            FilmParamTab.WARMTH -> { filmSeekBar.max = 100; filmSeekBar.progress = appConfig.warmthOffset + 50 }
        }
        updatingSlider = false
        refreshFilmValueLabel()
    }

    private fun refreshFilmChipsHighlight() {
        for (i in 0 until filmParamChipsRow.childCount) {
            val v = filmParamChipsRow.getChildAt(i) as? TextView ?: continue
            val tag = v.tag as? FilmParamTab
            if (tag != null) {
                val sel = tag == activeFilmParamTab
                val nonZero = when (tag) {
                    FilmParamTab.MIST -> appConfig.mistPct > 0
                    FilmParamTab.GRAIN -> appConfig.grainPct > 0
                    FilmParamTab.VIGNETTE -> appConfig.vignettePct > 0
                    FilmParamTab.CONTRAST -> appConfig.contrastOffset != 0
                    FilmParamTab.WARMTH -> appConfig.warmthOffset != 0
                }
                v.typeface = if (sel || nonZero) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
                v.setTextColor(if (sel) onAccentColor else if (nonZero) accentColor else Color.WHITE)
                v.background = pillDrawable(
                    if (sel) accentColor else pillFillColor(true),
                    if (sel || nonZero) accentColor else pillStrokeColor(true),
                    14
                )
            }
        }
        val mono = appConfig.monochromeMode
        filmMonoChip.typeface = if (mono) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        filmMonoChip.setTextColor(if (mono) onAccentColor else Color.WHITE)
        filmMonoChip.background = pillDrawable(
            if (mono) accentColor else pillFillColor(true),
            if (mono) accentColor else pillStrokeColor(true),
            14
        )
    }

    private fun refreshFilmValueLabel() {
        filmValueText.text = when (activeFilmParamTab) {
            FilmParamTab.MIST -> "Sương: ${appConfig.mistPct}%"
            FilmParamTab.GRAIN -> "Hạt: ${appConfig.grainPct}%"
            FilmParamTab.VIGNETTE -> "Tối góc: ${appConfig.vignettePct}%"
            FilmParamTab.CONTRAST -> String.format(Locale.US, "T.Phản: %+d", appConfig.contrastOffset)
            FilmParamTab.WARMTH -> String.format(Locale.US, "Nhiệt: %+d", appConfig.warmthOffset)
        }
    }

    private fun rebuildRecipeChips() {
        recipeChipsRow.removeAllViews()
        for (rcp in recipeCatalog.recipes) {
            val sel = rcp.id == activeRecipeId
            val tv = TextView(this).apply {
                text = if (rcp.isBuiltin) "✦ ${rcp.name}" else "★ ${rcp.name}"
                textSize = 12.5f
                typeface = if (sel) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
                gravity = Gravity.CENTER
                minHeight = dp(36)
                setTextColor(if (sel) onAccentColor else Color.WHITE)
                background = pillDrawable(
                    if (sel) accentColor else pillFillColor(true),
                    if (sel) accentColor else pillStrokeColor(true),
                    18
                )
                setPadding(dp(14), dp(7), dp(14), dp(7))
                setOnClickListener { applyCameraRecipe(rcp) }
                setOnLongClickListener {
                    showRecipeOptionsDialog(rcp)
                    true
                }
            }
            recipeChipsRow.addView(tv, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { rightMargin = dp(8) })
        }
    }

    private fun applyCameraRecipe(rcp: CameraRecipe) {
        activeRecipeId = rcp.id
        activeRecipeName = rcp.name

        val matchedLut = rcp.lutId?.let { id -> availableLuts.firstOrNull { it.id == id } }
        selectedLut = matchedLut
        lutIntensity = (rcp.lutIntensityPct.coerceIn(0, 100)) / 100f
        lutIntensityBar.isEnabled = (matchedLut != null)
        lutIntensityBar.progress = rcp.lutIntensityPct
        renderer.setLut(matchedLut, lutIntensity)

        val nextRatio = rcp.aspectRatioKey?.let { AspectRatioOption.fromKey(it) } ?: appConfig.aspectRatio
        appConfig = appConfig.copy(
            aspectRatio = nextRatio,
            mistPct = rcp.mistPct,
            grainPct = rcp.grainPct,
            vignettePct = rcp.vignettePct,
            contrastOffset = rcp.contrastOffset,
            warmthOffset = rcp.warmthOffset,
            monochromeMode = rcp.monochrome
        )
        AppPrefs.save(this, appConfig)
        controller.updateSettings({ s, _ ->
            s.copy(evSteps = rcp.evSteps, naturalMode = rcp.naturalMode)
        })
        applyTheme()
        showStatus("Công thức: ${rcp.name}")
    }

    private fun promptSaveCurrentRecipe() {
        val input = EditText(this).apply {
            hint = "Ví dụ: Đêm Sài Gòn Pro-Mist"
            setSingleLine(true)
            setPadding(dp(16), dp(12), dp(16), dp(12))
        }
        AlertDialog.Builder(this)
            .setTitle("Lưu Công thức chụp (Recipe)")
            .setMessage("Lưu trọn bộ LUT + Mist + Hạt phim + Tối góc + Tương phản + Nhiệt màu + EV hiện tại:")
            .setView(input)
            .setPositiveButton("Lưu") { _, _ ->
                val name = input.text.toString().trim().ifBlank { "Công thức của tôi" }
                val saved = recipeCatalog.addCustom(
                    CameraRecipe(
                        id = "",
                        name = name,
                        lutId = selectedLut?.id,
                        lutIntensityPct = (lutIntensity * 100f).roundToInt(),
                        mistPct = appConfig.mistPct,
                        grainPct = appConfig.grainPct,
                        vignettePct = appConfig.vignettePct,
                        contrastOffset = appConfig.contrastOffset,
                        warmthOffset = appConfig.warmthOffset,
                        monochrome = appConfig.monochromeMode,
                        evSteps = currentSettings.evSteps,
                        naturalMode = currentSettings.naturalMode
                    )
                )
                activeRecipeId = saved.id
                activeRecipeName = saved.name
                rebuildRecipeChips()
                renderChrome()
                showStatus("Đã lưu công thức: ${saved.name}")
            }
            .setNegativeButton("Hủy", null)
            .show()
    }

    private fun showRecipeOptionsDialog(rcp: CameraRecipe) {
        val items = if (rcp.isBuiltin) {
            arrayOf("Sao chép mã chia sẻ công thức")
        } else {
            arrayOf("Sao chép mã chia sẻ công thức", "Xóa công thức này")
        }
        AlertDialog.Builder(this)
            .setTitle(rcp.name)
            .setItems(items) { _, which ->
                if (which == 0) {
                    val code = RecipeCatalog.encodeShareCode(rcp)
                    val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    cm.setPrimaryClip(ClipData.newPlainText("x100p_recipe", code))
                    showStatus("Đã sao chép mã Recipe")
                } else if (which == 1 && !rcp.isBuiltin) {
                    recipeCatalog.deleteCustom(rcp.id)
                    if (activeRecipeId == rcp.id) {
                        activeRecipeId = null
                        activeRecipeName = null
                    }
                    rebuildRecipeChips()
                    renderChrome()
                    showStatus("Đã xóa công thức ${rcp.name}")
                }
            }
            .show()
    }

    private fun promptImportRecipeCode() {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val clipText = cm.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(this)?.toString().orEmpty()
        val input = EditText(this).apply {
            hint = "Dán mã X100P_RECIPE:{...} vào đây"
            setText(if (clipText.contains("name")) clipText else "")
            setPadding(dp(16), dp(12), dp(16), dp(12))
        }
        AlertDialog.Builder(this)
            .setTitle("Nhập mã Công thức chụp")
            .setView(input)
            .setPositiveButton("Nhập") { _, _ ->
                val parsed = RecipeCatalog.decodeShareCode(input.text.toString())
                if (parsed != null) {
                    val added = recipeCatalog.addCustom(parsed)
                    rebuildRecipeChips()
                    applyCameraRecipe(added)
                } else {
                    showStatus("Mã công thức không hợp lệ")
                }
            }
            .setNegativeButton("Hủy", null)
            .show()
    }

    private fun reloadLutsAsync(selectId: String? = null) {
        lutIo.execute {
            val loaded = LutLibrary.loadAll(this)
            runOnUiThread {
                availableLuts = loaded
                if (selectId != null) {
                    selectLut(loaded.firstOrNull { it.id == selectId }, useSavedDefaultIntensity = true)
                } else if (selectedLut != null) {
                    selectLut(loaded.firstOrNull { it.id == selectedLut?.id }, useSavedDefaultIntensity = false)
                } else {
                    rebuildLutChips()
                    refreshLutHeader()
                }
                lutVaultOverlay?.updateData(loaded, selectedLut?.id)
            }
        }
    }

    private fun rebuildLutChips() {
        lutChipsRow.removeAllViews()
        val filterIds = lutCatalog.allFilterIds(availableLuts)
        if (lutCatalog.activeFilterId !in filterIds) {
            lutCatalog.activeFilterId = LutCatalog.FILTER_ALL
            lutCatalog.save()
        }
        lutCatBtn.text = "${lutCatalog.filterLabel()} ▾"

        fun addChip(label: String, active: Boolean, pinned: Boolean, onClick: () -> Unit, onLongClick: (() -> Unit)? = null) {
            val tv = TextView(this).apply {
                text = if (pinned) "★ $label" else label
                textSize = 13f
                typeface = if (active) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
                gravity = Gravity.CENTER
                minHeight = dp(36)
                setTextColor(if (active) onAccentColor else Color.WHITE)
                background = pillDrawable(
                    if (active) accentColor else pillFillColor(true),
                    if (active) accentColor else if (pinned) accentColor else pillStrokeColor(true),
                    18
                )
                setPadding(dp(14), dp(7), dp(14), dp(7))
                setOnClickListener { onClick() }
                if (onLongClick != null) {
                    setOnLongClickListener { onLongClick(); true }
                }
            }
            lutChipsRow.addView(tv, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, 0, dp(8), 0) })
        }

        addChip("Gốc", selectedLut == null, pinned = false, onClick = {
            activeRecipeId = null
            activeRecipeName = null
            selectLut(null)
        })

        val shown = lutCatalog.filterAndSort(availableLuts, lutCatalog.activeFilterId)
        for (lut in shown) {
            val isSel = selectedLut?.id == lut.id
            addChip(
                label = lutCatalog.displayName(lut),
                active = isSel,
                pinned = lutCatalog.isPinned(lut.id),
                onClick = {
                    activeRecipeId = null
                    activeRecipeName = null
                    selectLut(lut, useSavedDefaultIntensity = true)
                },
                onLongClick = { openQuickEditLut(lut) }
            )
        }
        if (shown.isEmpty()) {
            val hint = TextView(this).apply {
                text = "Trống • Bấm Kho LUT"
                textSize = 11f
                setTextColor(TEXT_MUTED)
                setPadding(dp(8), dp(5), dp(8), dp(5))
                setOnClickListener { openLutVault() }
            }
            lutChipsRow.addView(hint)
        }
    }

    private fun openQuickEditLut(lut: CubeLut) {
        val helper = LutVaultOverlay(
            ctx = this,
            catalog = lutCatalog,
            accent = appConfig.accent,
            allLuts = availableLuts,
            activeLutId = selectedLut?.id,
            onSelectLut = { l -> selectLut(l, useSavedDefaultIntensity = true) },
            onImportIntoCategory = { catId -> pendingImportCategoryId = catId; openLutPicker() },
            onDeleteLut = { l ->
                if (LutLibrary.deleteUserLut(l)) {
                    if (selectedLut?.id == l.id) selectLut(null)
                    reloadLutsAsync()
                    showStatus("Đã xóa LUT ${lutCatalog.displayName(l)}")
                }
            },
            onCatalogChanged = {
                rebuildLutChips()
                refreshLutHeader()
                renderChrome()
            },
            onClose = {}
        )
        helper.showEditLutDialog(lut)
    }

    private fun selectLut(lut: CubeLut?, useSavedDefaultIntensity: Boolean = true) {
        selectedLut = lut
        if (lut != null) {
            if (useSavedDefaultIntensity) {
                lutIntensity = lutCatalog.defaultIntensity(lut.id)
            } else if (lutIntensity < 0.05f) {
                lutIntensity = 1.0f
            }
        }
        lutIntensityBar.isEnabled = (lut != null)
        lutIntensityBar.progress = (lutIntensity * 100f).roundToInt()
        renderer.setLut(lut, lutIntensity)
        rebuildLutChips()
        refreshLutHeader()
        renderChrome()
    }

    private fun refreshLutHeader() {
        val lut = selectedLut
        if (lut == null) {
            lutHeaderText.text = "Gốc"
            lutIntensityPctText.text = "--"
        } else {
            val pct = (lutIntensity * 100f).roundToInt()
            lutHeaderText.text = lutCatalog.displayName(lut)
            lutIntensityPctText.text = "$pct%"
        }
    }

    private fun openLutPicker() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
            putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
        }
        try {
            @Suppress("DEPRECATION")
            startActivityForResult(intent, REQ_IMPORT_LUT)
        } catch (_: Exception) {
            showStatus("Không mở được trình chọn file")
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQ_IMPORT_LUT || resultCode != RESULT_OK || data == null) return

        val uris = mutableListOf<Uri>()
        data.clipData?.let { clip ->
            for (i in 0 until clip.itemCount) uris += clip.getItemAt(i).uri
        } ?: data.data?.let { uris += it }
        if (uris.isEmpty()) return

        val targetCatId = pendingImportCategoryId
        pendingImportCategoryId = null
        showStatus("Đang nạp ${uris.size} file LUT...")
        lutIo.execute {
            var lastOk: CubeLut? = null
            var okCount = 0
            var lastErr: String? = null
            for (u in uris) {
                try {
                    val imported = LutLibrary.importFromUri(this, u)
                    if (targetCatId != null) {
                        val cur = lutCatalog.metaOf(imported.id)
                        lutCatalog.updateEntry(imported.id, cur.customName, targetCatId, cur.pinned, cur.defaultIntensity)
                    }
                    lastOk = imported
                    okCount++
                } catch (e: Exception) {
                    lastErr = e.message ?: "File .cube không hợp lệ"
                }
            }
            val loaded = LutLibrary.loadAll(this)
            runOnUiThread {
                availableLuts = loaded
                if (lastOk != null) {
                    selectLut(loaded.firstOrNull { it.id == lastOk.id } ?: lastOk, useSavedDefaultIntensity = true)
                    showStatus(if (okCount == 1) "Đã nạp LUT: ${lutCatalog.displayName(lastOk)}" else "Đã nạp $okCount LUT .cube")
                } else {
                    showStatus("Lỗi nạp LUT: ${lastErr ?: "không hợp lệ"}")
                }
                lutVaultOverlay?.updateData(loaded, selectedLut?.id)
            }
        }
    }

    // =========================================================================
    // Pro Manual Panel + Master Assist Quick Strip
    // =========================================================================

    private fun buildProPanel(): LinearLayout {
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), dp(8), dp(10), dp(8))
        }

        val tabWrap = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        proTabRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        for (tab in ProTab.values()) {
            val tv = TextView(this).apply {
                text = tab.label
                textSize = 11f
                gravity = Gravity.CENTER
                tag = tab
                setPadding(dp(4), dp(4), dp(4), dp(4))
                setOnClickListener {
                    activeProTab = tab
                    refreshProPanel()
                }
            }
            proTabRow.addView(tv, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        }
        val closeProBtn = TextView(this).apply {
            text = "✕"
            textSize = 11f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(TEXT_MUTED)
            gravity = Gravity.CENTER
            background = pillDrawable(0x44000000, 0x33FFFFFF, 10)
            setPadding(dp(8), dp(2), dp(8), dp(2))
            setOnClickListener { closePanelSheet() }
        }
        tabWrap.addView(proTabRow, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        tabWrap.addView(closeProBtn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { leftMargin = dp(4) })
        panel.addView(tabWrap, LinearLayout.LayoutParams(-1, LinearLayout.LayoutParams.WRAP_CONTENT))

        val headerRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), dp(4), dp(4), dp(2))
        }
        proValueText = TextView(this).apply {
            typeface = Typeface.MONOSPACE
            textSize = 11.5f
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        proAutoBtn = TextView(this).apply {
            text = "Tự động"
            textSize = 10.5f
            setTextColor(Color.WHITE)
            setPadding(dp(8), dp(2), dp(8), dp(2))
            setOnClickListener { resetCurrentProTab() }
        }
        headerRow.addView(proValueText, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        headerRow.addView(proAutoBtn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        panel.addView(headerRow)

        proSeekBar = SeekBar(this).apply {
            max = 100
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                    if (fromUser && !updatingSlider) {
                        if (activeProTab == ProTab.FOCUS) engageMfAssistLoupe()
                        applyProSlider(progress)
                    }
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {
                    if (activeProTab == ProTab.FOCUS) engageMfAssistLoupe()
                }
                override fun onStopTrackingTouch(sb: SeekBar?) {
                    if (activeProTab == ProTab.FOCUS) scheduleHideMfAssistLoupe()
                }
            })
        }
        panel.addView(proSeekBar, LinearLayout.LayoutParams(-1, LinearLayout.LayoutParams.WRAP_CONTENT))

        wbRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            visibility = View.GONE
            setPadding(0, dp(4), 0, dp(2))
        }
        for (awb in AwbOption.values()) {
            val tv = TextView(this).apply {
                text = awb.label
                textSize = 11f
                gravity = Gravity.CENTER
                tag = awb
                setPadding(dp(4), dp(6), dp(4), dp(6))
                setOnClickListener { controller.updateSettings({ s, _ -> s.copy(awb = awb) }) }
            }
            wbRow.addView(tv, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                setMargins(dp(2), 0, dp(2), 0)
            })
        }
        panel.addView(wbRow, LinearLayout.LayoutParams(-1, LinearLayout.LayoutParams.WRAP_CONTENT))

        proAssistRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(0, dp(5), 0, 0)
        }
        panel.addView(proAssistRow, LinearLayout.LayoutParams(-1, LinearLayout.LayoutParams.WRAP_CONTENT))

        return panel
    }

    private fun rebuildProAssistRow() {
        proAssistRow.removeAllViews()
        fun addAssistToggle(label: String, active: Boolean, onClick: () -> Unit) {
            val chip = miniActionChip(label, active) {
                onClick()
                AppPrefs.save(this, appConfig)
                applyTheme()
            }
            proAssistRow.addView(chip, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                setMargins(dp(2), 0, dp(2), 0)
            })
        }
        addAssistToggle("Peaking", appConfig.showFocusPeaking) {
            appConfig = appConfig.copy(showFocusPeaking = !appConfig.showFocusPeaking)
        }
        addAssistToggle("Zebra", appConfig.showZebra) {
            appConfig = appConfig.copy(showZebra = !appConfig.showZebra)
        }
        addAssistToggle("Cân bằng", appConfig.showLeveler) {
            appConfig = appConfig.copy(showLeveler = !appConfig.showLeveler)
        }
        addAssistToggle("Biểu đồ", appConfig.showHistogram) {
            appConfig = appConfig.copy(showHistogram = !appConfig.showHistogram)
        }
        val tLbl = if (appConfig.timerSeconds > 0) "⏱ ${appConfig.timerSeconds}s" else "⏱ Tắt"
        addAssistToggle(tLbl, appConfig.timerSeconds > 0) { cycleTimer() }
    }

    // =========================================================================
    // Viewfinder Gestures: Tap-to-Focus + Drag EV + Long-Press AF/AE Lock
    // + Horizontal Mode Swipe + Section 1.7 Bug Fixes
    // =========================================================================

    private fun modeDefaultEvSteps(lens: LensInfo?): Int {
        if (lens == null) return 0
        return if (activeShootingMode == ShootingMode.STAGE) {
            (-0.7f / lens.aeCompStep.toFloat()).roundToInt().coerceIn(lens.aeCompRange.lower, 0)
        } else 0
    }

    private fun evNormFromSteps(steps: Int, lens: LensInfo): Float {
        val maxAbs = max(abs(lens.aeCompRange.lower), abs(lens.aeCompRange.upper)).coerceAtLeast(1)
        return (steps.toFloat() / maxAbs.toFloat()).coerceIn(-1f, 1f)
    }

    private fun handleFocusOrLockPoint(rawEventX: Float, rawEventY: Float, lockAfAe: Boolean): Boolean {
        val lens = activeLens ?: return false
        val touchLoc = IntArray(2)
        val vfLoc = IntArray(2)
        viewfinderTouchArea.getLocationInWindow(touchLoc)
        viewfinderContainer.getLocationInWindow(vfLoc)
        val vx = (touchLoc[0] - vfLoc[0]) + rawEventX
        val vy = (touchLoc[1] - vfLoc[1]) + rawEventY

        if (!captureFrameRect.contains(vx, vy)) return false

        val sW = renderer.sensorFullPxW.coerceAtLeast(1f)
        val sH = renderer.sensorFullPxH.coerceAtLeast(1f)
        val z = renderer.previewCropZoom.coerceAtLeast(1f)
        val dx = ((vx - captureFrameRect.centerX()) / sW) / z
        val dy = ((vy - captureFrameRect.centerY()) / sH) / z
        val (pdx, pdy) = when (renderer.displayRotationMode) {
            1 -> -dy to dx
            2 -> -dx to -dy
            3 -> dy to -dx
            else -> dx to dy
        }
        val effNx = (pdx + 0.5f).coerceIn(0f, 1f)
        val effNy = (pdy + 0.5f).coerceIn(0f, 1f)

        // Bug fix 1.7 #1: Single tap always unlocks existing AF/AE lock before focusing fresh point
        if (!lockAfAe && controller.isAfAeLocked) {
            controller.unlockAfAe()
        }

        val baseSteps = modeDefaultEvSteps(lens)
        val baseEvVal = baseSteps * lens.aeCompStep.toFloat()
        val baseEvNorm = evNormFromSteps(baseSteps, lens)
        val canAf = lens.supportsAf && currentSettings.manualFocusDiopter == null
        // Compact lock label (Section 1.1) — NO duplicate toast (Section 1.1 & 1.2)
        val lockLabel = if (canAf) "AE/AF L" else "AE L"

        if (lockAfAe) {
            viewfinderTouchArea.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        }

        overlay.showFocusAt(
            x = vx,
            y = vy,
            locked = lockAfAe,
            lockLabel = lockLabel,
            initialEvNorm = baseEvNorm,
            initialEvVal = baseEvVal
        )
        controller.tapToFocus(
            normX = effNx,
            normY = effNy,
            lockAfAe = lockAfAe,
            baseEvSteps = baseSteps
        )
        renderChrome()
        return true
    }

    private fun setupViewfinderGestures() {
        val touchSlop = ViewConfiguration.get(this).scaledTouchSlop.toFloat().coerceAtLeast(dp(6).toFloat())
        var downX = 0f
        var downY = 0f
        var evDragOriginY = 0f
        var evStartSteps = 0
        var lastSentEvSteps = 0
        var multiTouchSeen = false
        var movedBeyondSlop = false
        var horizontalSwipeHandled = false

        val scaleDetector = ScaleGestureDetector(this, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(detector: ScaleGestureDetector): Boolean {
                val lens = activeLens ?: return false
                val nextZoom = (currentSettings.zoomRatio * detector.scaleFactor).coerceIn(1.0f, lens.maxZoom)
                applyZoom(nextZoom, showTransient = true)
                return true
            }
        })

        val tapDetector = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onSingleTapUp(e: MotionEvent): Boolean {
                if (isDraggingTouchEv || multiTouchSeen || horizontalSwipeHandled || movedBeyondSlop) return false
                if (::chrome.isInitialized && chrome.dismissLocalPopups()) return true
                handleFocusOrLockPoint(e.x, e.y, lockAfAe = false)
                return true
            }

            override fun onLongPress(e: MotionEvent) {
                // Bug fix 1.7 #3: Long-press only activates if finger never moved beyond touchSlop
                if (isDraggingTouchEv || multiTouchSeen || horizontalSwipeHandled || movedBeyondSlop || scaleDetector.isInProgress) return
                val ok = handleFocusOrLockPoint(e.x, e.y, lockAfAe = true)
                if (ok) {
                    val lens = activeLens
                    downX = e.x
                    downY = e.y
                    evDragOriginY = e.y
                    evStartSteps = modeDefaultEvSteps(lens)
                    lastSentEvSteps = evStartSteps
                }
            }
        })

        fun cancelTapDetector(src: MotionEvent) {
            val cancelEv = MotionEvent.obtain(src)
            cancelEv.action = MotionEvent.ACTION_CANCEL
            tapDetector.onTouchEvent(cancelEv)
            cancelEv.recycle()
        }

        viewfinderTouchArea.setOnTouchListener { _, event ->
            scaleDetector.onTouchEvent(event)

            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    multiTouchSeen = false
                    isDraggingTouchEv = false
                    movedBeyondSlop = false
                    horizontalSwipeHandled = false
                    downX = event.x
                    downY = event.y
                    evDragOriginY = event.y
                    evStartSteps = currentSettings.evSteps
                    lastSentEvSteps = evStartSteps
                }
                MotionEvent.ACTION_POINTER_DOWN -> {
                    multiTouchSeen = true
                    cancelTapDetector(event)
                    if (isDraggingTouchEv) {
                        isDraggingTouchEv = false
                        activeLens?.let { lens ->
                            overlay.updateFocusExposure(
                                evNormFromSteps(lastSentEvSteps, lens),
                                lastSentEvSteps * lens.aeCompStep.toFloat(),
                                dragging = false
                            )
                        }
                    }
                }
                MotionEvent.ACTION_MOVE -> {
                    if (!multiTouchSeen && event.pointerCount == 1 && !scaleDetector.isInProgress) {
                        val dx = event.x - downX
                        val dy = event.y - downY
                        if (!movedBeyondSlop && hypot(dx.toDouble(), dy.toDouble()) > touchSlop) {
                            movedBeyondSlop = true
                            // Bug fix 1.7 #3: Cancel GestureDetector immediately once finger exceeds touchSlop
                            cancelTapDetector(event)
                        }

                        // Horizontal mode swipe (Leica / Familiar when enabled in Settings)
                        if (!isDraggingTouchEv && !horizontalSwipeHandled &&
                            ::chrome.isInitialized && chrome.supportsHorizontalModeSwipe && appConfig.swipeToChangeMode &&
                            abs(dx) > dp(48) && abs(dx) > abs(dy) * 1.5f
                        ) {
                            horizontalSwipeHandled = true
                            val delta = if (dx < 0f) 1 else -1
                            stepShootingMode(delta)
                            return@setOnTouchListener true
                        }

                        // Vertical EV drag when focus reticle is visible
                        val lens = activeLens
                        if (!horizontalSwipeHandled && lens != null && overlay.isFocusWidgetActive) {
                            if (!isDraggingTouchEv) {
                                if (abs(dy) > touchSlop && abs(dy) > abs(dx) * 1.15f) {
                                    isDraggingTouchEv = true
                                    evDragOriginY = event.y
                                    evStartSteps = currentSettings.evSteps
                                    lastSentEvSteps = evStartSteps
                                }
                            }
                            if (isDraggingTouchEv) {
                                val dragSpanPx = dp(165).toFloat().coerceAtLeast(80f)
                                val maxAbsSteps = max(
                                    abs(lens.aeCompRange.lower),
                                    abs(lens.aeCompRange.upper)
                                ).coerceAtLeast(1)
                                val deltaNorm = (-(event.y - evDragOriginY) / dragSpanPx).coerceIn(-1.5f, 1.5f)
                                val targetSteps = (evStartSteps + (deltaNorm * maxAbsSteps).roundToInt())
                                    .coerceIn(lens.aeCompRange.lower, lens.aeCompRange.upper)
                                val evVal = targetSteps * lens.aeCompStep.toFloat()
                                overlay.updateFocusExposure(evNormFromSteps(targetSteps, lens), evVal, dragging = true)
                                if (targetSteps != lastSentEvSteps) {
                                    lastSentEvSteps = targetSteps
                                    controller.adjustExposureLive(targetSteps, dragging = true)
                                }
                            }
                        }
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (isDraggingTouchEv) {
                        isDraggingTouchEv = false
                        activeLens?.let { lens ->
                            overlay.updateFocusExposure(
                                evNormFromSteps(lastSentEvSteps, lens),
                                lastSentEvSteps * lens.aeCompStep.toFloat(),
                                dragging = false
                            )
                            controller.adjustExposureLive(lastSentEvSteps, dragging = false)
                        }
                        return@setOnTouchListener true
                    }
                    if (horizontalSwipeHandled) {
                        horizontalSwipeHandled = false
                        return@setOnTouchListener true
                    }
                }
            }

            if (!multiTouchSeen && !isDraggingTouchEv && !horizontalSwipeHandled && !scaleDetector.isInProgress) {
                tapDetector.onTouchEvent(event)
            }
            true
        }
    }

    // =========================================================================
    // Camera Controls (Lens, Zoom, Flash, RAW, Aspect, Timer, Panels)
    // =========================================================================

    private fun selectRearLens(lens: LensInfo) {
        if (captureMode == CaptureMode.VIDEO && appConfig.videoFps == VideoFps.FPS_60 && !lens.supports60Fps) {
            return
        }
        lastRearLens = lens
        val keepDiopter = if (activeShootingMode == ShootingMode.STREET) {
            metersToDiopter(streetSnapMeters, lens)
        } else null
        renderer.previewCropZoom = 1.0f
        controller.switchLens(lens, 1.0f, initialFocusDiopter = keepDiopter)
    }

    private fun applyZoom(zoom: Float, showTransient: Boolean = true) {
        val lens = activeLens ?: return
        val clamped = zoom.coerceIn(1.0f, lens.maxZoom)
        currentSettings = currentSettings.copy(zoomRatio = clamped)
        renderer.previewCropZoom = if (usesSoftwareZoomNow(lens)) clamped else 1.0f
        controller.updateSettings({ s, _ -> s.copy(zoomRatio = clamped) })
        renderChrome(showTransientZoom = showTransient)
    }

    private fun cycleFlash() {
        val lens = activeLens ?: return
        if (!lens.supportsFlash) {
            showStatus("Ống kính này không hỗ trợ đèn flash")
            return
        }
        val all = FlashOption.values()
        val next = all[(currentSettings.flash.ordinal + 1) % all.size]
        controller.updateSettings({ s, _ -> s.copy(flash = next) })
    }

    private fun toggleRaw() {
        val lens = activeLens ?: return
        if (!lens.supportsRaw) {
            showStatus("Camera trước không hỗ trợ chụp RAW")
            return
        }
        val next = !currentSettings.rawEnabled
        controller.updateSettings({ s, _ -> s.copy(rawEnabled = next) }, rebuildSession = true)
    }

    private fun cycleAspectRatio() {
        val all = AspectRatioOption.values()
        val next = all[(appConfig.aspectRatio.ordinal + 1) % all.size]
        selectAspectRatio(next)
    }

    private fun selectAspectRatio(next: AspectRatioOption) {
        appConfig = appConfig.copy(aspectRatio = next)
        AppPrefs.save(this, appConfig)
        // Section 1.2: Aspect ratio already has immediate visual frame feedback — NO toast!
        applyTheme()
    }

    private fun cycleTimer() {
        val steps = listOf(0, 3, 5, 10)
        val next = steps[(steps.indexOf(appConfig.timerSeconds) + 1) % steps.size]
        appConfig = appConfig.copy(timerSeconds = next)
        AppPrefs.save(this, appConfig)
        if (next == 0 && timerRemaining > 0) {
            uiHandler.removeCallbacks(timerTickRunnable)
            timerRemaining = 0
            overlay.countdownSec = 0
        }
        renderChrome()
    }

    private fun resolveTargetLongOverShort(): Float? = when (appConfig.aspectRatio) {
        AspectRatioOption.RATIO_4_3 -> null
        AspectRatioOption.RATIO_1_1 -> 1.0f
        AspectRatioOption.RATIO_16_9 -> 16f / 9f
        AspectRatioOption.RATIO_CINE -> 2.39f
        AspectRatioOption.RATIO_XPAN -> 65f / 24f
        AspectRatioOption.RATIO_FULL -> {
            val w = rootStack.width.takeIf { it > 0 } ?: resources.displayMetrics.widthPixels
            val h = rootStack.height.takeIf { it > 0 } ?: resources.displayMetrics.heightPixels
            max(w, h).toFloat() / min(w, h).toFloat()
        }
    }

    private fun toggleLutPanel(tabIndex: Int = 0) {
        val targetTab = LutStudioTab.values().getOrElse(tabIndex) { LutStudioTab.LUT }
        if (openSheet == OpenSheet.LUT && activeLutStudioTab == targetTab) {
            closePanelSheet()
        } else {
            activeLutStudioTab = targetTab
            refreshLutStudioTabs()
            refreshLutHeader()
            rebuildLutChips()
            refreshFilmTabUi()
            rebuildRecipeChips()
            openPanelSheet(OpenSheet.LUT, lutPanel)
        }
    }

    private fun toggleProPanel() {
        if (openSheet == OpenSheet.PRO) {
            closePanelSheet()
        } else {
            refreshProPanel()
            openPanelSheet(OpenSheet.PRO, proPanel)
        }
    }

    private fun toggleFrontBack() {
        if (activeRecorder?.isRecording == true) {
            showStatus("Dừng quay để đổi camera trước/sau")
            return
        }
        val current = activeLens ?: return
        if (current.isFront) {
            val target = lastRearLens ?: rearLenses.firstOrNull() ?: return
            controller.switchLens(target, 1.0f)
        } else {
            val front = frontLens ?: run {
                showStatus("Không tìm thấy camera trước")
                return
            }
            lastRearLens = current
            controller.switchLens(front, 1.0f)
        }
    }

    private fun openLastPhoto() {
        val uri = lastSavedUri ?: run {
            showStatus("Chưa có ảnh hoặc video mới quay")
            return
        }
        try {
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, lastSavedMime)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(intent)
        } catch (_: Exception) {
            showStatus("Không mở được ứng dụng Thư viện")
        }
    }

    private fun availableShutterStops(lens: LensInfo): List<Long> {
        val list = SHUTTER_STOPS_NS.filter { it in lens.exposureTimeRange.lower..lens.exposureTimeRange.upper }
        return if (list.isNotEmpty()) list else listOf(lens.exposureTimeRange.lower, lens.exposureTimeRange.upper)
    }

    private fun refreshProPanel() {
        val lens = activeLens ?: return
        rebuildProAssistRow()

        for (i in 0 until proTabRow.childCount) {
            val tv = proTabRow.getChildAt(i) as TextView
            val tab = tv.tag as ProTab
            val selected = tab == activeProTab
            tv.setTextColor(if (selected) accentColor else TEXT_MUTED)
            tv.typeface = if (selected) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        }

        updatingSlider = true
        when (activeProTab) {
            ProTab.EV -> {
                wbRow.visibility = View.GONE
                proSeekBar.visibility = View.VISIBLE
                proAutoBtn.visibility = View.VISIBLE
                val minVal = lens.aeCompRange.lower
                val maxVal = lens.aeCompRange.upper
                proSeekBar.max = (maxVal - minVal).coerceAtLeast(1)
                proSeekBar.progress = (currentSettings.evSteps - minVal).coerceIn(0, proSeekBar.max)
                val evVal = currentSettings.evSteps * lens.aeCompStep.toFloat()
                proValueText.text = String.format(Locale.US, "Bù sáng EV: %+.1f", evVal)
            }
            ProTab.ISO -> {
                wbRow.visibility = View.GONE
                proSeekBar.visibility = View.VISIBLE
                proAutoBtn.visibility = View.VISIBLE
                proSeekBar.max = 100
                val iso = currentSettings.manualIso
                if (iso == null) {
                    proSeekBar.progress = 20
                    proValueText.text = "ISO: Tự động"
                } else {
                    val t = (ln(iso.toDouble() / lens.isoRange.lower) /
                        ln(lens.isoRange.upper.toDouble() / lens.isoRange.lower)).coerceIn(0.0, 1.0)
                    proSeekBar.progress = (t * 100).roundToInt()
                    proValueText.text = "ISO: $iso"
                }
            }
            ProTab.SHUTTER -> {
                wbRow.visibility = View.GONE
                proSeekBar.visibility = View.VISIBLE
                proAutoBtn.visibility = View.VISIBLE
                val stops = availableShutterStops(lens)
                proSeekBar.max = (stops.size - 1).coerceAtLeast(1)
                val cur = currentSettings.manualShutterNs
                if (cur == null) {
                    proSeekBar.progress = (stops.size / 2).coerceIn(0, proSeekBar.max)
                    val floorNote = currentSettings.minShutterFloorNs?.let { " (Sàn ≥${formatShutter(it)})" } ?: ""
                    proValueText.text = "Tốc độ: Tự động$floorNote"
                } else {
                    val idx = stops.indices.minByOrNull { abs(stops[it] - cur) } ?: 0
                    proSeekBar.progress = idx
                    proValueText.text = "Tốc độ: ${formatShutter(cur)}"
                }
            }
            ProTab.FOCUS -> {
                wbRow.visibility = View.GONE
                proSeekBar.visibility = if (lens.supportsAf) View.VISIBLE else View.GONE
                proAutoBtn.visibility = View.VISIBLE
                proSeekBar.max = 100
                if (!lens.supportsAf) {
                    proValueText.text = "Tiêu cự cố định (không hỗ trợ MF)"
                } else {
                    val mf = currentSettings.manualFocusDiopter
                    if (mf == null) {
                        proSeekBar.progress = 0
                        proValueText.text = "Lấy nét: Tự động (AF)"
                    } else {
                        proSeekBar.progress = ((mf / lens.minFocusDistance) * 100f).roundToInt().coerceIn(0, 100)
                        proValueText.text = "Lấy nét tay: ${formatFocusDistance(mf)}"
                    }
                }
            }
            ProTab.WB -> {
                proSeekBar.visibility = View.GONE
                wbRow.visibility = View.VISIBLE
                proAutoBtn.visibility = View.GONE
                proValueText.text = "Cân bằng trắng: ${currentSettings.awb.label}"
                for (i in 0 until wbRow.childCount) {
                    val tv = wbRow.getChildAt(i) as TextView
                    val opt = tv.tag as AwbOption
                    val sel = opt == currentSettings.awb
                    tv.setTextColor(if (sel) onAccentColor else Color.WHITE)
                    tv.background = pillDrawable(if (sel) accentColor else pillFillColor(true), radiusDp = 10)
                }
            }
        }
        updatingSlider = false
    }

    private fun applyProSlider(progress: Int) {
        val lens = activeLens ?: return
        when (activeProTab) {
            ProTab.EV -> {
                val steps = lens.aeCompRange.lower + progress
                controller.updateSettings({ s, _ ->
                    s.copy(evSteps = steps, manualIso = null, manualShutterNs = null)
                })
            }
            ProTab.ISO -> {
                val t = progress / 100.0
                val rawIso = lens.isoRange.lower * exp(t * ln(lens.isoRange.upper.toDouble() / lens.isoRange.lower))
                val rounded = ((rawIso / 10.0).roundToInt() * 10).coerceIn(lens.isoRange.lower, lens.isoRange.upper)
                controller.updateSettings({ s, _ -> s.copy(manualIso = rounded) })
            }
            ProTab.SHUTTER -> {
                val stops = availableShutterStops(lens)
                val ns = stops[progress.coerceIn(0, stops.lastIndex)]
                controller.updateSettings({ s, _ -> s.copy(manualShutterNs = ns) })
            }
            ProTab.FOCUS -> {
                if (!lens.supportsAf) return
                val diopter = (progress / 100f) * lens.minFocusDistance
                controller.updateSettings({ s, _ -> s.copy(manualFocusDiopter = diopter) })
            }
            ProTab.WB -> {}
        }
    }

    private fun resetCurrentProTab() {
        when (activeProTab) {
            ProTab.EV -> controller.updateSettings({ s, _ -> s.copy(evSteps = 0) })
            ProTab.ISO -> controller.updateSettings({ s, _ -> s.copy(manualIso = null) })
            ProTab.SHUTTER -> controller.updateSettings({ s, _ -> s.copy(manualShutterNs = null) })
            ProTab.FOCUS -> {
                streetSnapMeters = null
                controller.updateSettings({ s, _ -> s.copy(manualFocusDiopter = null) })
            }
            ProTab.WB -> controller.updateSettings({ s, _ -> s.copy(awb = AwbOption.AUTO) })
        }
    }

    private fun formatShutter(ns: Long): String {
        if (ns <= 0L) return "--"
        val sec = ns / 1_000_000_000.0
        return if (sec >= 0.5) String.format(Locale.US, "%.1fs", sec)
        else "1/${(1.0 / sec).roundToInt().coerceAtLeast(1)}s"
    }

    private fun formatFocusDistance(diopter: Float): String {
        if (diopter < 0.06f) return "∞ (Vô cực)"
        val meters = 1.0f / diopter
        return if (meters >= 1.0f) String.format(Locale.US, "%.1fm", meters)
        else String.format(Locale.US, "%dcm", (meters * 100f).roundToInt())
    }

    private fun showStatus(msg: String) {
        toastPill.showMessage(msg)
    }

    private fun maybeStartCamera() {
        if (cameraStarted) return
        val st = surfaceTexture ?: return
        val lens = activeLens ?: return
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) return
        cameraStarted = true
        controller.start(st, lens, currentSettings)
    }

    // =========================================================================
    // Electronic Horizon Leveler (SensorEventListener)
    // =========================================================================

    override fun onSensorChanged(event: SensorEvent?) {
        if (event == null || !appConfig.showLeveler) return
        val ax = event.values[0]
        val ay = event.values[1]
        val az = event.values[2]

        val (sx, sy) = when (renderer.displayRotationMode) {
            1 -> -ay to ax
            2 -> -ax to -ay
            3 -> ay to -ax
            else -> ax to ay
        }
        val planar = hypot(sx.toDouble(), sy.toDouble()).toFloat()
        if (planar < 1.2f) {
            val pitchFlat = Math.toDegrees(atan2(az.toDouble(), planar.toDouble().coerceAtLeast(0.01))).toFloat()
            smoothedPitch += (pitchFlat - smoothedPitch) * 0.18f
            overlay.updateLevelAngles(smoothedRoll * 0.9f, smoothedPitch)
            return
        }
        val rawRoll = Math.toDegrees(atan2(sx.toDouble(), sy.toDouble())).toFloat()
        val rawPitch = Math.toDegrees(atan2(az.toDouble(), planar.toDouble())).toFloat()
        smoothedRoll += (rawRoll - smoothedRoll) * 0.18f
        smoothedPitch += (rawPitch - smoothedPitch) * 0.18f
        overlay.updateLevelAngles(smoothedRoll, smoothedPitch)
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}

    override fun onResume() {
        super.onResume()
        applyImmersiveFullscreen()
        glView.onResume()
        renderer.displayRotationMode = currentDisplayRotationMode()
        orientationListener?.enable()
        gravitySensor?.let { sensorManager?.registerListener(this, it, SensorManager.SENSOR_DELAY_UI) }
        maybeStartCamera()
    }

    override fun onPause() {
        if (activeRecorder?.isRecording == true) {
            stopVideoRecording()
        }
        uiHandler.removeCallbacks(timerTickRunnable)
        uiHandler.removeCallbacks(burstLoopRunnable)
        uiHandler.removeCallbacks(hideLoupeRunnable)
        timerRemaining = 0
        burstActive = false
        burstCount = 0
        overlay.countdownSec = 0
        sensorManager?.unregisterListener(this)
        orientationListener?.disable()
        cameraStarted = false
        surfaceTexture = null
        controller.stop()
        glView.onPause()
        super.onPause()
    }

    override fun onDestroy() {
        controller.destroy()
        lutIo.shutdown()
        super.onDestroy()
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (appConfig.volumeShutter && settingsOverlay == null && lutVaultOverlay == null &&
            (keyCode == KeyEvent.KEYCODE_VOLUME_DOWN || keyCode == KeyEvent.KEYCODE_VOLUME_UP)
        ) {
            if (event?.repeatCount == 0) {
                onShutterSingleTap()
            } else if ((event?.repeatCount ?: 0) >= 2 && !controller.isCaptureBusy()) {
                burstCount++
                renderChrome()
                fireSingleCapture(burstIndex = burstCount)
            }
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent?): Boolean {
        if (burstCount > 0 && !burstActive &&
            (keyCode == KeyEvent.KEYCODE_VOLUME_DOWN || keyCode == KeyEvent.KEYCODE_VOLUME_UP)
        ) {
            val count = burstCount
            burstCount = 0
            renderChrome()
            showStatus("Đã chụp liên tiếp $count tấm")
        }
        return super.onKeyUp(keyCode, event)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_CAMERA && grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) {
            maybeStartCamera()
        } else if (requestCode == REQ_CAMERA) {
            Toast.makeText(this, "x100p cần quyền Camera để hoạt động", Toast.LENGTH_LONG).show()
        } else if (requestCode == REQ_RECORD_AUDIO) {
            val shouldStart = pendingRecordAfterAudioPerm
            pendingRecordAfterAudioPerm = false
            if (shouldStart) {
                if (grantResults.firstOrNull() != PackageManager.PERMISSION_GRANTED) {
                    showStatus("Quay video không có âm thanh (chưa cấp quyền Micro)")
                }
                startVideoRecording()
            }
        }
    }

    // =========================================================================
    // CameraListener Callbacks
    // =========================================================================

    override fun onLensActive(lens: LensInfo, settings: CameraSettings) {
        runOnUiThread {
            val lensChanged = activeLens?.idKey != lens.idKey
            activeLens = lens
            currentSettings = settings
            renderer.previewCropZoom = if (usesSoftwareZoomNow(lens)) settings.zoomRatio else 1.0f
            if (lensChanged) {
                overlay.clearFocusAndLock()
            } else if (overlay.isFocusWidgetActive && !isDraggingTouchEv) {
                overlay.updateFocusExposure(
                    evNormFromSteps(settings.evSteps, lens),
                    settings.evSteps * lens.aeCompStep.toFloat(),
                    dragging = false
                )
            }
            renderChrome()
            if (openSheet == OpenSheet.MODE) refreshModePanel()
            if (openSheet == OpenSheet.PRO) refreshProPanel()
        }
    }

    override fun onTelemetry(telemetry: Telemetry) {
        runOnUiThread {
            lastTelemetry = telemetry
            if (::chrome.isInitialized) {
                chrome.updateTelemetry(buildChromeState())
            }
        }
    }

    override fun onFocusResult(locked: Boolean) {
        runOnUiThread { overlay.markFocusResult(locked) }
    }

    override fun onCaptureStarted() {
        runOnUiThread { overlay.triggerShutterBlink() }
    }

    override fun onPhotoSaved(photo: SavedPhoto) {
        runOnUiThread {
            lastSavedUri = photo.jpegUri ?: photo.dngUri
            lastSavedMime = "image/*"
            photo.thumbnail?.let { lastThumbBitmap = it }
            renderChrome()
            showStatus(photo.summary)
        }
    }

    override fun onStreamSizeChanged(width: Int, height: Int) {
        renderer.setSensorStreamSize(width, height)
    }

    override fun onError(message: String) {
        runOnUiThread { showStatus(message) }
    }

    /**
     * Picks an RGBA8888 OpenGL ES 3.0 EGLConfig with EGL_RECORDABLE_ANDROID = 1 so the same
     * EGLContext can render cleanly into BOTH the preview Surface AND MediaCodec.createInputSurface().
     */
    private class RecordableEglConfigChooser : GLSurfaceView.EGLConfigChooser {
        override fun chooseConfig(
            egl: javax.microedition.khronos.egl.EGL10,
            display: javax.microedition.khronos.egl.EGLDisplay
        ): javax.microedition.khronos.egl.EGLConfig {
            val attrs = intArrayOf(
                javax.microedition.khronos.egl.EGL10.EGL_RED_SIZE, 8,
                javax.microedition.khronos.egl.EGL10.EGL_GREEN_SIZE, 8,
                javax.microedition.khronos.egl.EGL10.EGL_BLUE_SIZE, 8,
                javax.microedition.khronos.egl.EGL10.EGL_ALPHA_SIZE, 8,
                javax.microedition.khronos.egl.EGL10.EGL_RENDERABLE_TYPE, 0x0040, // EGL_OPENGL_ES3_BIT_KHR
                0x3142, 1, // EGL_RECORDABLE_ANDROID
                javax.microedition.khronos.egl.EGL10.EGL_NONE
            )
            val configs = arrayOfNulls<javax.microedition.khronos.egl.EGLConfig>(1)
            val num = IntArray(1)
            if (egl.eglChooseConfig(display, attrs, configs, 1, num) && num[0] > 0 && configs[0] != null) {
                return configs[0]!!
            }
            val fallback = intArrayOf(
                javax.microedition.khronos.egl.EGL10.EGL_RED_SIZE, 8,
                javax.microedition.khronos.egl.EGL10.EGL_GREEN_SIZE, 8,
                javax.microedition.khronos.egl.EGL10.EGL_BLUE_SIZE, 8,
                javax.microedition.khronos.egl.EGL10.EGL_RENDERABLE_TYPE, 4,
                javax.microedition.khronos.egl.EGL10.EGL_NONE
            )
            egl.eglChooseConfig(display, fallback, configs, 1, num)
            return configs[0]!!
        }
    }
}
