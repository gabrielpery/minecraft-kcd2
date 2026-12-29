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

$commands=@('/gamemode survival','/weather clear',
 '/item replace entity @s hotbar.0 with minecraft:trident[minecraft:enchantments={levels:{"minecraft:riptide":3}}]',
 '/item replace entity @s hotbar.1 with minecraft:water_bucket',
 '/item replace entity @s hotbar.2 with minecraft:water_bucket')
Invoke-MineComeGameplayScenario -Phase riptide -JavaHome $JavaHome -ReceiverPath $ReceiverPath -Commands $commands `
 -Stages pool,edge -Verify {
 param($Session,$Fixture,$Checks,$Blocks,$Folder)
 $u=$Blocks.ranged_use;$m=$Session.movement
 if(!$u.enabled -or $u.held -or $u.active -or $u.cancel_pending -or $u.riptide_releases -ne 3 -or
    $u.riptide_dry -ne 1 -or $u.riptide_cancelled -or $u.trident_releases -or $u.rejected -ne 1 -or
    $u.unsupported -or $u.starts -ne 3 -or $u.vanilla_releases -ne 3 -or $Blocks.water_pours -ne 2 -or
    $Session.combat.projectiles.tridents -or $m.server_riptide_ticks -lt 2 -or $m.glide_safety.clipped_steps -lt 1){
    throw 'Dry, short or full Riptide use, projectile accounting or coverage clip differs.'
 }
 if($Checks.tiles -ne 4 -or $Checks.short_ticks -notin (3..8) -or $Checks.boost_damage -ne 1 -or
    $Checks.edge_damage -ne 2 -or $Checks.boost_rise -lt 1 -or $Checks.boost_distance -lt 8 -or
    $Checks.edge_distance -lt 1 -or $Checks.edge_land_z -le -3.701){
    throw 'Expected a cross-tile boost and a bounded second launch without losing the trident.'
 }
}
