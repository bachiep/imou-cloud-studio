<#
.SYNOPSIS
  Builds the All-in-One Windows Self-Extracting Installer (ImouCloudStudio-Setup-v2.1.0-x64.exe)
  using 7-Zip SFX (LZMA2) bundling:
    - imou-cloud-studio.exe
    - WebView2Loader.dll
    - bin\ffmpeg.exe
    - bin\rclone.exe
    - Install-ImouCloudStudio.bat (creates Desktop & Start Menu shortcuts + launches app)
  Signed by pachipdz (MIT License).
#>
param(
  [string]$DistDir = "C:\Temp\imou_cloud_studio_dist",
  [string]$OutSetupExe = "C:\Temp\ImouCloudStudio-Setup-v4.0.0-x64.exe"
)
$ErrorActionPreference = "Stop"

if (!(Test-Path "$DistDir\imou-cloud-studio.exe")) {
  throw "Missing $DistDir\imou-cloud-studio.exe — run cargo build --release first."
}

$sfxMod = "C:\Program Files\7-Zip\7z.sfx"
if (!(Test-Path $sfxMod)) {
  throw "Missing 7-Zip SFX module at $sfxMod"
}

$stage = "C:\Temp\imou_setup_stage"
Remove-Item $stage -Recurse -Force -ErrorAction SilentlyContinue
New-Item -ItemType Directory -Force "$stage\bin" | Out-Null

Copy-Item "$DistDir\imou-cloud-studio.exe" "$stage\" -Force
if (Test-Path "$DistDir\WebView2Loader.dll") { Copy-Item "$DistDir\WebView2Loader.dll" "$stage\" -Force }
if (Test-Path "$DistDir\bin\ffmpeg.exe") { Copy-Item "$DistDir\bin\ffmpeg.exe" "$stage\bin\" -Force }
if (Test-Path "$DistDir\bin\rclone.exe") { Copy-Item "$DistDir\bin\rclone.exe" "$stage\bin\" -Force }
if (Test-Path "$DistDir\bin\go2rtc.exe") { Copy-Item "$DistDir\bin\go2rtc.exe" "$stage\bin\" -Force }

$installBat = @'
@echo off
setlocal
set "TARGET=%LOCALAPPDATA%\ImouCloudStudio"
echo Installing Imou Cloud Studio v3.0.0 Pro NVR (App + go2rtc + FFmpeg + rclone)...
if not exist "%TARGET%\bin" mkdir "%TARGET%\bin"
taskkill /F /IM imou-cloud-studio.exe >nul 2>&1
taskkill /F /IM go2rtc.exe >nul 2>&1
copy /Y "%~dp0imou-cloud-studio.exe" "%TARGET%\" >nul
if exist "%~dp0WebView2Loader.dll" copy /Y "%~dp0WebView2Loader.dll" "%TARGET%\" >nul
if exist "%~dp0bin\ffmpeg.exe" copy /Y "%~dp0bin\ffmpeg.exe" "%TARGET%\bin\" >nul
if exist "%~dp0bin\rclone.exe" copy /Y "%~dp0bin\rclone.exe" "%TARGET%\bin\" >nul
if exist "%~dp0bin\go2rtc.exe" copy /Y "%~dp0bin\go2rtc.exe" "%TARGET%\bin\" >nul
powershell -NoProfile -ExecutionPolicy Bypass -Command "$d=[Environment]::GetFolderPath('Desktop'); $sm=[Environment]::GetFolderPath('Programs'); $ws=New-Object -ComObject WScript.Shell; foreach($dir in @($d,$sm)){ $sc=$ws.CreateShortcut((Join-Path $dir 'Imou Cloud Studio.lnk')); $sc.TargetPath='%TARGET%\imou-cloud-studio.exe'; $sc.WorkingDirectory='%TARGET%'; $sc.IconLocation='%TARGET%\imou-cloud-studio.exe,0'; $sc.Description='Imou Cloud Studio v3.0.0 Pro NVR (by pachipdz)'; $sc.Save() }"
start "" "%TARGET%\imou-cloud-studio.exe"
echo Installation complete!
'@
[System.IO.File]::WriteAllText("$stage\Install-ImouCloudStudio.bat", $installBat, (New-Object System.Text.ASCIIEncoding))

Remove-Item $OutSetupExe -ErrorAction SilentlyContinue
& 7z.exe a "-sfx$sfxMod" -mx=5 -mmt=on $OutSetupExe "$stage\*" | Out-Null
if ($LASTEXITCODE -ne 0 -or !(Test-Path $OutSetupExe)) {
  throw "7z SFX packaging failed"
}

$info = Get-Item $OutSetupExe
Write-Output "Built All-in-One Windows Installer: $($info.FullName) ($([Math]::Round($info.Length / 1MB, 1)) MB)"
