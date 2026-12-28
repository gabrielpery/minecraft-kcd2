# A spawned vanilla husk must pursue and hit the actual Survival player on sampled terrain.
[CmdletBinding()]
param([string]$JavaHome='C:/Program Files/Java/jdk-24',[string]$ReceiverPath,[switch]$Slope)
. (Join-Path $PSScriptRoot 'powershell7.ps1')
if($PSVersionTable.PSVersion.Major -lt 7){$code=Invoke-MineComePowerShell7 -ScriptPath $PSCommandPath -BoundParameters $PSBoundParameters;if($code -ne 0){throw "Pursuit check failed: $code"};return}
$ErrorActionPreference='Stop';Set-StrictMode -Version Latest
$root=Split-Path -Parent $PSScriptRoot
. (Join-Path $PSScriptRoot 'HudGroundMovement.ps1')
$run=[guid]::NewGuid().ToString('N');$directory=Join-Path $root ('runtime/evidence/gameplay-pursuit-'+[DateTime]::UtcNow.ToString('yyyyMMdd-HHmmss')+'-'+$run)
[void][IO.Directory]::CreateDirectory($directory)
$instance=Join-Path $directory 'instance';$patch=Join-Path $directory 'ground-patch.json'
$terrain=New-HudGroundMovementPatch $run -WideWalking
if($Slope){
  # The spawn is 0.625 m up. Each step is within the vanilla step height and
  # the way down must cross a rounded path node without any real ground blocks.
  foreach($point in $terrain.points){$point.z=[double]$point.z+.25*[Math]::Max(0.0,[double]$point.x-$terrain.center.x-1.0)}
}
$terrain|ConvertTo-Json -Depth 12 -Compress|Set-Content -LiteralPath $patch -Encoding utf8NoBOM
$hash=(Get-FileHash -LiteralPath $patch).Hash.ToLowerInvariant();$proof=$null;$passed=$false;$failure=$null
try{
  $phase='mobs-pursuit'
  $arguments=@{JavaHome=$JavaHome;InstanceDirectory=$instance;EvidenceDirectory=(Join-Path $directory $phase);FixturePhase=$phase;WorldBlocks=$true;GroundPatchFile=$patch}
  if($ReceiverPath){$arguments.ReceiverPath=$ReceiverPath}
  $result=@(& (Join-Path $PSScriptRoot 'Start-GameplayGuest.ps1') @arguments | ForEach-Object {if($_ -isnot [string] -and $_.PSObject.Properties['VerificationFile']){$_}else{Write-Host $_}})
  if($result.Count -ne 1){throw "Missing $phase result."}
  $v=Get-Content -LiteralPath $result[0].VerificationFile -Raw|ConvertFrom-Json
  $file=Join-Path $result[0].EvidenceDirectory 'gameplay-session.json';$s=Get-Content -LiteralPath $file -Raw|ConvertFrom-Json -Depth 30
  $f=$s.fixture;$m=$s.movement;$b=$s.blocks
  if($v.result -cne 'passed' -or -not $v.normal_client_exit -or -not $s.world_blocks_enabled -or
   $f.kind -cne 'minecome_gameplay_pursuit_fixture_v1' -or $f.mode -cne $phase -or $f.result -cne 'passed' -or $f.failure -or
   -not $f.actual_minecraft -or -not $f.standalone_scripted -or $f.native_input_verified -or $f.live_kcd_verified -or $f.position_writes_used -or
   $f.world_id -cne $s.world_id -or $s.kcd_movement_connected -or $s.host_command_typing_verified){throw "Pursuit verification scope differs: $phase"}
  if($m.failure -or -not $m.cleanup_complete -or -not $m.controls_released -or -not $m.terrain_cells_valid -or
   $m.patch_run -cne $run -or $m.patch_sha256 -cne $hash -or (Get-FileHash -LiteralPath $patch).Hash.ToLowerInvariant() -cne $hash -or
   $b.failure -or $b.pending -or -not $b.cleanup_complete -or -not $b.controls_released){throw 'Pursuit terrain/block cleanup differs.'}
  if(!$s.new_world -or $s.stop_reason -cne 'pursuit_fixture_complete' -or
     $b.owned_count -ne 0 -or $b.places -ne 0 -or $b.breaks -ne 0 -or $b.rejections -ne 0 -or
     $b.egg_uses -ne 1 -or $b.mob_interactions -ne 0 -or $b.mob_attacks -ne 0 -or $b.mob_refusals -ne 0 -or
     $f.direct_command_api_used -or $f.direct_world_inventory_entity_writes -or $f.movement_keys -ne 0 -or $f.forced_ai -or
     ($f.submitted_commands -join '|') -cne '/gamemode survival|/item replace entity @s hotbar.0 with minecraft:husk_spawn_egg'){
     throw 'Unexpected pursuit setup, world or input.'
  }
  $id=$f.spawned.husk_id
  if([guid]::Parse($id) -eq [guid]::Empty -or !$f.client_match -or !$f.target_seen -or !$f.grounded_seen -or
     !$f.initial.survival -or !$f.spawned.survival -or !$f.hit.survival -or $f.initial.eggs -ne 1 -or $f.hit.eggs -ne 0 -or
     $f.max_path_nodes -lt 2 -or $f.approach -lt 1 -or $f.drift_before_hit -gt .05 -or $f.hit.husk_id -cne $id -or $f.hit.attacker_id -cne $id -or
     !$f.hit.source -or $f.initial.health -ne 20 -or $f.hit.health -ge 20 -or $f.hit.health -le 0 -or
     $f.client_health -ge 20 -or $f.client_health -le 0 -or $f.hit.tick -le $f.spawned.tick){
     throw 'Insufficient pursuit or damage evidence.'
  }
  if(($Slope -and ($f.spawn_surface_y -ne 64.625 -or $f.grounded_descent -lt .25)) -or
    (!$Slope -and ($f.spawn_surface_y -ne 64 -or $f.grounded_descent -ne 0))){throw 'Pursuit did not cross the expected surface.'}
  $capture=$f.image;$meta=$capture.metadata
  $actors=@($meta.world_mob_details|Where-Object {$_.id -ceq $id -and $_.type -ceq 'minecraft:husk' -and $_.health -gt 0})
  if($actors.Count -ne 1 -or $meta.world_mobs -lt 1 -or $meta.world_id -cne $s.world_id -or
     $meta.pursuit_fixture_stage -cne 'pursuit' -or $meta.screen_kind -cne 'none' -or $meta.screen -ne 0 -or
     $meta.rendered_world_blocks -ne 0 -or $meta.frame_format -ne 2 -or $capture.hud_pixels -lt 1000 -or
     !$capture.depth_finite_unit_range -or $capture.world_with_depth_pixels -lt 100 -or
     $capture.world_with_depth_pixels -gt $capture.world_pixels -or $capture.file -cne 'pursuit.png' -or
     (Get-FileHash -LiteralPath (Join-Path $result[0].EvidenceDirectory $capture.file)).Hash.ToLowerInvariant() -cne $capture.sha256){
     throw 'Pursuit rendering, identity, layers or depth differs.'
  }
  $proof=[pscustomobject]@{phase=$phase;directory=$result[0].EvidenceDirectory;session_sha256=(Get-FileHash -LiteralPath $file).Hash.ToLowerInvariant();session=$s}
  $passed=$true
}catch{$failure=$_.Exception.Message;throw}
finally{
 [ordered]@{schema=1;kind='minecome_gameplay_pursuit_verification_v1';run=$run;result=$(if($passed){'passed'}else{'failed'});
    failure=$failure;actual_minecraft=$true;scripted_guest_input=$true;native_input_verified=$false;kcd_connected=$false;
    instance=$instance;patch_sha256=$hash;launch=$proof}|ConvertTo-Json -Depth 30|Set-Content -LiteralPath (Join-Path $directory 'verification.json') -Encoding utf8NoBOM
}
Write-Output "GAMEPLAY_PURSUIT_PASS descent=$($f.grounded_descent) approach=$($f.approach) path_nodes=$($f.max_path_nodes) health=$($f.hit.health) evidence=$directory"
