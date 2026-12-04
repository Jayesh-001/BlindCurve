[CmdletBinding()]
param(
    [string]$JdkPath = (Join-Path $env:USERPROFILE '.jdks\temurin-21.0.13.1'),
    [switch]$Maven
)

$ErrorActionPreference = 'Stop'
$java = Join-Path $JdkPath 'bin\java.exe'
if (!(Test-Path -LiteralPath $java -PathType Leaf)) {
    throw 'JDK 21 was not found. Use -JdkPath with the JDK 21 installation directory.'
}
$java = (Resolve-Path -LiteralPath $java).ProviderPath
$envFile = Join-Path $PSScriptRoot '.env'
if (!(Test-Path -LiteralPath $envFile -PathType Leaf)) {
    throw 'The backend .env file is missing.'
}

$settings = @{}
$allowed = 'BC_DB_APP_PASSWORD|BC_DB_MIGRATION_PASSWORD|BC_DB_URL|BC_DB_PORT|BC_HTTP_PORT|BC_JWT_SECRET|BC_ROUTES_API_KEY|BC_ROUTES_PER_ACCOUNT_PER_MINUTE|BC_ROUTES_PER_MINUTE|BC_UNIVERSITY_DEMO_ENABLED'
foreach ($line in Get-Content -LiteralPath $envFile) {
    if ($line -cmatch "^\s*($allowed)\s*=(.*)$") {
        $settings[$Matches[1]] = $Matches[2]
    }
}
foreach ($key in 'BC_DB_APP_PASSWORD', 'BC_DB_MIGRATION_PASSWORD') {
    if ([string]::IsNullOrWhiteSpace($settings[$key])) {
        throw "Set $key in the backend .env file."
    }
}

if ($Maven) {
    $settings['JAVA_HOME'] = Split-Path (Split-Path $java -Parent) -Parent
}
$previous = @{}
Push-Location -LiteralPath $PSScriptRoot
try {
    foreach ($key in $settings.Keys) {
        $previous[$key] = [Environment]::GetEnvironmentVariable($key, 'Process')
        [Environment]::SetEnvironmentVariable($key, $settings[$key], 'Process')
    }
    if ($Maven) {
        & '.\mvnw.cmd' -B spring-boot:run '-Dspring-boot.run.profiles=local'
    } else {
        $jar = '.\target\blindcurve-backend-0.1.0-SNAPSHOT.jar'
        if (!(Test-Path -LiteralPath $jar -PathType Leaf)) {
            throw 'The packaged backend is missing. Build it with .\mvnw.cmd -B package or run this script with -Maven.'
        }
        & $java '-Duser.timezone=UTC' -jar $jar '--spring.profiles.active=local'
    }
    $launchExitCode = $LASTEXITCODE
} finally {
    foreach ($key in $previous.Keys) {
        if ($null -eq $previous[$key]) {
            Remove-Item -LiteralPath "Env:$key" -ErrorAction SilentlyContinue
        } else {
            [Environment]::SetEnvironmentVariable($key, $previous[$key], 'Process')
        }
    }
    Pop-Location
}
exit $launchExitCode
