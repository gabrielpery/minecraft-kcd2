# Actual Minecraft, scripted standalone controls. Standard and -WorldBlocks check reload
# with two launches. -MeasureStarts uses one fresh world with the world layer enabled.
[CmdletBinding()]
param([string]$JavaHome='C:/Program Files/Java/jdk-24',[string]$ReceiverPath,[switch]$WorldBlocks,[switch]$MeasureStarts,[switch]$Slope)
. (Join-Path $PSScriptRoot 'powershell7.ps1')
if($PSVersionTable.PSVersion.Major -lt 7){
 $code=Invoke-MineComePowerShell7 -ScriptPath $PSCommandPath -BoundParameters $PSBoundParameters
 if($code -ne 0){throw "Gameplay movement failed: $code"};return
}
$ErrorActionPreference='Stop';Set-StrictMode -Version Latest
if($Slope -and $MeasureStarts){throw 'Use a separate flat run to time movement starts.'}
if($Slope){$WorldBlocks=$true}
$root=Split-Path -Parent $PSScriptRoot
. (Join-Path $PSScriptRoot 'HudGroundMovement.ps1')
$run=[guid]::NewGuid().ToString('N')
$directory=Join-Path $root ('runtime/evidence/gameplay-movement-'+[DateTime]::UtcNow.ToString('yyyyMMdd-HHmmss')+'-'+$run)
[void][IO.Directory]::CreateDirectory($directory)
$instance=Join-Path $directory 'instance'
$patchFile=Join-Path $directory 'ground-patch.json'
$ground=New-HudGroundMovementPatch $run -WideWalking
if($Slope){
 # Vary the support every metre, in both uphill and downhill directions.
 foreach($point in $ground.points){$point.z=56+($point.x-120)*.0625}
}
$ground|ConvertTo-Json -Depth 12 -Compress|Set-Content -LiteralPath $patchFile -Encoding utf8NoBOM
$patchHash=(Get-FileHash -LiteralPath $patchFile).Hash.ToLowerInvariant()
$proofs=[Collections.Generic.List[object]]::new();$passed=$false;$failure=$null
function Get-GameplayPositionDistance($A,$B){
 return [Math]::Sqrt([Math]::Pow([double]$A.x-[double]$B.x,2)+[Math]::Pow([double]$A.y-[double]$B.y,2)+[Math]::Pow([double]$A.z-[double]$B.z,2))
}
try{
 $phases=if($MeasureStarts){$WorldBlocks=$true;@('walking-starts')}else{@('walking','walking-resume')}
 foreach($phase in $phases){
  if((Get-FileHash -LiteralPath $patchFile).Hash.ToLowerInvariant() -cne $patchHash){throw 'Terrain bytes changed between launches.'}
  $arguments=@{JavaHome=$JavaHome;InstanceDirectory=$instance;EvidenceDirectory=(Join-Path $directory $phase);FixturePhase=$phase;Movement=$true;GroundPatchFile=$patchFile}
  if($WorldBlocks){$arguments.WorldBlocks=$true}
  if($ReceiverPath){$arguments.ReceiverPath=$ReceiverPath}
  $result=@(& (Join-Path $PSScriptRoot 'Start-GameplayGuest.ps1') @arguments | ForEach-Object {
   if($_ -isnot [string] -and $_.PSObject.Properties['VerificationFile']){$_}else{Write-Host $_}
  })
  if($result.Count -ne 1){throw "Missing $phase session result."}
  $verification=Get-Content -LiteralPath $result[0].VerificationFile -Raw|ConvertFrom-Json
  if($verification.result -cne 'passed' -or -not $verification.normal_client_exit -or -not $verification.movement){throw "Unverified movement save/shutdown for $phase."}
  $sessionFile=Join-Path $result[0].EvidenceDirectory 'gameplay-session.json'
  $session=Get-Content -LiteralPath $sessionFile -Raw|ConvertFrom-Json -Depth 24
  $fixture=$session.fixture;$movement=$session.movement
  if($fixture.kind -cne 'minecome_gameplay_movement_fixture_v1' -or $fixture.mode -cne $phase -or $fixture.result -cne 'passed' -or
   -not $fixture.standalone_scripted -or $fixture.native_input_verified -or $fixture.live_kcd_verified -or
   $session.kcd_movement_connected -or $session.host_command_typing_verified -or $session.save -cne 'MineCome-Gameplay'){
   throw 'Movement fixture identity or verified scope differs.'
  }
  if($movement.patch_run -cne $run -or $movement.patch_sha256 -cne $patchHash -or $movement.world_id -cne $session.world_id -or
   $movement.failure -or $movement.client_walk -lt .15 -or $movement.server_walk -lt .15 -or
   $movement.client_queries -le 0 -or $movement.server_queries -le 0 -or $movement.pose_writes -le 0 -or
   -not $movement.resume_checkpoint_present -or -not $movement.cleanup_complete -or -not $movement.ground_cells_air -or $movement.blocks_written -ne 0){
   throw 'Actual client/server walking, ephemeral collision, pose publication or saved checkpoint proof failed.'
  }
  if((Get-GameplayPositionDistance $movement.resume_checkpoint $movement.server_position) -gt .04){throw 'Saved checkpoint does not match the final stable server position.'}
  if($MeasureStarts){
   if(!$session.new_world -or !$movement.first_attachment -or $movement.boundary_pauses -ne 0 -or
      $movement.source_pauses -ne 0){throw 'Timing requires steady ground and fresh motion.'}
   $advances=$movement.client_early_ticks
   $lead=$movement.client_total_advance_ms
   $peak=$movement.client_max_advance_ms
   if($advances -lt 0 -or $advances -gt 48 -or $peak -lt 0 -or $peak -gt 31.25 -or
      $lead -lt $peak -or $lead -gt $peak*$advances -or
      $movement.client_advance_pending -or $movement.server_grounded_starts -ne 48){
    throw 'An early tick exceeded its allowance, remained outstanding, or failed to reach the server.'
   }
   # Use the actual hidden-window limiter in this probe. It must not
   # remain in a burst beyond eight frames per fresh movement edge.
   $frames=$movement.client_start_frames
   $wakes=$session.shorter_start_waits
   if($frames -lt 0 -or $frames -gt 8*48 -or $wakes -lt 0 -or $wakes -gt 48 -or $wakes -gt $frames -or
      ($session.owned_window_hidden -and (!$frames -or !$wakes))){
    throw "Missing or unbounded hidden start pacing: $frames frames, $wakes shorter waits."
   }
   Write-Output "GUEST_STEP_CLOCK advanced=$advances total_ms=$lead max_ms=$peak repaid=True start_frames=$frames wakes=$wakes"
   $timings=[ordered]@{queue=$movement.capture_to_dispatch;tick_wait=$movement.dispatch_to_direction_tick;
       direction=$movement.capture_to_direction_tick;client=$fixture.edge_to_client_motion;server=$movement.capture_to_server_start}
   foreach($entry in $timings.GetEnumerator()){
    $t=$entry.Value
    if($t.count -ne 48 -or $t.out_of_range -ne 0 -or $t.p50_ms -lt 0 -or $t.p95_ms -lt $t.p50_ms -or
       $t.max_ms -lt $t.p95_ms){throw "Incomplete start timing $($entry.Key): $($t|ConvertTo-Json -Compress)"}
    Write-Output "GUEST_START stage=$($entry.Key) count=$($t.count) p50_ms=$($t.p50_ms) p95_ms=$($t.p95_ms) max_ms=$($t.max_ms)"
   }
  }elseif($phase -ceq 'walking'){
   if(-not $session.new_world -or $fixture.elapsed_ms -lt 35000 -or -not $fixture.early_step_verified -or
    -not $fixture.late_step_verified -or -not $fixture.inventory_suppression_verified -or
    -not $fixture.walking_after_inventory_verified -or $fixture.idle_hotbar_ticks -lt 20 -or -not $movement.first_attachment -or
    (Get-GameplayPositionDistance $fixture.before_late $fixture.after_late) -lt .15){throw 'Sustained early/late walking and inventory isolation proof failed.'}
  }else{
   if($session.new_world -or $session.world_id -cne $proofs[0].session.world_id -or $session.run -ceq $proofs[0].session.run -or
    -not $fixture.resume_verified -or -not $fixture.late_step_verified -or $movement.first_attachment -or -not $movement.resume_position_restored -or
    (Get-GameplayPositionDistance $fixture.initial_position $proofs[0].session.movement.resume_checkpoint) -gt .04){throw 'Second launch did not resume the same world and saved location.'}
  }
  $poseFile=Join-Path $result[0].EvidenceDirectory 'gameplay-pose.json'
  if((Get-Item -LiteralPath $poseFile).Length -gt 4096){throw 'Latest-pose transport exceeded its constant-space bound.'}
  $pose=Get-Content -LiteralPath $poseFile -Raw|ConvertFrom-Json
  if($pose.schema -ne 1 -or $pose.kind -cne 'minecome_gameplay_pose_v1' -or $pose.run -cne $session.run -or
   $pose.world_id -cne $session.world_id -or $pose.patch_run -cne $run -or $pose.patch_sha256 -cne $patchHash -or $pose.seq -le 0){throw 'Latest-pose identity proof failed.'}
  $mapped=[pscustomobject]@{x=120+[double]$movement.server_position.x;y=2040-[double]$movement.server_position.z;z=56+[double]$movement.server_position.y-64}
  if((Get-GameplayPositionDistance $pose.position $mapped) -gt .04){throw 'Host pose does not match the authoritative Minecraft position transform.'}
  if($WorldBlocks){
   if($phase -ceq 'walking' -and $movement.boundary_pauses -ne 0){
    throw "Short walking route hit the terrain guard $($movement.boundary_pauses) times."
   }
   if(($phase -ceq 'walking' -and ($fixture.sustained_reversals -lt 5 -or $movement.server_walk_matches -lt 70 -or
      $fixture.first_tap_z -ge -.005 -or $fixture.reverse_tap_z -le .005)) -or
      -not $session.world_blocks_enabled -or $session.blocks.failure -or $session.blocks.pending -or
      -not $session.blocks.cleanup_complete -or $session.blocks.owned_count -ne 0 -or
      -not $pose.camera_collision.complete -or $pose.camera_collision.boxes -cne '' -or
      (!$MeasureStarts -and ($movement.server_walk_publications -lt 1 -or $movement.server_walk_matches -lt 1)) -or
      $movement.server_walk_matches -gt $movement.server_walk_publications -or
      $movement.server_walk_mean_lead_ms -lt 0 -or $movement.server_walk_mean_lead_ms -ge 60){
    throw "Missing accepted level steps or mismatched camera collision in $phase."
   }
   if($Slope -and $phase -ceq 'walking'){
    $sent=$movement.server_slope_publications;$matched=$movement.server_slope_matches
    $lead=$movement.server_slope_mean_lead_ms
    if($matched -lt 5 -or $sent -lt $matched -or $sent -gt $movement.server_walk_publications -or
       $matched -gt $movement.server_walk_matches -or $lead -lt 0 -or $lead -ge 60){
     throw "Missing supported steps over captured rises (sent=$sent matched=$matched lead=$lead)."
    }
    Write-Output "WALK_SLOPE sent=$sent matched=$matched mean_lead_ms=$lead"
   }
   if($movement.server_grounded_starts -gt $movement.server_start_publications -or
      ($MeasureStarts -and $movement.server_grounded_starts -lt 1)){
       throw 'Invalid grounded first-step count.'
   }
   if(!$Slope -and $movement.server_slope_publications -ne 0){throw 'Flat terrain reported an early height change.'}
   Write-Output "WALK_PACKETS phase=$phase starts=$($movement.server_start_publications) grounded=$($movement.server_grounded_starts) sent=$($movement.server_walk_publications) matched=$($movement.server_walk_matches) mean_lead_ms=$($movement.server_walk_mean_lead_ms)"
  }
  $proofs.Add([pscustomobject]@{phase=$phase;directory=$result[0].EvidenceDirectory;session_sha256=(Get-FileHash -LiteralPath $sessionFile).Hash.ToLowerInvariant();session=$session;pose=$pose})
 }
 $passed=$true
}catch{$failure=$_.Exception.Message;throw}
finally{
 [ordered]@{schema=1;kind='minecome_gameplay_movement_verification_v1';run=$run;result=$(if($passed){'passed'}else{'failed'});failure=$failure;
  actual_minecraft=$true;slope=[bool]$Slope;kcd_connected=$false;native_input_verified=$false;host_command_typing_verified=$false;
  instance=$instance;patch_sha256=$patchHash;launches=$proofs.ToArray()}|
  ConvertTo-Json -Depth 24|Set-Content -LiteralPath (Join-Path $directory 'verification.json') -Encoding utf8NoBOM
}
Write-Output "GAMEPLAY_MOVEMENT_PASS evidence=$directory"
