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

$commands=@('/gamemode survival','/item replace entity @s hotbar.0 with minecraft:redstone_block',
 '/item replace entity @s hotbar.1 with minecraft:rail 5','/item replace entity @s hotbar.2 with minecraft:detector_rail',
 '/item replace entity @s hotbar.3 with minecraft:activator_rail','/item replace entity @s hotbar.4 with minecraft:powered_rail')
Invoke-MineComeGameplayScenario -Phase rail -JavaHome $JavaHome -ReceiverPath $ReceiverPath -Commands $commands `
 -Stages track -ResumeStages restored,drops -ResumeCommands @('/gamemode creative') -Verify {
 param($Session,$Fixture,$Checks,$Blocks,$Folder)
 if($Blocks.places -ne 7 -or $Blocks.ground_places -ne 6 -or $Blocks.breaks -ne 0 -or
    $Checks.slope -cne 'ascending_east' -or $Checks.bend -cne 'south_east' -or !$Checks.powered -or $Checks.remaining_rails -ne 2){
    throw 'Rail layout, power or item conservation differed.'
 }
} -Reopen {
 param($Session,$Fixture,$Checks,$Blocks,$Folder,$First)
 if($Blocks.places -ne 0 -or $Blocks.breaks -ne 1 -or $Checks.slope -cne 'ascending_east' -or
    $Checks.bend -cne 'south_east' -or !$Checks.powered -or $Checks.remaining_rails -ne 2 -or
    $Checks.after_break -ne 78 -or $Checks.rails_dropped -ne 2 -or !$Session.dropped_item_render_frames -or $Blocks.revision -le $First.blocks.revision){
    throw 'Persistence or unsupported rail removal differed.'
 }
}
