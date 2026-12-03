[CmdletBinding()]
param([string]$JdkPath, [string]$MavenRepository, [switch]$Offline)

. "$PSScriptRoot/test-tools.ps1"

try {
    $jdk = Resolve-TestJdk -Major 21 -JdkPath $JdkPath -Option '-JdkPath'
    Assert-TestDocker
    Invoke-TestMaven -Jdk $jdk -Repository $MavenRepository -Offline:$Offline -MavenArguments @(
        '-Dit.test=PostgisBackendIT', 'test-compile', 'failsafe:integration-test', 'failsafe:verify'
    )
    Write-Host 'PASS REST/PostGIS regression'
    exit 0
} catch {
    Write-Host "FAIL REST/PostGIS regression - $($_.Exception.Message)"
    exit 1
}
