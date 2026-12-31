package com.x100p.camera

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

data class LutCategory(
    val id: String,
    val name: String
)

data class LutEntryMeta(
    val customName: String? = null,
    val categoryId: String? = null,
    val pinned: Boolean = false,
    val defaultIntensity: Int = 100 // 10..100
)

/**
 * Persistent LUT Vault catalog stored at /Android/data/com.x100p.camera/files/luts/lut_catalog.json.
 * Stores user-created categories, pinned LUTs, custom display names, category assignments, and default intensities.
 */
class LutCatalog private constructor(
    private val file: File,
    val categories: MutableList<LutCategory>,
    val entries: MutableMap<String, LutEntryMeta>,
    var activeFilterId: String
) {
    companion object {
        const val FILTER_ALL = "__ALL__"
        const val FILTER_PINNED = "__PINNED__"
        const val FILTER_BUILTIN = "__BUILTIN__"
        const val FILTER_UNCATEGORIZED = "__UNCAT__"

        fun load(ctx: Context): LutCatalog {
            val file = File(LutLibrary.userLutDir(ctx), "lut_catalog.json")
            val cats = mutableListOf<LutCategory>()
            val map = mutableMapOf<String, LutEntryMeta>()
            var filter = FILTER_ALL

            if (file.exists()) {
                try {
                    val root = JSONObject(file.readText())
                    filter = root.optString("activeFilterId", FILTER_ALL).ifBlank { FILTER_ALL }
                    val cArr = root.optJSONArray("categories")
                    if (cArr != null) {
                        for (i in 0 until cArr.length()) {
                            val o = cArr.getJSONObject(i)
                            val id = o.optString("id")
                            val name = o.optString("name")
                            if (id.isNotBlank() && name.isNotBlank()) {
                                cats += LutCategory(id, name)
                            }
                        }
                    }
                    val eObj = root.optJSONObject("entries")
                    if (eObj != null) {
                        val keys = eObj.keys()
                        while (keys.hasNext()) {
                            val k = keys.next()
                            val o = eObj.getJSONObject(k)
                            map[k] = LutEntryMeta(
                                customName = o.optString("customName").takeIf { it.isNotBlank() },
                                categoryId = o.optString("categoryId").takeIf { it.isNotBlank() },
                                pinned = o.optBoolean("pinned", false),
                                defaultIntensity = o.optInt("defaultIntensity", 100).coerceIn(10, 100)
                            )
                        }
                    }
                } catch (_: Exception) {}
            }
            val defaultBrands = LutLibrary.defaultBrandCategories()
            val existingIds = cats.map { it.id }.toSet()
            val missingBrands = defaultBrands.filter { it.id !in existingIds }
            if (missingBrands.isNotEmpty()) {
                cats.addAll(0, missingBrands)
            }
            return LutCatalog(file, cats, map, filter)
        }
    }

    fun save() {
        try {
            val root = JSONObject()
            root.put("activeFilterId", activeFilterId)
            val cArr = JSONArray()
            for (c in categories) {
                cArr.put(JSONObject().put("id", c.id).put("name", c.name))
            }
            root.put("categories", cArr)
            val eObj = JSONObject()
            for ((k, v) in entries) {
                val o = JSONObject()
                v.customName?.let { o.put("customName", it) }
                v.categoryId?.let { o.put("categoryId", it) }
                o.put("pinned", v.pinned)
                o.put("defaultIntensity", v.defaultIntensity)
                eObj.put(k, o)
            }
            root.put("entries", eObj)
            file.parentFile?.mkdirs()
            file.writeText(root.toString(2))
        } catch (_: Exception) {}
    }

    fun metaOf(lutId: String): LutEntryMeta = entries[lutId] ?: LutEntryMeta()

    fun displayName(lut: CubeLut): String = entries[lut.id]?.customName?.takeIf { it.isNotBlank() } ?: lut.name

    fun isPinned(lutId: String): Boolean = entries[lutId]?.pinned == true

    fun defaultIntensity(lutId: String): Float = (entries[lutId]?.defaultIntensity ?: 100) / 100f

    fun effectiveCategoryIdOf(lut: CubeLut): String? {
        val validIds = categories.map { it.id }.toSet()
        val explicit = entries[lut.id]?.categoryId
        if (explicit != null && explicit in validIds) return explicit
        val def = lut.defaultCategoryId
        if (def != null && def in validIds) return def
        return null
    }

    fun categoryNameOf(lut: CubeLut): String {
        val cid = effectiveCategoryIdOf(lut)
        if (cid != null) {
            categories.firstOrNull { it.id == cid }?.let { return it.name }
        }
        return if (lut.isUserImported) "Chưa phân loại" else "Mặc định"
    }

    fun filterLabel(filterId: String = activeFilterId): String = when (filterId) {
        FILTER_ALL -> "Tất cả"
        FILTER_PINNED -> "★ Đã ghim"
        FILTER_BUILTIN -> "Mặc định"
        FILTER_UNCATEGORIZED -> "Chưa phân loại"
        else -> categories.firstOrNull { it.id == filterId }?.name ?: "Tất cả"
    }

    fun addCategory(name: String): LutCategory {
        val clean = name.trim()
        val existing = categories.firstOrNull { it.name.equals(clean, ignoreCase = true) }
        if (existing != null) return existing
        val cat = LutCategory("cat_${System.currentTimeMillis()}", clean)
        categories += cat
        save()
        return cat
    }

    fun renameCategory(id: String, newName: String) {
        val clean = newName.trim()
        if (clean.isBlank()) return
        val idx = categories.indexOfFirst { it.id == id }
        if (idx >= 0) {
            categories[idx] = categories[idx].copy(name = clean)
            save()
        }
    }

    fun deleteCategory(id: String) {
        categories.removeAll { it.id == id }
        // Unassign LUTs that were in this category without deleting any .cube files
        for ((k, v) in entries.toMap()) {
            if (v.categoryId == id) entries[k] = v.copy(categoryId = null)
        }
        if (activeFilterId == id) activeFilterId = FILTER_ALL
        save()
    }

    fun togglePin(lutId: String): Boolean {
        val cur = metaOf(lutId)
        val next = !cur.pinned
        entries[lutId] = cur.copy(pinned = next)
        save()
        return next
    }

    fun updateEntry(lutId: String, customName: String?, categoryId: String?, pinned: Boolean, defaultIntensity: Int) {
        entries[lutId] = LutEntryMeta(
            customName = customName?.trim()?.takeIf { it.isNotBlank() },
            categoryId = categoryId?.takeIf { id -> categories.any { it.id == id } },
            pinned = pinned,
            defaultIntensity = defaultIntensity.coerceIn(10, 100)
        )
        save()
    }

    fun removeEntry(lutId: String) {
        entries.remove(lutId)
        save()
    }

    /**
     * Filters LUTs by category/filterId and ALWAYS floats pinned LUTs to the front.
     */
    fun filterAndSort(allLuts: List<CubeLut>, filterId: String = activeFilterId): List<CubeLut> {
        val orderMap = HashMap<String, Int>(allLuts.size)
        allLuts.forEachIndexed { idx, l -> orderMap[l.id] = idx }

        val filtered = when (filterId) {
            FILTER_ALL -> allLuts
            FILTER_PINNED -> allLuts.filter { isPinned(it.id) }
            FILTER_BUILTIN -> allLuts.filter { !it.isUserImported }
            FILTER_UNCATEGORIZED -> allLuts.filter { it.isUserImported && effectiveCategoryIdOf(it) == null }
            else -> allLuts.filter { effectiveCategoryIdOf(it) == filterId }
        }
        return filtered.sortedWith(
            compareByDescending<CubeLut> { isPinned(it.id) }
                .thenBy { it.isUserImported }
                .thenBy { orderMap[it.id] ?: Int.MAX_VALUE }
        )
    }

    fun allFilterIds(allLuts: List<CubeLut>): List<String> {
        val list = mutableListOf(FILTER_ALL)
        if (allLuts.any { isPinned(it.id) }) list += FILTER_PINNED
        list.addAll(categories.map { it.id })
        if (allLuts.any { it.isUserImported && effectiveCategoryIdOf(it) == null }) {
            list += FILTER_UNCATEGORIZED
        }
        return list
    }
}
