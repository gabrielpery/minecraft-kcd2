# The fixed boundary check and the live KCD2 check must both finish with
# zero entities on each thread, a cleared depth layer and an empty saved ledger.
function Assert-MineComeChainEvidence {
 param($Session,$Fixture,[string]$LedgerPath,[ValidateSet(10,20,30)][int]$ChainTotal,[switch]$LocalOnly,[switch]$Native)
 $Checks=$Fixture.checks;$Blocks=$Session.blocks
 $groundCount=if($ChainTotal -eq 30){15}else{10}
 if(!$Session.new_world -or $Session.standalone -ne (!$Native) -or $Session.failure -or $Session.producer_failure -or
    !$Session.controls_released -or !$Session.producer_finished -or $Session.tnt_render_frames -lt 1 -or
    $Fixture.stage -cne 'finish' -or ($Checks.PSObject.Properties.Name -join '|') -cne 'before|primed|finish' -or
    $Blocks.places -ne $chainTotal -or $Blocks.ground_places -ne $groundCount -or $Blocks.breaks -ne 0 -or
    $Blocks.tnt_ignitions -ne 4 -or $Blocks.owned_count -ne 0 -or @($Blocks.blocks).Count -ne 0){
  throw 'Chain scenario, player input or block ledger differs.'
 }
 $ledger=Get-Content -LiteralPath $ledgerPath -Raw|ConvertFrom-Json
 if($ledger.schema -ne 1 -or $ledger.kind -cne 'minecome_gameplay_block_ledger_v1' -or
    $ledger.world_id -cne $Session.world_id -or $ledger.patch_run -cne $Session.movement.patch_run -or
    $ledger.patch_sha256 -cne $Session.movement.patch_sha256 -or $ledger.revision -ne $Blocks.persisted_revision -or
    $ledger.blocks -isnot [array] -or $ledger.blocks.Count -ne 0){
  throw 'The saved chain ledger belongs to another world or still contains blocks.'
 }
 # The last four cells are manually lit. All lower bits are chain candidates.
 $prior=-1
 foreach($name in 'before','primed','finish'){
  $state=$Checks.$name
  $expectedMask=switch($name){before{(1 -shl $chainTotal)-1} primed{(1 -shl ($chainTotal-4))-1} finish{0}}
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
    $done.clear_tick -le $lit.tick -or $done.clear_tick-$lit.last_ignition -gt $(if($LocalOnly){160}else{120+12*$chainTotal}) -or
    $done.tick-$done.clear_tick -lt 6 -or $done.observed -ne $chainTotal -or $done.peak_paused -ne 0 -or $done.peak_active -lt 4 -or $done.peak_active -gt 16){
  throw 'The chain did not complete in its fuse window and remain clear.'
 }
 foreach($t in $done.tnt,$Blocks.tnt){
  if(!$t.enabled -or $t.failure -or $t.primed -ne $chainTotal -or $t.chain_primed -ne ($chainTotal-4) -or $t.explosions -ne $chainTotal -or
     $t.active -ne 0 -or $t.paused_fuses -ne 0 -or $t.frozen_on_stop -ne 0 -or $t.resumed -ne 0 -or
     $t.boundary_clips -lt 0 -or $t.boundary_recoveries -lt 0 -or (!$Native -and ($t.boundary_clips+$t.boundary_recoveries) -lt 1)){
   throw 'Expected all native Minecraft explosions, boundary handling and no frozen entity.'
  }
 }
 if(!$Blocks.tnt.cleanup_complete -or $done.tnt.boundary_clips -ne $Blocks.tnt.boundary_clips -or
    $done.tnt.boundary_recoveries -ne $Blocks.tnt.boundary_recoveries){throw 'TNT changed during cleanup.'}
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
 Write-Output "CHAIN_FUSES primed=$chainTotal chained=$($chainTotal-4) explosions=$chainTotal peak=$($done.peak_active) clear_ticks=$($done.clear_tick-$lit.last_ignition) clips=$($Blocks.tnt.boundary_clips) recoveries=$($Blocks.tnt.boundary_recoveries) paused=0"
}

function Test-MineComeKcdTntChain {
 param([string]$Saved,$Session,$NativeProof,$HostProof,[ValidateSet(10,20,30)][int]$Size)
 $f=$Session.fixture;$finish=$f.checks.finish
 $run=$Session.run
 $expected=Join-Path (Split-Path -Parent $PSScriptRoot) ('runtime/gameplay/chain-'+$run)
 if($run -cnotmatch '^[0-9a-f]{32}$' -or $NativeProof.instance -ine $expected -or
    $NativeProof.tnt_combat_check -or $NativeProof.scripted_world -or !$NativeProof.combat_profile -or
    !$NativeProof.explore_profile -or !$NativeProof.world_blocks_profile -or !$Session.input_armed_seen -or
    !$Session.owned_window_hidden -or !$f.actual_minecraft -or !$f.scripted_guest_input -or
    $f.standalone_scripted -or $f.native_input_verified -or $f.direct_world_inventory_entity_writes -or
    $f.fixture_camera_writes_used -or $f.position_writes_used -or $f.direct_command_api_used -or
    $f.fixture_entities_spawned -or ($f.images.stage -join '|') -cne 'before|primed|cloud|clear'){
  throw 'Unexpected native chain world, execution mode or image sequence.'
 }
 $ledger=Join-Path $expected 'saves/MineCome-Gameplay/minecome-blocks.json'
 Assert-MineComeChainEvidence -Session $Session -Fixture $f -LedgerPath $ledger -ChainTotal $Size -Native
 $previous=0L
 foreach($image in $f.images){
  $stem=$f.mode+'-'+$image.stage;$meta=$image.metadata
  if($image.file -cne ($stem+'.png') -or $image.world_file -cne ($stem+'-world.png') -or
     (Get-FileHash -LiteralPath (Join-Path $Saved $image.file)).Hash.ToLowerInvariant() -cne $image.sha256 -or
     (Get-FileHash -LiteralPath (Join-Path $Saved $image.world_file)).Hash.ToLowerInvariant() -cne $image.world_sha256 -or
     $meta.world_id -cne $Session.world_id -or $meta.frame_format -ne 2 -or $meta.scenario_fixture_stage -cne $image.stage -or
     $meta.captured_utc_ms -le $previous -or $meta.world_camera.utc_ms -le 0 -or
     $meta.world_camera.utc_ms -gt $meta.captured_utc_ms){throw 'TNT chain image or camera evidence differs.'}
  $previous=$meta.captured_utc_ms
 }
 $ids=@($finish.server_ids|Sort-Object -Unique)
 if($finish.server_ids.Count -ne $Size -or $finish.client_ids.Count -ne $Size -or
    $ids.Count -ne $Size -or ($ids -join '|') -cne (($finish.client_ids|Sort-Object) -join '|') -or
    @($finish.manual_ids|Where-Object {$_ -cnotin $ids}).Count){throw 'Missing or duplicated primed TNT identity.'}
 $c=$Session.combat;$blast=$c.blasts;$hostBlasts=$HostProof.Combat.Blasts
 if(!$Session.combat_enabled -or $c.standalone -or $c.pending -or !$c.cleanup_complete -or !$c.controls_released -or
    !$blast.enabled -or !$blast.cleanup_complete -or $blast.prepared -ne $Size -or
    ($blast.committed+$blast.empty_completed) -ne $Size -or $blast.rejected -or $blast.pending -or
    $HostProof.Combat.Failure -or !$HostProof.Combat.CleanupComplete -or $HostProof.Combat.Terminal.result -cne 'explicit_stop' -or
    $hostBlasts.Pending -or !$hostBlasts.CleanupComplete -or $hostBlasts.Abandoned -or $hostBlasts.Rejected -or
    $hostBlasts.Prepared -ne $Size -or $hostBlasts.Commits -ne $blast.committed -or $hostBlasts.EmptyCompleted -ne $blast.empty_completed){
  throw 'Native chain blast completion or cleanup differs.'
 }
 foreach($reply in $hostBlasts.Completed){
  if($reply.run -cne $run -or $reply.world_id -cne $Session.world_id -or
     $reply.patch_run -cne $Session.movement.patch_run -or $reply.patch_sha256 -cne $Session.movement.patch_sha256 -or
     $reply.target_pid -ne $NativeProof.target_pid -or $reply.target_start_filetime -cne $NativeProof.target_start_filetime){
   throw 'Blast confirmation belongs to another game or world.'
  }
 }
 Assert-MineComeBlastReceipts -Ids ($ids -replace '-','') -Completed $hostBlasts.Completed -Blast $blast
 $resumed=if($blast.PSObject.Properties['resumed_final_ticks']){[long]$blast.resumed_final_ticks}else{0L}
 if($resumed -lt 0 -or $resumed -gt $blast.channel_wait_ticks -or $resumed -gt $Size){
  throw 'Invalid number of cancelled TNT ticks resumed on the server.'
 }
 $start=[long]$finish.clear_utc_ms;$end=[long]$finish.sample_utc_ms
 if($start -lt $previous -or $end-$start -lt 11000){throw 'No sustained observation after a completely clear frame.'}
 # Check both sides of the transition. One HUD arm owns this run's
 # counters. A permanently empty overlay cannot pass on cleanup alone.
 $litAt=$f.images[1].metadata.captured_utc_ms
 $cloudAt=$f.images[2].metadata.captured_utc_ms
 $samples=@(Get-MineComeTntDepthSamples -Saved $Saved -Run $run -Start $litAt -End $end)
 $litSamples=@($samples|Where-Object {$_.utc_ms -le $cloudAt})
 if(!$litSamples.Count -or $null -eq $litSamples[-1].empty_frames -or
    $litSamples[-1].composited -le $litSamples[-1].empty_frames -or $litSamples[-1].reprojected -lt 1){
  throw 'No nonempty native world layer recorded while the chain ran.'
 }
 $depth=@($samples|Where-Object {$_.utc_ms -ge $start})
 if($depth.Count -lt 2){throw 'Missing two native depth samples during cleanup.'}
 $draws=$depth[-1].composited-$depth[0].composited
 $empty=$depth[-1].empty_frames-$depth[0].empty_frames
 # hud_input_addon increments depth_empty only with no uploaded
 # world bounds. The two atomic counters may straddle one draw.
 if(@($depth|Where-Object {$null -eq $_.empty_frames}).Count -or
    $depth[-1].utc_ms-$depth[0].utc_ms -lt 4000 -or $draws -lt 2 -or
    $empty -lt 1 -or [Math]::Abs($empty-$draws) -gt 1 -or $depth[-1].reprojected -le $depth[0].reprojected){
  throw 'KCD2 did not acknowledge an empty world layer after the last explosion.'
 }
 [ordered]@{schema=1;kind='minecome_native_chain_verification_v1';result='passed';run=$run;world_id=$Session.world_id
  actual_minecraft=$true;actual_kcd=$true;scripted_guest_input=$true;scripted_aim=$true;physical_input_verified=$false
  exploded=$Size;ids=$ids;chained=$Size-4;active=$Session.blocks.tnt.active;frozen=$Session.blocks.tnt.frozen_on_stop
  paused=$finish.peak_paused;peak_active=$finish.peak_active;clear_ticks=$finish.clear_tick-$finish.last_ignition
  max_unchanged_server_ticks=$finish.server_unchanged_ticks;max_unchanged_client_ticks=$finish.client_unchanged_ticks
  channel_wait_ticks=$blast.channel_wait_ticks;resumed_final_ticks=$resumed
  dwell_ms=$end-$start;composited=$draws;empty_frames=$empty
  primed_samples=$litSamples;depth_samples=$depth
  log_sha256=(Get-FileHash -LiteralPath (Join-Path $Saved 'native-hud.log')).Hash.ToLowerInvariant()
 }|ConvertTo-Json -Depth 8|Set-Content -LiteralPath (Join-Path $Saved 'native-chain-verification.json') -Encoding utf8NoBOM
 Write-Output "KCD_TNT_CHAIN_PASS count=$Size peak=$($finish.peak_active) cleared_frames=$empty waits=$($blast.channel_wait_ticks) evidence=$Saved"
}
