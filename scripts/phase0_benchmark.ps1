param(
    [ValidateSet("debug", "release")]
    [string]$Variant = "debug",
    [ValidateSet(
        "preview_log_off",
        "preview_log_on",
        "rec_1080p30_log_off",
        "rec_1080p30_log_on",
        "rec_4k30_log_off",
        "rec_4k30_log_on",
        "manual"
    )]
    [string]$Scenario = "preview_log_on",
    [int]$DurationSeconds = 120,
    [string]$Serial = "",
    [string]$AdbPath = "",
    [switch]$InstallOnly,
    [switch]$SkipInstall
)

$ErrorActionPreference = "Stop"
$ProjectRoot = Split-Path -Parent $PSScriptRoot
$PackageName = "com.example.logcam"
$ActivityName = "com.example.logcam/.MainActivity"

function Resolve-Adb {
    if ($AdbPath -and (Test-Path $AdbPath)) { return $AdbPath }
    $cmd = Get-Command adb -ErrorAction SilentlyContinue
    if ($cmd) { return $cmd.Source }
    $sdkAdb = "C:\Users\smort\AppData\Local\Android\Sdk\platform-tools\adb.exe"
    if (Test-Path $sdkAdb) { return $sdkAdb }
    throw "adb.exe not found. Pass -AdbPath <path-to-adb.exe>."
}

$Adb = Resolve-Adb
$AdbArgs = @()
if ($Serial) { $AdbArgs += @("-s", $Serial) }

function Invoke-Adb {
    param([string[]]$CmdArgs)
    $all = $AdbArgs + $CmdArgs
    & $Adb @all
}

Write-Host "Checking connected Android devices..."
$devicesRaw = & $Adb devices -l
$devicesRaw | ForEach-Object { Write-Host "  $_" }
$connected = $devicesRaw | Where-Object { $_ -match "\sdevice(\s|$)" }
if (-not $connected) {
    throw "No authorized Android device detected. Connect CMF Phone 2 Pro via USB/wireless debugging and unlock the screen."
}

$ApkPath = if ($Variant -eq "release") {
    Join-Path $ProjectRoot "app\build\outputs\apk\release\logcam.apk"
} else {
    Join-Path $ProjectRoot "app\build\outputs\apk\debug\logcam-debug.apk"
}

if (-not $SkipInstall) {
    if (-not (Test-Path $ApkPath)) {
        throw "APK not found at '$ApkPath'. Build it first with .\gradlew.bat assemble$(if ($Variant -eq 'release') { 'Release --offline -x lintVitalAnalyzeRelease -x lintVitalReportRelease -x lintVitalRelease' } else { 'Debug --offline' })."
    }
    Write-Host "Installing $Variant APK: $ApkPath"
    Invoke-Adb @("install", "-r", $ApkPath)
    if ($LASTEXITCODE -ne 0) { throw "adb install failed with exit code $LASTEXITCODE" }
}

if ($InstallOnly) {
    Write-Host "APK installed. Launch LogCam or rerun without -InstallOnly to run timed benchmark."
    exit 0
}

$ScenarioInstructions = switch ($Scenario) {
    "preview_log_off"     { "Set FMT=4K30 (or 1080p30 baseline), tap LOG OFF, DO NOT record." }
    "preview_log_on"      { "Set FMT=4K30 (or 1080p30 baseline), tap LOG ON (s=0.55), DO NOT record." }
    "rec_1080p30_log_off" { "Set FMT=1080p30, tap LOG OFF, then press REC when ready." }
    "rec_1080p30_log_on"  { "Set FMT=1080p30, tap LOG ON, then press REC when ready." }
    "rec_4k30_log_off"    { "Set FMT=4K30, tap LOG OFF, then press REC when ready." }
    "rec_4k30_log_on"     { "Set FMT=4K30, tap LOG ON, then press REC when ready." }
    default               { "Configure your desired LogCam state on phone." }
}

Write-Host ""
Write-Host "Launching LogCam ($Variant)..."
Invoke-Adb @("shell", "am", "start", "-W", "-n", $ActivityName) | Out-Null

Write-Host ""
Write-Host "=== PHASE 0 BENCHMARK SETUP ===" -ForegroundColor Cyan
Write-Host "Variant : $Variant"
Write-Host "Scenario: $Scenario ($DurationSeconds s)"
Write-Host "Action  : $ScenarioInstructions"
Write-Host "Note    : In Debug builds, verify the top-right 'DBG PERF' panel is visible."
Read-Host "Press Enter ONCE LogCam is configured (and recording has started if this is a recording run)"

Invoke-Adb @("logcat", "-c")
Invoke-Adb @("shell", "dumpsys", "gfxinfo", $PackageName, "reset") | Out-Null

Write-Host "Collecting baseline metrics for $DurationSeconds seconds..." -ForegroundColor Yellow
Start-Sleep -Seconds $DurationSeconds

$OutDir = Join-Path $ProjectRoot "perf_logs"
New-Item -ItemType Directory -Force -Path $OutDir | Out-Null
$Stamp = Get-Date -Format "yyyyMMdd_HHmmss"
$ReportFile = Join-Path $OutDir "phase0_${Variant}_${Scenario}_${Stamp}.txt"

$gfxOut = Invoke-Adb @("shell", "dumpsys", "gfxinfo", $PackageName, "framestats")
$thermOut = Invoke-Adb @("shell", "dumpsys", "thermalservice")
$logLines = Invoke-Adb @("logcat", "-d", "-v", "threadtime") | Where-Object {
    $_ -match "LogCamPerf|LogCamUiPerf|VideoRecording|Camera2Engine|MediaCodec|MediaMuxer"
}

$summaryLines = @()
$summaryLines += "=== PHASE 0 REPORT: $Variant / $Scenario (${DurationSeconds}s) ==="
$summaryLines += "Timestamp: $(Get-Date -Format o)"
$summaryLines += ""
$summaryLines += "--- GFXINFO SUMMARY ---"
$summaryLines += ($gfxOut | Where-Object {
    $_ -match "Total frames rendered|Janky frames|50th percentile|90th percentile|95th percentile|99th percentile|Number Missed Vsync|Number High input latency|Number Slow UI thread|Number Slow bitmap uploads|Number Slow issue draw commands"
})
$summaryLines += ""
$summaryLines += "--- THERMALSERVICE HEAD ---"
$summaryLines += ($thermOut | Select-Object -First 25)
$summaryLines += ""
$summaryLines += "--- LOGCAM PERF LOGS ---"
$summaryLines += $logLines

$summaryLines | Set-Content -Path $ReportFile -Encoding UTF8

Write-Host ""
Write-Host "=== BENCHMARK COMPLETE ===" -ForegroundColor Green
Write-Host "Saved full report to: $ReportFile"
Write-Host ""
$summaryLines | Where-Object {
    $_ -match "Total frames|Janky frames|percentile|LogCamPerf|LogCamUiPerf|Current Thermal Status"
} | ForEach-Object { Write-Host $_ }

if ($Scenario -like "rec_*") {
    Write-Host ""
    Write-Host "Stop recording on the phone now if it is still running, and check Movies/LogCam for playback & A/V sync." -ForegroundColor Cyan
}
