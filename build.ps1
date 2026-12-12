param(
    [switch]$Install,
    [switch]$Launch,
    [string]$Serial = ""
)

$ErrorActionPreference = "Stop"

$RootDir = $PSScriptRoot
$SdkDir = if ($env:ANDROID_HOME) { $env:ANDROID_HOME } elseif ($env:ANDROID_SDK_ROOT) { $env:ANDROID_SDK_ROOT } else { "$env:LOCALAPPDATA\Android\Sdk" }
$PlatformJar = Join-Path $SdkDir "platforms\android-35\android.jar"

# Pick latest available build-tools >= 35
$BtRoot = Join-Path $SdkDir "build-tools"
$BtVersion = Get-ChildItem $BtRoot -Directory | Sort-Object Name -Descending | Select-Object -First 1 -ExpandProperty Name
$BtDir = Join-Path $BtRoot $BtVersion

$Aapt2 = Join-Path $BtDir "aapt2.exe"
$D8 = Join-Path $BtDir "d8.bat"
$ZipAlign = Join-Path $BtDir "zipalign.exe"
$ApkSigner = Join-Path $BtDir "apksigner.bat"

$SrcDir = Join-Path $RootDir "app\src\main"
$Manifest = Join-Path $SrcDir "AndroidManifest.xml"
$ResDir = Join-Path $SrcDir "res"
$JavaDir = Join-Path $SrcDir "java"

$BuildDir = Join-Path $RootDir "build"
$FlatDir = Join-Path $BuildDir "flat"
$GenDir = Join-Path $BuildDir "gen"
$ClassesDir = Join-Path $BuildDir "classes"
$DexDir = Join-Path $BuildDir "dex"
$OutDir = Join-Path $BuildDir "outputs"

if (Test-Path $BuildDir) { Remove-Item $BuildDir -Recurse -Force }
New-Item -ItemType Directory -Force -Path $FlatDir, $GenDir, $ClassesDir, $DexDir, $OutDir | Out-Null

Write-Host "[1/5] Compiling resources (aapt2, build-tools $BtVersion)..."
& $Aapt2 compile --dir $ResDir -o (Join-Path $FlatDir "res.zip")
if ($LASTEXITCODE -ne 0) { throw "aapt2 compile failed" }

$UnalignedApk = Join-Path $OutDir "app-unaligned.apk"
& $Aapt2 link `
    -I $PlatformJar `
    --manifest $Manifest `
    --java $GenDir `
    -o $UnalignedApk `
    (Join-Path $FlatDir "res.zip")
if ($LASTEXITCODE -ne 0) { throw "aapt2 link failed" }

Write-Host "[2/5] Compiling Java 17 sources..."
$JavaFiles = @(Get-ChildItem -Path $JavaDir -Filter "*.java" -Recurse | Select-Object -ExpandProperty FullName)
$GenJavaFiles = @(Get-ChildItem -Path $GenDir -Filter "*.java" -Recurse | Select-Object -ExpandProperty FullName)
$AllSources = $JavaFiles + $GenJavaFiles
$ArgFile = Join-Path $BuildDir "sources.txt"
$Lines = $AllSources | ForEach-Object { "`"$($_.Replace('\', '/'))`"" }
[System.IO.File]::WriteAllLines($ArgFile, [string[]]$Lines, (New-Object System.Text.UTF8Encoding($false)))

& javac --release 17 -encoding UTF-8 -classpath $PlatformJar -d $ClassesDir "@$ArgFile"
if ($LASTEXITCODE -ne 0) { throw "javac failed" }

Write-Host "[3/5] Dexing bytecode (d8)..."
$ClassFiles = @(Get-ChildItem -Path $ClassesDir -Filter "*.class" -Recurse | Select-Object -ExpandProperty FullName)
& $D8 --min-api 34 --lib $PlatformJar --output $DexDir @ClassFiles
if ($LASTEXITCODE -ne 0) { throw "d8 failed" }

Write-Host "[4/5] Packaging and aligning APK..."
# Add classes.dex to APK via jar/ZipFile
Add-Type -AssemblyName System.IO.Compression
Add-Type -AssemblyName System.IO.Compression.FileSystem
$Zip = [System.IO.Compression.ZipFile]::Open($UnalignedApk, [System.IO.Compression.ZipArchiveMode]::Update)
try {
    Get-ChildItem -Path $DexDir -Filter "classes*.dex" | ForEach-Object {
        $existing = $Zip.GetEntry($_.Name)
        if ($existing) { $existing.Delete() }
        [System.IO.Compression.ZipFileExtensions]::CreateEntryFromFile($Zip, $_.FullName, $_.Name, [System.IO.Compression.CompressionLevel]::Optimal) | Out-Null
    }
} finally {
    $Zip.Dispose()
}

$AlignedApk = Join-Path $OutDir "app-aligned.apk"
& $ZipAlign -f 4 $UnalignedApk $AlignedApk
if ($LASTEXITCODE -ne 0) { throw "zipalign failed" }

Write-Host "[5/5] Signing APK..."
$KeystoreDir = Join-Path $RootDir "keystore"
$Keystore = Join-Path $KeystoreDir "debug.jks"
if (-not (Test-Path $Keystore)) {
    New-Item -ItemType Directory -Force -Path $KeystoreDir | Out-Null
    & keytool -genkeypair -v -keystore $Keystore -storepass android -keypass android -alias androiddebugkey -keyalg RSA -keysize 2048 -validity 10000 -dname "CN=AppInfoManager,O=Local,C=CN" | Out-Null
    if ($LASTEXITCODE -ne 0) { throw "keytool failed" }
}

$SignedApk = Join-Path $OutDir "AppInfoManager-debug.apk"
& $ApkSigner sign --ks $Keystore --ks-pass pass:android --key-pass pass:android --ks-key-alias androiddebugkey --out $SignedApk $AlignedApk
if ($LASTEXITCODE -ne 0) { throw "apksigner failed" }

$SizeKb = [math]::Round((Get-Item $SignedApk).Length / 1KB, 1)
Write-Host "Build succeeded: $SignedApk ($SizeKb KB)" -ForegroundColor Green

if ($Install -or $Launch) {
    $AdbArgs = @()
    if ($Serial -ne "") { $AdbArgs += @("-s", $Serial) }
    Write-Host "Installing APK via adb..."
    & adb @AdbArgs install -r $SignedApk
    if ($LASTEXITCODE -ne 0) { throw "adb install failed" }
    if ($Launch) {
        Write-Host "Launching MainActivity..."
        & adb @AdbArgs shell am start -n com.appinfomanager/.ui.MainActivity
    }
}
