param(
    [Parameter(Mandatory = $true)]
    [string]$VersionTag,          # 例如: v1.3.0
    [Parameter(Mandatory = $true)]
    [string]$Changelog,           # 例如: "1. 新增功能; 2. 修复问题"
    [Parameter(Mandatory = $true)]
    [string]$GiteeAccessToken,    # Gitee 私人令牌 (在 https://gitee.com/profile/personal_access_tokens 生成)
    [string]$Owner = "pbshine",
    [string]$Repo = "interview-reminder-163"
)

$ErrorActionPreference = "Stop"
$RootDir = Split-Path -Parent $MyInvocation.MyCommand.Path
$AndroidDir = Join-Path $RootDir "android-app"
$ApkSource = Join-Path $AndroidDir "app\build\outputs\apk\debug\app-debug.apk"
$ApkTarget = Join-Path $RootDir "163面试提醒.apk"
$GradleBat = "C:\Users\Shine\.gradle\wrapper\dists\gradle-8.7-bin\bhs2wmbdwecv87pi65oeuq5iu\gradle-8.7\bin\gradle.bat"

# 1. 使用本地 JDK 17 与 Gradle 8.7 编译最新 APK
Write-Host "[1/3] 正在编译 Android 安装包..."
$env:JAVA_HOME = "D:\jdk-17"
$env:ANDROID_HOME = "D:\AndroidSDK"
& $GradleBat -p $AndroidDir :app:assembleDebug --no-daemon
if ($LASTEXITCODE -ne 0) {
    throw "APK 编译失败"
}
Copy-Item $ApkSource $ApkTarget -Force

# 2. 调用 Gitee API 创建新的 Release 发行版
Write-Host "[2/3] 正在向 Gitee ($Owner/$Repo) 创建发行版 $VersionTag ..."
$ReleasePayload = @{
    access_token     = $GiteeAccessToken
    tag_name         = $VersionTag
    target_commitish = "master"
    name             = "$VersionTag 在线更新版"
    body             = $Changelog
} | ConvertTo-Json -Compress

$ReleaseResp = Invoke-RestMethod `
    -Method Post `
    -Uri "https://gitee.com/api/v5/repos/$Owner/$Repo/releases" `
    -ContentType "application/json; charset=utf-8" `
    -Body ([System.Text.Encoding]::UTF8.GetBytes($ReleasePayload))

$ReleaseId = $ReleaseResp.id
Write-Host "已创建 Release ID: $ReleaseId"

# 3. 上传 APK 附件到该 Release（复制到纯英文临时路径上传，避免 curl 在中文路径下报错）
Write-Host "[3/3] 正在上传安装包附件到 Gitee Release..."
$AsciiTempApk = Join-Path $env:TEMP "interview-reminder-$VersionTag.apk"
Copy-Item $ApkTarget $AsciiTempApk -Force
& curl.exe -sS -X POST `
    "https://gitee.com/api/v5/repos/$Owner/$Repo/releases/$ReleaseId/attach_files" `
    -F "access_token=$GiteeAccessToken" `
    -F "file=@$AsciiTempApk"
Remove-Item $AsciiTempApk -Force -ErrorAction SilentlyContinue

Write-Host "`n发布完成！现在打开手机 App -> 设置与更新 -> 点击「保存并检查更新」即可在线升级到 $VersionTag"
