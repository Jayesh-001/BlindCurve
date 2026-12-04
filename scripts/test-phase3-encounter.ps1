[CmdletBinding()]
param([string]$AndroidJdkPath, [string]$AndroidSdkPath, [string]$BackendJdkPath, [string]$PythonPath)

$ErrorActionPreference = 'Stop'
. "$PSScriptRoot/test-tools.ps1"

$failures = @()
try {
    $jdk = Resolve-TestJdk -Major 25 -JdkPath $AndroidJdkPath -Option '-AndroidJdkPath'
    $sdk = Resolve-TestAndroidSdk -SdkPath $AndroidSdkPath
    Invoke-TestGradle -Jdk $jdk -Sdk $sdk -GradleTasks @(
        ':app:testDebugUnitTest', '--tests', '*SyntheticMqttFixtureTest', '--tests', '*MqttBenchTransportTest',
        '--tests', '*SignedSyntheticRunTest', '--tests', '*AccountSessionTest', '--tests', '*TripSessionTest',
        '--tests', '*MqttEncounterBenchTest', '--tests', '*EncounterParityTest', ':app:assembleDebug', ':app:lintDebug'
    )
} catch {
    $failures += "Android: $($_.Exception.Message)"
}

try {
    $python = Resolve-TestPython -PythonPath $PythonPath
    Push-Location $TestRoot
    try {
        Invoke-TestPython -Python $python -PythonArguments @('-m', 'pytest', 'simulation/tests/test_encounter.py')
        if ($LASTEXITCODE -ne 0) { $failures += 'Python encounter reference tests failed.' }
    } finally { Pop-Location }
} catch {
    $failures += "Python encounter reference: $($_.Exception.Message)"
}

& "$PSScriptRoot/test-mqtt.ps1" -JdkPath $BackendJdkPath -PythonPath $PythonPath
if ($LASTEXITCODE -ne 0) { $failures += 'MQTT protocol or disposable broker integration failed.' }
if ($failures.Count -gt 0) { throw ($failures -join [Environment]::NewLine) }
