package com.x100p.camera

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import kotlin.math.roundToInt

/**
 * Modular Vietnamese general settings sheet (v2.2 — 3 Switchable UI Layout Styles).
 */
class SettingsOverlay(
    private val ctx: Context,
    initialConfig: AppConfig,
    private val onConfigChanged: (AppConfig) -> Unit,
    private val onClose: () -> Unit
) : FrameLayout(ctx) {

    private var config = initialConfig
    private val density = ctx.resources.displayMetrics.density
    private val contentLayout: LinearLayout

    init {
        setBackgroundColor(0x99000000.toInt())
        isClickable = true
        setOnClickListener { onClose() }

        val card = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            background = roundBox(0xF215171C.toInt(), 0x33FFFFFF, 20)
            setPadding(dp(16), dp(14), dp(16), dp(14))
            isClickable = true
        }

        val header = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(10))
        }
        val titleWrap = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        val title = TextView(ctx).apply {
            text = "Cài đặt chung"
            textSize = 17f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
        }
        val verBadge = TextView(ctx).apply {
            text = "x100p v${AppPrefs.APP_VERSION} • ${config.layoutStyle.label}"
            textSize = 10.5f
            typeface = Typeface.MONOSPACE
            setTextColor(config.accent.color)
        }
        titleWrap.addView(title)
        titleWrap.addView(verBadge)

        val closeBtn = TextView(ctx).apply {
            text = "Xong"
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(config.accent.onColor)
            background = roundBox(config.accent.color, radiusDp = 14)
            setPadding(dp(14), dp(6), dp(14), dp(6))
            setOnClickListener { onClose() }
        }
        header.addView(titleWrap, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        header.addView(closeBtn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        card.addView(header)

        contentLayout = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        val scroll = ScrollView(ctx).apply {
            isVerticalScrollBarEnabled = false
            addView(contentLayout)
        }
        card.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))

        val isLand = ctx.resources.displayMetrics.widthPixels > ctx.resources.displayMetrics.heightPixels
        val lp = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT, Gravity.BOTTOM).apply {
            leftMargin = dp(if (isLand) 56 else 10)
            rightMargin = dp(if (isLand) 56 else 10)
            bottomMargin = dp(10)
            topMargin = dp(if (isLand) 12 else 44)
        }
        addView(card, lp)

        rebuildRows(closeBtn, verBadge)
    }

    private fun update(newCfg: AppConfig, closeBtn: TextView, verBadge: TextView) {
        config = newCfg
        AppPrefs.save(ctx, config)
        closeBtn.setTextColor(config.accent.onColor)
        closeBtn.background = roundBox(config.accent.color, radiusDp = 14)
        verBadge.text = "x100p v${AppPrefs.APP_VERSION} • ${config.layoutStyle.label}"
        verBadge.setTextColor(config.accent.color)
        onConfigChanged(config)
        rebuildRows(closeBtn, verBadge)
    }

    private fun rebuildRows(closeBtn: TextView, verBadge: TextView) {
        contentLayout.removeAllViews()

        // --- Section 1: Khung hình, Watermark & Giao diện ---
        addSectionTitle("KHUNG HÌNH, WATERMARK & GIAO DIỆN")

        // 5.1 Layout Style Picker with miniature preview schematics (A / B / C)
        addLayoutStylePicker(closeBtn, verBadge)

        // 5.2 Per-style contextual options
        when (config.layoutStyle) {
            UiLayoutStyle.LEICA_MINIMAL -> {
                addToggleRow(
                    title = "Vuốt ngang trên khung để đổi chế độ",
                    subtitle = "Vuốt trái/phải đổi nhanh Chuẩn ↔ Tự nhiên ↔ Phố ↔ Sân khấu ↔ Macro",
                    checked = config.swipeToChangeMode,
                    onToggle = { on -> update(config.copy(swipeToChangeMode = on), closeBtn, verBadge) }
                )
                addApplyPresetRow(
                    title = "Gợi ý mặc định Leica Tối giản",
                    subtitle = "Đặt màu Đỏ Leica, kính mờ 55%, ẩn lưới & biểu đồ cho khung ngắm sạch nhất",
                    buttonText = "Áp dụng gợi ý",
                    onClick = { update(config.withStyleRecommendations(UiLayoutStyle.LEICA_MINIMAL), closeBtn, verBadge) }
                )
            }
            UiLayoutStyle.HASSELBLAD_PRO -> {
                addParamSlotsPicker(closeBtn, verBadge)
                addToggleRow(
                    title = "Rung nhẹ khi xoay thước tham số",
                    subtitle = "Phản hồi xúc giác từng nấc (CLOCK_TICK) khi kéo thước ISO / Tốc / EV / Nét",
                    checked = config.dialHaptics,
                    onToggle = { on -> update(config.copy(dialHaptics = on), closeBtn, verBadge) }
                )
                addApplyPresetRow(
                    title = "Gợi ý mặc định Hasselblad Pro",
                    subtitle = "Đặt màu Cam Hasselblad, bật Biểu đồ sáng, Zebra & Kính lúp khi lấy nét tay",
                    buttonText = "Áp dụng gợi ý",
                    onClick = { update(config.withStyleRecommendations(UiLayoutStyle.HASSELBLAD_PRO), closeBtn, verBadge) }
                )
            }
            UiLayoutStyle.FAMILIAR -> {
                addToggleRow(
                    title = "Vuốt ngang trên khung để đổi chế độ",
                    subtitle = "Vuốt trái/phải để chuyển nhanh giữa các chế độ chụp",
                    checked = config.swipeToChangeMode,
                    onToggle = { on -> update(config.copy(swipeToChangeMode = on), closeBtn, verBadge) }
                )
                addToggleRow(
                    title = "Hiện nhãn chữ dưới icon",
                    subtitle = "Hiển thị chú thích nhỏ (Đèn, 4:3, JPG, LUT…) bên dưới nút công cụ",
                    checked = config.showIconLabels,
                    onToggle = { on -> update(config.copy(showIconLabels = on), closeBtn, verBadge) }
                )
            }
        }

        addMultiRowChoice(
            title = "Tỷ lệ khung hình ảnh chụp",
            subtitle = when (config.aspectRatio) {
                AspectRatioOption.RATIO_4_3 -> "Chuẩn cảm biến 4:3 (độ phân giải tối đa 12.5MP)"
                AspectRatioOption.RATIO_1_1 -> "Khung vuông 1:1 (ngắm xuyên ngoài khung 4:3)"
                AspectRatioOption.RATIO_16_9 -> "Màn rộng 16:9 (ngắm xuyên ngoài khung 4:3)"
                AspectRatioOption.RATIO_CINE -> "Điện ảnh Anamorphic 2.39:1 (luôn ngang chuẩn cinema)"
                AspectRatioOption.RATIO_XPAN -> "Hasselblad XPAN 65:24 (khung toàn cảnh điện ảnh)"
                AspectRatioOption.RATIO_FULL -> "Full màn hình (tràn viền toàn bộ)"
            },
            columns = 3,
            options = AspectRatioOption.values().map { it.label to (it == config.aspectRatio) },
            onSelect = { idx ->
                update(config.copy(aspectRatio = AspectRatioOption.values()[idx]), closeBtn, verBadge)
            }
        )

        addMultiRowChoice(
            title = "Khung Watermark thông số EXIF",
            subtitle = config.watermarkStyle.desc,
            columns = 2,
            options = WatermarkStyle.values().map { it.label to (it == config.watermarkStyle) },
            onSelect = { idx ->
                update(config.copy(watermarkStyle = WatermarkStyle.values()[idx]), closeBtn, verBadge)
            }
        )

        addMultiRowChoice(
            title = "Phong cách màu giao diện",
            subtitle = config.themeStyle.desc,
            columns = 3,
            options = UiThemeStyle.values().map { it.label to (it == config.themeStyle) },
            onSelect = { idx ->
                val chosenTheme = UiThemeStyle.values()[idx]
                val nextOpacity = when {
                    chosenTheme == UiThemeStyle.TRANSPARENT_GLASS && config.glassOpacityPct > 55 -> 32
                    else -> config.glassOpacityPct
                }
                update(config.copy(themeStyle = chosenTheme, glassOpacityPct = nextOpacity), closeBtn, verBadge)
            }
        )

        addSliderRow(
            title = "Độ mờ nền kính & viền ngoài",
            subtitle = "0% = kính cực trong thấy rõ ngoài khung • 100% = viền đặc",
            valueText = "${config.glassOpacityPct}%",
            max = 100,
            progress = config.glassOpacityPct,
            onChanged = { pct ->
                config = config.copy(glassOpacityPct = pct)
                AppPrefs.save(ctx, config)
                onConfigChanged(config)
            }
        )

        addAccentRow(closeBtn, verBadge)

        // --- Section 2: Công cụ hỗ trợ Pro ---
        addSectionTitle("CÔNG CỤ HỖ TRỢ PRO (MASTER ASSIST)")

        addToggleRow(
            title = "Viền báo nét (Focus Peaking)",
            subtitle = "Tô sáng đỏ cạnh sắc nét thời gian thực (chỉ trên màn ngắm)",
            checked = config.showFocusPeaking,
            onToggle = { on -> update(config.copy(showFocusPeaking = on), closeBtn, verBadge) }
        )

        addToggleRow(
            title = "Kính lúp 2.8× & Peaking tự động khi lấy nét tay",
            subtitle = "Tự phóng đại tâm ảnh khi xoay thước hoặc kéo thanh nét MF / Macro",
            checked = config.autoPeakingOnMf,
            onToggle = { on -> update(config.copy(autoPeakingOnMf = on), closeBtn, verBadge) }
        )

        addToggleRow(
            title = "Vạch báo cháy sáng (Zebra Highlights)",
            subtitle = "Hiện sọc chéo cảnh báo vùng trắng gắt > 96.5%",
            checked = config.showZebra,
            onToggle = { on -> update(config.copy(showZebra = on), closeBtn, verBadge) }
        )

        addToggleRow(
            title = "Thước cân bằng điện tử (Leveler)",
            subtitle = "Đường chân trời tâm ảnh (tự ẩn tạm khi chạm lấy nét / kéo sáng)",
            checked = config.showLeveler,
            onToggle = { on -> update(config.copy(showLeveler = on), closeBtn, verBadge) }
        )

        addToggleRow(
            title = "Biểu đồ sáng trực tiếp (Live Histogram)",
            subtitle = "Biểu đồ RGB + Luma góc khung ngắm (chạm biểu đồ để đổi kiểu)",
            checked = config.showHistogram,
            onToggle = { on -> update(config.copy(showHistogram = on), closeBtn, verBadge) }
        )

        addToggleRow(
            title = "Lưới bố cục 3×3",
            subtitle = "Hiện lưới chia phần ba bên trong khung ảnh chụp",
            checked = config.showGrid,
            onToggle = { on -> update(config.copy(showGrid = on), closeBtn, verBadge) }
        )

        if (config.layoutStyle == UiLayoutStyle.FAMILIAR) {
            addToggleRow(
                title = "Thanh kéo zoom",
                subtitle = "Hiện thêm thanh trượt thu phóng phía trên viên nhộng ống kính",
                checked = config.showZoomSlider,
                onToggle = { on -> update(config.copy(showZoomSlider = on), closeBtn, verBadge) }
            )
        }

        addToggleRow(
            title = "Thanh thông số EXIF trực tiếp",
            subtitle = "Hiện tiêu cự, khẩu độ, ISO, tốc độ màn trập trên khung ngắm",
            checked = config.showTelemetry,
            onToggle = { on -> update(config.copy(showTelemetry = on), closeBtn, verBadge) }
        )

        // --- Section 3: Máy ảnh, Hẹn giờ & Lưu ảnh ---
        addSectionTitle("MÁY ẢNH, HẸN GIỜ & LƯU ẢNH")

        val timers = listOf(0 to "Tắt", 3 to "3 giây", 5 to "5 giây", 10 to "10 giây")
        addMultiRowChoice(
            title = "Hẹn giờ bấm chụp (Self-Timer)",
            subtitle = "Vòng đếm ngược quanh nút chụp • Nhấn giữ nút chụp để Burst liên tiếp",
            columns = 4,
            options = timers.map { (sec, lbl) -> lbl to (sec == config.timerSeconds) },
            onSelect = { idx -> update(config.copy(timerSeconds = timers[idx].first), closeBtn, verBadge) }
        )

        val qualities = listOf(90, 96, 100)
        addMultiRowChoice(
            title = "Chất lượng ảnh JPEG",
            subtitle = "Mức 96% cân bằng tốt giữa độ nét và dung lượng",
            columns = 3,
            options = qualities.map { "$it%" to (it == config.jpegQuality) },
            onSelect = { idx -> update(config.copy(jpegQuality = qualities[idx]), closeBtn, verBadge) }
        )

        addToggleRow(
            title = "Chụp bằng phím âm lượng",
            subtitle = "Nhấn Tăng/Giảm âm lượng để bấm chụp nhanh",
            checked = config.volumeShutter,
            onToggle = { on -> update(config.copy(volumeShutter = on), closeBtn, verBadge) }
        )

        // --- Section 4: Phiên bản & Dữ liệu ---
        addSectionTitle("QUAY VIDEO ĐIỆN ẢNH")
        addMultiRowChoice(
            title = "Độ phân giải video",
            subtitle = "Xuất đúng tỷ lệ khung hình thật (16:9, 2.39:1, XPAN, 4:3, 1:1)",
            columns = 2,
            options = VideoResolution.values().map { it.label to (it == config.videoResolution) },
            onSelect = { idx -> update(config.copy(videoResolution = VideoResolution.values()[idx]), closeBtn, verBadge) }
        )

        addMultiRowChoice(
            title = "Tốc độ khung hình (FPS)",
            subtitle = "24p điện ảnh • 30p tiêu chuẩn (đủ 3 ống kính) • 60p mượt (khóa ống 0.6x)",
            columns = 3,
            options = VideoFps.values().map { it.label to (it == config.videoFps) },
            onSelect = { idx -> update(config.copy(videoFps = VideoFps.values()[idx]), closeBtn, verBadge) }
        )

        addToggleRow(
            title = "Nướng 3D LUT & hiệu ứng Phim vào video",
            subtitle = "Bật: ghi thẳng 41 LUT + Pro-Mist + Grain vào MP4 • Tắt: chỉ xem trước, ghi gốc",
            checked = config.videoBakeLut,
            onToggle = { on -> update(config.copy(videoBakeLut = on), closeBtn, verBadge) }
        )

        addMultiRowChoice(
            title = "Anamorphic De-squeeze",
            subtitle = "Giãn ngang hình ảnh trực tiếp trong GPU khi gắn ống kính Anamorphic",
            columns = 3,
            options = AnamorphicOption.values().map { it.label to (it == config.videoAnamorphic) },
            onSelect = { idx -> update(config.copy(videoAnamorphic = AnamorphicOption.values()[idx]), closeBtn, verBadge) }
        )

        val codecIdx = when {
            config.videoCodec == VideoCodecOption.AVC -> 3
            config.videoBitrate == VideoBitrateOption.MBPS_25 -> 0
            config.videoBitrate == VideoBitrateOption.MBPS_80 -> 2
            else -> 1
        }
        val codecOpts = listOf("HEVC 25M", "HEVC 50M", "HEVC 80M", "H.264 50M")
        addMultiRowChoice(
            title = "Chuẩn nén & Bitrate",
            subtitle = "HEVC tiết kiệm dung lượng hơn H.264 ở cùng độ nét",
            columns = 4,
            options = codecOpts.mapIndexed { i, lbl -> lbl to (i == codecIdx) },
            onSelect = { idx ->
                val next = when (idx) {
                    0 -> config.copy(videoCodec = VideoCodecOption.HEVC, videoBitrate = VideoBitrateOption.MBPS_25)
                    2 -> config.copy(videoCodec = VideoCodecOption.HEVC, videoBitrate = VideoBitrateOption.MBPS_80)
                    3 -> config.copy(videoCodec = VideoCodecOption.AVC, videoBitrate = VideoBitrateOption.MBPS_50)
                    else -> config.copy(videoCodec = VideoCodecOption.HEVC, videoBitrate = VideoBitrateOption.MBPS_50)
                }
                update(next, closeBtn, verBadge)
            }
        )

        addToggleRow(
            title = "Chống rung Video (OIS + Preview EIS)",
            subtitle = "Kích hoạt chống rung quang học & chống rung khung ngắm của vivo X100 Pro",
            checked = config.videoStabilization,
            onToggle = { on -> update(config.copy(videoStabilization = on), closeBtn, verBadge) }
        )

        addToggleRow(
            title = "False Color (Màu giả phơi sáng IRE)",
            subtitle = "Giám sát da người (Hồng), 18% xám (Xanh lá), cháy sáng (Đỏ) — chỉ hiện preview",
            checked = config.showFalseColor,
            onToggle = { on -> update(config.copy(showFalseColor = on), closeBtn, verBadge) }
        )

        addSectionTitle("PHIÊN BẢN & DỮ LIỆU")
        addInfoRow("Phiên bản hiện tại", "x100p v${AppPrefs.APP_VERSION} (Sao lưu bản cũ tại Download/x100p_versions/)")
        addInfoRow("Thư mục lưu ảnh & video", "DCIM/x100p/ (JPEG, RAW DNG & Video MP4)")
        addInfoRow("Kho LUT & Công thức (Recipe)", "Android/data/com.x100p.camera/files/luts/")
    }

    private fun addLayoutStylePicker(closeBtn: TextView, verBadge: TextView) {
        val box = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            background = roundBox(0xFF20232B.toInt(), 0x1AFFFFFF, 12)
            setPadding(dp(12), dp(10), dp(12), dp(10))
        }
        val t = TextView(ctx).apply {
            text = "Phong cách bố cục"
            textSize = 13.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
        }
        val sub = TextView(ctx).apply {
            text = "Chọn cách sắp xếp nút & thông số — áp dụng ngay không khởi động lại camera"
            textSize = 11f
            setTextColor(0xFF9EA4B0.toInt())
            setPadding(0, dp(2), 0, dp(9))
        }
        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        val previews = mapOf(
            UiLayoutStyle.LEICA_MINIMAL to R.drawable.preview_layout_a,
            UiLayoutStyle.HASSELBLAD_PRO to R.drawable.preview_layout_b,
            UiLayoutStyle.FAMILIAR to R.drawable.preview_layout_c
        )
        UiLayoutStyle.values().forEachIndexed { idx, style ->
            val sel = style == config.layoutStyle
            val card = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                setPadding(dp(6), dp(7), dp(6), dp(7))
                background = roundBox(
                    if (sel) Color.argb(46, Color.red(config.accent.color), Color.green(config.accent.color), Color.blue(config.accent.color)) else 0xFF282C36.toInt(),
                    if (sel) config.accent.color else 0x22FFFFFF,
                    11
                )
                setOnClickListener {
                    // Section 5.2: Changing layout style does NOT overwrite user's accent/opacity/toggles!
                    update(config.copy(layoutStyle = style), closeBtn, verBadge)
                }
            }
            val img = ImageView(ctx).apply {
                setImageResource(previews[style] ?: R.drawable.preview_layout_c)
                scaleType = ImageView.ScaleType.FIT_CENTER
            }
            val name = TextView(ctx).apply {
                text = style.label
                textSize = 11f
                typeface = if (sel) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
                gravity = Gravity.CENTER
                setTextColor(if (sel) config.accent.color else Color.WHITE)
                setPadding(0, dp(5), 0, dp(2))
            }
            val desc = TextView(ctx).apply {
                text = style.desc
                textSize = 9.2f
                gravity = Gravity.CENTER
                maxLines = 2
                setTextColor(0xFF9EA4B0.toInt())
            }
            card.addView(img, LinearLayout.LayoutParams(dp(80), dp(42)))
            card.addView(name)
            card.addView(desc)
            row.addView(card, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f).apply {
                if (idx > 0) leftMargin = dp(6)
            })
        }
        box.addView(t)
        box.addView(sub)
        box.addView(row)
        contentLayout.addView(box, LinearLayout.LayoutParams(-1, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(8)
        })
    }

    private fun addParamSlotsPicker(closeBtn: TextView, verBadge: TextView) {
        val slotLabels = listOf(
            "mode" to "MODE", "iso" to "ISO", "shutter" to "Tốc",
            "ev" to "EV", "wb" to "WB", "focus" to "Nét", "format" to "RAW"
        )
        val box = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            background = roundBox(0xFF20232B.toInt(), 0x1AFFFFFF, 12)
            setPadding(dp(12), dp(10), dp(12), dp(10))
        }
        val t = TextView(ctx).apply {
            text = "Thanh tham số: ô hiển thị (chọn 5–7 ô)"
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            setPadding(0, 0, 0, dp(7))
        }
        val row = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
        slotLabels.forEachIndexed { idx, (key, lbl) ->
            val on = key in config.paramBarSlots
            val chip = TextView(ctx).apply {
                text = lbl
                textSize = 10.5f
                typeface = if (on) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
                gravity = Gravity.CENTER
                setTextColor(if (on) config.accent.onColor else Color.WHITE)
                background = roundBox(if (on) config.accent.color else 0xFF2C303A.toInt(), 0x22FFFFFF, 9)
                setPadding(dp(4), dp(6), dp(4), dp(6))
                setOnClickListener {
                    val next = config.paramBarSlots.toMutableList()
                    if (on) {
                        if (next.size <= 5) return@setOnClickListener
                        next.remove(key)
                    } else {
                        val ordered = AppConfig.ALL_PARAM_SLOTS.filter { it in next || it == key }
                        next.clear()
                        next.addAll(ordered)
                    }
                    update(config.copy(paramBarSlots = next), closeBtn, verBadge)
                }
            }
            row.addView(chip, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                if (idx > 0) leftMargin = dp(4)
            })
        }
        box.addView(t)
        box.addView(row)
        contentLayout.addView(box, LinearLayout.LayoutParams(-1, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(8)
        })
    }

    private fun addApplyPresetRow(title: String, subtitle: String, buttonText: String, onClick: () -> Unit) {
        val box = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = roundBox(0xFF20232B.toInt(), 0x1AFFFFFF, 12)
            setPadding(dp(12), dp(10), dp(12), dp(10))
        }
        val left = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        left.addView(TextView(ctx).apply {
            text = title; textSize = 12.5f; typeface = Typeface.DEFAULT_BOLD; setTextColor(Color.WHITE)
        })
        left.addView(TextView(ctx).apply {
            text = subtitle; textSize = 10.5f; setTextColor(0xFF9EA4B0.toInt())
        })
        val btn = TextView(ctx).apply {
            text = buttonText
            textSize = 11.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(config.accent.color)
            background = roundBox(
                Color.argb(46, Color.red(config.accent.color), Color.green(config.accent.color), Color.blue(config.accent.color)),
                config.accent.color, 10
            )
            setPadding(dp(11), dp(7), dp(11), dp(7))
            setOnClickListener { onClick() }
        }
        box.addView(left, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = dp(8) })
        box.addView(btn)
        contentLayout.addView(box, LinearLayout.LayoutParams(-1, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(8)
        })
    }

    private fun addSectionTitle(text: String) {
        val tv = TextView(ctx).apply {
            this.text = text
            textSize = 11f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(config.accent.color)
            setPadding(dp(2), dp(12), dp(2), dp(6))
        }
        contentLayout.addView(tv)
    }

    private fun addMultiRowChoice(
        title: String,
        subtitle: String,
        columns: Int,
        options: List<Pair<String, Boolean>>,
        onSelect: (Int) -> Unit
    ) {
        val box = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            background = roundBox(0xFF20232B.toInt(), 0x1AFFFFFF, 12)
            setPadding(dp(12), dp(10), dp(12), dp(10))
        }
        box.addView(TextView(ctx).apply {
            text = title; textSize = 13f; typeface = Typeface.DEFAULT_BOLD; setTextColor(Color.WHITE)
        })
        box.addView(TextView(ctx).apply {
            text = subtitle; textSize = 11f; setTextColor(0xFF9EA4B0.toInt()); setPadding(0, dp(2), 0, dp(8))
        })

        val chunks = options.withIndex().chunked(columns)
        chunks.forEachIndexed { rIdx, rowItems ->
            val row = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
            rowItems.forEachIndexed { cIdx, indexed ->
                val idx = indexed.index
                val (label, selected) = indexed.value
                val pill = TextView(ctx).apply {
                    text = label
                    textSize = 11.5f
                    typeface = if (selected) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
                    gravity = Gravity.CENTER
                    setTextColor(if (selected) config.accent.onColor else Color.WHITE)
                    background = roundBox(
                        if (selected) config.accent.color else 0xFF2C303A.toInt(),
                        if (selected) config.accent.color else 0x22FFFFFF,
                        10
                    )
                    setPadding(dp(6), dp(7), dp(6), dp(7))
                    setOnClickListener { onSelect(idx) }
                }
                row.addView(pill, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (cIdx > 0) leftMargin = dp(6)
                })
            }
            box.addView(row, LinearLayout.LayoutParams(-1, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                if (rIdx > 0) topMargin = dp(6)
            })
        }
        contentLayout.addView(box, LinearLayout.LayoutParams(-1, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(8)
        })
    }

    private fun addAccentRow(closeBtn: TextView, verBadge: TextView) {
        val box = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            background = roundBox(0xFF20232B.toInt(), 0x1AFFFFFF, 12)
            setPadding(dp(12), dp(10), dp(12), dp(10))
        }
        box.addView(TextView(ctx).apply {
            text = "Màu nhấn giao diện"; textSize = 13f; typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE); setPadding(0, 0, 0, dp(8))
        })
        val row = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
        AccentColorOption.values().forEachIndexed { idx, opt ->
            val selected = opt == config.accent
            val pill = TextView(ctx).apply {
                text = opt.label
                textSize = 11f
                typeface = if (selected) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
                gravity = Gravity.CENTER
                setTextColor(if (selected) opt.onColor else Color.WHITE)
                background = roundBox(if (selected) opt.color else 0xFF2C303A.toInt(), opt.color, 10)
                setPadding(dp(4), dp(7), dp(4), dp(7))
                setOnClickListener { update(config.copy(accent = opt), closeBtn, verBadge) }
            }
            row.addView(pill, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                if (idx > 0) leftMargin = dp(5)
            })
        }
        box.addView(row)
        contentLayout.addView(box, LinearLayout.LayoutParams(-1, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(8)
        })
    }

    private fun addSliderRow(title: String, subtitle: String? = null, valueText: String, max: Int, progress: Int, onChanged: (Int) -> Unit) {
        val box = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            background = roundBox(0xFF20232B.toInt(), 0x1AFFFFFF, 12)
            setPadding(dp(12), dp(10), dp(12), dp(8))
        }
        val top = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val v = TextView(ctx).apply {
            text = valueText; typeface = Typeface.MONOSPACE; textSize = 12f; setTextColor(config.accent.color)
        }
        top.addView(TextView(ctx).apply {
            text = title; textSize = 13f; typeface = Typeface.DEFAULT_BOLD; setTextColor(Color.WHITE)
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        top.addView(v)

        val sb = SeekBar(ctx).apply {
            this.max = max
            this.progress = progress
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, p: Int, fromUser: Boolean) {
                    if (fromUser) {
                        v.text = "$p%"
                        onChanged(p)
                    }
                }
                override fun onStartTrackingTouch(seekBar: SeekBar?) {}
                override fun onStopTrackingTouch(seekBar: SeekBar?) {}
            })
        }
        box.addView(top)
        if (!subtitle.isNullOrEmpty()) {
            box.addView(TextView(ctx).apply {
                text = subtitle; textSize = 11f; setTextColor(0xFF9EA4B0.toInt()); setPadding(0, dp(2), 0, dp(2))
            })
        }
        box.addView(sb, LinearLayout.LayoutParams(-1, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(4) })
        contentLayout.addView(box, LinearLayout.LayoutParams(-1, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(8)
        })
    }

    private fun addToggleRow(title: String, subtitle: String, checked: Boolean, onToggle: (Boolean) -> Unit) {
        val box = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = roundBox(0xFF20232B.toInt(), 0x1AFFFFFF, 12)
            setPadding(dp(12), dp(10), dp(12), dp(10))
        }
        val left = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        left.addView(TextView(ctx).apply {
            text = title; textSize = 13f; typeface = Typeface.DEFAULT_BOLD; setTextColor(Color.WHITE)
        })
        left.addView(TextView(ctx).apply {
            text = subtitle; textSize = 11f; setTextColor(0xFF9EA4B0.toInt())
        })
        val sw = Switch(ctx).apply {
            isChecked = checked
            setOnCheckedChangeListener { _, isChecked -> onToggle(isChecked) }
        }
        box.addView(left, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        box.addView(sw)
        contentLayout.addView(box, LinearLayout.LayoutParams(-1, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(8)
        })
    }

    private fun addInfoRow(title: String, value: String) {
        val box = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            background = roundBox(0xFF1A1D24.toInt(), 0x14FFFFFF, 10)
            setPadding(dp(12), dp(8), dp(12), dp(8))
        }
        box.addView(TextView(ctx).apply { text = title; textSize = 11.5f; setTextColor(0xFF9EA4B0.toInt()) })
        box.addView(TextView(ctx).apply { text = value; typeface = Typeface.MONOSPACE; textSize = 11f; setTextColor(Color.WHITE) })
        contentLayout.addView(box, LinearLayout.LayoutParams(-1, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(6)
        })
    }

    private fun dp(v: Int): Int = (v * density).roundToInt()

    private fun roundBox(fill: Int, stroke: Int = Color.TRANSPARENT, radiusDp: Int = 12): GradientDrawable =
        GradientDrawable().apply {
            setColor(fill)
            cornerRadius = dp(radiusDp).toFloat()
            if (stroke != Color.TRANSPARENT) setStroke(dp(1), stroke)
        }
}
