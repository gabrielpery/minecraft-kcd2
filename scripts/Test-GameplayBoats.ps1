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

$commands=@('/clear @s',
 '/item replace entity @s hotbar.0 with minecraft:stone',
 '/item replace entity @s hotbar.1 with minecraft:water_bucket',
 '/item replace entity @s hotbar.2 with minecraft:oak_chest_boat',
 '/item replace entity @s hotbar.3 with minecraft:diamond 5',
 '/item replace entity @s hotbar.4 with minecraft:diamond_axe',
 '/gamemode survival')
Invoke-MineComeGameplayScenario -Phase boat -JavaHome $JavaHome -ReceiverPath $ReceiverPath -Commands $commands `
 -Stages floating,rowed -ResumeStages returned -Verify {
 param($Session,$Fixture,$Checks,$Blocks,$Folder)
 $m=$Session.movement
 if($Blocks.boat_placements -ne 1 -or $Blocks.boat_server_hits -ne 1 -or $Blocks.boat_mounts -ne 2 -or
    $Blocks.boat_opens -ne 1 -or $Blocks.boat_rejections -ne 0 -or $Checks.deep -ne 20 -or
    $Checks.distance -lt 2.8 -or $Checks.turned -lt 3 -or !$Checks.shift_exit -or !$Checks.wet -or
    !$Checks.aboard_inventory -or !$Checks.stopped_aboard -or !$m.boat_checkpoint -or $m.server_boat_ticks -lt 12 -or
    $m.cart_checkpoint -or $m.horse_checkpoint -or $Session.boat_render_frames -lt 2){
    throw 'Boat placement, chest, rowing, steering, water exit or checkpoint did not complete.'
 }
 Write-Output "BOAT_ROWED metres=$($Checks.distance) turn=$($Checks.turned) deep=$($Checks.deep) ticks=$($m.server_boat_ticks)"
} -Reopen {
 param($Session,$Fixture,$Checks,$Blocks,$Folder,$First)
 if($Checks.id -cne $First.fixture.checks.id -or $Checks.saved_cargo -ne 5 -or $Checks.retrieved -ne 5 -or
    !$Checks.broken -or !$Session.movement.water_resume -or !$Session.movement.resume_position_restored -or
    $Session.movement.server_boat_ticks -ne 0 -or $Blocks.boat_placements -ne 0 -or $Blocks.boat_mounts -ne 0 -or
    $Blocks.boat_opens -ne 1 -or $Blocks.boat_attacks -ne 1 -or $Blocks.boat_rejections -ne 0){
    throw 'Water checkpoint, identity, cargo retrieval or hull removal failed.'
 }
}
