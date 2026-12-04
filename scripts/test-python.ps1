[CmdletBinding()]
param([string]$PythonPath, [switch]$SimulationOnly)

. "$PSScriptRoot/test-tools.ps1"

Push-Location $TestRoot
try {
    $python = Resolve-TestPython -PythonPath $PythonPath
    Assert-TestPython -Python $python
    Write-Host "Simulation test directory: $(Get-Location)"
    $arguments = @('-m', 'pytest')
    if ($SimulationOnly) { $arguments += 'simulation/tests' }
    Invoke-TestPython -Python $python -PythonArguments $arguments
    if ($LASTEXITCODE -ne 0) { throw "pytest failed with exit code $LASTEXITCODE." }
    Write-Host 'PASS Python simulation'
    exit 0
} catch {
    Write-Host "FAIL Python simulation - $($_.Exception.Message)"
    exit 1
} finally {
    Pop-Location
}
