# Run from a dedicated PowerShell session after Sync-GradleCache.ps1.
[CmdletBinding()]
param(
    [Parameter(Mandatory)]
    [ValidateSet('Domain', 'Presets', 'Data', 'App', 'All')]
    [string]$Scope
)

$ErrorActionPreference = 'Stop'
[string[]]$tasks = switch ($Scope) {
    Domain { ':domain:test' }
    Presets { ':data:testDebugUnitTest'; ':app:testDebugUnitTest' }
    Data { ':data:testDebugUnitTest'; ':data:assembleDebugAndroidTest' }
    App { ':app:testDebugUnitTest'; ':app:assembleDebugAndroidTest' }
    All { 'verifyM0'; '--continue'; '--rerun-tasks' }
}
$gradleHome = $env:GRADLE_USER_HOME
$androidHome = $env:ANDROID_USER_HOME
Push-Location -LiteralPath (Split-Path -Parent $PSScriptRoot)
try {
    $env:GRADLE_USER_HOME = 'D:\workspace\gradle-account-book'
    $env:ANDROID_USER_HOME = 'D:\workspace\gradle-account-book\android-user'
    # Do not reuse stale dependency metadata after synchronizing the IDE cache.
    & .\gradlew.bat --offline --no-daemon @tasks
    $result = $LASTEXITCODE
} finally {
    Pop-Location
    $env:GRADLE_USER_HOME = $gradleHome
    $env:ANDROID_USER_HOME = $androidHome
}
exit $result
