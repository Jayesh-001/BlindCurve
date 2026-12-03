param(
    [Parameter()]
    [string]$Directory = (Join-Path $env:LOCALAPPDATA 'BlindCurve/mqtt-bench')
)

$ErrorActionPreference = 'Stop'
Set-StrictMode -Version Latest

$openssl = (Get-Command openssl -CommandType Application -ErrorAction Stop).Source
$repo = [IO.Path]::GetFullPath((Join-Path $PSScriptRoot '..'))
$bench = $ExecutionContext.SessionState.Path.GetUnresolvedProviderPathFromPSPath($Directory)
$bench = [IO.Path]::GetFullPath($bench).TrimEnd([IO.Path]::DirectorySeparatorChar)
$repoPrefix = $repo.TrimEnd([IO.Path]::DirectorySeparatorChar) + [IO.Path]::DirectorySeparatorChar
if ($bench -eq $repo -or $bench.StartsWith($repoPrefix, [StringComparison]::OrdinalIgnoreCase)) {
    throw 'Choose a bench directory outside the Git checkout.'
}
if ($bench -eq [IO.Path]::GetPathRoot($bench).TrimEnd([IO.Path]::DirectorySeparatorChar)) {
    throw 'Choose a dedicated bench directory.'
}
if (Test-Path -LiteralPath $bench) {
    $item = Get-Item -LiteralPath $bench -Force
    if (-not $item.PSIsContainer -or ($item.Attributes -band [IO.FileAttributes]::ReparsePoint)) {
        throw 'Choose a new directory or an empty non-link directory.'
    }
    if (Get-ChildItem -LiteralPath $bench -Force | Select-Object -First 1) {
        throw 'Use an empty directory to generate fresh bench trust material.'
    }
} else {
    [void][IO.Directory]::CreateDirectory($bench)
}

function Protect-BenchDirectory([string]$Path) {
    # Docker Desktop uses the host user's access to bind-mount the TLS and lease folders.
    $user = [Security.Principal.WindowsIdentity]::GetCurrent().User
    $system = [Security.Principal.SecurityIdentifier]::new('S-1-5-18')
    $acl = Get-Acl -LiteralPath $Path
    $acl.SetAccessRuleProtection($true, $false)
    foreach ($rule in @($acl.Access)) { $acl.RemoveAccessRuleSpecific($rule) }
    $inherit = [Security.AccessControl.InheritanceFlags]::ContainerInherit -bor
        [Security.AccessControl.InheritanceFlags]::ObjectInherit
    foreach ($identity in @($user, $system)) {
        $rule = [Security.AccessControl.FileSystemAccessRule]::new(
            $identity, [Security.AccessControl.FileSystemRights]::FullControl,
            $inherit, [Security.AccessControl.PropagationFlags]::None,
            [Security.AccessControl.AccessControlType]::Allow
        )
        $acl.AddAccessRule($rule)
    }
    Set-Acl -LiteralPath $Path -AclObject $acl
}

function Invoke-BenchOpenSsl([string]$Operation, [string[]]$Arguments) {
    $ErrorActionPreference = 'Continue'
    $result = & $openssl @Arguments 2>&1
    if ($LASTEXITCODE -ne 0) { throw "OpenSSL failed during ${Operation}. ${result}" }
}

Protect-BenchDirectory $bench
$tls = Join-Path $bench 'tls'
$authority = Join-Path $bench 'authority'
$leases = Join-Path $bench 'leases'
foreach ($path in @($tls, $authority, $leases)) {
    [void][IO.Directory]::CreateDirectory($path)
}
$caCertificate = Join-Path $tls 'ca.crt'
$caKey = Join-Path $authority 'ca.key'
$serverKey = Join-Path $tls 'server.key'
$serverCertificate = Join-Path $tls 'server.crt'
$request = Join-Path $authority 'server.csr'
$extensions = Join-Path $authority 'server.ext'

[IO.File]::WriteAllLines($extensions, @(
    'basicConstraints=critical,CA:FALSE',
    'keyUsage=critical,digitalSignature,keyEncipherment',
    'extendedKeyUsage=serverAuth',
    'subjectAltName=DNS:localhost,IP:127.0.0.1'
), [Text.Encoding]::ASCII)

Invoke-BenchOpenSsl 'CA issuance' @(
    'req', '-x509', '-newkey', 'rsa:3072', '-nodes', '-sha256', '-days', '30',
    '-subj', '/CN=BlindCurve Development Bench CA',
    '-addext', 'basicConstraints=critical,CA:TRUE,pathlen:0',
    '-addext', 'keyUsage=critical,keyCertSign,cRLSign',
    '-keyout', $caKey, '-out', $caCertificate
)
Invoke-BenchOpenSsl 'server key issuance' @(
    'req', '-new', '-newkey', 'rsa:2048', '-nodes', '-sha256',
    '-subj', '/CN=localhost', '-keyout', $serverKey, '-out', $request
)
Invoke-BenchOpenSsl 'server certificate signing' @(
    'x509', '-req', '-in', $request, '-CA', $caCertificate, '-CAkey', $caKey,
    '-CAserial', (Join-Path $authority 'ca.srl'), '-CAcreateserial',
    '-out', $serverCertificate, '-days', '7', '-sha256', '-extfile', $extensions
)
Invoke-BenchOpenSsl 'server hostname verification' @(
    'verify', '-CAfile', $caCertificate, '-purpose', 'sslserver',
    '-verify_hostname', 'localhost', $serverCertificate
)
Invoke-BenchOpenSsl 'server IP verification' @(
    'verify', '-CAfile', $caCertificate, '-purpose', 'sslserver',
    '-verify_ip', '127.0.0.1', $serverCertificate
)

Write-Host "Bench directory: $bench"
Write-Host "Client CA certificate: $caCertificate"
Write-Host "Spring BC_MQTT_LEASE_DIR: $leases"
