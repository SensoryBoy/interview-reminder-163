package com.interview.reminder.ui

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.OpenInBrowser
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.appwidget.updateAll
import com.interview.reminder.calendar.SystemCalendarSyncer
import com.interview.reminder.data.ConfigStore
import com.interview.reminder.data.WorkerApiClient
import com.interview.reminder.model.InterviewEvent
import com.interview.reminder.widget.InterviewWidget
import com.interview.reminder.worker.SyncEventsWorker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 主界面：日程看板 + 荣耀/小米配置与防杀后台指南
 */
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        SyncEventsWorker.schedulePeriodic(applicationContext)

        setContent {
            MaterialTheme {
                MainScreen()
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainScreen() {
    val context = LocalContext.current
    val store = remember { ConfigStore(context) }
    val scope = rememberCoroutineScope()

    var currentTab by remember { mutableIntStateOf(0) }
    var events by remember { mutableStateOf(store.getCachedEvents()) }
    var syncStatus by remember { mutableStateOf(store.lastSyncMessage) }
    var isSyncing by remember { mutableStateOf(false) }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        scope.launch {
            withContext(Dispatchers.IO) {
                SystemCalendarSyncer.syncAll(context, store, events)
            }
        }
    }

    LaunchedEffect(Unit) {
        val perms = buildList {
            add(Manifest.permission.READ_CALENDAR)
            add(Manifest.permission.WRITE_CALENDAR)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                add(Manifest.permission.POST_NOTIFICATIONS)
            }
        }.toTypedArray()
        permissionLauncher.launch(perms)
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("163 面试笔试提醒", fontWeight = FontWeight.Bold) },
                actions = {
                    IconButton(
                        onClick = {
                            if (isSyncing) return@IconButton
                            isSyncing = true
                            scope.launch {
                                withContext(Dispatchers.IO) {
                                    SyncEventsWorker.syncOnce(context)
                                }
                                events = store.getCachedEvents()
                                syncStatus = store.lastSyncMessage
                                isSyncing = false
                            }
                        }
                    ) {
                        Icon(Icons.Default.Refresh, contentDescription = "立即同步")
                    }
                }
            )
        },
        bottomBar = {
            NavigationBar {
                NavigationBarItem(
                    selected = currentTab == 0,
                    onClick = { currentTab = 0 },
                    icon = { Icon(Icons.Default.CheckCircle, contentDescription = null) },
                    label = { Text("日程看板") }
                )
                NavigationBarItem(
                    selected = currentTab == 1,
                    onClick = { currentTab = 1 },
                    icon = { Icon(Icons.Default.Settings, contentDescription = null) },
                    label = { Text("配置与保活") }
                )
            }
        }
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            if (currentTab == 0) {
                EventListPage(
                    events = events,
                    syncStatus = syncStatus,
                    onToggleStatus = { event ->
                        val nextStatus = if (event.status == "done") "pending" else "done"
                        scope.launch {
                            val res = withContext(Dispatchers.IO) {
                                WorkerApiClient.updateEventStatus(
                                    store.workerBaseUrl,
                                    store.apiToken,
                                    event.id,
                                    nextStatus
                                )
                            }
                            if (res.isSuccess) {
                                withContext(Dispatchers.IO) {
                                    SyncEventsWorker.syncOnce(context)
                                    InterviewWidget().updateAll(context)
                                }
                                events = store.getCachedEvents()
                                syncStatus = store.lastSyncMessage
                            } else {
                                Toast.makeText(context, "更新失败，请检查网络与配置", Toast.LENGTH_SHORT).show()
                            }
                        }
                    }
                )
            } else {
                SettingsPage(
                    store = store,
                    onSynced = {
                        events = store.getCachedEvents()
                        syncStatus = store.lastSyncMessage
                    }
                )
            }
        }
    }
}

@Composable
private fun EventListPage(
    events: List<InterviewEvent>,
    syncStatus: String,
    onToggleStatus: (InterviewEvent) -> Unit
) {
    val context = LocalContext.current
    val conflictIds = remember(events) { InterviewEvent.detectConflictIds(events) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp)
    ) {
        Text(
            text = "同步状态: $syncStatus",
            fontSize = 12.sp,
            color = Color(0xFF64748B),
            modifier = Modifier.padding(bottom = 8.dp)
        )

        if (events.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("暂无已捕获的面试/笔试/测评邮件\n请先在「配置与保活」中填入 Worker 地址", color = Color.Gray)
            }
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                items(events, key = { it.id }) { ev ->
                    val isDone = ev.status == "done"
                    val isConflict = conflictIds.contains(ev.id)
                    val tagColor = when {
                        isDone -> Color(0xFF94A3B8)
                        isConflict || ev.isUrgent() || ev.eventType == "测评" -> Color(0xFFDC2626)
                        else -> Color(0xFF2563EB)
                    }

                    Card(
                        colors = CardDefaults.cardColors(
                            containerColor = if (isDone) Color(0xFFF1F5F9) else Color.White
                        ),
                        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(14.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "[${ev.eventType}] ${ev.company}",
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 16.sp,
                                    modifier = Modifier.weight(1f)
                                )
                                Text(
                                    text = if (isDone) "已完成" else if (isConflict) "⚠️时间冲突" else ev.countdownText(),
                                    color = tagColor,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 13.sp
                                )
                            }

                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = "岗位: ${ev.position} · ${ev.round}",
                                fontSize = 13.sp,
                                color = Color(0xFF475569)
                            )
                            Text(
                                text = "时间: ${ev.formattedTime()}",
                                fontSize = 13.sp,
                                color = Color(0xFF0F172A),
                                fontWeight = FontWeight.Medium
                            )

                            if (ev.accessCode.isNotBlank()) {
                                Text(
                                    text = "口令/会议号: ${ev.accessCode}",
                                    fontSize = 12.sp,
                                    color = Color(0xFF334155)
                                )
                            }

                            Spacer(modifier = Modifier.height(8.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                if (ev.accessCode.isNotBlank()) {
                                    OutlinedButton(onClick = {
                                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                        cm.setPrimaryClip(ClipData.newPlainText("code", ev.accessCode))
                                        Toast.makeText(context, "已复制口令: ${ev.accessCode}", Toast.LENGTH_SHORT).show()
                                    }) {
                                        Icon(Icons.Default.ContentCopy, contentDescription = null)
                                        Spacer(Modifier.width(4.dp))
                                        Text("复制口令", fontSize = 12.sp)
                                    }
                                }
                                if (ev.locationOrUrl.startsWith("http")) {
                                    OutlinedButton(onClick = {
                                        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(ev.locationOrUrl))
                                        context.startActivity(intent)
                                    }) {
                                        Icon(Icons.Default.OpenInBrowser, contentDescription = null)
                                        Spacer(Modifier.width(4.dp))
                                        Text("打开入口", fontSize = 12.sp)
                                    }
                                }
                                Button(onClick = { onToggleStatus(ev) }) {
                                    Text(if (isDone) "恢复待办" else "标为已完成", fontSize = 12.sp)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsPage(
    store: ConfigStore,
    onSynced: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var baseUrl by remember { mutableStateOf(store.workerBaseUrl) }
    var token by remember { mutableStateOf(store.apiToken) }
    var autoCalendar by remember { mutableStateOf(store.autoSyncCalendar) }
    var testResult by remember { mutableStateOf("") }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        OutlinedTextField(
            value = baseUrl,
            onValueChange = { baseUrl = it },
            label = { Text("Cloudflare Worker 地址 (如 https://xxx.workers.dev)") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        OutlinedTextField(
            value = token,
            onValueChange = { token = it },
            label = { Text("API_TOKEN (与 Worker 中配置的密钥一致)") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("自动写入荣耀/小米系统日历（含考前30分钟闹钟）", modifier = Modifier.weight(1f), fontSize = 13.sp)
            Switch(checked = autoCalendar, onCheckedChange = {
                autoCalendar = it
                store.autoSyncCalendar = it
            })
        }

        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Button(onClick = {
                store.workerBaseUrl = baseUrl
                store.apiToken = token
                scope.launch {
                    val health = withContext(Dispatchers.IO) { WorkerApiClient.checkHealth(baseUrl) }
                    if (health.isSuccess) {
                        val ok = withContext(Dispatchers.IO) { SyncEventsWorker.syncOnce(context) }
                        testResult = if (ok) "连接与同步成功" else "健康检查通过，但 Token 鉴权或拉取失败"
                        onSynced()
                    } else {
                        testResult = "连接失败: ${health.exceptionOrNull()?.message}"
                    }
                }
            }) {
                Text("保存并测试同步")
            }

            OutlinedButton(onClick = {
                val intent = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
                context.startActivity(intent)
            }) {
                Text("打开电池优化设置")
            }
        }

        if (testResult.isNotBlank()) {
            Text(testResult, color = Color(0xFF2563EB), fontSize = 13.sp)
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(Color(0xFFF1F5F9), RoundedCornerShape(10.dp))
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text("荣耀 MagicOS / 小米 HyperOS 必做保活设置", fontWeight = FontWeight.Bold, fontSize = 14.sp)
            Text("1. 桌面添加小组件：长按桌面空白处 -> 桌面卡片/小组件 -> 选择「163面试提醒」。", fontSize = 12.sp)
            Text("2. 小米 HyperOS：长按本 App 图标 -> 应用信息 -> 省电策略选「无限制」，开启「自启动」。", fontSize = 12.sp)
            Text("3. 荣耀 MagicOS：设置 -> 应用 -> 应用启动管理 -> 关闭本 App「自动管理」，全选「允许自启动/后台活动」。", fontSize = 12.sp)
            Text("4. 秒级推送通道：手机同时安装 ntfy App 并订阅 Worker 中配置的 NTFY_TOPIC_URL 主题。", fontSize = 12.sp)
        }
    }
}
