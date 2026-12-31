package com.x100p.camera

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.media.ExifInterface
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Multi-threaded image grading & finishing processor for captured JPEGs:
 *  - Center-crop for software zoom & aspect ratios (4:3, 1:1, 16:9, Full, and widescreen 2.39:1 / XPAN 65:24)
 *  - Trilinear 3D LUT lookup + Warmth + S-curve Contrast + Monochrome + Vignette + 35mm Film Grain
 *  - Physical highlight halation / Black Pro-Mist soft bloom
 *  - High-resolution EXIF Watermark / Film Frame compositing
 *  - Core EXIF tag preservation
 */
object LutProcessor {
    private val pool = Executors.newFixedThreadPool(
        Runtime.getRuntime().availableProcessors().coerceIn(2, 6)
    )

    private val EXIF_TAGS_TO_COPY = arrayOf(
        ExifInterface.TAG_DATETIME,
        ExifInterface.TAG_DATETIME_ORIGINAL,
        ExifInterface.TAG_DATETIME_DIGITIZED,
        ExifInterface.TAG_SUBSEC_TIME,
        ExifInterface.TAG_SUBSEC_TIME_ORIGINAL,
        ExifInterface.TAG_MAKE,
        ExifInterface.TAG_MODEL,
        ExifInterface.TAG_EXPOSURE_TIME,
        ExifInterface.TAG_F_NUMBER,
        ExifInterface.TAG_ISO_SPEED_RATINGS,
        ExifInterface.TAG_FOCAL_LENGTH,
        ExifInterface.TAG_FOCAL_LENGTH_IN_35MM_FILM,
        ExifInterface.TAG_WHITE_BALANCE,
        ExifInterface.TAG_FLASH,
        ExifInterface.TAG_GPS_LATITUDE,
        ExifInterface.TAG_GPS_LATITUDE_REF,
        ExifInterface.TAG_GPS_LONGITUDE,
        ExifInterface.TAG_GPS_LONGITUDE_REF
    )

    fun processJpeg(
        jpegBytes: ByteArray,
        cropZoom: Float,
        targetLongOverShort: Float?,
        forceWidescreen: Boolean = false,
        lut: CubeLut?,
        lutIntensity: Float,
        film: FilmStyleParams = FilmStyleParams(),
        watermarkStyle: WatermarkStyle = WatermarkStyle.OFF,
        watermarkMeta: CaptureWatermarkMeta? = null,
        cacheDir: File,
        jpegQuality: Int = 96
    ): ByteArray {
        val needZoomCrop = cropZoom > 1.01f
        val needAspectCrop = targetLongOverShort != null
        val needLut = lut != null && lutIntensity > 0.005f
        val needFilm = !film.isIdentity
        val needWatermark = watermarkStyle != WatermarkStyle.OFF && watermarkMeta != null
        if (!needZoomCrop && !needAspectCrop && !needLut && !needFilm && !needWatermark) {
            return jpegBytes
        }

        val decoded = BitmapFactory.decodeByteArray(jpegBytes, 0, jpegBytes.size) ?: return jpegBytes
        var working = decoded
        try {
            // 1. Zoom & Aspect Ratio WYSIWYG crop
            if (needZoomCrop || needAspectCrop) {
                val w = working.width
                val h = working.height
                val z = cropZoom.coerceAtLeast(1.0f)
                var fw = w / z
                var fh = h / z
                if (targetLongOverShort != null) {
                    if (targetLongOverShort <= 1.01f) {
                        val side = min(fw, fh)
                        fw = side
                        fh = side
                    } else if (forceWidescreen) {
                        // XPAN (65:24) & Anamorphic (2.39:1) always shoot horizontal widescreen panorama
                        fh = (fw / targetLongOverShort).coerceAtMost(fh)
                        fw = (fh * targetLongOverShort).coerceAtMost(fw)
                    } else if (fh >= fw) {
                        // Portrait image
                        fw = (fh / targetLongOverShort).coerceAtMost(fw)
                        fh = (fw * targetLongOverShort).coerceAtMost(fh)
                    } else {
                        // Landscape image
                        fh = (fw / targetLongOverShort).coerceAtMost(fh)
                        fw = (fh * targetLongOverShort).coerceAtMost(fw)
                    }
                }
                val cw = fw.roundToInt().coerceIn(64, w)
                val ch = fh.roundToInt().coerceIn(64, h)
                if (cw < w || ch < h) {
                    val left = (w - cw) / 2
                    val top = (h - ch) / 2
                    val cropped = Bitmap.createBitmap(working, left, top, cw, ch)
                    if (cropped !== working) {
                        working.recycle()
                        working = cropped
                    }
                }
            }

            // 2. Fused multi-threaded 3D LUT + Warmth + Contrast + Monochrome + Vignette + Film Grain
            if (needLut || needFilm) {
                val mutable = if (working.isMutable && working.config == Bitmap.Config.ARGB_8888) {
                    working
                } else {
                    val copy = working.copy(Bitmap.Config.ARGB_8888, true)
                    working.recycle()
                    working = copy
                    copy
                }
                applyGradingAndFilmInPlace(
                    bitmap = mutable,
                    lut = if (needLut) lut else null,
                    lutIntensity = lutIntensity.coerceIn(0f, 1f),
                    film = film
                )

                // 3. Black Pro-Mist / Soft Highlight Halation bloom pass
                if (film.mist > 0.01f) {
                    applyProMistBloomInPlace(mutable, film.mist.coerceIn(0f, 1f))
                }
            }

            // 4. Optional EXIF Watermark / Film Frame
            if (needWatermark && watermarkMeta != null) {
                val framed = WatermarkRenderer.render(working, watermarkStyle, watermarkMeta)
                if (framed !== working) {
                    working.recycle()
                    working = framed
                }
            }

            val bos = ByteArrayOutputStream()
            working.compress(Bitmap.CompressFormat.JPEG, jpegQuality.coerceIn(85, 100), bos)
            val gradedBytes = bos.toByteArray()
            return copyExif(jpegBytes, gradedBytes, cacheDir)
        } finally {
            if (!working.isRecycled) working.recycle()
        }
    }

    private fun applyGradingAndFilmInPlace(
        bitmap: Bitmap,
        lut: CubeLut?,
        lutIntensity: Float,
        film: FilmStyleParams
    ) {
        val w = bitmap.width
        val h = bitmap.height
        val pixels = IntArray(w * h)
        bitmap.getPixels(pixels, 0, w, 0, 0, w, h)

        val hasLut = lut != null && lutIntensity > 0.005f
        val size = lut?.size ?: 0
        val maxIdx = size - 1
        val lutData = lut?.rgbData
        val dMinR = lut?.domainMin?.get(0) ?: 0f
        val dMinG = lut?.domainMin?.get(1) ?: 0f
        val dMinB = lut?.domainMin?.get(2) ?: 0f
        val invSpanR = if (lut != null) 1f / (lut.domainMax[0] - dMinR).coerceAtLeast(0.0001f) else 1f
        val invSpanG = if (lut != null) 1f / (lut.domainMax[1] - dMinG).coerceAtLeast(0.0001f) else 1f
        val invSpanB = if (lut != null) 1f / (lut.domainMax[2] - dMinB).coerceAtLeast(0.0001f) else 1f
        val inv255 = 1f / 255f
        val invAlpha = 1f - lutIntensity
        val strideG = size * 3
        val strideB = size * size * 3

        val warmth = film.warmth
        val hasWarmth = abs(warmth) > 0.005f
        val rWarmGain = 1f + warmth * 0.24f
        val gWarmGain = 1f + warmth * 0.03f
        val bWarmGain = 1f - warmth * 0.24f

        val contrast = film.contrast
        val hasContrast = abs(contrast) > 0.005f
        val contrastSlope = 1f + contrast * 1.15f

        val mono = film.monochrome
        val vigAmt = film.vignette
        val hasVig = vigAmt > 0.005f
        val grainAmt = film.grain
        val hasGrain = grainAmt > 0.005f
        // Soft black-lift characteristic of Pro-Mist filters
        val mistLift = film.mist * 0.035f

        val invHalfW = 2f / w.coerceAtLeast(1).toFloat()
        val invHalfH = 2f / h.coerceAtLeast(1).toFloat()
        val seedBase = (System.nanoTime() and 0x7FFFFF).toInt()

        val workers = 4
        val rowsPerWorker = (h + workers - 1) / workers
        val latch = CountDownLatch(workers)

        for (t in 0 until workers) {
            val yStart = t * rowsPerWorker
            val yEnd = ((t + 1) * rowsPerWorker).coerceAtMost(h)
            pool.execute {
                try {
                    var y = yStart
                    while (y < yEnd) {
                        val ny = y * invHalfH - 1f
                        val ny2 = ny * ny
                        val rowOff = y * w
                        // Film grain sampled on ~1.5px clusters so grain looks organic on 12.5MP photos
                        val gy = y shr 1
                        var x = 0
                        while (x < w) {
                            val idx = rowOff + x
                            val px = pixels[idx]
                            var r = ((px ushr 16) and 0xFF) * inv255
                            var g = ((px ushr 8) and 0xFF) * inv255
                            var b = (px and 0xFF) * inv255

                            // 1. White balance warmth shift
                            if (hasWarmth) {
                                r = (r * rWarmGain).coerceIn(0f, 1f)
                                g = (g * gWarmGain).coerceIn(0f, 1f)
                                b = (b * bWarmGain).coerceIn(0f, 1f)
                            }

                            // 2. 3D LUT trilinear interpolation
                            if (hasLut && lutData != null) {
                                var nr = (r - dMinR) * invSpanR
                                if (nr < 0f) nr = 0f else if (nr > 1f) nr = 1f
                                var ng = (g - dMinG) * invSpanG
                                if (ng < 0f) ng = 0f else if (ng > 1f) ng = 1f
                                var nb = (b - dMinB) * invSpanB
                                if (nb < 0f) nb = 0f else if (nb > 1f) nb = 1f

                                val fr = nr * maxIdx
                                val fg = ng * maxIdx
                                val fb = nb * maxIdx

                                val ri0 = fr.toInt()
                                val gi0 = fg.toInt()
                                val bi0 = fb.toInt()
                                val ri1 = if (ri0 < maxIdx) ri0 + 1 else maxIdx
                                val gi1 = if (gi0 < maxIdx) gi0 + 1 else maxIdx
                                val bi1 = if (bi0 < maxIdx) bi0 + 1 else maxIdx

                                val dr = fr - ri0
                                val dg = fg - gi0
                                val db = fb - bi0

                                val b0Off = bi0 * strideB
                                val b1Off = bi1 * strideB
                                val g0Off = gi0 * strideG
                                val g1Off = gi1 * strideG
                                val r0Off = ri0 * 3
                                val r1Off = ri1 * 3

                                val c000 = b0Off + g0Off + r0Off
                                val c100 = b0Off + g0Off + r1Off
                                val c010 = b0Off + g1Off + r0Off
                                val c110 = b0Off + g1Off + r1Off
                                val c001 = b1Off + g0Off + r0Off
                                val c101 = b1Off + g0Off + r1Off
                                val c011 = b1Off + g1Off + r0Off
                                val c111 = b1Off + g1Off + r1Off

                                val lr00 = lutData[c000] + (lutData[c100] - lutData[c000]) * dr
                                val lr10 = lutData[c010] + (lutData[c110] - lutData[c010]) * dr
                                val lr01 = lutData[c001] + (lutData[c101] - lutData[c001]) * dr
                                val lr11 = lutData[c011] + (lutData[c111] - lutData[c011]) * dr
                                val gr = (lr00 + (lr10 - lr00) * dg) + ((lr01 + (lr11 - lr01) * dg) - (lr00 + (lr10 - lr00) * dg)) * db

                                val lg00 = lutData[c000 + 1] + (lutData[c100 + 1] - lutData[c000 + 1]) * dr
                                val lg10 = lutData[c010 + 1] + (lutData[c110 + 1] - lutData[c010 + 1]) * dr
                                val lg01 = lutData[c001 + 1] + (lutData[c101 + 1] - lutData[c001 + 1]) * dr
                                val lg11 = lutData[c011 + 1] + (lutData[c111 + 1] - lutData[c011 + 1]) * dr
                                val gg = (lg00 + (lg10 - lg00) * dg) + ((lg01 + (lg11 - lg01) * dg) - (lg00 + (lg10 - lg00) * dg)) * db

                                val lb00 = lutData[c000 + 2] + (lutData[c100 + 2] - lutData[c000 + 2]) * dr
                                val lb10 = lutData[c010 + 2] + (lutData[c110 + 2] - lutData[c010 + 2]) * dr
                                val lb01 = lutData[c001 + 2] + (lutData[c101 + 2] - lutData[c001 + 2]) * dr
                                val lb11 = lutData[c011 + 2] + (lutData[c111 + 2] - lutData[c011 + 2]) * dr
                                val gb = (lb00 + (lb10 - lb00) * dg) + ((lb01 + (lb11 - lb01) * dg) - (lb00 + (lb10 - lb00) * dg)) * db

                                r = r * invAlpha + gr * lutIntensity
                                g = g * invAlpha + gg * lutIntensity
                                b = b * invAlpha + gb * lutIntensity
                            }

                            // 3. Monochrome (Harcourt / Leica B&W silver-rich panchromatic weights)
                            if (mono) {
                                val lum = 0.28f * r + 0.60f * g + 0.12f * b
                                r = lum; g = lum; b = lum
                            }

                            // 4. Micro-contrast S-curve + Mist subtle shadow lift
                            if (hasContrast || mistLift > 0.001f) {
                                r = ((r - 0.5f) * contrastSlope + 0.5f + mistLift * (1f - r)).coerceIn(0f, 1f)
                                g = ((g - 0.5f) * contrastSlope + 0.5f + mistLift * (1f - g)).coerceIn(0f, 1f)
                                b = ((b - 0.5f) * contrastSlope + 0.5f + mistLift * (1f - b)).coerceIn(0f, 1f)
                            }

                            // 5. Optical Vignette
                            if (hasVig) {
                                val nx = x * invHalfW - 1f
                                val r2 = (nx * nx + ny2) * 0.5f // 0 at center, 1 at corners
                                val t = ((r2 - 0.08f) / 0.95f).coerceIn(0f, 1f)
                                val smooth = t * t * (3f - 2f * t)
                                val vig = 1f - vigAmt * 0.65f * smooth
                                r *= vig; g *= vig; b *= vig
                            }

                            // 6. Organic 35mm Film Grain (strongest in midtones, gentle in deep shadows & highlights)
                            if (hasGrain) {
                                val gx = x shr 1
                                var hash = (gx * 374761393) xor (gy * 668265263) xor seedBase
                                hash = (hash xor (hash ushr 13)) * 1274126177
                                val noise = ((hash xor (hash ushr 16)) and 0xFFFF) / 32767.5f - 1f // -1..+1
                                val luma = 0.299f * r + 0.587f * g + 0.114f * b
                                val midWeight = 0.30f + 0.70f * (1f - abs(2f * luma - 1f))
                                val delta = noise * grainAmt * 0.115f * midWeight
                                r += delta; g += delta; b += delta
                            }

                            val ir = ((r * 255f + 0.5f).toInt()).coerceIn(0, 255)
                            val ig = ((g * 255f + 0.5f).toInt()).coerceIn(0, 255)
                            val ib = ((b * 255f + 0.5f).toInt()).coerceIn(0, 255)
                            pixels[idx] = (0xFF shl 24) or (ir shl 16) or (ig shl 8) or ib
                            x++
                        }
                        y++
                    }
                } finally {
                    latch.countDown()
                }
            }
        }
        latch.await()
        bitmap.setPixels(pixels, 0, w, 0, 0, w, h)
    }

    /**
     * Fast physical Black Pro-Mist highlight halation bloom:
     * Downsamples to 1/10 resolution, extracts bright highlights, runs 2-pass separable wide blur,
     * and screen-blends back onto the full-resolution bitmap via hardware/bilinear Canvas Paint.
     */
    private fun applyProMistBloomInPlace(bitmap: Bitmap, mistStrength: Float) {
        val w = bitmap.width
        val h = bitmap.height
        val sw = (w / 10).coerceAtLeast(64)
        val sh = (h / 10).coerceAtLeast(64)

        val small = Bitmap.createScaledBitmap(bitmap, sw, sh, true)
        val spx = IntArray(sw * sh)
        small.getPixels(spx, 0, sw, 0, 0, sw, sh)

        // Extract bright highlight energy (> 54% luma) with warm-white halation roll-off
        for (i in spx.indices) {
            val c = spx[i]
            val r = (c ushr 16) and 0xFF
            val g = (c ushr 8) and 0xFF
            val b = c and 0xFF
            val mx = maxOf(r, g, b)
            if (mx <= 138) {
                spx[i] = 0xFF000000.toInt()
            } else {
                val k = ((mx - 138) / 117f).coerceIn(0f, 1f)
                val gain = k * k * mistStrength * 0.72f
                val br = (r * gain * 1.04f).roundToInt().coerceIn(0, 255)
                val bg = (g * gain * 1.00f).roundToInt().coerceIn(0, 255)
                val bb = (b * gain * 0.96f).roundToInt().coerceIn(0, 255)
                spx[i] = (0xFF shl 24) or (br shl 16) or (bg shl 8) or bb
            }
        }

        val radius = (min(sw, sh) * 0.045f).roundToInt().coerceIn(3, 18)
        val tmp = IntArray(sw * sh)
        // 2 passes of separable box blur approximate a silky wide Gaussian glow
        boxBlurSeparable(spx, tmp, sw, sh, radius)
        boxBlurSeparable(spx, tmp, sw, sh, radius)

        val glowBmp = if (small.isMutable) {
            small.setPixels(spx, 0, sw, 0, 0, sw, sh)
            small
        } else {
            small.recycle()
            Bitmap.createBitmap(spx, sw, sh, Bitmap.Config.ARGB_8888)
        }

        try {
            val canvas = Canvas(bitmap)
            val screenPaint = Paint(Paint.FILTER_BITMAP_FLAG).apply {
                xfermode = android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.SCREEN)
            }
            canvas.drawBitmap(
                glowBmp,
                null,
                android.graphics.Rect(0, 0, w, h),
                screenPaint
            )
        } finally {
            if (!glowBmp.isRecycled) glowBmp.recycle()
        }
    }

    private fun boxBlurSeparable(srcDst: IntArray, tmp: IntArray, w: Int, h: Int, radius: Int) {
        val div = 2 * radius + 1
        // Horizontal pass -> tmp
        for (y in 0 until h) {
            val row = y * w
            var sr = 0; var sg = 0; var sb = 0
            for (k in -radius..radius) {
                val c = srcDst[row + k.coerceIn(0, w - 1)]
                sr += (c ushr 16) and 0xFF
                sg += (c ushr 8) and 0xFF
                sb += c and 0xFF
            }
            for (x in 0 until w) {
                tmp[row + x] = (0xFF shl 24) or ((sr / div) shl 16) or ((sg / div) shl 8) or (sb / div)
                val outC = srcDst[row + (x - radius).coerceAtLeast(0)]
                val inC = srcDst[row + (x + radius + 1).coerceAtMost(w - 1)]
                sr += ((inC ushr 16) and 0xFF) - ((outC ushr 16) and 0xFF)
                sg += ((inC ushr 8) and 0xFF) - ((outC ushr 8) and 0xFF)
                sb += (inC and 0xFF) - (outC and 0xFF)
            }
        }
        // Vertical pass -> srcDst
        for (x in 0 until w) {
            var sr = 0; var sg = 0; var sb = 0
            for (k in -radius..radius) {
                val c = tmp[k.coerceIn(0, h - 1) * w + x]
                sr += (c ushr 16) and 0xFF
                sg += (c ushr 8) and 0xFF
                sb += c and 0xFF
            }
            for (y in 0 until h) {
                srcDst[y * w + x] = (0xFF shl 24) or ((sr / div) shl 16) or ((sg / div) shl 8) or (sb / div)
                val outC = tmp[(y - radius).coerceAtLeast(0) * w + x]
                val inC = tmp[(y + radius + 1).coerceAtMost(h - 1) * w + x]
                sr += ((inC ushr 16) and 0xFF) - ((outC ushr 16) and 0xFF)
                sg += ((inC ushr 8) and 0xFF) - ((outC ushr 8) and 0xFF)
                sb += (inC and 0xFF) - (outC and 0xFF)
            }
        }
    }

    private fun copyExif(srcBytes: ByteArray, dstBytes: ByteArray, cacheDir: File): ByteArray {
        val tmp = File(cacheDir, "exif_${System.nanoTime()}.jpg")
        return try {
            val srcExif = ExifInterface(ByteArrayInputStream(srcBytes))
            tmp.writeBytes(dstBytes)
            val dstExif = ExifInterface(tmp.absolutePath)
            for (tag in EXIF_TAGS_TO_COPY) {
                srcExif.getAttribute(tag)?.let { dstExif.setAttribute(tag, it) }
            }
            dstExif.saveAttributes()
            tmp.readBytes()
        } catch (_: Exception) {
            dstBytes
        } finally {
            tmp.delete()
        }
    }
}
