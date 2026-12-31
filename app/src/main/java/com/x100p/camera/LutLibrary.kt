package com.x100p.camera

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream

/**
 * Manages bundled flagship 3D .cube LUTs (Xiaomi Leica, Leica App/LUX, vivo ZEISS, OPPO Hasselblad)
 * loaded lazily from assets/luts/ plus user-imported .cube files in /Android/data/com.x100p.camera/files/luts/.
 */
object LutLibrary {

    const val CAT_LEICA_XIAOMI = "brand_leica_xiaomi"
    const val CAT_LEICA_LUX = "brand_leica_lux"
    const val CAT_VIVO_ZEISS = "brand_vivo_zeiss"
    const val CAT_OPPO_HASSELBLAD = "brand_oppo_hasselblad"

    private data class BundledSpec(
        val assetRelPath: String,
        val displayName: String,
        val categoryId: String
    )

    private val BUNDLED_LUTS = listOf(
        // --- 1. Leica Xiaomi (Xiaomi 14 / 15 / 17 / 18 Ultra + Leica M9 Firmware-derived) ---
        BundledSpec("leica_xiaomi/xiaomi_leica_authentic.cube", "Leica Authentic", CAT_LEICA_XIAOMI),
        BundledSpec("leica_xiaomi/xiaomi_leica_vibrant.cube", "Leica Vibrant", CAT_LEICA_XIAOMI),
        BundledSpec("leica_xiaomi/xiaomi_leica_nat.cube", "Leica NAT", CAT_LEICA_XIAOMI),
        BundledSpec("leica_xiaomi/leica_m9_color.cube", "Leica M9 Color", CAT_LEICA_XIAOMI),
        BundledSpec("leica_xiaomi/leica_m9_mono.cube", "Leica M9 Mono", CAT_LEICA_XIAOMI),
        BundledSpec("leica_xiaomi/leica_m9_mono_hc.cube", "Leica M9 Mono HC", CAT_LEICA_XIAOMI),
        BundledSpec("leica_xiaomi/leica_m9_sepia.cube", "Leica M9 Sepia", CAT_LEICA_XIAOMI),
        BundledSpec("leica_xiaomi/leica_m9_sepia_hc.cube", "Leica M9 Sepia HC", CAT_LEICA_XIAOMI),
        BundledSpec("leica_xiaomi/xiaomi_leica_blue.cube", "Leica Blue", CAT_LEICA_XIAOMI),
        BundledSpec("leica_xiaomi/leica_x2_vivid.cube", "Leica X2 Vivid", CAT_LEICA_XIAOMI),

        // --- 2. Leica App / LUX / Q3 Looks ---
        BundledSpec("leica_lux/leica_look_chrome.cube", "Leica Chrome", CAT_LEICA_LUX),
        BundledSpec("leica_lux/leica_look_sunny.cube", "Leica Eternal", CAT_LEICA_LUX),
        BundledSpec("leica_lux/leica_look_olive.cube", "Leica Classic", CAT_LEICA_LUX),
        BundledSpec("leica_lux/leica_look_pastel.cube", "Leica Contemp", CAT_LEICA_LUX),
        BundledSpec("leica_lux/leica_look_dusk.cube", "Leica Dusk Blue", CAT_LEICA_LUX),
        BundledSpec("leica_lux/leica_lux_brass.cube", "Leica LUX Brass", CAT_LEICA_LUX),
        BundledSpec("leica_lux/leica_lux_teal.cube", "Leica LUX Teal", CAT_LEICA_LUX),
        BundledSpec("leica_lux/leica_lux_selenium.cube", "Leica Selenium", CAT_LEICA_LUX),
        BundledSpec("leica_lux/leica_look_tungsten.cube", "Leica Tungsten", CAT_LEICA_LUX),
        BundledSpec("leica_lux/leica_look_hardmono.cube", "Leica Hard Mono", CAT_LEICA_LUX),
        BundledSpec("leica_lux/leica_look_softmono.cube", "Leica Soft Mono", CAT_LEICA_LUX),
        BundledSpec("leica_lux/leica_look_zonemono.cube", "Leica Zone Mono", CAT_LEICA_LUX),

        // --- 3. vivo ZEISS (X100 / X200 / X300 Pro & Ultra) ---
        BundledSpec("vivo_zeiss/zeiss_natural.cube", "ZEISS Natural", CAT_VIVO_ZEISS),
        BundledSpec("vivo_zeiss/zeiss_vivid.cube", "ZEISS Vivid", CAT_VIVO_ZEISS),
        BundledSpec("vivo_zeiss/zeiss_textured.cube", "ZEISS Textured", CAT_VIVO_ZEISS),
        BundledSpec("vivo_zeiss/zeiss_bw.cube", "ZEISS B&W", CAT_VIVO_ZEISS),
        BundledSpec("vivo_zeiss/contax_zeiss_std.cube", "Contax ZEISS Std", CAT_VIVO_ZEISS),
        BundledSpec("vivo_zeiss/vivo_negative_film.cube", "vivo Negative Film", CAT_VIVO_ZEISS),
        BundledSpec("vivo_zeiss/vivo_classic_film.cube", "vivo Classic Film", CAT_VIVO_ZEISS),

        // --- 4. OPPO Hasselblad (Firmware-extracted HNCS + Master & Film CC/NC/NH/XPAN) ---
        BundledSpec("oppo_hasselblad/hasselblad_hncs_std.cube", "Hasselblad HNCS Std", CAT_OPPO_HASSELBLAD),
        BundledSpec("oppo_hasselblad/hasselblad_hncs_natural.cube", "Hasselblad HNCS Nat", CAT_OPPO_HASSELBLAD),
        BundledSpec("oppo_hasselblad/hasselblad_hncs_tele.cube", "Hasselblad HNCS Tele", CAT_OPPO_HASSELBLAD),
        BundledSpec("oppo_hasselblad/hasselblad_hncs_warm.cube", "Hasselblad HNCS Warm", CAT_OPPO_HASSELBLAD),
        BundledSpec("oppo_hasselblad/hasselblad_hncs_709.cube", "Hasselblad HNCS 709", CAT_OPPO_HASSELBLAD),
        BundledSpec("oppo_hasselblad/hasselblad_serenity.cube", "Hasselblad Serenity", CAT_OPPO_HASSELBLAD),
        BundledSpec("oppo_hasselblad/hasselblad_radiance.cube", "Hasselblad Radiance", CAT_OPPO_HASSELBLAD),
        BundledSpec("oppo_hasselblad/hasselblad_emerald.cube", "Hasselblad Emerald", CAT_OPPO_HASSELBLAD),
        BundledSpec("oppo_hasselblad/hasselblad_film_cc.cube", "Hasselblad Film CC", CAT_OPPO_HASSELBLAD),
        BundledSpec("oppo_hasselblad/hasselblad_film_nc.cube", "Hasselblad Film NC", CAT_OPPO_HASSELBLAD),
        BundledSpec("oppo_hasselblad/hasselblad_film_nh.cube", "Hasselblad Film NH", CAT_OPPO_HASSELBLAD),
        BundledSpec("oppo_hasselblad/hasselblad_xpan_bw.cube", "Hasselblad XPAN B&W", CAT_OPPO_HASSELBLAD)
    )

    fun defaultBrandCategories(): List<LutCategory> = listOf(
        LutCategory(CAT_LEICA_XIAOMI, "Leica Xiaomi"),
        LutCategory(CAT_LEICA_LUX, "Leica App / LUX"),
        LutCategory(CAT_VIVO_ZEISS, "vivo ZEISS"),
        LutCategory(CAT_OPPO_HASSELBLAD, "OPPO Hasselblad")
    )

    fun userLutDir(ctx: Context): File =
        File(ctx.getExternalFilesDir(null), "luts").also { it.mkdirs() }

    fun loadAll(ctx: Context): List<CubeLut> {
        val list = mutableListOf<CubeLut>()
        val appCtx = ctx.applicationContext

        // 1. Load bundled flagship .cube assets lazily (header only -> <15ms total)
        for (spec in BUNDLED_LUTS) {
            val fullAssetPath = "luts/${spec.assetRelPath}"
            try {
                appCtx.assets.open(fullAssetPath).use { ins ->
                    list += CubeLut.parseHeaderOnlyFromStream(
                        input = ins,
                        id = "asset:${spec.assetRelPath}",
                        fallbackName = spec.displayName,
                        isUserImported = false,
                        filePath = null,
                        defaultCategoryId = spec.categoryId,
                        streamLoader = { appCtx.assets.open(fullAssetPath) }
                    )
                }
            } catch (_: Exception) {
                // Skip missing asset gracefully
            }
        }

        // 2. Load any user-imported .cube files in /files/luts/
        val dir = userLutDir(ctx)
        val files = dir.listFiles { f -> f.isFile && f.name.endsWith(".cube", ignoreCase = true) }
            ?.sortedBy { it.name.lowercase() }
            .orEmpty()
        for (file in files) {
            try {
                val cleanName = file.name.removeSuffix(".cube").removeSuffix(".CUBE")
                list += CubeLut.parseHeaderOnly(
                    file = file,
                    id = "user:${file.name}",
                    fallbackName = cleanName
                )
            } catch (_: Exception) {
                // Skip corrupted user file rather than breaking app startup
            }
        }
        return list
    }

    fun importFromUri(ctx: Context, uri: Uri): CubeLut {
        val rawName = queryDisplayName(ctx, uri) ?: "LUT_${System.currentTimeMillis()}.cube"
        val safeBase = rawName
            .removeSuffix(".cube").removeSuffix(".CUBE")
            .replace(Regex("[^\\p{L}\\p{N}_\\-. ]"), "_")
            .trim()
            .ifBlank { "LUT_${System.currentTimeMillis()}" }
        val fileName = "$safeBase.cube"
        val target = File(userLutDir(ctx), fileName)

        val tmp = File(userLutDir(ctx), ".tmp_${System.currentTimeMillis()}.cube")
        try {
            ctx.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(tmp).use { output -> input.copyTo(output) }
            } ?: throw IllegalArgumentException("Không đọc được file đã chọn")

            val parsed = FileInputStream(tmp).use { fis ->
                CubeLut.parse(
                    input = fis,
                    id = "user:$fileName",
                    fallbackName = safeBase,
                    isUserImported = true,
                    filePath = target.absolutePath
                )
            }
            if (target.exists()) target.delete()
            if (!tmp.renameTo(target)) {
                tmp.copyTo(target, overwrite = true)
                tmp.delete()
            }
            return parsed
        } catch (e: Exception) {
            if (tmp.exists()) tmp.delete()
            throw e
        }
    }

    fun deleteUserLut(lut: CubeLut): Boolean {
        if (!lut.isUserImported || lut.filePath == null) return false
        return File(lut.filePath).delete()
    }

    private fun queryDisplayName(ctx: Context, uri: Uri): String? {
        return try {
            ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        } catch (_: Exception) {
            null
        }
    }
}
