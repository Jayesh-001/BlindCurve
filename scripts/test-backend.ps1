[CmdletBinding()]
param(
    [ValidateSet('Unit', 'Verify', 'Integration')]
    [string]$Mode = 'Verify',
    [string]$JdkPath,
    [string]$MavenRepository,
    [switch]$Offline
)

. "$PSScriptRoot/test-tools.ps1"

try {
    $jdk = Resolve-TestJdk -Major 21 -JdkPath $JdkPath -Option '-JdkPath'
    if ($Mode -ne 'Unit') { Assert-TestDocker }
    $goals = switch ($Mode) {
        'Integration' { 'test-compile'; 'failsafe:integration-test'; 'failsafe:verify'; '-Dit.test=PostgisBackendIT' }
        'Verify' { 'verify' }
        'Unit' { 'test' }
    }
    $started = [DateTime]::UtcNow
    Invoke-TestMaven -Jdk $jdk -MavenArguments $goals -Repository $MavenRepository -Offline:$Offline
    if ($Mode -eq 'Integration') {
        $path = Join-Path $TestRoot 'backend/target/failsafe-reports/TEST-com.blindcurve.backend.PostgisBackendIT.xml'
        $report = Get-Item -LiteralPath $path -ErrorAction SilentlyContinue
        if (-not $report -or $report.LastWriteTimeUtc -lt $started) {
            throw 'The current run produced no PostGIS/REST XML report.'
        }
        $suite = ([xml](Get-Content -LiteralPath $report.FullName -Raw)).testsuite
        if ([int]$suite.tests -lt 18 -or $suite.failures -ne '0' -or $suite.errors -ne '0' -or $suite.skipped -ne '0') {
            throw 'PostGIS/REST XML does not record the complete passing suite.'
        }
    }
    Write-Host "PASS backend $Mode"
    exit 0
} catch {
    Write-Host "FAIL backend $Mode - $($_.Exception.Message)"
    exit 1
}
