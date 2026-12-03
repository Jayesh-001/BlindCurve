[CmdletBinding()]
param([string]$BackendJdkPath, [string]$AndroidJdkPath, [string]$AndroidSdkPath)

. "$PSScriptRoot/test-tools.ps1"

try {
    $backend = Resolve-TestJdk -Major 21 -JdkPath $BackendJdkPath -Option '-BackendJdkPath'
    $android = Resolve-TestJdk -Major 25 -JdkPath $AndroidJdkPath -Option '-AndroidJdkPath'
    $sdk = Resolve-TestAndroidSdk -SdkPath $AndroidSdkPath
    Invoke-TestMaven -Jdk $backend -MavenArguments @('test', '-Dtest=RegistrationValidationTest,ApiExceptionHandlerTest')
    Invoke-TestGradle -Jdk $android -Sdk $sdk -GradleTasks @(
        ':app:assembleDebug', ':app:testDebugUnitTest', '--tests', 'com.blindcurve.app.remote.RegistrationValidationTest'
    )
    Write-Host 'PASS targeted registration checks'
    exit 0
} catch {
    Write-Host "FAIL targeted registration checks - $($_.Exception.Message)"
    exit 1
}
