package com.x100p.camera

import android.Manifest
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaMuxer
import android.media.MediaRecorder
import android.net.Uri
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLDisplay
import android.opengl.EGLExt
import android.opengl.EGLSurface
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.provider.MediaStore
import android.view.Surface
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.roundToInt

data class VideoRecordSpec(
    val width: Int,
    val height: Int,
    val fps: Int,
    val bitrateBps: Int,
    val codec: VideoCodecOption,
    val bakeLutAndFilm: Boolean,
    val aspectRatio: AspectRatioOption,
    val summaryTag: String,
    val directCameraSurface: Boolean = false,
    val sourceCaptureFps: Int = fps,
    val orientationHintDeg: Int = 0
)

data class SavedVideo(
    val uri: Uri,
    val thumbnail: Bitmap?,
    val summary: String
)

/**
 * Hardware-accelerated OpenGL ES 3.0 -> MediaCodec (HEVC/H.264) + AudioRecord AAC -> MediaMuxer
 * cinema video recorder (v2.5).
 *
 * Renders clean graded frames on the existing GL context via a second EGLWindowSurface
 * (zero texture copy, 100% compatible with MediaTek Dimensity 9300 OES textures).
 */
class VideoRecorderEngine(
    private val ctx: Context,
    val spec: VideoRecordSpec,
    private val onProgress: (elapsedSec: Int, bytesWritten: Long) -> Unit,
    private val onSaved: (SavedVideo) -> Unit,
    private val onError: (String) -> Unit
) {
    companion object {
        private const val AUDIO_SAMPLE_RATE = 48_000
        private const val AUDIO_BITRATE = 192_000
        private const val AUDIO_CHANNELS = 2

        fun computeOutputDimensions(
            res: VideoResolution,
            aspect: AspectRatioOption,
            isLandscape: Boolean,
            screenW: Int,
            screenH: Int
        ): Pair<Int, Int> {
            fun align16(v: Int): Int = ((v + 8) / 16 * 16).coerceAtLeast(320)
            val longEdge = res.longEdge
            val (wLand, hLand) = when (aspect) {
                AspectRatioOption.RATIO_16_9 -> longEdge to align16((longEdge * 9f / 16f).roundToInt())
                AspectRatioOption.RATIO_CINE -> longEdge to align16((longEdge / 2.39f).roundToInt())
                AspectRatioOption.RATIO_XPAN -> longEdge to align16((longEdge / (65f / 24f)).roundToInt())
                AspectRatioOption.RATIO_4_3 -> {
                    val h = align16((longEdge * 9f / 16f).roundToInt())
                    align16((h * 4f / 3f).roundToInt()) to h
                }
                AspectRatioOption.RATIO_1_1 -> {
                    val sq = align16((longEdge * 9f / 16f).roundToInt())
                    sq to sq
                }
                AspectRatioOption.RATIO_FULL -> {
                    val ratio = maxOf(screenW, screenH).toFloat() / minOf(screenW, screenH).coerceAtLeast(1).toFloat()
                    longEdge to align16((longEdge / ratio).roundToInt())
                }
            }
            return if (!isLandscape && !aspect.forceWidescreen && aspect != AspectRatioOption.RATIO_1_1) {
                hLand to wLand
            } else {
                wLand to hLand
            }
        }
    }

    private val recordingFlag = AtomicBoolean(false)
    val isRecording: Boolean get() = recordingFlag.get()

    private val bytesWritten = AtomicLong(0L)
    private var startTimeNs = 0L
    private var lastEncodedFrameNs = 0L
    private var lastProgressMs = 0L

    private var videoCodec: MediaCodec? = null
    private var videoInputSurface: Surface? = null
    val inputSurface: Surface? get() = videoInputSurface
    private var audioCodec: MediaCodec? = null
    private var audioRecord: AudioRecord? = null
    private var recordAudio = false

    private var muxer: MediaMuxer? = null
    private var outputUri: Uri? = null
    private var outputPfd: ParcelFileDescriptor? = null

    private val muxerLock = Any()
    private var videoTrackIndex = -1
    private var audioTrackIndex = -1
    private var muxerStarted = false
    private var baseVideoPtsUs = -1L
    private var baseAudioPtsUs = -1L
    private var waitedVideoKeyFrame = false
    private var lastVideoPtsUs = -1L
    private var lastAudioPtsUs = -1L
    private var videoFrameCount = 0

    // EGL window surface created & destroyed strictly on the GL thread
    private val eglLock = Any()
    private var eglDisplay: EGLDisplay = EGL14.EGL_NO_DISPLAY
    private var eglSurface: EGLSurface = EGL14.EGL_NO_SURFACE
    private var eglReleased = false

    private var videoDrainThread: Thread? = null
    private var audioThread: Thread? = null
    private val stopping = AtomicBoolean(false)

    fun start(): Boolean {
        try {
            val sdf = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US)
            val fileName = "X100P_VID_${sdf.format(Date())}.mp4"
            val values = ContentValues().apply {
                put(MediaStore.Video.Media.DISPLAY_NAME, fileName)
                put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                put(MediaStore.Video.Media.RELATIVE_PATH, "DCIM/x100p")
                put(MediaStore.Video.Media.IS_PENDING, 1)
            }
            val uri = ctx.contentResolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
                ?: throw IllegalStateException("Không tạo được file video trên MediaStore")
            val pfd = ctx.contentResolver.openFileDescriptor(uri, "rw")
                ?: throw IllegalStateException("Không mở được FileDescriptor để ghi video")
            outputUri = uri
            outputPfd = pfd
            muxer = MediaMuxer(pfd.fileDescriptor, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4).apply {
                if (spec.directCameraSurface && spec.orientationHintDeg != 0) {
                    setOrientationHint((spec.orientationHintDeg % 360 + 360) % 360)
                }
            }

            // 1. Configure hardware video encoder (HEVC or AVC)
            val vFormat = MediaFormat.createVideoFormat(spec.codec.mime, spec.width, spec.height).apply {
                setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
                setInteger(MediaFormat.KEY_BIT_RATE, spec.bitrateBps)
                setInteger(MediaFormat.KEY_BITRATE_MODE, MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_VBR)
                setInteger(MediaFormat.KEY_FRAME_RATE, spec.fps)
                setInteger(MediaFormat.KEY_CAPTURE_RATE, spec.sourceCaptureFps)
                setInteger(MediaFormat.KEY_OPERATING_RATE, spec.sourceCaptureFps)
                if (spec.directCameraSurface && spec.sourceCaptureFps > spec.fps) {
                    setFloat(MediaFormat.KEY_MAX_FPS_TO_ENCODER, spec.fps.toFloat())
                }
                setInteger(MediaFormat.KEY_PRIORITY, 0)
                setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
                setInteger(MediaFormat.KEY_COLOR_STANDARD, MediaFormat.COLOR_STANDARD_BT709)
                setInteger(MediaFormat.KEY_COLOR_TRANSFER, MediaFormat.COLOR_TRANSFER_SDR_VIDEO)
                setInteger(MediaFormat.KEY_COLOR_RANGE, MediaFormat.COLOR_RANGE_LIMITED)
            }
            val vc = MediaCodec.createEncoderByType(spec.codec.mime)
            vc.configure(vFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            videoInputSurface = vc.createInputSurface()
            vc.start()
            videoCodec = vc

            // 2. Configure optional AAC audio capture if RECORD_AUDIO permission is granted
            recordAudio = ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
            if (recordAudio) {
                try {
                    val minBuf = AudioRecord.getMinBufferSize(
                        AUDIO_SAMPLE_RATE,
                        AudioFormat.CHANNEL_IN_STEREO,
                        AudioFormat.ENCODING_PCM_16BIT
                    ).coerceAtLeast(4096)
                    val ar = AudioRecord(
                        MediaRecorder.AudioSource.CAMCORDER,
                        AUDIO_SAMPLE_RATE,
                        AudioFormat.CHANNEL_IN_STEREO,
                        AudioFormat.ENCODING_PCM_16BIT,
                        minBuf * 2
                    )
                    if (ar.state == AudioRecord.STATE_INITIALIZED) {
                        val aFormat = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, AUDIO_SAMPLE_RATE, AUDIO_CHANNELS).apply {
                            setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                            setInteger(MediaFormat.KEY_BIT_RATE, AUDIO_BITRATE)
                            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, minBuf * 2)
                        }
                        val ac = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
                        ac.configure(aFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                        ac.start()
                        ar.startRecording()
                        audioRecord = ar
                        audioCodec = ac
                    } else {
                        ar.release()
                        recordAudio = false
                    }
                } catch (_: Exception) {
                    recordAudio = false
                }
            }

            startTimeNs = SystemClock.elapsedRealtimeNanos()
            lastProgressMs = SystemClock.elapsedRealtime()
            recordingFlag.set(true)

            videoDrainThread = Thread({ drainVideoLoop() }, "x100p-vid-drain").apply { start() }
            if (recordAudio) {
                audioThread = Thread({ audioEncodeLoop() }, "x100p-aud-enc").apply { start() }
            }
            return true
        } catch (e: Exception) {
            cleanupOnFailure()
            onError("Không khởi động được quay video: ${e.message}")
            return false
        }
    }

    /**
     * Called strictly on the OpenGL thread from CameraGLRenderer.onDrawFrame() right after preview draw.
     * Executes [drawCleanVideoFrame] into the MediaCodec EGLSurface and swaps with exact presentation timestamp.
     */
    fun encodeFrameOnGlThread(drawCleanVideoFrame: (width: Int, height: Int) -> Unit) {
        if (!recordingFlag.get()) return
        // When camera runs in 120fps high-speed sensor mode, cleanly pace encoding to target spec.fps (e.g. 60fps)
        val nowNs = SystemClock.elapsedRealtimeNanos()
        if (spec.fps > 0 && lastEncodedFrameNs > 0L) {
            val minGapNs = (1_000_000_000L / spec.fps) * 60L / 100L
            if (nowNs - lastEncodedFrameNs < minGapNs) return
        }
        synchronized(eglLock) {
            if (!recordingFlag.get() || eglReleased) return
            val surf = videoInputSurface ?: return

            val curDisp = EGL14.eglGetCurrentDisplay()
            val curCtx = EGL14.eglGetCurrentContext()
            val curDraw = EGL14.eglGetCurrentSurface(EGL14.EGL_DRAW)
            val curRead = EGL14.eglGetCurrentSurface(EGL14.EGL_READ)
            if (curDisp == EGL14.EGL_NO_DISPLAY || curCtx == EGL14.EGL_NO_CONTEXT) return

            if (eglSurface == EGL14.EGL_NO_SURFACE) {
                val cfg = findMatchingEglConfig(curDisp, curCtx) ?: return
                val created = EGL14.eglCreateWindowSurface(
                    curDisp, cfg, surf, intArrayOf(EGL14.EGL_NONE), 0
                )
                if (created == EGL14.EGL_NO_SURFACE) return
                eglDisplay = curDisp
                eglSurface = created
            }

            if (!EGL14.eglMakeCurrent(eglDisplay, eglSurface, eglSurface, curCtx)) {
                return
            }

            try {
                drawCleanVideoFrame(spec.width, spec.height)
                val ptsNs = (nowNs - startTimeNs).coerceAtLeast(0L)
                lastEncodedFrameNs = nowNs
                EGLExt.eglPresentationTimeANDROID(eglDisplay, eglSurface, ptsNs)
                EGL14.eglSwapBuffers(eglDisplay, eglSurface)
                videoFrameCount++

                val nowMs = SystemClock.elapsedRealtime()
                if (nowMs - lastProgressMs >= 450L) {
                    lastProgressMs = nowMs
                    val sec = ((nowMs - (startTimeNs / 1_000_000L))).coerceAtLeast(0L) / 1000L
                    onProgress(((SystemClock.elapsedRealtimeNanos() - startTimeNs) / 1_000_000_000L).toInt().coerceAtLeast(0), bytesWritten.get())
                }
            } finally {
                EGL14.eglMakeCurrent(curDisp, curDraw, curRead, curCtx)
            }
        }
    }

    /**
     * Must be invoked on the OpenGL thread (e.g. via glView.queueEvent) before releasing the encoder surface.
     */
    fun releaseEglOnGlThread() {
        synchronized(eglLock) {
            eglReleased = true
            if (eglDisplay != EGL14.EGL_NO_DISPLAY && eglSurface != EGL14.EGL_NO_SURFACE) {
                try {
                    EGL14.eglDestroySurface(eglDisplay, eglSurface)
                } catch (_: Exception) {}
            }
            eglSurface = EGL14.EGL_NO_SURFACE
            eglDisplay = EGL14.EGL_NO_DISPLAY
        }
    }

    fun stopAsync(runOnGlThread: (() -> Unit) -> Unit) {
        if (!stopping.compareAndSet(false, true)) return
        recordingFlag.set(false)

        Thread({
            try {
                if (!spec.directCameraSurface) {
                    // Ensure GL thread finishes any active frame & destroys the EGLSurface cleanly
                    val eglLatch = java.util.concurrent.CountDownLatch(1)
                    runOnGlThread {
                        releaseEglOnGlThread()
                        eglLatch.countDown()
                    }
                    eglLatch.await(1200, java.util.concurrent.TimeUnit.MILLISECONDS)
                }

                try { videoCodec?.signalEndOfInputStream() } catch (_: Exception) {}
                try { videoDrainThread?.join(3000) } catch (_: Exception) {}
                try { audioThread?.join(2000) } catch (_: Exception) {}

                synchronized(muxerLock) {
                    if (muxerStarted) {
                        try { muxer?.stop() } catch (_: Exception) {}
                    }
                    try { muxer?.release() } catch (_: Exception) {}
                    muxer = null
                }
                try { videoCodec?.stop() } catch (_: Exception) {}
                try { videoCodec?.release() } catch (_: Exception) {}
                videoCodec = null
                try { videoInputSurface?.release() } catch (_: Exception) {}
                videoInputSurface = null

                try { audioRecord?.stop() } catch (_: Exception) {}
                try { audioRecord?.release() } catch (_: Exception) {}
                audioRecord = null
                try { audioCodec?.stop() } catch (_: Exception) {}
                try { audioCodec?.release() } catch (_: Exception) {}
                audioCodec = null

                try { outputPfd?.close() } catch (_: Exception) {}
                outputPfd = null

                val uri = outputUri
                if (uri != null && videoFrameCount > 0 && bytesWritten.get() > 1024L) {
                    val doneVals = ContentValues().apply {
                        put(MediaStore.Video.Media.IS_PENDING, 0)
                    }
                    ctx.contentResolver.update(uri, doneVals, null, null)

                    val thumb = extractVideoThumbnail(uri)
                    val mb = bytesWritten.get() / (1024f * 1024f)
                    val sec = ((SystemClock.elapsedRealtimeNanos() - startTimeNs) / 1_000_000_000L).toInt().coerceAtLeast(1)
                    val summary = String.format(
                        Locale.US,
                        "Đã lưu video %s • %ds (%.1f MB)",
                        spec.summaryTag, sec, mb
                    )
                    onSaved(SavedVideo(uri, thumb, summary))
                } else {
                    uri?.let { try { ctx.contentResolver.delete(it, null, null) } catch (_: Exception) {} }
                    onError("Video quá ngắn, chưa kịp ghi khung hình")
                }
            } catch (e: Exception) {
                onError("Lỗi lưu video: ${e.message}")
            }
        }, "x100p-vid-stop").start()
    }

    private fun drainVideoLoop() {
        val vc = videoCodec ?: return
        val info = MediaCodec.BufferInfo()
        while (true) {
            val outIdx = try {
                vc.dequeueOutputBuffer(info, 15_000L)
            } catch (_: Exception) {
                break
            }
            if (outIdx == MediaCodec.INFO_TRY_AGAIN_LATER) {
                if (!recordingFlag.get() && stopping.get()) {
                    // Keep waiting briefly until EOS buffer arrives
                    continue
                }
            } else if (outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                synchronized(muxerLock) {
                    if (videoTrackIndex < 0) {
                        videoTrackIndex = muxer?.addTrack(vc.outputFormat) ?: -1
                        maybeStartMuxerLocked()
                    }
                }
            } else if (outIdx >= 0) {
                val buf = vc.getOutputBuffer(outIdx)
                val isConfig = (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0
                val isKey = (info.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME) != 0
                if (buf != null && info.size > 0 && !isConfig) {
                    synchronized(muxerLock) {
                        if (muxerStarted && videoTrackIndex >= 0) {
                            if (!waitedVideoKeyFrame) {
                                if (isKey) {
                                    waitedVideoKeyFrame = true
                                    if (baseVideoPtsUs < 0L) baseVideoPtsUs = info.presentationTimeUs
                                }
                            }
                            if (waitedVideoKeyFrame) {
                                var adjPts = (info.presentationTimeUs - baseVideoPtsUs).coerceAtLeast(0L)
                                if (adjPts <= lastVideoPtsUs) {
                                    adjPts = lastVideoPtsUs + 1_000L
                                }
                                info.presentationTimeUs = adjPts
                                lastVideoPtsUs = adjPts
                                buf.position(info.offset)
                                buf.limit(info.offset + info.size)
                                muxer?.writeSampleData(videoTrackIndex, buf, info)
                                bytesWritten.addAndGet(info.size.toLong())
                                if (spec.directCameraSurface) {
                                    videoFrameCount++
                                    val nowMs = SystemClock.elapsedRealtime()
                                    if (nowMs - lastProgressMs >= 450L) {
                                        lastProgressMs = nowMs
                                        val sec = ((SystemClock.elapsedRealtimeNanos() - startTimeNs) / 1_000_000_000L).toInt().coerceAtLeast(0)
                                        onProgress(sec, bytesWritten.get())
                                    }
                                }
                            }
                        }
                    }
                }
                vc.releaseOutputBuffer(outIdx, false)
                if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) break
            }
        }
    }

    private fun audioEncodeLoop() {
        val ar = audioRecord ?: return
        val ac = audioCodec ?: return
        val pcmBuf = ByteArray(4096)
        val info = MediaCodec.BufferInfo()
        var eosQueued = false

        while (true) {
            if (!eosQueued) {
                val inIdx = try { ac.dequeueInputBuffer(10_000L) } catch (_: Exception) { -1 }
                if (inIdx >= 0) {
                    val inBuf = ac.getInputBuffer(inIdx)
                    if (!recordingFlag.get()) {
                        val ptsUs = ((SystemClock.elapsedRealtimeNanos() - startTimeNs) / 1000L).coerceAtLeast(0L)
                        ac.queueInputBuffer(inIdx, 0, 0, ptsUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        eosQueued = true
                    } else if (inBuf != null) {
                        val read = ar.read(pcmBuf, 0, minOf(pcmBuf.size, inBuf.capacity()))
                        if (read > 0) {
                            inBuf.clear()
                            inBuf.put(pcmBuf, 0, read)
                            val ptsUs = ((SystemClock.elapsedRealtimeNanos() - startTimeNs) / 1000L).coerceAtLeast(0L)
                            ac.queueInputBuffer(inIdx, 0, read, ptsUs, 0)
                        } else {
                            ac.queueInputBuffer(inIdx, 0, 0, 0L, 0)
                        }
                    }
                }
            }

            while (true) {
                val outIdx = try { ac.dequeueOutputBuffer(info, 5_000L) } catch (_: Exception) { -1 }
                if (outIdx == MediaCodec.INFO_TRY_AGAIN_LATER) break
                if (outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    synchronized(muxerLock) {
                        if (audioTrackIndex < 0) {
                            audioTrackIndex = muxer?.addTrack(ac.outputFormat) ?: -1
                            maybeStartMuxerLocked()
                        }
                    }
                } else if (outIdx >= 0) {
                    val buf = ac.getOutputBuffer(outIdx)
                    val isConfig = (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0
                    if (buf != null && info.size > 0 && !isConfig) {
                        synchronized(muxerLock) {
                            if (muxerStarted && audioTrackIndex >= 0 && waitedVideoKeyFrame) {
                                if (baseAudioPtsUs < 0L) baseAudioPtsUs = info.presentationTimeUs
                                var adjPts = (info.presentationTimeUs - baseAudioPtsUs).coerceAtLeast(0L)
                                if (adjPts <= lastAudioPtsUs) {
                                    adjPts = lastAudioPtsUs + 1_000L
                                }
                                info.presentationTimeUs = adjPts
                                lastAudioPtsUs = adjPts
                                buf.position(info.offset)
                                buf.limit(info.offset + info.size)
                                muxer?.writeSampleData(audioTrackIndex, buf, info)
                                bytesWritten.addAndGet(info.size.toLong())
                            }
                        }
                    }
                    ac.releaseOutputBuffer(outIdx, false)
                    if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) return
                }
            }
        }
    }

    private fun maybeStartMuxerLocked() {
        if (muxerStarted) return
        if (videoTrackIndex >= 0 && (!recordAudio || audioTrackIndex >= 0)) {
            muxer?.start()
            muxerStarted = true
            try {
                val p = android.os.Bundle().apply { putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0) }
                videoCodec?.setParameters(p)
            } catch (_: Exception) {}
        }
    }

    private fun findMatchingEglConfig(display: EGLDisplay, ctx: android.opengl.EGLContext): EGLConfig? {
        // First prefer a recordable RGBA8888 GLES3 config matching MediaTek MediaCodec Surface expectations
        val recConfigs = arrayOfNulls<EGLConfig>(1)
        val recNum = IntArray(1)
        val recAttrs = intArrayOf(
            EGL14.EGL_RED_SIZE, 8,
            EGL14.EGL_GREEN_SIZE, 8,
            EGL14.EGL_BLUE_SIZE, 8,
            EGL14.EGL_ALPHA_SIZE, 8,
            EGL14.EGL_RENDERABLE_TYPE, 0x0040, // EGL_OPENGL_ES3_BIT_KHR
            0x3142, 1, // EGL_RECORDABLE_ANDROID
            EGL14.EGL_NONE
        )
        if (EGL14.eglChooseConfig(display, recAttrs, 0, recConfigs, 0, 1, recNum, 0) &&
            recNum[0] > 0 && recConfigs[0] != null
        ) {
            return recConfigs[0]
        }
        val cfgId = IntArray(1)
        if (EGL14.eglQueryContext(display, ctx, EGL14.EGL_CONFIG_ID, cfgId, 0)) {
            val configs = arrayOfNulls<EGLConfig>(1)
            val num = IntArray(1)
            if (EGL14.eglChooseConfig(
                    display,
                    intArrayOf(EGL14.EGL_CONFIG_ID, cfgId[0], EGL14.EGL_NONE),
                    0, configs, 0, 1, num, 0
                ) && num[0] > 0 && configs[0] != null
            ) {
                return configs[0]
            }
        }
        return null
    }

    private fun extractVideoThumbnail(uri: Uri): Bitmap? {
        val mmr = MediaMetadataRetriever()
        return try {
            mmr.setDataSource(ctx, uri)
            val raw = mmr.getFrameAtTime(0, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
            if (raw != null) {
                val scale = 256f / maxOf(raw.width, raw.height).coerceAtLeast(1)
                val out = Bitmap.createScaledBitmap(
                    raw,
                    (raw.width * scale).roundToInt().coerceAtLeast(32),
                    (raw.height * scale).roundToInt().coerceAtLeast(32),
                    true
                )
                if (out !== raw) raw.recycle()
                out
            } else null
        } catch (_: Exception) {
            null
        } finally {
            try { mmr.release() } catch (_: Exception) {}
        }
    }

    private fun cleanupOnFailure() {
        recordingFlag.set(false)
        try { videoCodec?.release() } catch (_: Exception) {}
        try { videoInputSurface?.release() } catch (_: Exception) {}
        try { audioRecord?.release() } catch (_: Exception) {}
        try { audioCodec?.release() } catch (_: Exception) {}
        try { muxer?.release() } catch (_: Exception) {}
        try { outputPfd?.close() } catch (_: Exception) {}
        outputUri?.let { try { ctx.contentResolver.delete(it, null, null) } catch (_: Exception) {} }
    }
}
