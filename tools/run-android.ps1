param([switch]$Headless)

$ErrorActionPreference = 'Stop'
$projectRoot = Split-Path -Parent $PSScriptRoot
$sdkPath = if ($env:ANDROID_HOME) { $env:ANDROID_HOME } else { Join-Path $env:LOCALAPPDATA 'Android\Sdk' }
$adbPath = Join-Path $sdkPath 'platform-tools\adb.exe'
$emulatorPath = Join-Path $sdkPath 'emulator\emulator.exe'
$apkPath = Join-Path $projectRoot 'app\build\outputs\apk\debug\app-debug.apk'
$serial = 'emulator-5556'
if (!(Test-Path -LiteralPath $adbPath) -or !(Test-Path -LiteralPath $emulatorPath)) {
    throw 'Install Android SDK platform-tools and emulator, and set ANDROID_HOME.'
}

if (!(Test-Path -LiteralPath $apkPath)) {
    Push-Location $projectRoot
    try {
        & .\gradlew.bat --no-daemon :app:assembleDebug
        if ($LASTEXITCODE -ne 0) { throw 'Android build failed.' }
    } finally { Pop-Location }
}

try { $deviceState = & $adbPath -s $serial get-state 2>$null } catch { $deviceState = '' }
if ($deviceState -eq 'device') {
    $avdName = (& $adbPath -s $serial emu avd name) | Select-Object -First 1
    if ($avdName -ne 'SingAlong') { throw 'Emulator port 5556 is in use by another virtual device.' }
} else {
    $env:ANDROID_AVD_HOME = Join-Path $projectRoot 'work\emulator'
    $avdPath = Join-Path $env:ANDROID_AVD_HOME 'SingAlong.avd'
    New-Item -ItemType Directory -Force -Path $avdPath | Out-Null
    $configPath = Join-Path $avdPath 'config.ini'
    if (!(Test-Path -LiteralPath $configPath)) {
        $image = Get-ChildItem -LiteralPath (Join-Path $sdkPath 'system-images') -Recurse -Filter 'source.properties' |
            Where-Object { $_.Directory.Name -eq 'x86_64' } | Sort-Object FullName -Descending | Select-Object -First 1
        if (!$image) { throw 'Install an Android x86_64 system image with SDK Manager first.' }
        $properties = Get-Content -Raw -LiteralPath $image.FullName
        $api = [regex]::Match($properties, 'AndroidVersion.ApiLevel=(\d+)').Groups[1].Value
        $tag = [regex]::Match($properties, 'SystemImage.TagId=([^\r\n]+)').Groups[1].Value
        Set-Content -LiteralPath (Join-Path $env:ANDROID_AVD_HOME 'SingAlong.ini') -Encoding utf8 -Value @(
            'avd.ini.encoding=UTF-8', "path=$avdPath", "target=android-$api"
        )
        Set-Content -LiteralPath $configPath -Encoding utf8 -Value @(
            'AvdId=SingAlong', 'avd.ini.displayname=SingAlong test phone', 'abi.type=x86_64',
            'hw.cpu.arch=x86_64', 'hw.cpu.ncore=2', 'hw.ramSize=2048',
            'hw.lcd.width=720', 'hw.lcd.height=1600', 'hw.lcd.density=280', 'hw.keyboard=yes',
            'hw.gpu.enabled=yes', 'hw.gpu.mode=swiftshader_indirect',
            'hw.audioInput=no', 'hw.audioOutput=yes', 'hw.camera.back=none', 'hw.camera.front=none',
            'hw.battery=yes', 'hw.mainKeys=no', 'hw.sdCard=no', 'disk.dataPartition.size=4G',
            "image.sysdir.1=$($image.Directory.FullName)\", "tag.id=$tag", 'vm.heapSize=256'
        )
    }
    $configText = Get-Content -Raw -LiteralPath $configPath
    $configText = $configText -replace '(?m)^hw\.lcd\.width\s*=.*$', 'hw.lcd.width=720'
    $configText = $configText -replace '(?m)^hw\.lcd\.height\s*=.*$', 'hw.lcd.height=1600'
    $configText = $configText -replace '(?m)^hw\.lcd\.density\s*=.*$', 'hw.lcd.density=280'
    if (!$Headless) { $configText = $configText -replace '(?m)^hw\.audioOutput\s*=.*$', 'hw.audioOutput=yes' }
    Set-Content -LiteralPath $configPath -Value $configText -Encoding utf8
    $emulatorArgs = @('-avd', 'SingAlong', '-port', '5556', '-no-snapshot', '-no-boot-anim', '-no-metrics')
    if ($Headless) { $emulatorArgs += @('-no-window', '-no-audio') }
    Start-Process -FilePath $emulatorPath -ArgumentList $emulatorArgs -WindowStyle Hidden
}

Write-Output 'Waiting for the SingAlong emulator...'
$deadline = (Get-Date).AddMinutes(3)
do {
    try { $booted = & $adbPath -s $serial shell getprop sys.boot_completed 2>$null } catch { $booted = '' }
    if ($booted -eq '1') { break }
    Start-Sleep -Seconds 2
} while ((Get-Date) -lt $deadline)
if ($booted -ne '1') { throw 'Emulator boot timed out. Check the emulator window and retry.' }

& $adbPath -s $serial install -r $apkPath
if ($LASTEXITCODE -ne 0) { throw 'APK installation failed.' }
& $adbPath -s $serial shell am start -n com.singalong.app/.MainActivity
if ($LASTEXITCODE -ne 0) { throw 'App launch failed.' }
Write-Output 'SingAlong is running. Tap Meet your stage to try the demo.'
