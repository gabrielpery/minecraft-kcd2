# Scripted vanilla Elytra through the live KCD camera/HUD session; no physical input claim.
[CmdletBinding(DefaultParameterSetName='Live')]
param([Parameter(Mandatory,ParameterSetName='Live')][string]$BundleDirectory,[Parameter(Mandatory,ParameterSetName='Live')][string]$InstanceDirectory,
 [Parameter(Mandatory,ParameterSetName='Verify')][string]$VerifyEvidenceDirectory,
 [Parameter(ParameterSetName='Live')][switch]$ScriptedWorld,[Parameter(ParameterSetName='Live')][switch]$OffhandElytra,
 [Parameter(ParameterSetName='Live')][switch]$MeasureStride,
 [Parameter(ParameterSetName='Live')][switch]$LandAfterBoost,[Parameter(ParameterSetName='Live')][switch]$GlideBow,[string]$JavaHome='C:/Program Files/Java/jdk-24')
. (Join-Path $PSScriptRoot 'powershell7.ps1')
if($PSVersionTable.PSVersion.Major -lt 7){$code=Invoke-MineComePowerShell7 -ScriptPath $PSCommandPath -BoundParameters $PSBoundParameters;if($code -ne 0){throw "Native Elytra check failed: $code"};return}
$ErrorActionPreference='Stop';Set-StrictMode -Version Latest
$saved=$null
if($PSCmdlet.ParameterSetName -ceq 'Verify'){$saved=(Resolve-Path -LiteralPath $VerifyEvidenceDirectory).Path}
else{
 if($GlideBow){$LandAfterBoost=$true}
 if($LandAfterBoost){$OffhandElytra=$true}
 if($MeasureStride){
  if(!$GlideBow){throw 'The flight cadence check requires the sustained GlideBow route.'}
  . (Join-Path $PSScriptRoot 'KcdToolsProbeHelpers.ps1')
  . (Join-Path $PSScriptRoot 'GameplayFrameSample.ps1')
  $probe=Get-MineComeProbeContext
  $frameProbe=New-MineComeProbeRun $probe 'glide-frames' (Join-Path $PSScriptRoot '../kcd2/gameplay/cadence_fixture.lua') 'GameplayMeasureFrames'
 }
 & (Join-Path $PSScriptRoot 'Start-GameplaySession.ps1') -BundleDirectory $BundleDirectory -InstanceDirectory $InstanceDirectory -JavaHome $JavaHome -WorldBlocks -Combat:$GlideBow -ElytraCheck -OffhandElytra:$OffhandElytra -LandAfterBoost:$LandAfterBoost -GameplaySounds:$OffhandElytra -ScriptedWorld:$ScriptedWorld -InitialTerrainRadius 1 -Scenery:$LandAfterBoost | ForEach-Object {
  if($MeasureStride -and $_ -match '^GAMEPLAY_READY run=([a-f0-9]{32}) stop_file=(.+)$'){
   # The mapped camera writes host-view.json only on shutdown.
   # The first direct XML sample also proves the movement owner is live.
   $id=$Matches[1];$dir=Split-Path -Parent $Matches[2]
   $direct=Join-Path $dir 'camera-reply.xml';$viewFile=Join-Path $dir 'host-view.json'
   $until=[DateTime]::UtcNow.AddSeconds(5)
   while(!(Test-Path -LiteralPath $direct) -and !(Test-Path -LiteralPath $viewFile)){
    if([DateTime]::UtcNow -gt $until){break}
    Start-Sleep -Milliseconds 25
   }
   Start-GameplayFrameSample $probe $id $true
  }
  if($_ -is [string] -and $_.StartsWith('GAMEPLAY_SESSION_SAVED evidence=')){$saved=$_.Substring('GAMEPLAY_SESSION_SAVED evidence='.Length)}
  Write-Host $_
 }
}
if(-not $saved){throw 'Native Elytra did not produce a saved session.'}
if($MeasureStride){
 Save-GameplayFrameSample $probe $frameProbe $saved $id
 Measure-GameplayFramePacing $saved $id $true
}
$s=Get-Content -LiteralPath (Join-Path $saved 'gameplay-session.json') -Raw|ConvertFrom-Json -Depth 30
$hostProof=Get-Content -LiteralPath (Join-Path $saved 'host-movement.json') -Raw|ConvertFrom-Json -Depth 30
$native=Get-Content -LiteralPath (Join-Path $saved 'verification.json') -Raw|ConvertFrom-Json
$f=$s.fixture;$movement=$s.movement
if($native.kind -cne 'minecome_gameplay_kcd_session_v1' -or $native.elytra_check -ne $true -or
 $native.run -cne $s.run -or $hostProof.Terminal.run -cne $s.run -or $f.world_id -cne $s.world_id -or
 $f.kind -cne 'minecome_gameplay_elytra_fixture_v1' -or $f.mode -cne 'elytra-native' -or $f.result -cne 'passed' -or $f.failure){throw 'Native Elytra receipt identity/result differs.'}
$landed=$false
if($native.PSObject.Properties['land_after_boost']){
 if($native.land_after_boost -isnot [bool]){throw 'Invalid landing selection.'}
 $landed=$native.land_after_boost
}
if(!$VerifyEvidenceDirectory -and $landed -ne [bool]$LandAfterBoost){throw 'Landing selection differs from the requested profile.'}
$bow=$f.PSObject.Properties['glide_bow_requested'] -and $f.glide_bow_requested
if(!$VerifyEvidenceDirectory -and $bow -ne [bool]$GlideBow){throw 'Glide bow selection differs.'}
if($bow){
 $airShot=$s.combat.projectiles
 $draw=$f.points.glide_draw;$shot=$f.points.glide_release;$fired=$f.points.glide_fired
 if(!$landed -or !$f.glide_bow_verified -or !$s.combat_enabled -or !$draw.gliding -or !$draw.bow -or !$shot.gliding -or
    !$shot.bow -or $shot.draw_ticks -lt 20 -or $shot.ammo -ne 3 -or $shot.bow_uses -ne 0 -or !$fired.gliding -or
    $fired.ammo -ne 2 -or $fired.bow_uses -ne 1 -or $shot.server_tick -le $draw.server_tick -or
    $fired.server_tick -le $shot.server_tick -or !$f.points.native_after_boost.sword -or
    $airShot.glide_launches -ne 1 -or $airShot.glide_traces -lt 1 -or $airShot.longest_glide_segment -le 4 -or $airShot.longest_glide_segment -gt 7.125 -or
    $airShot.bow_arrows -ne 1 -or $airShot.invalid_segments -or $airShot.invalid_launches -or !$airShot.cleanup_complete -or $airShot.pending -or
    $airShot.rejected -or $airShot.scenery_hits -ne 1 -or $airShot.rendered_intermediate_samples -lt 2 -or
    $hostProof.Combat.Projectiles.Rejected -or $hostProof.Combat.Projectiles.Scenery -ne 1 -or
    $hostProof.Combat.Projectiles.Traces -lt $airShot.glide_traces -or $s.blocks.ranged_use.projectiles_created_directly){
    throw 'Expected one fully drawn and consumed vanilla glide arrow with a native sweep beyond 4 m followed by landing.'
 }
 if(!$VerifyEvidenceDirectory -or $airShot.PSObject.Properties['sampled_launches']){
  $released=@($airShot.sampled_launches)
  $first=@($airShot.recent_traces|Where-Object segment -eq 1)
  if($released.Count -ne 1 -or $first.Count -ne 1 -or $released[0].projectile -cne $first[0].projectile -or
     $released[0].group -ne 1 -or $released[0].spawn_ms -lt 0 -or
     $released[0].collision_consumed_ms -lt $released[0].spawn_ms -or
     !$released[0].PSObject.Properties['first_draw_ms'] -or $released[0].first_draw_ms -lt $released[0].collision_consumed_ms){
   throw 'Missing or reordered launch, collision and world-layer movement samples.'
  }
 }
}
$flags=@('creative_takeoff_verified','glide_verified','glide_pose_verified','inventory_hold_verified','glide_resumed_verified')
if($landed){$flags+=@('rocket_boost_verified','third_person_glide_verified','landing_verified','walking_after_landing_verified')}
else{$flags+='gliding_save_verified'}
foreach($flag in $flags){
 if($f.$flag -isnot [bool] -or -not $f.$flag){throw "Missing native Elytra capability: $flag"}
}
if(-not $f.actual_minecraft -or $f.standalone_scripted -or -not $f.live_kcd_connected -or -not $f.native_camera_preserved -or
 $f.native_input_verified -or $f.live_kcd_verified -or $f.scripted_view_writes -ne 0 -or
 $f.direct_command_api_used -or $f.ability_writes_used -or $f.position_writes_used -or $f.glide_flag_writes_used -or
 $f.game_mode -cne 'survival' -or -not $s.flight_enabled -or $f.glide_ticks -lt 10 -or $f.inventory_ticks -lt 10 -or
 $f.max_altitude -lt 3 -or $f.health -le 0 -or $f.server_gliding -isnot [bool] -or $f.server_gliding -eq $landed){throw 'Native Elytra did not use live camera input and authoritative vanilla flight.'}
foreach($command in @('/item replace entity @s armor.chest with minecraft:elytra','/gamemode survival')){
 if($command -cnotin @($f.submitted_commands)){throw "Missing vanilla chat command: $command"}
}
if([Math]::Abs($f.points.native_crouched.eye_height-1.27) -gt .001 -or
   [Math]::Abs($f.points.native_standing.eye_height-1.62) -gt .001){throw 'Elytra must follow the crouch and camera release regression.'}
foreach($point in @('glide_started','held_inventory','native_resumed')){
 $p=$f.points.$point
 if(-not $p.gliding -or $p.flying -or $p.grounded -or [Math]::Abs([double]$p.eye_height-.4) -gt .0001){throw "Missing actual prone glide pose: $point"}
}
$displacement=[Math]::Sqrt([Math]::Pow($f.points.native_resumed.x-$f.points.glide_started.x,2)+[Math]::Pow($f.points.native_resumed.y-$f.points.glide_started.y,2)+[Math]::Pow($f.points.native_resumed.z-$f.points.glide_started.z,2))
if($displacement -lt .03){throw 'Actual Elytra did not travel between start and inventory resume.'}
if($movement.failure -or $movement.world_id -cne $s.world_id -or -not $movement.flight_enabled -or
 -not $movement.cleanup_complete -or -not $movement.controls_released -or -not $movement.client_collision_released -or -not $movement.server_collision_released -or
 -not $movement.ground_cells_air -or -not $movement.terrain_cells_valid -or -not $movement.resume_checkpoint_present -or
 $movement.resume_checkpoint.gliding -isnot [bool] -or $movement.resume_checkpoint.gliding -eq $landed -or $movement.resume_checkpoint.flying -or $movement.resume_checkpoint.falling -or
 $s.blocks.failure -or -not $s.blocks.cleanup_complete){throw 'Native Elytra save/collision cleanup differs.'}
$finalEyeHeight=if($landed){1.62}else{.4}
$pose=Get-Content -LiteralPath (Join-Path $saved 'gameplay-pose.json') -Raw|ConvertFrom-Json
if($pose.kind -cne 'minecome_gameplay_pose_v1' -or $pose.run -cne $s.run -or $pose.world_id -cne $s.world_id -or
 $pose.gliding -isnot [bool] -or $pose.gliding -eq $landed -or [Math]::Abs([double]$pose.eyeHeight-$finalEyeHeight) -gt .0001){throw 'Final Elytra pose publication differs.'}
if($native.result -cne 'passed' -or -not $native.normal_client_exit -or $hostProof.Failure -or -not $hostProof.ResourcesClosed -or
 $hostProof.Terminal.result -cne 'explicit_stop' -or $hostProof.Terminal.active -or -not $hostProof.Terminal.timers_cancelled -or
 -not $hostProof.Terminal.camera_override_changed -or -not $hostProof.Terminal.camera_restored -or -not $hostProof.Terminal.body_restore_dispatched -or
 $hostProof.Terminal.body_hidden -or $hostProof.ViewCount -lt 5 -or $hostProof.Terminal.applied_seq -le 1 -or $hostProof.Terminal.writes -lt 1){throw 'Native Elytra camera/movement/cleanup proof incomplete.'}
$view=$hostProof.LastView
# The standing camera returns to the native head, including its idle offset.
$eyeTolerance=if($landed){.20}else{.0001}
$observedEye=$view.eye.z-$view.player.z
if($view.run -cne $s.run -or $view.event -cne 'view' -or $view.result -cne 'sampled' -or -not $view.camera_basis_valid -or
 $view.perspective -ne 0 -or [Math]::Abs($observedEye-$finalEyeHeight) -gt $eyeTolerance -or
 [Math]::Abs($view.eye.x-$view.player.x) -gt $eyeTolerance -or [Math]::Abs($view.eye.y-$view.player.y) -gt $eyeTolerance -or
 [Math]::Abs($view.camera.z-$view.eye.z) -gt .03 -or [Math]::Abs($view.camera.x-$view.eye.x) -gt .03 -or [Math]::Abs($view.camera.y-$view.eye.y) -gt .03){throw 'Native readback did not acknowledge the Minecraft final eye.'}
$start=[long]$f.native_elytra_started_utc_ms;$end=[long]$f.native_elytra_completed_utc_ms
if($start -le 0 -or $end-$start -lt 11000 -or $end-$start -gt 120000){throw 'Native Elytra dwell is missing or outside its bounded duration.'}
$isOffhand=$native.PSObject.Properties['offhand_elytra'] -and $native.offhand_elytra
if(!$VerifyEvidenceDirectory -and $isOffhand -ne [bool]$OffhandElytra){throw 'Unexpected rocket hand selection.'}
if($ScriptedWorld -or $isOffhand -or $f.rocket_boost_verified){
    $expectedHand=if($isOffhand){'OFF_HAND'}else{'MAIN_HAND'}
    $use=$s.blocks.rocket_use
    if(!$VerifyEvidenceDirectory -or $isOffhand -or $f.PSObject.Properties['rocket_swing_frames']){
       if(!$s.hands_enabled -or $f.rocket_swing_hand -cne $expectedHand -or $f.rocket_swing_frames -lt 1 -or
          $f.rocket_swing_frames -gt $s.hand_render_passes -or $f.rocket_swing_progress -le 0 -or $f.rocket_swing_progress -ge 1 -or
          $use.offhand_uses -ne [int]$isOffhand){
           throw 'Live Elytra boost did not animate the held rocket in the correct first-person hand pass.'
       }
    }
    $before=$f.points.native_resumed
    $after=$f.points.native_after_boost
    $travel=[math]::Sqrt([math]::Pow($after.x-$before.x,2)+[math]::Pow($after.z-$before.z,2))
    if(!$f.rocket_boost_verified -or !$f.points.rocket_boost.gliding -or !$after.gliding -or $after.flying -or
       $use.attempts -ne 1 -or $use.accepted -ne 1 -or $use.rejected -or $use.direct_velocity_or_stack_writes -or !$use.controls_released -or
       $before.rockets -ne 3 -or $after.rockets -ne 2 -or $after.rocket_uses -ne ($before.rocket_uses+1) -or
       $use.server_count -ne 2 -or $use.server_uses -ne $after.rocket_uses -or $travel -lt 9){throw 'Native Elytra boost lacks vanilla use, consumption or travel.'}
}
$shift=0
if($isOffhand){
 if($s.scripted_world -or !$s.new_world -or !$s.input_armed_seen -or
    '/item replace entity @s weapon.mainhand with minecraft:iron_sword' -cnotin @($f.submitted_commands) -or
    '/item replace entity @s weapon.offhand with minecraft:firework_rocket 3' -cnotin @($f.submitted_commands)){
    throw 'Expected a new composited flight with a sword in the main hand and three offhand rockets.'
 }
 $audio=$s.audio
 if(!$audio.effects_enabled -or $audio.elytra_loops_submitted -lt 1 -or $audio.firework_launches_submitted -ne 1 -or
    $audio.sources_submitted.music -or $audio.sources_submitted.record -or $audio.listener_silent){
    throw 'Expected vanilla glide audio and one firework launch on the active effects channel.'
 }
 $visible=@($f.rocket_pixels|Where-Object red_pixels -ge 32)
 $rest=@($visible|Where-Object phase -ceq 'before'|Select-Object -Last 1)
 $swing=@($visible|Where-Object {$_.phase -ceq 'swing' -and $_.progress -gt 0 -and $_.progress -lt 1})
 $return=@($visible|Where-Object phase -ceq 'after'|Select-Object -Last 1)
 if(!$rest.Count -or !$swing.Count -or !$return.Count){throw 'Missing visible offhand rocket samples before, during or after the swing.'}
 $a=$rest[0];$z=$return[0]
 foreach($mid in $swing){
    if($a.frame -ge $mid.frame -or $mid.frame -ge $z.frame -or $mid.left -ne $a.left -or $z.left -ne $a.left -or
       $a.width -ne $mid.width -or $a.width -ne $z.width -or $a.height -ne $mid.height -or $a.height -ne $z.height){
       throw 'Inconsistent rocket readback order or geometry.'
    }
    $out=[math]::Sqrt([math]::Pow($mid.x-$a.x,2)+[math]::Pow($mid.y-$a.y,2))
    $back=[math]::Sqrt([math]::Pow($mid.x-$z.x,2)+[math]::Pow($mid.y-$z.y,2))
    $shift=[math]::Max([double]$shift,[math]::Min($out,$back))
 }
 if($shift -lt .02*$a.height){throw 'Offhand rocket stayed still in the gameplay HUD layer.'}
}
$damage=$null
if($landed){
 if($movement.scenery_glide_samples -lt 1 -or $movement.scenery_samples -lt $movement.scenery_glide_samples -or
    $hostProof.Terrain.ScenerySamples -lt $movement.scenery_samples){
    throw 'Expected native scenery samples while gliding in the landing check.'
 }
 $touch=$f.points.landed
 if($touch.PSObject.Properties['last_damage']){
    $damage=$touch.last_damage
    if($damage.cause -cnotin @('fly_into_wall','fall') -or $damage.loss -le 0 -or
       $damage.tick -le $f.points.native_after_boost.server_tick -or $damage.tick -gt $touch.server_tick){
       throw 'Unexpected source or time for glide damage.'
    }
 }elseif($touch.health -lt $f.points.native_after_boost.health){
    throw 'A health loss at touchdown has no Minecraft damage source.'
 }
 if(!$isOffhand -or $f.gliding_save_verified -or !$s.native_perspective_connected -or
    $s.native_perspective_requested -ne 0 -or $s.native_perspective_last_acknowledged -ne 0 -or
    $pose.perspective_request -ne 0 -or $f.glide_frames -isnot [array] -or
    $f.glide_frames.Count -lt 2 -or $f.glide_frames.Count -gt 8 -or $s.player_render_frames -lt $f.glide_frames.Count){
    throw 'Landing requires an offhand boost and a third-person glide followed by the original view.'
 }
 $tick=$f.points.native_after_boost.server_tick;$id=0;$stamp=0
 foreach($a in $f.glide_frames){
    $gap=[Math]::Sqrt([Math]::Pow($a.eye.x-$a.camera.x,2)+[Math]::Pow($a.eye.y-$a.camera.y,2)+[Math]::Pow($a.eye.z-$a.camera.z,2))
    if($a.server_tick -le $tick -or $a.server_tick -ge $touch.server_tick -or $a.frame -le $id -or $a.native_utc_ms -lt $start -or $a.captured_utc_ms -gt $end -or
       $a.captured_utc_ms -le $stamp -or $a.captured_utc_ms-$a.native_utc_ms -gt 250 -or $a.native_utc_ms-$a.captured_utc_ms -gt 50 -or
       [math]::Abs($a.eye_height-.4) -gt .001 -or $gap -lt .1 -or $gap -gt 5 -or $a.world_pixels -lt 64){
       throw 'Missing fresh and distinct third-person views of the glider.'
    }
    $id=$a.frame;$tick=$a.server_tick;$stamp=$a.captured_utc_ms
 }
 foreach($name in @('landed','native_front','native_step_start','walked_after_landing')){
    $p=$f.points.$name
    if($p.grounded -isnot [bool] -or !$p.grounded -or $p.gliding -or $p.flying -or !$p.sword -or
       $p.health -le 0 -or $p.rockets -ne 2 -or $p.rocket_uses -ne $f.points.rocket_boost.rocket_uses -or
       [math]::Abs($p.eye_height-1.62) -gt .001){throw "Grounded player state differs at $name."}
 }
 $stand=$f.points.native_step_start;$walk=$f.points.walked_after_landing
 $stride=[math]::Sqrt([math]::Pow($stand.x-$walk.x,2)+[math]::Pow($stand.z-$walk.z,2))
 if($stride -lt .08 -or $stride -gt 2 -or [math]::Abs($walk.x-$movement.resume_checkpoint.x) -gt .1 -or
    [math]::Abs($walk.z-$movement.resume_checkpoint.z) -gt .1 -or [math]::Abs($walk.y-$movement.resume_checkpoint.y) -gt .1){
    throw 'Expected a short step from rest and a grounded save beside the player.'
 }
}
if($native.PSObject.Properties['scripted_world'] -and $native.scripted_world){
 if(!$s.scripted_world -or !$s.new_world -or $s.input_connected -or $s.input_armed_seen -or
    $s.input_events_applied -ne 0 -or (Test-Path -LiteralPath (Join-Path $saved 'arm.ini'))){
     throw 'Expected a new scripted world without native input.'
 }
 Write-Output "KCD_ELYTRA_SCRIPTED_PASS evidence=$saved input=false composition_unverified=true boost=$($f.rocket_boost_verified)"
 return
}
$nativeLog=Join-Path $saved 'native-hud.log'
$days=@([DateTimeOffset]::FromUnixTimeMilliseconds($start).LocalDateTime.Date,[DateTimeOffset]::FromUnixTimeMilliseconds($end).LocalDateTime.Date)|Select-Object -Unique
$depthSamples=@(foreach($line in [IO.File]::ReadLines($nativeLog)){
 if($line -match '^(\d{2}:\d{2}:\d{2}:\d{3}).*\[MineComeHudInput\] (\{.*\})$'){
  $time=$Matches[1];$record=$Matches[2]|ConvertFrom-Json
  if($record.PSObject.Properties['event'] -and $record.event -ceq 'host_depth' -and $record.run -ceq $s.run){
   $clock=[DateTime]::ParseExact($time,'HH:mm:ss:fff',[Globalization.CultureInfo]::InvariantCulture).TimeOfDay
   foreach($day in $days){
    $utc=[TimeZoneInfo]::ConvertTimeToUtc([DateTime]::SpecifyKind($day.Add($clock),[DateTimeKind]::Unspecified),[TimeZoneInfo]::Local)
    $ms=[DateTimeOffset]::new($utc).ToUnixTimeMilliseconds()
    if($ms -ge $start -and $ms -le $end){[pscustomobject]@{utc_ms=$ms;composited=[long]$record.composited;reprojected=[long]$record.reprojected;considered=[long]$record.considered};break}
   }
  }
 }
})
if($depthSamples.Count -lt 2){throw 'Missing two native world-pass samples during the Elytra/inventory window.'}
for($i=1;$i -lt $depthSamples.Count;$i++){
 if($depthSamples[$i].utc_ms -lt $depthSamples[$i-1].utc_ms -or $depthSamples[$i].composited -lt $depthSamples[$i-1].composited -or $depthSamples[$i].reprojected -lt $depthSamples[$i-1].reprojected){throw 'Native compositor samples regressed.'}
}
$composited=$depthSamples[-1].composited-$depthSamples[0].composited
$reprojected=$depthSamples[-1].reprojected-$depthSamples[0].reprojected
if($composited -lt 1 -or $reprojected -lt 1){throw 'Native world composition did not advance during Elytra/inventory.'}
[ordered]@{schema=1;kind='minecome_native_elytra_verification_v1';result='passed';run=$s.run;world_id=$s.world_id;
 actual_minecraft=$true;scripted_guest_input=$true;live_kcd_camera_acknowledged=$true;physical_native_keys_verified=$false;
 fixture_camera_writes_used=$false;ability_writes_used=$false;position_writes_used=$false;glide_flag_writes_used=$false;
 native_glide_eye_height=$(if(!$landed){$observedEye});native_final_eye_height=$observedEye;minecraft_glide_ticks=$f.glide_ticks;minecraft_glide_displacement=$displacement;
 inventory_hold_verified=$true;glide_resumed_verified=$true;gliding_checkpoint_saved=(!$landed);land_after_boost=$landed;third_person_glide_verified=$landed;steve_pose_visually_verified=$false;
 glide_bow_verified=$bow;longest_glide_segment=$(if($bow){$airShot.longest_glide_segment});
 launch_timing=$(if($bow -and $airShot.PSObject.Properties['sampled_launches']){$airShot.sampled_launches[0]});
 offhand_elytra=[bool]$isOffhand;rocket_motion_pixels=[math]::Round($shift,1);rocket_boost_verified=[bool]$f.rocket_boost_verified;
 landing_damage=$damage;post_landing_walk=$(if($landed){$stride});glide_scenery_samples=$(if($landed){$movement.scenery_glide_samples});
 native_composited_during_elytra=$composited;native_reprojected_during_elytra=$reprojected;native_depth_samples=$depthSamples;
 native_log_sha256=(Get-FileHash -LiteralPath $nativeLog).Hash.ToLowerInvariant();normal_client_exit=$native.normal_client_exit;
 camera_restored=$hostProof.Terminal.camera_restored;body_restored=$hostProof.Terminal.body_restore_dispatched}|
 ConvertTo-Json -Depth 8|Set-Content -LiteralPath (Join-Path $saved 'native-elytra-verification.json') -Encoding utf8NoBOM
Write-Output "NATIVE_ELYTRA_PASS evidence=$saved landed=$landed offhand=$isOffhand rocket_motion_pixels=$([math]::Round($shift,1))"
