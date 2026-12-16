# 163 面试笔试提醒助手 (Interview Reminder for 163 Mail)

![Platform](https://img.shields.io/badge/Platform-Android%208.0%2B-3DDC84?logo=android&logoColor=white)
![Version](https://img.shields.io/badge/Version-v1.2.0-1D4ED8)
![UI](https://img.shields.io/badge/UI-Jetpack%20Compose%20%2B%20Glance-5B21B6)
![Network](https://img.shields.io/badge/163%20IMAP-%E5%9B%BD%E5%86%85%E5%85%8D%E7%BF%BB%E5%A2%99%E7%9B%B4%E8%BF%9E-15803D)

专为**校招（秋招/春招）、实习与社招海投**打造的 Android 原生求职日程自动提醒工具。  
应用直接通过 SSL 连接网易国内服务器 `imap.163.com:993`（**国内 5G / Wi-Fi 免翻墙秒连，零第三方服务器依赖**），自动扫描收件箱、垃圾箱与订阅箱中的**面试、笔试、在线测评（DDL）与 Offer** 邮件，离线提取时间、轮次、会议号/口令及作答链接，并联动**桌面可自由滑动小组件**与**荣耀 / 小米系统原生日历强闹钟**，防止漏看任何一场关键考核。

---

## 一、 安装包下载与在线更新

* **国内高速下载（Gitee Releases，荣耀/小米手机浏览器点开直装）**：
  * 最新版主页：<https://gitee.com/pbshine/interview-reminder-163/releases>
  * `v1.2.0` 直装包：<https://gitee.com/pbshine/interview-reminder-163/releases/download/v1.2.0/interview-reminder-v1.2.0.apk>
* **GitHub Releases 备份**：
  * <https://github.com/SensoryBoy/interview-reminder-163/releases>
* **应用内在线更新**：`v1.2.0` 起已内置 Gitee OTA 在线更新器（默认绑定 `pbshine/interview-reminder-163`），在 App「**设置与更新**」页点击 **「保存并检查更新」** 即可应用内下载并覆盖升级（自动保留已填邮箱凭据与历史待办状态）。

---

## 二、 核心特性

1. **163 邮箱国内直连 + 全文件夹防漏检**
   * 原生实现 RFC 2971 `IMAP ID` 握手声明，彻底解决第三方客户端连网易邮箱报 `SELECT Unsafe Login` 的经典问题。
   * 以只读模式（`Folder.READ_ONLY`）同时扫描 **`INBOX`（收件箱）、`Junk`、`垃圾邮件`、`订阅邮件`、`广告邮件`**，避免北森、牛客、赛码、Moka 等群发测评通知被误判入垃圾箱而漏检，且不会污染原邮箱未读状态。
2. **零外部 API 依赖的本地离线提取引擎**
   * 无需配置大模型 API Key，手机本地自动完成：
     * **事件分类**：`面试`、`笔试`、`测评`、`Offer`
     * **时间换算**：支持 `2026-12-18 14:00`、`12月18日下午2点` 等绝对时间，以及 `48小时内`、`72小时内`、`3天内` 等相对截止时间（自动锚定邮件发送时间换算为东八区 `+08:00`）
     * **关键要素抽取**：公司名称、轮次（一面~终面/HR面/统一笔试等）、会议号/口令/准考证号、会议或作答 URL
3. **撞车冲突实时预警**
   * 当两场未完成的面试/笔试时间区间发生重叠时，看板卡片与桌面小组件同步高亮 **`⚠️ 时间冲突`** 警示。
4. **可自由上下滑动的桌面小组件（Jetpack Glance）**
   * 基于 `androidx.glance.appwidget.lazy.LazyColumn` 构建原生可滚动桌面卡片，支持手指**在手机桌面上直接上下滑动浏览全部待办**，支持自由拉伸缩放尺寸（默认 `4x3`）。
   * 桌面卡片集成：**顶部一键刷新**、**右侧 `✓` 一键完成打卡**、**点击任意条目直达该封 163 原邮件全文**。
5. **163 原版 HTML 邮件阅读 + 一键跳网易邮箱**
   * **原邮件 0 秒查看**：本地安全 `WebView`（禁用 JS 防 XSS）原样渲染 163 邮件 HTML 表格与排版，邮件内所有腾讯会议、牛客、测评超链接点击直接跳转。
   * **一键唤起网易邮箱**：点击 **「跳网易邮箱」** 自动复制该邮件精确标题至剪贴板，并优先拉起手机上的 **网易邮箱大师 App**（`com.netease.mail`，未安装时自动回退至 `mail.163.com`），方便回复 HR 或下载附件。
6. **荣耀 / 小米系统原生日历双闹钟接管**
   * 自动将待办事件写入手机系统本地日历（`CalendarContract`），默认附加 **提前 1 天 + 提前 30 分钟** 双闹钟提醒；标记为“已完成”后自动从系统日历移除闹钟，无视后台省电清理。

---

## 三、 系统架构与工程目录

### 1. 运行链路图

```text
[163 邮箱服务器 imap.163.com:993]
        │  SSL + 16位授权码 + RFC 2971 ID 指令 (只读扫描收件箱/垃圾箱/订阅箱)
        ▼
[Android 客户端 (Imap163Client + RecruitEventExtractor)]
        ├──> 本地持久化与去重状态机 (ConfigStore: 待办/已完成分类 + 原邮件HTML独立缓存)
        ├──> 桌面可滑动小组件 (InterviewWidget: Glance LazyColumn + 倒计时 + 冲突告警 + 桌面✓打卡)
        ├──> 系统原生日历同步 (SystemCalendarSyncer: 提前1天/30分钟原生闹钟)
        ├──> 临近高优横幅通知 (ReminderNotifier + WorkManager 15分钟周期同步)
        └──> Gitee 在线更新器 (GiteeUpdater: API v5 版本比对 + PK魔数校验 + FileProvider覆盖安装)
```

### 2. 目录结构说明

```text
面试提醒工具/
├── android-app/                          # Android 原生客户端与桌面小组件工程 (Kotlin + Compose + Glance)
│   └── app/src/main/
│       ├── AndroidManifest.xml           # 权限声明、网易邮箱包可见性 queries、小组件 Receiver 与 FileProvider
│       ├── java/com/interview/reminder/
│       │   ├── mail/
│       │   │   ├── Imap163Client.kt          # 163 邮箱 SSL 直连、RFC 2971 ID 握手与多文件夹邮件抓取
│       │   │   └── RecruitEventExtractor.kt  # 求职事件分类、相对/绝对时间换算、公司/轮次/口令正则提取
│       │   ├── model/InterviewEvent.kt       # 事件数据模型、倒计时文案计算与时间重叠冲突检测算法
│       │   ├── data/
│       │   │   ├── ConfigStore.kt            # 本地配置、日程 JSON 与原邮件 HTML 独立持久化存储
│       │   │   └── WorkerApiClient.kt        # 可选云端 Worker 接口兼容客户端
│       │   ├── calendar/SystemCalendarSyncer.kt  # Android 系统日历写入、更新、双闹钟与已完成清理
│       │   ├── notification/ReminderNotifier.kt  # 临近考核 (2h / 30m) 本地高优先级横幅提醒
│       │   ├── worker/SyncEventsWorker.kt        # WorkManager 15 分钟后台周期同步调度
│       │   ├── widget/InterviewWidget.kt         # Jetpack Glance 可自由上下滑动桌面小组件
│       │   ├── update/GiteeUpdater.kt            # Gitee Releases API v5 在线检查、下载校验与覆盖安装
│       │   └── ui/MainActivity.kt                # 日程看板 (待办/已完成/全部)、原邮件阅读器与设置更新页
│       └── res/xml/
│           ├── interview_widget_info.xml     # 桌面小组件尺寸与缩放元数据 (4x3 默认，支持横纵自由缩放)
│           └── file_paths.xml                # 在线更新 APK 安装共享路径配置
├── cloudflare-worker/                    # [可选扩展] Cloudflare Email Worker 边缘解析、ICS 订阅流与 ntfy 推送
├── imap-fallback/                        # [可选扩展] Python 端 163 IMAP 扫描上报脚本 (支持 GitHub Actions 定时运行)
├── publish-gitee-release.ps1             # Windows 一键编译 APK 并自动上传发布至 Gitee Releases 脚本
└── README.md
```

---

## 四、 邮件识别规则与关键词说明

| 阶段 | 匹配范围 | 内置关键词 / 规则 |
| :--- | :--- | :--- |
| **文件夹范围** | 每个命中文件夹最新 25 封 | `INBOX`、`Junk`、`垃圾邮件`、`订阅邮件`、`广告邮件` |
| **L1 邮件头预筛** | 主题 + 发件人（命中才拉正文） | `面试`、`笔试`、`测评`、`性格测试`、`心理测试`、`邀约`、`Offer`、`录用`、`在线测试`、`牛客`、`赛码`、`北森`、`Moka`、`腾讯会议`、`招聘`、`校招`、`实习`、`通知` |
| **L2 核心确认** | 主题 + 正文前 1200 字 | `面试`、`笔试`、`测评`、`性格测试`、`心理测试`、`邀约`、`Offer`、`录用`、`在线测试`、`牛客`、`赛码`、`腾讯会议`、`机试` |
| **事件分类优先级** | 全文正则判定 | 1. **Offer**（`Offer / 录用通知 / 录用意向`）<br>2. **测评**（`测评 / 性格测试 / 心理测试 / 胜任力`）<br>3. **笔试**（`笔试 / 机试 / 在线考试 / 在线测试`）<br>4. **面试**（其余命中核心词默认归类） |
| **轮次与口令提取** | 全文正则抽取 | 轮次：`一面`~`四面`、`终面`、`HR面`、`技术面`、`主管面`、`统一笔试`、`在线笔试`、`在线测评`<br>口令前缀：`会议号`、`房间号`、`口令`、`密码`、`准考证号`、`验证码`、`考试码` |

---

## 五、 手机端快速使用指南（3 分钟上手）

### 第一步：获取 163 邮箱 16 位客户端授权码
1. 使用电脑浏览器登录网易 163 邮箱（`https://email.163.com`）。
2. 点击顶部 **设置 -> POP3/SMTP/IMAP**。
3. 开启 **「IMAP/SMTP服务」**，按提示完成安全验证，复制系统生成的 **16 位字母客户端授权码**（注意：App 中必须填此授权码，不是网页登录密码）。

### 第二步：安装 App 并首次同步
1. 在荣耀或小米手机下载安装 `interview-reminder-v1.2.0.apk`（若用微信传输后缀被改为 `.apk.1`，在手机文件管理中删掉 `.1` 后安装）。
2. 打开 **163面试提醒** App，允许 **日历读写权限** 与 **通知权限**。
3. 切换到右下角 **「设置与更新」**，填入 `163 邮箱地址` 与 `16 位客户端授权码`，点击 **「保存并立即扫描」**。

### 第三步：添加可滑动桌面小组件与系统保活
1. **添加桌面卡片**：在手机桌面双指捏合或长按空白处 -> **小组件 / 桌面卡片** -> 找到 **「163面试提醒 · 面试笔试倒计时」** 拖到主屏幕（长按卡片边框可自由拉大高度，手指可在列表内直接上下滑动）。
2. **小米 HyperOS 防杀后台设置**：
   * 长按桌面 App 图标 -> **应用信息** -> **省电策略** 设为 **「无限制」** -> 开启 **「自启动」**。
3. **荣耀 MagicOS 防杀后台设置**：
   * 进入手机 **设置 -> 应用 -> 应用启动管理** -> 找到 **163面试提醒**，关闭「自动管理」，手动开启 **「允许自启动 / 允许关联启动 / 允许后台活动」**。

---

## 六、 开发者本地构建与一键发版指南

### 1. 本地编译环境要求
* **JDK**：Java 17
* **Android SDK**：`compileSdk = 34`（`minSdk = 26`，支持 Android 8.0 ~ Android 16）
* **Gradle**：8.7（Android Gradle Plugin `8.5.2`，Kotlin `2.0.20`）

命令行打包示例（Windows PowerShell）：
```powershell
$env:JAVA_HOME = "D:\jdk-17"
$env:ANDROID_HOME = "D:\AndroidSDK"
gradle -p .\android-app :app:assembleDebug --no-daemon
```
产物路径：`android-app\app\build\outputs\apk\debug\app-debug.apk`

### 2. 一键编译并发布 Gitee 在线更新版
每次升级功能后，先修改 `android-app/app/build.gradle.kts` 中的 `versionCode`（递增整数）与 `versionName`（例如 `"1.3.0"`），然后运行根目录脚本即可自动完成编译、创建 Gitee Release 并上传 `.apk` 附件：

```powershell
.\publish-gitee-release.ps1 `
  -VersionTag "v1.3.0" `
  -Changelog "1. 新增自定义关键词配置；2. 优化时间提取准确率" `
  -GiteeAccessToken "你的Gitee私人令牌"
```
发布完成后，手机端打开 App -> **设置与更新** -> 点击 **「保存并检查更新」->「应用内下载并安装」** 即可完成无线升级。

### 3. 可选云端模块说明
* `cloudflare-worker/`：若拥有托管在 Cloudflare DNS 的自有域名，可配合 Cloudflare Email Routing + 163 自动转发实现云端解析、`/calendar.ics` 跨平台日历订阅流（兼容 iOS 系统日历）与 `ntfy` 推送。
* `imap-fallback/`：独立 Python 3.12 脚本，可部署于本地计划任务或 GitHub Actions（见 `.github/workflows/sync-163-mail.yml`），定时扫描 163 邮箱并同步至云端 Worker。

---

## 七、 隐私与安全声明

* **凭据不出端**：在 Android App 直连模式下，你的 163 邮箱账号、16 位客户端授权码与解析出的原邮件内容**仅保存在你手机本地应用私有存储目录**，App 仅与网易官方服务器 `imap.163.com:993` 及 Gitee 官方版本接口 `gitee.com` 通信。
* **只读安全模式**：IMAP 扫描全程以 `READ_ONLY` 模式打开文件夹，绝不修改原邮件的已读/未读标记，也不执行任何删除或发信操作。
