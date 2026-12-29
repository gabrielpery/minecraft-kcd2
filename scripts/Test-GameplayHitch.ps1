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
 '/item replace entity @s hotbar.0 with minecraft:oak_fence',
 '/item replace entity @s hotbar.1 with minecraft:cow_spawn_egg',
 '/item replace entity @s hotbar.2 with minecraft:lead',
 '/item replace entity @s hotbar.3 with minecraft:name_tag[custom_name=''"Mabel"'']')
Invoke-MineComeGameplayScenario -Phase hitch -JavaHome $JavaHome -ReceiverPath $ReceiverPath -Commands $commands `
 -Stages held,tied -ResumeStages restored,free -Verify {
 param($Session,$Fixture,$Checks,$Blocks,$Folder)
 if($Blocks.egg_uses -ne 1 -or $Blocks.mob_interactions -ne 3 -or $Blocks.mob_refusals -or
    $Blocks.owned_count -ne 1 -or $Blocks.places -ne 1 -or !$Checks.held -or !$Checks.tied -or
    !$Session.mob_render_frames -or $Fixture.images[0].world_sha256 -ceq $Fixture.images[1].world_sha256){
    throw 'Expected one named cow, one lead transferred from player to fence and one rendered knot.'
 }
} -Reopen {
 param($Session,$Fixture,$Checks,$Blocks,$Folder,$First)
 if($Blocks.egg_uses -or $Blocks.mob_interactions -ne 1 -or $Blocks.places -or $Blocks.breaks -or
    $Blocks.owned_count -ne 1 -or $Checks.id -cne $First.fixture.checks.id -or !$Checks.saved -or
    !$Checks.released -or $Checks.returned -ne 1 -or $Fixture.images[0].world_sha256 -ceq $Fixture.images[1].world_sha256){
    throw 'Fence, animal identity, knot removal or lead count differs after reload.'
 }
}
