$ErrorActionPreference = "Stop"
$ProjectRoot = Split-Path -Parent (Split-Path -Parent $PSScriptRoot)
$AppDir = Join-Path $ProjectRoot "mobile-android"
$BuildDir = Join-Path $AppDir "build"
$DistDir = Join-Path $AppDir "dist"

$SdkRoot = if ($env:ANDROID_HOME) { $env:ANDROID_HOME } else { Join-Path $env:LOCALAPPDATA "Android\Sdk" }
$BuildTools = Get-ChildItem -Path (Join-Path $SdkRoot "build-tools") -Directory | Sort-Object Name -Descending | Select-Object -First 1 -ExpandProperty FullName
$AndroidJar = Get-ChildItem -Path (Join-Path $SdkRoot "platforms") -Directory | Sort-Object Name -Descending | ForEach-Object { Join-Path $_.FullName "android.jar" } | Where-Object { Test-Path $_ } | Select-Object -First 1
$JavaHome = if ($env:JAVA_HOME) { $env:JAVA_HOME } else { (Split-Path -Parent (Split-Path -Parent (Get-Command javac).Source)) }

Remove-Item -Recurse -Force -ErrorAction SilentlyContinue $BuildDir
New-Item -ItemType Directory -Force -Path "$BuildDir\classes", "$BuildDir\dex", "$BuildDir\gen", $DistDir | Out-Null

$unalignedApk = Join-Path $BuildDir "unaligned.apk"
$alignedApk = Join-Path $BuildDir "aligned.apk"
$finalApk = Join-Path $DistDir "ImouCloudStudio-Public.apk"

Write-Host "[1/5] Linking AndroidManifest via aapt2..."
& "$BuildTools\aapt2.exe" link -o $unalignedApk -I $AndroidJar --manifest "$AppDir\AndroidManifest.xml" --java "$BuildDir\gen"
if ($LASTEXITCODE -ne 0) { throw "aapt2 link failed" }

Write-Host "[2/5] Compiling public Java sources (0 embedded secrets)..."
$javaFiles = Get-ChildItem -Path "$AppDir\src" -Recurse -Filter "*.java" | ForEach-Object { $_.FullName }
& "$JavaHome\bin\javac.exe" -source 11 -target 11 -encoding UTF-8 -classpath $AndroidJar -d "$BuildDir\classes" @javaFiles
if ($LASTEXITCODE -ne 0) { throw "javac failed" }

Write-Host "[3/5] Converting bytecode to DEX via d8..."
$classesJar = Join-Path $BuildDir "classes.jar"
& "$JavaHome\bin\jar.exe" -cf $classesJar -C "$BuildDir\classes" .
& "$BuildTools\d8.bat" --min-api 26 --lib $AndroidJar --output "$BuildDir\dex" $classesJar
if ($LASTEXITCODE -ne 0) { throw "d8 failed" }
& "$JavaHome\bin\jar.exe" -uf $unalignedApk -C "$BuildDir\dex" classes.dex

if (Test-Path "$AppDir\lib\arm64-v8a") {
    Write-Host "[3.5/5] Bundling native Imou ARM64 SDK (.so) libraries..."
    $soStage = Join-Path $BuildDir "native_stage"
    New-Item -ItemType Directory -Force -Path "$soStage\lib\arm64-v8a" | Out-Null
    Copy-Item "$AppDir\lib\arm64-v8a\*.so" "$soStage\lib\arm64-v8a\" -Force
    & "$JavaHome\bin\jar.exe" -uf0 $unalignedApk -C $soStage lib
    if ($LASTEXITCODE -ne 0) { throw "jar native lib packaging failed" }
}

Write-Host "[4/5] Aligning APK (4KB page-aligned for native .so)..."
& "$BuildTools\zipalign.exe" -p -f 4 $unalignedApk $alignedApk
if ($LASTEXITCODE -ne 0) { throw "zipalign failed" }

Write-Host "[5/5] Signing APK (pachipdz persistent signing key)..."
$keystore = Join-Path $env:USERPROFILE ".imou_cloud_studio_pachipdz.keystore"
if (-not (Test-Path $keystore)) {
    $prevEap = $ErrorActionPreference
    $ErrorActionPreference = "Continue"
    & "$JavaHome\bin\keytool.exe" -genkeypair -keystore $keystore -alias pachipdz -keyalg RSA -keysize 2048 -validity 10000 -storepass "pachipdz2026" -keypass "pachipdz2026" -dname "CN=pachipdz, OU=Imou Cloud Studio, O=pachipdz, C=VN" 2>&1 | Out-Null
    $ktCode = $LASTEXITCODE
    $ErrorActionPreference = $prevEap
    if ($ktCode -ne 0) { throw "keytool failed ($ktCode)" }
}
& "$BuildTools\apksigner.bat" sign --ks $keystore --ks-key-alias pachipdz --ks-pass pass:pachipdz2026 --key-pass pass:pachipdz2026 --out $finalApk $alignedApk
if ($LASTEXITCODE -ne 0) { throw "apksigner failed" }
Remove-Item -Force -ErrorAction SilentlyContinue "$finalApk.idsig"
Write-Host "Successfully built Public Android APK: $finalApk ($((Get-Item $finalApk).Length) bytes)"
