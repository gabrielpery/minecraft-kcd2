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

$commands=@('/gamemode survival','/item replace entity @s hotbar.0 with minecraft:stone 9')
Invoke-MineComeGameplayScenario -Phase wall -JavaHome $JavaHome -ReceiverPath $ReceiverPath -Commands $commands `
 -Stages hidden,attached -ResumeStages restored,exposed -ResumeCommands @('/gamemode creative') -Verify {
 param($Session,$Fixture,$Checks,$Blocks,$Folder)
 if($Blocks.places -ne 6 -or $Blocks.wall_places -ne 5 -or $Blocks.ground_places -ne 0 -or
    $Blocks.breaks -ne 0 -or !$Checks.occluded -or $Checks.stone_mask -ne 63 -or $Checks.remaining -ne 3){
    throw 'Static-wall targeting, adjacency or Survival item conservation differed.'
 }
} -Reopen {
 param($Session,$Fixture,$Checks,$Blocks,$Folder,$First)
 if($Blocks.places -ne 0 -or $Blocks.wall_places -ne 0 -or $Blocks.breaks -ne 1 -or
    $Checks.restored_mask -ne 63 -or $Checks.after_break_mask -ne 31 -or $Blocks.revision -le $First.blocks.revision){
    throw 'Wall cell persistence, break or renewed target differed.'
 }
}
