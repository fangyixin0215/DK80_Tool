package com.dk80.tool.ble

/**
 * DK80 广播名解析（2026-11-14 连接逻辑优化）：
 *  - 量产固件：固定 "DK80"
 *  - 调试固件：DK80_<编译时间YYMMDDHHmm>_<MAC后3字节HEX>，如 DK80_2611141632_ABC684
 *  - 兼容早期调试格式（MAC/时间对调）：DK80_<MAC>_<编译时间>
 * 解析出的 MAC 尾段用于与已绑定设备匹配——比系统 bond 表的 name 缓存可靠。
 */
object BleNameParser {

    /** 调试名解析结果 */
    data class Parsed(val buildTime: String, val macSuffix: String)

    /** 时间在前（现行规范） */
    private val reTimeFirst =
        Regex("""^DK80_(\d{10})_([0-9A-Fa-f]{6})$""", RegexOption.IGNORE_CASE)

    /** MAC 在前（2026-11-14 之前的旧调试固件） */
    private val reMacFirst =
        Regex("""^DK80_([0-9A-Fa-f]{6})_(\d{10})$""", RegexOption.IGNORE_CASE)

    /** 是否 DK80 设备（量产名或两种调试名） */
    fun isDk80(name: String?): Boolean =
        name != null && (name.equals("DK80", ignoreCase = true) || parse(name) != null)

    /** 解析调试名，返回编译时间与 MAC 尾段（大写无分隔符）；非调试名返回 null */
    fun parse(name: String?): Parsed? {
        if (name == null) return null
        val n = name.trim()
        reTimeFirst.matchEntire(n)?.let {
            return Parsed(buildTime = it.groupValues[1], macSuffix = it.groupValues[2].uppercase())
        }
        reMacFirst.matchEntire(n)?.let {
            return Parsed(buildTime = it.groupValues[2], macSuffix = it.groupValues[1].uppercase())
        }
        return null
    }
}
