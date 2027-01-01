# Actual vanilla melee/armour and optional bow use/rendering; synthetic host only.
[CmdletBinding()]
param([string]$JavaHome='C:/Program Files/Java/jdk-24',[string]$ReceiverPath,[switch]$BowCheck,[switch]$OffhandRanged,[switch]$ProjectileCheck,[switch]$CrossbowCheck,[switch]$DelayedVolley,[switch]$TridentCheck)
. (Join-Path $PSScriptRoot 'powershell7.ps1')
if($PSVersionTable.PSVersion.Major -lt 7){$code=Invoke-MineComePowerShell7 -ScriptPath $PSCommandPath -BoundParameters $PSBoundParameters;if($code -ne 0){throw "Combat check failed: $code"};return}
$ErrorActionPreference='Stop';Set-StrictMode -Version Latest
if($TridentCheck -and $CrossbowCheck){throw 'Run the trident and crossbow checks separately.'}
if($DelayedVolley -and !$CrossbowCheck){throw 'DelayedVolley requires the standalone CrossbowCheck.'}
if($CrossbowCheck -or $TridentCheck){$ProjectileCheck=$true};if($ProjectileCheck){$BowCheck=$true}
if($OffhandRanged -and (!$ProjectileCheck -or $TridentCheck)){throw 'OffhandRanged requires ProjectileCheck or CrossbowCheck without TridentCheck.'}
$root=Split-Path -Parent $PSScriptRoot
. (Join-Path $PSScriptRoot 'HudGroundMovement.ps1')
$run=[guid]::NewGuid().ToString('N');$directory=Join-Path $root ('runtime/evidence/gameplay-combat-'+[DateTime]::UtcNow.ToString('yyyyMMdd-HHmmss')+'-'+$run)
[void][IO.Directory]::CreateDirectory($directory)
$instance=Join-Path $directory 'instance';$patch=Join-Path $directory 'ground-patch.json'
$terrain=New-HudGroundMovementPatch $run -WideWalking
$terrain|ConvertTo-Json -Depth 12 -Compress|Set-Content -LiteralPath $patch -Encoding utf8NoBOM
$hash=(Get-FileHash -LiteralPath $patch).Hash.ToLowerInvariant();$reopened=$null;$passed=$false;$failure=$null;$session=$null
try{
 $arguments=@{JavaHome=$JavaHome;InstanceDirectory=$instance;EvidenceDirectory=(Join-Path $directory 'combat');FixturePhase='combat';WorldBlocks=$true;Combat=$true;GroundPatchFile=$patch}
 if($ReceiverPath){$arguments.ReceiverPath=$ReceiverPath}
 if($BowCheck){$arguments.BowCheck=$true};if($ProjectileCheck){$arguments.ProjectileCheck=$true};if($CrossbowCheck){$arguments.CrossbowCheck=$true};if($TridentCheck){$arguments.TridentCheck=$true}
 if($OffhandRanged){$arguments.OffhandRanged=$true}
 if($DelayedVolley){$arguments.DelayedVolley=$true}
 $result=@(& (Join-Path $PSScriptRoot 'Start-GameplayGuest.ps1') @arguments|ForEach-Object {if($_ -isnot [string] -and $_.PSObject.Properties['VerificationFile']){$_}else{Write-Host $_}})
 if($result.Count -ne 1){throw 'Missing combat result.'}
 $v=Get-Content -LiteralPath $result[0].VerificationFile -Raw|ConvertFrom-Json
 $file=Join-Path $result[0].EvidenceDirectory 'gameplay-session.json';$session=Get-Content -LiteralPath $file -Raw|ConvertFrom-Json -Depth 30
 $f=$session.fixture;$m=$session.movement;$b=$session.blocks;$c=$session.combat
 if($v.result -cne 'passed' -or -not $v.normal_client_exit -or -not $session.world_blocks_enabled -or
  $f.kind -cne 'minecome_gameplay_combat_fixture_v1' -or $f.mode -cne 'combat' -or $f.result -cne 'passed' -or $f.failure -or
  -not $f.actual_minecraft -or -not $f.standalone_scripted -or -not $f.synthetic_host -or $f.native_input_verified -or $f.live_kcd_verified -or $f.position_writes_used -or $f.direct_health_inventory_entity_writes -or
  $f.world_id -cne $session.world_id -or $session.kcd_movement_connected -or $session.host_command_typing_verified){throw 'Combat verification scope differs.'}
 foreach($flag in @('fist_damage_verified','wooden_sword_verified','diamond_sword_verified','cooldown_verified','durability_verified','inventory_suppression_verified','minecraft_block_occlusion_verified','incoming_damage_verified','armor_verified','incoming_projectile_verified','projectile_protection_verified','render_pixels_verified')){if($f.$flag -ne $true){throw "Missing actual combat capability: $flag"}}
 if($f.obstructed_sword_swings_verified -ne 2 -or $f.hits.Count -ne 4 -or $f.barehand_damage -ne 1 -or $f.wooden_sword_damage -ne 4 -or $f.diamond_sword_damage -ne 7 -or
  $f.rapid_diamond_damage -le 0 -or $f.rapid_diamond_damage -ge $f.diamond_sword_damage -or $f.unarmored_hurt -ne 8 -or $f.armored_hurt -le 0 -or $f.armored_hurt -ge 8 -or
  $f.final_state.held_damage -ne 2 -or $f.final_state.chest_damage -le 0 -or -not $f.final_state.chest_enchanted -or
  [Math]::Abs($f.projectile_hurt-$f.armored_hurt) -gt .001 -or [Math]::Abs($f.projectile_protected_hurt-$f.projectile_hurt*.68) -gt .001){throw 'Vanilla weapons/cooldown/armour/projectile protection evidence differs.'}
 if($m.failure -or -not $m.cleanup_complete -or -not $m.controls_released -or $m.patch_run -cne $run -or $m.patch_sha256 -cne $hash -or
  $b.failure -or $b.pending -or -not $b.cleanup_complete -or -not $b.controls_released -or ($c.PSObject.Properties['failure'] -and $c.failure) -or -not $c.cleanup_complete -or $c.pending -or
  $c.outgoing_hits -ne 4 -or $c.hit_ack -ne 4 -or $c.hurt_ack -ne 4 -or $c.incoming_hurts -ne 4){throw 'Combat ownership, confirmation or cleanup differs.'}
 if($c.incoming_pending -ne 0 -or $c.incoming_creative_skipped -ne 0 -or $c.incoming_old_life_skipped -ne 0 -or $c.incoming_receipts.Count -ne 4 -or
  $c.incoming_arrow_adapters_created -ne 2 -or $c.incoming_arrow_adapters_removed -ne 2 -or $c.incoming_arrow_adapters_active -ne 0){throw 'Incoming damage queue/arrow adapter receipts did not drain exactly once.'}
 $damages=@($f.unarmored_hurt,$f.armored_hurt,$f.projectile_hurt,$f.projectile_protected_hurt)
 for($i=0;$i -lt 4;$i++){
  $hurt=$c.incoming_receipts[$i];$expectedDamage=$damages[$i];$kind=if($i -lt 2){'melee'}else{'projectile'};$type=if($i -lt 2){'minecraft:mob_attack'}else{'minecraft:arrow'}
  if($hurt.seq -ne ($i+1) -or $hurt.attacker_token -ne 1 -or $hurt.requested_damage -ne 8 -or $hurt.result -cne 'damaged' -or -not $hurt.vanilla_accepted -or
   $hurt.life -ne 0 -or $hurt.kind -cne $kind -or $hurt.damage_type -cne $type -or $hurt.projectile_tag -ne ($i -ge 2) -or $hurt.source_utc_ms -le 0 -or $hurt.applied_utc_ms -lt ($hurt.source_utc_ms-50) -or
   [Math]::Abs(($hurt.health_before-$hurt.health_after)-$expectedDamage) -gt .001){throw 'Incoming source receipt differs from actual vanilla health/armour result.'}
 }
 $expectedStages=if($TridentCheck){'combat|trident'}elseif($BowCheck){'combat|bow'}else{'combat'}
 if(($f.images.stage -join '|') -cne $expectedStages){throw 'Missing actual combat HUD capture.'}
 foreach($capture in $f.images){if($capture.file -cne ('combat-'+$capture.stage+'.png') -or (Get-FileHash -LiteralPath (Join-Path $result[0].EvidenceDirectory $capture.file)).Hash.ToLowerInvariant() -cne $capture.sha256 -or
  $capture.metadata.world_id -cne $session.world_id -or $capture.metadata.combat_fixture_stage -cne $capture.stage -or -not $capture.metadata.PSObject.Properties['world_camera']){throw 'Combat capture bytes/identity differ.'}}
 if($BowCheck){
  $bow=if($TridentCheck){$f.trident}elseif($CrossbowCheck){$f.crossbow}else{$f.bow}
  if($OffhandRanged){
    $draws=if($CrossbowCheck){6}else{4}
    $fires=if($CrossbowCheck){3}else{0}
    if(!$bow.offhand_verified -or $bow.offhand_draws_verified -ne $draws -or
       $bow.controller.offhand_starts -ne $draws -or $bow.controller.offhand_fires -ne $fires -or
       $bow.final_state.main_hand -cne 'minecraft:iron_sword' -or $bow.final_state.main_hand_damage -ne 0 -or
       $bow.final_state.held -cne $bow.final_state.offhand -or $bow.final_state.held_damage -ne $bow.final_state.offhand_damage){
       throw 'Expected offhand use with the original iron sword unchanged.'
    }
  }elseif($bow.controller.offhand_starts -or $bow.controller.offhand_fires){throw 'Expected main-hand use only.'}
  $flags=@('experimental_fixture_only','inventory_cancel_verified','short_charge_verified','full_charge_verified','projectile_render_pixels_verified')
  if(!$TridentCheck){$flags+=@('authority_cancel_verified','no_ammunition_verified')}
  foreach($flag in $flags){if($bow.$flag -isnot [bool] -or !$bow.$flag){throw "Missing actual ranged capability: $flag"}}
  if($TridentCheck){
   $p=$c.projectiles;$use=$bow.controller
   if(!$bow.wall_trace -or !$bow.retained_flight -or $bow.final_state.tridents -ne 0 -or
      $bow.native_projectile_collision_verified -or $use.active -or $use.held -or $use.cancel_pending -or
      $use.cancellations -ne 1 -or $use.unsupported -ne 1 -or $use.trident_releases -ne 5 -or
      $use.projectiles_created_directly -or $use.synthetic_use_key -or
      $p.tridents -ne 4 -or $p.trident_returns -ne 3 -or $p.tridents_retained -ne 1 -or
      $p.bow_arrows -or $p.crossbow_arrows -or $p.trident_drops -or $p.removed_on_stop -or $p.damage -ne 8 -or
      $bow.shots.Count -ne 4 -or @($bow.shots.id|Select-Object -Unique).Count -ne 4 -or
      @($bow.shots.owner|Select-Object -Unique).Count -ne 1 -or
      @($bow.shots|Where-Object {$_.critical -or $_.initial_speed -lt 2.3 -or $_.initial_speed -gt 2.7}).Count){
    throw 'Trident throw, return, damage, blocked target or retained weapon differs.'
   }
   Write-Output "TRIDENT_GUEST_PASS throws=$($p.tridents) returns=$($p.trident_returns) retained=$($p.tridents_retained) damage=$($p.damage)"
  }elseif($CrossbowCheck){
   foreach($flag in @('load_without_shot_verified','charged_inventory_retention_verified','second_click_fire_verified','quick_charge_verified','multishot_verified')){if($bow.$flag -isnot [bool] -or -not $bow.$flag){throw "Missing actual crossbow capability: $flag"}}
   if($bow.native_projectile_collision_verified -isnot [bool] -or $bow.native_projectile_collision_verified -or
    $bow.controller.starts -ne 6 -or $bow.controller.vanilla_releases -ne 4 -or $bow.controller.cancellations -ne 3 -or $bow.controller.rejected -ne 1 -or
    $bow.controller.crossbow_load_releases -ne 4 -or $bow.controller.crossbow_fires -ne 3 -or $bow.controller.stale_fires_blocked -ne 1 -or $bow.controller.unsupported -ne 0 -or $bow.controller.crossbow_fire_pending -or
    $bow.controller.cancel_pending -or $bow.controller.held -or $bow.controller.active -or $bow.controller.synthetic_use_key -or $bow.controller.projectiles_created_directly -or
    $bow.final_state.arrows -ne 0 -or $bow.final_state.held -cne 'minecraft:crossbow' -or $bow.final_state.held_damage -ne 3 -or $bow.final_state.charged){throw 'Crossbow ownership, vanilla load/fire or cleanup differs.'}
   if($bow.shots.Count -ne 5 -or @($bow.shots|Where-Object {-not $_.critical -or $_.initial_speed -lt 3 -or $_.initial_speed -gt 3.3}).Count -or
    @($bow.shots.id|Select-Object -Unique).Count -ne 5 -or @($bow.shots.owner|Select-Object -Unique).Count -ne 1){throw 'Vanilla crossbow shots differ.'}
  }else{
  if($bow.native_projectile_collision_verified -isnot [bool] -or $bow.native_projectile_collision_verified -or
   $bow.controller.starts -ne 4 -or $bow.controller.vanilla_releases -ne 2 -or $bow.controller.cancellations -ne 3 -or $bow.controller.rejected -ne 1 -or
   $bow.controller.cancel_pending -or $bow.controller.held -or $bow.controller.active -or $bow.controller.synthetic_use_key -or $bow.controller.projectiles_created_directly -or
   $bow.final_state.arrows -ne 0 -or $bow.final_state.held -cne 'minecraft:bow' -or $bow.final_state.held_damage -ne 2){throw 'Bow ownership, vanilla use or cleanup differs.'}
  if($bow.shots.Count -ne 2 -or $bow.shots[0].critical -or -not $bow.shots[1].critical -or
   $bow.shots[0].initial_speed -le .3 -or $bow.shots[0].initial_speed -ge 2.5 -or $bow.shots[1].initial_speed -lt 2.8 -or $bow.shots[1].initial_speed -gt 3.2 -or
   $bow.shots[0].id -ceq $bow.shots[1].id -or $bow.shots[0].owner -cne $bow.shots[1].owner){throw 'Vanilla bow shots differ.'}
  }
  foreach($shot in $bow.shots){[void][guid]::Parse($shot.id);[void][guid]::Parse($shot.owner)}
  $capture=$f.images[1];$meta=$capture.metadata
  $worldFile=if($TridentCheck){'combat-trident-world.png'}else{'combat-bow-world.png'}
  if($TridentCheck -and ($meta.projectiles.Count -ne 1 -or $meta.projectiles[0].type -cne 'minecraft:trident')){throw 'Rendered projectile is not the thrown trident.'}
  if($capture.world_file -cne $worldFile -or (Get-FileHash -LiteralPath (Join-Path $result[0].EvidenceDirectory $capture.world_file)).Hash.ToLowerInvariant() -cne $capture.world_sha256 -or
   $capture.world_pixels -lt 1 -or $capture.world_with_depth_pixels -lt 1 -or $meta.projectile_render_count -lt 1 -or $meta.projectiles.Count -ne $meta.projectile_render_count -or
   $meta.rendered_world_blocks -ne 0 -or $meta.dropped_item_render_count -ne 0 -or $meta.player_pixels){throw 'Isolated real arrow pixels or depth missing.'}
  foreach($projectile in $meta.projectiles){if($projectile.owner -cne $bow.shots[0].owner -or $projectile.id -cnotin $bow.shots.id){throw 'Rendered arrow is not an observed vanilla bow shot.'}}
  if($ProjectileCheck){
   $projectiles=$c.projectiles
   $expectedLaunches=if($TridentCheck){4}elseif($CrossbowCheck){5}else{2}
   if($projectiles.spawn_requests -ne $expectedLaunches -or $projectiles.first_tick_ready -lt 0 -or
      $projectiles.first_tick_ready -gt $expectedLaunches -or $projectiles.spawn_headstart_ms -lt 0 -or $c.host_wake_signals -ne 0){
    throw 'Expected one early trace per new shot, valid first-tick timing and no standalone host signals.'
   }
   Write-Output "SHOT_START launches=$expectedLaunches first_ready=$($projectiles.first_tick_ready) total_lead_ms=$($projectiles.spawn_headstart_ms)"
   if($CrossbowCheck){
    if($bow.delayed_volley -isnot [bool] -or $bow.delayed_volley -ne [bool]$DelayedVolley){throw 'Wrong Multishot timing mode.'}
    $late=@($projectiles.recent_traces | Where-Object seq -eq $bow.delayed_sequence)
    if(!$DelayedVolley -and ($bow.delayed_sequence -ne 0 -or $bow.delayed_ms -ne 0)){throw 'Ordinary Multishot used a synthetic delay.'}
    if($DelayedVolley -and ($bow.delayed_sequence -le 0 -or $bow.delayed_ms -lt 65 -or $projectiles.followup_wait_ticks -lt 1 -or
        $late.Count -ne 1 -or $late[0].segment -ne 3 -or $late[0].wait_ticks -lt 1 -or
        $late[0].received_ms -lt $bow.delayed_ms -or $late[0].consumed_ms -lt $late[0].received_ms -or
        $projectiles.rendered_wait_samples -lt 1 -or $projectiles.rendered_wait_samples -gt $projectiles.rendered_intermediate_samples)){
     throw 'The delayed volley did not render intermediate samples through a missed server poll.'
    }
    Write-Output "VOLLEY_TIMING held_ms=$($bow.delayed_ms) wait_ticks=$($projectiles.followup_wait_ticks) wait_frames=$($projectiles.rendered_wait_samples)"
   }
   if(!$CrossbowCheck -and !$TridentCheck -and $projectiles.prequeued_segments -lt 1){throw 'Actual arrow check did not exercise prompt next-segment dispatch.'}
   if(!$CrossbowCheck -and !$TridentCheck -and $projectiles.rendered_intermediate_samples -lt 1){throw 'Actual arrow check did not render confirmed intermediate flight positions.'}
   $expectedScenery=if($CrossbowCheck){4}else{1}
   if($CrossbowCheck -and ($bow.volley_range -ne 13.5 -or $bow.volley_ms -le 0 -or
       ($bow.volley_segments -join ',') -cne '5,5,5' -or $projectiles.clear_segments -ne 12 -or $projectiles.traces -ne 17 -or
       $projectiles.prequeued_segments -ne 12 -or $projectiles.peak_queue -ne 3 -or $projectiles.pipelined -lt 1)){
    throw 'Expected three five-segment arrows with only the last segment of each hitting scenery.'
   }
   if($CrossbowCheck -and ($projectiles.crossbow_arrows -ne 5 -or $projectiles.bow_arrows -ne 0 -or $projectiles.peak_active -lt 3)){throw 'Crossbow Multishot did not bridge three concurrent vanilla arrows.'}
   if(-not $bow.synthetic_projectile_contacts_verified -or $bow.synthetic_projectile_scenery_hits -ne $expectedScenery -or $bow.synthetic_projectile_impacts -ne 1 -or
    $projectiles.impacts -ne 1 -or $projectiles.actor_hits -ne 1 -or $projectiles.scenery_hits -ne $expectedScenery -or $projectiles.rejected -ne 0 -or $projectiles.pending -or -not $projectiles.cleanup_complete -or
    $projectiles.damage -le 0 -or [Math]::Abs($projectiles.damage-$bow.synthetic_projectile_damage) -gt .001 -or [Math]::Abs($projectiles.native_damage-$projectiles.damage*5) -gt .01){throw 'Actual arrow physics and synthetic native impact proof differ.'}
  }
 }elseif($f.PSObject.Properties['bow'] -or $f.PSObject.Properties['crossbow']){throw 'Unexpected bow experiment in ordinary combat fixture.'}
 if($TridentCheck){
  $arguments.EvidenceDirectory=Join-Path $directory 'combat-reopen'
  $second=@(& (Join-Path $PSScriptRoot 'Start-GameplayGuest.ps1') @arguments|ForEach-Object {
   if($_ -isnot [string] -and $_.PSObject.Properties['VerificationFile']){$_}else{Write-Host $_}
  })
  if($second.Count -ne 1){throw 'Missing trident restart receipt.'}
  $v2=Get-Content -LiteralPath $second[0].VerificationFile -Raw|ConvertFrom-Json
  $reopened=Get-Content -LiteralPath (Join-Path $second[0].EvidenceDirectory 'gameplay-session.json') -Raw|ConvertFrom-Json -Depth 30
  $r=$reopened.fixture;$saved=$r.trident_reopen;$p2=$reopened.combat.projectiles
  if($v2.result -cne 'passed' -or !$v2.normal_client_exit -or $reopened.new_world -or
     $reopened.world_id -cne $session.world_id -or $reopened.run -ceq $session.run -or
     $r.result -cne 'passed' -or !$r.actual_minecraft -or !$r.synthetic_host -or $r.live_kcd_verified -or
     $r.commands.Count -ne 1 -or $r.commands[0] -cne 'item replace entity @s hotbar.1 with minecraft:trident' -or
     !$saved.held_before_next_throw -or !$saved.plain_pickup -or $saved.after_pickup.tridents -ne 2 -or
     $saved.after_pickup.held_damage -ne 1 -or !$saved.loaded -or !$saved.same_segment -or $saved.id -cne $bow.shots[3].id -or $saved.owner -cne $bow.shots[3].owner -or
     $r.final_state.tridents -ne 1 -or $r.final_state.held -cne 'minecraft:trident' -or $r.final_state.held_damage -ne 4 -or
     $p2.spawn_requests -ne 1 -or $p2.tridents -ne 2 -or $p2.scenery_hits -ne 1 -or $p2.actor_hits -ne 1 -or $p2.trident_landings -ne 1 -or
     $p2.impacts -ne 1 -or $p2.damage -ne 8 -or $p2.trident_returns -ne 1 -or
     $p2.trident_drops -or $p2.tridents_retained -or $p2.rejected -or $p2.pending -or !$p2.cleanup_complete){
   throw 'Saved trident identity, Loyalty or single inventory return differs.'
  }
  Write-Output "TRIDENT_REOPEN_PASS same_entity=true original_wear=4 loyalty=3 plain_pickup=true plain_wear=1"
 }
 $passed=$true
}catch{$failure=$_.Exception.Message;throw}
finally{[ordered]@{schema=1;kind='minecome_gameplay_combat_verification_v1';run=$run;result=$(if($passed){'passed'}else{'failed'});failure=$failure;actual_minecraft=$true;synthetic_host=$true;bow_check=[bool]$BowCheck;offhand_ranged=[bool]$OffhandRanged;crossbow_check=[bool]$CrossbowCheck;trident_check=[bool]$TridentCheck;scripted_guest_input=$true;native_input_verified=$false;kcd_connected=$false;instance=$instance;patch_sha256=$hash;session=$session;reopen=$reopened}|ConvertTo-Json -Depth 30|Set-Content -LiteralPath (Join-Path $directory 'verification.json') -Encoding utf8NoBOM}
Write-Output "GAMEPLAY_COMBAT_PASS evidence=$directory"
