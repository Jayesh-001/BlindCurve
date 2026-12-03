[CmdletBinding()]
param(
    [string]$BackendJdkPath,
    [string]$AndroidJdkPath,
    [string]$AndroidSdkPath,
    [string]$PythonPath,
    [string]$DeviceSerial,
    [switch]$RequireDevice
)

. "$PSScriptRoot/test-tools.ps1"

$checks = [ordered]@{
    'Backend JDK' = { Resolve-TestJdk -Major 21 -JdkPath $BackendJdkPath -Option '-BackendJdkPath' }
    'Android JDK' = { Resolve-TestJdk -Major 25 -JdkPath $AndroidJdkPath -Option '-AndroidJdkPath' }
    'Android SDK' = {
        $sdk = Resolve-TestAndroidSdk -SdkPath $AndroidSdkPath
        Assert-TestAndroidSdk -SdkPath $sdk
        $sdk
    }
    'Python dependencies' = { Assert-TestPython -Python (Resolve-TestPython -PythonPath $PythonPath) }
    'Docker Linux engine' = { Assert-TestDocker }
    'Android device' = {
        $sdk = Resolve-TestAndroidSdk -SdkPath $AndroidSdkPath
        $device = Find-TestAndroidDevice -Sdk $sdk -Serial $DeviceSerial
        if (-not $device) {
            if ($RequireDevice) { throw 'Start an emulator or connect an authorized Android device.' }
            return 'SKIP'
        }
    }
}

$failures = 0
foreach ($check in $checks.GetEnumerator()) {
    try {
        $detail = & $check.Value
        if ($detail -eq 'SKIP') {
            Write-Host "SKIPPED $($check.Key) - no authorized target."
        } elseif ($detail) {
            Write-Host "PASS $($check.Key) - $detail"
        } else {
            Write-Host "PASS $($check.Key)"
        }
    } catch {
        Write-Host "FAIL $($check.Key) - $($_.Exception.Message)"
        $failures++
    }
}
if ($failures) { exit 1 }
exit 0
