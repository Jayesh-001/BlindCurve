[CmdletBinding()]
param([string]$JdkPath, [string]$PythonPath, [string]$MavenRepository, [switch]$Offline, [switch]$BenchOnly)

. "$PSScriptRoot/test-tools.ps1"

$bench = $null
$container = $null
$savedEnvironment = @{}
Push-Location $TestRoot
try {
    $python = Resolve-TestPython -PythonPath $PythonPath
    if (-not $BenchOnly) {
        Invoke-TestPython -Python $python -PythonArguments @('-m', 'pytest', 'simulation/mqtt_tests')
        if ($LASTEXITCODE -ne 0) { throw 'MQTT protocol tests failed. Install simulation/requirements-mqtt.txt into the test Python environment.' }
    }
    Invoke-TestPython -Python $python -PythonArguments @('-c', 'import cryptography, paho.mqtt.client')
    if ($LASTEXITCODE -ne 0) { throw 'Install simulation/requirements-mqtt.txt into the test Python environment.' }

    Assert-TestDocker
    $jdk = Resolve-TestJdk -Major 21 -JdkPath $JdkPath -Option '-JdkPath'
    $testId = [Guid]::NewGuid().ToString('N')
    $diagnostics = Join-Path $TestRoot "test-logs/mqtt-$testId"
    New-Item -ItemType Directory -Path $diagnostics -Force | Out-Null
    $temp = [System.IO.Path]::GetTempPath()
    $bench = [System.IO.Path]::GetFullPath((Join-Path $temp "blindcurve-mqtt-test-$testId"))
    & "$PSScriptRoot/Initialize-MqttBench.ps1" -Directory $bench
    $image = 'blindcurve-mqtt-bench:2.0.23'
    & docker build -t $image backend/docker/mqtt
    if ($LASTEXITCODE -ne 0) { throw 'Disposable Mosquitto build failed.' }

    $tls = Join-Path $bench 'tls'
    $leases = Join-Path $bench 'leases'
    $name = "blindcurve-mqtt-test-$testId"
    $container = & docker run -d --name $name -p '127.0.0.1::8883' --read-only --cap-drop ALL `
        --security-opt 'no-new-privileges:true' --memory 64m --cpus 1 --pids-limit 32 --ulimit 'nofile=128:128' `
        --mount "type=bind,source=$tls,target=/run/blindcurve/tls,readonly" `
        --mount "type=bind,source=$leases,target=/run/blindcurve/leases,readonly" $image
    if ($LASTEXITCODE -ne 0 -or $container -notmatch '^[a-f0-9]{64}$') { throw 'Disposable Mosquitto start failed.' }
    $healthTimeout = [Diagnostics.Stopwatch]::StartNew()
    do {
        $health = & docker inspect --format '{{.State.Health.Status}}' $container
        if ($LASTEXITCODE -ne 0 -or $health -eq 'unhealthy') { throw 'Disposable Mosquitto failed its TLS health check.' }
        if ($health -eq 'healthy') { break }
        Start-Sleep -Milliseconds 250
    } while ($healthTimeout.Elapsed.TotalSeconds -lt 35)
    if ($health -ne 'healthy') { throw 'Timed out waiting for disposable Mosquitto.' }
    $endpoint = & docker port $container '8883/tcp'
    if ($LASTEXITCODE -ne 0 -or $endpoint -notmatch '^127\.0\.0\.1:(\d+)$') { throw 'Mosquitto port is not assigned to private loopback.' }

    $variables = @{
        BC_TEST_MQTT_PORT = $Matches[1]
        BC_TEST_MQTT_PYTHON = $python
        BC_TEST_MQTT_ROOT = $TestRoot
        BC_TEST_MQTT_CA = Join-Path $tls 'ca.crt'
        BC_TEST_MQTT_LEASES = $leases
        BC_TEST_MQTT_BROKER = $container
        BC_TEST_MQTT_CLIENT_LOG = Join-Path $diagnostics 'clients.log'
    }
    foreach ($key in $variables.Keys) {
        $savedEnvironment[$key] = [Environment]::GetEnvironmentVariable($key)
        [Environment]::SetEnvironmentVariable($key, $variables[$key])
    }
    $reportPath = Join-Path $TestRoot 'backend/target/failsafe-reports/TEST-com.blindcurve.backend.MqttBenchAcceptance.xml'
    $started = [DateTime]::UtcNow
    [string[]]$goals = if ($BenchOnly) { @('test-compile', 'failsafe:integration-test', 'failsafe:verify') } else { @('verify') }
    Invoke-TestMaven -Jdk $jdk -MavenArguments ($goals + '-Dit.test=MqttBenchAcceptance') `
        -Repository $MavenRepository -Offline:$Offline
    $report = Get-Item -LiteralPath $reportPath -ErrorAction SilentlyContinue
    if (-not $report -or $report.LastWriteTimeUtc -lt $started) {
        throw 'The current run produced no MQTT acceptance XML report.'
    }
    $suite = ([xml](Get-Content -LiteralPath $report.FullName -Raw)).testsuite
    if ($suite.tests -ne '1' -or $suite.failures -ne '0' -or $suite.errors -ne '0' -or $suite.skipped -ne '0') {
        throw 'MQTT acceptance XML does not record exactly one completed passing test.'
    }
    Write-Host 'PASS signed synthetic MQTT bench'
    $testExitCode = 0
} catch {
    Write-Host "FAIL MQTT bench - $($_.Exception.Message)"
    $testExitCode = 1
} finally {
    foreach ($key in $savedEnvironment.Keys) {
        [Environment]::SetEnvironmentVariable($key, $savedEnvironment[$key])
    }
    if ($container -match '^[a-f0-9]{64}$') {
        try {
            $ErrorActionPreference = 'Continue'
            & docker logs --timestamps --tail 250 $container 2>&1 | Out-File (Join-Path $diagnostics 'broker.log')
            & docker inspect --format '{{json .State}} {{json .NetworkSettings.Ports}}' $container 2>&1 |
                Out-File (Join-Path $diagnostics 'broker-state.log')
        } finally {
            $ErrorActionPreference = 'Stop'
        }
        Write-Host "MQTT diagnostics: $diagnostics"
        & docker rm -f $container | Out-Null
        if ($LASTEXITCODE -ne 0) {
            Write-Warning "Could not remove disposable Mosquitto container $container."
            $testExitCode = 1
        }
    }
    if ($bench -and (Test-Path -LiteralPath $bench)) {
        $target = Get-Item -LiteralPath $bench -Force
        $resolvedTemp = (Resolve-Path -LiteralPath $temp).Path.TrimEnd('\', '/')
        if ($target.Parent.FullName -eq $resolvedTemp -and $target.Name -eq "blindcurve-mqtt-test-$testId" -and
            -not ($target.Attributes -band [IO.FileAttributes]::ReparsePoint)) {
            Remove-Item -LiteralPath $target.FullName -Recurse -Force
        }
    }
    Pop-Location
}
exit $testExitCode
