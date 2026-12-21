package com.quietpanel.app.ui

import android.content.Context
import android.graphics.Color
import android.hardware.display.DisplayManager
import android.os.Build
import android.view.Display
import java.util.Locale

/**
 * Adaptive display & theme engine for both OLED and LCD wall panels.
 *
 * Android does not expose a universal hardware API for OLED vs. LCD, so this uses
 * a best-effort device/display heuristic for Auto mode paired with an explicit manual override.
 */
object DisplayProfileManager {

    enum class DisplayMode(val key: String) {
        AUTO("auto"),
        OLED("oled"),
        LCD("lcd");

        companion object {
            fun fromKey(raw: String?): DisplayMode = when (raw?.trim()?.lowercase(Locale.US)) {
                "oled" -> OLED
                "lcd" -> LCD
                else -> AUTO
            }
        }
    }

    enum class PanelType { OLED, LCD }

    enum class ClockStyle(val key: String) {
        SWISS("swiss"),
        MONO("mono"),
        HAIRLINE("hairline");

        companion object {
            fun fromKey(raw: String?): ClockStyle = when (raw?.trim()?.lowercase(Locale.US)) {
                "mono" -> MONO
                "hairline" -> HAIRLINE
                else -> SWISS
            }
        }
    }

    enum class AccentTheme(val key: String) {
        BRASS("brass"),
        ICE("ice"),
        EMERALD("emerald"),
        PAPER("paper");

        companion object {
            fun fromKey(raw: String?): AccentTheme = when (raw?.trim()?.lowercase(Locale.US)) {
                "ice" -> ICE
                "emerald" -> EMERALD
                "paper" -> PAPER
                else -> BRASS
            }
        }
    }

    data class DetectedPanel(
        val type: PanelType,
        val reason: String
    )

    data class ThemePalette(
        val panelType: PanelType,
        val bgDay: Int,
        val bgNight: Int,
        val cardSurface: Int,
        val elevatedSurface: Int,
        val borderHairline: Int,
        val fgPrimary: Int,
        val fgSoft: Int,
        val fgMuted: Int,
        val nightLume: Int,
        val accent: Int,
        val accentDim: Int,
        val secondaryNightAlpha: Float,
        val enablePixelDrift: Boolean,
        val backlightFirstDim: Boolean,
        val useSubtleCardBorder: Boolean
    )

    @Volatile
    private var cachedDetection: DetectedPanel? = null

    fun detectPanel(context: Context): DetectedPanel {
        cachedDetection?.let { return it }

        val mfr = Build.MANUFACTURER.orEmpty().lowercase(Locale.US)
        val model = Build.MODEL.orEmpty().lowercase(Locale.US)
        val device = Build.DEVICE.orEmpty().lowercase(Locale.US)
        val combined = "$mfr $model $device"

        val detected = when {
            // Known OnePlus OLED devices (including OnePlus 6T: A6010/A6013/fajita)
            "fajita" in combined || "a6013" in combined || "a6010" in combined ->
                DetectedPanel(PanelType.OLED, "OnePlus 6T AMOLED")
            "oneplus" in mfr && (
                "enchilada" in combined || "a6003" in combined || "a6000" in combined ||
                    "guacamole" in combined || "hotdog" in combined || "instantnoodle" in combined ||
                    "kebab" in combined || "lemonade" in combined || "salami" in combined
                ) ->
                DetectedPanel(PanelType.OLED, "OnePlus AMOLED")

            // Known Samsung AMOLED phones & Tab S series
            "sm-t71" in combined || "sm-t81" in combined || "sm-t82" in combined ||
                "sm-t83" in combined || "sm-t86" in combined || "sm-t87" in combined ||
                "sm-t97" in combined || "sm-x70" in combined || "sm-x80" in combined ||
                "sm-x90" in combined ->
                DetectedPanel(PanelType.OLED, "Galaxy Tab AMOLED")
            "samsung" in mfr && (
                model.startsWith("sm-g") || model.startsWith("sm-s") ||
                    model.startsWith("sm-n") || model.startsWith("sm-f")
                ) ->
                DetectedPanel(PanelType.OLED, "Galaxy AMOLED")

            // Known Google Pixel OLED devices
            "google" in mfr && "tablet" !in combined ->
                DetectedPanel(PanelType.OLED, "Pixel OLED")
            "google" in mfr && "tablet" in combined ->
                DetectedPanel(PanelType.LCD, "Pixel Tablet LCD")

            // Known LCD wall tablets (Galaxy Tab A, Amazon Fire, Lenovo Tab, Nokia, etc.)
            "sm-t5" in combined || "sm-t2" in combined || "sm-x2" in combined ||
                "sm-p6" in combined || "sm-t73" in combined ->
                DetectedPanel(PanelType.LCD, "Galaxy Tab LCD")
            "amazon" in mfr || "kindle" in combined ->
                DetectedPanel(PanelType.LCD, "Fire LCD")
            "lenovo" in mfr && ("tb-" in combined || "tab" in combined) ->
                DetectedPanel(PanelType.LCD, "Lenovo Tab LCD")

            // Secondary hardware capability hint via Display API
            else -> {
                val dm = context.getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager
                val display = dm?.getDisplay(Display.DEFAULT_DISPLAY)
                val wideGamut = try {
                    display?.isWideColorGamut == true
                } catch (_: Exception) {
                    false
                }
                val isHdr = try {
                    display?.isHdr == true
                } catch (_: Exception) {
                    false
                }
                if (wideGamut && isHdr) {
                    DetectedPanel(PanelType.OLED, "HDR wide-gamut panel")
                } else {
                    DetectedPanel(PanelType.LCD, "Standard panel heuristic")
                }
            }
        }
        cachedDetection = detected
        return detected
    }

    fun resolvePanelType(context: Context, mode: DisplayMode): PanelType = when (mode) {
        DisplayMode.OLED -> PanelType.OLED
        DisplayMode.LCD -> PanelType.LCD
        DisplayMode.AUTO -> detectPanel(context).type
    }

    fun buildPalette(
        context: Context,
        displayMode: DisplayMode,
        accentTheme: AccentTheme
    ): ThemePalette {
        val type = resolvePanelType(context, displayMode)
        val isOled = type == PanelType.OLED

        val (accent, accentDim) = when (accentTheme) {
            AccentTheme.BRASS -> Color.parseColor(if (isOled) "#EAB354" else "#F2C063") to
                Color.parseColor(if (isOled) "#24EAB354" else "#2EF2C063")
            AccentTheme.ICE -> Color.parseColor(if (isOled) "#74B9FF" else "#8CC8FF") to
                Color.parseColor(if (isOled) "#2474B9FF" else "#2E8CC8FF")
            AccentTheme.EMERALD -> Color.parseColor(if (isOled) "#4ADE80" else "#63E694") to
                Color.parseColor(if (isOled) "#224ADE80" else "#2C63E694")
            AccentTheme.PAPER -> Color.parseColor(if (isOled) "#E5E2D9" else "#F0EFEA") to
                Color.parseColor(if (isOled) "#22E5E2D9" else "#2CF0EFEA")
        }

        val nightLume = when (accentTheme) {
            AccentTheme.BRASS -> Color.parseColor(if (isOled) "#DCD0AE" else "#E6D8B5")
            AccentTheme.ICE -> Color.parseColor(if (isOled) "#BACCE0" else "#C8D9EC")
            AccentTheme.EMERALD -> Color.parseColor(if (isOled) "#BBD6C4" else "#C9E3D2")
            AccentTheme.PAPER -> Color.parseColor(if (isOled) "#D5D2CA" else "#E2E0D9")
        }

        return if (isOled) {
            ThemePalette(
                panelType = PanelType.OLED,
                bgDay = Color.parseColor("#000000"),
                bgNight = Color.parseColor("#000000"),
                cardSurface = Color.parseColor("#0D1016"),
                elevatedSurface = Color.parseColor("#151A23"),
                borderHairline = Color.parseColor("#18FFFFFF"),
                fgPrimary = Color.parseColor("#F3F2EE"),
                fgSoft = Color.parseColor("#C2C5CC"),
                fgMuted = Color.parseColor("#7C828E"),
                nightLume = nightLume,
                accent = accent,
                accentDim = accentDim,
                secondaryNightAlpha = 0.55f,
                enablePixelDrift = true,
                backlightFirstDim = false,
                useSubtleCardBorder = false
            )
        } else {
            // LCD: graphite slate reduces backlight-bleed haloing & improves off-angle readability
            ThemePalette(
                panelType = PanelType.LCD,
                bgDay = Color.parseColor("#0B0E14"),
                bgNight = Color.parseColor("#0A0D12"),
                cardSurface = Color.parseColor("#121722"),
                elevatedSurface = Color.parseColor("#1B2230"),
                borderHairline = Color.parseColor("#2AFFFFFF"),
                fgPrimary = Color.parseColor("#F5F6F8"),
                fgSoft = Color.parseColor("#CED3DC"),
                fgMuted = Color.parseColor("#8D95A5"),
                nightLume = nightLume,
                accent = accent,
                accentDim = accentDim,
                secondaryNightAlpha = 0.78f,
                enablePixelDrift = false,
                backlightFirstDim = true,
                useSubtleCardBorder = true
            )
        }
    }
}
