[CmdletBinding()]
param(
    [ValidateSet('Detect','Prepare','Build','Start','Check')][string]$Action = 'Prepare',
    [string]$LanIp,
    [string]$Directory,
    [string[]]$HandsetIp,
    [ValidateSet("Private", "Public")][string]$FirewallProfile = "Private",
    [switch]$FirewallApproved
)
$ErrorActionPreference = 'Stop'
. "$PSScriptRoot/test-tools.ps1"

function Test-PrivateIpv4([string]$Text) {
    $address = $null
    if (![Net.IPAddress]::TryParse($Text, [ref]$address) -or $address.ToString() -cne $Text -or
        $address.AddressFamily -ne [Net.Sockets.AddressFamily]::InterNetwork) { return $false }
    $bytes = $address.GetAddressBytes()
    return ($bytes[0] -eq 10 -or ($bytes[0] -eq 172 -and $bytes[1] -ge 16 -and $bytes[1] -le 31) -or
        ($bytes[0] -eq 192 -and $bytes[1] -eq 168))
}

$interfaces = [Net.NetworkInformation.NetworkInterface]::GetAllNetworkInterfaces() |
    Where-Object OperationalStatus -eq 'Up'
$addresses = @(foreach ($adapter in $interfaces) {
    foreach ($unicast in $adapter.GetIPProperties().UnicastAddresses) {
        $ip = $unicast.Address.ToString()
        if (Test-PrivateIpv4 $ip) {
            [pscustomobject]@{ Ip = $ip; Address = $unicast; Adapter = $adapter }
        }
    }
})
if (!$LanIp) {
    $candidate = @($addresses | Where-Object Ip -eq '192.168.137.1')
    if (!$candidate.Count) { $candidate = @($addresses | Where-Object { $_.Adapter.Description -match 'Wi-Fi Direct' }) }
    if (!$candidate.Count) { $candidate = @($addresses | Where-Object { $_.Adapter.NetworkInterfaceType -eq 'Wireless80211' }) }
    if ($candidate.Count -ne 1) { throw 'Turn on Mobile hotspot or use ipconfig and specify -LanIp.' }
    $LanIp = $candidate[0].Ip
}
$selected = @($addresses | Where-Object Ip -eq $LanIp)
if ($selected.Count -ne 1) { throw 'Select a private IPv4 address assigned to exactly one active adapter.' }
if ($Action -eq 'Detect') { $LanIp; return }

if (!$Directory) { $Directory = Join-Path $env:LOCALAPPDATA 'BlindCurve/lan' }
$Directory = $ExecutionContext.SessionState.Path.GetUnresolvedProviderPathFromPSPath($Directory)
$ca = Join-Path $Directory 'tls/ca.crt'
$restCa = Join-Path $Directory 'https/ca.crt'
$brokerCert = Join-Path $Directory 'tls/server.crt'
$httpsCert = Join-Path $Directory 'https/server.crt'
$httpsKey = Join-Path $Directory 'https/server.key'
$backendUrl = "https://${LanIp}:8443"
$brokerUrl = "ssl://${LanIp}:8883"
Write-Host "LAN REST $backendUrl"
Write-Host "LAN MQTT $brokerUrl"

$opensslCommand = Get-Command openssl -CommandType Application -ErrorAction SilentlyContinue | Select-Object -First 1
$openssl = if ($opensslCommand) { $opensslCommand.Source } else { 'C:\Program Files\Git\usr\bin\openssl.exe' }

function Confirm-LanCertificates {
    foreach ($pair in @(@{ Ca = $ca; Cert = $brokerCert }, @{ Ca = $restCa; Cert = $httpsCert })) {
        & $openssl verify -CAfile $pair.Ca -purpose sslserver -verify_ip $LanIp $pair.Cert
        if ($LASTEXITCODE -ne 0) { throw 'TLS material is missing, expired or for another address. Run Prepare.' }
    }
}

if ($Action -in 'Prepare','Build') {
    & "$PSScriptRoot/Initialize-MqttBench.ps1" -Directory $Directory -LanIp $LanIp -RenewLan
    Confirm-LanCertificates
}
if ($Action -eq 'Prepare') {
    Write-Host "Public MQTT CA: $ca"
    Write-Host "Public REST CA: $restCa"
    return
}
if ($Action -eq 'Check') {
    Confirm-LanCertificates
    & curl.exe --noproxy '*' --fail --silent --show-error --max-time 5 --cacert $restCa "$backendUrl/api/v1/health"
    if ($LASTEXITCODE -ne 0) { throw 'HTTPS health failed.' }
    '' | & $openssl s_client -connect "${LanIp}:8883" -CAfile $ca -verify_ip $LanIp -verify_return_error -brief
    if ($LASTEXITCODE -ne 0) { throw 'MQTT listener TLS verification failed.' }
    return
}

if ($Action -eq 'Build') {
    $publicAssets = Join-Path $TestRoot 'android/app/build/lan-public-cas'
    New-Item -ItemType Directory -Path $publicAssets -Force | Out-Null
    Copy-Item -LiteralPath $ca -Destination (Join-Path $publicAssets 'lan-mqtt-ca.pem')
    Copy-Item -LiteralPath $restCa -Destination (Join-Path $publicAssets 'lan-rest-ca.pem')
    $settings = @{ BC_BACKEND_URL = $backendUrl; BC_LAN_PUBLIC_ASSETS = $publicAssets }
} else {
    if (!$FirewallApproved) { throw 'Apply the explicitly approved firewall rule before starting LAN listeners.' }
    if ($HandsetIp.Count -notin 1, 2 -or @($HandsetIp | Select-Object -Unique).Count -ne $HandsetIp.Count) {
        throw 'Supply one or two distinct authorized addresses with -HandsetIp.'
    }
    $mask = $selected[0].Address.IPv4Mask.GetAddressBytes()
    $localBytes = $selected[0].Address.Address.GetAddressBytes()
    foreach ($phone in $HandsetIp) {
        if (!(Test-PrivateIpv4 $phone) -or $phone -eq $LanIp) { throw 'Use distinct private handset IPv4 addresses.' }
        $phoneBytes = [Net.IPAddress]::Parse($phone).GetAddressBytes()
        for ($i = 0; $i -lt 4; $i++) {
            if (($phoneBytes[$i] -band $mask[$i]) -ne ($localBytes[$i] -band $mask[$i])) {
                throw "Handset $phone is outside the selected adapter subnet."
            }
        }
    }
    $index = $selected[0].Adapter.GetIPProperties().GetIPv4Properties().Index
    $profiles = @(Get-NetConnectionProfile -InterfaceIndex $index -ErrorAction SilentlyContinue)
    if ($profiles.Count -and $FirewallProfile -notin $profiles.NetworkCategory) {
        throw "The selected adapter is not using the $FirewallProfile profile."
    }
    $rule = Get-NetFirewallRule -PolicyStore ActiveStore -Name 'PhadiMaps-Phase4' -ErrorAction Stop
    $addressFilter = $rule | Get-NetFirewallAddressFilter
    $portFilter = $rule | Get-NetFirewallPortFilter
    $remote = @($addressFilter.RemoteAddress | ForEach-Object { $_ -replace '/32$', '' })
    $local = @($addressFilter.LocalAddress | ForEach-Object { $_ -replace '/32$', '' })
    if ($rule.Enabled -ne 'True' -or $rule.Profile -ne $FirewallProfile -or
        $rule.Direction -ne 'Inbound' -or $rule.Action -ne 'Allow' -or
        $local.Count -ne 1 -or $local[0] -ne $LanIp -or
        (($remote | Sort-Object) -join ',') -ne (($HandsetIp | Sort-Object) -join ',') -or
        $portFilter.Protocol -ne 'TCP' -or (@($portFilter.LocalPort | Sort-Object) -join ',') -ne '8443,8883') {
        throw 'The PhadiMaps-Phase4 rule must match the selected profile, local IP, handset IPs and TCP ports 8443 and 8883.'
    }
    $profile = Get-NetFirewallProfile -PolicyStore ActiveStore -Name $FirewallProfile
    if ($profile.Enabled -ne 'True' -or $profile.DefaultInboundAction -eq 'Allow') {
        throw "Enable the $FirewallProfile firewall with inbound connections blocked by default."
    }
    Assert-TestDocker
    $settings = @{
        BC_MQTT_BENCH_DIR = $Directory; BC_MQTT_LEASE_DIR = (Join-Path $Directory 'leases')
        BC_MQTT_BIND = $LanIp; BC_MQTT_PORT = '8883'
        SERVER_ADDRESS = $LanIp; SERVER_PORT = '8443'; SERVER_SSL_ENABLED = 'true'
        SERVER_SSL_CERTIFICATE = ([uri]([IO.Path]::GetFullPath($httpsCert))).AbsoluteUri
        SERVER_SSL_CERTIFICATEPRIVATEKEY = ([uri]([IO.Path]::GetFullPath($httpsKey))).AbsoluteUri
    }
}
$previous = @{}
$ownsBroker = $false
$compose = @('compose', '--env-file', 'backend/.env', '-f', 'backend/compose.yml', '--profile', 'mqtt')
Push-Location $TestRoot
try {
    foreach ($key in $settings.Keys) {
        $previous[$key] = [Environment]::GetEnvironmentVariable($key, 'Process')
        [Environment]::SetEnvironmentVariable($key, $settings[$key], 'Process')
    }
    if ($Action -eq 'Build') {
        Invoke-TestGradle -Jdk (Resolve-TestJdk -Major 25) -Sdk (Resolve-TestAndroidSdk) -GradleTasks @(":app:testDebugUnitTest", "--tests", "*LanEndpointsTest", ":app:assembleDebug", ":app:lintDebug", "-PBC_BACKEND_URL=$backendUrl")
        $apkDir = Join-Path $TestRoot 'android/app/build/outputs/apk/debug'
        $lanApk = Join-Path $apkDir "phadi-maps-hotspot.apk"
        Copy-Item -LiteralPath (Join-Path $apkDir 'app-debug.apk') -Destination $lanApk
        Get-FileHash -LiteralPath $lanApk -Algorithm SHA256
    } else {
        $runningBroker = & docker @compose ps --status running -q mqtt
        if ($LASTEXITCODE -ne 0) { throw 'Could not check the broker state.' }
        if ($runningBroker) { throw 'Stop the existing broker explicitly before starting a LAN bench.' }
        & "$PSScriptRoot/Initialize-MqttBench.ps1" -Directory $Directory -LanIp $LanIp -RenewLan
        Confirm-LanCertificates
        & docker @compose up -d --wait db
        if ($LASTEXITCODE -ne 0) { throw 'PostGIS startup failed.' }
        $ownsBroker = $true
        & docker @compose up -d --wait --build mqtt
        if ($LASTEXITCODE -ne 0) { throw 'MQTT startup failed.' }
        & ./backend/start-backend.ps1 -Maven
        if ($LASTEXITCODE -ne 0) { throw 'Spring Boot startup failed.' }
    }
} finally {
    if ($ownsBroker) {
        try {
            & docker @compose stop mqtt
            if ($LASTEXITCODE -ne 0) { Write-Warning 'MQTT cleanup failed. Stop the bench broker explicitly.' }
        } catch {
            Write-Warning 'MQTT cleanup failed. Stop the bench broker explicitly.'
        }
    }
    foreach ($key in $previous.Keys) {
        [Environment]::SetEnvironmentVariable($key, $previous[$key], 'Process')
    }
    Pop-Location
}
