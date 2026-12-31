package com.x100p.camera

import android.graphics.Color
import android.graphics.RectF
import android.graphics.SurfaceTexture
import android.opengl.GLES11Ext
import android.opengl.GLES30
import android.opengl.GLSurfaceView
import android.opengl.Matrix
import android.os.SystemClock
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.util.concurrent.atomic.AtomicBoolean
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.roundToInt

/**
 * OpenGL ES 3.0 live camera preview renderer (v2.0) with:
 *  - Real-time 3D LUT (GL_TEXTURE_3D) color grading
 *  - Real-time Analog Film pipeline: Black Pro-Mist (highlight bloom), 35mm Film Grain, Optical Vignette,
 *    Warmth shift, S-curve Micro-Contrast, and Panchromatic Monochrome
 *  - Pro Assist Overlays: GPU Focus Peaking, Animated Zebra Highlight Warning, 2.8x Optical Focus Loupe
 *  - Multi-patch Framebuffer Live Histogram sampler (Luma + RGB, zero extra Camera2 streams)
 *  - Full-bleed Frosted Glass "View Outside the Frame" + Ambient Frosted Glass border
 */
class CameraGLRenderer(
    private val glView: GLSurfaceView,
    private val onSurfaceTextureReady: (SurfaceTexture) -> Unit,
    private val onSurfaceTextureDestroyed: () -> Unit
) : GLSurfaceView.Renderer {

    private var program = 0
    private var videoProgram = 0
    private var oesTexId = 0
    private var lutTexId = 0

    // Video clean-pass uniforms
    private var vuStMatrixLoc = -1
    private var vuTexLoc = -1
    private var vuCropZoomLoc = -1
    private var vuRotModeLoc = -1
    private var vuScaleToSensorLoc = -1
    private var vuAnamorphicLoc = -1
    private var vuBakeGradeLoc = -1
    private var vuLutTexLoc = -1
    private var vuLutSizeLoc = -1
    private var vuLutIntensityLoc = -1
    private var vuDomainMinLoc = -1
    private var vuDomainMaxLoc = -1
    private var vuMistLoc = -1
    private var vuGrainLoc = -1
    private var vuVignetteLoc = -1
    private var vuContrastLoc = -1
    private var vuWarmthLoc = -1
    private var vuMonochromeLoc = -1
    private var vuPhaseLoc = -1
    private var vuVideoSizeLoc = -1

    private var uStMatrixLoc = -1
    private var uTexLoc = -1
    private var uCropZoomLoc = -1
    private var uRotModeLoc = -1
    private var uViewportSizeLoc = -1
    private var uFrameMinLoc = -1
    private var uFrameMaxLoc = -1
    private var uFrameCenterLoc = -1
    private var uSensorSpanLoc = -1
    private var uCoverScaleLoc = -1
    private var uGlassOpacityLoc = -1
    private var uGlassTintLoc = -1

    private var uLutTexLoc = -1
    private var uLutSizeLoc = -1
    private var uLutIntensityLoc = -1
    private var uDomainMinLoc = -1
    private var uDomainMaxLoc = -1

    // v2.0 Film & Pro Assist uniforms
    private var uMistLoc = -1
    private var uGrainLoc = -1
    private var uVignetteLoc = -1
    private var uContrastLoc = -1
    private var uWarmthLoc = -1
    private var uMonochromeLoc = -1
    private var uFocusPeakingLoc = -1
    private var uZebraLoc = -1
    private var uLoupeActiveLoc = -1
    private var uAccentColorLoc = -1
    private var uPhaseLoc = -1
    private var uAnamorphicLoc = -1
    private var uFalseColorLoc = -1

    @Volatile
    var displayRotationMode: Int = 0
        set(value) {
            field = value and 3
            recomputeGeometry()
            glView.requestRender()
        }

    private val frameLock = Any()
    private var captureRectPx = RectF(0f, 0f, 1f, 1f)
    private var captureScreenW = 1f
    private var captureScreenH = 1f

    @Volatile private var frameMinX = 0f
    @Volatile private var frameMinY = 0f
    @Volatile private var frameMaxX = 1f
    @Volatile private var frameMaxY = 1f
    @Volatile private var frameCenterX = 0.5f
    @Volatile private var frameCenterY = 0.5f
    @Volatile private var sensorSpanX = 1f
    @Volatile private var sensorSpanY = 1f
    @Volatile private var coverScaleX = 1f
    @Volatile private var coverScaleY = 1f

    @Volatile var sensorFullPxW: Float = 1f
        private set
    @Volatile var sensorFullPxH: Float = 1f
        private set

    private var lastViewportW = 0
    private var lastViewportH = 0

    @Volatile
    var previewCropZoom: Float = 1.0f
        set(value) {
            field = value.coerceAtLeast(1.0f)
            glView.requestRender()
        }

    @Volatile
    var glassOpacity: Float = 0.38f
        set(value) {
            field = value.coerceIn(0f, 1f)
            glView.requestRender()
        }

    @Volatile private var glassTintR = 0.02f
    @Volatile private var glassTintG = 0.024f
    @Volatile private var glassTintB = 0.032f

    @Volatile private var accentR = 0.90f
    @Volatile private var accentG = 0.66f
    @Volatile private var accentB = 0.23f

    // v2.0 Film Style & Pro Assist states
    @Volatile private var filmParams = FilmStyleParams()

    @Volatile
    var focusPeakingEnabled: Boolean = false
        set(value) {
            field = value
            glView.requestRender()
        }

    @Volatile
    var zebraEnabled: Boolean = false
        set(value) {
            field = value
            glView.requestRender()
        }

    @Volatile
    var focusLoupeActive: Boolean = false
        set(value) {
            field = value
            glView.requestRender()
        }

    @Volatile
    var histogramEnabled: Boolean = false
        set(value) {
            field = value
            glView.requestRender()
        }

    // v2.5 Cinema Video controls (V1, V3, V8, V9)
    @Volatile
    var falseColorEnabled: Boolean = false
        set(value) {
            field = value
            glView.requestRender()
        }

    @Volatile
    var anamorphicFactor: Float = 1.0f
        set(value) {
            field = value.coerceIn(1.0f, 2.0f)
            glView.requestRender()
        }

    @Volatile
    var activeVideoRecorder: VideoRecorderEngine? = null

    @Volatile
    private var sensorStreamLongOverShort: Float = 4f / 3f

    fun setSensorStreamSize(width: Int, height: Int) {
        if (width > 0 && height > 0) {
            sensorStreamLongOverShort = maxOf(width, height).toFloat() / minOf(width, height).toFloat()
            recomputeGeometry()
            glView.requestRender()
        }
    }

    var onHistogramData: ((lumaBins: FloatArray, rBins: FloatArray, gBins: FloatArray, bBins: FloatArray) -> Unit)? = null
    private var lastHistSampleMs = 0L
    private val histPatchW = 28
    private val histPatchH = 20
    private val histReadBuf: ByteBuffer = ByteBuffer.allocateDirect(histPatchW * histPatchH * 4).order(ByteOrder.nativeOrder())

    fun setFilmParams(params: FilmStyleParams) {
        filmParams = params
        glView.requestRender()
    }

    fun setAccentColor(color: Int) {
        accentR = Color.red(color) / 255f
        accentG = Color.green(color) / 255f
        accentB = Color.blue(color) / 255f
        glView.requestRender()
    }

    fun setGlassTintColor(color: Int) {
        glassTintR = Color.red(color) / 255f
        glassTintG = Color.green(color) / 255f
        glassTintB = Color.blue(color) / 255f
        glView.requestRender()
    }

    fun setCaptureFrame(rect: RectF, screenW: Int, screenH: Int) {
        if (screenW <= 0 || screenH <= 0) return
        synchronized(frameLock) {
            captureRectPx.set(rect)
            captureScreenW = screenW.toFloat()
            captureScreenH = screenH.toFloat()
        }
        recomputeGeometry()
        glView.requestRender()
    }

    @Volatile
    private var activeLut: CubeLut? = null

    @Volatile
    private var lutIntensity: Float = 1.0f

    private val lutDirty = AtomicBoolean(false)
    private var uploadedLutSize = 0
    private val uploadedDomainMin = floatArrayOf(0f, 0f, 0f)
    private val uploadedDomainMax = floatArrayOf(1f, 1f, 1f)

    @Volatile
    var surfaceTexture: SurfaceTexture? = null
        private set

    private val frameAvailable = AtomicBoolean(false)
    private val stMatrix = FloatArray(16).also { Matrix.setIdentityM(it, 0) }
    private var frameCounter = 0

    private val quadBuffer: FloatBuffer = ByteBuffer.allocateDirect(4 * 4 * 4)
        .order(ByteOrder.nativeOrder())
        .asFloatBuffer()
        .apply {
            put(floatArrayOf(
                -1f, -1f, 0f, 0f,
                 1f, -1f, 1f, 0f,
                -1f,  1f, 0f, 1f,
                 1f,  1f, 1f, 1f
            ))
            position(0)
        }

    fun setLut(lut: CubeLut?, intensity: Float) {
        activeLut = lut
        lutIntensity = intensity.coerceIn(0f, 1f)
        lutDirty.set(true)
        glView.requestRender()
    }

    fun setLutIntensity(intensity: Float) {
        lutIntensity = intensity.coerceIn(0f, 1f)
        glView.requestRender()
    }

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        surfaceTexture?.let {
            it.setOnFrameAvailableListener(null)
            try { it.release() } catch (_: Exception) {}
        }
        surfaceTexture = null

        GLES30.glClearColor(0f, 0f, 0f, 1f)
        program = buildProgram(VERTEX_SHADER, FRAGMENT_SHADER)
        uStMatrixLoc = GLES30.glGetUniformLocation(program, "uStMatrix")
        uTexLoc = GLES30.glGetUniformLocation(program, "uCameraTex")
        uCropZoomLoc = GLES30.glGetUniformLocation(program, "uCropZoom")
        uRotModeLoc = GLES30.glGetUniformLocation(program, "uRotMode")
        uViewportSizeLoc = GLES30.glGetUniformLocation(program, "uViewportSize")
        uFrameMinLoc = GLES30.glGetUniformLocation(program, "uFrameMin")
        uFrameMaxLoc = GLES30.glGetUniformLocation(program, "uFrameMax")
        uFrameCenterLoc = GLES30.glGetUniformLocation(program, "uFrameCenter")
        uSensorSpanLoc = GLES30.glGetUniformLocation(program, "uSensorSpan")
        uCoverScaleLoc = GLES30.glGetUniformLocation(program, "uCoverScale")
        uGlassOpacityLoc = GLES30.glGetUniformLocation(program, "uGlassOpacity")
        uGlassTintLoc = GLES30.glGetUniformLocation(program, "uGlassTint")

        uLutTexLoc = GLES30.glGetUniformLocation(program, "uLutTex")
        uLutSizeLoc = GLES30.glGetUniformLocation(program, "uLutSize")
        uLutIntensityLoc = GLES30.glGetUniformLocation(program, "uLutIntensity")
        uDomainMinLoc = GLES30.glGetUniformLocation(program, "uDomainMin")
        uDomainMaxLoc = GLES30.glGetUniformLocation(program, "uDomainMax")

        uMistLoc = GLES30.glGetUniformLocation(program, "uMist")
        uGrainLoc = GLES30.glGetUniformLocation(program, "uGrain")
        uVignetteLoc = GLES30.glGetUniformLocation(program, "uVignette")
        uContrastLoc = GLES30.glGetUniformLocation(program, "uContrast")
        uWarmthLoc = GLES30.glGetUniformLocation(program, "uWarmth")
        uMonochromeLoc = GLES30.glGetUniformLocation(program, "uMonochrome")
        uFocusPeakingLoc = GLES30.glGetUniformLocation(program, "uFocusPeaking")
        uZebraLoc = GLES30.glGetUniformLocation(program, "uZebra")
        uLoupeActiveLoc = GLES30.glGetUniformLocation(program, "uLoupeActive")
        uAccentColorLoc = GLES30.glGetUniformLocation(program, "uAccentColor")
        uPhaseLoc = GLES30.glGetUniformLocation(program, "uPhase")
        uAnamorphicLoc = GLES30.glGetUniformLocation(program, "uAnamorphic")
        uFalseColorLoc = GLES30.glGetUniformLocation(program, "uFalseColor")

        videoProgram = buildProgram(VERTEX_SHADER, VIDEO_FRAGMENT_SHADER)
        vuStMatrixLoc = GLES30.glGetUniformLocation(videoProgram, "uStMatrix")
        vuTexLoc = GLES30.glGetUniformLocation(videoProgram, "uCameraTex")
        vuCropZoomLoc = GLES30.glGetUniformLocation(videoProgram, "uCropZoom")
        vuRotModeLoc = GLES30.glGetUniformLocation(videoProgram, "uRotMode")
        vuScaleToSensorLoc = GLES30.glGetUniformLocation(videoProgram, "uScaleToSensor")
        vuAnamorphicLoc = GLES30.glGetUniformLocation(videoProgram, "uAnamorphic")
        vuBakeGradeLoc = GLES30.glGetUniformLocation(videoProgram, "uBakeGrade")
        vuLutTexLoc = GLES30.glGetUniformLocation(videoProgram, "uLutTex")
        vuLutSizeLoc = GLES30.glGetUniformLocation(videoProgram, "uLutSize")
        vuLutIntensityLoc = GLES30.glGetUniformLocation(videoProgram, "uLutIntensity")
        vuDomainMinLoc = GLES30.glGetUniformLocation(videoProgram, "uDomainMin")
        vuDomainMaxLoc = GLES30.glGetUniformLocation(videoProgram, "uDomainMax")
        vuMistLoc = GLES30.glGetUniformLocation(videoProgram, "uMist")
        vuGrainLoc = GLES30.glGetUniformLocation(videoProgram, "uGrain")
        vuVignetteLoc = GLES30.glGetUniformLocation(videoProgram, "uVignette")
        vuContrastLoc = GLES30.glGetUniformLocation(videoProgram, "uContrast")
        vuWarmthLoc = GLES30.glGetUniformLocation(videoProgram, "uWarmth")
        vuMonochromeLoc = GLES30.glGetUniformLocation(videoProgram, "uMonochrome")
        vuPhaseLoc = GLES30.glGetUniformLocation(videoProgram, "uPhase")
        vuVideoSizeLoc = GLES30.glGetUniformLocation(videoProgram, "uVideoSize")

        val ids = IntArray(2)
        GLES30.glGenTextures(2, ids, 0)
        oesTexId = ids[0]
        lutTexId = ids[1]

        GLES30.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, oesTexId)
        GLES30.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)

        GLES30.glBindTexture(GLES30.GL_TEXTURE_3D, lutTexId)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_3D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_3D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_3D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_3D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_3D, GLES30.GL_TEXTURE_WRAP_R, GLES30.GL_CLAMP_TO_EDGE)
        uploadedLutSize = 0
        uploadLutIfNeeded(force = true)

        val st = SurfaceTexture(oesTexId)
        st.setOnFrameAvailableListener {
            frameAvailable.set(true)
            glView.requestRender()
        }
        surfaceTexture = st
        onSurfaceTextureReady(st)
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        GLES30.glViewport(0, 0, width, height)
        lastViewportW = width
        lastViewportH = height
        recomputeGeometry()
    }

    private fun recomputeGeometry() {
        val w: Float
        val h: Float
        val rect: RectF
        synchronized(frameLock) {
            w = if (lastViewportW > 0) lastViewportW.toFloat() else captureScreenW
            h = if (lastViewportH > 0) lastViewportH.toFloat() else captureScreenH
            rect = RectF(captureRectPx)
        }
        if (w <= 1f || h <= 1f) return

        val isLand = (displayRotationMode == 1 || displayRotationMode == 3)
        val longShort = sensorStreamLongOverShort.coerceIn(1.2f, 2.5f)
        val bufAspect = if (isLand) longShort else (1f / longShort)

        val screenAspect = w / h
        if (screenAspect < bufAspect - 0.005f) {
            coverScaleX = screenAspect / bufAspect
            coverScaleY = 1.0f
        } else if (screenAspect > bufAspect + 0.005f) {
            coverScaleX = 1.0f
            coverScaleY = bufAspect / screenAspect
        } else {
            coverScaleX = 1.0f
            coverScaleY = 1.0f
        }

        val fx0 = (rect.left / w).coerceIn(0f, 1f)
        val fx1 = (rect.right / w).coerceIn(0f, 1f)
        val fy0 = (1f - rect.bottom / h).coerceIn(0f, 1f)
        val fy1 = (1f - rect.top / h).coerceIn(0f, 1f)

        val fwPx = rect.width().coerceAtLeast(1f)
        val fhPx = rect.height().coerceAtLeast(1f)
        val frameAspect = fwPx / fhPx

        val sFullW: Float
        val sFullH: Float
        if (frameAspect < bufAspect - 0.005f) {
            sFullH = fhPx
            sFullW = fhPx * bufAspect
        } else {
            sFullW = fwPx
            sFullH = fwPx / bufAspect
        }

        frameMinX = fx0
        frameMinY = fy0
        frameMaxX = fx1
        frameMaxY = fy1
        frameCenterX = 0.5f * (fx0 + fx1)
        frameCenterY = 0.5f * (fy0 + fy1)
        sensorFullPxW = sFullW
        sensorFullPxH = sFullH
        sensorSpanX = (sFullW / w).coerceAtLeast(0.01f)
        sensorSpanY = (sFullH / h).coerceAtLeast(0.01f)
    }

    override fun onDrawFrame(gl: GL10?) {
        val st = surfaceTexture ?: return
        val hasNewCameraFrame = frameAvailable.compareAndSet(true, false)
        if (hasNewCameraFrame) {
            try {
                st.updateTexImage()
                st.getTransformMatrix(stMatrix)
            } catch (_: Exception) {
                return
            }
        }
        uploadLutIfNeeded(force = false)

        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT)
        GLES30.glUseProgram(program)

        val vw = lastViewportW.coerceAtLeast(1).toFloat()
        val vh = lastViewportH.coerceAtLeast(1).toFloat()
        val fp = filmParams
        frameCounter = (frameCounter + 1) and 0x7FFF

        GLES30.glUniformMatrix4fv(uStMatrixLoc, 1, false, stMatrix, 0)
        GLES30.glUniform1f(uCropZoomLoc, previewCropZoom)
        GLES30.glUniform1i(uRotModeLoc, displayRotationMode)
        GLES30.glUniform2f(uViewportSizeLoc, vw, vh)
        GLES30.glUniform2f(uFrameMinLoc, frameMinX, frameMinY)
        GLES30.glUniform2f(uFrameMaxLoc, frameMaxX, frameMaxY)
        GLES30.glUniform2f(uFrameCenterLoc, frameCenterX, frameCenterY)
        GLES30.glUniform2f(uSensorSpanLoc, sensorSpanX, sensorSpanY)
        GLES30.glUniform2f(uCoverScaleLoc, coverScaleX, coverScaleY)
        GLES30.glUniform1f(uGlassOpacityLoc, glassOpacity)
        GLES30.glUniform3f(uGlassTintLoc, glassTintR, glassTintG, glassTintB)

        GLES30.glUniform1f(uMistLoc, fp.mist)
        GLES30.glUniform1f(uGrainLoc, fp.grain)
        GLES30.glUniform1f(uVignetteLoc, fp.vignette)
        GLES30.glUniform1f(uContrastLoc, fp.contrast)
        GLES30.glUniform1f(uWarmthLoc, fp.warmth)
        GLES30.glUniform1i(uMonochromeLoc, if (fp.monochrome) 1 else 0)
        GLES30.glUniform1i(uFocusPeakingLoc, if (focusPeakingEnabled) 1 else 0)
        GLES30.glUniform1i(uZebraLoc, if (zebraEnabled) 1 else 0)
        GLES30.glUniform1i(uLoupeActiveLoc, if (focusLoupeActive) 1 else 0)
        GLES30.glUniform3f(uAccentColorLoc, accentR, accentG, accentB)
        val phaseVal = (frameCounter % 240) / 60f
        GLES30.glUniform1f(uPhaseLoc, phaseVal)
        val isLand = (displayRotationMode == 1 || displayRotationMode == 3)
        val longShort = sensorStreamLongOverShort.coerceIn(1.2f, 2.5f)
        val curBufAspect = if (isLand) longShort else (1f / longShort)
        GLES30.glUniform1f(uAnamorphicLoc, anamorphicFactor)
        GLES30.glUniform1i(uFalseColorLoc, if (falseColorEnabled) 1 else 0)

        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, oesTexId)
        GLES30.glUniform1i(uTexLoc, 0)

        GLES30.glActiveTexture(GLES30.GL_TEXTURE1)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_3D, lutTexId)
        GLES30.glUniform1i(uLutTexLoc, 1)

        val effectiveIntensity = if (activeLut != null && uploadedLutSize >= 2) lutIntensity else 0f
        GLES30.glUniform1f(uLutSizeLoc, uploadedLutSize.toFloat())
        GLES30.glUniform1f(uLutIntensityLoc, effectiveIntensity)
        GLES30.glUniform3fv(uDomainMinLoc, 1, uploadedDomainMin, 0)
        GLES30.glUniform3fv(uDomainMaxLoc, 1, uploadedDomainMax, 0)

        quadBuffer.position(0)
        GLES30.glEnableVertexAttribArray(0)
        GLES30.glVertexAttribPointer(0, 2, GLES30.GL_FLOAT, false, 16, quadBuffer)

        quadBuffer.position(2)
        GLES30.glEnableVertexAttribArray(1)
        GLES30.glVertexAttribPointer(1, 2, GLES30.GL_FLOAT, false, 16, quadBuffer)

        GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)

        GLES30.glDisableVertexAttribArray(0)
        GLES30.glDisableVertexAttribArray(1)

        val rec = activeVideoRecorder
        if (histogramEnabled && onHistogramData != null && rec?.isRecording != true) {
            val now = SystemClock.elapsedRealtime()
            if (now - lastHistSampleMs >= 210L) {
                lastHistSampleMs = now
                sampleLiveHistogram()
            }
        }

        // Second clean pass directly into MediaCodec EGLSurface ONLY on new camera frames (V1/V3/V8)
        if (hasNewCameraFrame && rec != null && rec.isRecording) {
            rec.encodeFrameOnGlThread { vidW, vidH ->
                drawCleanVideoFrame(
                    vidW = vidW,
                    vidH = vidH,
                    bakeGrade = rec.spec.bakeLutAndFilm,
                    fp = fp,
                    effectiveLutIntensity = effectiveIntensity,
                    curBufAspect = curBufAspect,
                    phaseVal = phaseVal
                )
            }
            GLES30.glViewport(0, 0, lastViewportW.coerceAtLeast(1), lastViewportH.coerceAtLeast(1))
        }
    }

    private fun drawCleanVideoFrame(
        vidW: Int,
        vidH: Int,
        bakeGrade: Boolean,
        fp: FilmStyleParams,
        effectiveLutIntensity: Float,
        curBufAspect: Float,
        phaseVal: Float
    ) {
        GLES30.glViewport(0, 0, vidW, vidH)
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT)
        GLES30.glUseProgram(videoProgram)

        val vidAspect = vidW.toFloat() / vidH.coerceAtLeast(1).toFloat()
        // Center-crop scale from normalized video UV [-0.5..0.5] into sensor buffer UV [-0.5..0.5]
        val scaleX: Float
        val scaleY: Float
        if (vidAspect < curBufAspect - 0.004f) {
            scaleX = vidAspect / curBufAspect
            scaleY = 1.0f
        } else if (vidAspect > curBufAspect + 0.004f) {
            scaleX = 1.0f
            scaleY = curBufAspect / vidAspect
        } else {
            scaleX = 1.0f
            scaleY = 1.0f
        }

        GLES30.glUniformMatrix4fv(vuStMatrixLoc, 1, false, stMatrix, 0)
        GLES30.glUniform1f(vuCropZoomLoc, previewCropZoom)
        GLES30.glUniform1i(vuRotModeLoc, displayRotationMode)
        GLES30.glUniform2f(vuScaleToSensorLoc, scaleX, scaleY)
        GLES30.glUniform1f(vuAnamorphicLoc, anamorphicFactor)
        GLES30.glUniform1i(vuBakeGradeLoc, if (bakeGrade) 1 else 0)
        GLES30.glUniform2f(vuVideoSizeLoc, vidW.toFloat(), vidH.toFloat())

        GLES30.glUniform1f(vuMistLoc, fp.mist)
        GLES30.glUniform1f(vuGrainLoc, fp.grain)
        GLES30.glUniform1f(vuVignetteLoc, fp.vignette)
        GLES30.glUniform1f(vuContrastLoc, fp.contrast)
        GLES30.glUniform1f(vuWarmthLoc, fp.warmth)
        GLES30.glUniform1i(vuMonochromeLoc, if (fp.monochrome) 1 else 0)
        GLES30.glUniform1f(vuPhaseLoc, phaseVal)

        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, oesTexId)
        GLES30.glUniform1i(vuTexLoc, 0)

        GLES30.glActiveTexture(GLES30.GL_TEXTURE1)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_3D, lutTexId)
        GLES30.glUniform1i(vuLutTexLoc, 1)
        GLES30.glUniform1f(vuLutSizeLoc, uploadedLutSize.toFloat())
        GLES30.glUniform1f(vuLutIntensityLoc, effectiveLutIntensity)
        GLES30.glUniform3fv(vuDomainMinLoc, 1, uploadedDomainMin, 0)
        GLES30.glUniform3fv(vuDomainMaxLoc, 1, uploadedDomainMax, 0)

        quadBuffer.position(0)
        GLES30.glEnableVertexAttribArray(0)
        GLES30.glVertexAttribPointer(0, 2, GLES30.GL_FLOAT, false, 16, quadBuffer)
        quadBuffer.position(2)
        GLES30.glEnableVertexAttribArray(1)
        GLES30.glVertexAttribPointer(1, 2, GLES30.GL_FLOAT, false, 16, quadBuffer)
        GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)
        GLES30.glDisableVertexAttribArray(0)
        GLES30.glDisableVertexAttribArray(1)
    }

    /**
     * Ultra-lightweight 5-patch framebuffer histogram sampler (~11 KB read total, < 0.2ms on GPU).
     * Samples top-left, top-right, center, bottom-left, and bottom-right patches inside the active capture frame.
     */
    private fun sampleLiveHistogram() {
        val cb = onHistogramData ?: return
        val vw = lastViewportW
        val vh = lastViewportH
        if (vw < 100 || vh < 100) return

        val x0 = (frameMinX * vw).roundToInt()
        val x1 = (frameMaxX * vw).roundToInt()
        val y0 = (frameMinY * vh).roundToInt()
        val y1 = (frameMaxY * vh).roundToInt()
        val fw = (x1 - x0).coerceAtLeast(histPatchW + 4)
        val fh = (y1 - y0).coerceAtLeast(histPatchH + 4)

        val bins = 32
        val lCounts = IntArray(bins)
        val rCounts = IntArray(bins)
        val gCounts = IntArray(bins)
        val bCounts = IntArray(bins)

        val coords = arrayOf(
            0.22f to 0.25f,
            0.78f to 0.25f,
            0.50f to 0.50f,
            0.22f to 0.75f,
            0.78f to 0.75f
        )

        var totalSamples = 0
        for (( u, v ) in coords) {
            val px = (x0 + (fw * u).roundToInt() - histPatchW / 2).coerceIn(0, vw - histPatchW)
            val py = (y0 + (fh * v).roundToInt() - histPatchH / 2).coerceIn(0, vh - histPatchH)
            histReadBuf.position(0)
            GLES30.glReadPixels(px, py, histPatchW, histPatchH, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, histReadBuf)
            histReadBuf.position(0)
            val count = histPatchW * histPatchH
            var i = 0
            while (i < count) {
                val r = histReadBuf.get().toInt() and 0xFF
                val g = histReadBuf.get().toInt() and 0xFF
                val b = histReadBuf.get().toInt() and 0xFF
                histReadBuf.get() // alpha
                val lum = (77 * r + 150 * g + 29 * b) ushr 8
                lCounts[(lum * bins) ushr 8]++
                rCounts[(r * bins) ushr 8]++
                gCounts[(g * bins) ushr 8]++
                bCounts[(b * bins) ushr 8]++
                i++
            }
            totalSamples += count
        }

        if (totalSamples <= 0) return
        // Normalize smoothly (clamping extreme spikes so midtone curves remain readable)
        var maxPeak = 1
        for (i in 0 until bins) {
            if (lCounts[i] > maxPeak) maxPeak = lCounts[i]
        }
        val normCap = (maxPeak * 0.85f).coerceAtLeast(totalSamples / 18f)
        val lOut = FloatArray(bins) { (lCounts[it] / normCap).coerceIn(0f, 1f) }
        val rOut = FloatArray(bins) { (rCounts[it] / normCap).coerceIn(0f, 1f) }
        val gOut = FloatArray(bins) { (gCounts[it] / normCap).coerceIn(0f, 1f) }
        val bOut = FloatArray(bins) { (bCounts[it] / normCap).coerceIn(0f, 1f) }
        cb(lOut, rOut, gOut, bOut)
    }

    private fun uploadLutIfNeeded(force: Boolean) {
        if (!force && !lutDirty.compareAndSet(true, false)) return
        if (force) lutDirty.set(false)
        val lut = activeLut
        if (lut == null) {
            uploadedLutSize = 0
            val identity = ByteBuffer.allocateDirect(2 * 2 * 2 * 4).order(ByteOrder.nativeOrder()).apply {
                for (b in 0..1) for (g in 0..1) for (r in 0..1) {
                    put((r * 255).toByte()).put((g * 255).toByte()).put((b * 255).toByte()).put(255.toByte())
                }
                position(0)
            }
            GLES30.glBindTexture(GLES30.GL_TEXTURE_3D, lutTexId)
            GLES30.glTexImage3D(
                GLES30.GL_TEXTURE_3D, 0, GLES30.GL_RGBA8,
                2, 2, 2, 0, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, identity
            )
            return
        }

        val rgba = lut.toRgbaByteBuffer()
        GLES30.glBindTexture(GLES30.GL_TEXTURE_3D, lutTexId)
        GLES30.glPixelStorei(GLES30.GL_UNPACK_ALIGNMENT, 4)
        GLES30.glTexImage3D(
            GLES30.GL_TEXTURE_3D, 0, GLES30.GL_RGBA8,
            lut.size, lut.size, lut.size, 0,
            GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, rgba
        )
        uploadedLutSize = lut.size
        System.arraycopy(lut.domainMin, 0, uploadedDomainMin, 0, 3)
        System.arraycopy(lut.domainMax, 0, uploadedDomainMax, 0, 3)
    }

    fun release() {
        onSurfaceTextureDestroyed()
        surfaceTexture?.let {
            it.setOnFrameAvailableListener(null)
            try { it.release() } catch (_: Exception) {}
        }
        surfaceTexture = null
        val toDel = intArrayOf(oesTexId, lutTexId).filter { it != 0 }.toIntArray()
        if (toDel.isNotEmpty()) GLES30.glDeleteTextures(toDel.size, toDel, 0)
        oesTexId = 0
        lutTexId = 0
        if (program != 0) {
            GLES30.glDeleteProgram(program)
            program = 0
        }
        if (videoProgram != 0) {
            GLES30.glDeleteProgram(videoProgram)
            videoProgram = 0
        }
    }

    private fun compileShader(type: Int, src: String): Int {
        val shader = GLES30.glCreateShader(type)
        GLES30.glShaderSource(shader, src)
        GLES30.glCompileShader(shader)
        val ok = IntArray(1)
        GLES30.glGetShaderiv(shader, GLES30.GL_COMPILE_STATUS, ok, 0)
        if (ok[0] == 0) {
            val err = GLES30.glGetShaderInfoLog(shader)
            GLES30.glDeleteShader(shader)
            throw RuntimeException("GL shader compile failed: $err")
        }
        return shader
    }

    private fun buildProgram(vs: String, fs: String): Int {
        val v = compileShader(GLES30.GL_VERTEX_SHADER, vs)
        val f = compileShader(GLES30.GL_FRAGMENT_SHADER, fs)
        val p = GLES30.glCreateProgram()
        GLES30.glAttachShader(p, v)
        GLES30.glAttachShader(p, f)
        GLES30.glLinkProgram(p)
        val ok = IntArray(1)
        GLES30.glGetProgramiv(p, GLES30.GL_LINK_STATUS, ok, 0)
        GLES30.glDeleteShader(v)
        GLES30.glDeleteShader(f)
        if (ok[0] == 0) {
            val err = GLES30.glGetProgramInfoLog(p)
            GLES30.glDeleteProgram(p)
            throw RuntimeException("GL program link failed: $err")
        }
        return p
    }

    private companion object {
        const val VERTEX_SHADER = """#version 300 es
layout(location = 0) in vec2 aPosition;
layout(location = 1) in vec2 aTexCoord;
out vec2 vScreenUv;
void main() {
    gl_Position = vec4(aPosition, 0.0, 1.0);
    vScreenUv = aTexCoord;
}
"""

        const val FRAGMENT_SHADER = """#version 300 es
#extension GL_OES_EGL_image_external_essl3 : require
precision highp float;
precision highp sampler3D;

in vec2 vScreenUv;

uniform samplerExternalOES uCameraTex;
uniform mat4 uStMatrix;
uniform float uCropZoom;
uniform int uRotMode;
uniform vec2 uViewportSize;

uniform vec2 uFrameMin;
uniform vec2 uFrameMax;
uniform vec2 uFrameCenter;
uniform vec2 uSensorSpan;
uniform vec2 uCoverScale;
uniform float uGlassOpacity;
uniform vec3 uGlassTint;

uniform highp sampler3D uLutTex;
uniform float uLutSize;
uniform float uLutIntensity;
uniform vec3 uDomainMin;
uniform vec3 uDomainMax;

uniform float uMist;
uniform float uGrain;
uniform float uVignette;
uniform float uContrast;
uniform float uWarmth;
uniform int uMonochrome;
uniform int uFocusPeaking;
uniform int uZebra;
uniform int uLoupeActive;
uniform vec3 uAccentColor;
uniform float uPhase;
uniform float uAnamorphic;
uniform int uFalseColor;

out vec4 fragColor;

vec2 applyOpticsTransform(vec2 d) {
    vec2 outD = d;
    if (uAnamorphic > 1.01) {
        outD.x /= uAnamorphic;
    }
    return outD;
}

vec3 mapFalseColorIRE(vec3 col) {
    float ire = dot(col, vec3(0.2126, 0.7152, 0.0722));
    if (ire < 0.025) return vec3(0.37, 0.17, 1.00);      // Crushed black -> Purple
    if (ire < 0.12)  return vec3(0.16, 0.47, 1.00);      // Deep shadow -> Blue
    if (ire >= 0.40 && ire <= 0.48) return vec3(0.18, 0.80, 0.44); // 18% Middle gray -> Green
    if (ire >= 0.53 && ire <= 0.68) return vec3(1.00, 0.50, 0.67); // Skin tone -> Soft Pink
    if (ire >= 0.85 && ire <= 0.94) return vec3(1.00, 0.84, 0.00); // High luminance -> Yellow
    if (ire > 0.94)  return vec3(1.00, 0.09, 0.27);      // Clipped -> Red
    return vec3(ire * 0.88);
}

vec2 sensorOffsetToOes(vec2 d) {
    vec2 r;
    if (uRotMode == 1) {
        r = vec2(d.y, -d.x);
    } else if (uRotMode == 2) {
        r = vec2(-d.x, -d.y);
    } else if (uRotMode == 3) {
        r = vec2(-d.y, d.x);
    } else {
        r = d;
    }
    return (uStMatrix * vec4(r + 0.5, 0.0, 1.0)).xy;
}

vec3 sampleCam(vec2 d) {
    vec2 clamped = clamp(d, vec2(-0.492), vec2(0.492));
    return clamp(texture(uCameraTex, sensorOffsetToOes(clamped)).rgb, 0.0, 1.0);
}

vec3 applyWarmthAndLut(vec3 src) {
    vec3 c = src;
    if (abs(uWarmth) > 0.005) {
        c = clamp(c * vec3(1.0 + uWarmth * 0.24, 1.0 + uWarmth * 0.03, 1.0 - uWarmth * 0.24), 0.0, 1.0);
    }
    if (uLutIntensity > 0.001 && uLutSize > 1.5) {
        vec3 norm = clamp((c - uDomainMin) / max(uDomainMax - uDomainMin, vec3(0.0001)), 0.0, 1.0);
        float scale = (uLutSize - 1.0) / uLutSize;
        float offset = 0.5 / uLutSize;
        vec3 graded = texture(uLutTex, norm * scale + offset).rgb;
        c = mix(c, graded, uLutIntensity);
    }
    if (uMonochrome == 1) {
        float lum = dot(c, vec3(0.28, 0.60, 0.12));
        c = vec3(lum);
    }
    return c;
}

vec3 extractMistEnergy(vec3 s) {
    float mx = max(s.r, max(s.g, s.b));
    float k = clamp((mx - 0.54) / 0.46, 0.0, 1.0);
    return s * (k * k);
}

vec3 gradeFullPipeline(vec2 d, vec2 frameNormPos, bool applyVignetteAndGrain) {
    vec3 col = applyWarmthAndLut(sampleCam(d));

    // Black Pro-Mist soft highlight halation bloom
    if (uMist > 0.01) {
        float r1 = 0.012;
        float r2 = 0.028;
        float d1 = r1 * 0.7071;
        float d2 = r2 * 0.7071;
        vec3 bloom = extractMistEnergy(col) * 0.16;
        bloom += extractMistEnergy(applyWarmthAndLut(sampleCam(d + vec2( r1, 0.0)))) * 0.12;
        bloom += extractMistEnergy(applyWarmthAndLut(sampleCam(d + vec2(-r1, 0.0)))) * 0.12;
        bloom += extractMistEnergy(applyWarmthAndLut(sampleCam(d + vec2(0.0,  r1)))) * 0.12;
        bloom += extractMistEnergy(applyWarmthAndLut(sampleCam(d + vec2(0.0, -r1)))) * 0.12;
        bloom += extractMistEnergy(applyWarmthAndLut(sampleCam(d + vec2( d2,  d2)))) * 0.09;
        bloom += extractMistEnergy(applyWarmthAndLut(sampleCam(d + vec2(-d2,  d2)))) * 0.09;
        bloom += extractMistEnergy(applyWarmthAndLut(sampleCam(d + vec2( d2, -d2)))) * 0.09;
        bloom += extractMistEnergy(applyWarmthAndLut(sampleCam(d + vec2(-d2, -d2)))) * 0.09;

        vec3 glow = clamp(bloom * (uMist * 1.45) * vec3(1.04, 1.0, 0.96), 0.0, 1.0);
        col = 1.0 - (1.0 - col) * (1.0 - glow);
    }

    // S-curve Micro-contrast + Pro-Mist subtle shadow lift
    float mistLift = uMist * 0.035;
    if (abs(uContrast) > 0.005 || mistLift > 0.001) {
        float slope = 1.0 + uContrast * 1.15;
        col = clamp((col - 0.5) * slope + 0.5 + mistLift * (1.0 - col), 0.0, 1.0);
    }

    if (applyVignetteAndGrain) {
        if (uVignette > 0.005) {
            float r2 = dot(frameNormPos, frameNormPos) * 0.5;
            float vig = 1.0 - uVignette * 0.65 * smoothstep(0.08, 1.03, r2);
            col *= vig;
        }
        if (uGrain > 0.005) {
            vec2 gp = floor(gl_FragCoord.xy * 0.65) + vec2(uPhase * 17.3, uPhase * 31.7);
            float n = fract(sin(dot(gp, vec2(12.9898, 78.233))) * 43758.5453) * 2.0 - 1.0;
            float luma = dot(col, vec3(0.299, 0.587, 0.114));
            float midW = 0.30 + 0.70 * (1.0 - abs(2.0 * luma - 1.0));
            col = clamp(col + n * uGrain * 0.115 * midW, 0.0, 1.0);
        }
    }
    return col;
}

float sampleLuma(vec2 d) {
    return dot(sampleCam(d), vec3(0.299, 0.587, 0.114));
}

float computeFocusEdge(vec2 d, float z) {
    vec2 stepD = (1.6 / max(uViewportSize, vec2(200.0))) / max(uSensorSpan, vec2(0.05)) / z;
    float lN = sampleLuma(d + vec2(0.0, stepD.y));
    float lS = sampleLuma(d - vec2(0.0, stepD.y));
    float lE = sampleLuma(d + vec2(stepD.x, 0.0));
    float lW = sampleLuma(d - vec2(stepD.x, 0.0));
    float lNE = sampleLuma(d + stepD);
    float lSW = sampleLuma(d - stepD);
    float lNW = sampleLuma(d + vec2(-stepD.x, stepD.y));
    float lSE = sampleLuma(d + vec2(stepD.x, -stepD.y));
    return abs(lN - lS) + abs(lE - lW) + 0.7 * (abs(lNE - lSW) + abs(lNW - lSE));
}

vec3 sampleFrostedGlass(vec2 baseD) {
    vec3 sum = sampleCam(baseD) * 0.16;
    float r1 = 0.018;
    float r2 = 0.042;
    float d1 = r1 * 0.7071;
    float d2 = r2 * 0.7071;

    sum += sampleCam(baseD + vec2( r1, 0.0)) * 0.065;
    sum += sampleCam(baseD + vec2(-r1, 0.0)) * 0.065;
    sum += sampleCam(baseD + vec2(0.0,  r1)) * 0.065;
    sum += sampleCam(baseD + vec2(0.0, -r1)) * 0.065;
    sum += sampleCam(baseD + vec2( d1,  d1)) * 0.055;
    sum += sampleCam(baseD + vec2(-d1,  d1)) * 0.055;
    sum += sampleCam(baseD + vec2( d1, -d1)) * 0.055;
    sum += sampleCam(baseD + vec2(-d1, -d1)) * 0.055;

    sum += sampleCam(baseD + vec2( r2, 0.0)) * 0.048;
    sum += sampleCam(baseD + vec2(-r2, 0.0)) * 0.048;
    sum += sampleCam(baseD + vec2(0.0,  r2)) * 0.048;
    sum += sampleCam(baseD + vec2(0.0, -r2)) * 0.048;
    sum += sampleCam(baseD + vec2( d2,  d2)) * 0.042;
    sum += sampleCam(baseD + vec2(-d2,  d2)) * 0.042;
    sum += sampleCam(baseD + vec2( d2, -d2)) * 0.042;
    sum += sampleCam(baseD + vec2(-d2, -d2)) * 0.042;

    return sum;
}

void main() {
    float z = max(uCropZoom, 1.0);
    vec2 rawSensorD = (vScreenUv - uFrameCenter) / uSensorSpan / z;
    vec2 sensorD = applyOpticsTransform(rawSensorD);

    bool insideFrame =
        vScreenUv.x >= uFrameMin.x && vScreenUv.x <= uFrameMax.x &&
        vScreenUv.y >= uFrameMin.y && vScreenUv.y <= uFrameMax.y;

    if (insideFrame) {
        vec2 frameSpan = max(uFrameMax - uFrameMin, vec2(0.001));
        vec2 frameNormPos = ((vScreenUv - uFrameMin) / frameSpan) * 2.0 - 1.0;

        // Check 2.8x Optical Focus Magnifier (Loupe) at center of capture frame
        if (uLoupeActive == 1) {
            vec2 pxDelta = (vScreenUv - uFrameCenter) * uViewportSize;
            float minDim = min(uViewportSize.x, uViewportSize.y);
            float loupeRadiusPx = minDim * 0.195;
            float distPx = length(pxDelta);
            if (distPx <= loupeRadiusPx) {
                vec2 loupeD = sensorD / 2.8;
                vec3 loupeCol = gradeFullPipeline(loupeD, frameNormPos, false);
                if (uFocusPeaking == 1) {
                    float edge = computeFocusEdge(loupeD, z * 2.8);
                    float pk = smoothstep(0.17, 0.38, edge);
                    loupeCol = mix(loupeCol, vec3(1.0, 0.26, 0.22), pk * 0.92);
                }
                // Crisp outer accent ring + subtle center crosshair
                float ringDist = loupeRadiusPx - distPx;
                if (ringDist < 3.0) {
                    loupeCol = uAccentColor;
                } else if (ringDist < 5.0) {
                    loupeCol *= 0.25;
                } else if ((abs(pxDelta.x) < 1.1 && abs(pxDelta.y) < 14.0) || (abs(pxDelta.y) < 1.1 && abs(pxDelta.x) < 14.0)) {
                    loupeCol = mix(loupeCol, uAccentColor, 0.65);
                }
                fragColor = vec4(loupeCol, 1.0);
                return;
            }
        }

        vec3 col = gradeFullPipeline(sensorD, frameNormPos, true);

        // Broadcast IRE False Color monitor (preview ONLY, never baked into video)
        if (uFalseColor == 1) {
            col = mapFalseColorIRE(col);
        }

        // Zebra Overexposure Warning (> 96.5% channel peak)
        if (uZebra == 1) {
            float peak = max(col.r, max(col.g, col.b));
            if (peak > 0.965) {
                float stripe = mod(gl_FragCoord.x + gl_FragCoord.y + uPhase * 28.0, 14.0);
                if (stripe < 5.0) {
                    col = vec3(0.12, 0.08, 0.02);
                } else {
                    col = mix(col, vec3(1.0, 0.78, 0.18), 0.45);
                }
            }
        }

        // Focus Peaking edge highlight
        if (uFocusPeaking == 1) {
            float edge = computeFocusEdge(sensorD, z);
            float pk = smoothstep(0.19, 0.42, edge);
            col = mix(col, vec3(1.0, 0.28, 0.22), pk * 0.90);
        }

        fragColor = vec4(col, 1.0);
        return;
    }

    if (uGlassOpacity >= 0.995) {
        fragColor = vec4(uGlassTint, 1.0);
        return;
    }

    float edgeDist = max(abs(sensorD.x), abs(sensorD.y));
    float outsideSensorFactor = smoothstep(0.44, 0.54, edgeDist);

    float glassDim = mix(0.26, 1.0, uGlassOpacity);
    vec3 outCol = uGlassTint;
    if (outsideSensorFactor < 0.999) {
        vec3 viewOut = applyWarmthAndLut(sampleFrostedGlass(sensorD));
        outCol = mix(viewOut, uGlassTint, glassDim);
    }

    if (outsideSensorFactor > 0.001) {
        vec2 ambientD = (vScreenUv - 0.5) * uCoverScale / z;
        vec3 frosted = applyWarmthAndLut(sampleFrostedGlass(ambientD));
        vec3 ambCol = mix(frosted, uGlassTint, glassDim);
        outCol = mix(outCol, ambCol, outsideSensorFactor);
    }

    fragColor = vec4(outCol, 1.0);
}
"""

        const val VIDEO_FRAGMENT_SHADER = """#version 300 es
#extension GL_OES_EGL_image_external_essl3 : require
precision highp float;
precision highp sampler3D;

in vec2 vScreenUv;

uniform samplerExternalOES uCameraTex;
uniform mat4 uStMatrix;
uniform float uCropZoom;
uniform int uRotMode;
uniform vec2 uScaleToSensor;
uniform float uAnamorphic;
uniform int uBakeGrade;
uniform vec2 uVideoSize;

uniform highp sampler3D uLutTex;
uniform float uLutSize;
uniform float uLutIntensity;
uniform vec3 uDomainMin;
uniform vec3 uDomainMax;

uniform float uMist;
uniform float uGrain;
uniform float uVignette;
uniform float uContrast;
uniform float uWarmth;
uniform int uMonochrome;
uniform float uPhase;

out vec4 fragColor;

vec2 sensorOffsetToOes(vec2 d) {
    vec2 r;
    if (uRotMode == 1) {
        r = vec2(d.y, -d.x);
    } else if (uRotMode == 2) {
        r = vec2(-d.x, -d.y);
    } else if (uRotMode == 3) {
        r = vec2(-d.y, d.x);
    } else {
        r = d;
    }
    return (uStMatrix * vec4(r + 0.5, 0.0, 1.0)).xy;
}

vec3 sampleCam(vec2 d) {
    vec2 clamped = clamp(d, vec2(-0.495), vec2(0.495));
    return clamp(texture(uCameraTex, sensorOffsetToOes(clamped)).rgb, 0.0, 1.0);
}

vec3 applyWarmthAndLut(vec3 src) {
    vec3 c = src;
    if (abs(uWarmth) > 0.005) {
        c = clamp(c * vec3(1.0 + uWarmth * 0.24, 1.0 + uWarmth * 0.03, 1.0 - uWarmth * 0.24), 0.0, 1.0);
    }
    if (uLutIntensity > 0.001 && uLutSize > 1.5) {
        vec3 norm = clamp((c - uDomainMin) / max(uDomainMax - uDomainMin, vec3(0.0001)), 0.0, 1.0);
        float scale = (uLutSize - 1.0) / uLutSize;
        float offset = 0.5 / uLutSize;
        vec3 graded = texture(uLutTex, norm * scale + offset).rgb;
        c = mix(c, graded, uLutIntensity);
    }
    if (uMonochrome == 1) {
        float lum = dot(c, vec3(0.28, 0.60, 0.12));
        c = vec3(lum);
    }
    return c;
}

vec3 extractMistEnergy(vec3 s) {
    float mx = max(s.r, max(s.g, s.b));
    float k = clamp((mx - 0.54) / 0.46, 0.0, 1.0);
    return s * (k * k);
}

void main() {
    float z = max(uCropZoom, 1.0);
    vec2 d = (vScreenUv - 0.5) * uScaleToSensor / z;
    if (uAnamorphic > 1.01) {
        d.x /= uAnamorphic;
    }

    if (uBakeGrade == 0) {
        fragColor = vec4(sampleCam(d), 1.0);
        return;
    }

    vec3 col = applyWarmthAndLut(sampleCam(d));
    if (uMist > 0.01) {
        float r1 = 0.012;
        float r2 = 0.028;
        float d2 = r2 * 0.7071;
        vec3 bloom = extractMistEnergy(col) * 0.16;
        bloom += extractMistEnergy(applyWarmthAndLut(sampleCam(d + vec2( r1, 0.0)))) * 0.12;
        bloom += extractMistEnergy(applyWarmthAndLut(sampleCam(d + vec2(-r1, 0.0)))) * 0.12;
        bloom += extractMistEnergy(applyWarmthAndLut(sampleCam(d + vec2(0.0,  r1)))) * 0.12;
        bloom += extractMistEnergy(applyWarmthAndLut(sampleCam(d + vec2(0.0, -r1)))) * 0.12;
        bloom += extractMistEnergy(applyWarmthAndLut(sampleCam(d + vec2( d2,  d2)))) * 0.09;
        bloom += extractMistEnergy(applyWarmthAndLut(sampleCam(d + vec2(-d2,  d2)))) * 0.09;
        bloom += extractMistEnergy(applyWarmthAndLut(sampleCam(d + vec2( d2, -d2)))) * 0.09;
        bloom += extractMistEnergy(applyWarmthAndLut(sampleCam(d + vec2(-d2, -d2)))) * 0.09;
        vec3 glow = clamp(bloom * (uMist * 1.45) * vec3(1.04, 1.0, 0.96), 0.0, 1.0);
        col = 1.0 - (1.0 - col) * (1.0 - glow);
    }

    float mistLift = uMist * 0.035;
    if (abs(uContrast) > 0.005 || mistLift > 0.001) {
        float slope = 1.0 + uContrast * 1.15;
        col = clamp((col - 0.5) * slope + 0.5 + mistLift * (1.0 - col), 0.0, 1.0);
    }

    if (uVignette > 0.005) {
        vec2 normPos = vScreenUv * 2.0 - 1.0;
        float r2 = dot(normPos, normPos) * 0.5;
        col *= (1.0 - uVignette * 0.65 * smoothstep(0.08, 1.03, r2));
    }

    if (uGrain > 0.005) {
        vec2 gp = floor(vScreenUv * min(uVideoSize, vec2(1920.0)) * 0.65) + vec2(uPhase * 17.3, uPhase * 31.7);
        float n = fract(sin(dot(gp, vec2(12.9898, 78.233))) * 43758.5453) * 2.0 - 1.0;
        float luma = dot(col, vec3(0.299, 0.587, 0.114));
        float midW = 0.30 + 0.70 * (1.0 - abs(2.0 * luma - 1.0));
        col = clamp(col + n * uGrain * 0.115 * midW, 0.0, 1.0);
    }

    fragColor = vec4(col, 1.0);
}
"""
    }
}
