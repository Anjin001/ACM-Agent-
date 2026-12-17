$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
. "$PSScriptRoot/Tools.ps1"

$javaHome = Find-JavaHome
$env:XUNLIAN_JAVA_EXE = Join-Path $javaHome 'bin\java.exe'
$npm = Find-Npm
$env:PATH = "$(Split-Path $npm -Parent);$env:PATH"
if (-not $env:XUNLIAN_PORT) { $env:XUNLIAN_PORT = '18082' }

$jar = Join-Path $root 'backend\target\acm-coach-0.1.0.jar'
if (-not (Test-Path -LiteralPath $jar)) {
    Write-Host 'Backend package not found, running Build.ps1 first...'
    & "$PSScriptRoot/Build.ps1"
}

$desktopDir = Join-Path $root 'desktop'
$electronBin = Join-Path $desktopDir 'node_modules\.bin\electron.cmd'
$electronExe = Join-Path $desktopDir 'node_modules\electron\dist\electron.exe'
$portableElectron = Join-Path $desktopDir '.runtime\electron.exe'
if ((Test-Path -LiteralPath $portableElectron -PathType Leaf)) {
    $electronBin = $portableElectron
} elseif (-not (Test-Path -LiteralPath $electronBin) -or -not (Test-Path -LiteralPath $electronExe)) {
    Write-Host 'Installing Electron desktop client dependencies...'
    Push-Location $desktopDir
    try {
        & $npm ci --no-audit --no-fund
        if ($LASTEXITCODE -ne 0) { throw 'Electron install failed.' }
    } finally {
        Pop-Location
    }
}

Write-Host 'Launching Xunlian Desktop Client + MaoGuai Pet...'
Push-Location $desktopDir
try {
    & $electronBin .
} finally {
    Pop-Location
}
