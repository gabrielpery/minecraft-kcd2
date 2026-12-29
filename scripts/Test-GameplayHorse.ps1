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

$commands=@('/gamemode survival',
 '/clear @s',
 '/item replace entity @s hotbar.0 with minecraft:horse_spawn_egg',
 '/item replace entity @s hotbar.1 with minecraft:golden_apple 10',
 '/item replace entity @s hotbar.2 with minecraft:saddle',
 '/item replace entity @s hotbar.3 with minecraft:iron_horse_armor')
Invoke-MineComeGameplayScenario -Phase horse -JavaHome $JavaHome -ReceiverPath $ReceiverPath -Commands $commands `
 -Stages wild,equipped,outside -ResumeStages returned -Verify {
 param($Session,$Fixture,$Checks,$Blocks,$Folder)
 if($Blocks.egg_uses -ne 1 -or $Blocks.mob_interactions -ne 12 -or $Blocks.mob_refusals -ne 0 -or
    $Checks.fed -ne 10 -or !$Checks.tamed -or !$Checks.equipped -or $Checks.distance -lt 1.22 -or $Checks.distance -gt 1.31 -or
    $Checks.contacts -lt 5 -or $Session.movement.scenery_horse_steps -lt $Checks.contacts -or $Checks.jump -lt .4 -or
    !$Checks.shift_exit -or !$Checks.stopped_aboard -or $Session.movement.server_horse_ticks -lt 20 -or
    !$Session.movement.horse_checkpoint -or $Session.movement.cart_checkpoint -or !$Session.mob_render_frames){
    throw 'Horse temper, equipment, jump, Shift dismount or passenger checkpoint differed.'
 }
} -Reopen {
 param($Session,$Fixture,$Checks,$Blocks,$Folder,$First)
 if($Blocks.egg_uses -ne 0 -or $Blocks.mob_interactions -ne 0 -or $Checks.id -cne $First.fixture.checks.id -or
    !$Checks.grounded -or !$Checks.equipped -or $Session.movement.server_horse_ticks -ne 0 -or $Session.movement.horse_checkpoint){
    throw 'Rider, horse identity, ownership or equipment failed to resume.'
 }
}
