$TestRoot = Split-Path -Parent $PSScriptRoot
$TestOnWindows = $env:OS -eq 'Windows_NT'
$TestExecutableSuffix = if ($TestOnWindows) { '.exe' } else { '' }
$ErrorActionPreference = 'Stop'
$PSNativeCommandUseErrorActionPreference = $false

function Resolve-TestJdk {
    param([int]$Major, [string]$JdkPath, [string]$Option)

    if ($JdkPath) {
        $candidates = @($JdkPath)
    } else {
        $candidates = @($env:JAVA_HOME)
        $javac = Get-Command "javac$TestExecutableSuffix" -CommandType Application -ErrorAction SilentlyContinue | Select-Object -First 1
        if ($javac) { $candidates += Split-Path -Parent (Split-Path -Parent $javac.Source) }
        if ($TestOnWindows) {
            if ($Major -eq 25 -and $env:ProgramFiles) {
                $candidates += Join-Path $env:ProgramFiles 'Android/Android Studio/jbr'
            }
            if ($env:USERPROFILE) {
                $candidates += Get-ChildItem -LiteralPath (Join-Path $env:USERPROFILE '.jdks') -Directory -ErrorAction SilentlyContinue |
                    Sort-Object Name -Descending | Select-Object -ExpandProperty FullName
            }
        }
    }

    foreach ($candidate in ($candidates | Where-Object { $_ } | Select-Object -Unique)) {
        $javac = Join-Path $candidate "bin/javac$TestExecutableSuffix"
        if (Test-Path -LiteralPath $javac -PathType Leaf -ErrorAction SilentlyContinue) {
            $version = & $javac -version 2>&1 | Out-String
            if ($LASTEXITCODE -eq 0 -and $version -match "\bjavac $Major(\.|\s|$)") {
                return (Resolve-Path -LiteralPath $candidate).Path
            }
        }
    }
    throw "JDK $Major is required. Install it and set JAVA_HOME or pass $Option to its installation directory."
}

function Resolve-TestAndroidSdk {
    param([string]$SdkPath)

    $localProperties = Join-Path $TestRoot 'android/local.properties'
    $localSdk = $null
    if (Test-Path -LiteralPath $localProperties -PathType Leaf) {
        $setting = Select-String -LiteralPath $localProperties -Pattern '^\s*sdk\.dir\s*=\s*(.+)$' | Select-Object -Last 1
        if ($setting) {
            $localSdk = $setting.Matches[0].Groups[1].Value.Trim().Replace('\:', ':').Replace('\\', '\').Replace('\ ', ' ')
        }
    }

    if ($SdkPath -and $localSdk) {
        $explicit = (Resolve-Path -LiteralPath $SdkPath -ErrorAction SilentlyContinue).Path
        if (-not $explicit) { throw 'The directory passed to -SdkPath was not found.' }
        $configured = (Resolve-Path -LiteralPath $localSdk -ErrorAction SilentlyContinue).Path
        if ($explicit -ne $configured) {
            throw 'The requested SDK differs from sdk.dir in android/local.properties. Update sdk.dir to select that SDK for Gradle.'
        }
    }

    $candidates = @($SdkPath, $localSdk)
    if (-not ($SdkPath -or $localSdk)) {
        $adb = Get-Command "adb$TestExecutableSuffix" -CommandType Application -ErrorAction SilentlyContinue | Select-Object -First 1
        $candidates += $env:ANDROID_HOME, $env:ANDROID_SDK_ROOT
        if ($adb) { $candidates += Split-Path -Parent (Split-Path -Parent $adb.Source) }
    }
    foreach ($candidate in ($candidates | Where-Object { $_ } | Select-Object -Unique)) {
        if (Test-Path -LiteralPath $candidate -PathType Container -ErrorAction SilentlyContinue) {
            return (Resolve-Path -LiteralPath $candidate).Path
        }
    }
    throw 'Android SDK was not found. Set android/local.properties sdk.dir or ANDROID_HOME, or pass -SdkPath to the SDK directory.'
}

function Assert-TestAndroidSdk {
    param([string]$SdkPath)

    $platform = 'platforms/android-37.0/android.jar', 'platforms/android-37/android.jar' |
        Where-Object { Test-Path -LiteralPath (Join-Path $SdkPath $_) -PathType Leaf }
    if (-not $platform) { throw 'Install Android SDK Platform 37 (platforms;android-37.0) in the selected SDK.' }
    if (-not (Test-Path -LiteralPath (Join-Path $SdkPath 'build-tools/36.0.0') -PathType Container)) {
        throw 'Install Android SDK Build-Tools 36.0.0 (build-tools;36.0.0) in the selected SDK.'
    }
}

function Resolve-TestPython {
    param([string]$PythonPath)

    if ($PythonPath) {
        $command = Get-Command $PythonPath -CommandType Application -ErrorAction SilentlyContinue | Select-Object -First 1
        if ($command) { return $command.Source }
        throw 'The executable passed to -PythonPath was not found.'
    }
    $venvExecutable = if ($TestOnWindows) { 'Scripts/python.exe' } else { 'bin/python' }
    $roots = @($env:VIRTUAL_ENV, (Join-Path $TestRoot 'simulation/.venv313'), (Join-Path $TestRoot 'simulation/.venv'))
    foreach ($root in ($roots | Where-Object { $_ })) {
        $candidate = Join-Path $root $venvExecutable
        if (Test-Path -LiteralPath $candidate -PathType Leaf) {
            $version = & $candidate --version 2>&1
            if ($LASTEXITCODE -eq 0) { return $candidate }
        }
    }
    $command = Get-Command python, python3 -CommandType Application -ErrorAction SilentlyContinue | Select-Object -First 1
    if ($command) { return $command.Source }
    throw 'Python was not found. Install Python, activate a virtual environment, or specify -PythonPath.'
}

function Invoke-TestPython {
    param([string]$Python, [string[]]$PythonArguments)

    # Windows PowerShell treats redirected native stderr as a PowerShell error record.
    # Keep diagnostics visible and let the interpreter's exit code determine success.
    $ErrorActionPreference = 'Continue'
    $PSNativeCommandUseErrorActionPreference = $false
    & $Python @PythonArguments 2>&1 | ForEach-Object { $_.ToString() }
}

function Assert-TestPython {
    param([string]$Python)

    Write-Host "Python interpreter: $Python"
    Invoke-TestPython -Python $Python -PythonArguments @((Join-Path $TestRoot 'scripts/probe-python.py')) | Out-Host
    $probeExit = $LASTEXITCODE
    if ($probeExit -eq 2) {
        throw 'Install the simulation dependencies in the selected Python environment with python -m pip install -r simulation/requirements.txt.'
    }
    if ($probeExit -ne 0) {
        throw "Python dependency probe failed with exit code $probeExit. See the interpreter error above."
    }
}

function Assert-TestDocker {
    $docker = Get-Command docker -CommandType Application -ErrorAction SilentlyContinue | Select-Object -First 1
    if (-not $docker) { throw 'Install Docker to run the isolated PostGIS integration tests.' }
    $server = & $docker.Source version --format '{{.Server.Os}} {{.Server.Arch}}' 2>&1
    if ($LASTEXITCODE -ne 0) {
        throw "Start Docker or select a reachable Docker context, then run docker version. $($server -join ' ')"
    }
    if ($server -notlike 'linux *') {
        throw 'Select a Docker engine that runs Linux containers to use the pinned PostGIS image.'
    }
    if ($server -ne 'linux amd64') {
        Write-Warning 'The PostGIS integration image is Linux amd64. Docker needs amd64 emulation on this host.'
    }
}

function Invoke-TestMaven {
    param([string]$Jdk, [string[]]$MavenArguments, [string]$Repository, [switch]$Offline)

    $previousJava = $env:JAVA_HOME
    $options = @('-B')
    if ($Repository) {
        $resolved = (Resolve-Path -LiteralPath $Repository).Path
        $options += "-Dmaven.repo.local=$resolved"
    }
    if ($Offline) { $options += '-o' }
    Push-Location (Join-Path $TestRoot 'backend')
    try {
        $env:JAVA_HOME = $Jdk
        if ($TestOnWindows) { & ./mvnw.cmd @options @MavenArguments }
        else { & bash ./mvnw @options @MavenArguments }
        if ($LASTEXITCODE -ne 0) { throw "Maven failed with exit code $LASTEXITCODE. See the build output above." }
    } finally {
        $env:JAVA_HOME = $previousJava
        Pop-Location
    }
}

function Invoke-TestGradle {
    param([string]$Jdk, [string]$Sdk, [string[]]$GradleTasks)

    $previousJava = $env:JAVA_HOME
    $previousAndroidHome = $env:ANDROID_HOME
    $previousAndroidRoot = $env:ANDROID_SDK_ROOT
    Push-Location (Join-Path $TestRoot 'android')
    try {
        $env:JAVA_HOME = $Jdk
        $env:ANDROID_HOME = $Sdk
        $env:ANDROID_SDK_ROOT = $Sdk
        if ($TestOnWindows) { & ./gradlew.bat --console=plain @GradleTasks }
        else { & bash ./gradlew --console=plain @GradleTasks }
        if ($LASTEXITCODE -ne 0) { throw "Gradle failed with exit code $LASTEXITCODE. See the build output above." }
    } finally {
        $env:JAVA_HOME = $previousJava
        $env:ANDROID_HOME = $previousAndroidHome
        $env:ANDROID_SDK_ROOT = $previousAndroidRoot
        Pop-Location
    }
}

function Find-TestAndroidDevice {
    param([string]$Sdk, [string]$Serial)

    $adb = Join-Path $Sdk "platform-tools/adb$TestExecutableSuffix"
    if (-not (Test-Path -LiteralPath $adb -PathType Leaf)) { throw 'Install Android SDK Platform-Tools to use ADB.' }
    $devices = & $adb devices 2>&1
    if ($LASTEXITCODE -ne 0) { throw 'ADB could not list devices. Check adb devices in the terminal and restart ADB if needed.' }

    $online = @($devices | ForEach-Object {
        if ($_ -match '^(?<serial>\S+)\s+device\s*$') { $Matches.serial }
    })
    if ($Serial) {
        if ($online -notcontains $Serial) { throw 'The requested Android device is unavailable. Check adb devices and approve debugging.' }
    } elseif ($online.Count -gt 1) {
        throw 'Multiple Android devices are available. Pass -DeviceSerial with one serial from adb devices.'
    } elseif ($online.Count -eq 1) {
        $Serial = $online[0]
    }
    if ($Serial) { return @{ Adb = $adb; Serial = $Serial } }
}
