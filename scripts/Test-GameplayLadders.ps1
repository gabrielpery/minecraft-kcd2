# Real Survival ladder placement, climbing, sneak hold and descent.
[CmdletBinding()]
param([string]$JavaHome='C:/Program Files/Java/jdk-24',[string]$ReceiverPath)
. (Join-Path $PSScriptRoot 'powershell7.ps1')
if($PSVersionTable.PSVersion.Major -lt 7){$code=Invoke-MineComePowerShell7 -ScriptPath $PSCommandPath -BoundParameters $PSBoundParameters;if($code -ne 0){throw "Ladder walking check failed: $code"};return}
$ErrorActionPreference='Stop';Set-StrictMode -Version Latest
$root=Split-Path -Parent $PSScriptRoot
. (Join-Path $PSScriptRoot 'HudGroundMovement.ps1')
$run=[guid]::NewGuid().ToString('N');$directory=Join-Path $root ('runtime/evidence/gameplay-ladders-'+[DateTime]::UtcNow.ToString('yyyyMMdd-HHmmss')+'-'+$run)
[void][IO.Directory]::CreateDirectory($directory)
$instance=Join-Path $directory 'instance';$patch=Join-Path $directory 'ground-patch.json'
New-HudGroundMovementPatch $run -WideWalking|ConvertTo-Json -Depth 12 -Compress|Set-Content -LiteralPath $patch -Encoding utf8NoBOM
$patchHash=(Get-FileHash -LiteralPath $patch).Hash.ToLowerInvariant();$passed=$false;$failure=$null;$session=$null
try{
 $arguments=@{JavaHome=$JavaHome;InstanceDirectory=$instance;EvidenceDirectory=(Join-Path $directory 'shape-walking-ladder');FixturePhase='shape-walking-ladder';WorldBlocks=$true;Explore=$true;GroundPatchFile=$patch}
 if($ReceiverPath){$arguments.ReceiverPath=$ReceiverPath}
 $result=@(& (Join-Path $PSScriptRoot 'Start-GameplayGuest.ps1') @arguments | ForEach-Object {if($_ -isnot [string] -and $_.PSObject.Properties['VerificationFile']){$_}else{Write-Host $_}})
 if($result.Count -ne 1){throw 'Missing ladder result.'}
 $verification=Get-Content -LiteralPath $result[0].VerificationFile -Raw|ConvertFrom-Json
 if($verification.result -cne 'passed' -or -not $verification.normal_client_exit -or -not $verification.movement -or -not $verification.blocks){throw 'Ladder check did not save and close normally.'}
 $session=Get-Content -LiteralPath (Join-Path $result[0].EvidenceDirectory 'gameplay-session.json') -Raw|ConvertFrom-Json -Depth 24
 $f=$session.fixture;$m=$session.movement;$b=$session.blocks
 if($f.kind -cne 'minecome_gameplay_shape_walking_fixture_v1' -or $f.mode -cne 'shape-walking-ladder' -or $f.result -cne 'passed' -or $f.failure -or
  -not $f.actual_minecraft -or -not $f.standalone_scripted -or $f.native_input_verified -or $f.live_kcd_verified -or $f.direct_command_api_used -or
  $f.position_writes_used -or $f.velocity_writes_used -or $f.block_state_writes_used -or $session.kcd_movement_connected -or
  $f.world_id -cne $session.world_id -or -not $session.new_world -or -not $session.world_blocks_enabled){throw 'Ladder walking scope/identity differs.'}
 foreach($field in @('climb_verified','sneak_hold_verified','descent_verified')){
  if($f.$field -isnot [bool] -or -not $f.$field){throw "Missing actual movement proof: $field"}
 }
 if($m.failure -or $m.patch_run -cne $run -or $m.patch_sha256 -cne $patchHash -or $m.world_id -cne $session.world_id -or
  $m.client_walk -lt 1.9 -or $m.server_walk -lt 1.9 -or $m.client_queries -le 0 -or $m.server_queries -le 0 -or $m.pose_writes -le 0 -or
  -not $m.cleanup_complete -or -not $m.terrain_cells_valid -or -not $m.controls_released -or -not $m.client_collision_released -or -not $m.server_collision_released -or
  $b.failure -or $b.pending -or -not $b.cleanup_complete -or -not $b.controls_released -or $b.minecraft_blocks_removed_on_stop -ne 0 -or $b.persisted_revision -ne $b.revision -or
  $b.owned_count -ne 4 -or $b.places -ne 4 -or $b.breaks -ne 0 -or $session.world_block_render_frames -le 0 -or $session.terrain_depth_render_frames -le 0){throw 'Walking, render publication, ledger ownership or cleanup failed.'}
 if($f.ground_y -ne 64 -or ($f.positions.stage -join ',') -cne 'wall_ready,climbed,holding,held,descended'){throw 'Missing climb observations.'}
 foreach($point in $f.positions){
  $climbing=$point.stage -cin 'climbed','holding','held'
  $holding=$point.stage -cin 'holding','held'
  if(-not $point.survival){throw 'Changed game mode while climbing.'}
  foreach($endpoint in 'client','server'){
   $pos=$point.($endpoint+'_position')
   if($point.($endpoint+'_grounded') -ne (-not $climbing) -or $point.($endpoint+'_sneaking') -ne $holding){throw "Unexpected $endpoint pose at $($point.stage)."}
   if($climbing){
    if(-not $point.($endpoint+'_climbing') -or $pos.y -lt 65 -or $pos.y -ge 66 -or $pos.x -lt 2 -or $pos.x -ge 3 -or
       $pos.z -lt 0 -or $pos.z -ge 1){throw "Expected $endpoint on the upper ladder at $($point.stage)."}
   }elseif([Math]::Abs($pos.y-64) -gt .015 -or [Math]::Abs($point.($endpoint+'_support_y')-64) -gt .015){
    throw "Unexpected $endpoint ground at $($point.stage)."
   }
   if($point.stage -ceq 'held' -and [Math]::Abs($pos.y-$f.positions[2].($endpoint+'_position').y) -gt .015){throw "Sneaking did not hold $endpoint on the ladder."}
  }
 }
 $stone='/item replace entity @s hotbar.0 with minecraft:stone'
 $rung='/item replace entity @s hotbar.0 with minecraft:ladder'
 if(($f.submitted_commands -join '|') -cne (@('/gamemode survival',$stone,$stone,$rung,$rung) -join '|')){throw 'Unexpected commands during ladder setup.'}
 $passed=$true
}catch{$failure=$_.Exception.Message;throw}
finally{[ordered]@{schema=1;kind='minecome_gameplay_ladders_verification_v1';run=$run;result=$(if($passed){'passed'}else{'failed'});failure=$failure;
 actual_minecraft=$true;scripted_ui=$true;direct_command_api_used=$false;position_writes_used=$false;native_input_verified=$false;kcd_connected=$false;
 climbing_verified=$passed;instance=$instance;patch_sha256=$patchHash;session=$session}|ConvertTo-Json -Depth 24|Set-Content -LiteralPath (Join-Path $directory 'verification.json') -Encoding utf8NoBOM}
Write-Output "GAMEPLAY_LADDERS_PASS evidence=$directory"
