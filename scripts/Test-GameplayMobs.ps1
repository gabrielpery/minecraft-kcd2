# Real Survival egg use, milking, persistence and melee against a vanilla animal.
[CmdletBinding()]
param([string]$JavaHome='C:/Program Files/Java/jdk-24',[string]$ReceiverPath)
. (Join-Path $PSScriptRoot 'powershell7.ps1')
if($PSVersionTable.PSVersion.Major -lt 7){$code=Invoke-MineComePowerShell7 -ScriptPath $PSCommandPath -BoundParameters $PSBoundParameters;if($code -ne 0){throw "Mob check failed: $code"};return}
$ErrorActionPreference='Stop';Set-StrictMode -Version Latest
$root=Split-Path -Parent $PSScriptRoot
. (Join-Path $PSScriptRoot 'HudGroundMovement.ps1')
function Assert-CowState($State,[string]$Id,[string]$Stock,[bool]$Damaged){
 if($State.mode -cne 'survival' -or $State.stock -cne $Stock -or $State.cow_id -cne $Id -or
    ($Damaged -and (!$State.hit_by_player -or !($State.health -gt 0 -and $State.health -lt 10) -or $State.sword_wear -ne 1)) -or
    (!$Damaged -and ($State.health -ne 10 -or !$State.grounded -or $State.sword_wear -ne 0 -or
       [Math]::Abs($State.cow_position.y-64) -gt .02))){
    throw "Cow identity, health, grounded status or stock differs at $Stock."
 }
}
$run=[guid]::NewGuid().ToString('N');$directory=Join-Path $root ('runtime/evidence/gameplay-mobs-'+[DateTime]::UtcNow.ToString('yyyyMMdd-HHmmss')+'-'+$run)
[void][IO.Directory]::CreateDirectory($directory)
$instance=Join-Path $directory 'instance';$patch=Join-Path $directory 'ground-patch.json'
$terrain=New-HudGroundMovementPatch $run -WideWalking
$terrain|ConvertTo-Json -Depth 12 -Compress|Set-Content -LiteralPath $patch -Encoding utf8NoBOM
$hash=(Get-FileHash -LiteralPath $patch).Hash.ToLowerInvariant();$proofs=[Collections.Generic.List[object]]::new();$passed=$false;$failure=$null
try{
 foreach($phase in @('mobs','mobs-resume')){
  $arguments=@{JavaHome=$JavaHome;InstanceDirectory=$instance;EvidenceDirectory=(Join-Path $directory $phase);FixturePhase=$phase;WorldBlocks=$true;GroundPatchFile=$patch}
  if($ReceiverPath){$arguments.ReceiverPath=$ReceiverPath}
  $result=@(& (Join-Path $PSScriptRoot 'Start-GameplayGuest.ps1') @arguments | ForEach-Object {if($_ -isnot [string] -and $_.PSObject.Properties['VerificationFile']){$_}else{Write-Host $_}})
  if($result.Count -ne 1){throw "Missing $phase result."}
  $v=Get-Content -LiteralPath $result[0].VerificationFile -Raw|ConvertFrom-Json
  $file=Join-Path $result[0].EvidenceDirectory 'gameplay-session.json';$s=Get-Content -LiteralPath $file -Raw|ConvertFrom-Json -Depth 30
  $f=$s.fixture;$m=$s.movement;$b=$s.blocks
  if($v.result -cne 'passed' -or -not $v.normal_client_exit -or -not $s.world_blocks_enabled -or
   $f.kind -cne 'minecome_gameplay_mobs_fixture_v1' -or $f.mode -cne $phase -or $f.result -cne 'passed' -or $f.failure -or
   -not $f.actual_minecraft -or -not $f.standalone_scripted -or $f.native_input_verified -or $f.live_kcd_verified -or $f.position_writes_used -or
   $f.world_id -cne $s.world_id -or $s.kcd_movement_connected -or $s.host_command_typing_verified){throw "Mob verification scope differs: $phase"}
  if($m.failure -or -not $m.cleanup_complete -or -not $m.controls_released -or -not $m.terrain_cells_valid -or
   $m.patch_run -cne $run -or $m.patch_sha256 -cne $hash -or (Get-FileHash -LiteralPath $patch).Hash.ToLowerInvariant() -cne $hash -or
   $b.failure -or $b.pending -or -not $b.cleanup_complete -or -not $b.controls_released){throw 'Mob terrain/block cleanup differs.'}
  if($s.stop_reason -cne 'mobs_fixture_complete' -or $b.owned_count -ne 0 -or $b.places -ne 0 -or
     $b.breaks -ne 0 -or $b.rejections -ne 0 -or $b.mob_refusals -ne 0 -or !$f.render_pixels_verified -or
     $f.direct_command_api_used -or $f.direct_world_inventory_entity_writes -or !$f.cow_id -or
     [guid]::Parse($f.cow_id) -eq [guid]::Empty){throw "Unexpected mob scope or action in $phase."}
  if($phase -ceq 'mobs'){
   $commands=@('/gamemode survival','/item replace entity @s hotbar.0 with minecraft:cow_spawn_egg',
        '/item replace entity @s hotbar.1 with minecraft:bucket','/item replace entity @s hotbar.2 with minecraft:diamond_sword[minecraft:enchantments={levels:{"minecraft:fire_aspect":1}}]')
   if(!$s.new_world -or $f.resume_verified -or $b.egg_uses -ne 1 -or $b.mob_interactions -ne 1 -or $b.mob_attacks -ne 0 -or
      ($f.submitted_commands -join '|') -cne ($commands -join '|')){throw 'Egg, bucket or setup command differs.'}
   Assert-CowState $f.spawned $f.cow_id 'HATCHED' $false
   Assert-CowState $f.milked $f.cow_id 'MILK' $false
   Assert-CowState $f.final_state $f.cow_id 'MILK' $false
   $stages=@('milked')
  }else{
   $first=$proofs[0].session
   if($s.new_world -or !$f.resume_verified -or !$m.resume_position_restored -or $s.world_id -cne $first.world_id -or
      $f.player_id -cne $first.fixture.player_id -or $f.cow_id -cne $first.fixture.cow_id -or
      $b.egg_uses -ne 0 -or $b.mob_interactions -ne 0 -or $b.mob_attacks -ne 1 -or
      $f.submitted_commands.Count -ne 0){throw 'Reopened save, cow or sword attack differs.'}
   Assert-CowState $f.reopened $f.cow_id 'MILK' $false
   Assert-CowState $f.damaged $f.cow_id 'USED' $true
   Assert-CowState $f.final_state $f.cow_id 'USED' $true
   $stages=@('resumed','impact')
  }
  if(($f.images.stage -join '|') -cne ($stages -join '|')){throw "Missing cow frame in $phase."}
  foreach($capture in $f.images){
   $stage=$capture.stage;$meta=$capture.metadata
   $health=if($stage -ceq 'impact'){$f.damaged.health}else{10}
   $actors=@($meta.world_mob_details|Where-Object {$_.id -ceq $f.cow_id -and $_.type -ceq 'minecraft:cow' -and $_.health -eq $health})
   if($actors.Count -ne 1 -or $actors[0].burning -ne ($stage -ceq 'impact') -or $meta.world_mobs -lt 1 -or $meta.world_id -cne $s.world_id -or
      $meta.mob_fixture_stage -cne $stage -or $meta.screen_kind -cne 'none' -or $meta.screen -ne 0 -or
      $meta.rendered_world_blocks -ne 0 -or $meta.frame_format -ne 2 -or $capture.hud_pixels -lt 1000 -or
      !$capture.depth_finite_unit_range -or $capture.world_with_depth_pixels -lt 100 -or
      $capture.world_with_depth_pixels -gt $capture.world_pixels -or $capture.file -cne "mobs-$stage.png" -or
      (Get-FileHash -LiteralPath (Join-Path $result[0].EvidenceDirectory $capture.file)).Hash.ToLowerInvariant() -cne $capture.sha256){
      throw "Cow rendering, identity, layers or depth differs in $stage."
   }
   if($stage -ceq 'impact' -and ($meta.sweep_particles -lt 1 -or $meta.hit_particles -lt 1 -or
      $meta.captured_utc_ms -le $f.images[0].metadata.captured_utc_ms -or $f.damaged.tick -le $f.reopened.tick -or
      $f.reopened.health-$f.damaged.health -le 2 -or $f.final_state.health -ne $f.damaged.health)){
      throw 'Missing sword sweep and damage indicators on the wounded cow.'
   }
  }
  $proofs.Add([pscustomobject]@{phase=$phase;directory=$result[0].EvidenceDirectory;session_sha256=(Get-FileHash -LiteralPath $file).Hash.ToLowerInvariant();session=$s})
 }
 $passed=$true
}catch{$failure=$_.Exception.Message;throw}
finally{[ordered]@{schema=1;kind='minecome_gameplay_mobs_verification_v1';run=$run;result=$(if($passed){'passed'}else{'failed'});failure=$failure;actual_minecraft=$true;scripted_guest_input=$true;native_input_verified=$false;kcd_connected=$false;instance=$instance;patch_sha256=$hash;launches=$proofs.ToArray()}|ConvertTo-Json -Depth 30|Set-Content -LiteralPath (Join-Path $directory 'verification.json') -Encoding utf8NoBOM}
Write-Output "GAMEPLAY_MOBS_PASS evidence=$directory"
