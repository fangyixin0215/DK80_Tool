package com.dk80.tool.ble

import android.content.Context
import android.os.Build
import androidx.core.content.FileProvider
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import org.json.JSONObject

/**
 * OTA 版本配置：从 http://wiki.huixiangtel.com/DK80/OTA/ota.json 拉取。
 *
 * 版本比较规则：
 *  - APK：versionName "1.x.y" 语义化逐段数字比较（也可用 versionCode 兜底）
 *  - BIN：YYMMDDhhmm 时间戳字符串，逐字符比较即可（年→月→日→时→分，全零填充）
 */
data class ApkInfo(
    val versionName: String,
    val versionCode: Int,
    val url: String,
    val releaseNotes: String
)

data class BinInfo(
    val version: String,   // YYMMDDhhmm
    val url: String,
    val releaseNotes: String
)

data class OtaConfig(
    val apk: ApkInfo,
    val bin: BinInfo
)

/**
 * 版本检查器：拉取服务器 JSON、对比当前版本、下载文件。
 * 网络请求用 HttpURLConnection，不引入额外依赖。
 */
object UpdateChecker {
    const val OTA_JSON_URL = "http://wiki.huixiangtel.com/DK80/OTA/ota.json"
    private const val TIMEOUT_MS = 10_000

    /**
     * 最近一次 fetchConfig 失败原因（详情文案，UI 直接展示）。
     * 成功或尚未请求时为 null。包名分隔：网络 / 解析，便于快速定位。
     */
    @Volatile var lastError: String? = null
        private set

    /** 从服务器拉取并解析 ota.json；失败返回 null 并把原因写入 lastError */
    fun fetchConfig(): OtaConfig? {
        return try {
            val conn = (URL(OTA_JSON_URL).openConnection() as HttpURLConnection).apply {
                connectTimeout = TIMEOUT_MS
                readTimeout = TIMEOUT_MS
                requestMethod = "GET"
            }
            val code = conn.responseCode
            if (code != HttpURLConnection.HTTP_OK) {
                lastError = "服务器返回 HTTP $code"
                conn.disconnect()
                return null
            }
            val body = conn.inputStream.bufferedReader().use { it.readText() }
            conn.disconnect()
            parseConfig(body).also { if (it == null) lastError = "ota.json 格式不正确" }
        } catch (e: Exception) {
            lastError = e.javaClass.simpleName + ": " + (e.message ?: "")
            null
        }
    }

    private fun parseConfig(json: String): OtaConfig? {
        return try {
            val root = JSONObject(json)
            val apkJson = root.getJSONObject("apk")
            val binJson = root.getJSONObject("bin")
            OtaConfig(
                apk = ApkInfo(
                    versionName = apkJson.optString("versionName", "0.0.0"),
                    versionCode = apkJson.optInt("versionCode", 0),
                    url = apkJson.optString("url", ""),
                    releaseNotes = apkJson.optString("releaseNotes", "")
                ),
                bin = BinInfo(
                    version = binJson.optString("version", ""),
                    url = binJson.optString("url", ""),
                    releaseNotes = binJson.optString("releaseNotes", "")
                )
            )
        } catch (e: Exception) {
            null
        }
    }

    // ---------- 版本比较 ----------

    /** APK 语义化版本比较：server > current → true */
    fun hasApkUpdate(serverVersionName: String, currentVersionName: String): Boolean {
        return compareSemver(serverVersionName, currentVersionName) > 0
    }

    /** 比较 "1.x.y"：返回 >0 表示 a 较新，=0 相等，<0 a 较旧 */
    fun compareSemver(a: String, b: String): Int {
        val pa = a.split(".").map { it.toIntOrNull() ?: 0 }
        val pb = b.split(".").map { it.toIntOrNull() ?: 0 }
        val maxLen = maxOf(pa.size, pb.size)
        for (i in 0 until maxLen) {
            val va = pa.getOrElse(i) { 0 }
            val vb = pb.getOrElse(i) { 0 }
            if (va != vb) return va - vb
        }
        return 0
    }

    /** BIN 时间戳比较：serverVersion(YYMMDDhhmm) > currentBinVersion → true */
    fun hasBinUpdate(serverVersion: String, currentBinVersion: String): Boolean {
        if (serverVersion.isBlank() || currentBinVersion.isBlank()) return false
        return serverVersion > currentBinVersion
    }

    /**
     * 把固件上报的 BUILD="Nov 18 2026 16:44:00" 转换为 YYMMDDhhmm。
     * 转换失败返回空串（此时不提示 BIN 更新，避免误报）。
     */
    fun buildTimeToTimestamp(build: String): String {
        return try {
            // __DATE__ = "Nov 18 2026", __TIME__ = "16:44:00"
            val fmt = SimpleDateFormat("MMM dd yyyy HH:mm:ss", Locale.ENGLISH)
            val date: Date = fmt.parse(build) ?: return ""
            SimpleDateFormat("yyMMddHHmm", Locale.ENGLISH).format(date)
        } catch (e: Exception) {
            ""
        }
    }

    // ---------- 文件下载 ----------

    /**
     * 下载文件到指定路径。返回下载后的 File，失败返回 null。
     * 下载到 context.getExternalFilesDir(null)/ota/。
     * onProgress(doneBytes, totalBytes)：大文件（APK 18MB）下载必须给 UI 进度，
     * 否则用户以为没反应；totalBytes 来自 HTTP Content-Length，未知时为 -1。
     */
    fun download(
        context: Context,
        url: String,
        fileName: String,
        onProgress: ((done: Int, total: Int) -> Unit)? = null,
    ): File? {
        return try {
            val dir = File(context.getExternalFilesDir(null), "ota").apply { mkdirs() }
            val dest = File(dir, fileName)
            val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 30_000
                readTimeout = 60_000
                requestMethod = "GET"
            }
            val total = conn.contentLengthLong
            conn.inputStream.use { input ->
                dest.outputStream().use { output ->
                    val buf = ByteArray(8192)
                    var copied = 0L
                    while (true) {
                        val n = input.read(buf)
                        if (n <= 0) break
                        output.write(buf, 0, n)
                        copied += n
                        if (onProgress != null && total > 0) onProgress(copied.coerceAtMost(total).toInt(), total.toInt())
                    }
                }
            }
            conn.disconnect()
            dest
        } catch (e: Exception) {
            null
        }
    }

    /** 获取下载目录（OTA 升级用） */
    fun otaDir(context: Context): File {
        return File(context.getExternalFilesDir(null), "ota").apply { mkdirs() }
    }

    /**
     * 直接读取一个 URL 的字节内容（云端固件直读升级用，不落盘）。
     * 失败返回 null，原因写入 lastError。
     */
    /** 拉取固件字节。onProgress 同 download；调用侧建议再包总时长超时，
     *  因为 readTimeout 只约束单次 read 间隔，服务器慢速 drip 时整段下载可能拖很久 */
    fun readBytesFromUrl(url: String, onProgress: ((done: Int, total: Int) -> Unit)? = null): ByteArray? {
        return try {
            val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 10_000
                /* 短读超时 + 调用侧重试：PC 实测整文件秒下，read 卡 10s 即视为断流重试，
                 * 避免慢速 drip 把单次下载拖到分钟级 */
                readTimeout = 10_000
                requestMethod = "GET"
            }
            val code = conn.responseCode
            if (code != HttpURLConnection.HTTP_OK) {
                lastError = "下载固件返回 HTTP $code"
                conn.disconnect()
                return null
            }
            val total = conn.contentLengthLong
            conn.inputStream.use { input ->
                val out = java.io.ByteArrayOutputStream()
                val buf = ByteArray(8192)
                var copied = 0L
                while (true) {
                    val n = input.read(buf)
                    if (n <= 0) break
                    out.write(buf, 0, n)
                    copied += n
                    if (onProgress != null && total > 0) onProgress(copied.coerceAtMost(total).toInt(), total.toInt())
                }
                out.toByteArray()
            }.also { lastError = null }
        } catch (e: Exception) {
            lastError = e.javaClass.simpleName + ": " + (e.message ?: "")
            null
        }
    }
}
