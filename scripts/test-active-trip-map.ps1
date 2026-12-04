[CmdletBinding()]
param([string]$JdkPath, [string]$SdkPath, [string]$BackendJdkPath, [string]$DeviceSerial)

. "$PSScriptRoot/test-tools.ps1"

$jdk = Resolve-TestJdk -Major 25 -JdkPath $JdkPath -Option '-JdkPath'
$sdk = Resolve-TestAndroidSdk -SdkPath $SdkPath
$tasks = @(
    ':app:assembleDebug', ':app:lintDebug', ':app:testDebugUnitTest',
    '--tests', '*HomeMapStateTest',
    '--tests', '*StudyAreaTest',
    '--tests', '*NavigationPreviewTest',
    '--tests', '*HazardWireTest',
    '--tests', '*HazardValidityTest',
    '--tests', '*InformationalPinsTest',
    '--tests', '*HazardDashboardTest',
    '--tests', '*ReportPolicyTest',
    '--tests', '*AccountSessionTest'
)
if ($DeviceSerial) { $tasks = @(':app:assembleDebugAndroidTest') + $tasks }
Invoke-TestGradle -Jdk $jdk -Sdk $sdk -GradleTasks $tasks
Write-Host 'PASS active-trip map build, lint and focused JVM tests'

if ($DeviceSerial) {
    $device = Find-TestAndroidDevice -Sdk $sdk -Serial $DeviceSerial
    if (-not $device) { throw "Android device '$DeviceSerial' is unavailable." }
    foreach ($apk in @('debug/app-debug.apk', 'androidTest/debug/app-debug-androidTest.apk')) {
        $path = Join-Path $TestRoot "android/app/build/outputs/apk/$apk"
        & $device.Adb -s $device.Serial install -r -t $path
        if ($LASTEXITCODE -ne 0) { throw "Could not install $apk on the selected device." }
    }
    $testClass = 'com.blindcurve.app.ui.AdminMapViewportTest,com.blindcurve.app.remote.ReportPersistenceTest'
    $runner = 'com.blindcurve.app.test/androidx.test.runner.AndroidJUnitRunner'
    $output = & $device.Adb -s $device.Serial shell am instrument -w -e class $testClass $runner 2>&1
    $result = $LASTEXITCODE
    $output | ForEach-Object { Write-Host $_ }
    if ($result -ne 0 -or ($output -join [Environment]::NewLine) -notmatch '(?m)^OK \(5 tests\)\s*$') {
        throw 'Admin viewport and offline report instrumentation did not report five passing tests.'
    }
}

Assert-TestDocker
$backendJdk = Resolve-TestJdk -Major 21 -JdkPath $BackendJdkPath -Option '-BackendJdkPath'
$cases = @(
    'reportsDatabaseHealthWithoutDisclosingDetails',
    'rerunsFlywayWithoutPendingChanges',
    'informationalPinsEnforceRolesPrivacyRevisionAndWithdrawal',
    'publishesOneInformationalPinFromAnApprovedPrivateReport',
    'universityDemoPublishesOnceWithoutApprovingPrivateReport',
    'validatesReportInputAndProtectsIdempotencyAndOwnership',
    'moderationAndPublicationKeepSyntheticAndPrivateDataOut',
    'publishesAndWithdrawsWithDisposableApprovalFixture',
    'routePreviewRequiresAuthenticationAndSanitizesUnavailableAndInvalidRequests'
) -join '+'
Invoke-TestMaven -Jdk $backendJdk -MavenArguments @(
    'test-compile', 'failsafe:integration-test', 'failsafe:verify',
    "-Dit.test=PostgisBackendIT#$cases"
)
Write-Host 'PASS active-trip report, role and informational publication integration cases'
