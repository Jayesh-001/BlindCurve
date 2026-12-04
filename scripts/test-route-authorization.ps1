[CmdletBinding()]
param([ValidateRange(1,65535)][int]$Port = 8080, [switch]$Live)

$ErrorActionPreference = 'Stop'
Add-Type -AssemblyName System.Net.Http
$base = "http://127.0.0.1:$Port/api/v1"
$client = [System.Net.Http.HttpClient]::new([System.Net.Http.HttpClientHandler]@{ UseProxy = $false; AllowAutoRedirect = $false })
$client.Timeout = [TimeSpan]::FromSeconds(12)
$tokens = $null
function Send-RouteDiagnostic($method, $path, $body, $access) {
    $request = [System.Net.Http.HttpRequestMessage]::new($method, "$base$path")
    try {
        if ($null -ne $body) {
            $request.Content = [System.Net.Http.StringContent]::new(
                ($body | ConvertTo-Json -Compress -Depth 6), [Text.Encoding]::UTF8, 'application/json')
        }
        if ($access) { $request.Headers.Authorization = [System.Net.Http.Headers.AuthenticationHeaderValue]::new('Bearer', $access) }
        $response = $client.SendAsync($request).GetAwaiter().GetResult()
        try {
            $data = $response.Content.ReadAsStringAsync().GetAwaiter().GetResult()
            [pscustomobject]@{ Status = [int]$response.StatusCode; Data = ($data | ConvertFrom-Json -ErrorAction SilentlyContinue) }
        } finally { $response.Dispose() }
    } finally { $request.Dispose() }
}
try {
    $anonymous = Send-RouteDiagnostic Post '/routes/preview' @{} $null
    Write-Host "Anonymous route status $($anonymous.Status)"
    if ($anonymous.Status -ne 401) { throw 'Expected HTTP 401 for a missing bearer.' }
    $identity = @{ email = "route-check-$([guid]::NewGuid().ToString('N'))@example.test"; password = "Aa9!$([guid]::NewGuid().ToString('N'))" }
    $registration = Send-RouteDiagnostic Post '/auth/register' ($identity + @{ displayName = 'Disposable route check' }) $null
    if ($registration.Status -ne 201) { throw "Disposable registration returned HTTP $($registration.Status)." }
    $login = Send-RouteDiagnostic Post '/auth/login' $identity $null
    if ($login.Status -ne 200) { throw "Disposable login returned HTTP $($login.Status)." }
    $tokens = $login.Data
    $profile = Send-RouteDiagnostic Get '/users/me' $null $tokens.accessToken
    if ($profile.Status -ne 200 -or $profile.Data.role -ne 'USER') { throw 'Disposable USER profile could not be verified.' }
    $probe = Send-RouteDiagnostic Post '/routes/preview' @{} $tokens.accessToken
    Write-Host "Authenticated USER, invalid-body route status $($probe.Status)"
    if ($probe.Status -ne 400 -or $probe.Data.detail -ne 'Provide distinct, valid origin and destination coordinates.') {
        throw 'The authenticated request did not reach route validation. Check the running backend version.'
    }
    if ($Live) {
        $payload = @{
            origin = @{ latitude = 37.4470; longitude = -122.1600 }
            destination = @{ latitude = 37.4295; longitude = -122.1738 }
        }
        $result = Send-RouteDiagnostic Post '/routes/preview' $payload $tokens.accessToken
        $known = @('ROUTES_NOT_CONFIGURED','ROUTES_PROVIDER_CREDENTIAL_REJECTED','ROUTES_PROVIDER_QUOTA',
            'ROUTE_RATE_LIMITED','ROUTES_PROVIDER_TIMEOUT','ROUTES_PROVIDER_UNAVAILABLE','ACCOUNT_AUTHORIZATION_DENIED')
        if ($result.Data.code -in $known) { Write-Host "Live route status $($result.Status), code $($result.Data.code)" }
        else { Write-Host "Live route status $($result.Status)" }
        if ($result.Status -ne 200) { throw 'The live route check failed.' }
        $route = $result.Data.routes | Select-Object -First 1
        if (!$route.encodedPolyline -or $route.distanceMeters -le 0 -or $route.durationSeconds -le 0) {
            throw 'No usable driving route was returned.'
        }
        Write-Host "PASS live route, $($route.distanceMeters) m, $($route.durationSeconds) s, polyline present"
    }
} finally {
    try {
        if ($tokens) {
            $logout = Send-RouteDiagnostic Post '/auth/logout' @{ refreshToken = $tokens.refreshToken } $null
            Write-Host "Disposable logout status $($logout.Status)"
        }
    } finally { $client.Dispose() }
}
