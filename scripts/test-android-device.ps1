[CmdletBinding()]
param([string]$JdkPath, [string]$SdkPath, [string]$DeviceSerial, [switch]$RequireDevice)

. "$PSScriptRoot/test-tools.ps1"

try {
    $sdk = Resolve-TestAndroidSdk -SdkPath $SdkPath
    $device = Find-TestAndroidDevice -Sdk $sdk -Serial $DeviceSerial
    if (-not $device) {
        $message = 'Start an emulator or connect an Android device, then approve USB debugging.'
        if ($RequireDevice) { throw $message }
        Write-Host "SKIPPED Android instrumentation - $message"
        exit 2
    }

    $jdk = Resolve-TestJdk -Major 25 -JdkPath $JdkPath -Option '-JdkPath'
    Assert-TestAndroidSdk -SdkPath $sdk
    Invoke-TestGradle -Jdk $jdk -Sdk $sdk -GradleTasks @(':app:assembleDebug', ':app:assembleDebugAndroidTest')

    $adb = $device.Adb
    $serial = $device.Serial
    foreach ($apk in @('debug/app-debug.apk', 'androidTest/debug/app-debug-androidTest.apk')) {
        $path = Join-Path $TestRoot "android/app/build/outputs/apk/$apk"
        & $adb -s $serial install -r -t $path
        if ($LASTEXITCODE -ne 0) { throw "ADB could not install $apk. Check device authorization and any signature conflict." }
    }
    $output = & $adb -s $serial shell am instrument -w com.blindcurve.app.test/androidx.test.runner.AndroidJUnitRunner 2>&1
    $adbExit = $LASTEXITCODE
    $output | ForEach-Object { Write-Host $_ }
    $summary = $output -join "`n"
    if ($adbExit -ne 0 -or $summary -notmatch '(?m)^OK \([1-9]\d* tests?\)\s*$' -or
        $summary -match 'FAILURES!!!|INSTRUMENTATION_FAILED|INSTRUMENTATION_ABORTED') {
        throw 'AndroidJUnitRunner did not report a passing, nonempty instrumentation run.'
    }
    Write-Host 'PASS Android instrumentation'
    exit 0
} catch {
    Write-Host "FAIL Android instrumentation - $($_.Exception.Message)"
    exit 1
}
