# Crowded range with real Minecraft arrows and a standalone clear-ray responder.
[CmdletBinding()]
param([string]$JavaHome='C:/Program Files/Java/jdk-24',[string]$ReceiverPath)
. (Join-Path $PSScriptRoot 'powershell7.ps1')
if($PSVersionTable.PSVersion.Major -lt 7){
 $code=Invoke-MineComePowerShell7 -ScriptPath $PSCommandPath -BoundParameters $PSBoundParameters
 if($code -ne 0){throw "Volley check failed with exit code $code"}
 return
}
$ErrorActionPreference='Stop'
Set-StrictMode -Version Latest
. (Join-Path $PSScriptRoot 'GameplayScenario.ps1')

$commands=@(
 '/item replace entity @s hotbar.0 with minecraft:stone'
 '/item replace entity @s hotbar.1 with minecraft:target'
 '/item replace entity @s hotbar.2 with minecraft:crossbow[charged_projectiles=[{id:"minecraft:arrow",count:1}]]'
)
Invoke-MineComeGameplayScenario -Phase volley -JavaHome $JavaHome -ReceiverPath $ReceiverPath -Commands $commands -Stages ready,full,released -ResumeStages loaded,landed -Reopen {
 param($Session,$Fixture,$Checks,$Blocks,$Folder,$First)
 $p=$Session.combat.projectiles;$loaded=$Checks.loaded;$landed=$Checks.landed
 if($Session.new_world -or !$Session.standalone -or !$Session.combat_enabled -or !$Session.combat.standalone -or
    !$p.enabled -or !$p.cleanup_complete -or $p.pending -or $p.rejected -or $p.invalid_launches -or
    $p.spawn_requests -ne 0 -or $p.first_tick_ready -ne 0 -or $p.spawn_headstart_ms -ne 0 -or
    $p.bow_arrows -or $p.crossbow_arrows -or $p.traces -or $p.impacts -or $p.actor_hits -or
    $p.peak_embedded -ne 69 -or $p.released_arrows -ne (69-$loaded.ground) -or
    $loaded.arrows -ne 69 -or $loaded.local -ne 69 -or $loaded.ground -gt 68 -or
    $landed.ground -ne 69 -or $landed.local -ne 69 -or $landed.hits -ne $loaded.hits -or
    $Blocks.places -or $Blocks.breaks -ne 1 -or $Blocks.owned_count){
  throw 'Reloaded arrows were lost, refired, or failed to fall with the removed stone.'
 }
 Write-Output "VOLLEY_RELOADED count=$($landed.ground) fell=$($p.released_arrows) traces=$($p.traces) live_kcd=false"
} -Verify {
 param($Session,$Fixture,$Checks,$Blocks,$Folder)
 $p=$Session.combat.projectiles;$bow=$Blocks.ranged_use
 if(!$Session.new_world -or !$Session.standalone -or !$Session.combat_enabled -or !$Session.combat.standalone -or
    !$p.enabled -or !$p.cleanup_complete -or $p.pending -or $p.rejected -or $p.invalid_launches -or
    $p.spawn_requests -lt 1 -or $p.spawn_requests -gt 69 -or $p.first_tick_ready -gt $p.spawn_requests -or
    $p.bow_arrows -ne 68 -or $p.crossbow_arrows -ne 1 -or $p.peak_queue -ne 16 -or $p.peak_active -gt 16 -or
    $p.peak_embedded -ne 69 -or $p.launch_wait_ticks -lt 1 -or $p.released_arrows -ne 69 -or
    $p.traces -ne 69 -or $p.clear_segments -ne 69 -or $p.scenery_hits -or
    $p.impacts -or $p.actor_hits -or $p.damage -or $p.native_damage -or
    $Blocks.places -ne 2 -or $Blocks.ground_places -ne 1 -or $Blocks.breaks -ne 1 -or $Blocks.owned_count -ne 1 -or
    !$bow.enabled -or $bow.crossbow_fires -ne 1 -or $bow.unsupported -or $bow.rejected -or $bow.projectiles_created_directly -or
    $bow.held -or $bow.active -or $bow.crossbow_fire_pending){
  throw 'Volley fixture did not deliver 69 arrows and release all pickups through the bounded native queue.'
 }
 $full=$Checks.full;$extra=$Checks.extra;$end=$Checks.released
 if(($Checks.PSObject.Properties.Name -join ',') -cne 'ready,full,extra,released' -or
    $Checks.ready.arrows -or $Checks.ready.hits -or $full.hits -ne 68 -or $full.wall -ne 68 -or $full.local -ne 68 -or
    $full.uses -or $Fixture.images[1].metadata.projectile_render_count -ne 64 -or
    $extra.hits -ne 69 -or $extra.wall -ne 69 -or $extra.local -ne 69 -or $extra.uses -ne 1 -or
    $end.hits -ne 69 -or $end.wall -or $end.power -ne -1 -or $end.fell -ne 69 -or $end.local -ne 69){
  throw 'Range target, firing after saturation, or vanilla release differed.'
 }
 Write-Output "VOLLEY_SHOTS traces=$($p.traces) hits=$($end.hits) queued=$($p.peak_queue) embedded=$($p.peak_embedded) released=$($p.released_arrows) live_kcd=false"
}
