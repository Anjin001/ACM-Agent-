param(
  [string]$SourceDir = (Join-Path (Split-Path -Parent $PSScriptRoot) 'ide-vscode'),
  [string]$OutFile = '',
  [switch]$Install
)

$ErrorActionPreference = 'Stop'
Add-Type -AssemblyName System.IO.Compression
Add-Type -AssemblyName System.IO.Compression.FileSystem

$pkgPath = Join-Path $SourceDir 'package.json'
if (-not (Test-Path $pkgPath)) {
  throw "找不到 package.json: $pkgPath"
}
$pkg = Get-Content $pkgPath -Raw -Encoding UTF8 | ConvertFrom-Json
$publisher = [string]$pkg.publisher
$name = [string]$pkg.name
$version = [string]$pkg.version
$displayName = [string]$pkg.displayName
$description = [string]$pkg.description

if (-not $OutFile) {
  $OutFile = Join-Path $SourceDir "$name-$version.vsix"
}
if (Test-Path -LiteralPath $OutFile) {
  Remove-Item -LiteralPath $OutFile -Force
}

$contentTypesXml = @"
<?xml version="1.0" encoding="utf-8"?>
<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
  <Default Extension=".json" ContentType="application/json" />
  <Default Extension=".js" ContentType="application/javascript" />
  <Default Extension=".md" ContentType="text/markdown" />
  <Default Extension=".svg" ContentType="image/svg+xml" />
  <Default Extension=".vsixmanifest" ContentType="text/xml" />
</Types>
"@

$escDisplay = [System.Security.SecurityElement]::Escape($displayName)
$escDesc = [System.Security.SecurityElement]::Escape($description)
$manifestXml = @"
<?xml version="1.0" encoding="utf-8"?>
<PackageManifest Version="2.0.0" xmlns="http://schemas.microsoft.com/developer/vsx-schema/2011" xmlns:d="http://schemas.microsoft.com/developer/vsx-schema-design/2011">
  <Metadata>
    <Identity Language="en-US" Id="$name" Version="$version" Publisher="$publisher" />
    <DisplayName>$escDisplay</DisplayName>
    <Description xml:space="preserve">$escDesc</Description>
    <Tags>acm,codeforces,luogu,cpp,xunlian</Tags>
    <Categories>Education,Other</Categories>
    <Properties>
      <Property Id="Microsoft.VisualStudio.Code.Engine" Value="^1.85.0" />
      <Property Id="Microsoft.VisualStudio.Code.ExtensionDependencies" Value="" />
      <Property Id="Microsoft.VisualStudio.Code.ExtensionPack" Value="" />
    </Properties>
  </Metadata>
  <Installation>
    <InstallationTarget Id="Microsoft.VisualStudio.Code" />
  </Installation>
  <Dependencies />
  <Assets>
    <Asset Type="Microsoft.VisualStudio.Code.Manifest" Path="extension/package.json" Addressable="true" />
    <Asset Type="Microsoft.VisualStudio.Services.Content.Details" Path="extension/README.md" Addressable="true" />
  </Assets>
</PackageManifest>
"@

$zip = [System.IO.Compression.ZipFile]::Open($OutFile, [System.IO.Compression.ZipArchiveMode]::Create)
try {
  function Add-TextEntry([string]$entryName, [string]$text) {
    $entry = $zip.CreateEntry($entryName, [System.IO.Compression.CompressionLevel]::Optimal)
    $writer = New-Object System.IO.StreamWriter($entry.Open(), (New-Object System.Text.UTF8Encoding($false)))
    try {
      $writer.Write($text)
    } finally {
      $writer.Dispose()
    }
  }

  Add-TextEntry '[Content_Types].xml' $contentTypesXml
  Add-TextEntry 'extension.vsixmanifest' $manifestXml

  $files = @(
    'package.json',
    'extension.js',
    'template-panel.js',
    'starter-editor.js',
    'README.md',
    'media\xunlian-icon.svg'
  )

  foreach ($rel in $files) {
    $full = Join-Path $SourceDir $rel
    if (-not (Test-Path $full)) {
      throw "缺少扩展文件: $full"
    }
    $entryPath = 'extension/' + ($rel -replace '\\', '/')
    [System.IO.Compression.ZipFileExtensions]::CreateEntryFromFile(
      $zip,
      $full,
      $entryPath,
      [System.IO.Compression.CompressionLevel]::Optimal
    ) | Out-Null
  }
} finally {
  $zip.Dispose()
}

Write-Host "VSIX 打包完成: $OutFile"

if ($Install) {
  $cli = Get-Command code.cmd -CommandType Application -ErrorAction SilentlyContinue
  if ($cli) {
    & $cli.Source --install-extension $OutFile --force
    if ($LASTEXITCODE -eq 0) { return }
  }
  throw "请在 VS Code 扩展页选择「从 VSIX 安装」，打开 $OutFile"
}
