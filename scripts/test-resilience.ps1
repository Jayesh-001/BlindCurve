[CmdletBinding()]
param([string]$PythonPath)

. "$PSScriptRoot/test-tools.ps1"
Push-Location $TestRoot
try {
    $python = Resolve-TestPython -PythonPath $PythonPath
    Invoke-TestPython -Python $python -PythonArguments @('-m', 'simulation.resilience_bench', '--seed', '41')
    if ($LASTEXITCODE -ne 0) { throw 'Synthetic resilience benchmark failed.' }
    exit 0
} catch {
    Write-Host "FAIL resilience - $($_.Exception.Message)"
    exit 1
} finally {
    Pop-Location
}
