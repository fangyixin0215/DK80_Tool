package com.dk80.tool.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BluetoothSearching
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dk80.tool.ble.ScannedDevice
import com.dk80.tool.ui.theme.Good
import com.dk80.tool.ui.theme.Info

/**
 * 扫描结果设备列表（2026-11-18 手动选连）：扫描期间按 RSSI 降序实时刷新，
 * 点击条目连接该设备。不再有任何自动连接行为。
 */
@Composable
fun ScanDeviceList(
    results: List<ScannedDevice>,
    scanning: Boolean,
    onConnect: (String) -> Unit,
) {
    Column(Modifier.fillMaxSize().padding(vertical = 12.dp)) {
        Text(
            text = if (scanning) "扫描中，点击设备连接" else "扫描结果（点击重新扫描刷新）",
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(bottom = 10.dp)
        )
        if (results.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(
                        Icons.Filled.BluetoothSearching, null,
                        tint = Info, modifier = Modifier.size(44.dp)
                    )
                    Spacer(Modifier.height(10.dp))
                    Text(
                        if (scanning) "正在搜索 DK80 设备..." else "未发现设备",
                        color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 14.sp
                    )
                }
            }
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(results, key = { it.mac }) { d ->
                    Card(
                        modifier = Modifier.fillMaxWidth().clickable { onConnect(d.mac) },
                        shape = RoundedCornerShape(14.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                    ) {
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(d.name, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                                Text(
                                    d.mac, fontSize = 12.sp,
                                    fontFamily = FontFamily.Monospace,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Text(
                                "${d.rssi} dBm",
                                fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
                                color = if (d.rssi >= -70) Good else Info
                            )
                        }
                    }
                }
            }
        }
    }
}
