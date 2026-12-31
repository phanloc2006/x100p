package com.x100p.camera

import android.app.AlertDialog
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import kotlin.math.roundToInt

/**
 * Full-featured Vietnamese LUT Vault (Kho lưu trữ LUT):
 *  - Create / rename / delete custom LUT categories (kho phân loại)
 *  - Pin / unpin favorite LUTs (★ Đã ghim)
 *  - Edit LUT display name, category assignment, default intensity (10-100%), or delete user .cube
 *  - Import .cube directly into the currently selected category
 */
class LutVaultOverlay(
    private val ctx: Context,
    private val catalog: LutCatalog,
    private val accent: AccentColorOption,
    private var allLuts: List<CubeLut>,
    private var activeLutId: String?,
    private val onSelectLut: (CubeLut?) -> Unit,
    private val onImportIntoCategory: (categoryId: String?) -> Unit,
    private val onDeleteLut: (CubeLut) -> Unit,
    private val onCatalogChanged: () -> Unit,
    private val onClose: () -> Unit
) : FrameLayout(ctx) {

    private val density = ctx.resources.displayMetrics.density
    private val catRow: LinearLayout
    private val listContainer: LinearLayout
    private val countText: TextView

    init {
        setBackgroundColor(0xA6000000.toInt())
        isClickable = true
        setOnClickListener { onClose() }

        val card = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            background = roundBox(0xF216181D.toInt(), 0x33FFFFFF, 20)
            setPadding(dp(14), dp(14), dp(14), dp(14))
            isClickable = true
        }

        // --- Header ---
        val header = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(8))
        }
        val titleCol = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        val title = TextView(ctx).apply {
            text = "Kho lưu trữ LUT"
            textSize = 16.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
        }
        countText = TextView(ctx).apply {
            textSize = 11f
            setTextColor(0xFF9EA4B0.toInt())
        }
        titleCol.addView(title)
        titleCol.addView(countText)

        val importBtn = TextView(ctx).apply {
            text = "+ Nhập .cube"
            textSize = 11.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(accent.color)
            background = roundBox(0xFF232730.toInt(), accent.color, 12)
            setPadding(dp(10), dp(6), dp(10), dp(6))
            setOnClickListener {
                val targetCat = catalog.activeFilterId.takeIf { id -> catalog.categories.any { it.id == id } }
                onImportIntoCategory(targetCat)
            }
        }
        val closeBtn = TextView(ctx).apply {
            text = "Xong"
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(accent.onColor)
            background = roundBox(accent.color, radiusDp = 12)
            setPadding(dp(12), dp(6), dp(12), dp(6))
            setOnClickListener { onClose() }
        }
        header.addView(titleCol, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        header.addView(importBtn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { leftMargin = dp(6) })
        header.addView(closeBtn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { leftMargin = dp(6) })
        card.addView(header)

        // --- Category Strip ---
        catRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val catScroll = HorizontalScrollView(ctx).apply {
            isHorizontalScrollBarEnabled = false
            setPadding(0, dp(2), 0, dp(8))
            addView(catRow)
        }
        card.addView(catScroll, LinearLayout.LayoutParams(-1, LinearLayout.LayoutParams.WRAP_CONTENT))

        // --- Scrollable LUT List ---
        listContainer = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        val listScroll = ScrollView(ctx).apply {
            isVerticalScrollBarEnabled = false
            addView(listContainer)
        }
        card.addView(listScroll, LinearLayout.LayoutParams(-1, 0, 1f))

        val isLand = ctx.resources.displayMetrics.widthPixels > ctx.resources.displayMetrics.heightPixels
        val lp = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT).apply {
            leftMargin = dp(if (isLand) 56 else 10)
            rightMargin = dp(if (isLand) 56 else 10)
            topMargin = dp(if (isLand) 14 else 68)
            bottomMargin = dp(12)
        }
        addView(card, lp)

        refresh()
    }

    fun updateData(luts: List<CubeLut>, selectedId: String?) {
        allLuts = luts
        activeLutId = selectedId
        refresh()
    }

    fun refresh() {
        rebuildCategoryChips()
        rebuildLutList()
    }

    private fun rebuildCategoryChips() {
        catRow.removeAllViews()
        val filterIds = catalog.allFilterIds(allLuts)
        if (catalog.activeFilterId !in filterIds) {
            catalog.activeFilterId = LutCatalog.FILTER_ALL
            catalog.save()
        }

        for (fid in filterIds) {
            val isSelected = catalog.activeFilterId == fid
            val isUserCat = catalog.categories.any { it.id == fid }
            val chip = TextView(ctx).apply {
                text = catalog.filterLabel(fid)
                textSize = 11.5f
                typeface = if (isSelected) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
                setTextColor(if (isSelected) accent.onColor else Color.WHITE)
                background = roundBox(
                    if (isSelected) accent.color else 0xFF242832.toInt(),
                    if (isSelected) accent.color else 0x22FFFFFF,
                    14
                )
                setPadding(dp(11), dp(6), dp(11), dp(6))
                setOnClickListener {
                    catalog.activeFilterId = fid
                    catalog.save()
                    refresh()
                    onCatalogChanged()
                }
                if (isUserCat) {
                    setOnLongClickListener {
                        showCategoryOptionsDialog(fid)
                        true
                    }
                }
            }
            catRow.addView(chip, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { rightMargin = dp(6) })
        }

        // "+ Tạo kho" button
        val addCatBtn = TextView(ctx).apply {
            text = "+ Tạo kho"
            textSize = 11.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(accent.color)
            background = roundBox(0xFF1D2028.toInt(), accent.color, 14)
            setPadding(dp(11), dp(6), dp(11), dp(6))
            setOnClickListener { showCreateCategoryDialog() }
        }
        catRow.addView(addCatBtn)
    }

    private fun rebuildLutList() {
        listContainer.removeAllViews()
        val shown = catalog.filterAndSort(allLuts, catalog.activeFilterId)
        val pinnedCount = allLuts.count { catalog.isPinned(it.id) }
        countText.text = "${shown.size} LUT trong mục • $pinnedCount đã ghim (nhấn giữ kho để sửa/xóa)"

        // Quick "Gốc" card when viewing All
        if (catalog.activeFilterId == LutCatalog.FILTER_ALL) {
            val origSelected = activeLutId == null
            val row = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = roundBox(
                    if (origSelected) 0xFF2A261C.toInt() else 0xFF1E2128.toInt(),
                    if (origSelected) accent.color else 0x1AFFFFFF,
                    12
                )
                setPadding(dp(12), dp(10), dp(12), dp(10))
                setOnClickListener {
                    activeLutId = null
                    onSelectLut(null)
                    rebuildLutList()
                }
            }
            val tv = TextView(ctx).apply {
                text = "Gốc (Không áp LUT)"
                textSize = 13f
                typeface = if (origSelected) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
                setTextColor(if (origSelected) accent.color else Color.WHITE)
            }
            row.addView(tv, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            if (origSelected) {
                row.addView(TextView(ctx).apply {
                    text = "Đang dùng"
                    textSize = 10.5f
                    typeface = Typeface.DEFAULT_BOLD
                    setTextColor(accent.onColor)
                    background = roundBox(accent.color, radiusDp = 8)
                    setPadding(dp(8), dp(2), dp(8), dp(2))
                })
            }
            listContainer.addView(row, LinearLayout.LayoutParams(-1, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(7)
            })
        }

        if (shown.isEmpty()) {
            val empty = TextView(ctx).apply {
                text = when (catalog.activeFilterId) {
                    LutCatalog.FILTER_PINNED -> "Chưa có LUT nào được ghim.\nBấm biểu tượng ☆ ở bất kỳ LUT nào để ghim lên đầu."
                    else -> "Kho này chưa có LUT nào.\nBấm '+ Nhập .cube' để thêm vào kho, hoặc bấm 'Sửa' ở một LUT khác để chuyển vào đây."
                }
                textSize = 12.5f
                setTextColor(0xFF9EA4B0.toInt())
                gravity = Gravity.CENTER
                setPadding(dp(16), dp(28), dp(16), dp(28))
            }
            listContainer.addView(empty)
            return
        }

        for (lut in shown) {
            listContainer.addView(buildLutCard(lut), LinearLayout.LayoutParams(-1, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(7)
            })
        }
    }

    private fun buildLutCard(lut: CubeLut): View {
        val isSelected = activeLutId == lut.id
        val pinned = catalog.isPinned(lut.id)
        val meta = catalog.metaOf(lut.id)
        val name = catalog.displayName(lut)
        val catName = catalog.categoryNameOf(lut)

        val card = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = roundBox(
                if (isSelected) 0xFF28251C.toInt() else 0xFF1F222A.toInt(),
                if (isSelected) accent.color else 0x1AFFFFFF,
                12
            )
            setPadding(dp(12), dp(9), dp(10), dp(9))
            setOnClickListener {
                activeLutId = lut.id
                onSelectLut(lut)
                rebuildLutList()
            }
        }

        val infoCol = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        val nameTv = TextView(ctx).apply {
            text = if (pinned) "★ $name" else name
            textSize = 13.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(if (isSelected) accent.color else Color.WHITE)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        val subTv = TextView(ctx).apply {
            val src = if (lut.isUserImported) ".cube" else "Sẵn có"
            text = "$catName • ${lut.size}³ ($src) • Mặc định ${meta.defaultIntensity}%"
            textSize = 10.5f
            setTextColor(0xFF9EA4B0.toInt())
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        infoCol.addView(nameTv)
        infoCol.addView(subTv)

        val pinBtn = TextView(ctx).apply {
            text = if (pinned) "★" else "☆"
            textSize = 16f
            gravity = Gravity.CENTER
            setTextColor(if (pinned) accent.color else 0xFF9EA4B0.toInt())
            background = roundBox(0xFF292D38.toInt(), if (pinned) accent.color else 0x22FFFFFF, 10)
            setOnClickListener {
                catalog.togglePin(lut.id)
                refresh()
                onCatalogChanged()
            }
        }

        val editBtn = TextView(ctx).apply {
            text = "Sửa"
            textSize = 11.5f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            background = roundBox(0xFF292D38.toInt(), 0x28FFFFFF, 10)
            setPadding(dp(10), dp(6), dp(10), dp(6))
            setOnClickListener { showEditLutDialog(lut) }
        }

        card.addView(infoCol, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        card.addView(pinBtn, LinearLayout.LayoutParams(dp(36), dp(34)).apply { leftMargin = dp(8) })
        card.addView(editBtn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(34)).apply { leftMargin = dp(6) })
        return card
    }

    private fun showCreateCategoryDialog(onCreated: ((LutCategory) -> Unit)? = null) {
        val input = EditText(ctx).apply {
            hint = "VD: Phim Fuji, Chân dung, Đường phố..."
            setSingleLine(true)
        }
        AlertDialog.Builder(ctx)
            .setTitle("Tạo kho phân loại LUT")
            .setView(wrapDialogInput(input))
            .setPositiveButton("Tạo") { _, _ ->
                val name = input.text.toString().trim()
                if (name.isNotEmpty()) {
                    val cat = catalog.addCategory(name)
                    if (onCreated != null) {
                        onCreated(cat)
                    } else {
                        catalog.activeFilterId = cat.id
                        catalog.save()
                    }
                    refresh()
                    onCatalogChanged()
                }
            }
            .setNegativeButton("Hủy", null)
            .show()
    }

    private fun showCategoryOptionsDialog(catId: String) {
        val cat = catalog.categories.firstOrNull { it.id == catId } ?: return
        AlertDialog.Builder(ctx)
            .setTitle("Kho: ${cat.name}")
            .setItems(arrayOf("Đổi tên kho", "Xóa kho (giữ nguyên file LUT)")) { _, which ->
                if (which == 0) {
                    val input = EditText(ctx).apply {
                        setText(cat.name)
                        setSingleLine(true)
                        setSelection(cat.name.length)
                    }
                    AlertDialog.Builder(ctx)
                        .setTitle("Đổi tên kho")
                        .setView(wrapDialogInput(input))
                        .setPositiveButton("Lưu") { _, _ ->
                            catalog.renameCategory(catId, input.text.toString())
                            refresh()
                            onCatalogChanged()
                        }
                        .setNegativeButton("Hủy", null)
                        .show()
                } else {
                    AlertDialog.Builder(ctx)
                        .setTitle("Xóa kho \"${cat.name}\"?")
                        .setMessage("Các file .cube bên trong vẫn được giữ nguyên và chuyển về Chưa phân loại.")
                        .setPositiveButton("Xóa kho") { _, _ ->
                            catalog.deleteCategory(catId)
                            refresh()
                            onCatalogChanged()
                        }
                        .setNegativeButton("Hủy", null)
                        .show()
                }
            }
            .show()
    }

    fun showEditLutDialog(lut: CubeLut) {
        val meta = catalog.metaOf(lut.id)
        var chosenCatId: String? = meta.categoryId
        var chosenPinned: Boolean = meta.pinned
        var chosenIntensity: Int = meta.defaultIntensity

        val wrap = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(12), dp(18), dp(4))
        }

        // 1. Display name
        wrap.addView(TextView(ctx).apply {
            text = "Tên hiển thị"
            textSize = 12f
            setTextColor(0xFFCCCCCC.toInt())
        })
        val nameInput = EditText(ctx).apply {
            setText(catalog.displayName(lut))
            setSingleLine(true)
        }
        wrap.addView(nameInput, LinearLayout.LayoutParams(-1, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(10)
        })

        // 2. Category picker
        wrap.addView(TextView(ctx).apply {
            text = "Kho phân loại"
            textSize = 12f
            setTextColor(0xFFCCCCCC.toInt())
            setPadding(0, 0, 0, dp(6))
        })
        val catPickerRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val catScroll = HorizontalScrollView(ctx).apply {
            isHorizontalScrollBarEnabled = false
            addView(catPickerRow)
        }

        lateinit var rebuildCatPicker: () -> Unit
        rebuildCatPicker = {
            catPickerRow.removeAllViews()
            fun addOpt(id: String?, label: String) {
                val sel = chosenCatId == id
                val tv = TextView(ctx).apply {
                    text = label
                    textSize = 11.5f
                    typeface = if (sel) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
                    setTextColor(if (sel) accent.onColor else Color.WHITE)
                    background = roundBox(if (sel) accent.color else 0xFF2A2E38.toInt(), if (sel) accent.color else 0x22FFFFFF, 12)
                    setPadding(dp(10), dp(6), dp(10), dp(6))
                    setOnClickListener {
                        chosenCatId = id
                        rebuildCatPicker()
                    }
                }
                catPickerRow.addView(tv, LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { rightMargin = dp(6) })
            }
            addOpt(null, if (lut.isUserImported) "Chưa phân loại" else "Mặc định")
            for (c in catalog.categories) addOpt(c.id, c.name)
            val newBtn = TextView(ctx).apply {
                text = "+ Kho mới"
                textSize = 11.5f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(accent.color)
                background = roundBox(0xFF1F232B.toInt(), accent.color, 12)
                setPadding(dp(10), dp(6), dp(10), dp(6))
                setOnClickListener {
                    showCreateCategoryDialog { created ->
                        chosenCatId = created.id
                        rebuildCatPicker()
                    }
                }
            }
            catPickerRow.addView(newBtn)
        }
        rebuildCatPicker()
        wrap.addView(catScroll, LinearLayout.LayoutParams(-1, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(12)
        })

        // 3. Default intensity
        val intLabel = TextView(ctx).apply {
            text = "Cường độ mặc định khi chọn: $chosenIntensity%"
            textSize = 12f
            setTextColor(0xFFCCCCCC.toInt())
        }
        val intBar = SeekBar(ctx).apply {
            max = 90 // 10..100
            progress = (chosenIntensity - 10).coerceIn(0, 90)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                    chosenIntensity = p + 10
                    intLabel.text = "Cường độ mặc định khi chọn: $chosenIntensity%"
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
        }
        wrap.addView(intLabel)
        wrap.addView(intBar, LinearLayout.LayoutParams(-1, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(10)
        })

        // 4. Pin switch
        val pinRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val pinLbl = TextView(ctx).apply {
            text = "★ Ghim lên đầu danh sách"
            textSize = 13f
            setTextColor(Color.WHITE)
        }
        val pinSw = Switch(ctx).apply {
            isChecked = chosenPinned
            setOnCheckedChangeListener { _, isChecked -> chosenPinned = isChecked }
        }
        pinRow.addView(pinLbl, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        pinRow.addView(pinSw)
        wrap.addView(pinRow)

        val builder = AlertDialog.Builder(ctx)
            .setTitle("Chỉnh sửa LUT")
            .setView(wrap)
            .setPositiveButton("Lưu") { _, _ ->
                val newName = nameInput.text.toString().trim()
                val custom = if (newName == lut.name) null else newName.takeIf { it.isNotBlank() }
                catalog.updateEntry(lut.id, custom, chosenCatId, chosenPinned, chosenIntensity)
                refresh()
                onCatalogChanged()
                if (activeLutId == lut.id) onSelectLut(lut)
            }
            .setNegativeButton("Hủy", null)

        if (lut.isUserImported) {
            builder.setNeutralButton("Xóa file") { _, _ ->
                AlertDialog.Builder(ctx)
                    .setTitle("Xóa LUT?")
                    .setMessage("Xóa vĩnh viễn \"${catalog.displayName(lut)}.cube\" khỏi máy?")
                    .setPositiveButton("Xóa") { _, _ ->
                        catalog.removeEntry(lut.id)
                        onDeleteLut(lut)
                    }
                    .setNegativeButton("Hủy", null)
                    .show()
            }
        }
        builder.show()
    }

    private fun wrapDialogInput(v: View): FrameLayout = FrameLayout(ctx).apply {
        setPadding(dp(18), dp(8), dp(18), dp(4))
        addView(v)
    }

    private fun dp(v: Int): Int = (v * density).roundToInt()

    private fun roundBox(fill: Int, stroke: Int = Color.TRANSPARENT, radiusDp: Int = 12): GradientDrawable =
        GradientDrawable().apply {
            setColor(fill)
            cornerRadius = dp(radiusDp).toFloat()
            if (stroke != Color.TRANSPARENT) setStroke(dp(1), stroke)
        }
}
