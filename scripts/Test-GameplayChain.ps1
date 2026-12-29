# A real Creative TNT chain along the last six cells of a fixed terrain patch.
[CmdletBinding()]
param([string]$JavaHome='C:/Program Files/Java/jdk-24',[string]$ReceiverPath,[switch]$LocalOnly)
. (Join-Path $PSScriptRoot 'powershell7.ps1')
if($PSVersionTable.PSVersion.Major -lt 7){
 $code=Invoke-MineComePowerShell7 -ScriptPath $PSCommandPath -BoundParameters $PSBoundParameters
 if($code -ne 0){throw "Gameplay chain check failed with exit code $code"}
 return
}
$ErrorActionPreference='Stop';Set-StrictMode -Version Latest
. (Join-Path $PSScriptRoot 'GameplayScenario.ps1')

$commands=@('/item replace entity @s hotbar.0 with minecraft:tnt 10',
            '/item replace entity @s hotbar.1 with minecraft:flint_and_steel',
            '/attribute @s minecraft:generic.explosion_knockback_resistance base set 1',
            '/attribute @s minecraft:generic.explosion_knockback_resistance base set 0')
Invoke-MineComeGameplayScenario -Phase chain -ChainHost:(!$LocalOnly) -JavaHome $JavaHome -ReceiverPath $ReceiverPath -Commands $commands -Stages before,primed,cloud,clear -Verify {
 param($Session,$Fixture,$Checks,$Blocks,$Folder)
 if(!$Session.new_world -or !$Session.standalone -or $Session.failure -or $Session.producer_failure -or
    !$Session.controls_released -or !$Session.producer_finished -or $Session.tnt_render_frames -lt 1 -or
    $Fixture.stage -cne 'finish' -or ($Checks.PSObject.Properties.Name -join '|') -cne 'before|primed|finish' -or
    $Blocks.places -ne 10 -or $Blocks.ground_places -ne 10 -or $Blocks.breaks -ne 0 -or
    $Blocks.tnt_ignitions -ne 4 -or $Blocks.owned_count -ne 0 -or @($Blocks.blocks).Count -ne 0){
  throw 'Chain scenario, player input or block ledger differs.'
 }
 $ledgerPath=Join-Path (Split-Path -Parent $Folder) 'instance/saves/MineCome-Gameplay/minecome-blocks.json'
 $ledger=Get-Content -LiteralPath $ledgerPath -Raw|ConvertFrom-Json
 if($ledger.schema -ne 1 -or $ledger.kind -cne 'minecome_gameplay_block_ledger_v1' -or
    $ledger.world_id -cne $Session.world_id -or $ledger.patch_run -cne $Session.movement.patch_run -or
    $ledger.patch_sha256 -cne $Session.movement.patch_sha256 -or $ledger.revision -ne $Blocks.persisted_revision -or
    $ledger.blocks -isnot [array] -or $ledger.blocks.Count -ne 0){
  throw 'The saved chain ledger belongs to another world or still contains blocks.'
 }
 # Six back-row cells are bits 0..5, four front-row cells are bits 6..9.
 $prior=-1
 foreach($name in 'before','primed','finish'){
  $state=$Checks.$name
  $expectedMask=switch($name){before{1023} primed{63} finish{0}}
  $expectedActive=if($name -ceq 'primed'){4}else{0}
  $slot=[int]($name -ceq 'primed')
  if($state.tick -le $prior -or $state.server_mask -ne $expectedMask -or $state.client_mask -ne $expectedMask -or
     $state.ledger_mask -ne $expectedMask -or $state.slot -ne $slot -or $state.client_slot -ne $slot -or
     $state.server_active -ne $expectedActive -or $state.client_active -ne $expectedActive -or
     $state.tnt.active -ne $expectedActive -or $state.tnt.paused_fuses -ne 0 -or $state.tnt.failure -or
     $state.resistance -ne [int]($name -cne 'finish')){
   throw "Server, client, owned cells or primed TNT differ at $name."
  }
  $prior=$state.tick
 }
 $before=$Checks.before;$lit=$Checks.primed;$done=$Checks.finish
 if($before.observed -ne 0 -or $before.tnt.primed -ne 0 -or $lit.observed -ne 4 -or $lit.tnt.primed -ne 4 -or
    $lit.tnt.chain_primed -ne 0 -or $lit.tnt.explosions -ne 0 -or $lit.last_ignition -le $before.tick -or
    $lit.last_ignition -gt $lit.tick -or $done.last_ignition -ne $lit.last_ignition -or
    $done.clear_tick -le $lit.tick -or $done.clear_tick-$lit.last_ignition -gt $(if($LocalOnly){160}else{240}) -or
    $done.tick-$done.clear_tick -lt 6 -or $done.observed -ne 10 -or $done.peak_active -lt 4){
  throw 'The chain did not complete in its fuse window and remain clear.'
 }
 foreach($t in $done.tnt,$Blocks.tnt){
  if(!$t.enabled -or $t.failure -or $t.primed -ne 10 -or $t.chain_primed -ne 6 -or $t.explosions -ne 10 -or
     $t.active -ne 0 -or $t.paused_fuses -ne 0 -or $t.frozen_on_stop -ne 0 -or $t.resumed -ne 0 -or
     $t.boundary_clips -lt 0 -or $t.boundary_recoveries -lt 0 -or ($t.boundary_clips+$t.boundary_recoveries) -lt 1){
   throw 'Expected ten native Minecraft explosions, boundary handling and no frozen entity.'
  }
 }
 if(!$Blocks.tnt.cleanup_complete -or $done.tnt.boundary_clips -ne $Blocks.tnt.boundary_clips -or
    $done.tnt.boundary_recoveries -ne $Blocks.tnt.boundary_recoveries){throw 'TNT changed during cleanup.'}
 if($Session.combat_enabled -ne (!$LocalOnly)){throw 'Standalone blast transport mode differs.'}
 if(!$LocalOnly){
  $proof=$done.delayed_host
  if($proof.prepared -ne 10 -or $proof.committed -ne 10 -or $proof.unique_explosions -ne 10 -or
     $proof.replies -ne 20 -or $proof.min_delay_ms -lt 65 -or $proof.max_request_age_ms -gt 500 -or
     $proof.combat_frames -lt 1 -or $proof.pending -or $proof.actors -ne 0){
   throw 'The isolated combat host did not exercise a delayed burst with ten distinct charges.'
  }
  $blast=$Session.combat.blasts
  if(!$Session.combat.standalone -or !$Session.combat.cleanup_complete -or !$blast.enabled -or !$blast.cleanup_complete -or
     $blast.prepared -ne 10 -or $blast.committed -ne 10 -or $blast.rejected -ne 0 -or $blast.pending -or
     $blast.native_damage -ne 0 -or $blast.damage_mc -ne 0 -or @($blast.receipts).Count -ne 0 -or
     $blast.channel_wait_ticks -lt 1 -or @($blast.explosions).Count -ne 10 -or
     @($blast.explosions.explosion|Sort-Object -Unique).Count -ne 10 -or
     @($blast.explosions|Where-Object {!$_.prepared -or !$_.committed -or $_.targets -ne 0}).Count -ne 0 -or
     ($blast.explosions.prepare_seq -join ',') -cne '1,3,5,7,9,11,13,15,17,19'){
   throw 'Every delayed test explosion must have one matching preparation and final receipt, with no native actor.'
  }
  Write-Output "CHAIN_DELAYED_COMMIT prepared=10 committed=10 waits=$($blast.channel_wait_ticks) live_kcd=false"
 }
 $ids=@($lit.manual_ids|Sort-Object -Unique)
 if($ids.Count -ne 4 -or ($ids -join '|') -cne (($done.manual_ids|Sort-Object) -join '|')){
  throw 'Expected four distinct manually primed TNT identities.'
 }
 foreach($image in $Fixture.images){
  $meta=$image.metadata
  if($image.stage -cin 'cloud','clear'){
   $effect=$image.stage -ceq 'cloud'
   if($Session.blast_particle_frames -lt 1 -or $meta.tnt_render_count -ne 0 -or $meta.rendered_world_blocks -ne 0 -or
      $meta.dropped_item_render_count -ne 0 -or $meta.projectile_render_count -ne 0 -or $meta.no_world_pixels -eq $effect -or
      $meta.effect_particles -ne ($meta.blast_particles+$meta.smoke_particles) -or
               $image.depth_pixels -ne $image.world_pixels -or
      ($effect -and ($meta.blast_particles -lt 6 -or $image.depth_pixels -lt 100)) -or
      (!$effect -and ($meta.blast_particles -ne 0 -or $image.world_pixels -ne 0))){
    throw "Expected isolated depth-tested blast pixels and complete disappearance at $($image.stage)."
   }
   Write-Output "CHAIN_VISUAL stage=$($image.stage) particles=$($meta.blast_particles) smoke=$($meta.smoke_particles) depth=$($image.depth_pixels)"
   continue
  }
  $isLit=$image.stage -ceq 'primed'
  $count=if($isLit){4}else{0}
  if($image.world_pixels -lt 100 -or $meta.screen_kind -cne 'none' -or $meta.selected_slot -ne [int]$isLit -or
     $meta.tnt_render_count -ne $count -or @($meta.tnt).Count -ne $count -or
     @($meta.tnt|Where-Object {$_.fuse -lt 1 -or $_.fuse -gt 80}).Count -or
     ($isLit -and (($meta.tnt.id|Sort-Object) -join '|') -cne ($ids -join '|'))){
   throw "Captured TNT state or fuse differs at $($image.stage)."
  }
 }
 Write-Output "CHAIN_FUSES primed=10 chained=6 explosions=10 clear_ticks=$($done.clear_tick-$lit.last_ignition) clips=$($Blocks.tnt.boundary_clips) recoveries=$($Blocks.tnt.boundary_recoveries) paused=0"
}
