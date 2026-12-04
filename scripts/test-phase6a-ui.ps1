[CmdletBinding()]
param([string]$DeviceSerial, [string]$JdkPath, [string]$SdkPath)

. "$PSScriptRoot/test-tools.ps1"

$jdk = Resolve-TestJdk -Major 25 -JdkPath $JdkPath -Option '-JdkPath'
$sdk = Resolve-TestAndroidSdk -SdkPath $SdkPath
Invoke-TestGradle -Jdk $jdk -Sdk $sdk -GradleTasks @(
    ':app:testDebugUnitTest', '--tests', '*HomeMapStateTest', '--tests', '*NavigationPreviewTest',
    '--tests', '*CurveCoordinatesTest', '--tests', '*BlindCurveCacheTest', '--tests', '*TripSessionTest',
    '--tests', '*TripDistanceTest', '--tests', '*MqttEncounterBenchTest', '--tests', '*AccountSessionTest',
    ':app:assembleDebug', ':app:lintDebug'
)

if ($DeviceSerial) {
    $device = Find-TestAndroidDevice -Sdk $sdk -Serial $DeviceSerial
    if (-not $device) { throw "Start the emulator or authorize device $DeviceSerial." }
    $apk = Join-Path $TestRoot 'android/app/build/outputs/apk/debug/app-debug.apk'
    & $device.Adb -s $device.Serial install -r -t $apk
    if ($LASTEXITCODE -ne 0) { throw 'ADB could not install the rebuilt APK.' }
}
