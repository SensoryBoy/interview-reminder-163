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
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.OpenInBrowser
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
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
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.appwidget.updateAll
import com.interview.reminder.calendar.SystemCalendarSyncer
import com.interview.reminder.data.ConfigStore
import com.interview.reminder.model.InterviewEvent
import com.interview.reminder.widget.InterviewWidget
import com.interview.reminder.worker.SyncEventsWorker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 主界面：自适应日程看板（待办/已完成分类） + 163 邮箱直连配置与荣耀/小米保活指南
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
                title = {
                    Text(
                        "163 面试笔试提醒",
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                actions = {
                    IconButton(
                        onClick = {
                            if (isSyncing) return@IconButton
                            isSyncing = true
                            syncStatus = "正在扫描 163 邮箱..."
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
                    label = { Text("日程看板", maxLines = 1) }
                )
                NavigationBarItem(
                    selected = currentTab == 1,
                    onClick = { currentTab = 1 },
                    icon = { Icon(Icons.Default.Settings, contentDescription = null) },
                    label = { Text("邮箱与保活", maxLines = 1) }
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
                        scope.launch {
                            val updated = withContext(Dispatchers.IO) {
                                val nextList = store.toggleEventStatus(event.id)
                                if (store.autoSyncCalendar) {
                                    SystemCalendarSyncer.syncAll(context, store, nextList)
                                }
                                InterviewWidget().updateAll(context)
                                nextList
                            }
                            events = updated
                        }
                    },
                    onGoSettings = { currentTab = 1 }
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

private enum class StatusFilter {
    PENDING,
    DONE,
    ALL
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EventListPage(
    events: List<InterviewEvent>,
    syncStatus: String,
    onToggleStatus: (InterviewEvent) -> Unit,
    onGoSettings: () -> Unit
) {
    val context = LocalContext.current
    val conflictIds = remember(events) { InterviewEvent.detectConflictIds(events) }
    var filter by remember { mutableStateOf(StatusFilter.PENDING) }

    val pendingCount = remember(events) { events.count { it.status != "done" } }
    val doneCount = remember(events) { events.count { it.status == "done" } }

    val filteredEvents = remember(events, filter) {
        when (filter) {
            StatusFilter.PENDING -> events.filter { it.status != "done" }
            StatusFilter.DONE -> events.filter { it.status == "done" }
            StatusFilter.ALL -> events
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 14.dp)
    ) {
        Text(
            text = "同步状态: $syncStatus",
            fontSize = 12.sp,
            color = Color(0xFF64748B),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(bottom = 6.dp)
        )

        // 分段筛选：清晰区分“待办（需参加）”与“已完成（历史归档）”
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 8.dp)
        ) {
            FilterChip(
                selected = filter == StatusFilter.PENDING,
                onClick = { filter = StatusFilter.PENDING },
                label = { Text("待办 ($pendingCount)", fontSize = 13.sp) }
            )
            FilterChip(
                selected = filter == StatusFilter.DONE,
                onClick = { filter = StatusFilter.DONE },
                label = { Text("已完成 ($doneCount)", fontSize = 13.sp) }
            )
            FilterChip(
                selected = filter == StatusFilter.ALL,
                onClick = { filter = StatusFilter.ALL },
                label = { Text("全部 (${events.size})", fontSize = 13.sp) }
            )
        }

        if (filteredEvents.isEmpty()) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(24.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                val emptyHint = when {
                    events.isEmpty() -> "暂无捕获到的笔面试邮件\n请先到「邮箱与保活」填写 163 邮箱和 16 位授权码"
                    filter == StatusFilter.PENDING -> "当前所有笔面试均已处理完 🎉\n可切换到「已完成」查看历史记录"
                    else -> "暂无已完成的记录"
                }
                Text(emptyHint, color = Color(0xFF64748B), fontSize = 14.sp)
                if (events.isEmpty()) {
                    Spacer(modifier = Modifier.height(12.dp))
                    Button(onClick = onGoSettings) {
                        Text("去配置 163 邮箱")
                    }
                }
            }
        } else {
            LazyColumn(
                verticalArrangement = Arrangement.spacedBy(10.dp),
                contentPadding = PaddingValues(bottom = 16.dp)
            ) {
                items(filteredEvents, key = { it.id }) { ev ->
                    val isDone = ev.status == "done"
                    val isConflict = conflictIds.contains(ev.id)
                    val typeBgColor = when (ev.eventType) {
                        "面试" -> Color(0xFFDBEAFE)
                        "笔试" -> Color(0xFFEDE9FE)
                        "测评" -> Color(0xFFFFEDD5)
                        else -> Color(0xFFDCFCE7)
                    }
                    val typeTextColor = when (ev.eventType) {
                        "面试" -> Color(0xFF1D4ED8)
                        "笔试" -> Color(0xFF6D28D9)
                        "测评" -> Color(0xFFC2410C)
                        else -> Color(0xFF15803D)
                    }
                    val statusColor = when {
                        isDone -> Color(0xFF16A34A)
                        isConflict || ev.isUrgent() || ev.eventType == "测评" -> Color(0xFFDC2626)
                        else -> Color(0xFF2563EB)
                    }

                    Card(
                        colors = CardDefaults.cardColors(
                            containerColor = if (isDone) Color(0xFFF8FAFC) else Color.White
                        ),
                        elevation = CardDefaults.cardElevation(defaultElevation = if (isDone) 0.dp else 2.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(14.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Surface(
                                    color = typeBgColor,
                                    shape = RoundedCornerShape(6.dp)
                                ) {
                                    Text(
                                        text = ev.eventType,
                                        color = typeTextColor,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                    )
                                }
                                Text(
                                    text = ev.company,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 16.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                Text(
                                    text = when {
                                        isDone -> "已完成 ✓"
                                        isConflict -> "⚠️ 时间冲突"
                                        else -> ev.countdownText()
                                    },
                                    color = statusColor,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 13.sp,
                                    maxLines = 1
                                )
                            }

                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = "岗位: ${ev.position} · ${ev.round}",
                                fontSize = 13.sp,
                                color = Color(0xFF475569),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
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
                            if (ev.summary.isNotBlank()) {
                                Text(
                                    text = "邮件主题: ${ev.summary}",
                                    fontSize = 12.sp,
                                    color = Color(0xFF64748B),
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }

                            Spacer(modifier = Modifier.height(10.dp))
                            // FlowRow 自动换行适配不同屏幕宽度，防止小屏荣耀/小米手机按钮被裁剪
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                if (ev.accessCode.isNotBlank()) {
                                    OutlinedButton(
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                                        onClick = {
                                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                            cm.setPrimaryClip(ClipData.newPlainText("code", ev.accessCode))
                                            Toast.makeText(context, "已复制口令: ${ev.accessCode}", Toast.LENGTH_SHORT).show()
                                        }
                                    ) {
                                        Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(14.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text("复制口令", fontSize = 12.sp)
                                    }
                                }
                                if (ev.locationOrUrl.startsWith("http")) {
                                    OutlinedButton(
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                                        onClick = {
                                            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(ev.locationOrUrl))
                                            context.startActivity(intent)
                                        }
                                    ) {
                                        Icon(Icons.Default.OpenInBrowser, contentDescription = null, modifier = Modifier.size(14.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text("打开入口", fontSize = 12.sp)
                                    }
                                }
                                Button(
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                    colors = if (isDone) {
                                        ButtonDefaults.buttonColors(containerColor = Color(0xFF64748B))
                                    } else {
                                        ButtonDefaults.buttonColors()
                                    },
                                    onClick = { onToggleStatus(ev) }
                                ) {
                                    Text(
                                        text = if (isDone) "移回待办" else "标为已完成",
                                        fontSize = 12.sp
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SettingsPage(
    store: ConfigStore,
    onSynced: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var mail163User by remember { mutableStateOf(store.mail163User) }
    var mail163AuthCode by remember { mutableStateOf(store.mail163AuthCode) }
    var showAuthCode by remember { mutableStateOf(false) }
    var autoCalendar by remember { mutableStateOf(store.autoSyncCalendar) }
    var isTesting by remember { mutableStateOf(false) }
    var testResult by remember { mutableStateOf("") }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("163 邮箱直连配置（国内 5G 免翻墙直连）", fontWeight = FontWeight.Bold, fontSize = 15.sp)

        OutlinedTextField(
            value = mail163User,
            onValueChange = { mail163User = it },
            label = { Text("163 邮箱地址 (如 xxx@163.com)") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        OutlinedTextField(
            value = mail163AuthCode,
            onValueChange = { mail163AuthCode = it },
            label = { Text("16 位客户端授权码 (非网页登录密码)") },
            singleLine = true,
            visualTransformation = if (showAuthCode) VisualTransformation.None else PasswordVisualTransformation(),
            trailingIcon = {
                IconButton(onClick = { showAuthCode = !showAuthCode }) {
                    Text(if (showAuthCode) "隐藏" else "显示", fontSize = 11.sp)
                }
            },
            modifier = Modifier.fillMaxWidth()
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                "自动写入荣耀/小米系统日历（含考前30分钟闹钟）",
                modifier = Modifier.weight(1f),
                fontSize = 13.sp
            )
            Switch(checked = autoCalendar, onCheckedChange = {
                autoCalendar = it
                store.autoSyncCalendar = it
            })
        }

        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Button(
                enabled = !isTesting,
                onClick = {
                    store.mail163User = mail163User
                    store.mail163AuthCode = mail163AuthCode
                    isTesting = true
                    testResult = "正在连接 imap.163.com 扫描收件箱/垃圾箱/订阅箱..."
                    scope.launch {
                        val ok = withContext(Dispatchers.IO) { SyncEventsWorker.syncOnce(context) }
                        testResult = if (ok) {
                            "同步成功：${store.lastSyncMessage}"
                        } else {
                            store.lastSyncMessage
                        }
                        isTesting = false
                        onSynced()
                    }
                }
            ) {
                Text(if (isTesting) "扫描中..." else "保存并立即扫描")
            }

            OutlinedButton(onClick = {
                val intent = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
                context.startActivity(intent)
            }) {
                Text("打开电池优化设置")
            }
        }

        if (testResult.isNotBlank()) {
            Text(
                text = testResult,
                color = if (testResult.startsWith("同步成功")) Color(0xFF16A34A) else Color(0xFFDC2626),
                fontSize = 13.sp
            )
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(Color(0xFFF1F5F9), RoundedCornerShape(10.dp))
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text("163 授权码获取方法", fontWeight = FontWeight.Bold, fontSize = 14.sp)
            Text("1. 登录网页版 163 邮箱 (email.163.com) -> 设置 -> POP3/SMTP/IMAP。", fontSize = 12.sp)
            Text("2. 开启「IMAP/SMTP服务」并完成短信验证，复制生成的 16 位授权码填入上方。", fontSize = 12.sp)
            Spacer(modifier = Modifier.height(6.dp))
            Text("荣耀 MagicOS / 小米 HyperOS 必做保活设置", fontWeight = FontWeight.Bold, fontSize = 14.sp)
            Text("1. 桌面添加小组件：长按桌面空白处 -> 桌面卡片/小组件 -> 选择「面试笔试倒计时」。", fontSize = 12.sp)
            Text("2. 小米 HyperOS：长按本 App 图标 -> 应用信息 -> 省电策略选「无限制」，开启「自启动」。", fontSize = 12.sp)
            Text("3. 荣耀 MagicOS：设置 -> 应用 -> 应用启动管理 -> 关闭本 App「自动管理」，开启「允许自启动/后台活动」。", fontSize = 12.sp)
        }
    }
}
