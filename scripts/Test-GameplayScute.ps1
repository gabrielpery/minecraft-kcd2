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
 '/item replace entity @s hotbar.0 with minecraft:armadillo_spawn_egg',
 '/item replace entity @s hotbar.1 with minecraft:brush',
 '/item replace entity @s hotbar.2 with minecraft:brush',
 '/item replace entity @s hotbar.3 with minecraft:crafting_table')
Invoke-MineComeGameplayScenario -Phase scute -JavaHome $JavaHome -ReceiverPath $ReceiverPath -Commands $commands `
 -Stages recipe,finished -ResumeStages returned -Verify {
 param($Session,$Fixture,$Checks,$Blocks,$Folder)
 if($Blocks.egg_uses -ne 1 -or $Blocks.mob_interactions -ne 6 -or $Blocks.mob_refusals -or
    $Blocks.owned_count -ne 1 -or $Blocks.places -ne 1 -or $Checks.brush_wear -ne 32 -or
    $Checks.collected -ne 6 -or $Checks.crafted -ne 1 -or !$Session.mob_render_frames){
    throw 'Expected six brush clicks, two brushes used, six pickups and one crafted wolf armour.'
 }
 Write-Output "SCUTE_CRAFT scutes=$($Checks.collected) armor=$($Checks.crafted) wear=$($Checks.brush_wear)"
} -Reopen {
 param($Session,$Fixture,$Checks,$Blocks,$Folder,$First)
 if($Blocks.egg_uses -or $Blocks.mob_interactions -or $Blocks.places -or $Blocks.owned_count -ne 1 -or
    $Checks.id -cne $First.fixture.checks.id -or !$Checks.saved){
    throw 'Armadillo, crafting table, brush or armour failed to resume.'
 }
}
