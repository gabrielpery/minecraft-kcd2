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

$commands=@('/gamemode survival','/clear @s',
 '/item replace entity @s hotbar.0 with minecraft:wolf_spawn_egg',
 '/item replace entity @s hotbar.1 with minecraft:bone 64',
 '/item replace entity @s hotbar.2 with minecraft:lime_dye',
 '/item replace entity @s hotbar.3 with minecraft:wolf_armor[damage=16]',
 '/item replace entity @s hotbar.4 with minecraft:armadillo_scute 2',
 '/item replace entity @s hotbar.5 with minecraft:shears',
 '/item replace entity @s hotbar.6 with minecraft:husk_spawn_egg',
 '/minecome ground 30 0')
Invoke-MineComeGameplayScenario -Phase wolf -JavaHome $JavaHome -ReceiverPath $ReceiverPath -Commands $commands `
 -Stages repaired,seated -ResumeStages returned -Verify {
 param($Session,$Fixture,$Checks,$Blocks,$Folder)
 if($Blocks.egg_uses -ne 1 -or $Blocks.mob_interactions -ne ($Checks.bones+6) -or $Blocks.mob_refusals -or
    $Checks.bones -lt 1 -or $Checks.bones -gt 64 -or !$Checks.repaired -or !$Checks.seated -or
    $Checks.walked_x -lt 7 -or $Checks.caught_up_x -lt 25 -or !$Session.mob_render_frames){
    throw 'Failed wild wolf taming, seated care, follow or travel.'
 }
 Write-Output "WOLF_FOLLOW bones=$($Checks.bones) walk_x=$($Checks.walked_x) travel_x=$($Checks.caught_up_x)"
} -Reopen {
 param($Session,$Fixture,$Checks,$Blocks,$Folder,$First)
 if($Blocks.egg_uses -ne 1 -or $Blocks.mob_interactions -ne 2 -or $Blocks.mob_refusals -or
    $Checks.id -cne $First.fixture.checks.id -or !$Checks.saved -or !$Checks.sheared -or !$Checks.defended -or
    $Checks.player_health -le 0 -or $Checks.player_health -ge 20 -or $Checks.husk_health -ge 20){
    throw 'Wolf identity, persistence, armour or response to attacker differed.'
 }
 Write-Output "WOLF_DEFENCE owner=$($Checks.player_health) enemy=$($Checks.husk_health) live_kcd=false"
}
