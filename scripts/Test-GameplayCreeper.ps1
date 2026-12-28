# Observe a real egg, player ignition, creeper blast and shortened TNT fuse.
[CmdletBinding()]
param([string]$JavaHome='C:/Program Files/Java/jdk-24',[string]$ReceiverPath)
. (Join-Path $PSScriptRoot 'powershell7.ps1')
if($PSVersionTable.PSVersion.Major -lt 7){
 $code=Invoke-MineComePowerShell7 -ScriptPath $PSCommandPath -BoundParameters $PSBoundParameters
 if($code -ne 0){throw "Creeper check failed with exit code $code"}
 return
}
$ErrorActionPreference='Stop';Set-StrictMode -Version Latest
. (Join-Path $PSScriptRoot 'GameplayScenario.ps1')

$commands=@('/item replace entity @s hotbar.0 with minecraft:tnt',
            '/item replace entity @s hotbar.1 with minecraft:glass',
            '/item replace entity @s hotbar.2 with minecraft:creeper_spawn_egg',
            '/item replace entity @s hotbar.3 with minecraft:flint_and_steel',
            '/attribute @s minecraft:generic.explosion_knockback_resistance base set 1',
            '/attribute @s minecraft:generic.explosion_knockback_resistance base set 0')
Invoke-MineComeGameplayScenario -Phase creeper -JavaHome $JavaHome -ReceiverPath $ReceiverPath -Commands $commands -Stages before,lit,chain,clear -Verify {
 param($Session,$Fixture,$Checks,$Blocks,$Folder)
 if(!$Session.new_world -or !$Session.standalone -or $Session.failure -or $Session.producer_failure -or
    $Session.combat_enabled -or !$Session.controls_released -or !$Session.producer_finished -or
    $Session.tnt_render_frames -lt 1 -or $Session.mob_render_frames -lt 1 -or $Session.blast_particle_frames -lt 1 -or
    $Fixture.stage -cne 'finish' -or ($Checks.PSObject.Properties.Name -join '|') -cne 'before|spawned|lit|burning|chain|finish' -or
    $Blocks.places -ne 2 -or $Blocks.ground_places -ne 2 -or $Blocks.breaks -ne 0 -or
    $Blocks.egg_uses -ne 1 -or $Blocks.mob_interactions -ne 1 -or $Blocks.mob_attacks -ne 0 -or
    $Blocks.mob_refusals -ne 0 -or $Blocks.mob_last_action -cne 'interact_sent' -or
    $Blocks.powered_tnt_placements -ne 0 -or $Blocks.tnt_ignitions -ne 0 -or
    $Blocks.owned_count -ne 0 -or @($Blocks.blocks).Count -ne 0){
  throw 'Expected two placements, one egg and one entity interaction, with no attack, manual TNT ignition or native combat.'
 }
 $path=Join-Path (Split-Path -Parent $Folder) 'instance/saves/MineCome-Gameplay/minecome-blocks.json'
 $ledger=Get-Content -LiteralPath $path -Raw|ConvertFrom-Json
 if($ledger.schema -ne 1 -or $ledger.kind -cne 'minecome_gameplay_block_ledger_v1' -or
    $ledger.world_id -cne $Session.world_id -or $ledger.patch_run -cne $Session.movement.patch_run -or
    $ledger.patch_sha256 -cne $Session.movement.patch_sha256 -or $ledger.revision -ne $Blocks.persisted_revision -or
    $ledger.blocks -isnot [array] -or $ledger.blocks.Count -ne 0){
  throw 'The saved creeper ledger belongs to another world or still contains blocks.'
 }
 $mob=$Checks.spawned.server.mob;$charge=$Checks.chain.server.charge
 if($mob.id -cne ([Guid]$mob.id).ToString('D') -or $charge.id -cne ([Guid]$charge.id).ToString('D') -or
    $mob.id -eq $charge.id -or $Fixture.player_id -in $mob.id,$charge.id -or $charge.cause -cne $mob.id -or
    [Math]::Abs($mob.x-2.5) -gt .5 -or [Math]::Abs($mob.z-.5) -gt .5 -or [Math]::Abs($mob.y-64) -gt .5){
  throw 'Expected a plain creeper between the blocks and a distinct charge attributed only to that creeper.'
 }
 $prior=-1
 foreach($name in 'before','spawned','lit','burning','chain','finish'){
  $p=$Checks.$name;$live=$name -in 'spawned','lit','burning';$ignited=$name -in 'lit','burning'
  $blast=$name -in 'chain','finish';$chain=$name -ceq 'chain';$done=$name -ceq 'finish'
  $mask=if($blast){0}else{3}
  $slot=switch($name){before{1} spawned{2} default{3}}
  if($p.tick -le $prior -or !$p.normal -or !$p.griefing -or $p.resistance -ne [int](!$done) -or
     $p.ledger_mask -ne $mask -or $p.tnt.failure -or $p.tnt.active -ne [int]$chain -or
     $p.tnt.paused_fuses -ne 0 -or $p.tnt.creeper_explosions -ne [int]$blast -or
     $p.tnt.explosions -ne [int]$done -or $p.tnt.primed -ne [int]$blast -or
     $p.tnt.chain_primed -ne [int]$blast -or $p.tnt.affected_owned_blocks -ne (2*[int]$blast)){
   throw "Unexpected block or explosion state at $name."
  }
  foreach($side in 'server','client'){
   $state=$p.$side
   if($state.slot -ne $slot -or $state.mask -ne $mask -or [bool]$state.mob -ne $live -or [bool]$state.charge -ne $chain -or
      ($live -and ($state.mob.id -cne $mob.id -or $state.mob.ignited -ne $ignited -or
       ($ignited -and $state.mob.progress -le 0))) -or
      ($chain -and ($state.charge.id -cne $charge.id -or $state.charge.fuse -lt 1 -or $state.charge.fuse -gt 29))){
    throw "Unexpected $side creeper or TNT at $name."
   }
  }
  $prior=$p.tick
 }
 $done=$Checks.finish
 foreach($side in 'server','client'){
  $first=$Checks.spawned.$side.mob;$lit=$Checks.lit.$side.mob;$late=$Checks.burning.$side.mob
  if($first.progress -ne 0 -or $lit.age -le $first.age -or $late.age -le $lit.age -or
     $lit.progress -ge $late.progress -or $late.progress -lt .5){
   throw "The $side creeper must tick and visibly advance through its natural fuse."
  }
 }
 if($done.ignite_tick -le $Checks.spawned.tick -or $done.ignite_tick -ge $Checks.lit.tick -or
    $Checks.chain.tick-$done.ignite_tick -lt 29 -or $Checks.chain.tick-$done.ignite_tick -gt 46 -or
    $done.clear_tick-$Checks.chain.tick -lt ($charge.fuse-1) -or $done.clear_tick-$done.ignite_tick -gt 100 -or
    $done.tick-$done.clear_tick -lt 26){
  throw 'The creeper and TNT must detonate in order and remain cleared.'
 }
 $t=$Blocks.tnt
 if(!$t.enabled -or $t.failure -or !$t.cleanup_complete -or $t.primed -ne 1 -or $t.powered_primed -ne 0 -or
    $t.chain_primed -ne 1 -or $t.creeper_explosions -ne 1 -or $t.explosions -ne 1 -or
    $t.active -ne 0 -or $t.paused_fuses -ne 0 -or $t.frozen_on_stop -ne 0 -or
    $t.resumed -ne 0 -or $t.affected_owned_blocks -ne 2){
  throw 'Expected one creeper blast, two affected blocks and one finished chain charge.'
 }
 foreach($image in $Fixture.images){
  $m=$image.metadata;$clear=$image.stage -ceq 'clear';$lit=$image.stage -ceq 'lit';$chain=$image.stage -ceq 'chain'
  $slot=if($image.stage -ceq 'before'){1}else{3}
  if($m.screen_kind -cne 'none' -or $m.selected_slot -ne $slot -or $m.projectile_render_count -ne 0 -or
     $m.world_mobs -ne [int]$lit -or @($m.world_mob_details).Count -ne [int]$lit -or
     ($lit -and ($m.world_mob_details[0].id -cne $mob.id -or $m.world_mob_details[0].type -cne 'minecraft:creeper')) -or
     $m.tnt_render_count -ne [int]$chain -or @($m.tnt).Count -ne [int]$chain -or
     ($chain -and ($m.tnt[0].id -cne $charge.id -or $m.tnt[0].fuse -lt 1 -or $m.tnt[0].fuse -gt 29)) -or
     $m.rendered_world_blocks -ne (2*[int](!$clear -and !$chain)) -or
     $image.depth_pixels -gt $image.world_pixels -or (!$clear -and $image.depth_pixels -lt 100) -or
     ($clear -and ($m.blast_particles -ne 0 -or ($m.dropped_item_render_count -eq 0 -and $image.world_pixels -ne 0)))){
   throw "Creeper, TNT identity or depth differs in $($image.stage)."
  }
 }
 Write-Output "CREEPER_BLAST fuse_ticks=$($Checks.chain.tick-$done.ignite_tick) chain_fuse=$($charge.fuse) destroyed=2 live_kcd=false"
}
