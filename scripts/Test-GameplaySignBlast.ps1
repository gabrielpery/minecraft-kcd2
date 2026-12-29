# Exercise removal of the owned, open sign editor during an explosion.
[CmdletBinding()]
param([string]$JavaHome='C:/Program Files/Java/jdk-24',[string]$ReceiverPath)
. (Join-Path $PSScriptRoot 'powershell7.ps1')
if($PSVersionTable.PSVersion.Major -lt 7){
 $code=Invoke-MineComePowerShell7 -ScriptPath $PSCommandPath -BoundParameters $PSBoundParameters
 if($code -ne 0){throw "Sign blast check failed with exit code $code"}
 return
}
$ErrorActionPreference='Stop'
Set-StrictMode -Version Latest
. (Join-Path $PSScriptRoot 'GameplayScenario.ps1')

$resist='/attribute @s minecraft:generic.explosion_knockback_resistance base set '
$commands=@('/item replace entity @s hotbar.0 with minecraft:obsidian',
 '/item replace entity @s hotbar.1 with minecraft:tnt','/item replace entity @s hotbar.2 with minecraft:flint_and_steel',
 '/item replace entity @s hotbar.3 with minecraft:oak_sign',"${resist}1","${resist}0")
Invoke-MineComeGameplayScenario -Phase sign-blast -JavaHome $JavaHome -ReceiverPath $ReceiverPath -Commands $commands `
 -Stages editing,inventory,clear -Verify {
 param($s,$f,$checks,$b,$folder)
 $edit=$checks.editing
 $end=$checks.blast
 if($b.places -ne 3 -or $b.ground_places -ne 3 -or $b.breaks -or $b.owned_count -ne 1 -or
    $b.blocks[0].state -cne 'minecraft:obsidian' -or $b.blocks[0].x -ne 2 -or $b.blocks[0].y -ne 64 -or $b.blocks[0].z -ne -1 -or
    $b.tnt_ignitions -ne 1 -or $b.tnt.explosions -ne 1 -or $b.tnt.active -or $b.tnt.paused_fuses -or
    !$edit.editor -or !$edit.entity -or $edit.active -ne 1 -or $edit.owned -ne 2 -or $edit.input_mode -ne 2 -or
    $edit.held_keys -ne 1 -or $end.editor -or $end.entity -or $end.active -or $end.owned -ne 1 -or $end.input_mode -or
    $end.held_keys -or $end.tail -ne 2 -or $end.slot -ne 3 -or $checks.inventory.input_mode -ne 1 -or
    $checks.clear.slot -or $checks.clear.input_mode -or $checks.clear.entity -or $checks.clear.held_keys -or
    $f.images[0].metadata.screen_kind -cne 'SignEditScreen' -or $f.images[2].metadata.screen_kind -cne 'none'){
  throw 'TNT must remove the sign, close the editor, discard the final two text events and return control to the hotbar.'
 }
}
