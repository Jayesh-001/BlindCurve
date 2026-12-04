[CmdletBinding()]
param(
    [string]$BackendJdkPath,
    [string]$AndroidJdkPath,
    [string]$AndroidSdkPath,
    [string]$PythonPath,
    [string]$DeviceSerial,
    [string]$MavenRepository,
    [switch]$MavenOffline,
    [switch]$RequireDevice,
    [switch]$EnvironmentAndPythonOnly,
    [Alias('Phase4B')][switch]$Phase4A,
    [switch]$Phase4C,
    [switch]$Phase5A,
    [switch]$Phase5B,
    [switch]$ApplicationSimplification,
    [switch]$Phase4ATargeted
)

if (@($Phase4A, $Phase4C, $Phase5A, $Phase5B, $ApplicationSimplification, $Phase4ATargeted, $EnvironmentAndPythonOnly | Where-Object { $_.IsPresent }).Count -gt 1) {
    throw 'Choose one regression mode.'
}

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
    'Python simulation' = { & "$scripts/test-python.ps1" -PythonPath $PythonPath -SimulationOnly:$ApplicationSimplification }
    'Android instrumentation' = {
        & "$scripts/test-android-device.ps1" -JdkPath $AndroidJdkPath -SdkPath $AndroidSdkPath `
            -DeviceSerial $DeviceSerial -RequireDevice:$RequireDevice
    }
}

if ($EnvironmentAndPythonOnly) {
    $checks = [ordered]@{
        'Environment' = $checks['Environment']
        'Python simulation' = $checks['Python simulation']
    }
}
if ($Phase4A -or $Phase4C -or $Phase5A -or $Phase5B -or $ApplicationSimplification) {
    $checks['Signed synthetic MQTT bench'] = {
        & "$scripts/test-mqtt.ps1" -JdkPath $BackendJdkPath -PythonPath $PythonPath `
            -MavenRepository $MavenRepository -Offline:$MavenOffline
    }
}
if ($Phase4C -or $Phase5A -or $Phase5B) {
    $checks['Synthetic resilience benchmark'] = {
        & "$scripts/test-resilience.ps1" -PythonPath $PythonPath
    }
}
if ($Phase4ATargeted) {
    $checks = [ordered]@{
        'Backend integration and REST' = {
            & "$scripts/test-backend.ps1" -Mode Integration -JdkPath $BackendJdkPath `
                -MavenRepository $MavenRepository -Offline:$MavenOffline
        }
        'Signed synthetic MQTT bench' = {
            & "$scripts/test-mqtt.ps1" -BenchOnly -JdkPath $BackendJdkPath -PythonPath $PythonPath `
                -MavenRepository $MavenRepository -Offline:$MavenOffline
        }
    }
}

$logDirectory = Join-Path $PSScriptRoot 'test-logs'
New-Item -ItemType Directory -Path $logDirectory -Force -ErrorAction Stop | Out-Null
$logPath = Join-Path $logDirectory ('regression-{0:yyyyMMdd-HHmmss-fff}.log' -f (Get-Date))
Start-Transcript -LiteralPath $logPath -ErrorAction Stop | Out-Null
$results = [ordered]@{}
try {
    Write-Host "Regression log: $logPath"
    foreach ($check in $checks.GetEnumerator()) {
        Write-Host "`n=== $($check.Key) ==="
        # Render each stage's output before ending the transcript.
        & $check.Value | Out-Host
        $results[$check.Key] = switch ($LASTEXITCODE) {
            0 { 'PASS' }
            2 { 'SKIPPED' }
            default { 'FAIL' }
        }
    }

    Write-Host "`n=== Test summary ==="
    foreach ($result in $results.GetEnumerator()) { Write-Host "$($result.Value) $($result.Key)" }
} finally {
    Stop-Transcript | Out-Null
}
if ($results.Values -contains 'FAIL') { exit 1 }
exit 0
