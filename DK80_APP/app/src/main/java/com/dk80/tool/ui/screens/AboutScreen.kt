package com.dk80.tool.ui.screens

import android.content.ContentValues
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.compose.foundation.Image
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Phone
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import com.dk80.tool.BuildConfig
import com.dk80.tool.R
import com.dk80.tool.ble.BleManager
import com.dk80.tool.ble.OtaConfig
import com.dk80.tool.ble.UpdateChecker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.OutputStream

/**
 * 关于页：展示应用版本、作者信息、可点击拨号的电话、可长按保存的微信二维码。
 * 新增：检查服务器版本（APK / 固件 BIN），有更新时弹窗提示，用户决定是否升级。
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun AboutScreen(ble: BleManager) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var snackbarMsg by remember { mutableStateOf<String?>(null) }
    val snackbarHostState = remember { SnackbarHostState() }

    val deviceInfo by ble.info.collectAsState()
    var checking by remember { mutableStateOf(false) }
    var showUpdateDialog by remember { mutableStateOf(false) }
    var updateInfo by remember { mutableStateOf<OtaConfig?>(null) }
    var apkHasUpdate by remember { mutableStateOf(false) }
    var binHasUpdate by remember { mutableStateOf(false) }
    var downloading by remember { mutableStateOf(false) }

    LaunchedEffect(snackbarMsg) {
        snackbarMsg?.let { snackbarHostState.showSnackbar(it) }
    }

    /** 检查服务器版本并决定是否弹窗 */
    fun checkUpdate() {
        if (checking) return
        checking = true
        scope.launch {
            val config = withContext(Dispatchers.IO) { UpdateChecker.fetchConfig() }
            checking = false
            if (config == null) {
                // 展示真实失败原因（2026-11-19 排障增强，不再笼统"检查网络"）
                snackbarMsg = "检查更新失败：${UpdateChecker.lastError ?: "未知原因"}"
                return@launch
            }
            // APK 比较：语义化版本
            apkHasUpdate = UpdateChecker.hasApkUpdate(config.apk.versionName, BuildConfig.VERSION_NAME)
            // BIN 比较：设备 build 时间转 YYMMDDhhmm，与服务器时间戳比较
            val curBin = UpdateChecker.buildTimeToTimestamp(deviceInfo.build)
            binHasUpdate = UpdateChecker.hasBinUpdate(config.bin.version, curBin)
            updateInfo = config
            if (apkHasUpdate || binHasUpdate) {
                showUpdateDialog = true
            } else {
                snackbarMsg = "已是最新版本"
            }
        }
    }

    /** 下载并安装 APK */
    fun installApk(config: OtaConfig) {
        if (downloading) return
        downloading = true
        scope.launch {
            snackbarMsg = "正在下载 APK ${config.apk.versionName}..."
            val apk = withContext(Dispatchers.IO) {
                /* 下载回调在 IO 线程，进度经 Handler 切主线程刷新（每跨 10% 一次） */
                val main = android.os.Handler(android.os.Looper.getMainLooper())
                var lastPct = -20
                UpdateChecker.download(context, config.apk.url, "DK80_Tool_v${config.apk.versionName}.apk") { done, total ->
                    val pct = done * 100 / total
                    if (pct >= lastPct + 10) {
                        lastPct = pct
                        main.post { snackbarMsg = "正在下载 APK ${config.apk.versionName}... $pct%" }
                    }
                }
            }
            downloading = false
            if (apk == null) {
                snackbarMsg = "下载失败，请重试"
                return@launch
            }
            /* Android 8+ 拉系统安装器前必须有"安装未知应用"授权，
             * 否则部分 ROM（MIUI 等）静默拦截，表现为点了更新后没有任何下文 */
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
                !context.packageManager.canRequestPackageInstalls()
            ) {
                snackbarMsg = "需要\"安装未知应用\"权限：请在接下来的设置页允许后重新点更新"
                val perm = Intent(
                    android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:${context.packageName}")
                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(perm)
                return@launch
            }
            // 拉起系统安装器（用户在安装界面确认）
            try {
                snackbarMsg = "下载完成，正在拉起安装..."
                val uri = FileProvider.getUriForFile(
                    context, "${context.packageName}.fileprovider", apk
                )
                val intent = Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(uri, "application/vnd.android.package-archive")
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(intent)
            } catch (e: Exception) {
                snackbarMsg = "安装启动失败: ${e.message}"
            }
        }
    }

    /** 下载云端固件并直推 OTA 升级（2026-11-19 一键云升，无需再去 OTA 页选文件） */
    fun downloadBin(config: OtaConfig) {
        if (downloading) return
        downloading = true
        scope.launch {
            snackbarMsg = "正在下载固件 ${config.bin.version}..."
            val bytes = withContext(Dispatchers.IO) { UpdateChecker.readBytesFromUrl(config.bin.url) }
            downloading = false
            if (bytes == null) {
                snackbarMsg = "固件下载失败：${UpdateChecker.lastError ?: "未知原因"}"
                return@launch
            }
            snackbarMsg = "固件下载完成，开始 OTA 升级 ${config.bin.version}..."
            ble.startOta()
            val ok = ble.sendOtaData(bytes)
            snackbarMsg = if (ok) "OTA 升级完成，设备重启中..." else "OTA 升级失败，请重试"
        }
    }

    if (showUpdateDialog && updateInfo != null) {
        val config = updateInfo!!
        AlertDialog(
            onDismissRequest = { showUpdateDialog = false },
            title = { Text("发现新版本") },
            text = {
                Column {
                    if (apkHasUpdate) {
                        Text(
                            "APP: ${BuildConfig.VERSION_NAME} → ${config.apk.versionName}",
                            fontWeight = FontWeight.SemiBold
                        )
                        if (config.apk.releaseNotes.isNotBlank()) {
                            Text(
                                config.apk.releaseNotes,
                                fontSize = 13.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(top = 4.dp, bottom = 12.dp)
                            )
                        }
                    }
                    if (binHasUpdate) {
                        val curBin = UpdateChecker.buildTimeToTimestamp(deviceInfo.build)
                        Text(
                            "固件: ${curBin.ifBlank { "未知" }} → ${config.bin.version}",
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(top = 4.dp)
                        )
                        if (config.bin.releaseNotes.isNotBlank()) {
                            Text(
                                config.bin.releaseNotes,
                                fontSize = 13.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(top = 4.dp)
                            )
                        }
                    }
                }
            },
            confirmButton = {
                Row {
                    if (apkHasUpdate) {
                        TextButton(
                            onClick = { installApk(config); showUpdateDialog = false },
                            enabled = !downloading
                        ) { Text("更新 APP") }
                    }
                    if (binHasUpdate) {
                        TextButton(
                            onClick = { downloadBin(config) },
                            enabled = !downloading
                        ) { Text("下载固件") }
                    }
                }
            },
            dismissButton = {
                TextButton(onClick = { showUpdateDialog = false }) { Text("稍后") }
            }
        )
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // 应用 Logo（小尺寸）
            Image(
                painter = painterResource(id = R.drawable.ic_launcher),
                contentDescription = "DK80_Tool Logo",
                modifier = Modifier
                    .size(64.dp)
                    .clip(RoundedCornerShape(14.dp)),
                contentScale = ContentScale.Fit
            )

            Spacer(modifier = Modifier.height(10.dp))

            // 应用名 + 版本号
            Text(
                text = "DK80_Tool",
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onBackground
            )
            Text(
                text = "版本 v${BuildConfig.VERSION_NAME}",
                fontSize = 13.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Spacer(modifier = Modifier.height(12.dp))

            // 检查更新按钮
            Button(
                onClick = { checkUpdate() },
                enabled = !checking,
                shape = RoundedCornerShape(10.dp)
            ) {
                Icon(Icons.Filled.SystemUpdate, null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(if (checking) "检查中..." else "检查更新")
            }
            if (deviceInfo.fw.isNotBlank()) {
                Text(
                    "设备固件: ${deviceInfo.fw} (build ${deviceInfo.build})",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp)
                )
            }

            Spacer(modifier = Modifier.height(20.dp))

            // 作者信息卡片
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceVariant
                )
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = "作者信息",
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Spacer(modifier = Modifier.height(12.dp))

                    InfoRow(label = "作者", value = "方一新")

                    Spacer(modifier = Modifier.height(8.dp))

                    // 联系电话（可点击拨号）
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(MaterialTheme.colorScheme.primaryContainer)
                            .clickable {
                                val intent = Intent(Intent.ACTION_DIAL).apply {
                                    data = Uri.parse("tel:15867226577")
                                }
                                context.startActivity(intent)
                            }
                            .padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Phone,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Text(
                            text = "联系电话：15867226577",
                            fontSize = 15.sp,
                            color = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                    }
                    Text(
                        text = "点击电话号码可直接拨打",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 4.dp, start = 2.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.height(20.dp))

            // 微信二维码卡片
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                colors = CardDefaults.cardColors(
                    containerColor = Color.White
                )
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = "微信扫码添加好友",
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color.Black
                    )
                    Spacer(modifier = Modifier.height(12.dp))

                    // 二维码：长按保存到相册，之后可在微信"扫一扫→从相册选取"识别
                    Image(
                        painter = painterResource(id = R.drawable.wechat_qr),
                        contentDescription = "方一新 微信二维码",
                        modifier = Modifier
                            .size(240.dp)
                            .combinedClickable(
                                onClick = {},
                                onLongClick = {
                                    scope.launch {
                                        val result = saveQrToGallery(context)
                                        snackbarMsg = if (result) "二维码已保存到相册，可在微信扫一扫中从相册选取" else "保存失败，请重试"
                                    }
                                }
                            ),
                        contentScale = ContentScale.Fit
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = "长按二维码保存到相册",
                        fontSize = 12.sp,
                        color = Color.Gray
                    )
                }
            }

            Spacer(modifier = Modifier.height(24.dp))

            Text(
                text = "© 2026 方一新 保留所有权利",
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(modifier = Modifier.height(16.dp))
        }
    }
}

@Composable
private fun InfoRow(label: String, value: String) {
    Row(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = label,
            fontSize = 15.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.width(70.dp)
        )
        Text(
            text = value,
            fontSize = 15.sp,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSurface
        )
    }
}

/** 将微信二维码图片保存到系统相册（Pictures/DK80_Tool/），便于微信从相册扫码识别 */
private suspend fun saveQrToGallery(context: android.content.Context): Boolean = withContext(Dispatchers.IO) {
    try {
        val bitmap = BitmapFactory.decodeResource(context.resources, R.drawable.wechat_qr)
        val filename = "wechat_qr_fangyixin.jpg"
        val resolver = context.contentResolver

        val contentValues = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, filename)
            put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/DK80_Tool")
            }
        }

        val uri: Uri? = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, contentValues)
        uri ?: return@withContext false

        resolver.openOutputStream(uri)?.use { out: OutputStream ->
            bitmap.compress(Bitmap.CompressFormat.JPEG, 95, out)
        } ?: return@withContext false

        true
    } catch (e: Exception) {
        false
    }
}
