# Real Minecraft crossbow rockets in a disposable range with simulated host contacts.
[CmdletBinding()]
param([string]$JavaHome='C:/Program Files/Java/jdk-24',[string]$ReceiverPath)
. (Join-Path $PSScriptRoot 'powershell7.ps1')
if($PSVersionTable.PSVersion.Major -lt 7){
 $code=Invoke-MineComePowerShell7 -ScriptPath $PSCommandPath -BoundParameters $PSBoundParameters
 if($code -ne 0){throw "Rocket check failed with exit code $code"}
 return
}
$ErrorActionPreference='Stop'
Set-StrictMode -Version Latest
. (Join-Path $PSScriptRoot 'GameplayScenario.ps1')

$commands=@(
 '/item replace entity @s hotbar.0 with minecraft:crossbow'
 '/item replace entity @s hotbar.1 with crossbow[charged_projectiles=[{id:"firework_rocket",count:1,components:{fireworks:{flight_duration:1,explosions:[{shape:"small_ball",colors:[I;16724016]},{shape:"small_ball",colors:[I;3604479]}]}}}]]'
 '/item replace entity @s hotbar.2 with minecraft:crossbow[charged_projectiles=[{id:"minecraft:firework_rocket",count:1,components:{fireworks:{flight_duration:1,explosions:[{shape:"small_ball",colors:[I;16724016],has_trail:true}]}}}]]'
 '/item replace entity @s hotbar.3 with minecraft:crossbow[charged_projectiles=[{id:"minecraft:firework_rocket",count:1,components:{fireworks:{flight_duration:1}}}]]'
 '/item replace entity @s hotbar.4 with minecraft:crossbow[charged_projectiles=[{id:"minecraft:firework_rocket",count:1,components:{fireworks:{flight_duration:3,explosions:[{shape:"small_ball",colors:[I;16724016],has_trail:true}]}}}]]'
 '/item replace entity @s hotbar.5 with minecraft:crossbow[enchantments={levels:{"minecraft:multishot":1}}]'
 '/item replace entity @s hotbar.6 with minecraft:stone'
 '/item replace entity @s hotbar.7 with minecraft:target'
 '/item replace entity @s weapon.offhand with minecraft:firework_rocket[fireworks={flight_duration:1,explosions:[{shape:"small_ball",colors:[I;16724016],has_trail:true}]}] 8'
 '/gamemode survival'
)
Invoke-MineComeGameplayScenario -Phase rocket -JavaHome $JavaHome -ReceiverPath $ReceiverPath -Commands $commands -Stages ready,flight,burst,wall,completed -Verify {
 param($Session,$Fixture,$Checks,$Blocks,$Folder)
 $p=$Session.combat.projectiles;$bow=$Blocks.ranged_use;$b=$Session.combat.blasts
 if(!$Session.new_world -or !$Session.standalone -or !$Session.combat_enabled -or !$Session.combat.standalone -or
    !$p.enabled -or !$p.cleanup_complete -or $p.pending -or $p.rejected -or $p.invalid_launches -or $p.removed_on_stop -or
    $p.bow_arrows -or $p.crossbow_arrows -or $p.rockets -ne 8 -or $p.rocket_actor_contacts -ne 1 -or
    $p.rocket_scenery_contacts -ne 4 -or $p.rocket_local_contacts -ne 2 -or $p.parked_rockets -ne 1 -or
    $p.traces -lt 55 -or $p.peak_active -ne 3 -or $p.impacts -or $p.actor_hits -or $p.damage -or $p.native_damage -or
    $Blocks.places -ne 3 -or $Blocks.ground_places -ne 2 -or $Blocks.breaks -ne 1 -or $Blocks.owned_count -ne 2 -or
    !$bow.enabled -or $bow.crossbow_fires -ne 6 -or $bow.crossbow_load_releases -ne 2 -or $bow.unsupported -or $bow.rejected -or
    $bow.offhand_starts -ne 1 -or $bow.offhand_fires -ne 1 -or $Session.item_keys.swap_requests -ne 1 -or
    $Session.item_keys.blocked -or $Blocks.rocket_use.attempts -or
    $bow.projectiles_created_directly -or $bow.held -or $bow.active -or $bow.crossbow_fire_pending){
   throw 'Unexpected crossbow, rocket, trace or range result.'
 }
 if(!$b.enabled -or !$b.cleanup_complete -or $b.pending -or $b.rejected -or $b.prepared -ne 7 -or $b.committed -ne 2 -or
    $b.empty_completed -ne 5 -or $b.blocked_targets -ne 1 -or $b.rocket_bursts -ne 7 -or $b.local_rocket_bursts -or
    $b.damage_mc -le 0 -or $b.native_damage -le 0 -or $b.receipts.Count -ne 3 -or
    (($b.receipts.actor_token|Sort-Object) -join ',') -cne '1,2,4' -or $b.explosions.Count -ne 7 -or
    @($b.explosions.explosion|Sort-Object -Unique).Count -ne 7){
   throw 'Unexpected blast grant, actor damage or single-use result.'
 }
 $done=$Checks.completed;$proof=$done.peer
 if(!$proof.synthetic_host -or $Checks.loaded.rounds -ne 1 -or $Checks.triple.rounds -ne 3 -or
    $Checks.loaded.crossbow_offhand -or !$Checks.triple.crossbow_offhand -or !$done.crossbow_offhand -or
    !$Checks.timer.creative -or $Checks.survival.creative -or $Checks.triple.creative -or $done.creative -or
    $Checks.survival.ammo-$Checks.triple.ammo -ne 1 -or $done.ammo -ne $Checks.triple.ammo -or
    $Checks.triple.wear -or $done.wear -ne 9 -or $done.health -ge 20 -or $done.health -le 0 -or
    $done.uses -ne 6 -or $done.loaded -or $done.rockets -or $proof.launches -ne 8 -or $proof.hits.Count -ne 3 -or
    $proof.traces -ne $p.traces -or $proof.timer_steps -notin (41..52) -or $proof.commits -ne 2 -or $proof.prepares -ne 7 -or
    $Session.projectile_render_frames -lt 1 -or $Session.firework_particle_frames -lt 1 -or
    $Fixture.images[1].metadata.projectiles[0].type -cne 'minecraft:firework_rocket' -or
    $Fixture.images[2].metadata.firework_particles -lt 1){
   throw 'Flight, vanilla rendering or terminal shot differed.'
 }
 Write-Output "ROCKET_RANGE rockets=$($p.rockets) bursts=$($b.rocket_bursts) segments=$($p.traces) timer=$($proof.timer_steps) hits=$($b.receipts.Count) covered=$($b.blocked_targets) particles=$($Session.firework_particle_frames) live_kcd=false"
}
