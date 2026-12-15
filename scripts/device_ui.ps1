# ADB UI 驱动小工具：用 uiautomator 的可访问性节点按文字定位并点击，便于在真机/模拟器复跑演示路径。
param(
    [string]$Adb,
    [string]$Package = 'com.aidaily.app.debug'
)

if (-not $Adb) {
    $repo = Split-Path -Parent $PSScriptRoot
    $candidates = @()
    if ($env:ANDROID_HOME) { $candidates += Join-Path $env:ANDROID_HOME 'platform-tools\adb.exe' }
    if ($env:ANDROID_SDK_ROOT) { $candidates += Join-Path $env:ANDROID_SDK_ROOT 'platform-tools\adb.exe' }
    $localProperties = Join-Path $repo 'local.properties'
    if (Test-Path -LiteralPath $localProperties) {
        $sdkLine = Get-Content -LiteralPath $localProperties -Encoding UTF8 |
            Where-Object { $_ -match '^\s*sdk\.dir\s*=' } | Select-Object -First 1
        if ($sdkLine) {
            $sdkDir = ($sdkLine -replace '^\s*sdk\.dir\s*=\s*', '').Trim()
            # local.properties 使用 Java properties 转义，例如 C\:\\Android\\Sdk -> C:\Android\Sdk。
            $sdkDir = $sdkDir.Replace('\\', '\').Replace('\:', ':')
            $candidates += Join-Path $sdkDir 'platform-tools\adb.exe'
        }
    }
    $adbCommand = Get-Command adb.exe, adb -ErrorAction SilentlyContinue | Select-Object -First 1
    if ($adbCommand) { $candidates += $adbCommand.Source }
    $Adb = $candidates | Where-Object { $_ -and (Test-Path -LiteralPath $_) } | Select-Object -First 1
    if (-not $Adb) {
        throw '找不到 adb。请设置 ANDROID_HOME，或通过 -Adb 指定 adb 的完整路径。'
    }
}

function Get-UiXml {
    & $Adb shell uiautomator dump /sdcard/aidaily_ui.xml 2>$null | Out-Null
    $tmp = Join-Path $env:TEMP 'aidaily_ui.xml'
    & $Adb pull /sdcard/aidaily_ui.xml $tmp 2>$null | Out-Null
    return [xml](Get-Content $tmp -Raw -Encoding UTF8)
}

function Parse-Bounds([string]$Bounds) {
    if ($Bounds -match '\[(-?\d+),(-?\d+)\]\[(-?\d+),(-?\d+)\]') {
        $x1 = [int]$Matches[1]; $y1 = [int]$Matches[2]; $x2 = [int]$Matches[3]; $y2 = [int]$Matches[4]
        return @{ X = [int](($x1 + $x2) / 2); Y = [int](($y1 + $y2) / 2); X1 = $x1; Y1 = $y1; X2 = $x2; Y2 = $y2 }
    }
    return $null
}

function Find-UiNodes([string]$Text, [switch]$Contains) {
    $xml = Get-UiXml
    $result = @()
    foreach ($node in $xml.SelectNodes('//node')) {
        $t = $node.GetAttribute('text')
        $d = $node.GetAttribute('content-desc')
        $match = if ($Contains) { ($t -like "*$Text*") -or ($d -like "*$Text*") } else { ($t -eq $Text) -or ($d -eq $Text) }
        if ($match) {
            $b = Parse-Bounds $node.GetAttribute('bounds')
            if ($b -and $b.Y -ge 0 -and $b.Y -le 2400) {
                $result += [pscustomobject]@{ Text = $t; Desc = $d; X = $b.X; Y = $b.Y; Clickable = $node.GetAttribute('clickable'); Bounds = $node.GetAttribute('bounds') }
            }
        }
    }
    return $result
}

function Tap-UiText([string]$Text, [switch]$Contains, [int]$Index = 0, [int]$WaitMs = 900) {
    $nodes = @(Find-UiNodes $Text -Contains:$Contains)
    if ($nodes.Count -eq 0) { throw "UI text not found: $Text" }
    $node = $nodes[$Index]
    & $Adb shell input tap $node.X $node.Y | Out-Null
    if ($WaitMs -gt 0) { Start-Sleep -Milliseconds $WaitMs }
    return $node
}

function Tap-UiXY([int]$X, [int]$Y, [int]$WaitMs = 800) {
    & $Adb shell input tap $X $Y | Out-Null
    if ($WaitMs -gt 0) { Start-Sleep -Milliseconds $WaitMs }
}

function Swipe-Up([int]$Y1 = 1900, [int]$Y2 = 850, [int]$DurationMs = 450) {
    & $Adb shell input swipe 540 $Y1 540 $Y2 $DurationMs | Out-Null
    Start-Sleep -Milliseconds 500
}

function Save-Shot([string]$Path) {
    $dir = Split-Path -Parent $Path
    if ($dir -and -not (Test-Path $dir)) { New-Item -ItemType Directory -Force -Path $dir | Out-Null }
    & $Adb shell screencap -p /sdcard/aidaily_shot.png | Out-Null
    & $Adb pull /sdcard/aidaily_shot.png $Path 2>$null | Out-Null
}
