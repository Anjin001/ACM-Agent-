# Integration check. A new SQLite workspace, extension host, profile and only a loopback model.
[CmdletBinding()]
param(
    [string]$CodeExe,
    [string]$ElectronExe,
    [string]$JavaExe='java.exe',
    [int]$Port=18245,
    [int]$BridgePort=19174,
    [switch]$FromSource,
    [string]$ExtensionDir
)
$ErrorActionPreference='Stop'
$project=Split-Path $PSScriptRoot -Parent
if ($ExtensionDir -and $FromSource) { throw 'Use either -ExtensionDir or -FromSource' }
if (!$CodeExe) {
    $cli=(Get-Command code.cmd -ErrorAction Stop).Source
    $CodeExe=Join-Path (Split-Path (Split-Path $cli -Parent) -Parent) 'Code.exe'
}
if (!$ElectronExe) {
    $ElectronExe=Join-Path $project 'desktop\.runtime\electron.exe'
    if (!(Test-Path -LiteralPath $ElectronExe)) { $ElectronExe=Join-Path $project 'desktop\node_modules\electron\dist\electron.exe' }
}
$jar=Join-Path $project 'backend\target\acm-coach.jar'
foreach ($item in @($jar,$CodeExe,$ElectronExe)) {
    if (!(Test-Path -LiteralPath $item -PathType Leaf)) { throw "Missing $item" }
}
if ($Port -eq $BridgePort) { throw 'Choose two different test ports' }
foreach ($number in @($Port,$BridgePort)) {
    if ($number -lt 1024 -or $number -gt 65535) { throw 'Invalid test port' }
    $probe=[Net.Sockets.TcpListener]::new([Net.IPAddress]::Loopback,$number)
    try { $probe.Start() } finally { $probe.Stop() }
}
$dir=Join-Path ([System.IO.Path]::GetTempPath()) ("xunlian-ide-check-"+[guid]::NewGuid().ToString('N'))
Write-Output "Isolated QA folder $dir"
foreach($name in @('workspace','desktop-profile','extensions','editor\User','data')) {
    New-Item -ItemType Directory -Path (Join-Path $dir $name) -Force |Out-Null
}
$settings=@{ 'xunlian.bridgeUrl'="http://127.0.0.1:$BridgePort";'telemetry.telemetryLevel'='off';'workbench.startupEditor'='none';'update.mode'='none';'extensions.autoUpdate'=$false;'files.autoSave'='off';'window.restoreWindows'='none' }
$settings |ConvertTo-Json| Set-Content -LiteralPath "$dir\editor\User\settings.json" -Encoding UTF8
Set-Content -LiteralPath "$dir\qa-only" -Value 'isolated' -Encoding ascii
$plugin=Join-Path $project 'ide-vscode'
if ($ExtensionDir) {
    $plugin=(Resolve-Path -LiteralPath $ExtensionDir).ProviderPath
    $installed=Get-Content -LiteralPath "$plugin\package.json" -Raw -Encoding UTF8 |ConvertFrom-Json
    if ($installed.publisher -ne 'xunlian' -or $installed.name -ne 'xunlian-acm-ide') { throw 'Unexpected extension' }
    Write-Output "Testing installed extension $($installed.name)@$($installed.version)"
} elseif (!$FromSource) {
    Add-Type -AssemblyName System.IO.Compression.FileSystem
    $pkg=Get-Content -LiteralPath "$plugin\package.json" -Encoding UTF8 -Raw |ConvertFrom-Json
    $vsix=Join-Path $plugin "$($pkg.name)-$($pkg.version).vsix"
    [System.IO.Compression.ZipFile]::ExtractToDirectory($vsix,"$dir\vsix")
    $plugin="$dir\vsix\extension"
}
$vars=@{
    XUNLIAN_E2E_DIR=$dir; XUNLIAN_DESKTOP_SMOKE='1'; XUNLIAN_PORT="$Port"; XUNLIAN_COMPANION_PORT="$BridgePort";
    XUNLIAN_DESKTOP_PROFILE="$dir\desktop-profile"; XUNLIAN_IDE_WORKSPACE_ROOT="$dir\workspace";
    AI_BASE_URL=''; AI_API_KEY=''; AI_MODEL=''; DB_URL='jdbc:sqlite:./data/ide.db?journal_mode=WAL&busy_timeout=5000&foreign_keys=on';
    DB_SCHEMA='classpath:schema.sql'; DB_DRIVER='org.sqlite.JDBC'; DB_PASSWORD=''; DB_USER=''; SPRING_APPLICATION_JSON='';
    ELECTRON_RUN_AS_NODE=$null; VSCODE_IPC_HOOK_CLI=$null
}
$original=@{}
$backend=$null
$desktop=$null
$editor=$null
try {
    foreach($key in $vars.Keys) {
        $original[$key]=[Environment]::GetEnvironmentVariable($key,'Process')
        if ($null -eq $vars[$key]) { [Environment]::SetEnvironmentVariable($key,[NullString]::Value,'Process') }
        else { [Environment]::SetEnvironmentVariable($key,$vars[$key],'Process') }
    }
    if (Test-Path -LiteralPath Env:\ELECTRON_RUN_AS_NODE) { throw 'Electron environment is in Node mode' }
    $backend=Start-Process -FilePath $JavaExe -ArgumentList @('-Xmx320m','-jar',('"' + $jar + '"'),"--server.port=$Port",'--server.address=127.0.0.1',
        '--xunlian.ai-settings-directory=./data/ai-settings','--cf.api-base=http://127.0.0.1:1/api/') -WorkingDirectory $dir -WindowStyle Hidden -PassThru -RedirectStandardOutput "$dir\backend.log" -RedirectStandardError "$dir\backend.err"
    $ready=$false
    foreach($n in 1..80) {
        if ($backend.HasExited) { break }
        try {
            $runtime=Invoke-RestMethod -UseBasicParsing -Uri "http://127.0.0.1:$Port/api/ide/runtime" -TimeoutSec 2
            if ($runtime.desktopProtocol -eq 'client-evidence-v1') { $ready=$true; break }
        } catch { Start-Sleep -Milliseconds 450 }
    }
    if (!$ready -or $backend.HasExited) {throw 'The isolated backend did not start'}
    $desktop=Start-Process -FilePath $ElectronExe -ArgumentList ('"'+$PSScriptRoot+'\ide-check\desktop.cjs"') -WorkingDirectory $dir -WindowStyle Hidden -PassThru -RedirectStandardOutput "$dir\electron.stdout" -RedirectStandardError "$dir\electron.stderr"
    foreach($n in 1..250) {
        if ($desktop.HasExited -or (Test-Path -LiteralPath "$dir\ready")) {break}
        Start-Sleep -Milliseconds 250
    }
    if ($desktop.HasExited -or !(Test-Path -LiteralPath "$dir\ready")) { throw 'Electron test did not start' }
    $arguments=@(('--user-data-dir="'+$dir+'\editor"'),('--extensions-dir="'+$dir+'\extensions"'),
        ('--extensionDevelopmentPath="'+$plugin+'"'),('--extensionTestsPath="'+$PSScriptRoot+'\ide-check\extension.cjs"'),
        '--disable-extensions','--disable-updates','--disable-telemetry','--skip-welcome','--skip-release-notes',
        '--disable-workspace-trust','--new-window',('"'+$dir+'\workspace"'))
    $editor=Start-Process -FilePath $CodeExe -WorkingDirectory $dir -ArgumentList $arguments -WindowStyle Hidden -PassThru -RedirectStandardOutput "$dir\editor.stdout" -RedirectStandardError "$dir\editor.stderr"
    if (!$desktop.WaitForExit(135000)) { throw 'Desktop test timed out' }
    if (!$editor.WaitForExit(30000)) { throw 'Extension host did not stop' }
    if ($desktop.ExitCode -ne 0 -or $editor.ExitCode -ne 0 -or !(Test-Path -LiteralPath "$dir\passed") -or
        !(Select-String -LiteralPath "$dir\vscode.log" -Quiet -Pattern '^PASS$')) { throw 'IDE integration did not pass' }
} finally {
    foreach ($file in @('vscode.log','desktop.log')) {
        if (Test-Path -LiteralPath "$dir\$file") { Get-Content -LiteralPath "$dir\$file" -Encoding UTF8 -Tail 16 }
    }
    foreach ($proc in @($editor,$desktop,$backend)) {
        if ($proc -and !$proc.HasExited) { $proc.Kill(); [void]$proc.WaitForExit(10000) }
    }
    foreach ($key in $original.Keys) {
        if ($null -eq $original[$key]) { [Environment]::SetEnvironmentVariable($key,[NullString]::Value,'Process') }
        else { [Environment]::SetEnvironmentVariable($key,$original[$key],'Process') }
    }
}
