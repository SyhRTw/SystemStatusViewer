package com.yourname.systeminspector

import android.content.Context
import android.hardware.display.DisplayManager
import android.util.DisplayMetrics
import android.view.Display
import android.view.Surface
import java.util.Locale
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * 通过 DisplayManager / Display 的公共 API 读取屏幕信息。
 *
 * 面板厂商没有公共 API；这里额外尝试读取带有 panel/lcd 字样的可读系统属性，
 * 找不到就明确显示"不提供"，而不是猜测一个厂商名。
 */
class DisplayInfoProvider(private val context: Context) {

    fun collect(props: Map<String, String>): List<InfoSection> {
        val display = context.getSystemService(DisplayManager::class.java)
            ?.getDisplay(Display.DEFAULT_DISPLAY)
            ?: return listOf(
                InfoSection(
                    "屏幕与显示",
                    listOf(InfoRow("显示信息", "无法获取默认显示屏", InfoTone.WARN))
                )
            )

        val rows = mutableListOf<InfoRow>()

        @Suppress("DEPRECATION")
        val metrics = DisplayMetrics().also { display.getRealMetrics(it) }
        val widthPx = metrics.widthPixels
        val heightPx = metrics.heightPixels

        rows += InfoRow("显示屏名称", display.name ?: "未知")

        val panelProps = props.filterKeys { key ->
            key.startsWith("ro.") && (key.contains("panel", ignoreCase = true) ||
                key.contains("lcd", ignoreCase = true))
        }.toSortedMap()
        val vendorProps = panelProps.filterKeys { key ->
            listOf("vendor", "maker", "supplier", "manufacturer", "mfg")
                .any { key.contains(it, ignoreCase = true) }
        }

        rows += when {
            vendorProps.isNotEmpty() -> InfoRow(
                "屏幕厂商（厂商属性）",
                vendorProps.entries.joinToString("；") { "${it.key} = ${it.value}" },
                InfoTone.GOOD
            )
            else -> InfoRow(
                "屏幕厂商",
                "Android 公共 API 不提供；未找到可读的厂商面板属性",
                InfoTone.MUTED
            )
        }

        rows += InfoRow("当前分辨率", "$widthPx × $heightPx px")
        rows += InfoRow("像素密度", "${metrics.densityDpi} dpi")

        val sizeText = if (metrics.xdpi > 0f && metrics.ydpi > 0f) {
            val widthInches = widthPx / metrics.xdpi
            val heightInches = heightPx / metrics.ydpi
            val diagonal = hypot(widthInches, heightInches)
            "${formatDecimal(diagonal)} 英寸（约 ${formatDecimal(widthInches)} × ${formatDecimal(heightInches)} 英寸）"
        } else {
            "未知"
        }
        rows += InfoRow("屏幕尺寸", sizeText)

        rows += InfoRow("当前刷新率", formatHz(display.mode.refreshRate))

        val refreshRates = display.supportedModes
            .map { it.refreshRate }
            .distinct()
            .sorted()
        rows += InfoRow(
            "支持刷新率",
            refreshRates.joinToString("、") { formatHz(it) }.ifBlank { "未知" }
        )

        val displayModes = display.supportedModes
            .map {
                "${it.physicalWidth} × ${it.physicalHeight} @ ${formatHz(it.refreshRate)}"
            }
            .distinct()
        if (displayModes.isNotEmpty()) {
            rows += InfoRow("支持显示模式", displayModes.joinToString("\n"))
        }

        val rotation = display.rotation
        val degrees = when (rotation) {
            Surface.ROTATION_90 -> 90
            Surface.ROTATION_180 -> 180
            Surface.ROTATION_270 -> 270
            else -> 0
        }
        val orientation = if (rotation == Surface.ROTATION_90 || rotation == Surface.ROTATION_270) {
            "横屏"
        } else {
            "竖屏"
        }
        rows += InfoRow("当前方向", "$orientation（旋转 $degrees°）")

        rows += InfoRow(
            "广色域",
            if (display.isWideColorGamut) "支持（当前显示模式）" else "未启用 / 不支持",
            if (display.isWideColorGamut) InfoTone.GOOD else InfoTone.MUTED
        )

        val hdr = display.hdrCapabilities
        @Suppress("DEPRECATION")
        val hdrTypes = hdr.supportedHdrTypes.map { hdrTypeName(it) }
        if (hdrTypes.isEmpty()) {
            rows += InfoRow("HDR 支持", "不支持", InfoTone.MUTED)
        } else {
            rows += InfoRow("HDR 支持", hdrTypes.joinToString("、"), InfoTone.GOOD)
            rows += InfoRow(
                "HDR 亮度（声明值）",
                "最大 ${formatLuminance(hdr.desiredMaxLuminance)} / " +
                    "平均 ${formatLuminance(hdr.desiredMaxAverageLuminance)} / " +
                    "最小 ${formatLuminance(hdr.desiredMinLuminance)}"
            )
        }
        rows += InfoRow(
            "当前 HDR 模式",
            if (display.isHdr) "已启用" else "未启用",
            if (display.isHdr) InfoTone.GOOD else InfoTone.MUTED
        )

        if (panelProps.isNotEmpty()) {
            val limit = 12
            val lines = panelProps.entries.take(limit).map { (key, value) ->
                "$key = ${value.take(160)}"
            }
            val suffix = if (panelProps.size > limit) "\n… 共 ${panelProps.size} 项" else ""
            rows += InfoRow(
                "面板相关属性（尽力读取）",
                lines.joinToString("\n") + suffix,
                InfoTone.MUTED
            )
        }

        return listOf(InfoSection("屏幕与显示", rows))
    }

    private fun formatDecimal(value: Float): String {
        val rounded = value.roundToInt()
        return if (abs(value - rounded) < 0.05f) {
            rounded.toString()
        } else {
            String.format(Locale.US, "%.2f", value).trimEnd('0').trimEnd('.')
        }
    }

    private fun formatHz(hz: Float): String {
        val rounded = hz.roundToInt()
        val number = if (abs(hz - rounded) < 0.05f) {
            rounded.toString()
        } else {
            String.format(Locale.US, "%.2f", hz).trimEnd('0').trimEnd('.')
        }
        return "$number Hz"
    }

    private fun formatLuminance(value: Float): String {
        return if (value <= 0f) "未知" else "${formatDecimal(value)} nit"
    }

    private fun hdrTypeName(type: Int): String {
        return when (type) {
            Display.HdrCapabilities.HDR_TYPE_DOLBY_VISION -> "Dolby Vision"
            Display.HdrCapabilities.HDR_TYPE_HDR10 -> "HDR10"
            Display.HdrCapabilities.HDR_TYPE_HLG -> "HLG"
            Display.HdrCapabilities.HDR_TYPE_HDR10_PLUS -> "HDR10+"
            else -> "未知类型 $type"
        }
    }
}
