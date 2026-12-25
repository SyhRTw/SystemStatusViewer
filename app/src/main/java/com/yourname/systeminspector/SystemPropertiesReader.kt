package com.yourname.systeminspector

import java.util.concurrent.TimeUnit

/**
 * 读取 Android 系统属性。
 *
 * 公共 SDK 没有 SystemProperties API，普通应用也无法使用隐藏接口。
 * 这里通过系统自带的 getprop 读取对应用可见的属性；读取失败时返回空表，
 * 不会影响其他公共 API 的信息采集。
 */
object SystemPropertiesReader {

    private val linePattern = Regex("^\\[(.+?)]: \\[(.*)]$")

    fun readAll(): Map<String, String> {
        val output = readGetprop() ?: return emptyMap()
        return buildMap {
            output.lineSequence().forEach { line ->
                val match = linePattern.matchEntire(line) ?: return@forEach
                put(match.groupValues[1], match.groupValues[2])
            }
        }
    }

    private fun readGetprop(): String? {
        for (executable in listOf("getprop", "/system/bin/getprop")) {
            try {
                val process = ProcessBuilder(executable)
                    .redirectErrorStream(true)
                    .start()
                val text = process.inputStream.bufferedReader().use { it.readText() }
                if (!process.waitFor(3, TimeUnit.SECONDS)) {
                    process.destroyForcibly()
                }
                if (text.isNotBlank()) return text
            } catch (_: Exception) {
                // 尝试下一个可执行文件路径。
            }
        }
        return null
    }
}
