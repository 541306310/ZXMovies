param([switch]$Offline)
$ErrorActionPreference = 'Stop'
$root = Split-Path $PSScriptRoot -Parent
$oldOptions = $env:JAVA_TOOL_OPTIONS
Push-Location -LiteralPath $root
try {
    New-Item -ItemType Directory -Force -Path '.work','dist' | Out-Null
    $env:JAVA_TOOL_OPTIONS = "$oldOptions `"-Djdk.net.unixdomain.tmpdir=$root\.work`""
    $tasks = @(':app:assembleDebug', ':app:assembleDebugAndroidTest')
    if ($Offline) { $tasks += '--offline' }
    & .\gradlew.bat @tasks
    if ($LASTEXITCODE -ne 0) { throw "Gradle error $LASTEXITCODE" }
    Copy-Item -LiteralPath 'app/build/outputs/apk/debug/app-debug.apk' -Destination 'dist/ZXMovies-1.7.apk'
    Get-FileHash -LiteralPath 'dist/ZXMovies-1.7.apk'
} finally {
    $env:JAVA_TOOL_OPTIONS = $oldOptions
    Pop-Location
}
