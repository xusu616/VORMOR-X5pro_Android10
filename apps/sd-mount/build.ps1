param(
    [Parameter(Mandatory)]
    [string] $OutputDirectory,
    [string] $SdkRoot = (Join-Path $env:LOCALAPPDATA 'Android/Sdk'),
    [string] $BuildToolsVersion = '36.0.0',
    [string] $DebugKeystore = (Join-Path $env:USERPROFILE '.android/debug.keystore')
)

$ErrorActionPreference = 'Stop'
$tools = Join-Path $SdkRoot "build-tools/$BuildToolsVersion"
$androidJar = Join-Path $SdkRoot 'platforms/android-29/android.jar'
$kotlinc = (Get-Command kotlinc -ErrorAction Stop).Source
$kotlin = Split-Path (Split-Path $kotlinc -Parent) -Parent
$stdlib = Join-Path $kotlin 'lib/kotlin-stdlib.jar'
$java = (Get-Command java -ErrorAction Stop).Source

foreach ($script in (Get-ChildItem -LiteralPath "$PSScriptRoot/assets" -File -Filter '*.sh')) {
    if ([IO.File]::ReadAllText($script.FullName).Contains("`r")) {
        throw "$($script.Name) must use LF line endings."
    }
}
if (Test-Path -LiteralPath $OutputDirectory) { throw 'Use a new output directory.' }
$output = (New-Item -Path $OutputDirectory -ItemType Directory).FullName
$dex = (New-Item -Path (Join-Path $output 'dex') -ItemType Directory).FullName
$classes = Join-Path $output 'classes.jar'
$resources = Join-Path $output 'resources.zip'
$unsigned = Join-Path $output 'unsigned.apk'
$aligned = Join-Path $output 'aligned.apk'
$apk = Join-Path $output 'M19X6-Mount-SD-1.2.apk'

& $java -cp "$kotlin/lib/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect `
    -jvm-target 1.8 -classpath "$androidJar;$stdlib" -d $classes "$PSScriptRoot/src/MountActivity.kt"
if ($LASTEXITCODE) { throw 'Kotlin compilation failed.' }

& $java -cp "$tools/lib/d8.jar" com.android.tools.r8.R8 --release --min-api 29 `
    --lib $androidJar --lib "$kotlin/lib/annotations-13.0.jar" --pg-conf "$PSScriptRoot/r8.pro" --output $dex $classes $stdlib
if ($LASTEXITCODE) { throw 'R8 failed.' }

& "$tools/aapt2.exe" compile --dir "$PSScriptRoot/res" -o $resources
if ($LASTEXITCODE) { throw 'Android resource compilation failed.' }

& "$tools/aapt2.exe" link -I $androidJar --manifest "$PSScriptRoot/AndroidManifest.xml" `
    -A "$PSScriptRoot/assets" -o $unsigned $resources
if ($LASTEXITCODE) { throw 'APK resource linking failed.' }

$archive = [IO.Compression.ZipFile]::Open($unsigned, [IO.Compression.ZipArchiveMode]::Update)
try {
    foreach ($file in (Get-ChildItem -LiteralPath $dex -Filter 'classes*.dex' -File)) {
        [void] [IO.Compression.ZipFileExtensions]::CreateEntryFromFile($archive, $file.FullName, $file.Name)
    }
} finally {
    $archive.Dispose()
}

& "$tools/zipalign.exe" -f -p 4 $unsigned $aligned
if ($LASTEXITCODE) { throw 'APK alignment failed.' }

& "$tools/apksigner.bat" sign --ks $DebugKeystore --ks-key-alias androiddebugkey `
    --ks-pass pass:android --key-pass pass:android --out $apk $aligned
if ($LASTEXITCODE) { throw 'APK signing failed.' }

& "$tools/apksigner.bat" verify --min-sdk-version 29 $apk
if ($LASTEXITCODE) { throw 'APK verification failed.' }

Get-Item -LiteralPath $apk | Select-Object FullName, Length
