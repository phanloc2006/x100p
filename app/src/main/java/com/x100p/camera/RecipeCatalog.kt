package com.x100p.camera

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

data class CameraRecipe(
    val id: String,
    val name: String,
    val lutId: String? = null,
    val lutIntensityPct: Int = 100,
    val mistPct: Int = 0,
    val grainPct: Int = 0,
    val vignettePct: Int = 0,
    val contrastOffset: Int = 0,
    val warmthOffset: Int = 0,
    val monochrome: Boolean = false,
    val evSteps: Int = 0,
    val naturalMode: Boolean = true,
    val aspectRatioKey: String? = null,
    val isBuiltin: Boolean = false
)

/**
 * Persistent Camera Recipe vault stored at /Android/data/com.x100p.camera/files/luts/recipes.json.
 * Combines 3D LUT + Black Pro-Mist + 35mm Grain + Vignette + Contrast + Warmth + EV + Natural Optics
 * into 1-tap flagship photographic styles with shareable JSON codes.
 */
class RecipeCatalog private constructor(
    private val file: File,
    val recipes: MutableList<CameraRecipe>
) {
    companion object {
        private const val SHARE_PREFIX = "X100P_RECIPE:"

        fun defaultFlagshipRecipes(): List<CameraRecipe> = listOf(
            CameraRecipe(
                id = "builtin_leica_auth",
                name = "Leica Authentic",
                lutId = "asset:leica_xiaomi/xiaomi_leica_authentic.cube",
                lutIntensityPct = 100,
                mistPct = 8,
                grainPct = 10,
                vignettePct = 32,
                contrastOffset = 8,
                warmthOffset = 0,
                monochrome = false,
                evSteps = -1,
                naturalMode = true,
                isBuiltin = true
            ),
            CameraRecipe(
                id = "builtin_leica_m9_street",
                name = "Leica M9 Phố",
                lutId = "asset:leica_xiaomi/leica_m9_color.cube",
                lutIntensityPct = 90,
                mistPct = 12,
                grainPct = 20,
                vignettePct = 24,
                contrastOffset = 6,
                warmthOffset = 4,
                monochrome = false,
                evSteps = -1,
                naturalMode = true,
                isBuiltin = true
            ),
            CameraRecipe(
                id = "builtin_night_promist",
                name = "Leica Teal Đêm",
                lutId = "asset:leica_lux/leica_lux_teal.cube",
                lutIntensityPct = 88,
                mistPct = 44,
                grainPct = 16,
                vignettePct = 26,
                contrastOffset = 6,
                warmthOffset = -4,
                monochrome = false,
                evSteps = -2,
                naturalMode = true,
                isBuiltin = true
            ),
            CameraRecipe(
                id = "builtin_harcourt_bw",
                name = "Leica M9 Mono HC",
                lutId = "asset:leica_xiaomi/leica_m9_mono_hc.cube",
                lutIntensityPct = 100,
                mistPct = 16,
                grainPct = 22,
                vignettePct = 44,
                contrastOffset = 12,
                warmthOffset = 0,
                monochrome = false,
                evSteps = -2,
                naturalMode = true,
                isBuiltin = true
            ),
            CameraRecipe(
                id = "builtin_zeiss_natural",
                name = "ZEISS Trong Trẻo",
                lutId = "asset:vivo_zeiss/zeiss_natural.cube",
                lutIntensityPct = 100,
                mistPct = 0,
                grainPct = 0,
                vignettePct = 8,
                contrastOffset = 4,
                warmthOffset = 0,
                monochrome = false,
                evSteps = 0,
                naturalMode = true,
                isBuiltin = true
            ),
            CameraRecipe(
                id = "builtin_xpan_street",
                name = "Hasselblad HNCS XPAN",
                lutId = "asset:oppo_hasselblad/hasselblad_hncs_std.cube",
                lutIntensityPct = 100,
                mistPct = 12,
                grainPct = 18,
                vignettePct = 28,
                contrastOffset = 6,
                warmthOffset = 0,
                monochrome = false,
                evSteps = -1,
                naturalMode = true,
                aspectRatioKey = AspectRatioOption.RATIO_XPAN.key,
                isBuiltin = true
            )
        )

        fun load(ctx: Context): RecipeCatalog {
            val file = File(LutLibrary.userLutDir(ctx), "recipes.json")
            val list = mutableListOf<CameraRecipe>()
            val builtins = defaultFlagshipRecipes()
            list.addAll(builtins)

            if (file.exists()) {
                try {
                    val root = JSONObject(file.readText())
                    val arr = root.optJSONArray("customRecipes")
                    if (arr != null) {
                        for (i in 0 until arr.length()) {
                            parseRecipeJson(arr.getJSONObject(i), isBuiltin = false)?.let { list += it }
                        }
                    }
                } catch (_: Exception) {}
            }
            return RecipeCatalog(file, list)
        }

        private fun parseRecipeJson(o: JSONObject, isBuiltin: Boolean): CameraRecipe? {
            val name = o.optString("name").trim()
            if (name.isBlank()) return null
            val id = o.optString("id").takeIf { it.isNotBlank() } ?: "rcp_${System.currentTimeMillis()}"
            return CameraRecipe(
                id = id,
                name = name,
                lutId = o.optString("lutId").takeIf { it.isNotBlank() },
                lutIntensityPct = o.optInt("lutIntensityPct", 100).coerceIn(0, 100),
                mistPct = o.optInt("mistPct", 0).coerceIn(0, 100),
                grainPct = o.optInt("grainPct", 0).coerceIn(0, 100),
                vignettePct = o.optInt("vignettePct", 0).coerceIn(0, 100),
                contrastOffset = o.optInt("contrastOffset", 0).coerceIn(-50, 50),
                warmthOffset = o.optInt("warmthOffset", 0).coerceIn(-50, 50),
                monochrome = o.optBoolean("monochrome", false),
                evSteps = o.optInt("evSteps", 0).coerceIn(-30, 30),
                naturalMode = o.optBoolean("naturalMode", true),
                aspectRatioKey = o.optString("aspectRatioKey").takeIf { it.isNotBlank() },
                isBuiltin = isBuiltin
            )
        }

        private fun toJson(r: CameraRecipe): JSONObject = JSONObject().apply {
            put("id", r.id)
            put("name", r.name)
            r.lutId?.let { put("lutId", it) }
            put("lutIntensityPct", r.lutIntensityPct)
            put("mistPct", r.mistPct)
            put("grainPct", r.grainPct)
            put("vignettePct", r.vignettePct)
            put("contrastOffset", r.contrastOffset)
            put("warmthOffset", r.warmthOffset)
            put("monochrome", r.monochrome)
            put("evSteps", r.evSteps)
            put("naturalMode", r.naturalMode)
            r.aspectRatioKey?.let { put("aspectRatioKey", it) }
        }

        fun encodeShareCode(r: CameraRecipe): String = SHARE_PREFIX + toJson(r).toString()

        fun decodeShareCode(raw: String): CameraRecipe? {
            val trimmed = raw.trim()
            val jsonPart = if (trimmed.startsWith(SHARE_PREFIX)) {
                trimmed.removePrefix(SHARE_PREFIX).trim()
            } else {
                trimmed
            }
            return try {
                val obj = JSONObject(jsonPart)
                parseRecipeJson(obj, isBuiltin = false)?.copy(
                    id = "rcp_${System.currentTimeMillis()}",
                    isBuiltin = false
                )
            } catch (_: Exception) {
                null
            }
        }
    }

    fun save() {
        try {
            val root = JSONObject()
            val arr = JSONArray()
            for (r in recipes) {
                if (!r.isBuiltin) arr.put(toJson(r))
            }
            root.put("customRecipes", arr)
            file.parentFile?.mkdirs()
            file.writeText(root.toString(2))
        } catch (_: Exception) {}
    }

    fun addCustom(recipe: CameraRecipe): CameraRecipe {
        val clean = recipe.copy(
            id = "rcp_${System.currentTimeMillis()}",
            name = recipe.name.trim().ifBlank { "Công thức mới" },
            isBuiltin = false
        )
        recipes += clean
        save()
        return clean
    }

    fun deleteCustom(id: String): Boolean {
        val removed = recipes.removeAll { !it.isBuiltin && it.id == id }
        if (removed) save()
        return removed
    }
}
