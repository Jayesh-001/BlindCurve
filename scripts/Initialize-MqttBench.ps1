param(
    [Parameter()]
    [string]$Directory = (Join-Path $env:LOCALAPPDATA 'BlindCurve/mqtt-bench'),
    [switch]$RenewLan,
    [string]$LanIp
)

$ErrorActionPreference = 'Stop'
Set-StrictMode -Version Latest

$opensslCommand = Get-Command openssl -CommandType Application -ErrorAction SilentlyContinue | Select-Object -First 1
$openssl = if ($opensslCommand) { $opensslCommand.Source }
if (!$openssl) {
    $openssl = 'C:\Program Files\Git\usr\bin\openssl.exe'
    if (!(Test-Path -LiteralPath $openssl -PathType Leaf)) { throw 'OpenSSL is required.' }
}
if ($RenewLan -and !$LanIp) { throw 'LAN certificate renewal requires -LanIp.' }
$san = 'subjectAltName=DNS:localhost,IP:127.0.0.1'
if ($LanIp) {
    if ($LanIp -notmatch '^(10\.|172\.(1[6-9]|2\d|3[01])\.|192\.168\.)\d+\.\d+(?:\.\d+)?$') {
        throw 'Use a private LAN IPv4 address.'
    }
    $address = [Net.IPAddress]::Parse($LanIp)
    if ($address.AddressFamily -ne [Net.Sockets.AddressFamily]::InterNetwork -or $address.ToString() -ne $LanIp) {
        throw 'Use a canonical LAN IPv4 address.'
    }
    $san = "subjectAltName=IP:$LanIp"
}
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
    if (!$RenewLan -and (Get-ChildItem -LiteralPath $bench -Force | Select-Object -First 1)) {
        throw 'Use an empty directory to generate fresh bench trust material.'
    }
} else {
    [void][IO.Directory]::CreateDirectory($bench)
}

function Protect-BenchDirectory([string]$Path) {
    # Docker Desktop uses the host user's access to bind-mount the TLS and lease folders.
    $user = [Security.Principal.WindowsIdentity]::GetCurrent().User
    $system = [Security.Principal.SecurityIdentifier]::new('S-1-5-18')
    $directory = [IO.DirectoryInfo]::new($Path)
    $section = [Security.AccessControl.AccessControlSections]::Access
    function Read-BenchDacl {
        if ($PSVersionTable.PSEdition -eq 'Desktop') {
            $directory.GetAccessControl($section)
        } else {
            [IO.FileSystemAclExtensions]::GetAccessControl($directory, $section)
        }
    }
    $acl = Read-BenchDacl
    $previous = $acl.GetSecurityDescriptorSddlForm($section)
    $acl.SetAccessRuleProtection($true, $false)
    foreach ($rule in $acl.GetAccessRules($true, $false, [Security.Principal.SecurityIdentifier])) {
        $acl.RemoveAccessRuleSpecific($rule)
    }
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
    $expected = $acl.GetSecurityDescriptorSddlForm($section)
    if ($previous -ne $expected) {
        # Persist only the DACL. Updating owner or audit information can require elevation.
        if ($PSVersionTable.PSEdition -eq 'Desktop') {
            $directory.SetAccessControl($acl)
        } else {
            [IO.FileSystemAclExtensions]::SetAccessControl($directory, $acl)
        }
        $saved = Read-BenchDacl
        $rules = @($saved.GetAccessRules($true, $true, [Security.Principal.SecurityIdentifier]))
        $allowed = @($rules | Where-Object {
            $_.IdentityReference -in @($user, $system) -and !$_.IsInherited -and
                $_.AccessControlType -eq 'Allow' -and $_.FileSystemRights -eq 'FullControl' -and
                $_.InheritanceFlags -eq $inherit -and $_.PropagationFlags -eq 'None'
        })
        if (!$saved.AreAccessRulesProtected -or $rules.Count -ne 2 -or $allowed.Count -ne 2) {
            throw 'Could not secure the certificate directory. Run from normal Windows PowerShell as its owner.'
        }
    }
}

function Run-BenchOpenSsl([string[]]$Arguments) {
    # Windows PowerShell 5.1 wraps redirected native stderr as ErrorRecords.
    $ErrorActionPreference = 'Continue'
    $PSNativeCommandUseErrorActionPreference = $false
    $output = @(& $openssl @Arguments 2>&1)
    $exitCode = $LASTEXITCODE
    [pscustomobject]@{ ExitCode = $exitCode; Output = $output }
}

function Invoke-BenchOpenSsl([string]$Operation, [string[]]$Arguments) {
    $result = Run-BenchOpenSsl $Arguments
    if ($result.ExitCode -ne 0) { throw "OpenSSL failed during ${Operation}. $($result.Output -join ' ')" }
}

Protect-BenchDirectory $bench
$tls = Join-Path $bench 'tls'
$authority = Join-Path $bench 'authority'
$leases = Join-Path $bench 'leases'
$https = Join-Path $bench 'https'
$folders = @($tls, $authority, $leases)
if ($LanIp) { $folders += $https }
foreach ($path in $folders) {
    if ((Test-Path -LiteralPath $path) -and ((Get-Item -LiteralPath $path -Force).Attributes -band [IO.FileAttributes]::ReparsePoint)) {
        throw 'Use regular directories for certificate material.'
    }
    [void][IO.Directory]::CreateDirectory($path)
}

function Update-ServerCertificate([string]$Service, [string]$OutputDirectory, [string]$CaName) {
    $caCertificate = Join-Path $OutputDirectory 'ca.crt'
    $caKey = Join-Path $authority "$Service-ca.key"
    # Reuse the Phase 4 CA naming if the operator selected their previous LAN directory.
    if ($Service -eq 'mqtt') { $caKey = Join-Path $authority 'ca.key' }
    $caExists = Test-Path -LiteralPath $caCertificate -PathType Leaf
    $keyExists = Test-Path -LiteralPath $caKey -PathType Leaf
    if ($caExists -ne $keyExists) { throw "Incomplete $Service CA. Restore its CA certificate and key from backup." }
    if (!$caExists) {
        $days = if ($LanIp) { '1825' } else { '30' }
        Invoke-BenchOpenSsl "$Service CA issuance" @(
            'req', '-x509', '-newkey', 'rsa:3072', '-nodes', '-sha256', '-days', $days,
            '-subj', "/CN=$CaName", '-addext', 'basicConstraints=critical,CA:TRUE,pathlen:0',
            '-addext', 'keyUsage=critical,keyCertSign,cRLSign', '-keyout', $caKey, '-out', $caCertificate
        )
    }
    Invoke-BenchOpenSsl "$Service CA expiry check" @('x509', '-in', $caCertificate, '-checkend', '86400', '-noout')

    $serverKey = Join-Path $OutputDirectory 'server.key'
    $serverCertificate = Join-Path $OutputDirectory 'server.crt'
    $verifyIp = if ($LanIp) { $LanIp } else { '127.0.0.1' }
    $verifyAddresses = @($verifyIp)
    $serverSan = $san
    if ($LanIp -and $Service -eq 'mqtt') {
        $verifyAddresses += '127.0.0.1'
        $serverSan += ',IP:127.0.0.1'
    }
    $verify = @('verify', '-CAfile', $caCertificate, '-purpose', 'sslserver', '-verify_ip')
    if ((Test-Path -LiteralPath $serverKey -PathType Leaf) -and (Test-Path -LiteralPath $serverCertificate -PathType Leaf)) {
        $certModulus = Run-BenchOpenSsl @('x509', '-in', $serverCertificate, '-noout', '-modulus')
        $keyModulus = Run-BenchOpenSsl @('rsa', '-in', $serverKey, '-noout', '-modulus')
        if ($certModulus.ExitCode -eq 0 -and $keyModulus.ExitCode -eq 0 -and
            ($certModulus.Output -join '') -ceq ($keyModulus.Output -join '')) {
            $invalidAddresses = @($verifyAddresses | Where-Object {
                (Run-BenchOpenSsl ($verify + $_ + $serverCertificate)).ExitCode -ne 0
            })
            if ($invalidAddresses.Count -eq 0) {
                $expiry = Run-BenchOpenSsl @('x509', '-in', $serverCertificate, '-checkend', '86400', '-noout')
                if ($expiry.ExitCode -eq 0) { return }
            }
        }
    }

    $stage = Join-Path $authority ([Guid]::NewGuid().ToString('N'))
    [void][IO.Directory]::CreateDirectory($stage)
    $nextKey = Join-Path $stage 'server.key'
    $nextCertificate = Join-Path $stage 'server.crt'
    $request = Join-Path $stage 'server.csr'
    $extensions = Join-Path $stage 'server.ext'
    try {
        [IO.File]::WriteAllLines($extensions, @(
            'basicConstraints=critical,CA:FALSE', 'keyUsage=critical,digitalSignature,keyEncipherment',
            'extendedKeyUsage=serverAuth', $serverSan
        ), [Text.Encoding]::ASCII)
        Invoke-BenchOpenSsl "$Service server key issuance" @(
            'req', '-new', '-newkey', 'rsa:2048', '-nodes', '-sha256',
            '-subj', "/CN=$verifyIp", '-keyout', $nextKey, '-out', $request
        )
        Invoke-BenchOpenSsl "$Service server certificate signing" @(
            'x509', '-req', '-in', $request, '-CA', $caCertificate, '-CAkey', $caKey,
            '-set_serial', ('0x' + [Guid]::NewGuid().ToString('N')), '-out', $nextCertificate,
            '-days', '7', '-sha256', '-extfile', $extensions
        )
        foreach ($ip in $verifyAddresses) {
            Invoke-BenchOpenSsl "$Service IP verification for $ip" ($verify + $ip + $nextCertificate)
        }
        Move-Item -LiteralPath $nextKey -Destination $serverKey -Force
        Move-Item -LiteralPath $nextCertificate -Destination $serverCertificate -Force
        Write-Host "Issued $Service server certificate for $verifyIp."
    } finally {
        foreach ($file in @($nextKey, $nextCertificate, $extensions, $request)) {
            if (Test-Path -LiteralPath $file) { Remove-Item -LiteralPath $file }
        }
        Remove-Item -LiteralPath $stage
    }
}

$lock = [IO.File]::Open(
    (Join-Path $authority 'issuance.lock'), [IO.FileMode]::OpenOrCreate,
    [IO.FileAccess]::ReadWrite, [IO.FileShare]::None
)
try {
    Update-ServerCertificate 'mqtt' $tls 'BlindCurve Development Bench CA'
    if ($LanIp) {
        Update-ServerCertificate 'https' $https 'Phadi Maps Development REST CA'
        $mqttRoot = Get-FileHash -LiteralPath (Join-Path $tls 'ca.crt')
        $httpsRoot = Get-FileHash -LiteralPath (Join-Path $https 'ca.crt')
        if ($mqttRoot.Hash -eq $httpsRoot.Hash) { throw 'MQTT and HTTPS must use separate certificate authorities.' }
    }
} finally {
    $lock.Dispose()
}

Write-Host "Bench directory: $bench"
Write-Host "Client CA certificate: $(Join-Path $tls 'ca.crt')"
Write-Host "Spring BC_MQTT_LEASE_DIR: $leases"
