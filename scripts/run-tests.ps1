# 一键运行 Android 单元测试 + 排程器测试 + 后端测试。
# 说明：Windows 中文路径下 Gradle 8.13 的测试 worker 读取 classpath argfile 有编码 bug；
# 这里把仓库映射为纯 ASCII 的临时 junction 再运行，不修改项目文件，也不修改 Gradle 配置。
param(
    [switch]$Rerun
)
$ErrorActionPreference = 'Stop'
$repo = (Resolve-Path (Join-Path $PSScriptRoot '..')).Path
$link = Join-Path $env:TEMP 'aidaily-project-link'
if (-not (Test-Path $link)) {
    New-Item -ItemType Junction -Path $link -Target $repo | Out-Null
}
# JDK 使用当前环境（JAVA_HOME 或 PATH）；Android SDK 由 local.properties 或 ANDROID_HOME 提供。
$argsList = @(':app:testDebugUnitTest', ':core:scheduling:test', ':server:test', '--console=plain')
if ($Rerun) { $argsList += '--rerun-tasks' }
Push-Location $link
try {
    & .\gradlew.bat @argsList
    if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
} finally {
    Pop-Location
}
Write-Host 'All test tasks finished. XML results: app/build/test-results, core/scheduling/build/test-results, server/build/test-results'
