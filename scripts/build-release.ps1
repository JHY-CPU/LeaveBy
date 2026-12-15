# 构建比赛演示 APK 并复制到 dist\aidaily-v1.0.0.apk。
$ErrorActionPreference = 'Stop'
$repo = (Resolve-Path (Join-Path $PSScriptRoot '..')).Path
# JDK 使用当前环境（JAVA_HOME 或 PATH）；Android SDK 由 local.properties 或 ANDROID_HOME 提供。
Push-Location $repo
try {
    & .\gradlew.bat :app:assembleRelease --console=plain
    if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
    $out = Join-Path $repo 'dist'
    New-Item -ItemType Directory -Force -Path $out | Out-Null
    $apk = Join-Path $repo 'app\build\outputs\apk\release\app-release.apk'
    Copy-Item $apk (Join-Path $out 'aidaily-v1.0.0.apk') -Force
    Get-FileHash (Join-Path $out 'aidaily-v1.0.0.apk') -Algorithm SHA256
} finally {
    Pop-Location
}
