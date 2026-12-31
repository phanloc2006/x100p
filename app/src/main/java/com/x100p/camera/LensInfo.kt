package com.x100p.camera

import android.content.Context
import android.graphics.ImageFormat
import android.graphics.Rect
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.util.Range
import android.util.Rational
import android.util.Size
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

data class LensInfo(
    val logicalId: String,
    val physicalId: String?,
    val label: String,
    val shortName: String,
    val focalMm: Float,
    val focal35mm: Int,
    val baseZoomFactor: Float,
    val aperture: Float,
    val isFront: Boolean,
    val sensorOrientation: Int,
    val activeArray: Rect,
    val previewSize: Size,
    val jpegSize: Size,
    val rawSize: Size?,
    val minFocusDistance: Float,
    val isoRange: Range<Int>,
    val exposureTimeRange: Range<Long>,
    val aeCompRange: Range<Int>,
    val aeCompStep: Rational,
    val maxZoom: Float,
    val supportsOis: Boolean,
    val oisAlwaysOn: Boolean,
    val supportsFlash: Boolean,
    val supportsAf: Boolean,
    val supportsNaturalPipeline: Boolean,
    val useSoftwareZoom: Boolean,
    val rearLogicalId: String?,
    val videoPreviewSize: Size,
    val video1080Size: Size,
    val supportedFpsRanges: List<Range<Int>>,
    val logicalFpsRanges: List<Range<Int>>,
    val logicalZoomRange: Range<Float>?,
    val supportsVideoEis: Boolean,
    val supportsPreviewStab: Boolean,
    val supports4k60: Boolean,
    val highSpeedCameraId: String? = null,
    val highSpeedVideoSize: Size? = null,
    val highSpeedFpsRange: Range<Int>? = null,
    val characteristics: CameraCharacteristics
) {
    val idKey: String get() = "${logicalId}_${physicalId ?: "direct"}"
    val supportsRaw: Boolean get() = rawSize != null
    val supportsHighSpeed60: Boolean get() = highSpeedVideoSize != null && highSpeedFpsRange != null
    val supports60Fps: Boolean get() = supports4k60 || supportsHighSpeed60
}

object LensDiscovery {
    private const val FULL_FRAME_DIAG_MM = 43.267

    fun discover(ctx: Context): List<LensInfo> {
        val mgr = ctx.getSystemService(Context.CAMERA_SERVICE) as CameraManager
        val rearLenses = mutableListOf<LensInfo>()
        var frontLens: LensInfo? = null

        val ids = mgr.cameraIdList
        var rearLogicalId: String? = null
        var rearLogicalFpsRanges: List<Range<Int>> = emptyList()
        var rearLogicalZoomRange: Range<Float>? = null
        for (id in ids) {
            val c = mgr.getCameraCharacteristics(id)
            val facing = c.get(CameraCharacteristics.LENS_FACING)
            if (facing == CameraCharacteristics.LENS_FACING_BACK && rearLogicalId == null) {
                rearLogicalId = id
                rearLogicalFpsRanges = c.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES)?.toList().orEmpty()
                rearLogicalZoomRange = c.get(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE)
                val phys = c.physicalCameraIds
                if (phys.isNotEmpty()) {
                    for (pid in phys) {
                        try {
                            val pc = mgr.getCameraCharacteristics(pid)
                            buildLens(id, pid, pc, isFront = false, rearLogicalId = id, logicalFps = rearLogicalFpsRanges, logicalZoom = rearLogicalZoomRange)?.let { rearLenses += it }
                        } catch (_: Exception) {}
                    }
                } else {
                    buildLens(id, null, c, isFront = false, rearLogicalId = id, logicalFps = rearLogicalFpsRanges, logicalZoom = rearLogicalZoomRange)?.let { rearLenses += it }
                }
            } else if (facing == CameraCharacteristics.LENS_FACING_FRONT && frontLens == null) {
                frontLens = buildLens(id, null, c, isFront = true, rearLogicalId = null, logicalFps = emptyList(), logicalZoom = null)
            }
        }

        // Sort rear lenses wide -> main -> tele by 35mm equivalent focal length
        rearLenses.sortBy { it.focal35mm }

        // Assign clean Vietnamese photography labels & verified X100 Pro open strategy:
        // - Main (ID 2) & Tele (ID 3): direct open supports native hardware ISP CONTROL_ZOOM_RATIO + RAW.
        // - Ultra-wide (ID 4): must open via logical 0 + setPhysicalCameraId (direct open yields black frames),
        //   so UW uses zero-latency GL preview crop + JPEG center-crop when zoomed.
        val mainLensRaw = rearLenses.minByOrNull { abs(it.focal35mm - 24) }
        val mainFocal = mainLensRaw?.focal35mm ?: 23
        val mainHsId = mainLensRaw?.physicalId ?: mainLensRaw?.logicalId
        val mainHsSize = mainLensRaw?.highSpeedVideoSize
        val mainHsRange = mainLensRaw?.highSpeedFpsRange
        val labeledRear = rearLenses.map { lens ->
            val ratio = lens.focal35mm.toFloat() / mainFocal.toFloat()
            val (label, shortName) = when {
                ratio < 0.8f -> "0.6x" to "Góc rộng ${lens.focal35mm}mm"
                ratio <= 1.3f -> "1x" to "Chính ${lens.focal35mm}mm"
                else -> {
                    val nice = ((ratio * 10f).roundToInt() / 10f)
                    val txt = if (nice == nice.toInt().toFloat()) "${nice.toInt()}x" else "${nice}x"
                    txt to "Tele ${lens.focal35mm}mm"
                }
            }
            val isUltraWide = ratio < 0.8f
            val logicalHas60 = rearLogicalFpsRanges.any { it.upper >= 60 }
            // Ultra-wide (0.6x) cannot run 4K60; Main (1x) & Tele (4.3x) run 4K60 via Main High-Speed sensor!
            val can4k60 = !isUltraWide && (mainHsSize != null || logicalHas60 || lens.supportedFpsRanges.any { it.upper >= 60 })
            if (!isUltraWide && lens.physicalId != null) {
                // Open physical Main/Tele directly in Photo mode so hardware ISP zoom + RAW work natively
                lens.copy(
                    logicalId = lens.physicalId,
                    physicalId = null,
                    label = label,
                    shortName = shortName,
                    baseZoomFactor = ratio,
                    useSoftwareZoom = false,
                    supports4k60 = can4k60,
                    highSpeedCameraId = if (can4k60) mainHsId else null,
                    highSpeedVideoSize = if (can4k60) (lens.highSpeedVideoSize ?: mainHsSize) else null,
                    highSpeedFpsRange = if (can4k60) (lens.highSpeedFpsRange ?: mainHsRange) else null
                )
            } else {
                lens.copy(
                    label = label,
                    shortName = shortName,
                    baseZoomFactor = ratio,
                    useSoftwareZoom = lens.physicalId != null,
                    maxZoom = if (lens.physicalId != null) 4.0f else lens.maxZoom,
                    supports4k60 = can4k60,
                    highSpeedCameraId = null,
                    highSpeedVideoSize = null,
                    highSpeedFpsRange = null
                )
            }
        }

        val result = mutableListOf<LensInfo>()
        result.addAll(labeledRear)
        frontLens?.let { result.add(it.copy(label = "Trước", shortName = "Selfie ${it.focal35mm}mm")) }
        return result
    }

    private fun buildLens(
        logicalId: String,
        physicalId: String?,
        c: CameraCharacteristics,
        isFront: Boolean,
        rearLogicalId: String?,
        logicalFps: List<Range<Int>>,
        logicalZoom: Range<Float>?
    ): LensInfo? {
        val map = c.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP) ?: return null
        val jpegSizes = map.getOutputSizes(ImageFormat.JPEG)?.toList().orEmpty()
        val privSizes = map.getOutputSizes(SurfaceTexture::class.java)?.toList().orEmpty()
        if (jpegSizes.isEmpty() || privSizes.isEmpty()) return null

        val jpegSize = jpegSizes.maxBy { it.width.toLong() * it.height }
        val previewSize = privSizes
            .filter { it.width * 3 == it.height * 4 && it.width in 960..1920 }
            .minByOrNull { abs(it.width - 1440) }
            ?: privSizes.filter { it.width <= 1920 }.maxByOrNull { it.width.toLong() * it.height }
            ?: privSizes.first()

        // Exact 3840x2160 (60fps capable!) for 4K video and 1920x1080 for FHD video
        val videoPreviewSize = privSizes.firstOrNull { it.width == 3840 && it.height == 2160 }
            ?: privSizes
                .filter { it.width in 1920..3840 && it.height in 1080..2160 }
                .maxByOrNull { it.width.toLong() * it.height }
            ?: previewSize

        val video1080Size = privSizes.firstOrNull { it.width == 1920 && it.height == 1080 }
            ?: privSizes.filter { it.width <= 1920 && it.height <= 1088 }.maxByOrNull { it.width.toLong() * it.height }
            ?: previewSize

        val fpsRanges = c.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES)?.toList().orEmpty()
        // Query standard public Camera2 High-Speed Video Configurations (e.g. 3840x2160 @ [120,120] on Main IMX989)
        var hsSize: Size? = null
        var hsRange: Range<Int>? = null
        try {
            val hsSizes = map.highSpeedVideoSizes?.toList().orEmpty()
            val pickSize = hsSizes.firstOrNull { it.width == 3840 && it.height == 2160 }
                ?: hsSizes.firstOrNull { it.width == 1920 && it.height == 1080 }
            if (pickSize != null) {
                val ranges = map.getHighSpeedVideoFpsRangesFor(pickSize)?.toList().orEmpty()
                val pickRange = ranges.firstOrNull { it.lower == 120 && it.upper == 120 }
                    ?: ranges.firstOrNull { it.lower >= 60 && it.upper == it.lower }
                    ?: ranges.firstOrNull { it.upper >= 120 }
                if (pickRange != null) {
                    hsSize = pickSize
                    hsRange = pickRange
                }
            }
        } catch (_: Exception) {}
        val stabModes = c.get(CameraCharacteristics.CONTROL_AVAILABLE_VIDEO_STABILIZATION_MODES)?.toList().orEmpty()
        val supportsVideoEis = stabModes.contains(CameraCharacteristics.CONTROL_VIDEO_STABILIZATION_MODE_ON)
        val supportsPreviewStab = stabModes.contains(2) // CONTROL_VIDEO_STABILIZATION_MODE_PREVIEW_STABILIZATION (API 33)

        val caps = c.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES) ?: IntArray(0)
        val hasRawCap = caps.contains(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_RAW)
        val rawSize = if (hasRawCap && !isFront) {
            map.getOutputSizes(ImageFormat.RAW_SENSOR)?.maxByOrNull { it.width.toLong() * it.height }
        } else null

        val focalMm = c.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.firstOrNull() ?: 4.0f
        val physSize = c.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE)
        val focal35mm = if (physSize != null && physSize.width > 0f && physSize.height > 0f) {
            val diag = hypot(physSize.width.toDouble(), physSize.height.toDouble())
            (focalMm * FULL_FRAME_DIAG_MM / diag).roundToInt()
        } else 24

        val aperture = c.get(CameraCharacteristics.LENS_INFO_AVAILABLE_APERTURES)?.firstOrNull() ?: 2.0f
        val sensorOrientation = c.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: if (isFront) 270 else 90
        val activeArray = c.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE) ?: Rect(0, 0, jpegSize.width, jpegSize.height)
        val minFocus = c.get(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE) ?: 0f
        val isoRange = c.get(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE) ?: Range(50, 3200)
        val expRange = c.get(CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE) ?: Range(100_000L, 1_000_000_000L)
        val aeCompRange = c.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_RANGE) ?: Range(0, 0)
        val aeCompStep = c.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_STEP) ?: Rational(1, 10)
        val zoomRange = c.get(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE)
        val maxZoom = (zoomRange?.upper ?: c.get(CameraCharacteristics.SCALER_AVAILABLE_MAX_DIGITAL_ZOOM) ?: 4f)
            .coerceIn(1f, 15f)

        val oisModes = c.get(CameraCharacteristics.LENS_INFO_AVAILABLE_OPTICAL_STABILIZATION)?.toList().orEmpty()
        val supportsOis = oisModes.contains(CameraCharacteristics.LENS_OPTICAL_STABILIZATION_MODE_ON)
        val oisAlwaysOn = supportsOis && !oisModes.contains(CameraCharacteristics.LENS_OPTICAL_STABILIZATION_MODE_OFF)

        val flashAvailable = (c.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true) && !isFront
        val afModes = c.get(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES)?.toList().orEmpty()
        val supportsAf = !isFront && minFocus > 0f &&
            (afModes.contains(CameraCharacteristics.CONTROL_AF_MODE_AUTO) ||
                afModes.contains(CameraCharacteristics.CONTROL_AF_MODE_CONTINUOUS_PICTURE))

        val edgeModes = c.get(CameraCharacteristics.EDGE_AVAILABLE_EDGE_MODES)?.toList().orEmpty()
        val nrModes = c.get(CameraCharacteristics.NOISE_REDUCTION_AVAILABLE_NOISE_REDUCTION_MODES)?.toList().orEmpty()
        val supportsNatural = edgeModes.contains(CameraCharacteristics.EDGE_MODE_OFF) &&
            nrModes.contains(CameraCharacteristics.NOISE_REDUCTION_MODE_MINIMAL)

        return LensInfo(
            logicalId = logicalId,
            physicalId = physicalId,
            label = "${focal35mm}mm",
            shortName = "${focal35mm}mm",
            focalMm = focalMm,
            focal35mm = focal35mm,
            baseZoomFactor = 1.0f,
            aperture = aperture,
            isFront = isFront,
            sensorOrientation = sensorOrientation,
            activeArray = activeArray,
            previewSize = previewSize,
            jpegSize = jpegSize,
            rawSize = rawSize,
            minFocusDistance = minFocus,
            isoRange = isoRange,
            exposureTimeRange = expRange,
            aeCompRange = aeCompRange,
            aeCompStep = aeCompStep,
            maxZoom = maxZoom,
            supportsOis = supportsOis,
            oisAlwaysOn = oisAlwaysOn,
            supportsFlash = flashAvailable,
            supportsAf = supportsAf,
            supportsNaturalPipeline = supportsNatural,
            useSoftwareZoom = false,
            rearLogicalId = rearLogicalId,
            videoPreviewSize = videoPreviewSize,
            video1080Size = video1080Size,
            supportedFpsRanges = fpsRanges,
            logicalFpsRanges = logicalFps,
            logicalZoomRange = logicalZoom,
            supportsVideoEis = supportsVideoEis,
            supportsPreviewStab = supportsPreviewStab,
            supports4k60 = !isFront && (logicalFps.any { it.upper >= 60 } || fpsRanges.any { it.upper >= 60 }),
            highSpeedVideoSize = hsSize,
            highSpeedFpsRange = hsRange,
            characteristics = c
        )
    }
}
