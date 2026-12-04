[CmdletBinding()]
param(
    [string]$AndroidJdkPath,
    [string]$BackendJdkPath,
    [string]$SdkPath
)

. "$PSScriptRoot/test-tools.ps1"

$androidJdk = Resolve-TestJdk -Major 25 -JdkPath $AndroidJdkPath -Option '-AndroidJdkPath'
$sdk = Resolve-TestAndroidSdk -SdkPath $SdkPath
Invoke-TestGradle -Jdk $androidJdk -Sdk $sdk -GradleTasks @(
    ':app:assembleDebug', ':app:lintDebug', ':app:testDebugUnitTest',
    '--tests', '*StudyAreaTest',
    '--tests', '*NavigationPreviewTest',
    '--tests', '*HomeMapStateTest',
    '--tests', '*HazardWireTest',
    '--tests', '*HazardValidityTest',
    '--tests', '*ReportPolicyTest',
    '--tests', '*AccountSessionTest'
)
Write-Host 'PASS demo Android build, lint and focused JVM tests'

Assert-TestDocker
$backendJdk = Resolve-TestJdk -Major 21 -JdkPath $BackendJdkPath -Option '-BackendJdkPath'
$cases = @(
    'validatesReportInputAndProtectsIdempotencyAndOwnership',
    'moderationAndPublicationKeepSyntheticAndPrivateDataOut',
    'publishesAndWithdrawsWithDisposableApprovalFixture',
    'routePreviewRequiresAuthenticationAndSanitizesUnavailableAndInvalidRequests'
) -join '+'
Invoke-TestMaven -Jdk $backendJdk -MavenArguments @(
    'test-compile', 'failsafe:integration-test', 'failsafe:verify',
    "-Dit.test=PostgisBackendIT#$cases"
)
Write-Host 'PASS demo PostGIS ownership, publication, withdrawal and route authorization tests'
