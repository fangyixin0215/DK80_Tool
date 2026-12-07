package com.dk80.tool

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.util.Log
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SettingsRemote
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.dk80.tool.ble.BleManager
import com.dk80.tool.ble.BleState
import com.dk80.tool.ui.components.ConnectionBar
import com.dk80.tool.ui.components.ScanDeviceList
import com.dk80.tool.ui.screens.AboutScreen
import com.dk80.tool.ui.screens.DashboardScreen
import com.dk80.tool.ui.screens.LogScreen
import com.dk80.tool.ui.screens.OtaScreen
import com.dk80.tool.ui.screens.RemoteScreen
import com.dk80.tool.ui.theme.DK80Theme
class MainActivity : ComponentActivity() {
    private lateinit var ble: BleManager

    /* 权限授予后默认开启扫描（2026-11-18：只出设备列表供手动点选，不再自动连接） */
    private val permLauncher = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { grants ->
        if (grants.isNotEmpty() && grants.all { it.value }) ble.startScan()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ble = BleManager.get(this)
        installCrashLog()
        if (ensurePermissions()) ble.startScan()   /* 权限已齐：立即扫描出列表 */
        setContent { DK80Theme { App(ble, ::onScanPressed) } }
    }

    /* 扫描按钮统一入口：先确保权限再扫描。
     * 权限缺失时直接调 startScan 会抛 SecurityException 导致闪退，
     * 这里走权限申请流程，授予回调里自动开始扫描 */
    private fun onScanPressed() {
        if (ensurePermissions()) ble.startScan()
    }

    /* 全局崩溃记录：未捕获异常先落盘再交给系统默认处理。
     * 文件位于 Android/data/com.dk80.tool/files/crash_log.txt，现场可直接取回堆栈 */
    private fun installCrashLog() {
        val prev = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            try {
                getExternalFilesDir(null)?.let { dir ->
                    File(dir, "crash_log.txt").appendText(
                        "\n==== ${SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())} thread=${t.name} ====\n" +
                                Log.getStackTraceString(e)
                    )
                }
            } catch (_: Exception) { }
            prev?.uncaughtException(t, e)
        }
    }

    /* 返回 true = 权限已具备（无需弹框） */
    private fun ensurePermissions(): Boolean {
        val perms = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S)
            arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
        else
            arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
        val need = perms.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }
        return if (need.isEmpty()) {
            true
        } else {
            permLauncher.launch(need.toTypedArray())
            false
        }
    }
}

private data class Tab(val route: String, val label: String, val icon: ImageVector)
private val tabs = listOf(
    Tab("remote", "遥控", Icons.Filled.SettingsRemote),
    Tab("dashboard", "工况", Icons.Filled.Info),
    Tab("log", "日志", Icons.Filled.List),
    Tab("ota", "OTA", Icons.Filled.SystemUpdate),
    Tab("about", "关于", Icons.Filled.Person)
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun App(ble: BleManager, onScanPressed: () -> Unit) {
    val nav = rememberNavController()
    val back by nav.currentBackStackEntryAsState()
    val current = back?.destination?.route ?: tabs[0].route
    val state by ble.state.collectAsState()
    val name by ble.deviceName.collectAsState()
    val scanResults by ble.scanResults.collectAsState()

    /* 扫描列表为用户主动弹出的独立对话框：只有点"扫描连接"按钮才出现，
     * 不常驻覆盖在功能页上 */
    var showScanDialog by remember { mutableStateOf(false) }
    LaunchedEffect(state) {
        // 连接建立后自动关闭；断开后若列表还开着则保持，由用户决定
        if (state == BleState.Connected || state == BleState.Ready) showScanDialog = false
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        "DK80_Tool",
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onBackground
                    )
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                    titleContentColor = MaterialTheme.colorScheme.onBackground
                )
            )
        },
        bottomBar = {
            /* 导航栏常显（2026-11-18）：NavHost 始终挂载，任何时候都能切页 */
            NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
                tabs.forEach { t ->
                    NavigationBarItem(
                        selected = current == t.route,
                        onClick = { nav.navigate(t.route) { popUpTo(tabs[0].route); launchSingleTop = true } },
                        icon = { Icon(t.icon, null) },
                        label = { Text(t.label) },
                        colors = NavigationBarItemDefaults.colors(
                            selectedIconColor = MaterialTheme.colorScheme.primary,
                            selectedTextColor = MaterialTheme.colorScheme.primary,
                            indicatorColor = MaterialTheme.colorScheme.primaryContainer
                        )
                    )
                }
            }
        }
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp)) {
            ConnectionBar(
                state = state, deviceName = name,
                onScan = {
                    onScanPressed()          // 先补权限申请，权限齐才真正开始扫描
                    showScanDialog = true    // 点"扫描连接"才弹出设备列表
                },
                onDisconnect = { ble.disconnect() }
            )
            // NavHost 始终挂载：覆盖层移除后各页完全独立、干净
            Box(Modifier.fillMaxWidth().weight(1f)) {
                NavHost(nav, startDestination = tabs[0].route, Modifier.fillMaxSize()) {
                    composable("remote") { RemoteScreen(ble) }
                    composable("dashboard") { DashboardScreen(ble) }
                    composable("log") { LogScreen(ble) }
                    composable("ota") { OtaScreen(ble) }
                    composable("about") { AboutScreen(ble) }
                }
            }
        }

        // 独立的设备扫描/选择对话框（点"扫描连接"才出现）
        if (showScanDialog) {
            AlertDialog(
                onDismissRequest = { showScanDialog = false },
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("选择 DK80 设备")
                        if (state == BleState.Scanning) {
                            Spacer(Modifier.width(10.dp))
                            CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                        }
                    }
                },
                text = {
                    Box(Modifier.fillMaxWidth().heightIn(max = 420.dp)) {
                        ScanDeviceList(
                            results = scanResults,
                            scanning = state == BleState.Scanning,
                            onConnect = { mac ->
                                ble.connect(mac)
                                // 不立即关闭：连接中状态在对话框标题显示，连接成功由 LaunchedEffect 关闭
                            }
                        )
                    }
                },
                confirmButton = {
                    TextButton(onClick = {
                        onScanPressed()   // 重新扫描（同样先走权限检查）
                    }) { Text("重新扫描") }
                },
                dismissButton = {
                    TextButton(onClick = { showScanDialog = false }) { Text("取消") }
                }
            )
        }
    }
}
