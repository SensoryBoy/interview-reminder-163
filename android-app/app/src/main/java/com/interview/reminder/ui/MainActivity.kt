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
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.OpenInBrowser
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.viewinterop.AndroidView
import androidx.glance.appwidget.updateAll
import com.interview.reminder.calendar.SystemCalendarSyncer
import com.interview.reminder.data.ConfigStore
import com.interview.reminder.model.InterviewEvent
import com.interview.reminder.update.GiteeReleaseInfo
import com.interview.reminder.update.GiteeUpdater
import com.interview.reminder.widget.InterviewWidget
import com.interview.reminder.worker.SyncEventsWorker
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 主界面：自适应日程看板 + 163 原邮件全文阅读与一键唤起网易邮箱 + 保活指南
 */
class MainActivity : ComponentActivity() {

    private var pendingOpenEventId by mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        SyncEventsWorker.schedulePeriodic(applicationContext)
        pendingOpenEventId = intent?.getStringExtra("open_event_id")

        setContent {
            MaterialTheme {
                MainScreen(
                    openEventId = pendingOpenEventId,
                    onConsumeOpenEventId = { pendingOpenEventId = null }
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        pendingOpenEventId = intent.getStringExtra("open_event_id")
    }
}

/**
 * 唤起网易邮箱大师客户端（未安装时回退至 163 邮箱网页版），并自动复制邮件标题便于秒搜定位
 */
private fun launchNetEaseMailForEvent(context: Context, ev: InterviewEvent) {
    val subjectToCopy = ev.mailSubject.ifBlank { ev.summary }
    if (subjectToCopy.isNotBlank()) {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("mail_subject", subjectToCopy))
    }

    val pm = context.packageManager
    val launchIntent = pm.getLaunchIntentForPackage("com.netease.mail")
        ?: pm.getLaunchIntentForPackage("com.netease.mobimail")

    if (launchIntent != null) {
        launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        Toast.makeText(context, "已复制邮件标题，正在打开网易邮箱大师", Toast.LENGTH_SHORT).show()
        context.startActivity(launchIntent)
        return
    }

    val schemeOpened = runCatching {
        val schemeIntent = Intent(Intent.ACTION_VIEW, Uri.parse("neteasemail://")).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(schemeIntent)
        true
    }.getOrDefault(false)

    if (schemeOpened) {
        Toast.makeText(context, "已复制邮件标题，正在唤起网易邮箱", Toast.LENGTH_SHORT).show()
        return
    }

    // 未安装网易邮箱客户端时打开 163 网页版
    Toast.makeText(context, "未检测到邮箱大师，已复制标题并打开 163 网页邮箱", Toast.LENGTH_SHORT).show()
    val webIntent = Intent(Intent.ACTION_VIEW, Uri.parse("https://mail.163.com")).apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    runCatching { context.startActivity(webIntent) }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainScreen(
    openEventId: String?,
    onConsumeOpenEventId: () -> Unit
) {
    val context = LocalContext.current
    val store = remember { ConfigStore(context) }
    val scope = rememberCoroutineScope()

    var currentTab by remember { mutableIntStateOf(0) }
    var events by remember { mutableStateOf(store.getCachedEvents()) }
    var syncStatus by remember { mutableStateOf(store.lastSyncMessage) }
    var isSyncing by remember { mutableStateOf(false) }
    var selectedMailEvent by remember { mutableStateOf<InterviewEvent?>(null) }

    // 响应从桌面可滑动小组件点击某条日程直接进入原邮件详情
    LaunchedEffect(openEventId, events) {
        if (!openEventId.isNullOrBlank()) {
            val target = events.firstOrNull { it.id == openEventId }
            if (target != null) {
                selectedMailEvent = target
            }
            onConsumeOpenEventId()
        }
    }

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

    // 若当前打开了某封 163 原邮件详情页，全屏展示原邮件并接管返回键
    val viewingEvent = selectedMailEvent
    if (viewingEvent != null) {
        OriginalMailReaderScreen(
            event = viewingEvent,
            mailHtml = remember(viewingEvent.id) { store.getMailHtml(viewingEvent.id) },
            onBack = { selectedMailEvent = null },
            onOpenNetEaseApp = { launchNetEaseMailForEvent(context, viewingEvent) }
        )
        return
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
                    label = { Text("设置与更新", maxLines = 1) }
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
                    onOpenOriginalMail = { ev -> selectedMailEvent = ev },
                    onJumpNetEaseMail = { ev -> launchNetEaseMailForEvent(context, ev) },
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

/**
 * 原版 163 邮件全文阅读页（原样渲染 HTML 邮件排版 + 支持点击邮件内链接 + 一键跳转网易邮箱客户端）
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun OriginalMailReaderScreen(
    event: InterviewEvent,
    mailHtml: String,
    onBack: () -> Unit,
    onOpenNetEaseApp: () -> Unit
) {
    val context = LocalContext.current
    BackHandler(onBack = onBack)

    val fullTitle = event.mailSubject.ifBlank { event.summary.ifBlank { "${event.company} ${event.eventType}" } }
    val wrappedHtml = remember(mailHtml, event.id) {
        val bodyContent = mailHtml.ifBlank {
            "<p style='color:#475569;'>当前缓存中暂无该邮件正文，请返回首页点击右上角「刷新」重新拉取一次 163 邮箱即可查看原邮件全文。</p>"
        }
        """
        <!DOCTYPE html>
        <html>
        <head>
            <meta charset="utf-8" />
            <meta name="viewport" content="width=device-width, initial-scale=1.0" />
            <style>
                body {
                    font-family: -apple-system, BlinkMacSystemFont, "Segoe UI", Roboto, sans-serif;
                    color: #0F172A;
                    background: #FFFFFF;
                    font-size: 15px;
                    line-height: 1.65;
                    word-wrap: break-word;
                    overflow-wrap: break-word;
                    padding: 14px;
                    margin: 0;
                }
                img, table { max-width: 100% !important; height: auto !important; }
                a { color: #1D4ED8; word-break: break-all; }
            </style>
        </head>
        <body>$bodyContent</body>
        </html>
        """.trimIndent()
    }

    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
                title = {
                    Text(
                        text = "163 原邮件详情",
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1
                    )
                },
                actions = {
                    TextButton(onClick = onOpenNetEaseApp) {
                        Text("去网易邮箱", fontWeight = FontWeight.Bold, color = Color(0xFF1D4ED8))
                    }
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .background(Color.White)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color(0xFFF8FAFC))
                    .padding(horizontal = 14.dp, vertical = 10.dp)
            ) {
                Text(
                    text = fullTitle,
                    fontWeight = FontWeight.Bold,
                    fontSize = 15.sp,
                    color = Color(0xFF0F172A)
                )
                if (event.mailSender.isNotBlank()) {
                    Spacer(modifier = Modifier.height(3.dp))
                    Text(
                        text = "发件人: ${event.mailSender}",
                        fontSize = 12.sp,
                        color = Color(0xFF475569)
                    )
                }
                Spacer(modifier = Modifier.height(3.dp))
                Text(
                    text = "识别时间: ${event.formattedTime()}",
                    fontSize = 12.sp,
                    color = Color(0xFF334155)
                )

                if (event.locationOrUrl.startsWith("http") || event.accessCode.isNotBlank()) {
                    Spacer(modifier = Modifier.height(8.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        if (event.locationOrUrl.startsWith("http")) {
                            Button(
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 5.dp),
                                onClick = {
                                    runCatching {
                                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(event.locationOrUrl)))
                                    }
                                }
                            ) {
                                Icon(Icons.Default.OpenInBrowser, contentDescription = null, modifier = Modifier.size(14.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("进入会议/答题链接", fontSize = 12.sp)
                            }
                        }
                        if (event.accessCode.isNotBlank()) {
                            OutlinedButton(
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 5.dp),
                                onClick = {
                                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                    cm.setPrimaryClip(ClipData.newPlainText("code", event.accessCode))
                                    Toast.makeText(context, "已复制口令: ${event.accessCode}", Toast.LENGTH_SHORT).show()
                                }
                            ) {
                                Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(14.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("复制口令 ${event.accessCode}", fontSize = 12.sp)
                            }
                        }
                    }
                }
            }

            HorizontalDivider(color = Color(0xFFE2E8F0))

            // 渲染 163 原邮件 HTML，点击邮件内超链接直接调用系统浏览器或腾讯会议打开
            AndroidView(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                factory = { ctx ->
                    WebView(ctx).apply {
                        settings.javaScriptEnabled = false
                        settings.loadsImagesAutomatically = true
                        settings.defaultTextEncodingName = "utf-8"
                        webViewClient = object : WebViewClient() {
                            override fun shouldOverrideUrlLoading(
                                view: WebView?,
                                request: WebResourceRequest?
                            ): Boolean {
                                val targetUri = request?.url ?: return false
                                runCatching {
                                    val extIntent = Intent(Intent.ACTION_VIEW, targetUri).apply {
                                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                    }
                                    ctx.startActivity(extIntent)
                                }
                                return true
                            }
                        }
                    }
                },
                update = { webView ->
                    webView.loadDataWithBaseURL(null, wrappedHtml, "text/html", "UTF-8", null)
                }
            )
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
    onOpenOriginalMail: (InterviewEvent) -> Unit,
    onJumpNetEaseMail: (InterviewEvent) -> Unit,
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
            color = Color(0xFF475569),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(bottom = 6.dp)
        )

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
                    filter == StatusFilter.PENDING -> "当前所有笔面试均已处理完\n可切换到「已完成」查看历史记录"
                    else -> "暂无已完成的记录"
                }
                Text(emptyHint, color = Color(0xFF475569), fontSize = 14.sp)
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
                        "面试" -> Color(0xFF1E40AF)
                        "笔试" -> Color(0xFF5B21B6)
                        "测评" -> Color(0xFF9A3412)
                        else -> Color(0xFF166534)
                    }
                    val statusColor = when {
                        isDone -> Color(0xFF15803D)
                        isConflict || ev.isUrgent() || ev.eventType == "测评" -> Color(0xFFB91C1C)
                        else -> Color(0xFF1D4ED8)
                    }

                    Card(
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(
                            1.dp,
                            if (isConflict && !isDone) Color(0xFFFCA5A5) else Color(0xFFE2E8F0)
                        ),
                        colors = CardDefaults.cardColors(
                            containerColor = if (isDone) Color(0xFFF8FAFC) else Color.White
                        ),
                        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onOpenOriginalMail(ev) }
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
                                    color = Color(0xFF0F172A),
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
                                color = Color(0xFF334155),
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
                            val displaySubject = ev.mailSubject.ifBlank { ev.summary }
                            if (displaySubject.isNotBlank()) {
                                Text(
                                    text = "邮件主题: $displaySubject",
                                    fontSize = 12.sp,
                                    color = Color(0xFF475569),
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }

                            Spacer(modifier = Modifier.height(10.dp))
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                OutlinedButton(
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                                    onClick = { onOpenOriginalMail(ev) }
                                ) {
                                    Icon(Icons.Default.Email, contentDescription = null, modifier = Modifier.size(14.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("查看原邮件", fontSize = 12.sp)
                                }

                                OutlinedButton(
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                                    onClick = { onJumpNetEaseMail(ev) }
                                ) {
                                    Icon(Icons.Default.OpenInBrowser, contentDescription = null, modifier = Modifier.size(14.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("跳网易邮箱", fontSize = 12.sp)
                                }

                                if (ev.locationOrUrl.startsWith("http")) {
                                    OutlinedButton(
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                                        onClick = {
                                            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(ev.locationOrUrl))
                                            runCatching { context.startActivity(intent) }
                                        }
                                    ) {
                                        Icon(Icons.Default.OpenInBrowser, contentDescription = null, modifier = Modifier.size(14.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text("进入链接", fontSize = 12.sp)
                                    }
                                }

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

                                Button(
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                    colors = if (isDone) {
                                        ButtonDefaults.buttonColors(containerColor = Color(0xFF475569))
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

    // Gitee 在线更新状态
    val localVersion = remember { GiteeUpdater.getLocalVersionName(context) }
    var giteeRepo by remember { mutableStateOf(store.giteeRepo) }
    var giteeToken by remember { mutableStateOf(store.giteeToken) }
    var showGiteeToken by remember { mutableStateOf(false) }
    var isCheckingUpdate by remember { mutableStateOf(false) }
    var isDownloadingApk by remember { mutableStateOf(false) }
    var downloadProgress by remember { mutableIntStateOf(0) }
    var updateStatusMsg by remember { mutableStateOf("") }
    var latestRelease by remember { mutableStateOf<GiteeReleaseInfo?>(null) }
    var downloadedApkFile by remember { mutableStateOf<File?>(null) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("163 邮箱直连配置（v$localVersion 国内免翻墙版）", fontWeight = FontWeight.Bold, fontSize = 15.sp)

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
                color = if (testResult.startsWith("同步成功")) Color(0xFF15803D) else Color(0xFFB91C1C),
                fontSize = 13.sp
            )
        }

        HorizontalDivider(color = Color(0xFFE2E8F0), modifier = Modifier.padding(vertical = 4.dp))

        // Gitee 国内免翻墙应用内在线更新区域
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Gitee 在线更新",
                fontWeight = FontWeight.Bold,
                fontSize = 15.sp,
                modifier = Modifier.weight(1f)
            )
            Surface(
                color = Color(0xFFE2E8F0),
                shape = RoundedCornerShape(6.dp)
            ) {
                Text(
                    text = "当前 v$localVersion",
                    fontSize = 11.sp,
                    color = Color(0xFF334155),
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                )
            }
        }

        OutlinedTextField(
            value = giteeRepo,
            onValueChange = { giteeRepo = it },
            label = { Text("Gitee 仓库 (如 用户名/interview-reminder-163)") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        OutlinedTextField(
            value = giteeToken,
            onValueChange = { giteeToken = it },
            label = { Text("Gitee 私人令牌 (公开仓库留空，私有仓库填写)") },
            singleLine = true,
            visualTransformation = if (showGiteeToken) VisualTransformation.None else PasswordVisualTransformation(),
            trailingIcon = {
                IconButton(onClick = { showGiteeToken = !showGiteeToken }) {
                    Text(if (showGiteeToken) "隐藏" else "显示", fontSize = 11.sp)
                }
            },
            modifier = Modifier.fillMaxWidth()
        )

        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Button(
                enabled = !isCheckingUpdate && !isDownloadingApk,
                onClick = {
                    store.giteeRepo = giteeRepo
                    store.giteeToken = giteeToken
                    isCheckingUpdate = true
                    updateStatusMsg = "正在查询 Gitee 最新发行版..."
                    scope.launch {
                        val res = withContext(Dispatchers.IO) {
                            GiteeUpdater.checkLatestRelease(context, giteeRepo, giteeToken)
                        }
                        res.fold(
                            onSuccess = { info ->
                                latestRelease = info
                                updateStatusMsg = if (info.hasUpdate) {
                                    "发现新版本 ${info.tagName}（当前 v$localVersion）"
                                } else {
                                    "当前已是最新版本 (最新 Release: ${info.tagName})"
                                }
                            },
                            onFailure = { err ->
                                latestRelease = null
                                updateStatusMsg = "检查失败：${err.message}"
                            }
                        )
                        isCheckingUpdate = false
                    }
                }
            ) {
                Text(if (isCheckingUpdate) "检查中..." else "保存并检查更新")
            }

            val cachedFile = downloadedApkFile
            if (cachedFile != null && cachedFile.exists()) {
                OutlinedButton(
                    onClick = { GiteeUpdater.installApk(context, cachedFile) }
                ) {
                    Text("调起系统安装")
                }
            }
        }

        if (updateStatusMsg.isNotBlank()) {
            Text(
                text = updateStatusMsg,
                color = when {
                    updateStatusMsg.startsWith("发现新版本") -> Color(0xFF1D4ED8)
                    updateStatusMsg.startsWith("当前已是最新") || updateStatusMsg.startsWith("下载完成") -> Color(0xFF15803D)
                    else -> Color(0xFFB91C1C)
                },
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium
            )
        }

        val releaseInfo = latestRelease
        if (releaseInfo != null && releaseInfo.hasUpdate) {
            Card(
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, Color(0xFFBFDBFE)),
                colors = CardDefaults.cardColors(containerColor = Color(0xFFF8FAFC)),
                elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "${releaseInfo.title} (${releaseInfo.tagName})",
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.sp,
                        color = Color(0xFF0F172A)
                    )
                    Text(
                        text = releaseInfo.changelog,
                        fontSize = 12.sp,
                        color = Color(0xFF334155)
                    )

                    if (isDownloadingApk) {
                        LinearProgressIndicator(
                            progress = { downloadProgress / 100f },
                            modifier = Modifier.fillMaxWidth()
                        )
                        Text("正在下载安装包: $downloadProgress%", fontSize = 12.sp, color = Color(0xFF1D4ED8))
                    }

                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        if (releaseInfo.apkDownloadUrl.isNotBlank()) {
                            Button(
                                enabled = !isDownloadingApk,
                                onClick = {
                                    isDownloadingApk = true
                                    downloadProgress = 0
                                    scope.launch {
                                        val dlRes = withContext(Dispatchers.IO) {
                                            GiteeUpdater.downloadApk(
                                                context = context,
                                                apkUrl = releaseInfo.apkDownloadUrl,
                                                accessToken = giteeToken,
                                                onProgress = { pct ->
                                                    scope.launch { downloadProgress = pct }
                                                }
                                            )
                                        }
                                        isDownloadingApk = false
                                        dlRes.fold(
                                            onSuccess = { apkFile ->
                                                downloadedApkFile = apkFile
                                                updateStatusMsg = "下载完成，正在调起系统覆盖安装..."
                                                GiteeUpdater.installApk(context, apkFile)
                                            },
                                            onFailure = { err ->
                                                updateStatusMsg = "下载失败：${err.message}"
                                            }
                                        )
                                    }
                                }
                            ) {
                                Text("应用内下载并安装", fontSize = 12.sp)
                            }
                        }

                        OutlinedButton(
                            onClick = {
                                val intent = Intent(Intent.ACTION_VIEW, Uri.parse(releaseInfo.releaseWebUrl))
                                runCatching { context.startActivity(intent) }
                            }
                        ) {
                            Text("浏览器打开下载页", fontSize = 12.sp)
                        }
                    }
                }
            }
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
            Text("1. 桌面添加小组件：长按桌面空白处 -> 桌面卡片/小组件 -> 选择「面试笔试倒计时」（支持上下自由滑动）。", fontSize = 12.sp)
            Text("2. 小米 HyperOS：长按本 App 图标 -> 应用信息 -> 省电策略选「无限制」，开启「自启动」。", fontSize = 12.sp)
            Text("3. 荣耀 MagicOS：设置 -> 应用 -> 应用启动管理 -> 关闭本 App「自动管理」，开启「允许自启动/后台活动」。", fontSize = 12.sp)
        }
    }
}
