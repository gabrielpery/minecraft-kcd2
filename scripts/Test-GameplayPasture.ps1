[CmdletBinding()]
param([string]$JavaHome='C:/Program Files/Java/jdk-24',[string]$ReceiverPath)
. (Join-Path $PSScriptRoot 'powershell7.ps1')
if($PSVersionTable.PSVersion.Major -lt 7){
 $code=Invoke-MineComePowerShell7 -ScriptPath $PSCommandPath -BoundParameters $PSBoundParameters
 if($code -ne 0){throw "Gameplay check failed with exit code $code"}
 return
}
$ErrorActionPreference='Stop';Set-StrictMode -Version Latest
. (Join-Path $PSScriptRoot 'GameplayScenario.ps1')

Invoke-MineComeGameplayScenario -Phase pasture -JavaHome $JavaHome -ReceiverPath $ReceiverPath -Commands @() `
 -Stages pasture -ResumeStages pasture -Verify {
 param($Session,$Fixture,$Checks,$Blocks,$Folder)
 if($Checks.acknowledged -ne 4 -or $Blocks.pastures -ne 1 -or $Blocks.herds_created -ne 1 -or
    $Blocks.egg_uses -or $Checks.z -lt 16 -or !$Session.mob_render_frames -or ($Checks.ids -split ',').Count -ne 2){
    throw 'Exploration failed to produce exactly one pair of wild horses.'
 }
} -Reopen {
 param($Session,$Fixture,$Checks,$Blocks,$Folder,$First)
 $before=$First.fixture.checks
 if($Checks.acknowledged -ne 0 -or $Checks.digest -cne $before.digest -or $Checks.ids -cne $before.ids -or
    $Blocks.pastures -ne 1 -or $Blocks.herds_created -or !$Session.mob_render_frames -or
    [Math]::Abs($Checks.z-$before.z) -gt .025 -or [Math]::Abs($Checks.x-$before.x) -gt .025){
    throw 'Saved pasture, horse identities or player position changed during reload.'
 }
}
