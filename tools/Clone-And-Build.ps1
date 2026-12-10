param(
    [string]$Destination = (Join-Path $PSScriptRoot '..\.build-tools\orchard-beta12-rebuild'),
    [switch]$Build
)
$ErrorActionPreference = 'Stop'
$repositoryRoot = Split-Path -Parent $PSScriptRoot
$patch = Join-Path $repositoryRoot 'orchard-android-enhancements.patch'
$target = [System.IO.Path]::GetFullPath($Destination)
if (Test-Path -LiteralPath $target) { throw "Destination already exists: $target. Choose an empty destination." }
if (-not (Test-Path -LiteralPath $patch)) { throw "Patch not found: $patch" }
function Invoke-CheckedGit {
    param([string[]]$GitArguments)
    & git @GitArguments
    if ($LASTEXITCODE -ne 0) { throw "Git command failed: $($GitArguments[0])" }
}
Invoke-CheckedGit -GitArguments @('clone', '--filter=blob:none', '--no-checkout', 'https://github.com/SFG5453/Orchard.git', $target)
Invoke-CheckedGit -GitArguments @('-C', $target, 'checkout', '-b', 'feature/listening-and-queue', 'v2.0.0-beta.12-mobile')
Invoke-CheckedGit -GitArguments @('-C', $target, 'submodule', 'update', '--init', '--recursive')
Invoke-CheckedGit -GitArguments @('-C', $target, 'apply', '--check', $patch)
Invoke-CheckedGit -GitArguments @('-C', $target, 'apply', $patch)
Write-Host "Complete checkout with improvements: $target"
if ($Build) {
    Push-Location -LiteralPath $target
    try {
        & npm ci --prefix providers/youtube
        if ($LASTEXITCODE -ne 0) { throw 'Provider dependency installation failed.' }
        & (Join-Path $target 'tools\Build-Release.ps1') -ProjectDirectory (Join-Path $target 'mobile\android')
    } finally { Pop-Location }
}
