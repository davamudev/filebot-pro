# Writes the winget manifests of a release from the templates next to this script (davamudev.FileBotPro*.yaml): the version,
# the hash, the manufacturer and the product and upgrade codes are read from the .msi. Used by .github/workflows/winget.yml.
#
#   powershell -File packaging/winget/manifest.ps1 -Msi FileBot-Pro-1.2.3.msi -Output build/winget
#   winget validate --manifest build/winget
param(
    [Parameter(Mandatory)] [string] $Msi,
    [Parameter(Mandatory)] [string] $Output,
    [string] $Date = (Get-Date -Format 'yyyy-MM-dd')
)

$ErrorActionPreference = 'Stop'

$Msi = (Resolve-Path -LiteralPath $Msi).ProviderPath
$installer = New-Object -ComObject WindowsInstaller.Installer
$database = $installer.OpenDatabase($Msi, 0)

function Get-MsiProperty([string] $Name) {
    $view = $database.OpenView("SELECT Value FROM Property WHERE Property = '$Name'")
    [void] $view.Execute()
    $record = $view.Fetch()
    if ($null -eq $record) { throw "$Msi has no $Name" }
    $value = [string] $record.StringData(1)
    [void] $view.Close()
    $value
}

$tokens = @{
    version      = Get-MsiProperty 'ProductVersion'
    manufacturer = Get-MsiProperty 'Manufacturer'
    productCode  = Get-MsiProperty 'ProductCode'
    upgradeCode  = Get-MsiProperty 'UpgradeCode'
    sha256       = (Get-FileHash -LiteralPath $Msi -Algorithm SHA256).Hash
    date         = $Date
}

# winget validate accepts values that would break the download address or the match with installed versions
if ($tokens.version -notmatch '^\d+\.\d+\.\d+$') { throw "Unexpected version '$($tokens.version)'" }
foreach ($name in 'productCode', 'upgradeCode') {
    if ($tokens[$name] -notmatch '^\{[0-9A-F-]{36}\}$') { throw "Unexpected $name '$($tokens[$name])'" }
}

$utf8 = New-Object System.Text.UTF8Encoding $false
$folder = (New-Item -ItemType Directory -Force -Path $Output).FullName

foreach ($template in Get-ChildItem -LiteralPath $PSScriptRoot -Filter '*.yaml') {
    $text = [IO.File]::ReadAllText($template.FullName, $utf8)
    foreach ($name in $tokens.Keys) { $text = $text.Replace("@{$name}", $tokens[$name]) }
    if ($text -match '@\{\w+\}') { throw "$($template.Name): unknown token $($Matches[0])" }
    [IO.File]::WriteAllText((Join-Path $folder $template.Name), $text, $utf8)
}

"FileBot Pro $($tokens.version) $($tokens.sha256) -> $folder"
