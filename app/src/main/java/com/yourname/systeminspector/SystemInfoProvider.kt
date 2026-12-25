package com.yourname.systeminspector

import android.Manifest
import android.app.KeyguardManager
import android.app.NotificationManager
import android.bluetooth.BluetoothManager
import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.location.LocationManager
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
import android.nfc.NfcAdapter
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import androidx.core.content.ContextCompat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.math.abs

/**
 * 汇总设备、系统版本、开关、网络、电池和运行环境信息。
 *
 * 全部使用公开 SDK；个别"厂商 UI 版本"来自可读系统属性，读不到时会明确标注。
 */
class SystemInfoProvider(private val context: Context) {

    fun collect(props: Map<String, String>): List<InfoSection> {
        val sections = mutableListOf<InfoSection>()
        sections += deviceSection()
        sections += versionSection(props)
        sections += runCatching {
            DisplayInfoProvider(context).collect(props)
        }.getOrElse {
            listOf(
                InfoSection(
                    "屏幕与显示",
                    listOf(InfoRow("读取失败", it.javaClass.simpleName, InfoTone.WARN))
                )
            )
        }
        sections += switchSection()
        sections += networkSection()
        sections += batterySection()
        sections += runtimeSection()
        sections += notesSection()
        return sections
    }

    private fun deviceSection(): InfoSection {
        val settingsName = runCatching {
            Settings.Global.getString(
                context.contentResolver,
                Settings.Global.DEVICE_NAME
            )
        }.getOrNull()?.trim().orEmpty()

        val soc = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            listOf(Build.SOC_MANUFACTURER, Build.SOC_MODEL)
                .filter { it.isNotBlank() }
                .joinToString(" ")
                .ifBlank { Build.HARDWARE }
        } else {
            Build.HARDWARE
        }

        val smallestWidthDp = context.resources.configuration.smallestScreenWidthDp
        val formFactor = if (smallestWidthDp >= 600) "平板 / 大屏设备" else "手机"

        return InfoSection(
            "设备信息",
            listOf(
                InfoRow("设备名称", settingsName.ifBlank { Build.MODEL }.ifBlank { "未知" }),
                InfoRow("品牌 / 制造商", "${Build.BRAND} / ${Build.MANUFACTURER}"),
                InfoRow("型号", Build.MODEL.ifBlank { "未知" }),
                InfoRow("设备代号", Build.DEVICE.ifBlank { "未知" }),
                InfoRow("产品名", Build.PRODUCT.ifBlank { "未知" }),
                InfoRow("SoC", soc),
                InfoRow("主板 / 硬件", "${Build.BOARD} / ${Build.HARDWARE}"),
                InfoRow("支持的 ABI", Build.SUPPORTED_ABIS.joinToString(", ").ifBlank { "未知" }),
                InfoRow("设备形态", formFactor)
            )
        )
    }

    private fun versionSection(props: Map<String, String>): InfoSection {
        val rows = mutableListOf<InfoRow>()
        rows += InfoRow("Android 版本", "${Build.VERSION.RELEASE}（API ${Build.VERSION.SDK_INT}）")
        rows += InfoRow("增量版本", Build.VERSION.INCREMENTAL.ifBlank { "未知" })
        rows += InfoRow("安全补丁级别", Build.VERSION.SECURITY_PATCH.ifBlank { "未知" })
        rows += InfoRow("构建号", Build.DISPLAY.ifBlank { "未知" })
        rows += InfoRow("构建 ID / 类型", "${Build.ID} / ${Build.TYPE}")
        rows += InfoRow("构建时间", formatTimestamp(Build.TIME))
        rows += InfoRow("基带版本", Build.getRadioVersion() ?: "未知")
        rows += InfoRow("Bootloader", Build.BOOTLOADER.ifBlank { "未知" })
        rows += InfoRow("内核版本", System.getProperty("os.version") ?: "未知")
        rows += InfoRow("构建指纹", Build.FINGERPRINT)

        val ui = detectUi(props)
        rows += InfoRow(
            "厂商 UI",
            ui.name,
            if (ui.detected) InfoTone.NORMAL else InfoTone.MUTED
        )
        rows += InfoRow(
            "厂商 UI 版本",
            ui.version,
            if (!ui.detected || ui.version.contains("未公开")) InfoTone.MUTED else InfoTone.NORMAL
        )
        if (ui.source.isNotEmpty()) {
            rows += InfoRow(
                "UI 版本来源",
                ui.source.joinToString("\n") { "${it.first} = ${it.second}" },
                InfoTone.MUTED
            )
        }

        return InfoSection("系统版本与厂商 UI", rows)
    }

    @Suppress("DEPRECATION")
    private fun switchSection(): InfoSection {
        val resolver = context.contentResolver
        val rows = mutableListOf<InfoRow>()

        rows += row("飞行模式") {
            onOff(Settings.Global.getInt(resolver, Settings.Global.AIRPLANE_MODE_ON, 0) == 1)
        }

        rows += row("Wi-Fi") {
            val wifiManager = context.applicationContext.getSystemService(WifiManager::class.java)
            if (wifiManager == null) {
                "设备不支持" to InfoTone.MUTED
            } else {
                val enabled = runCatching { wifiManager.isWifiEnabled }.getOrNull()
                if (enabled != null) {
                    onOff(enabled)
                } else {
                    // 某些系统版本会限制 isWifiEnabled，退回读取系统设置。
                    when (Settings.Global.getInt(resolver, "wifi_on", -1)) {
                        1 -> onOff(true)
                        0 -> onOff(false)
                        else -> "未知" to InfoTone.MUTED
                    }
                }
            }
        }

        rows += row("蓝牙") {
            val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter
            when {
                adapter == null -> "设备不支持" to InfoTone.MUTED
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                    ContextCompat.checkSelfPermission(
                        context,
                        Manifest.permission.BLUETOOTH_CONNECT
                    ) != PackageManager.PERMISSION_GRANTED ->
                    "未知（需要“附近设备”权限）" to InfoTone.WARN

                else -> onOff(adapter.isEnabled)
            }
        }

        rows += row("移动数据（系统设置）") {
            when (Settings.Global.getInt(resolver, "mobile_data", -1)) {
                1 -> onOff(true)
                0 -> onOff(false)
                else -> "未知（机型可能不公开）" to InfoTone.MUTED
            }
        }

        rows += row("NFC") {
            val adapter = NfcAdapter.getDefaultAdapter(context)
            if (adapter == null) {
                "设备不支持" to InfoTone.MUTED
            } else {
                onOff(adapter.isEnabled)
            }
        }

        rows += row("定位服务") {
            val locationManager = context.getSystemService(LocationManager::class.java)
            if (locationManager == null) {
                "未知" to InfoTone.MUTED
            } else {
                val enabled = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    locationManager.isLocationEnabled
                } else {
                    Settings.Secure.getInt(resolver, "location_mode", 0) != 0
                }
                onOff(enabled)
            }
        }

        rows += row("自动旋转") {
            onOff(
                Settings.System.getInt(
                    resolver,
                    Settings.System.ACCELEROMETER_ROTATION,
                    0
                ) == 1
            )
        }

        rows += row("自动亮度") {
            val mode = Settings.System.getInt(
                resolver,
                Settings.System.SCREEN_BRIGHTNESS_MODE,
                0
            )
            onOff(mode == Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC)
        }

        rows += row("屏幕亮度") {
            val value = Settings.System.getInt(resolver, Settings.System.SCREEN_BRIGHTNESS, -1)
            if (value < 0) {
                "未知" to InfoTone.MUTED
            } else {
                val percent = (value * 100 / 255).coerceIn(0, 100)
                "$percent%（原始值 $value / 255）" to InfoTone.NORMAL
            }
        }

        rows += row("省电模式") {
            val powerManager = context.getSystemService(PowerManager::class.java)
            if (powerManager == null) {
                "未知" to InfoTone.MUTED
            } else {
                onOff(powerManager.isPowerSaveMode)
            }
        }

        rows += row("勿扰模式") {
            val notificationManager = context.getSystemService(NotificationManager::class.java)
            val filter = try {
                notificationManager?.currentInterruptionFilter
            } catch (_: Exception) {
                null
            }
            if (filter != null) {
                when (filter) {
                    NotificationManager.INTERRUPTION_FILTER_ALL -> "关闭" to InfoTone.MUTED
                    NotificationManager.INTERRUPTION_FILTER_PRIORITY -> "仅优先通知" to InfoTone.GOOD
                    NotificationManager.INTERRUPTION_FILTER_NONE -> "完全静默" to InfoTone.GOOD
                    NotificationManager.INTERRUPTION_FILTER_ALARMS -> "仅闹钟" to InfoTone.GOOD
                    else -> "其他（$filter）" to InfoTone.NORMAL
                }
            } else {
                // "zen_mode" 是 Settings.Global 中的实际键，某些系统能直接读取。
                when (Settings.Global.getInt(resolver, "zen_mode", -1)) {
                    0 -> "关闭（系统设置）" to InfoTone.MUTED
                    1 -> "仅优先通知（系统设置）" to InfoTone.GOOD
                    2 -> "完全静默（系统设置）" to InfoTone.GOOD
                    3 -> "仅闹钟（系统设置）" to InfoTone.GOOD
                    else -> "未知（需要勿扰权限）" to InfoTone.WARN
                }
            }
        }

        rows += row("铃声模式") {
            val audioManager = context.getSystemService(AudioManager::class.java)
            when (audioManager?.ringerMode) {
                AudioManager.RINGER_MODE_SILENT -> "静音" to InfoTone.MUTED
                AudioManager.RINGER_MODE_VIBRATE -> "振动" to InfoTone.NORMAL
                AudioManager.RINGER_MODE_NORMAL -> "响铃" to InfoTone.GOOD
                else -> "未知" to InfoTone.MUTED
            }
        }

        rows += row("媒体音量") {
            val audioManager = context.getSystemService(AudioManager::class.java)
            if (audioManager == null) {
                "未知" to InfoTone.MUTED
            } else {
                val current = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
                val max = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                if (max <= 0) {
                    "未知" to InfoTone.MUTED
                } else {
                    "${current * 100 / max}%（$current / $max）" to InfoTone.NORMAL
                }
            }
        }

        rows += row("自动日期与时间") {
            onOff(Settings.Global.getInt(resolver, Settings.Global.AUTO_TIME, 0) == 1)
        }

        rows += row("自动时区") {
            onOff(Settings.Global.getInt(resolver, Settings.Global.AUTO_TIME_ZONE, 0) == 1)
        }

        rows += row("自动同步") {
            onOff(ContentResolver.getMasterSyncAutomatically())
        }

        rows += row("深色模式") {
            val nightMode = context.resources.configuration.uiMode and
                Configuration.UI_MODE_NIGHT_MASK
            onOff(nightMode == Configuration.UI_MODE_NIGHT_YES)
        }

        rows += row("开发者选项") {
            onOff(
                Settings.Global.getInt(
                    resolver,
                    Settings.Global.DEVELOPMENT_SETTINGS_ENABLED,
                    0
                ) == 1
            )
        }

        rows += row("USB 调试") {
            onOff(Settings.Global.getInt(resolver, Settings.Global.ADB_ENABLED, 0) == 1)
        }

        rows += row("锁屏安全") {
            val keyguardManager = context.getSystemService(KeyguardManager::class.java)
            when {
                keyguardManager == null -> "未知" to InfoTone.MUTED
                keyguardManager.isDeviceSecure -> "已设置锁屏密码" to InfoTone.GOOD
                else -> "未设置锁屏密码" to InfoTone.MUTED
            }
        }

        return InfoSection("开关与状态", rows)
    }

    private fun networkSection(): InfoSection {
        val rows = mutableListOf<InfoRow>()

        rows += row("当前网络") {
            val connectivityManager = context.getSystemService(ConnectivityManager::class.java)
            if (connectivityManager == null) {
                "未知" to InfoTone.MUTED
            } else {
                val capabilities = connectivityManager.getNetworkCapabilities(
                    connectivityManager.activeNetwork
                )
                if (capabilities == null) {
                    "无网络连接" to InfoTone.MUTED
                } else {
                    val transports = buildList {
                        if (capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) {
                            add("Wi-Fi")
                        }
                        if (capabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) {
                            add("移动网络")
                        }
                        if (capabilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) {
                            add("以太网")
                        }
                        if (capabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) {
                            add("VPN")
                        }
                        if (capabilities.hasTransport(NetworkCapabilities.TRANSPORT_BLUETOOTH)) {
                            add("蓝牙网络")
                        }
                    }
                    val internet = capabilities.hasCapability(
                        NetworkCapabilities.NET_CAPABILITY_INTERNET
                    )
                    val validated = capabilities.hasCapability(
                        NetworkCapabilities.NET_CAPABILITY_VALIDATED
                    )
                    val transportText = transports.joinToString(" / ").ifBlank { "未知网络" }
                    val internetText = if (internet) "可访问互联网" else "未声明互联网能力"
                    val text = "$transportText · $internetText" +
                        if (validated) "（已验证）" else ""
                    text to if (validated) InfoTone.GOOD else InfoTone.NORMAL
                }
            }
        }

        rows += row("计费网络") {
            val connectivityManager = context.getSystemService(ConnectivityManager::class.java)
            val capabilities = connectivityManager?.getNetworkCapabilities(
                connectivityManager.activeNetwork
            )
            if (capabilities == null) {
                "未知（无活动网络）" to InfoTone.MUTED
            } else {
                val metered = !capabilities.hasCapability(
                    NetworkCapabilities.NET_CAPABILITY_NOT_METERED
                )
                (if (metered) "是（可能产生流量费用）" else "否") to InfoTone.NORMAL
            }
        }

        rows += row("VPN") {
            val connectivityManager = context.getSystemService(ConnectivityManager::class.java)
            val capabilities = connectivityManager?.getNetworkCapabilities(
                connectivityManager.activeNetwork
            )
            when {
                capabilities == null -> "未知" to InfoTone.MUTED
                capabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN) ->
                    "已连接" to InfoTone.GOOD

                else -> "未检测到活动 VPN" to InfoTone.MUTED
            }
        }

        return InfoSection("网络连接", rows)
    }

    private fun batterySection(): InfoSection {
        val rows = mutableListOf<InfoRow>()
        val batteryManager = context.getSystemService(BatteryManager::class.java)
        val intent = currentBatteryIntent()

        val level = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = intent?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
        val percentFromIntent = if (level >= 0 && scale > 0) level * 100 / scale else null
        val percentFromManager = batteryManager
            ?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
            ?.takeIf { it in 0..100 }
        val percent = percentFromIntent ?: percentFromManager

        rows += InfoRow(
            "电量",
            percent?.let { "$it%" } ?: "未知",
            when {
                percent == null -> InfoTone.MUTED
                percent <= 15 -> InfoTone.WARN
                else -> InfoTone.NORMAL
            }
        )

        val status = intent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val plugged = intent?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0
        val charging = when (status) {
            BatteryManager.BATTERY_STATUS_CHARGING,
            BatteryManager.BATTERY_STATUS_FULL -> true

            BatteryManager.BATTERY_STATUS_DISCHARGING,
            BatteryManager.BATTERY_STATUS_NOT_CHARGING -> false

            else -> batteryManager?.isCharging
        }
        val statusText = when {
            status == BatteryManager.BATTERY_STATUS_CHARGING -> "充电中"
            status == BatteryManager.BATTERY_STATUS_FULL -> "已充满"
            status == BatteryManager.BATTERY_STATUS_DISCHARGING -> "放电中"
            status == BatteryManager.BATTERY_STATUS_NOT_CHARGING -> "未充电"
            charging == true -> "充电中"
            charging == false -> "未充电"
            else -> "未知"
        }
        val pluggedText = when (plugged) {
            BatteryManager.BATTERY_PLUGGED_AC -> "交流电源"
            BatteryManager.BATTERY_PLUGGED_USB -> "USB"
            BatteryManager.BATTERY_PLUGGED_WIRELESS -> "无线充电"
            0 -> null
            else -> "其他电源"
        }
        rows += InfoRow(
            "充电状态",
            if (pluggedText != null) "$statusText（$pluggedText）" else statusText,
            if (charging == true) InfoTone.GOOD else InfoTone.NORMAL
        )

        val temperatureRaw = intent?.getIntExtra(
            BatteryManager.EXTRA_TEMPERATURE,
            Int.MIN_VALUE
        ) ?: Int.MIN_VALUE
        val temperatureText = if (temperatureRaw == Int.MIN_VALUE) {
            "未知"
        } else {
            String.format(Locale.US, "%.1f °C", temperatureRaw / 10f)
        }
        rows += InfoRow(
            "电池温度",
            temperatureText,
            if (temperatureRaw != Int.MIN_VALUE && temperatureRaw >= 450) {
                InfoTone.WARN
            } else {
                InfoTone.NORMAL
            }
        )

        val health = intent?.getIntExtra(BatteryManager.EXTRA_HEALTH, -1) ?: -1
        val healthText = when (health) {
            BatteryManager.BATTERY_HEALTH_GOOD -> "良好"
            BatteryManager.BATTERY_HEALTH_OVERHEAT -> "过热"
            BatteryManager.BATTERY_HEALTH_DEAD -> "失效"
            BatteryManager.BATTERY_HEALTH_OVER_VOLTAGE -> "过压"
            BatteryManager.BATTERY_HEALTH_UNSPECIFIED_FAILURE -> "未知故障"
            BatteryManager.BATTERY_HEALTH_COLD -> "温度过低"
            else -> "未知"
        }
        rows += InfoRow(
            "电池健康",
            healthText,
            when (health) {
                BatteryManager.BATTERY_HEALTH_GOOD -> InfoTone.GOOD
                -1, BatteryManager.BATTERY_HEALTH_UNKNOWN -> InfoTone.MUTED
                else -> InfoTone.WARN
            }
        )

        val voltage = intent?.getIntExtra(BatteryManager.EXTRA_VOLTAGE, -1) ?: -1
        rows += InfoRow(
            "电池电压",
            if (voltage > 0) "$voltage mV" else "未知",
            if (voltage > 0) InfoTone.NORMAL else InfoTone.MUTED
        )

        val technology = intent
            ?.getStringExtra(BatteryManager.EXTRA_TECHNOLOGY)
            ?.takeIf { it.isNotBlank() }
        rows += InfoRow("电池技术", technology ?: "未知")

        return InfoSection("电池状态", rows)
    }

    private fun runtimeSection(): InfoSection {
        val javaVmName = System.getProperty("java.vm.name") ?: "未知"
        val javaVmVersion = System.getProperty("java.vm.version").orEmpty()
        val emulator = looksLikeEmulator()

        return InfoSection(
            "运行环境",
            listOf(
                InfoRow("Java 运行时", "$javaVmName $javaVmVersion".trim()),
                InfoRow("系统语言", Locale.getDefault().toLanguageTag()),
                InfoRow("时区", timeZoneText()),
                InfoRow("开机时长", formatDuration(SystemClock.elapsedRealtime())),
                InfoRow(
                    "模拟器检测",
                    if (emulator) "疑似模拟器" else "未发现模拟器特征",
                    if (emulator) InfoTone.WARN else InfoTone.NORMAL
                )
            )
        )
    }

    private fun notesSection(): InfoSection {
        return InfoSection(
            "说明与限制",
            listOf(
                InfoRow(
                    "数据来源",
                    "Android 公共 API、可读系统属性（getprop）与系统设置；所有信息只在本机读取。"
                ),
                InfoRow(
                    "已知限制",
                    "普通应用无法直接读取面板厂商、Wi-Fi 热点开关、按 SIM 的移动数据状态等；" +
                        "部分厂商 UI 版本没有公开属性，或只在部分机型可读。"
                ),
                InfoRow(
                    "权限说明",
                    "Android 12 及以上读取蓝牙开关需要“附近设备”权限，首次打开会请求；拒绝后该项显示为未知。"
                ),
                InfoRow("隐私", "应用未申请网络权限，不会上传任何信息。")
            )
        )
    }

    private fun currentBatteryIntent(): Intent? {
        return runCatching {
            context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        }.getOrNull()
    }

    private fun row(label: String, block: () -> Pair<String, InfoTone>): InfoRow {
        return try {
            val (value, tone) = block()
            InfoRow(label, value.ifBlank { "未知" }, tone)
        } catch (_: SecurityException) {
            InfoRow(label, "无法读取（权限不足）", InfoTone.WARN)
        } catch (error: Exception) {
            InfoRow(label, "无法读取（${error.javaClass.simpleName}）", InfoTone.WARN)
        }
    }

    private fun onOff(enabled: Boolean): Pair<String, InfoTone> {
        return if (enabled) {
            "开启" to InfoTone.GOOD
        } else {
            "关闭" to InfoTone.MUTED
        }
    }

    private data class UiInfo(
        val name: String,
        val version: String,
        val source: List<Pair<String, String>>,
        val detected: Boolean = true
    )

    private fun detectUi(props: Map<String, String>): UiInfo {
        fun prop(vararg keys: String): Pair<String, String>? {
            for (key in keys) {
                val value = props[key]?.trim()
                if (!value.isNullOrEmpty()) return key to value
            }
            return null
        }

        fun source(vararg keys: String): List<Pair<String, String>> {
            return keys.mapNotNull { key ->
                props[key]?.trim()
                    ?.takeIf { it.isNotEmpty() }
                    ?.let { key to it }
            }
        }

        val brand = Build.BRAND.lowercase(Locale.US)
        val manufacturer = Build.MANUFACTURER.lowercase(Locale.US)

        prop("ro.build.version.harmony", "ro.build.version.harmonyos")?.let { found ->
            return UiInfo(
                "HarmonyOS",
                found.second,
                source(
                    "ro.build.version.harmony",
                    "ro.build.version.harmonyos",
                    "hw_sc.build.platform.version"
                )
            )
        }

        prop("ro.build.version.magic", "ro.build.version.magicui")?.let { found ->
            return UiInfo(
                "MagicOS",
                found.second,
                source(
                    "ro.build.version.magic",
                    "ro.build.version.magicui",
                    "ro.build.version.magicos"
                )
            )
        }

        val hyperName = prop("ro.mi.os.version.name")
        val hyperIncremental = prop("ro.mi.os.version.incremental")
        if (hyperName != null || hyperIncremental != null) {
            val version = listOfNotNull(hyperName?.second, hyperIncremental?.second)
                .distinct()
                .joinToString(" / ")
            return UiInfo(
                "Xiaomi HyperOS",
                version,
                source(
                    "ro.mi.os.version.name",
                    "ro.mi.os.version.incremental",
                    "ro.mi.os.version.code"
                )
            )
        }

        val miuiName = prop("ro.miui.ui.version.name")
        val miuiCode = prop("ro.miui.ui.version.code")
        if (miuiName != null || miuiCode != null) {
            val version = listOfNotNull(miuiName?.second, miuiCode?.second)
                .distinct()
                .joinToString(" / ")
            return UiInfo(
                "MIUI",
                version,
                source("ro.miui.ui.version.name", "ro.miui.ui.version.code")
            )
        }

        val colorOs = prop(
            "ro.build.version.oplusrom",
            "ro.build.version.opporom",
            "ro.build.version.oxygenos",
            "ro.build.version.realmeui"
        )
        if (colorOs != null) {
            val name = when {
                colorOs.first == "ro.build.version.oxygenos" -> "OxygenOS"
                brand.contains("oneplus") || manufacturer.contains("oneplus") ->
                    "ColorOS / OxygenOS"

                brand.contains("realme") || manufacturer.contains("realme") -> "realme UI"
                else -> "ColorOS"
            }
            return UiInfo(
                name,
                colorOs.second,
                source(
                    "ro.build.version.oplusrom",
                    "ro.build.version.opporom",
                    "ro.build.version.oxygenos",
                    "ro.build.version.realmeui"
                )
            )
        }

        val vivoName = prop("ro.vivo.os.name")
        val vivoVersion = prop("ro.vivo.os.version", "ro.vivo.os.version.name")
        if (vivoName != null || vivoVersion != null) {
            val rawName = vivoName?.second.orEmpty()
            val uiName = when {
                rawName.contains("origin", ignoreCase = true) -> "OriginOS"
                rawName.contains("funtouch", ignoreCase = true) -> "Funtouch OS"
                else -> "vivo 系统 UI"
            }
            return UiInfo(
                uiName,
                vivoVersion?.second ?: rawName.ifBlank { "未公开" },
                source("ro.vivo.os.name", "ro.vivo.os.version", "ro.vivo.os.version.name")
            )
        }

        prop("ro.build.version.emui")?.let { found ->
            return UiInfo(
                "EMUI",
                found.second,
                source("ro.build.version.emui", "hw_sc.build.platform.version")
            )
        }

        // Flyme 的属性名在不同机型上并不统一，检查版本/构建/显示字段的值是否带 Flyme。
        val flyme = props.entries.firstOrNull { (key, value) ->
            key.startsWith("ro.") &&
                (key.contains("flyme", ignoreCase = true) ||
                    value.contains("flyme", ignoreCase = true)) &&
                (key.contains("version", ignoreCase = true) ||
                    key.contains("display", ignoreCase = true) ||
                    key.contains("incremental", ignoreCase = true))
        }
        if (flyme != null) {
            return UiInfo("Flyme", flyme.value, listOf(flyme.toPair()))
        }

        if (brand.contains("samsung") || manufacturer.contains("samsung")) {
            val oneUi = prop("ro.build.version.oneui")
            return UiInfo(
                "One UI",
                oneUi?.let { formatOneUiVersion(it.second) } ?: "未公开",
                if (oneUi != null) listOf(oneUi) else emptyList()
            )
        }

        val isGoogle = brand.contains("google") || manufacturer.contains("google")
        return UiInfo(
            name = if (isGoogle) "Pixel 系统（Android 原生）" else "Android（未识别到独立 UI）",
            version = "未公开独立 UI 版本",
            source = emptyList(),
            detected = false
        )
    }

    private fun formatOneUiVersion(raw: String): String {
        val number = raw.toIntOrNull() ?: return raw
        if (number < 10000) return raw
        val major = number / 10000
        val minor = (number % 10000) / 100
        val patch = number % 100
        val version = if (patch > 0) "$major.$minor.$patch" else "$major.$minor"
        return "$version（属性值 $raw）"
    }

    private fun formatTimestamp(timeMillis: Long): String {
        if (timeMillis <= 0L) return "未知"
        return SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault())
            .format(Date(timeMillis))
    }

    private fun formatDuration(elapsedRealtime: Long): String {
        val totalSeconds = elapsedRealtime / 1000
        val days = totalSeconds / 86_400
        val hours = (totalSeconds % 86_400) / 3_600
        val minutes = (totalSeconds % 3_600) / 60
        return buildString {
            if (days > 0) append("$days 天 ")
            append("$hours 小时 $minutes 分钟")
        }
    }

    private fun timeZoneText(): String {
        val timeZone = TimeZone.getDefault()
        val offsetMinutes = timeZone.getOffset(System.currentTimeMillis()) / 60_000
        val sign = if (offsetMinutes >= 0) "+" else "-"
        val absolute = abs(offsetMinutes)
        return String.format(
            Locale.US,
            "%s（GMT%s%02d:%02d）",
            timeZone.id,
            sign,
            absolute / 60,
            absolute % 60
        )
    }

    private fun looksLikeEmulator(): Boolean {
        val fingerprint = Build.FINGERPRINT.lowercase(Locale.US)
        val hardware = Build.HARDWARE.lowercase(Locale.US)
        val product = Build.PRODUCT.lowercase(Locale.US)
        val model = Build.MODEL.lowercase(Locale.US)
        return fingerprint.startsWith("generic") ||
            fingerprint.contains("emulator") ||
            fingerprint.contains("vbox") ||
            hardware == "goldfish" ||
            hardware == "ranchu" ||
            product.contains("sdk") ||
            model.contains("emulator") ||
            model.contains("android sdk built for")
    }
}
