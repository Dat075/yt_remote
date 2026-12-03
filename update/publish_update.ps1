$ErrorActionPreference = "Stop"
[Console]::OutputEncoding = [System.Text.Encoding]::UTF8

$RootDir = Split-Path -Parent $PSScriptRoot
Set-Location $RootDir

if (-not $env:JAVA_HOME -and (Test-Path "C:\Program Files\Eclipse Adoptium\jdk-17.0.20.8-hotspot")) {
    $env:JAVA_HOME = "C:\Program Files\Eclipse Adoptium\jdk-17.0.20.8-hotspot"
    $env:PATH = "$env:JAVA_HOME\bin;$env:PATH"
}
if (-not $env:ANDROID_HOME -and (Test-Path "C:\Android")) {
    $env:ANDROID_HOME = "C:\Android"
}

$GradleFile = Join-Path $RootDir "app\build.gradle.kts"
$GradleContent = Get-Content $GradleFile -Raw -Encoding UTF8

$codeMatch = [regex]::Match($GradleContent, '\bversionCode\s*=\s*(\d+)')
$nameMatch = [regex]::Match($GradleContent, '\bversionName\s*=\s*"([^"]+)"')

$currentCode = if ($codeMatch.Success) { [int]$codeMatch.Groups[1].Value } else { 1 }
$currentName = if ($nameMatch.Success) { $nameMatch.Groups[1].Value } else { "1.0" }

$defaultNextCode = $currentCode + 1
$defaultNextName = "1.$currentCode"

Write-Host "============================================" -ForegroundColor Cyan
Write-Host "  Build & Chuan bi ban cap nhat GitHub Raw" -ForegroundColor Cyan
Write-Host "============================================" -ForegroundColor Cyan
Write-Host "Phien ban hien tai: v$currentName (versionCode = $currentCode)"
Write-Host ""

$inputCode = Read-Host "Nhap versionCode moi (Enter = $defaultNextCode)"
$newCode = if ([string]::IsNullOrWhiteSpace($inputCode)) { $defaultNextCode } else { [int]$inputCode }

$inputName = Read-Host "Nhap versionName moi (Enter = $defaultNextName)"
$newName = if ([string]::IsNullOrWhiteSpace($inputName)) { $defaultNextName } else { $inputName.Trim() }

$inputChangelog = Read-Host "Nhap ghi chu cap nhat / changelog (Enter = bo qua)"
$changelog = if ($null -eq $inputChangelog) { "" } else { $inputChangelog.Trim() }

$updatedGradle = [regex]::Replace($GradleContent, '\bversionCode\s*=\s*\d+', "versionCode = $newCode")
$updatedGradle = [regex]::Replace($updatedGradle, '\bversionName\s*=\s*"[^"]+"', "versionName = `"$newName`"")

$utf8NoBom = New-Object System.Text.UTF8Encoding($false)
[System.IO.File]::WriteAllText($GradleFile, $updatedGradle, $utf8NoBom)

Write-Host ""
Write-Host "Dang build APK release (nhe ~3 MB)..." -ForegroundColor Yellow
& "$RootDir\gradlew.bat" assembleRelease -PskipAutoVersionBump=true
if ($LASTEXITCODE -ne 0) {
    throw "Build APK that bai (exit code $LASTEXITCODE)"
}

$BuiltApk = Join-Path $RootDir "app\build\outputs\apk\release\app-release.apk"
if (-not (Test-Path $BuiltApk)) {
    throw "Khong tim thay file APK tai $BuiltApk"
}

$TargetApk = Join-Path $PSScriptRoot "app-release.apk"
Copy-Item -Path $BuiltApk -Destination $TargetApk -Force

$VersionJsonPath = Join-Path $PSScriptRoot "version.json"
$VersionPayload = [ordered]@{
    versionCode = $newCode
    versionName = $newName
    apkUrl      = "https://raw.githubusercontent.com/Dat075/yt_remote/main/update/app-release.apk"
    changelog   = $changelog
} | ConvertTo-Json -Depth 3

[System.IO.File]::WriteAllText($VersionJsonPath, $VersionPayload + "`n", $utf8NoBom)

$ApkSizeMb = [Math]::Round((Get-Item $TargetApk).Length / 1MB, 2)
$ApkSizeText = [string]::Format([System.Globalization.CultureInfo]::InvariantCulture, "{0:F2} MB", (Get-Item $TargetApk).Length / 1MB)

$ReadmePath = Join-Path $RootDir "README.md"
if (Test-Path $ReadmePath) {
    $readmeContent = Get-Content $ReadmePath -Raw -Encoding UTF8
    $startMarker = "<!-- LATEST_RELEASE_START -->"
    $endMarker = "<!-- LATEST_RELEASE_END -->"
    $changelogLine = if (-not [string]::IsNullOrWhiteSpace($changelog)) { "`n- **Thay đổi**: $changelog" } else { "" }
    $newSection = "$startMarker`n## Phiên bản mới nhất`n`n- **Version**: ``v$newName`` (``versionCode = $newCode``)`n- **APK Release**: [update/app-release.apk](update/app-release.apk) (``$ApkSizeText``)$changelogLine`n$endMarker"
    $updatedReadme = [regex]::Replace(
        $readmeContent,
        "(?s)$([regex]::Escape($startMarker)).*?$([regex]::Escape($endMarker))",
        [System.Text.RegularExpressions.MatchEvaluator]{ param($m) $newSection }
    )
    if ($updatedReadme -ne $readmeContent) {
        [System.IO.File]::WriteAllText($ReadmePath, $updatedReadme, $utf8NoBom)
    }
}

Write-Host ""
Write-Host "============================================" -ForegroundColor Green
Write-Host "  HOAN TAT!" -ForegroundColor Green
Write-Host "  APK: $TargetApk ($ApkSizeMb MB)" -ForegroundColor Green
Write-Host "  Metadata: $VersionJsonPath" -ForegroundColor Green
Write-Host "============================================" -ForegroundColor Green
Write-Host $VersionPayload
Write-Host ""

$pushConfirm = Read-Host "Ban co muon git add, commit va push len GitHub ngay khong? (y/N)"
if ($pushConfirm -match '^(y|yes)$') {
    git add "app/build.gradle.kts" "update/version.json" "update/app-release.apk" "README.md"
    if ($LASTEXITCODE -ne 0) { throw "git add that bai" }
    git commit -m "Release v$newName ($newCode)"
    if ($LASTEXITCODE -ne 0) { throw "git commit that bai" }
    git push
    if ($LASTEXITCODE -ne 0) { throw "git push that bai" }
    Write-Host "Da push len GitHub thanh cong!" -ForegroundColor Green
} else {
    Write-Host "Ban co the tu kiem tra roi chay: git add . && git commit -m `"Release v$newName`" && git push"
}
