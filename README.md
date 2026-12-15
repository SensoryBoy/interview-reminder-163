# 163 邮箱面试 / 笔试 / 测评自动提醒工具（荣耀 + 小米手机版）

本工程采用 **方案 B（163 自动转发 + Cloudflare Email Worker 边缘解析 + 荣耀/小米原生 App 与桌面小组件 + IMAP 垃圾箱补漏）**。

## 目录结构

- `cloudflare-worker/`：边缘邮件解析与接口网关（Cloudflare Email Routing + KV + LLM 抽取 + `ntfy` 推送 + `/calendar.ics` 订阅）
- `android-app/`：荣耀 MagicOS / 小米 HyperOS 原生 Android 客户端与 Jetpack Glance 桌面小组件
- `imap-fallback/`：163 垃圾箱 / 订阅邮件箱补漏脚本（解决 163 免费版不转发垃圾箱邮件的问题）

---

## 第一步：部署边缘网关（Cloudflare Worker）

1. 在 Cloudflare 控制台为你的域名开启 **Email Routing**，新建一个接收路由规则指向 Email Worker（例如 `job@yourdomain.com`）。
2. 进入 `cloudflare-worker/` 目录安装依赖并创建 KV：
   ```bash
   npm install
   npx wrangler kv namespace create EVENTS_KV
   ```
3. 将返回的 `id` 填入 `cloudflare-worker/wrangler.toml` 的 `[[kv_namespaces]]` 中，并修改 `NTFY_TOPIC_URL` 为你的私有主题（如 `https://ntfy.sh/my_secret_job_topic_9527`）。
4. 写入密钥并部署：
   ```bash
   npx wrangler secret put LLM_API_KEY
   npx wrangler secret put API_TOKEN
   npx wrangler deploy
   ```
5. 部署后记录你的 Worker 域名（例如 `https://interview-reminder-worker.xxx.workers.dev`）。

---

## 第二步：配置 163 邮箱自动转发

1. 登录网页版 163 邮箱 -> **设置** -> **常规设置** -> **自动回复/转发**。
2. 开启自动转发，目标地址填入第一步的 `job@yourdomain.com`。
3. 在 **反垃圾 / 白名单** 中添加常见校招发件域（如 `nowcoder.com`、`mokahr.com`、`italent.cn`、`beisen.com`），确保求职邮件落入收件箱触发自动转发。

---

## 第三步：部署到荣耀 / 小米手机

### 方式 1：安装 Android App + 桌面小组件（推荐）

1. 用 Android Studio 打开 `android-app/` 目录，等待 Gradle 同步完成。
2. 通过 USB 连接荣耀或小米手机（开启开发者模式与 USB 调试），点击 **Run** 安装到手机，或执行打包命令生成 APK 安装。
3. 打开手机端 **163面试提醒** App：
   - 授予 **通知权限** 与 **日历读写权限**。
   - 切到 **配置与保活** 标签页，填入 Worker 地址与 `API_TOKEN`，点击 **保存并测试同步**。
4. 添加桌面小组件：
   - **荣耀 / 小米桌面**：双指捏合或长按桌面空白处 -> 添加小组件/桌面卡片 -> 选择 **面试笔试倒计时**。
5. 防杀后台设置（确保 WorkManager 同步与闹钟稳定）：
   - **小米 HyperOS**：长按 App 图标 -> 应用信息 -> 省电策略选 **无限制**，开启 **自启动**。
   - **荣耀 MagicOS**：设置 -> 应用 -> 应用启动管理 -> 关闭本 App **自动管理**，开启 **允许自启动 / 允许后台活动**。
6. 秒级推送配合：在荣耀/小米应用商店或 GitHub 安装开源 **ntfy** App，订阅相同的 `NTFY_TOPIC_URL` 主题。

### 方式 2：免安装 App（纯系统日历订阅）

若暂不想编译 APK，可直接在手机系统日历或支持 ICS 的日历 App 中订阅：
`https://你的Worker域名/calendar.ics?token=你的API_TOKEN`

---

## 第四步：可选启用 163 垃圾箱补漏脚本

当担心 163 将冷门企业邮件判进垃圾箱或订阅箱时，可在本地电脑定时运行补漏脚本（需要 163 客户端授权码）：

```powershell
cd imap-fallback
pip install -r requirements.txt
$env:MAIL_163_USER="your_name@163.com"
$env:MAIL_163_AUTH_CODE="你的16位授权码"
$env:WORKER_BASE_URL="https://interview-reminder-worker.xxx.workers.dev"
$env:WORKER_API_TOKEN="你的API_TOKEN"
python sync_163_fallback.py
```
