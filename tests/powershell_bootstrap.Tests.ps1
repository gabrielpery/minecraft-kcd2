# Exercise actual argument transport through an installed PowerShell 7 child.
# The child only writes a receipt; no game or build command is launched.
$ErrorActionPreference = 'Stop'
Set-StrictMode -Version Latest
. (Join-Path $PSScriptRoot '../scripts/powershell7.ps1')
$root = [IO.Path]::GetFullPath((Join-Path $PSScriptRoot '..'))
$directory = Join-Path $root ('runtime/evidence/powershell-bootstrap-' + [guid]::NewGuid().ToString('N'))
New-Item -ItemType Directory -Path $directory | Out-Null
$childPath = Join-Path $directory 'argument fixture.ps1'
$childSource = @'
[CmdletBinding()]
param(
    [string]$GameRoot,
    [string]$Level,
    [string]$JavaHome = 'default-jdk',
    [string]$BundleDirectory,
    [switch]$PreflightOnly,
    [switch]$WithoutMods,
    [switch]$MuteMinecraft,
    [switch]$GameplaySounds = $true,
    [int]$RouteDegrees
)
$ErrorActionPreference = 'Stop'
$receipt = [ordered]@{
    java_home = $JavaHome
    bundle_directory = $BundleDirectory
    level = $Level
    preflight_only = [bool]$PreflightOnly
    without_mods = [bool]$WithoutMods
    mute_minecraft = [bool]$MuteMinecraft
    gameplay_sounds = [bool]$GameplaySounds
    route_degrees = $RouteDegrees
    powershell_major = $PSVersionTable.PSVersion.Major
}
[IO.File]::WriteAllText((Join-Path $GameRoot 'child.json'), ($receipt | ConvertTo-Json))
if ($Level -eq 'return-failure') { exit 23 }
'@
[IO.File]::WriteAllText($childPath, $childSource)
$script:checks = 0
function Assert-Bootstrap([bool]$Passed, [string]$Name) {
    if (-not $Passed) { throw "PowerShell bootstrap check failed: $Name" }
    $script:checks++
}

# Parse the entry points without running them. Each explicitly declared
# parameter must cross the allowlist with the right type and spelling.
$wrapperCount = 0
$parameterCount = 0
foreach ($file in Get-ChildItem -LiteralPath (Join-Path $root 'scripts') -Filter '*.ps1' -File -Recurse) {
    $source = [IO.File]::ReadAllText($file.FullName)
    if ($source -notmatch 'Invoke-MineComePowerShell7') { continue }
    $errors = $null
    $ast = [Management.Automation.Language.Parser]::ParseInput($source, [ref]$null, [ref]$errors)
    Assert-Bootstrap ($errors.Count -eq 0) "parse $($file.Name)"
    $call = $ast.Find({
        param($node)
        $node -is [Management.Automation.Language.CommandAst] -and $node.GetCommandName() -eq 'Invoke-MineComePowerShell7'
    }, $true)
    if (!$call) { continue }
    $wrapperCount++
    foreach ($parameter in $ast.ParamBlock.Parameters) {
        $parameterCount++
        $name = $parameter.Name.VariablePath.UserPath
        $label = "$($file.Name) -$name"
        if ($parameter.StaticType -eq [switch]) {
            foreach ($flag in $true, $false) {
                $argv = @(Get-MineComePowerShell7Arguments $file.FullName @{$name = [switch]$flag})
                $expected = '-' + $name + ':$' + $flag.ToString().ToLowerInvariant()
                Assert-Bootstrap ($argv.Count -eq 5 -and $argv[4] -ceq $expected) "$label $flag"
            }
        } else {
            Assert-Bootstrap ($parameter.StaticType -in [string], [int], [double]) "$label supported scalar"
            $argv = @(Get-MineComePowerShell7Arguments $file.FullName @{$name = 'sample argument'})
            Assert-Bootstrap ($argv.Count -eq 6 -and $argv[4] -ceq ('-' + $name) -and $argv[5] -ceq 'sample argument') $label
        }
    }
}
Assert-Bootstrap ($wrapperCount -gt 0 -and $parameterCount -gt 0) 'wrapper audit discovered entry points'
$ignored = @(Get-MineComePowerShell7Arguments $childPath @{Verbose=$true; ErrorAction='Stop'; Unknown='never'})
Assert-Bootstrap ($ignored.Count -eq 4) 'unknown and common parameters omitted'

# Spaces and shell-looking characters must remain literal data. An unknown key
# would be rejected by this child's CmdletBinding if forwarded accidentally.
$javaPath = 'C:\Program Files\Java\jdk-24 & literal $()'
$level = 'level with spaces & literal $()'
$exit = Invoke-MineComePowerShell7 -ScriptPath $childPath -BoundParameters @{
    GameRoot = $directory
    Level = $level
    JavaHome = $javaPath
    BundleDirectory = 'C:\Fixture bundle\literal & $()'
    PreflightOnly = $true
    WithoutMods = $false
    MuteMinecraft = $true
    GameplaySounds = $false
    RouteDegrees = -90
    NotAForwardedOption = 'must remain omitted'
}
$receipt = Get-Content -LiteralPath (Join-Path $directory 'child.json') -Raw | ConvertFrom-Json
Assert-Bootstrap ($exit -eq 0) 'success and unknown option omitted'
Assert-Bootstrap ($receipt.java_home -ceq $javaPath) 'explicit JavaHome preserved'
Assert-Bootstrap ($receipt.bundle_directory -ceq 'C:\Fixture bundle\literal & $()') 'explicit BundleDirectory preserved'
Assert-Bootstrap ($receipt.level -ceq $level) 'literal Level preserved'
Assert-Bootstrap ($receipt.preflight_only -eq $true) 'true switch preserved'
Assert-Bootstrap ($receipt.without_mods -eq $false) 'false switch preserved'
Assert-Bootstrap ($receipt.mute_minecraft -eq $true) 'Play mute request preserved'
Assert-Bootstrap ($receipt.gameplay_sounds -eq $false) 'explicit false overrides enabled child default'
Assert-Bootstrap ($receipt.route_degrees -eq -90) 'negative route direction preserved'
Assert-Bootstrap ($receipt.powershell_major -ge 7) 'actual PowerShell 7 child'

# An omitted JavaHome must retain the target's default, and a child failure must
# not become a successful parent result.
$exit = Invoke-MineComePowerShell7 -ScriptPath $childPath -BoundParameters @{
    GameRoot = $directory
    Level = 'return-failure'
}
$receipt = Get-Content -LiteralPath (Join-Path $directory 'child.json') -Raw | ConvertFrom-Json
Assert-Bootstrap ($exit -eq 23) 'child failure exit code preserved'
Assert-Bootstrap ($receipt.java_home -ceq 'default-jdk') 'omitted JavaHome uses child default'
Assert-Bootstrap ($receipt.gameplay_sounds -and !$receipt.mute_minecraft) 'omitted switches use child defaults'
[ordered]@{
    result = 'passed'
    checks = $script:checks
    wrappers = $wrapperCount
    declared_parameters = $parameterCount
    parent_powershell = $PSVersionTable.PSVersion.ToString()
    child_powershell_major = $receipt.powershell_major
    games_launched = $false
} | ConvertTo-Json | Set-Content -LiteralPath (Join-Path $directory 'verification.json') -Encoding UTF8
Write-Output "PowerShell bootstrap checks passed: $script:checks; evidence=$directory"
