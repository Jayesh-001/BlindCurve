[CmdletBinding()]
param([string]$JdkPath, [string]$SdkPath)

. "$PSScriptRoot/test-tools.ps1"

try {
    $jdk = Resolve-TestJdk -Major 25 -JdkPath $JdkPath -Option '-JdkPath'
    $sdk = Resolve-TestAndroidSdk -SdkPath $SdkPath
    Assert-TestAndroidSdk -SdkPath $sdk
    Invoke-TestGradle -Jdk $jdk -Sdk $sdk -GradleTasks @(':app:assembleDebug', ':app:testDebugUnitTest', ':app:lintDebug')
    Write-Host 'PASS Android debug build, unit tests and lint'
    exit 0
} catch {
    Write-Host "FAIL Android debug build, unit tests and lint - $($_.Exception.Message)"
    exit 1
}
