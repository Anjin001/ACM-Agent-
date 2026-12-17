$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
. "$PSScriptRoot/Tools.ps1"

$javaHome = Find-JavaHome
$env:XUNLIAN_JAVA_EXE = Join-Path $javaHome 'bin\java.exe'
if (-not $env:XUNLIAN_PORT) { $env:XUNLIAN_PORT = '18082' }

if ($env:XUNLIAN_PORT -notmatch '^[0-9]{4,5}$' -or [int]$env:XUNLIAN_PORT -lt 1024 -or [int]$env:XUNLIAN_PORT -gt 65535) {
    throw 'Invalid XUNLIAN_PORT. Use a number from 1024 to 65535.'
}
$jar = Join-Path $root 'backend\target\acm-coach.jar'
$existing = Get-NetTCPConnection -State Listen -LocalPort $env:XUNLIAN_PORT -ErrorAction SilentlyContinue
if ($existing) {
    try {
        $runtime = Invoke-RestMethod -Uri "http://127.0.0.1:$($env:XUNLIAN_PORT)/api/ide/runtime" -MaximumRedirection 0 -TimeoutSec 3
    } catch { $runtime = $null }
    if ($runtime.desktopProtocol -ne 'client-evidence-v1' -or !$runtime.petInventory -or !$runtime.stressWorkbench) {
        throw "Port $env:XUNLIAN_PORT is in use by an older or unrelated service. Quit the old Xunlian client from its tray menu before restarting."
    }
}
if (!$existing -and (Test-CoachBuildNeeded -ProjectRoot $root -Jar $jar)) {
    Write-Host 'Building the updated training client...'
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
        npm ci --no-audit --no-fund
        if ($LASTEXITCODE -ne 0) { throw 'Electron install failed.' }
    } finally {
        Pop-Location
    }
}

Write-Host 'Launching Xunlian Desktop Client + MaoGuai Pet...'
Push-Location $desktopDir
try {
    $runAsNode = $env:ELECTRON_RUN_AS_NODE
    $env:ELECTRON_RUN_AS_NODE = $null
    & $electronBin .
} finally {
    $env:ELECTRON_RUN_AS_NODE = $runAsNode
    Pop-Location
}
