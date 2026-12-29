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
 '/item replace entity @s hotbar.0 with minecraft:stone 2',
 '/item replace entity @s hotbar.1 with minecraft:item_frame',
 '/item replace entity @s hotbar.2 with minecraft:glow_item_frame',
 '/item replace entity @s hotbar.3 with minecraft:diamond',
 '/item replace entity @s hotbar.4 with minecraft:apple',
 '/item replace entity @s hotbar.5 with minecraft:armor_stand',
 '/item replace entity @s hotbar.6 with minecraft:iron_helmet',
 '/item replace entity @s hotbar.7 with minecraft:iron_boots')
Invoke-MineComeGameplayScenario -Phase display -JavaHome $JavaHome -ReceiverPath $ReceiverPath -Commands $commands `
 -Stages outfit,frames -ResumeStages returned,removed -Verify {
 param($Session,$Fixture,$Checks,$Blocks,$Folder)
 if($Blocks.display_placements -ne 3 -or $Blocks.display_uses -ne 5 -or $Blocks.display_refusals -ne 1 -or
    $Blocks.display_attacks -or $Blocks.owned_count -ne 2 -or $Blocks.places -ne 2 -or
    !$Checks.equipped -or $Checks.angle -ne 1 -or $Fixture.images[0].world_pixels -lt 500){
    throw 'Expected an equipped stand, two frames, a rotated diamond and an apple.'
 }
} -Reopen {
 param($Session,$Fixture,$Checks,$Blocks,$Folder,$First)
 if($Blocks.display_placements -or $Blocks.display_uses -ne 2 -or $Blocks.display_attacks -ne 2 -or
    $Blocks.display_refusals -or $Blocks.places -or $Blocks.breaks -or $Blocks.owned_count -ne 2 -or
    !$Checks.unequipped -or !$Checks.recovered -or !$Checks.equipped -or $Checks.angle -ne 1){
    throw 'Armour, frame rotation, recovered items or backing blocks differ.'
 }
 foreach($kind in 'stand','regular','glow'){
    if(!$Checks.$kind -or $Checks.$kind -cne $First.fixture.checks.$kind){throw "Changed display identity $kind"}
 }
}
