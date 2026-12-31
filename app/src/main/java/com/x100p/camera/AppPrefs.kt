package com.x100p.camera

import android.content.Context
import android.graphics.Color

enum class UiLayoutStyle(val key: String, val label: String, val desc: String) {
    LEICA_MINIMAL("leica", "Leica Tối giản", "Khung ngắm sạch, ít nút nhất"),
    HASSELBLAD_PRO("hassel", "Hasselblad Pro", "Thanh tham số tay & thước xoay luôn sẵn sàng"),
    FAMILIAR("familiar", "Quen thuộc", "Dải chế độ chữ giống app camera gốc");

    companion object {
        fun fromKey(k: String?): UiLayoutStyle = values().firstOrNull { it.key == k } ?: FAMILIAR
    }
}

enum class AspectRatioOption(
    val key: String,
    val label: String,
    val longOverShort: Float?,
    val forceWidescreen: Boolean = false
) {
    RATIO_4_3("4:3", "4:3", null, false),
    RATIO_1_1("1:1", "1:1", 1.0f, false),
    RATIO_16_9("16:9", "16:9", 16f / 9f, false),
    RATIO_CINE("2.39:1", "2.39:1", 2.39f, true),
    RATIO_XPAN("xpan", "XPAN", 65f / 24f, true),
    RATIO_FULL("full", "Full", -1f, false);

    companion object {
        fun fromKey(k: String?): AspectRatioOption = values().firstOrNull { it.key == k } ?: RATIO_4_3
    }
}

enum class UiThemeStyle(val key: String, val label: String, val desc: String) {
    CLASSIC_DARK("classic", "Đen cổ điển", "Tông kính đen sâu — chỉnh độ trong suốt bằng thanh trượt bên dưới"),
    TRANSPARENT_GLASS("transparent", "Trong suốt", "Kính mờ sáng trong toàn viền cho mọi tỷ lệ (4:3, 1:1, 16:9, XPAN, Full)"),
    SOFT_SLATE("slate", "Xám than", "Tông kính xám xanh studio dịu mắt — chỉnh độ trong suốt tùy ý");

    companion object {
        fun fromKey(k: String?): UiThemeStyle = values().firstOrNull { it.key == k } ?: CLASSIC_DARK
    }
}

enum class AccentColorOption(val key: String, val label: String, val color: Int, val onColor: Int) {
    AMBER("amber", "Vàng", 0xFFE5A93B.toInt(), Color.BLACK),
    HASSEL_ORANGE("orange", "Cam", 0xFFF39C2B.toInt(), Color.BLACK),
    LEICA_RED("red", "Đỏ", 0xFFE03A3E.toInt(), Color.WHITE),
    ICE_CYAN("cyan", "Xanh", 0xFF38BDF8.toInt(), Color.BLACK),
    PURE_WHITE("white", "Trắng", Color.WHITE, Color.BLACK);

    companion object {
        fun fromKey(k: String?): AccentColorOption = values().firstOrNull { it.key == k } ?: AMBER
    }
}

enum class WatermarkStyle(val key: String, val label: String, val desc: String) {
    OFF("off", "Tắt", "Ảnh thuần không chèn viền thông số"),
    LEICA_WHITE("leica_white", "Trắng cổ điển", "Dải trắng sang trọng kiểu Leica / ZEISS kèm EXIF & tên LUT"),
    DARK_STUDIO("dark_studio", "Đen Studio", "Dải đen than tinh tế kèm EXIF & tên LUT (hợp ảnh đêm/đường phố)"),
    FILM_BORDER("film_border", "Phim 35mm", "Viền đen 4 cạnh + mã cuộn phim cam hổ phách kiểu scan lab");

    companion object {
        fun fromKey(k: String?): WatermarkStyle = values().firstOrNull { it.key == k } ?: OFF
    }
}

enum class ShootingMode(val key: String, val label: String, val shortTag: String, val desc: String) {
    STANDARD("std", "Chuẩn", "Chuẩn", "Xử lý cân bằng mặc định của cảm biến"),
    NATURAL("natural", "Tự nhiên", "Tự nhiên", "Tắt làm nét gắt & giảm khử nhiễu bệt — giữ chất quang học"),
    STREET("street", "Đường phố", "Phố", "Fastshot khóa khoảng nét nhanh (Snap Focus) + tiêu cự 28/35/50/85mm + tốc cao"),
    STAGE("stage", "Sân khấu", "S.Khấu", "Chống cháy đèn spotlight (-0.7 EV) + ưu tiên tốc cao bắt chuyển động"),
    MACRO("macro", "Macro APO", "Macro", "Chụp cận cảnh với kính lúp lấy nét 2.8x & viền báo nét tự động");

    companion object {
        fun fromKey(k: String?): ShootingMode = values().firstOrNull { it.key == k } ?: STANDARD
    }
}

enum class CaptureMode(val key: String, val label: String) {
    PHOTO("photo", "ẢNH"),
    VIDEO("video", "VIDEO");

    companion object {
        fun fromKey(k: String?): CaptureMode = values().firstOrNull { it.key == k } ?: PHOTO
    }
}

enum class VideoResolution(val key: String, val label: String, val shortLabel: String, val longEdge: Int) {
    UHD_4K("4k", "4K UHD", "4K", 3840),
    FHD_1080("1080p", "1080p FHD", "FHD", 1920);

    companion object {
        fun fromKey(k: String?): VideoResolution = values().firstOrNull { it.key == k } ?: UHD_4K
    }
}

enum class VideoFps(val fps: Int, val label: String) {
    FPS_24(24, "24p"),
    FPS_30(30, "30p"),
    FPS_60(60, "60p");

    companion object {
        fun fromFps(v: Int): VideoFps = values().firstOrNull { it.fps == v } ?: FPS_30
    }
}

enum class VideoCodecOption(val key: String, val label: String, val shortLabel: String, val mime: String) {
    HEVC("hevc", "HEVC (H.265)", "HEVC", "video/hevc"),
    AVC("avc", "H.264 (AVC)", "H.264", "video/avc");

    companion object {
        fun fromKey(k: String?): VideoCodecOption = values().firstOrNull { it.key == k } ?: HEVC
    }
}

enum class VideoBitrateOption(val mbps: Int, val label: String) {
    MBPS_25(25, "25M"),
    MBPS_50(50, "50M"),
    MBPS_80(80, "80M");

    companion object {
        fun fromMbps(v: Int): VideoBitrateOption = values().firstOrNull { it.mbps == v } ?: MBPS_50
    }
}

enum class AnamorphicOption(val key: String, val factor: Float, val label: String) {
    OFF("off", 1.0f, "Tắt"),
    X1_33("1.33", 1.33f, "1.33×"),
    X1_55("1.55", 1.55f, "1.55×");

    companion object {
        fun fromKey(k: String?): AnamorphicOption = values().firstOrNull { it.key == k } ?: OFF
    }
}

data class FilmStyleParams(
    val mist: Float = 0f,
    val grain: Float = 0f,
    val vignette: Float = 0f,
    val contrast: Float = 0f,
    val warmth: Float = 0f,
    val monochrome: Boolean = false
) {
    val isIdentity: Boolean
        get() = mist < 0.005f && grain < 0.005f && vignette < 0.005f &&
            kotlin.math.abs(contrast) < 0.005f && kotlin.math.abs(warmth) < 0.005f && !monochrome
}

data class AppConfig(
    val layoutStyle: UiLayoutStyle = UiLayoutStyle.FAMILIAR,
    val swipeToChangeMode: Boolean = true,
    val showIconLabels: Boolean = true,
    val paramBarSlots: List<String> = DEFAULT_PARAM_SLOTS,
    val dialHaptics: Boolean = true,
    val aspectRatio: AspectRatioOption = AspectRatioOption.RATIO_4_3,
    val themeStyle: UiThemeStyle = UiThemeStyle.CLASSIC_DARK,
    val accent: AccentColorOption = AccentColorOption.AMBER,
    val glassOpacityPct: Int = 38,
    val showGrid: Boolean = false,
    val showTelemetry: Boolean = true,
    val showZoomSlider: Boolean = false,
    val volumeShutter: Boolean = true,
    val jpegQuality: Int = 96,
    val watermarkStyle: WatermarkStyle = WatermarkStyle.OFF,
    val showFocusPeaking: Boolean = false,
    val autoPeakingOnMf: Boolean = true,
    val showZebra: Boolean = false,
    val showLeveler: Boolean = false,
    val showHistogram: Boolean = false,
    val timerSeconds: Int = 0,
    val mistPct: Int = 0,
    val grainPct: Int = 0,
    val vignettePct: Int = 0,
    val contrastOffset: Int = 0,
    val warmthOffset: Int = 0,
    val monochromeMode: Boolean = false,
    // v2.6 Cinema Video settings
    val videoResolution: VideoResolution = VideoResolution.UHD_4K,
    val videoFps: VideoFps = VideoFps.FPS_30,
    val videoCodec: VideoCodecOption = VideoCodecOption.HEVC,
    val videoBitrate: VideoBitrateOption = VideoBitrateOption.MBPS_50,
    val videoBakeLut: Boolean = true,
    val videoAnamorphic: AnamorphicOption = AnamorphicOption.OFF,
    val videoStabilization: Boolean = true,
    val showFalseColor: Boolean = false
) {
    companion object {
        val ALL_PARAM_SLOTS = listOf("mode", "iso", "shutter", "ev", "wb", "focus", "format")
        val DEFAULT_PARAM_SLOTS = ALL_PARAM_SLOTS
    }

    fun toFilmParams(): FilmStyleParams = FilmStyleParams(
        mist = (mistPct.coerceIn(0, 100)) / 100f,
        grain = (grainPct.coerceIn(0, 100)) / 100f,
        vignette = (vignettePct.coerceIn(0, 100)) / 100f,
        contrast = (contrastOffset.coerceIn(-50, 50)) / 100f,
        warmth = (warmthOffset.coerceIn(-50, 50)) / 100f,
        monochrome = monochromeMode
    )

    fun withStyleRecommendations(style: UiLayoutStyle): AppConfig = when (style) {
        UiLayoutStyle.LEICA_MINIMAL -> copy(
            layoutStyle = style,
            accent = AccentColorOption.LEICA_RED,
            glassOpacityPct = 55,
            showGrid = false,
            showHistogram = false,
            showZoomSlider = false,
            swipeToChangeMode = true
        )
        UiLayoutStyle.HASSELBLAD_PRO -> copy(
            layoutStyle = style,
            accent = AccentColorOption.HASSEL_ORANGE,
            showHistogram = true,
            autoPeakingOnMf = true,
            showZebra = true,
            dialHaptics = true
        )
        UiLayoutStyle.FAMILIAR -> copy(
            layoutStyle = style,
            showGrid = false,
            showHistogram = false,
            showIconLabels = true,
            swipeToChangeMode = true
        )
    }
}

object AppPrefs {
    private const val PREF_NAME = "x100p_settings"
    const val APP_VERSION = "2.6"

    fun load(ctx: Context): AppConfig {
        val p = ctx.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        val rawSlots = p.getString("param_bar_slots", null)
        val parsedSlots = rawSlots?.split(",")
            ?.map { it.trim() }
            ?.filter { it in AppConfig.ALL_PARAM_SLOTS }
            ?.distinct()
            ?.takeIf { it.size >= 5 }
            ?: AppConfig.DEFAULT_PARAM_SLOTS

        return AppConfig(
            layoutStyle = UiLayoutStyle.fromKey(p.getString("layout_style", UiLayoutStyle.FAMILIAR.key)),
            swipeToChangeMode = p.getBoolean("swipe_mode", true),
            showIconLabels = p.getBoolean("icon_labels", true),
            paramBarSlots = parsedSlots,
            dialHaptics = p.getBoolean("dial_haptics", true),
            aspectRatio = AspectRatioOption.fromKey(p.getString("aspect_ratio", AspectRatioOption.RATIO_4_3.key)),
            themeStyle = UiThemeStyle.fromKey(p.getString("theme_style", UiThemeStyle.CLASSIC_DARK.key)),
            accent = AccentColorOption.fromKey(p.getString("accent", AccentColorOption.AMBER.key)),
            glassOpacityPct = p.getInt("glass_opacity", 38).coerceIn(0, 100),
            showGrid = p.getBoolean("show_grid", false),
            showTelemetry = p.getBoolean("show_telemetry", true),
            showZoomSlider = p.getBoolean("show_zoom_slider", false),
            volumeShutter = p.getBoolean("volume_shutter", true),
            jpegQuality = p.getInt("jpeg_quality", 96).coerceIn(85, 100),
            watermarkStyle = WatermarkStyle.fromKey(p.getString("watermark_style", WatermarkStyle.OFF.key)),
            showFocusPeaking = p.getBoolean("show_focus_peaking", false),
            autoPeakingOnMf = p.getBoolean("auto_peaking_mf", true),
            showZebra = p.getBoolean("show_zebra", false),
            showLeveler = p.getBoolean("show_leveler", false),
            showHistogram = p.getBoolean("show_histogram", false),
            timerSeconds = p.getInt("timer_seconds", 0).let { if (it in listOf(0, 3, 5, 10)) it else 0 },
            mistPct = p.getInt("mist_pct", 0).coerceIn(0, 100),
            grainPct = p.getInt("grain_pct", 0).coerceIn(0, 100),
            vignettePct = p.getInt("vignette_pct", 0).coerceIn(0, 100),
            contrastOffset = p.getInt("contrast_offset", 0).coerceIn(-50, 50),
            warmthOffset = p.getInt("warmth_offset", 0).coerceIn(-50, 50),
            monochromeMode = p.getBoolean("monochrome_mode", false),
            videoResolution = VideoResolution.fromKey(p.getString("vid_res", VideoResolution.UHD_4K.key)),
            videoFps = VideoFps.fromFps(p.getInt("vid_fps", 30)),
            videoCodec = VideoCodecOption.fromKey(p.getString("vid_codec", VideoCodecOption.HEVC.key)),
            videoBitrate = VideoBitrateOption.fromMbps(p.getInt("vid_bitrate", 50)),
            videoBakeLut = p.getBoolean("vid_bake_lut", true),
            videoAnamorphic = AnamorphicOption.fromKey(p.getString("vid_anamorphic", AnamorphicOption.OFF.key)),
            videoStabilization = p.getBoolean("vid_stab", true),
            showFalseColor = p.getBoolean("show_false_color", false)
        )
    }

    fun save(ctx: Context, cfg: AppConfig) {
        ctx.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE).edit()
            .putString("layout_style", cfg.layoutStyle.key)
            .putBoolean("swipe_mode", cfg.swipeToChangeMode)
            .putBoolean("icon_labels", cfg.showIconLabels)
            .putString("param_bar_slots", cfg.paramBarSlots.joinToString(","))
            .putBoolean("dial_haptics", cfg.dialHaptics)
            .putString("aspect_ratio", cfg.aspectRatio.key)
            .putString("theme_style", cfg.themeStyle.key)
            .putString("accent", cfg.accent.key)
            .putInt("glass_opacity", cfg.glassOpacityPct)
            .putBoolean("show_grid", cfg.showGrid)
            .putBoolean("show_telemetry", cfg.showTelemetry)
            .putBoolean("show_zoom_slider", cfg.showZoomSlider)
            .putBoolean("volume_shutter", cfg.volumeShutter)
            .putInt("jpeg_quality", cfg.jpegQuality)
            .putString("watermark_style", cfg.watermarkStyle.key)
            .putBoolean("show_focus_peaking", cfg.showFocusPeaking)
            .putBoolean("auto_peaking_mf", cfg.autoPeakingOnMf)
            .putBoolean("show_zebra", cfg.showZebra)
            .putBoolean("show_leveler", cfg.showLeveler)
            .putBoolean("show_histogram", cfg.showHistogram)
            .putInt("timer_seconds", cfg.timerSeconds)
            .putInt("mist_pct", cfg.mistPct)
            .putInt("grain_pct", cfg.grainPct)
            .putInt("vignette_pct", cfg.vignettePct)
            .putInt("contrast_offset", cfg.contrastOffset)
            .putInt("warmth_offset", cfg.warmthOffset)
            .putBoolean("monochrome_mode", cfg.monochromeMode)
            .putString("vid_res", cfg.videoResolution.key)
            .putInt("vid_fps", cfg.videoFps.fps)
            .putString("vid_codec", cfg.videoCodec.key)
            .putInt("vid_bitrate", cfg.videoBitrate.mbps)
            .putBoolean("vid_bake_lut", cfg.videoBakeLut)
            .putString("vid_anamorphic", cfg.videoAnamorphic.key)
            .putBoolean("vid_stab", cfg.videoStabilization)
            .putBoolean("show_false_color", cfg.showFalseColor)
            .apply()
    }
}
