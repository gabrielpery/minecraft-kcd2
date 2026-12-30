[CmdletBinding()]
param([string]$JavaHome='C:/Program Files/Java/jdk-24',[string]$ReceiverPath,[switch]$Contact)
. (Join-Path $PSScriptRoot 'powershell7.ps1')
if($PSVersionTable.PSVersion.Major -lt 7){
 $code=Invoke-MineComePowerShell7 -ScriptPath $PSCommandPath -BoundParameters $PSBoundParameters
 if($code -ne 0){throw "Gameplay check failed with exit code $code"}
 return
}
$ErrorActionPreference='Stop';Set-StrictMode -Version Latest
. (Join-Path $PSScriptRoot 'GameplayScenario.ps1')
if($Contact){. (Join-Path $PSScriptRoot 'GameplayCombatHost.ps1')}

function Assert-RiptidePacket($Session,$Hit,$Folder){
 # Bind the captured damage message to the independently published movement owner.
 $pose=Get-Content -LiteralPath (Join-Path $Folder 'gameplay-pose.json') -Raw|ConvertFrom-Json
 $id=[pscustomobject]@{Run=$Session.run;WorldId=$Session.world_id;Pid=$pose.target_pid;Start=$pose.target_start_filetime
     PatchRun=$Session.movement.patch_run;PatchHash=$Session.movement.patch_sha256}
 $path=Join-Path $Folder 'riptide-hit.json'
 $raw=Read-GameplayCombatText $path
 $packet=ConvertFrom-GameplayCombatSnapshot $raw $id ($raw|ConvertFrom-Json).utc_ms
 if(($packet.hit|ConvertTo-Json -Depth 4 -Compress) -cne ($Hit|ConvertTo-Json -Depth 4 -Compress)){
     throw 'The recorded contact is not the published server hit.'
 }
}

$commands=@('/gamemode survival','/weather clear',
 '/item replace entity @s hotbar.0 with minecraft:trident[minecraft:enchantments={levels:{"minecraft:riptide":3}}]',
 '/item replace entity @s hotbar.1 with minecraft:water_bucket',
 '/item replace entity @s hotbar.2 with minecraft:water_bucket')
if($Contact){$commands+='/item replace entity @s hotbar.3 with minecraft:iron_sword'}
$phase=if($Contact){'riptide-hit'}else{'riptide'}
$stages=if($Contact){'pool'}else{'pool','edge'}
Invoke-MineComeGameplayScenario -Phase $phase -JavaHome $JavaHome -ReceiverPath $ReceiverPath -Commands $commands `
 -Stages $stages -Verify {
 param($Session,$Fixture,$Checks,$Blocks,$Folder)
 $u=$Blocks.ranged_use;$m=$Session.movement
 if($Contact){
    $combat=$Session.combat;$hit=$Checks.contact
    Assert-RiptidePacket $Session $hit $Folder
    if($combat.riptide_attempts -ne 1 -or $combat.riptide_hits -ne 1 -or $combat.hit_ack -ne 1 -or
       $combat.attacks_dispatched -ne 0 -or $combat.outgoing_hits -ne 1 -or $combat.projectiles.tridents -or
       $combat.server_applied_damage -ne 8 -or $combat.server_applied_damage -ne $hit.damage_mc -or
       $hit.damage_fraction -ne $hit.damage_mc/20 -or $hit.weapon -cne 'minecraft:trident' -or
       $hit.token -ne 72 -or $hit.seq -ne 1 -or !$hit.riptide -or $u.riptide_releases -ne 2 -or
       $u.riptide_dry -ne 1 -or $u.trident_releases -or $u.active -or $u.held -or
       !$Checks.offhand_contact -or !$Checks.sword_intact -or $u.offhand_starts -ne 1 -or $u.offhand_fires -or
       $Session.item_keys.swap_requests -ne 1 -or $Session.item_keys.blocked -or
       $m.server_riptide_ticks -lt 1 -or $Checks.boost_damage -ne 2 -or $Checks.tiles -ne 4){
       throw 'Riptide contact, damage, weapon or acknowledgment differs.'
    }
    return
 }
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
