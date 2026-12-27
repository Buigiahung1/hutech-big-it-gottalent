param([string]$GradleUserHome, [switch]$Offline)
$root = Split-Path $PSScriptRoot -Parent
$originalPath = $env:Path
$gradleArgs = @('--no-daemon', '--max-workers=2',
    '-Pkotlin.compiler.execution.strategy=in-process', '-Pkotlin.incremental=false',
    '--console=plain', ':app:testDebugUnitTest', ':app:assembleDebug', ':app:lintRelease')
if ($GradleUserHome) { $gradleArgs += @('--gradle-user-home', $GradleUserHome) }
if ($Offline) { $gradleArgs += '--offline' }
Push-Location $root -ErrorAction Stop
try {
    # Repair quoting for this child process only; never change the Windows PATH.
    $env:Path = ($env:Path -split ';' | ForEach-Object { $_.Trim('"') }) -join ';'
    & (Join-Path $root 'gradlew.bat') @gradleArgs
    $result = $LASTEXITCODE
} finally {
    $env:Path = $originalPath
    Pop-Location
}
exit $result
