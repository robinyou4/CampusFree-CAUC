# CampusFree APK build script (no Gradle): aapt2 -> javac -> d8 -> zip -> zipalign -> apksigner
$ErrorActionPreference = "Continue"

$SDK = "D:\Android\Sdk"
$BT  = Join-Path $SDK "build-tools\35.0.0"
$AJ  = Join-Path $SDK "platforms\android-35\android.jar"
$ROOT = Split-Path -Parent $MyInvocation.MyCommand.Path
$APP = Join-Path $ROOT "app"
$OUT = Join-Path $ROOT "build"
$KS  = Join-Path $ROOT "campusfree.keystore"
$APK = Join-Path $ROOT "CampusFree-v1.0.apk"

if (Test-Path $OUT) { Remove-Item -Recurse -Force $OUT }
New-Item -ItemType Directory -Force -Path "$OUT\gen","$OUT\classes","$OUT\dex" | Out-Null

Write-Host "[1/6] aapt2 compile"
& "$BT\aapt2.exe" compile --dir "$APP\res" -o "$OUT\res.zip"
if ($LASTEXITCODE -ne 0) { throw "aapt2 compile failed" }

Write-Host "[2/6] aapt2 link"
& "$BT\aapt2.exe" link -o "$OUT\base.apk" -I $AJ --manifest "$APP\AndroidManifest.xml" -R "$OUT\res.zip" --java "$OUT\gen" --min-sdk-version 26 --target-sdk-version 35 --version-code 1 --version-name "1.0" --auto-add-overlay
if ($LASTEXITCODE -ne 0) { throw "aapt2 link failed" }

Write-Host "[3/6] javac"
$srcs = @()
$srcs += Get-ChildItem -Recurse -Filter *.java "$APP\java" | ForEach-Object { $_.FullName }
$srcs += Get-ChildItem -Recurse -Filter *.java "$OUT\gen" | ForEach-Object { $_.FullName }
& javac -encoding UTF-8 -source 17 -target 17 -Xlint:-options -classpath "$AJ" -d "$OUT\classes" @srcs
if ($LASTEXITCODE -ne 0) { throw "javac failed" }

Write-Host "[4/6] d8"
$classes = Get-ChildItem -Recurse -Filter *.class "$OUT\classes" | ForEach-Object { $_.FullName }
& "$BT\d8.bat" --release --lib "$AJ" --min-api 26 --output "$OUT\dex" @classes
if ($LASTEXITCODE -ne 0) { throw "d8 failed" }

Write-Host "[5/6] package dex"
$py = @"
import zipfile
src = r'$OUT\base.apk'
dst = r'$OUT\unsigned.apk'
with zipfile.ZipFile(src) as zi, zipfile.ZipFile(dst, 'w') as zo:
    for it in zi.infolist():
        zo.writestr(it, zi.read(it.filename))
    zo.write(r'$OUT\dex\classes.dex', 'classes.dex')
"@
$py | python -
if ($LASTEXITCODE -ne 0) { throw "python zip failed" }

& "$BT\zipalign.exe" -f -p 4 "$OUT\unsigned.apk" "$OUT\aligned.apk"
if ($LASTEXITCODE -ne 0) { throw "zipalign failed" }

Write-Host "[6/6] sign"
if (-not (Test-Path $KS)) {
  & keytool -genkeypair -keystore "$KS" -alias campusfree -keyalg RSA -keysize 2048 -validity 10000 -storepass campusfree -keypass campusfree -dname "CN=CampusFree, O=CampusFree, C=CN"
  if ($LASTEXITCODE -ne 0) { throw "keytool failed" }
}
if (Test-Path $APK) { Remove-Item -Force $APK }
& "$BT\apksigner.bat" sign --ks "$KS" --ks-pass "pass:campusfree" --key-pass "pass:campusfree" --out "$APK" "$OUT\aligned.apk"
if ($LASTEXITCODE -ne 0) { throw "apksigner sign failed" }
& "$BT\apksigner.bat" verify --verbose "$APK"
if ($LASTEXITCODE -ne 0) { throw "apksigner verify failed" }

Write-Host "OK -> $APK"
Get-Item $APK | Select-Object FullName, Length
