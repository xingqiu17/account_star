# Run after Gradle tasks finish in both environments.
[CmdletBinding()]
param(
    [string]$SourceHome = 'D:\Android\Gradle',
    [string]$WorkHome = 'D:\workspace\gradle-account-book'
)

$ErrorActionPreference = 'Stop'
$source = [IO.Path]::GetFullPath($SourceHome).TrimEnd('\')
$target = [IO.Path]::GetFullPath($WorkHome).TrimEnd('\')
if ($source -eq $target -or $source.StartsWith("$target\", [StringComparison]::OrdinalIgnoreCase) -or
    $target.StartsWith("$source\", [StringComparison]::OrdinalIgnoreCase)) {
    throw 'Use two independent Gradle user homes.'
}

$properties = Get-Content -LiteralPath (Join-Path $PSScriptRoot '..\gradle\wrapper\gradle-wrapper.properties')
$url = $properties | Where-Object { $_ -like 'distributionUrl=*' }
if ($url -notmatch '/(gradle-[0-9.]+-bin)\.zip$') {
    throw 'Check the Gradle wrapper distribution URL.'
}
$distribution = $Matches[1]
$wrapper = "wrapper\dists\$distribution"
$modules = 'caches\modules-2'
if (!(Test-Path -Path "$source\$wrapper\*\$distribution.zip.ok") -or
    !(Test-Path -LiteralPath "$source\$modules\files-2.1")) {
    throw 'Run Gradle Sync and verifyM0 in Android Studio before copying.'
}

foreach ($folder in @($wrapper, $modules)) {
    # Only copy reusable Gradle files. Never mirror or delete destination files.
    & robocopy (Join-Path $source $folder) (Join-Path $target $folder) /E /XJ /R:1 /W:1 /NFL /NDL /NP /NJH /XF *.lock *.lck *.part gc.properties
    if ($LASTEXITCODE -ge 8) {
        throw "Cache copy failed with robocopy exit code $LASTEXITCODE for $folder"
    }
}
Write-Output "Gradle offline cache is ready for verification in $target"
exit 0
