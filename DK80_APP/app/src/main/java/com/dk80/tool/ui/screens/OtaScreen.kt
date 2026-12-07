package com.dk80.tool.ui.screens

import android.content.ContentUris
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.filled.Upload
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dk80.tool.ble.BinInfo
import com.dk80.tool.ble.BleManager
import com.dk80.tool.ble.BleState
import com.dk80.tool.ble.UpdateChecker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 蓝牙 OTA 升级页，提供两种升级途径：
 *  - 【云端固件】拉取服务器 ota.json，显示当前最新固件版本，一键下载并直推升级
 *  - 【本地固件】保留原文件选择方式，从手机存储选 bin 升级
 * 统一走 runUpgrade()，进度/阶段/结果一致展示。
 */
@Composable
fun OtaScreen(ble: BleManager) {
    val state by ble.state.collectAsState()
    val progress by ble.otaProgress.collectAsState()
    val phase by ble.otaPhase.collectAsState()
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val ready = state == BleState.Ready

    var mode by remember { mutableStateOf("cloud") }            // "cloud" | "local"
    var msg by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var selectedUri by remember { mutableStateOf<Uri?>(null) }

    // 自动发现手机 Download 目录里的 .bin（MediaStore 直查，绕开 SAF 文件选择器挂起问题）
    var discoveredBins by remember { mutableStateOf<List<Pair<String, Uri>>>(emptyList()) }
    var binScanDone by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            withContext(Dispatchers.IO) {
                try {
                    val col = MediaStore.Downloads.EXTERNAL_CONTENT_URI
                    ctx.contentResolver.query(
                        col,
                        arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME),
                        null, null, null
                    )?.use { c ->
                        val idCol = c.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
                        val nameCol = c.getColumnIndexOrThrow(MediaStore.MediaColumns.DISPLAY_NAME)
                        val list = mutableListOf<Pair<String, Uri>>()
                        while (c.moveToNext()) {
                            val name = c.getString(nameCol) ?: continue
                            if (name.endsWith(".bin", ignoreCase = true)) {
                                list.add(name to ContentUris.withAppendedId(col, c.getLong(idCol)))
                            }
                        }
                        discoveredBins = list
                    }
                } catch (_: Exception) {
                    // 扫描失败不影响手动选择路径
                }
                binScanDone = true
            }
        } else {
            binScanDone = true
        }
    }

    // 云端模式状态
    var cloudChecking by remember { mutableStateOf(false) }
    var cloudBin by remember { mutableStateOf<BinInfo?>(null) }
    var cloudChecked by remember { mutableStateOf(false) }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        selectedUri = uri
        if (uri != null) msg = "已选择固件: ${uri.lastPathSegment}"
    }

    /** 统一升级入口：拿到字节后走同一套 OTA 流程 */
    fun runUpgrade(bytes: ByteArray, label: String) {
        if (busy) return
        busy = true
        ble.resetOtaProgress()   /* 清掉上次残留的进度条和阶段提示 */
        scope.launch {
            ble.startOta()
            msg = "已通知设备，开始升级 $label ..."
            val ok = ble.sendOtaData(bytes)
            msg = if (ok) "升级完成，设备重启中..." else "OTA 失败，请重试（${ble.otaPhase.value}）"
            busy = false
        }
    }

    Column(
        Modifier.fillMaxSize().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Text("蓝牙 OTA 升级", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)

        // 步骤说明
        Card(
            shape = RoundedCornerShape(14.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)
        ) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                StepRow(1, "获取固件（云端 / 本地文件）")
                StepRow(2, "查询存储基地址、擦除 flash、按 MTU 分包写入")
                StepRow(3, "设备端校验并刷写，完成后自动重启")
            }
        }

        // 模式切换
        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant)
                .padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            ModeTab("云端固件", mode == "cloud", !busy) { mode = "cloud" }
            ModeTab("本地文件", mode == "local", !busy) { mode = "local" }
        }

        when (mode) {
            // ---------------- 云端固件 ----------------
            "cloud" -> {
                OutlinedButton(
                    onClick = {
                        if (cloudChecking) return@OutlinedButton
                        cloudChecking = true
                        cloudChecked = false
                        cloudBin = null
                        scope.launch {
                            val config = withContext(Dispatchers.IO) {
                                UpdateChecker.fetchConfig()
                            }
                            cloudChecking = false
                            cloudChecked = true
                            if (config == null) {
                                msg = "获取云端固件失败：${UpdateChecker.lastError ?: "未知原因"}"
                            } else {
                                cloudBin = config.bin
                                msg = "云端最新固件版本：${config.bin.version}"
                            }
                        }
                    },
                    enabled = !busy && !cloudChecking,
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Icon(Icons.Filled.CloudDownload, null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(if (cloudChecking) "检查中..." else "检查云端最新固件")
                }
                cloudBin?.let { bin ->
                    Text(
                        "最新固件: ${bin.version}",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
                Button(
                    onClick = {
                        val bin = cloudBin ?: return@Button
                        if (busy) { msg = "有任务进行中，请稍候"; return@Button }
                        busy = true
                        msg = "正在下载云端固件 ${bin.version} ..."
                        scope.launch {
                            var dlErr: String? = null
                            /* 断流防御：单次 read 超时 10s + 总超时 40s + 自动重试 3 次。
                             * PC 实测服务器整文件毫秒级返回，手机侧卡住即网络断流，重试即恢复。
                             * 注意 withTimeout 对阻塞 IO 只能让 UI 按时返回，底层线程靠 readTimeout 自愈 */
                            val bytes = kotlinx.coroutines.withTimeoutOrNull(40_000) {
                                withContext(Dispatchers.IO) {
                                    val main = android.os.Handler(android.os.Looper.getMainLooper())
                                    var lastPct = -20
                                    var result: ByteArray? = null
                                    repeat(3) { attempt ->
                                        if (result == null) {
                                            if (attempt > 0) {
                                                main.post { msg = "下载断流，自动重试 $attempt/3 ..." }
                                                lastPct = -20
                                            }
                                            result = UpdateChecker.readBytesFromUrl(bin.url) { done, total ->
                                                val pct = done * 100 / total
                                                if (pct >= lastPct + 10) {
                                                    lastPct = pct
                                                    main.post { msg = "正在下载云端固件 ${bin.version}... $pct%" }
                                                }
                                            }
                                        }
                                    }
                                    result
                                }
                            }
                            if (bytes == null) {
                                msg = "固件下载失败（网络断流，已自动重试 3 次）${if (dlErr != null) "：$dlErr" else ""}"
                                busy = false
                            } else {
                                /* 先释放 busy 再进 runUpgrade：其入口有 if (busy) return 守卫，
                                 * 不释放会被自己的前置置位挡死，startOta 永不执行、UI 停在
                                 * 下载 99%、busy 永不释放（2026-12-04 云端 OTA 卡死根因） */
                                busy = false
                                runUpgrade(bytes, bin.version)
                            }
                        }
                    },
                    enabled = ready && cloudBin != null && !busy,
                    modifier = Modifier.fillMaxWidth().height(50.dp),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Icon(Icons.Filled.Upload, null)
                    Spacer(Modifier.width(8.dp))
                    Text("云端升级", fontSize = 16.sp, fontWeight = FontWeight.Bold)
                }
            }

            // ---------------- 本地文件 ----------------
            "local" -> {
                // 手机 Download 目录自动发现的固件，点选即用（推荐）
                if (discoveredBins.isNotEmpty()) {
                    Text(
                        "检测到手机里的固件文件（点选即用）:",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    discoveredBins.forEach { (name, uri) ->
                        Card(
                            shape = RoundedCornerShape(10.dp),
                            colors = CardDefaults.cardColors(
                                containerColor = if (selectedUri == uri)
                                    MaterialTheme.colorScheme.primaryContainer
                                else MaterialTheme.colorScheme.surfaceVariant
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable(enabled = !busy) {
                                    selectedUri = uri
                                    msg = "已选择固件: $name"
                                }
                        ) {
                            Text(
                                name,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                fontSize = 14.sp
                            )
                        }
                    }
                }
                OutlinedButton(
                    onClick = { picker.launch(arrayOf("application/octet-stream", "*/*")) },
                    enabled = !busy,
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Icon(Icons.Filled.FileDownload, null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("选择固件文件")
                }
                selectedUri?.let {
                    Text(
                        "已选择: ${it.lastPathSegment}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Button(
                    onClick = {
                        val uri = selectedUri ?: return@Button
                        if (busy) { msg = "有任务进行中，请稍候"; return@Button }
                        busy = true
                        msg = "正在读取固件文件..."
                        scope.launch {
                            var readErr: String? = null
                            /* MIUI 上 SAF 读第三方目录（微信下载等）偶发挂起且永不返回，
                             * 必须 15s 强制超时解锁 UI，提示用户换路径或重选文件 */
                            val bytes = kotlinx.coroutines.withTimeoutOrNull(15_000) {
                                withContext(Dispatchers.IO) {
                                    try {
                                        ctx.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                                    } catch (e: Exception) {
                                        readErr = e.message ?: e.javaClass.simpleName
                                        null
                                    }
                                }
                            }
                            if (bytes == null) {
                                msg = if (readErr != null) "读取文件失败：$readErr"
                                      else "读取文件超时：系统文件提供方无响应，请重新选择文件或把 bin 复制到 Download 根目录再试"
                                busy = false
                            } else {
                                runUpgrade(bytes, "本地文件")
                            }
                        }
                    },
                    enabled = ready && selectedUri != null && !busy,
                    modifier = Modifier.fillMaxWidth().height(50.dp),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Icon(Icons.Filled.Upload, null)
                    Spacer(Modifier.width(8.dp))
                    Text("本地升级", fontSize = 16.sp, fontWeight = FontWeight.Bold)
                }
            }
        }

        if (msg.isNotEmpty()) {
            Text(msg, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (phase.isNotEmpty() && phase != "升级完成，设备重启中...") {
            Text(phase, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
        }

        // 进度
        if (progress > 0f) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("升级进度", fontWeight = FontWeight.SemiBold)
                LinearProgressIndicator(
                    progress = progress,
                    modifier = Modifier.fillMaxWidth().height(12.dp).clip(RoundedCornerShape(6.dp)),
                    color = MaterialTheme.colorScheme.primary,
                    trackColor = MaterialTheme.colorScheme.surfaceVariant
                )
                Text(
                    "${"%.1f".format(progress * 100)}%",
                    fontSize = 28.sp,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary
                )
            }
        }

        if (!ready) {
            Text(
                "请先在「遥控」页连接设备",
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodySmall
            )
        }
    }
}

@Composable
private fun RowScope.ModeTab(label: String, active: Boolean, enabled: Boolean, onClick: () -> Unit) {
    Box(
        Modifier
            .weight(1f)
            .clip(RoundedCornerShape(10.dp))
            .background(if (active) MaterialTheme.colorScheme.primary else Color.Transparent)
            .clickable(enabled = enabled) { onClick() }
            .padding(vertical = 10.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            label,
            color = if (active) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
            fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
            fontSize = 14.sp
        )
    }
}

@Composable
private fun StepRow(step: Int, text: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier
                .size(20.dp)
                .clip(RoundedCornerShape(50))
                .background(MaterialTheme.colorScheme.primary),
            contentAlignment = Alignment.Center
        ) {
            Text("$step", color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.width(10.dp))
        Text(text, style = MaterialTheme.typography.bodyMedium)
    }
}
