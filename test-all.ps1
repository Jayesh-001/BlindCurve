[CmdletBinding()]
param(
    [string]$BackendJdkPath,
    [string]$AndroidJdkPath,
    [string]$AndroidSdkPath,
    [string]$PythonPath,
    [string]$DeviceSerial,
    [string]$MavenRepository,
    [switch]$MavenOffline,
    [switch]$RequireDevice
)

$scripts = Join-Path $PSScriptRoot 'scripts'
$environmentArguments = @{}
foreach ($name in 'BackendJdkPath','AndroidJdkPath','AndroidSdkPath','PythonPath','DeviceSerial','RequireDevice') {
    if ($PSBoundParameters.ContainsKey($name)) { $environmentArguments[$name] = $PSBoundParameters[$name] }
}
$checks = [ordered]@{
    'Environment' = { & "$scripts/check-environment.ps1" @environmentArguments }
    'Backend unit' = { & "$scripts/test-backend.ps1" -Mode Unit -JdkPath $BackendJdkPath -MavenRepository $MavenRepository -Offline:$MavenOffline }
    'Backend integration and REST' = { & "$scripts/test-backend.ps1" -Mode Verify -JdkPath $BackendJdkPath -MavenRepository $MavenRepository -Offline:$MavenOffline }
    'Android build, unit and lint' = { & "$scripts/test-android.ps1" -JdkPath $AndroidJdkPath -SdkPath $AndroidSdkPath }
    'Python simulation' = { & "$scripts/test-python.ps1" -PythonPath $PythonPath }
    'Android instrumentation' = {
        & "$scripts/test-android-device.ps1" -JdkPath $AndroidJdkPath -SdkPath $AndroidSdkPath `
            -DeviceSerial $DeviceSerial -RequireDevice:$RequireDevice
    }
}

$results = [ordered]@{}
foreach ($check in $checks.GetEnumerator()) {
    Write-Host "`n=== $($check.Key) ==="
    & $check.Value
    $results[$check.Key] = switch ($LASTEXITCODE) {
        0 { 'PASS' }
        2 { 'SKIPPED' }
        default { 'FAIL' }
    }
}

Write-Host "`n=== Test summary ==="
foreach ($result in $results.GetEnumerator()) { Write-Host "$($result.Value) $($result.Key)" }
if ($results.Values -contains 'FAIL') { exit 1 }
exit 0
