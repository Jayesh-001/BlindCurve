[CmdletBinding()]
param(
    [ValidateSet('Unit', 'Verify')]
    [string]$Mode = 'Verify',
    [string]$JdkPath,
    [string]$MavenRepository,
    [switch]$Offline
)

. "$PSScriptRoot/test-tools.ps1"

try {
    $jdk = Resolve-TestJdk -Major 21 -JdkPath $JdkPath -Option '-JdkPath'
    if ($Mode -eq 'Verify') { Assert-TestDocker }
    $goal = if ($Mode -eq 'Verify') { 'verify' } else { 'test' }
    Invoke-TestMaven -Jdk $jdk -MavenArguments @($goal) -Repository $MavenRepository -Offline:$Offline
    Write-Host "PASS backend $Mode"
    exit 0
} catch {
    Write-Host "FAIL backend $Mode - $($_.Exception.Message)"
    exit 1
}
