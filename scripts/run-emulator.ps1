$ErrorActionPreference = 'Stop'
$root = Split-Path $PSScriptRoot -Parent
$apk = Join-Path $root 'dist\ZXMovies-1.7.apk'
$sdk = $env:ANDROID_HOME
if (!$sdk) { $sdk = Join-Path $env:LOCALAPPDATA 'Android\Sdk' }
$adb = Join-Path $sdk 'platform-tools\adb.exe'
$emulator = Join-Path $sdk 'emulator\emulator.exe'
$avd = 'Medium_Phone_API_37.0'
foreach ($file in @($apk, $adb, $emulator)) {
    if (!(Test-Path -LiteralPath $file)) { throw "Missing file: $file" }
}
function Find-MoviesEmulator {
    foreach ($line in (& $adb devices)) {
        if ($line -match '^(emulator-\d+)\s+device$') {
            $device = $Matches[1]
            if ((& $adb -s $device emu avd name | Select-Object -First 1) -eq $avd) {
                return $device
            }
        }
    }
}
$serial = Find-MoviesEmulator
if (!$serial) {
    Write-Host "Starting $avd. Wait for Android to finish booting..."
    $process = Start-Process -FilePath $emulator -ArgumentList @('-avd', $avd, '-gpu', 'software') -WindowStyle Normal -PassThru
}
$deadline = (Get-Date).AddMinutes(4)
do {
    if (!$serial) { $serial = Find-MoviesEmulator }
    if ($serial -and ((& $adb -s $serial shell getprop sys.boot_completed) -eq '1')) { break }
    if ((Get-Date) -gt $deadline) { throw "Android did not finish booting. Open $avd in Android Studio Device Manager and retry." }
    Start-Sleep -Seconds 2
} while ($true)
Write-Host "Installing ZXMovies on $serial..."
& $adb -s $serial install -r $apk
if ($LASTEXITCODE -ne 0) { throw 'Install failed. Existing application data was preserved.' }
& $adb -s $serial shell am start -W -n cn.zx.movies/.MainActivity
if ($LASTEXITCODE -ne 0) { throw 'Launch failed.' }
