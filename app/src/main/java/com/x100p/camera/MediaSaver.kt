package com.x100p.camera

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.DngCreator
import android.media.ExifInterface
import android.media.Image
import android.net.Uri
import android.provider.MediaStore
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class SavedPhoto(
    val jpegUri: Uri?,
    val dngUri: Uri?,
    val thumbnail: Bitmap?,
    val summary: String
)

object MediaSaver {
    private const val RELATIVE_DIR = "DCIM/x100p"

    fun timestamp(): String = SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(Date())

    fun saveJpeg(
        ctx: Context,
        bytes: ByteArray,
        baseName: String,
        softwareCropZoom: Float = 1.0f,
        targetLongOverShort: Float? = null,
        forceWidescreen: Boolean = false,
        lut: CubeLut? = null,
        lutIntensity: Float = 1.0f,
        film: FilmStyleParams = FilmStyleParams(),
        watermarkStyle: WatermarkStyle = WatermarkStyle.OFF,
        watermarkMeta: CaptureWatermarkMeta? = null,
        jpegQuality: Int = 96
    ): Pair<Uri?, Bitmap?> {
        val finalBytes = LutProcessor.processJpeg(
            jpegBytes = bytes,
            cropZoom = softwareCropZoom,
            targetLongOverShort = targetLongOverShort,
            forceWidescreen = forceWidescreen,
            lut = lut,
            lutIntensity = lutIntensity,
            film = film,
            watermarkStyle = watermarkStyle,
            watermarkMeta = watermarkMeta,
            cacheDir = ctx.cacheDir,
            jpegQuality = jpegQuality
        )
        val resolver = ctx.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, "$baseName.jpg")
            put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
            put(MediaStore.Images.Media.RELATIVE_PATH, RELATIVE_DIR)
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return null to null
        try {
            resolver.openOutputStream(uri)?.use { out -> out.write(finalBytes) }
            values.clear()
            values.put(MediaStore.Images.Media.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
        } catch (e: Exception) {
            resolver.delete(uri, null, null)
            throw e
        }

        val thumb = decodeThumbnail(finalBytes)
        return uri to thumb
    }

    fun saveDng(
        ctx: Context,
        characteristics: CameraCharacteristics,
        captureResult: CaptureResult,
        rawImage: Image,
        orientationDeg: Int,
        baseName: String
    ): Uri? {
        val resolver = ctx.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, "$baseName.dng")
            put(MediaStore.Images.Media.MIME_TYPE, "image/x-adobe-dng")
            put(MediaStore.Images.Media.RELATIVE_PATH, RELATIVE_DIR)
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return null
        try {
            resolver.openOutputStream(uri)?.use { out ->
                DngCreator(characteristics, captureResult).use { creator ->
                    creator.setOrientation(exifOrientationFromDegrees(orientationDeg))
                    creator.writeImage(out, rawImage)
                }
            }
            values.clear()
            values.put(MediaStore.Images.Media.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
            return uri
        } catch (e: Exception) {
            resolver.delete(uri, null, null)
            throw e
        }
    }

    private fun decodeThumbnail(bytes: ByteArray): Bitmap? = try {
        val opts = BitmapFactory.Options().apply { inSampleSize = 16 }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
    } catch (_: Exception) {
        null
    }

    private fun exifOrientationFromDegrees(deg: Int): Int = when ((deg + 360) % 360) {
        90 -> ExifInterface.ORIENTATION_ROTATE_90
        180 -> ExifInterface.ORIENTATION_ROTATE_180
        270 -> ExifInterface.ORIENTATION_ROTATE_270
        else -> ExifInterface.ORIENTATION_NORMAL
    }
}
