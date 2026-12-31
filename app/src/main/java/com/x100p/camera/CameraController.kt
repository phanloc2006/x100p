package com.x100p.camera

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.ImageFormat
import android.graphics.Rect
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraConstrainedHighSpeedCaptureSession
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureFailure
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.TotalCaptureResult
import android.hardware.camera2.params.MeteringRectangle
import android.hardware.camera2.params.OutputConfiguration
import android.hardware.camera2.params.SessionConfiguration
import android.media.Image
import android.media.ImageReader
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.view.Surface
import java.util.concurrent.Executors
import kotlin.math.roundToInt

enum class FlashOption(val label: String) {
    OFF("Tắt"),
    AUTO("Tự động"),
    ON("Bật"),
    TORCH("Đèn pin")
}

enum class AwbOption(val label: String, val mode: Int) {
    AUTO("Tự động", CaptureRequest.CONTROL_AWB_MODE_AUTO),
    DAYLIGHT("Nắng", CaptureRequest.CONTROL_AWB_MODE_DAYLIGHT),
    CLOUDY("Mây", CaptureRequest.CONTROL_AWB_MODE_CLOUDY_DAYLIGHT),
    INCANDESCENT("Đèn vàng", CaptureRequest.CONTROL_AWB_MODE_INCANDESCENT),
    FLUORESCENT("Huỳnh quang", CaptureRequest.CONTROL_AWB_MODE_FLUORESCENT)
}

data class CameraSettings(
    val zoomRatio: Float = 1.0f,
    val rawEnabled: Boolean = false,
    val naturalMode: Boolean = false,
    val flash: FlashOption = FlashOption.OFF,
    val awb: AwbOption = AwbOption.AUTO,
    val evSteps: Int = 0,
    val manualIso: Int? = null,
    val manualShutterNs: Long? = null,
    val manualFocusDiopter: Float? = null,
    val minShutterFloorNs: Long? = null, // e.g. 4_000_000L (1/250s) for Street, 3_125_000L (1/320s) for Stage
    val videoMode: Boolean = false,
    val videoFps: Int = 30,
    val videoStabilization: Boolean = true,
    val prefer4kStream: Boolean = true
)

data class Telemetry(
    val iso: Int,
    val exposureNs: Long,
    val focusDistance: Float,
    val afState: Int,
    val zoomRatio: Float,
    val focalMm: Float
)

interface CameraListener {
    fun onLensActive(lens: LensInfo, settings: CameraSettings)
    fun onTelemetry(telemetry: Telemetry)
    fun onFocusResult(locked: Boolean)
    fun onCaptureStarted()
    fun onPhotoSaved(photo: SavedPhoto)
    fun onStreamSizeChanged(width: Int, height: Int) {}
    fun onError(message: String)
}

class CameraController(
    private val ctx: Context,
    private val listener: CameraListener
) {
    private val mgr = ctx.getSystemService(Context.CAMERA_SERVICE) as CameraManager
    private val camThread = HandlerThread("x100p-camera").also { it.start() }
    private val camHandler = Handler(camThread.looper)
    private val ioExecutor = Executors.newSingleThreadExecutor()

    private var surfaceTexture: SurfaceTexture? = null
    private var previewSurface: Surface? = null
    private var directRecordSurface: Surface? = null
    private var onNextSessionConfigured: (() -> Unit)? = null
    private var cameraDevice: CameraDevice? = null
    private var openedLogicalId: String? = null
    private var openedInVideoMode = false
    private var openedHighSpeed = false
    private var session: CameraCaptureSession? = null
    private var jpegReader: ImageReader? = null
    private var rawReader: ImageReader? = null

    private var currentLens: LensInfo? = null
    private var settings = CameraSettings()
    private var active = false
    private var sessionSeq = 0

    // Latest auto values from HAL so switching one Pro slider (e.g. ISO only) keeps a sane value for Shutter.
    @Volatile private var lastAutoIso = 200
    @Volatile private var lastAutoExposureNs = 16_666_666L
    @Volatile private var deviceOrientationDeg = 0

    private var lastTelemetryMs = 0L
    private var tapFocusActive = false
    private var tapRegions: Array<MeteringRectangle>? = null
    @Volatile var isAfAeLocked: Boolean = false
        private set
    private var aeHardwareLocked = false
    private var focusResultReported = false
    private var resetFocusRunnable: Runnable? = null
    private var lockAeRunnable: Runnable? = null

    private class PendingCapture(
        val lens: LensInfo,
        val expectRaw: Boolean,
        val orientationDeg: Int,
        val zoomRatio: Float,
        val softwareCropZoom: Float,
        val targetLongOverShort: Float?,
        val forceWidescreen: Boolean,
        val lut: CubeLut?,
        val lutIntensity: Float,
        val film: FilmStyleParams,
        val watermarkStyle: WatermarkStyle,
        val styleTag: String?,
        val burstIndex: Int,
        val jpegQuality: Int,
        val baseName: String
    ) {
        var jpegBytes: ByteArray? = null
        var rawImage: Image? = null
        var totalResult: TotalCaptureResult? = null
        var done = false
    }

    @Volatile
    private var pendingCapture: PendingCapture? = null

    fun isCaptureBusy(): Boolean = pendingCapture != null

    fun setDeviceOrientation(deg: Int) {
        deviceOrientationDeg = ((deg + 45) / 90 * 90) % 360
    }

    fun start(st: SurfaceTexture, lens: LensInfo, initialSettings: CameraSettings) {
        camHandler.post {
            active = true
            surfaceTexture = st
            currentLens = lens
            settings = clampSettings(initialSettings, lens)
            openOrSwitchInternal(lens, rebuildSessionOnly = false)
        }
    }

    private fun useHighSpeed4k60(lens: LensInfo, s: CameraSettings = settings): Boolean =
        s.videoMode && s.videoFps >= 60 && !lens.isFront && lens.supportsHighSpeed60 && lens.highSpeedCameraId != null

    private fun useLogicalVideoPipeline(lens: LensInfo, s: CameraSettings = settings): Boolean =
        s.videoMode && !lens.isFront && lens.rearLogicalId != null && !useHighSpeed4k60(lens, s)

    private fun targetCameraIdFor(lens: LensInfo, s: CameraSettings = settings): String = when {
        useHighSpeed4k60(lens, s) -> lens.highSpeedCameraId!!
        useLogicalVideoPipeline(lens, s) -> lens.rearLogicalId!!
        else -> lens.logicalId
    }

    fun isHighSpeedSessionActive(): Boolean = openedHighSpeed

    fun setDirectRecordSurface(surface: Surface?, onReady: (() -> Unit)? = null) {
        camHandler.post {
            directRecordSurface = surface
            val lens = currentLens
            val dev = cameraDevice
            if (active && lens != null && dev != null) {
                onNextSessionConfigured = onReady
                configureSessionInternal(dev, lens)
            } else {
                onReady?.invoke()
            }
        }
    }

    fun switchLens(lens: LensInfo, targetZoom: Float = 1.0f, initialFocusDiopter: Float? = null) {
        camHandler.post {
            if (!active) return@post
            val oldLens = currentLens
            val wasLogicalVideo = oldLens != null && useLogicalVideoPipeline(oldLens)
            val wasHighSpeed = openedHighSpeed
            currentLens = lens
            tapFocusActive = false
            tapRegions = null
            isAfAeLocked = false
            aeHardwareLocked = false
            cancelResetFocus()
            val nextSettings = settings.copy(
                zoomRatio = targetZoom.coerceIn(1.0f, lens.maxZoom),
                manualFocusDiopter = if (lens.supportsAf) initialFocusDiopter?.coerceIn(0f, lens.minFocusDistance) else null
            )
            settings = clampSettings(nextSettings, lens)
            val nowLogicalVideo = useLogicalVideoPipeline(lens)
            val targetId = targetCameraIdFor(lens)
            val sameDevice = (cameraDevice != null && openedLogicalId == targetId)

            // Seamless live lens switching in Rear Video mode (0.6x <-> 1x <-> 4.3x at 30p/24p via Logical "0",
            // OR 1x <-> 4.3x smooth zoom at 60p in HighSpeed without session rebuild or interrupting MediaCodec!):
            val nowHighSpeed = useHighSpeed4k60(lens)
            if (sameDevice && session != null && ((wasLogicalVideo && nowLogicalVideo && openedInVideoMode) || (wasHighSpeed && nowHighSpeed))) {
                applyRepeatingPreview()
                listener.onLensActive(lens, settings)
                return@post
            }

            val needNewSession = oldLens == null || oldLens.idKey != lens.idKey || openedInVideoMode != settings.videoMode
            if (sameDevice && !needNewSession) {
                applyRepeatingPreview()
                listener.onLensActive(lens, settings)
            } else {
                openOrSwitchInternal(lens, rebuildSessionOnly = sameDevice)
            }
        }
    }

    fun updateSettings(transform: (CameraSettings, LensInfo) -> CameraSettings, rebuildSession: Boolean = false) {
        camHandler.post {
            val lens = currentLens ?: return@post
            val oldRaw = settings.rawEnabled && lens.supportsRaw && !settings.videoMode
            val oldVideo = settings.videoMode
            val old4k = settings.prefer4kStream
            val old60 = settings.videoFps >= 60
            val oldStab = settings.videoStabilization
            settings = clampSettings(transform(settings, lens), lens)
            val newRaw = settings.rawEnabled && lens.supportsRaw && !settings.videoMode
            val new60 = settings.videoFps >= 60
            val newStab = settings.videoStabilization
            val targetId = targetCameraIdFor(lens)
            val deviceChanged = (openedLogicalId != targetId)
            val streamChanged = (oldVideo != settings.videoMode) ||
                (settings.videoMode && (old4k != settings.prefer4kStream || old60 != new60 || oldStab != newStab))

            if (active && deviceChanged) {
                openOrSwitchInternal(lens, rebuildSessionOnly = false)
            } else if (rebuildSession || oldRaw != newRaw || streamChanged) {
                if (active && cameraDevice != null) {
                    configureSessionInternal(cameraDevice!!, lens)
                }
            } else {
                applyRepeatingPreview()
            }
            listener.onLensActive(lens, settings)
        }
    }

    fun tapToFocus(
        normX: Float,
        normY: Float,
        lockAfAe: Boolean = false,
        baseEvSteps: Int? = null
    ) {
        camHandler.post {
            val lens = currentLens ?: return@post
            val dev = cameraDevice ?: return@post
            val sess = session ?: return@post

            val rect = computeMeteringRect(lens, normX, normY, settings.zoomRatio)
            val regions = arrayOf(MeteringRectangle(rect, MeteringRectangle.METERING_WEIGHT_MAX))
            tapRegions = regions
            tapFocusActive = true
            isAfAeLocked = lockAfAe
            aeHardwareLocked = false
            focusResultReported = false
            cancelResetFocus()

            if (baseEvSteps != null && settings.manualIso == null && settings.manualShutterNs == null) {
                settings = clampSettings(settings.copy(evSteps = baseEvSteps), lens)
                listener.onLensActive(lens, settings)
            }

            val canRunAf = lens.supportsAf && settings.manualFocusDiopter == null
            try {
                if (canRunAf) {
                    // 1. Trigger single AF lock + fresh AE spot metering (AE unlocked during convergence)
                    val trig = buildPreviewBuilder(dev, lens)?.apply {
                        set(CaptureRequest.CONTROL_AF_TRIGGER, CaptureRequest.CONTROL_AF_TRIGGER_START)
                    } ?: return@post
                    sess.capture(trig.build(), previewCallback, camHandler)

                    // 2. Hold AF_MODE_AUTO + spot regions
                    val hold = buildPreviewBuilder(dev, lens)?.apply {
                        set(CaptureRequest.CONTROL_AF_TRIGGER, CaptureRequest.CONTROL_AF_TRIGGER_IDLE)
                    } ?: return@post
                    sess.setRepeatingRequest(hold.build(), previewCallback, camHandler)
                } else {
                    // Fixed-focus (Front) or Manual/Snap Focus: spot-meter AE at tapped region immediately
                    applyRepeatingPreview()
                    focusResultReported = true
                    listener.onFocusResult(true)
                }

                if (lockAfAe) {
                    // Allow ~340ms for HAL AE to converge on the tapped region, then engage hardware CONTROL_AE_LOCK
                    val lockR = Runnable {
                        if (isAfAeLocked) {
                            aeHardwareLocked = true
                            applyRepeatingPreview()
                        }
                    }
                    lockAeRunnable = lockR
                    camHandler.postDelayed(lockR, 340L)
                } else {
                    scheduleAutoResetFocus(5000L)
                }
            } catch (e: Exception) {
                listener.onError("Lỗi lấy nét / đo sáng: ${e.message}")
            }
        }
    }

    fun adjustExposureLive(targetEvSteps: Int, dragging: Boolean) {
        camHandler.post {
            val lens = currentLens ?: return@post
            lockAeRunnable?.let { camHandler.removeCallbacks(it) }
            lockAeRunnable = null

            settings = clampSettings(
                settings.copy(evSteps = targetEvSteps, manualIso = null, manualShutterNs = null),
                lens
            )

            if (isAfAeLocked) {
                // Release hardware AE lock briefly during active drag so MTK HAL updates EV immediately,
                // then re-engage CONTROL_AE_LOCK right after drag settles.
                aeHardwareLocked = false
                applyRepeatingPreview()
                val relock = Runnable {
                    if (isAfAeLocked) {
                        aeHardwareLocked = true
                        applyRepeatingPreview()
                    }
                }
                lockAeRunnable = relock
                camHandler.postDelayed(relock, if (dragging) 220L else 80L)
            } else {
                if (tapFocusActive) scheduleAutoResetFocus(4500L)
                applyRepeatingPreview()
            }
            listener.onLensActive(lens, settings)
        }
    }

    fun unlockAfAe() {
        camHandler.post {
            if (!isAfAeLocked && !tapFocusActive) return@post
            isAfAeLocked = false
            aeHardwareLocked = false
            tapFocusActive = false
            tapRegions = null
            cancelResetFocus()
            applyRepeatingPreview()
        }
    }

    private fun scheduleAutoResetFocus(delayMs: Long) {
        resetFocusRunnable?.let { camHandler.removeCallbacks(it) }
        val r = Runnable {
            if (!isAfAeLocked && tapFocusActive) {
                tapFocusActive = false
                tapRegions = null
                aeHardwareLocked = false
                applyRepeatingPreview()
            }
        }
        resetFocusRunnable = r
        camHandler.postDelayed(r, delayMs)
    }

    fun capturePhoto(
        lut: CubeLut? = null,
        lutIntensity: Float = 1.0f,
        film: FilmStyleParams = FilmStyleParams(),
        watermarkStyle: WatermarkStyle = WatermarkStyle.OFF,
        styleTag: String? = null,
        jpegQuality: Int = 96,
        targetLongOverShort: Float? = null,
        forceWidescreen: Boolean = false,
        burstIndex: Int = 0
    ) {
        camHandler.post {
            val lens = currentLens ?: return@post
            val dev = cameraDevice ?: return@post
            val sess = session ?: return@post
            val jReader = jpegReader ?: return@post
            if (pendingCapture != null) return@post

            val expectRaw = burstIndex == 0 && settings.rawEnabled && lens.supportsRaw && rawReader != null
            val orient = computeJpegOrientation(lens, deviceOrientationDeg)
            val suffix = if (burstIndex > 0) "_B${String.format(java.util.Locale.US, "%02d", burstIndex)}" else ""
            val capture = PendingCapture(
                lens = lens,
                expectRaw = expectRaw,
                orientationDeg = orient,
                zoomRatio = settings.zoomRatio,
                softwareCropZoom = if (lens.useSoftwareZoom) settings.zoomRatio else 1.0f,
                targetLongOverShort = targetLongOverShort,
                forceWidescreen = forceWidescreen,
                lut = lut,
                lutIntensity = lutIntensity,
                film = film,
                watermarkStyle = watermarkStyle,
                styleTag = styleTag,
                burstIndex = burstIndex,
                jpegQuality = jpegQuality.coerceIn(85, 100),
                baseName = "X100P_${MediaSaver.timestamp()}$suffix"
            )
            pendingCapture = capture
            listener.onCaptureStarted()

            // Safety cleanup if HAL fails to deliver all outputs
            camHandler.postDelayed({
                if (pendingCapture === capture && !capture.done) {
                    capture.done = true
                    try { capture.rawImage?.close() } catch (_: Exception) {}
                    pendingCapture = null
                    listener.onError("Quá thời gian chờ lưu ảnh")
                }
            }, 10_000L)

            try {
                val b = dev.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE)
                b.addTarget(jReader.surface)
                if (expectRaw) rawReader?.let { b.addTarget(it.surface) }
                applyCommonControls(b, lens, forStill = true)
                b.set(CaptureRequest.JPEG_ORIENTATION, orient)
                b.set(CaptureRequest.JPEG_QUALITY, capture.jpegQuality.toByte())
                if (expectRaw) {
                    b.set(CaptureRequest.STATISTICS_LENS_SHADING_MAP_MODE, CaptureRequest.STATISTICS_LENS_SHADING_MAP_MODE_ON)
                }

                sess.capture(b.build(), object : CameraCaptureSession.CaptureCallback() {
                    override fun onCaptureCompleted(s: CameraCaptureSession, r: CaptureRequest, result: TotalCaptureResult) {
                        if (pendingCapture === capture && !capture.done) {
                            capture.totalResult = result
                            tryFinalizeCapture(capture)
                        }
                    }

                    override fun onCaptureFailed(s: CameraCaptureSession, r: CaptureRequest, failure: CaptureFailure) {
                        if (pendingCapture === capture && !capture.done) {
                            capture.done = true
                            try { capture.rawImage?.close() } catch (_: Exception) {}
                            pendingCapture = null
                            listener.onError("Chụp thất bại (mã ${failure.reason})")
                        }
                    }
                }, camHandler)
            } catch (e: Exception) {
                capture.done = true
                try { capture.rawImage?.close() } catch (_: Exception) {}
                pendingCapture = null
                listener.onError("Lỗi chụp ảnh: ${e.message}")
            }
        }
    }

    fun stop() {
        val latch = java.util.concurrent.CountDownLatch(1)
        camHandler.post {
            active = false
            cancelResetFocus()
            closeSessionAndReaders()
            closeDevice()
            latch.countDown()
        }
        try { latch.await(2, java.util.concurrent.TimeUnit.SECONDS) } catch (_: Exception) {}
    }

    fun destroy() {
        stop()
        camThread.quitSafely()
        ioExecutor.shutdown()
    }

    @SuppressLint("MissingPermission")
    private fun openOrSwitchInternal(lens: LensInfo, rebuildSessionOnly: Boolean) {
        if (!active) return
        val seq = ++sessionSeq
        val targetId = targetCameraIdFor(lens)
        if (rebuildSessionOnly && cameraDevice != null && openedLogicalId == targetId) {
            configureSessionInternal(cameraDevice!!, lens)
            return
        }

        closeSessionAndReaders()
        closeDevice()

        try {
            mgr.openCamera(targetId, object : CameraDevice.StateCallback() {
                override fun onOpened(camera: CameraDevice) {
                    if (!active || seq != sessionSeq) {
                        camera.close()
                        return
                    }
                    cameraDevice = camera
                    openedLogicalId = targetId
                    configureSessionInternal(camera, lens)
                }

                override fun onDisconnected(camera: CameraDevice) {
                    camera.close()
                    if (cameraDevice === camera) {
                        cameraDevice = null
                        openedLogicalId = null
                    }
                }

                override fun onError(camera: CameraDevice, error: Int) {
                    camera.close()
                    if (cameraDevice === camera) {
                        cameraDevice = null
                        openedLogicalId = null
                    }
                    listener.onError("Lỗi mở camera ${lens.shortName} (mã $error)")
                }
            }, camHandler)
        } catch (e: Exception) {
            listener.onError("Không thể mở camera: ${e.message}")
        }
    }

    private fun configureSessionInternal(dev: CameraDevice, lens: LensInfo) {
        if (!active) return
        val st = surfaceTexture ?: return
        val seq = ++sessionSeq

        closeSessionAndReaders()

        try {
            val isVideo = settings.videoMode
            val highSpeed = useHighSpeed4k60(lens)
            val logicalVideo = useLogicalVideoPipeline(lens)
            openedInVideoMode = isVideo
            openedHighSpeed = highSpeed
            val streamSize = when {
                highSpeed -> if (settings.prefer4kStream) (lens.highSpeedVideoSize ?: lens.videoPreviewSize) else lens.video1080Size
                isVideo && settings.prefer4kStream -> lens.videoPreviewSize
                isVideo -> lens.video1080Size
                else -> lens.previewSize
            }
            st.setDefaultBufferSize(streamSize.width, streamSize.height)
            listener.onStreamSizeChanged(streamSize.width, streamSize.height)
            val prevSurf = Surface(st)
            previewSurface = prevSurf

            fun mkOut(surface: Surface) = OutputConfiguration(surface).apply {
                if (!logicalVideo && !highSpeed && lens.physicalId != null) setPhysicalCameraId(lens.physicalId)
            }

            val outs = mutableListOf(mkOut(prevSurf))

            if (highSpeed) {
                // Standard Android Camera2 Constrained High-Speed session (3840x2160 @ 120fps on IMX989).
                // Preview uses SurfaceTexture directly (zero buffer leak); when recording starts,
                // MediaCodec's InputSurface (with KEY_MAX_FPS_TO_ENCODER = 60.0f) is added as the 2nd surface
                // so Camera2 hardware-streams true 4K 60.0 FPS directly into MediaCodec!
                val hsRange = lens.highSpeedFpsRange ?: android.util.Range(120, 120)
                val hsOuts = mutableListOf(mkOut(prevSurf))
                val recSurf = directRecordSurface
                if (recSurf != null && recSurf.isValid) {
                    hsOuts += mkOut(recSurf)
                }
                val sessionConfig = SessionConfiguration(
                    SessionConfiguration.SESSION_HIGH_SPEED,
                    hsOuts,
                    { camHandler.post(it) },
                    object : CameraCaptureSession.StateCallback() {
                        override fun onConfigured(s: CameraCaptureSession) {
                            if (!active || seq != sessionSeq) {
                                s.close()
                                return
                            }
                            session = s
                            applyRepeatingPreview()
                            val cb = onNextSessionConfigured
                            onNextSessionConfigured = null
                            cb?.invoke()
                            listener.onLensActive(lens, settings)
                        }

                        override fun onConfigureFailed(s: CameraCaptureSession) {
                            val cb = onNextSessionConfigured
                            onNextSessionConfigured = null
                            cb?.invoke()
                            android.util.Log.w("X100P_CAM", "SESSION_HIGH_SPEED failed for ${lens.shortName} $streamSize $hsRange")
                            listener.onError("Không thể cấu hình luồng 4K 60fps cho ${lens.shortName}")
                        }
                    }
                )
                try {
                    val sp = dev.createCaptureRequest(CameraDevice.TEMPLATE_RECORD).apply {
                        set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, hsRange)
                        set(CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE, CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE_OFF)
                    }
                    sessionConfig.sessionParameters = sp.build()
                } catch (_: Exception) {}
                dev.createCaptureSession(sessionConfig)
                return
            }

            // In Video mode attach ONLY previewSurface (no 12MP JPEG/RAW ImageReader) so MTK HAL
            // unlocks full 4K 60fps sensor readout without bandwidth throttling!
            if (!isVideo) {
                val jReader = ImageReader.newInstance(lens.jpegSize.width, lens.jpegSize.height, ImageFormat.JPEG, 2)
                jReader.setOnImageAvailableListener({ r ->
                    val img = try { r.acquireLatestImage() } catch (_: Exception) { null } ?: return@setOnImageAvailableListener
                    val bytes = try {
                        val buf = img.planes[0].buffer
                        ByteArray(buf.remaining()).also { buf.get(it) }
                    } finally {
                        img.close()
                    }
                    val cap = pendingCapture
                    if (cap != null && !cap.done) {
                        cap.jpegBytes = bytes
                        tryFinalizeCapture(cap)
                    }
                }, camHandler)
                jpegReader = jReader
                outs += mkOut(jReader.surface)

                val useRaw = settings.rawEnabled && lens.supportsRaw && lens.rawSize != null
                if (useRaw) {
                    val rs = lens.rawSize!!
                    val rReader = ImageReader.newInstance(rs.width, rs.height, ImageFormat.RAW_SENSOR, 2)
                    rReader.setOnImageAvailableListener({ r ->
                        val img = try { r.acquireNextImage() } catch (_: Exception) { null } ?: return@setOnImageAvailableListener
                        val cap = pendingCapture
                        if (cap != null && !cap.done && cap.expectRaw && cap.rawImage == null) {
                            cap.rawImage = img
                            tryFinalizeCapture(cap)
                        } else {
                            img.close()
                        }
                    }, camHandler)
                    rawReader = rReader
                    outs += mkOut(rReader.surface)
                }
            }

            val sessionConfig = SessionConfiguration(
                SessionConfiguration.SESSION_REGULAR,
                outs,
                { camHandler.post(it) },
                object : CameraCaptureSession.StateCallback() {
                    override fun onConfigured(s: CameraCaptureSession) {
                        if (!active || seq != sessionSeq) {
                            s.close()
                            return
                        }
                        session = s
                        applyRepeatingPreview()
                        listener.onLensActive(lens, settings)
                    }

                    override fun onConfigureFailed(s: CameraCaptureSession) {
                        listener.onError("Không thể cấu hình luồng cho ${lens.shortName}")
                    }
                }
            )
            // Crucial on MediaTek/vivo HAL3: aeTargetFpsRange & videoStabilizationMode are session keys!
            // Passing them via sessionParameters instructs the ISP to configure true 60fps sensor readout.
            if (isVideo) {
                try {
                    val sp = dev.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW)
                    applyCommonControls(sp, lens, forStill = false)
                    sessionConfig.sessionParameters = sp.build()
                } catch (_: Exception) {}
            }
            dev.createCaptureSession(sessionConfig)
        } catch (e: Exception) {
            listener.onError("Lỗi cấu hình session: ${e.message}")
        }
    }

    private fun buildPreviewBuilder(dev: CameraDevice, lens: LensInfo): CaptureRequest.Builder? {
        val surf = previewSurface ?: return null
        if (!surf.isValid) return null
        val tpl = if (openedHighSpeed) CameraDevice.TEMPLATE_RECORD else CameraDevice.TEMPLATE_PREVIEW
        return dev.createCaptureRequest(tpl).apply {
            addTarget(surf)
            if (openedHighSpeed) {
                directRecordSurface?.takeIf { it.isValid }?.let { addTarget(it) }
            }
            applyCommonControls(this, lens, forStill = false)
            if (openedHighSpeed) {
                val hsRange = lens.highSpeedFpsRange ?: android.util.Range(120, 120)
                set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, hsRange)
                set(CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE, CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE_OFF)
            }
        }
    }

    private fun resolveVideoFpsRange(lens: LensInfo, desiredFps: Int): android.util.Range<Int>? {
        val ranges = if (useLogicalVideoPipeline(lens) && lens.logicalFpsRanges.isNotEmpty()) {
            lens.logicalFpsRanges
        } else {
            lens.supportedFpsRanges
        }
        if (ranges.isEmpty()) return null
        val clamped = if (desiredFps >= 60 && !lens.supports60Fps) 30 else desiredFps
        return ranges.firstOrNull { it.lower == clamped && it.upper == clamped }
            ?: ranges.firstOrNull { it.upper == clamped }
            ?: ranges.filter { it.upper <= clamped }.maxByOrNull { it.upper * 100 + it.lower }
            ?: ranges.firstOrNull { it.upper == 30 }
    }

    private fun applyRepeatingPreview() {
        val dev = cameraDevice ?: return
        val sess = session ?: return
        val lens = currentLens ?: return
        try {
            val b = buildPreviewBuilder(dev, lens) ?: return
            if (openedHighSpeed && sess is CameraConstrainedHighSpeedCaptureSession) {
                val burst = sess.createHighSpeedRequestList(b.build())
                sess.setRepeatingBurst(burst, previewCallback, camHandler)
            } else {
                sess.setRepeatingRequest(b.build(), previewCallback, camHandler)
            }
        } catch (e: Exception) {
            android.util.Log.w("X100P_CAM", "applyRepeatingPreview failed: ${e.message}")
        }
    }

    private fun applyCommonControls(b: CaptureRequest.Builder, lens: LensInfo, forStill: Boolean) {
        // 1. Zoom:
        // - In Rear Video mode, Logical Rear "0" seamlessly spans UW (0.6x) -> Main (1x) -> Tele (4.3x+)
        //   via CONTROL_ZOOM_RATIO without session rebuild (clamped >= 1.0x at 60fps since UW has no 4K60).
        // - In Photo mode, Main/Tele/Front use native ISP zoom; UW uses GL+JPEG software crop.
        if (openedHighSpeed) {
            // In HighSpeed 4K60 on Main IMX989, map 1x..4.3x+ seamlessly onto hardware ISP zoom (1x..15x)
            val base = lens.baseZoomFactor.coerceAtLeast(1.0f)
            val hsZoom = (base * settings.zoomRatio).coerceIn(1.0f, 15.0f)
            b.set(CaptureRequest.CONTROL_ZOOM_RATIO, hsZoom)
        } else if (useLogicalVideoPipeline(lens)) {
            val zRange = lens.logicalZoomRange
            val minZ = if (settings.videoFps >= 60) 1.0f else (zRange?.lower ?: 0.6f)
            val maxZ = (zRange?.upper ?: 20.0f).coerceAtMost(30.0f)
            val base = if (lens.baseZoomFactor < 0.8f) (zRange?.lower ?: 0.6f) else lens.baseZoomFactor
            val logicalZoom = (base * settings.zoomRatio).coerceIn(minZ, maxZ)
            b.set(CaptureRequest.CONTROL_ZOOM_RATIO, logicalZoom)
        } else if (!lens.useSoftwareZoom) {
            b.set(CaptureRequest.CONTROL_ZOOM_RATIO, settings.zoomRatio.coerceIn(1.0f, lens.maxZoom))
        } else {
            b.set(CaptureRequest.CONTROL_ZOOM_RATIO, 1.0f)
        }

        // 2. OIS + Video EIS / Preview Stabilization (V8)
        if (lens.supportsOis) {
            b.set(CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE, CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE_ON)
        }
        if (settings.videoMode) {
            val is60 = settings.videoFps >= 60 && lens.supports60Fps
            val stabMode = when {
                !settings.videoStabilization -> CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE_OFF
                is60 -> if (lens.supportsVideoEis) CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE_ON else CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE_OFF
                lens.supportsPreviewStab -> 2 // CONTROL_VIDEO_STABILIZATION_MODE_PREVIEW_STABILIZATION
                lens.supportsVideoEis -> CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE_ON
                else -> CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE_OFF
            }
            b.set(CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE, stabMode)
            resolveVideoFpsRange(lens, settings.videoFps)?.let { fpsRange ->
                b.set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, fpsRange)
            }
        } else if (lens.supportsVideoEis) {
            b.set(CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE, CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE_OFF)
        }

        // 3. Sharpness & Noise Reduction (natural vs standard)
        if (settings.naturalMode && lens.supportsNaturalPipeline) {
            b.set(CaptureRequest.EDGE_MODE, CaptureRequest.EDGE_MODE_OFF)
            b.set(CaptureRequest.NOISE_REDUCTION_MODE, CaptureRequest.NOISE_REDUCTION_MODE_MINIMAL)
        } else {
            b.set(CaptureRequest.EDGE_MODE, if (forStill) CaptureRequest.EDGE_MODE_HIGH_QUALITY else CaptureRequest.EDGE_MODE_FAST)
            b.set(CaptureRequest.NOISE_REDUCTION_MODE, if (forStill) CaptureRequest.NOISE_REDUCTION_MODE_HIGH_QUALITY else CaptureRequest.NOISE_REDUCTION_MODE_FAST)
        }

        // 4. White balance
        b.set(CaptureRequest.CONTROL_AWB_MODE, settings.awb.mode)

        // 5. Focus & Spot Regions (hold locked AF plane across both preview AND still capture!)
        val regions = if (tapFocusActive || isAfAeLocked) tapRegions else null
        if (regions != null) {
            b.set(CaptureRequest.CONTROL_AE_REGIONS, regions)
        }
        if (lens.supportsAf) {
            val mf = settings.manualFocusDiopter
            if (mf != null) {
                b.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_OFF)
                b.set(CaptureRequest.LENS_FOCUS_DISTANCE, mf.coerceIn(0f, lens.minFocusDistance))
            } else if ((tapFocusActive || isAfAeLocked) && regions != null) {
                b.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_AUTO)
                b.set(CaptureRequest.CONTROL_AF_REGIONS, regions)
            } else {
                b.set(
                    CaptureRequest.CONTROL_AF_MODE,
                    if (settings.videoMode) CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_VIDEO
                    else CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE
                )
            }
        } else {
            b.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_OFF)
        }

        // 6. Exposure & Flash (including Street/Stage motion-freezing shutter floor)
        val manualIso = settings.manualIso
        val manualShutter = settings.manualShutterNs
        val floorNs = settings.minShutterFloorNs
        val useMotionFreezeFloor = !settings.videoMode && forStill && manualIso == null && manualShutter == null &&
            floorNs != null && lastAutoExposureNs > floorNs && settings.flash != FlashOption.ON

        if (manualIso != null || manualShutter != null) {
            b.set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_OFF)
            val iso = (manualIso ?: lastAutoIso).coerceIn(lens.isoRange.lower, lens.isoRange.upper)
            val exp = (manualShutter ?: lastAutoExposureNs).coerceIn(lens.exposureTimeRange.lower, lens.exposureTimeRange.upper)
            b.set(CaptureRequest.SENSOR_SENSITIVITY, iso)
            b.set(CaptureRequest.SENSOR_EXPOSURE_TIME, exp)
            if (lens.supportsFlash && settings.flash == FlashOption.TORCH) {
                b.set(CaptureRequest.FLASH_MODE, CaptureRequest.FLASH_MODE_TORCH)
            } else {
                b.set(CaptureRequest.FLASH_MODE, CaptureRequest.FLASH_MODE_OFF)
            }
        } else if (useMotionFreezeFloor) {
            val fastExp = floorNs!!.coerceIn(lens.exposureTimeRange.lower, lens.exposureTimeRange.upper)
            val ratio = lastAutoExposureNs.toDouble() / fastExp.toDouble()
            // Note: lastAutoIso/lastAutoExposureNs already reflect preview AE exposure compensation
            val boostedIso = (lastAutoIso * ratio).roundToInt().coerceIn(lens.isoRange.lower, lens.isoRange.upper)
            b.set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_OFF)
            b.set(CaptureRequest.SENSOR_EXPOSURE_TIME, fastExp)
            b.set(CaptureRequest.SENSOR_SENSITIVITY, boostedIso)
            if (lens.supportsFlash && settings.flash == FlashOption.TORCH) {
                b.set(CaptureRequest.FLASH_MODE, CaptureRequest.FLASH_MODE_TORCH)
            } else {
                b.set(CaptureRequest.FLASH_MODE, CaptureRequest.FLASH_MODE_OFF)
            }
        } else {
            val aeMode = when {
                !lens.supportsFlash -> CaptureRequest.CONTROL_AE_MODE_ON
                settings.flash == FlashOption.AUTO -> CaptureRequest.CONTROL_AE_MODE_ON_AUTO_FLASH
                settings.flash == FlashOption.ON -> CaptureRequest.CONTROL_AE_MODE_ON_ALWAYS_FLASH
                else -> CaptureRequest.CONTROL_AE_MODE_ON
            }
            b.set(CaptureRequest.CONTROL_AE_MODE, aeMode)
            if (lens.supportsFlash && settings.flash == FlashOption.TORCH) {
                b.set(CaptureRequest.FLASH_MODE, CaptureRequest.FLASH_MODE_TORCH)
            } else if (aeMode == CaptureRequest.CONTROL_AE_MODE_ON) {
                b.set(CaptureRequest.FLASH_MODE, CaptureRequest.FLASH_MODE_OFF)
            }
            val ev = settings.evSteps.coerceIn(lens.aeCompRange.lower, lens.aeCompRange.upper)
            b.set(CaptureRequest.CONTROL_AE_EXPOSURE_COMPENSATION, ev)
            b.set(CaptureRequest.CONTROL_AE_LOCK, isAfAeLocked && aeHardwareLocked)
        }
    }

    private fun tryFinalizeCapture(cap: PendingCapture) {
        if (cap.done) return
        val jpg = cap.jpegBytes ?: return
        val res = cap.totalResult ?: return
        if (cap.expectRaw && cap.rawImage == null) return

        cap.done = true
        pendingCapture = null
        val rawImg = cap.rawImage

        ioExecutor.execute {
            try {
                val physRes: CaptureResult = if (cap.lens.physicalId != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    res.physicalCameraTotalResults[cap.lens.physicalId] ?: res
                } else res
                val actualIso = physRes.get(CaptureResult.SENSOR_SENSITIVITY) ?: lastAutoIso
                val actualExp = physRes.get(CaptureResult.SENSOR_EXPOSURE_TIME) ?: lastAutoExposureNs
                val eqMm = (cap.lens.focal35mm * cap.zoomRatio).roundToInt()
                val wmMeta = CaptureWatermarkMeta(
                    focal35mm = eqMm,
                    aperture = cap.lens.aperture,
                    exposureNs = actualExp,
                    iso = actualIso,
                    styleTag = cap.styleTag
                )

                val (jpgUri, thumb) = MediaSaver.saveJpeg(
                    ctx = ctx,
                    bytes = jpg,
                    baseName = cap.baseName,
                    softwareCropZoom = cap.softwareCropZoom,
                    targetLongOverShort = cap.targetLongOverShort,
                    forceWidescreen = cap.forceWidescreen,
                    lut = cap.lut,
                    lutIntensity = cap.lutIntensity,
                    film = cap.film,
                    watermarkStyle = cap.watermarkStyle,
                    watermarkMeta = wmMeta,
                    jpegQuality = cap.jpegQuality
                )
                var dngUri: android.net.Uri? = null
                if (rawImg != null) {
                    try {
                        dngUri = MediaSaver.saveDng(ctx, cap.lens.characteristics, physRes, rawImg, cap.orientationDeg, cap.baseName)
                    } finally {
                        try { rawImg.close() } catch (_: Exception) {}
                    }
                }
                val burstPrefix = if (cap.burstIndex > 0) "Burst #${cap.burstIndex} • " else ""
                val styleNote = cap.styleTag?.takeIf { it.isNotBlank() }?.let { " ($it)" } ?: ""
                val tag = if (dngUri != null) "${burstPrefix}Đã lưu JPEG$styleNote + RAW" else "${burstPrefix}Đã lưu ảnh$styleNote"
                listener.onPhotoSaved(SavedPhoto(jpgUri, dngUri, thumb, tag))
            } catch (e: Exception) {
                try { rawImg?.close() } catch (_: Exception) {}
                listener.onError("Lỗi lưu ảnh: ${e.message}")
            }
        }
    }

    private val previewCallback = object : CameraCaptureSession.CaptureCallback() {
        override fun onCaptureCompleted(s: CameraCaptureSession, r: CaptureRequest, result: TotalCaptureResult) {
            val iso = result.get(CaptureResult.SENSOR_SENSITIVITY) ?: lastAutoIso
            val exp = result.get(CaptureResult.SENSOR_EXPOSURE_TIME) ?: lastAutoExposureNs
            if (settings.manualIso == null && settings.manualShutterNs == null) {
                lastAutoIso = iso
                lastAutoExposureNs = exp
            }
            val afState = result.get(CaptureResult.CONTROL_AF_STATE) ?: CaptureResult.CONTROL_AF_STATE_INACTIVE
            if (!focusResultReported && (tapFocusActive || isAfAeLocked) &&
                (afState == CaptureResult.CONTROL_AF_STATE_FOCUSED_LOCKED ||
                    afState == CaptureResult.CONTROL_AF_STATE_NOT_FOCUSED_LOCKED)
            ) {
                focusResultReported = true
                listener.onFocusResult(afState == CaptureResult.CONTROL_AF_STATE_FOCUSED_LOCKED)
            }

            val now = SystemClock.elapsedRealtime()
            if (now - lastTelemetryMs >= 160L) {
                lastTelemetryMs = now
                val lens = currentLens
                val reportedZoom = if (lens == null || lens.useSoftwareZoom || useLogicalVideoPipeline(lens)) {
                    settings.zoomRatio
                } else {
                    result.get(CaptureResult.CONTROL_ZOOM_RATIO) ?: settings.zoomRatio
                }
                listener.onTelemetry(
                    Telemetry(
                        iso = iso,
                        exposureNs = exp,
                        focusDistance = result.get(CaptureResult.LENS_FOCUS_DISTANCE) ?: 0f,
                        afState = afState,
                        zoomRatio = reportedZoom,
                        focalMm = result.get(CaptureResult.LENS_FOCAL_LENGTH) ?: (lens?.focalMm ?: 0f)
                    )
                )
            }
        }
    }

    private fun clampSettings(s: CameraSettings, lens: LensInfo): CameraSettings = s.copy(
        zoomRatio = s.zoomRatio.coerceIn(1.0f, lens.maxZoom),
        rawEnabled = s.rawEnabled && lens.supportsRaw,
        flash = if (lens.supportsFlash) s.flash else FlashOption.OFF,
        evSteps = s.evSteps.coerceIn(lens.aeCompRange.lower, lens.aeCompRange.upper),
        manualIso = s.manualIso?.coerceIn(lens.isoRange.lower, lens.isoRange.upper),
        manualShutterNs = s.manualShutterNs?.coerceIn(lens.exposureTimeRange.lower, lens.exposureTimeRange.upper),
        manualFocusDiopter = if (lens.supportsAf) s.manualFocusDiopter?.coerceIn(0f, lens.minFocusDistance) else null
    )

    private fun computeJpegOrientation(lens: LensInfo, deviceRotDeg: Int): Int {
        return if (lens.isFront) {
            (lens.sensorOrientation - deviceRotDeg + 360) % 360
        } else {
            (lens.sensorOrientation + deviceRotDeg + 360) % 360
        }
    }

    private fun computeMeteringRect(lens: LensInfo, nx: Float, ny: Float, zoom: Float): Rect {
        val active = lens.activeArray
        // Portrait screen (nx, ny) -> landscape sensor (sx, sy) for sensorOrientation=90
        val sx: Float
        val sy: Float
        when (lens.sensorOrientation) {
            90 -> { sx = ny; sy = 1f - nx }
            270 -> { sx = 1f - ny; sy = nx }
            180 -> { sx = 1f - nx; sy = 1f - ny }
            else -> { sx = nx; sy = ny }
        }
        val z = zoom.coerceAtLeast(1f)
        val visW = active.width() / z
        val visH = active.height() / z
        val cx = (active.centerX() + (sx - 0.5f) * visW).roundToInt()
        val cy = (active.centerY() + (sy - 0.5f) * visH).roundToInt()
        val halfW = (visW * 0.12f).roundToInt().coerceAtLeast(60)
        val halfH = (visH * 0.12f).roundToInt().coerceAtLeast(60)
        return Rect(
            (cx - halfW).coerceIn(active.left, active.right - 2),
            (cy - halfH).coerceIn(active.top, active.bottom - 2),
            (cx + halfW).coerceIn(active.left + 2, active.right),
            (cy + halfH).coerceIn(active.top + 2, active.bottom)
        )
    }

    private fun cancelResetFocus() {
        resetFocusRunnable?.let { camHandler.removeCallbacks(it) }
        resetFocusRunnable = null
        lockAeRunnable?.let { camHandler.removeCallbacks(it) }
        lockAeRunnable = null
    }

    private fun closeSessionAndReaders() {
        pendingCapture?.let { cap ->
            cap.done = true
            try { cap.rawImage?.close() } catch (_: Exception) {}
        }
        pendingCapture = null
        try { session?.stopRepeating() } catch (_: Exception) {}
        try { session?.close() } catch (_: Exception) {}
        session = null
        try { jpegReader?.close() } catch (_: Exception) {}
        jpegReader = null
        try { rawReader?.close() } catch (_: Exception) {}
        rawReader = null
        try { previewSurface?.release() } catch (_: Exception) {}
        previewSurface = null
    }

    private fun closeDevice() {
        try { cameraDevice?.close() } catch (_: Exception) {}
        cameraDevice = null
        openedLogicalId = null
        openedInVideoMode = false
        openedHighSpeed = false
    }
}
