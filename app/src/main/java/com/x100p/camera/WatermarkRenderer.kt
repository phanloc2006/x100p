package com.x100p.camera

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.min
import kotlin.math.roundToInt

data class CaptureWatermarkMeta(
    val focal35mm: Int,
    val aperture: Float,
    val exposureNs: Long,
    val iso: Int,
    val styleTag: String? = null,
    val timestampMs: Long = System.currentTimeMillis()
)

/**
 * High-resolution EXIF Watermark & Film Frame compositor for 12.5MP+ output bitmaps.
 * Supports:
 *  - LEICA_WHITE: Classic crisp white gallery bar (Xiaomi Leica / vivo ZEISS style)
 *  - DARK_STUDIO: Sleek charcoal studio bar (Hasselblad Master dark style)
 *  - FILM_BORDER: 4-sided black 35mm analog scan frame with glowing amber DX edge imprint
 */
object WatermarkRenderer {

    fun render(src: Bitmap, style: WatermarkStyle, meta: CaptureWatermarkMeta): Bitmap {
        if (style == WatermarkStyle.OFF) return src
        return when (style) {
            WatermarkStyle.LEICA_WHITE -> renderBottomBar(src, meta, darkTheme = false)
            WatermarkStyle.DARK_STUDIO -> renderBottomBar(src, meta, darkTheme = true)
            WatermarkStyle.FILM_BORDER -> renderFilmBorder(src, meta)
            WatermarkStyle.OFF -> src
        }
    }

    private fun renderBottomBar(src: Bitmap, meta: CaptureWatermarkMeta, darkTheme: Boolean): Bitmap {
        val w = src.width
        val h = src.height
        val shortEdge = min(w, h).toFloat()
        val barH = (shortEdge * 0.112f).roundToInt().coerceAtLeast(96)
        val out = Bitmap.createBitmap(w, h + barH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)

        val bgColor = if (darkTheme) 0xFF0E1014.toInt() else Color.WHITE
        val primaryColor = if (darkTheme) Color.WHITE else 0xFF14161A.toInt()
        val secondaryColor = if (darkTheme) 0xFF9EA5B4.toInt() else 0xFF68707E.toInt()
        val dividerColor = if (darkTheme) 0xFF2D323D.toInt() else 0xFFD6DAE2.toInt()
        val emblemColor = if (darkTheme) 0xFFE5A93B.toInt() else 0xFFE03A3E.toInt()

        canvas.drawColor(bgColor)
        canvas.drawBitmap(src, 0f, 0f, null)

        val padX = barH * 0.36f
        val barTop = h.toFloat()
        val centerY = barTop + barH * 0.5f

        val titleSize = barH * 0.255f
        val subSize = barH * 0.165f
        val exifSize = barH * 0.225f

        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = primaryColor
            textSize = titleSize
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        }
        val subPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = secondaryColor
            textSize = subSize
            typeface = Typeface.create("sans-serif", Typeface.NORMAL)
        }
        val exifPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = primaryColor
            textSize = exifSize
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            textAlign = Paint.Align.RIGHT
        }
        val datePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = secondaryColor
            textSize = subSize
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.NORMAL)
            textAlign = Paint.Align.RIGHT
        }

        // Left block: Device name + ZEISS / LUT / Recipe subtitle
        val brandTitle = "vivo X100 Pro"
        val subLabel = buildString {
            append("ZEISS APO Optics")
            meta.styleTag?.takeIf { it.isNotBlank() }?.let {
                append("  •  ")
                append(it)
            }
        }
        val lineGap = barH * 0.08f
        val leftTopY = centerY - lineGap * 0.5f - subSize * 0.15f
        val leftBotY = centerY + subSize + lineGap * 0.4f
        canvas.drawText(brandTitle, padX, leftTopY, titlePaint)
        canvas.drawText(subLabel, padX, leftBotY, subPaint)

        // Right block: EXIF parameters + Date/Time + Divider + Optical Dot Emblem
        val exifText = "${meta.focal35mm}mm  ${formatAperture(meta.aperture)}  ${formatShutter(meta.exposureNs)}  ISO${meta.iso}"
        val dateText = SimpleDateFormat("yyyy.MM.dd  HH:mm", Locale.US).format(Date(meta.timestampMs))
        val rightX = w - padX
        canvas.drawText(exifText, rightX, leftTopY, exifPaint)
        canvas.drawText(dateText, rightX, leftBotY, datePaint)

        // Vertical hairline divider + signature crimson/amber optical circle
        val exifW = kotlin.math.max(exifPaint.measureText(exifText), datePaint.measureText(dateText))
        val divX = rightX - exifW - barH * 0.26f
        val minDivX = padX + kotlin.math.max(titlePaint.measureText(brandTitle), subPaint.measureText(subLabel)) + barH * 0.55f
        if (divX > minDivX) {
            val divPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = dividerColor
                strokeWidth = (barH * 0.018f).coerceAtLeast(2f)
            }
            canvas.drawLine(divX, barTop + barH * 0.23f, divX, barTop + barH * 0.77f, divPaint)

            val dotRadius = barH * 0.145f
            val dotCx = divX - barH * 0.28f
            val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = emblemColor
                style = Paint.Style.FILL
            }
            canvas.drawCircle(dotCx, centerY, dotRadius, dotPaint)

            // Crisp inner white optical spec
            val innerTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = if (darkTheme) Color.BLACK else Color.WHITE
                textSize = dotRadius * 0.78f
                typeface = Typeface.DEFAULT_BOLD
                textAlign = Paint.Align.CENTER
            }
            val fm = innerTextPaint.fontMetrics
            canvas.drawText("X", dotCx, centerY - (fm.ascent + fm.descent) * 0.5f, innerTextPaint)
        }

        return out
    }

    private fun renderFilmBorder(src: Bitmap, meta: CaptureWatermarkMeta): Bitmap {
        val w = src.width
        val h = src.height
        val shortEdge = min(w, h).toFloat()
        val sidePad = (shortEdge * 0.026f).roundToInt().coerceAtLeast(22)
        val topPad = sidePad
        val botPad = (shortEdge * 0.068f).roundToInt().coerceAtLeast(64)

        val outW = w + sidePad * 2
        val outH = h + topPad + botPad
        val out = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        canvas.drawColor(0xFF0A0A0C.toInt())
        canvas.drawBitmap(src, sidePad.toFloat(), topPad.toFloat(), null)

        // Subtle dark inner rebate border around film frame
        val rebatePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0x33FFFFFF
            strokeWidth = (shortEdge * 0.002f).coerceAtLeast(1.5f)
            style = Paint.Style.STROKE
        }
        canvas.drawRect(
            sidePad.toFloat(),
            topPad.toFloat(),
            (sidePad + w).toFloat(),
            (topPad + h).toFloat(),
            rebatePaint
        )

        // Classic 35mm amber DX edge imprinting
        val textSize = botPad * 0.29f
        val amberGlowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFF39C2B.toInt()
            this.textSize = textSize
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            setShadowLayer(textSize * 0.35f, 0f, 0f, 0x88E65100.toInt())
        }

        val stockName = (meta.styleTag?.takeIf { it.isNotBlank() } ?: "X100P 400").uppercase(Locale.US)
        val leftStamp = "▶ 36A   $stockName   •   ${meta.focal35mm}MM ${formatAperture(meta.aperture).uppercase(Locale.US)} ${formatShutter(meta.exposureNs).uppercase(Locale.US)} ISO${meta.iso}"
        val dateStamp = SimpleDateFormat("''yy MM dd", Locale.US).format(Date(meta.timestampMs))

        val baselineY = topPad + h + botPad * 0.62f
        canvas.drawText(leftStamp, sidePad + botPad * 0.15f, baselineY, amberGlowPaint)

        val rightPaint = Paint(amberGlowPaint).apply { textAlign = Paint.Align.RIGHT }
        canvas.drawText(dateStamp, (sidePad + w - botPad * 0.15f), baselineY, rightPaint)

        return out
    }

    private fun formatAperture(ap: Float): String {
        val s = String.format(Locale.US, "%.2f", ap)
        return "f/" + s.trimEnd('0').let { if (it.endsWith(".")) "${it}0" else it }
    }

    private fun formatShutter(ns: Long): String {
        if (ns <= 0L) return "--"
        val sec = ns / 1_000_000_000.0
        return if (sec >= 0.5) String.format(Locale.US, "%.1fs", sec)
        else "1/${(1.0 / sec).roundToInt().coerceAtLeast(1)}s"
    }
}
