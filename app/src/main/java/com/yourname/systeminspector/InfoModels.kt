package com.yourname.systeminspector

/**
 * 一个信息项的展示语气。
 * NORMAL 普通信息，GOOD 已开启/正常，MUTED 已关闭/未公开，WARN 无法读取或异常。
 */
enum class InfoTone {
    NORMAL,
    GOOD,
    MUTED,
    WARN
}

data class InfoRow(
    val label: String,
    val value: String,
    val tone: InfoTone = InfoTone.NORMAL
)

data class InfoSection(
    val title: String,
    val rows: List<InfoRow>
)
