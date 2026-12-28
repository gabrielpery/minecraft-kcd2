# Spawn a vanilla pillager or skeleton. Verify its weapon draw, rendered arrow and actual Survival damage.
[CmdletBinding()]
param([string]$JavaHome='C:/Program Files/Java/jdk-24',[string]$ReceiverPath,[switch]$Skeleton)
. (Join-Path $PSScriptRoot 'powershell7.ps1')
if($PSVersionTable.PSVersion.Major -lt 7){$code=Invoke-MineComePowerShell7 -ScriptPath $PSCommandPath -BoundParameters $PSBoundParameters;if($code -ne 0){throw "Raid check failed: $code"};return}
$ErrorActionPreference='Stop';Set-StrictMode -Version Latest
$root=Split-Path -Parent $PSScriptRoot
. (Join-Path $PSScriptRoot 'HudGroundMovement.ps1')
$phase='mobs-raid';$mob='minecraft:pillager';$idField='pillager_id';$weapon='minecraft:crossbow';$prefix='gameplay-raid'
$commands=@('/gamemode survival','/item replace entity @s hotbar.0 with minecraft:pillager_spawn_egg')
if($Skeleton){
  $phase='mobs-skeleton';$mob='minecraft:skeleton';$idField='skeleton_id';$weapon='minecraft:bow';$prefix='gameplay-skeleton'
  $commands=@('/gamerule doDaylightCycle false','/time set night','/gamemode survival','/item replace entity @s hotbar.0 with minecraft:skeleton_spawn_egg')
}
$run=[guid]::NewGuid().ToString('N');$directory=Join-Path $root ("runtime/evidence/$prefix-"+[DateTime]::UtcNow.ToString('yyyyMMdd-HHmmss')+'-'+$run)
[void][IO.Directory]::CreateDirectory($directory)
$instance=Join-Path $directory 'instance';$patch=Join-Path $directory 'ground-patch.json'
$terrain=New-HudGroundMovementPatch $run -WideWalking
$terrain|ConvertTo-Json -Depth 12 -Compress|Set-Content -LiteralPath $patch -Encoding utf8NoBOM
$hash=(Get-FileHash -LiteralPath $patch).Hash.ToLowerInvariant();$proof=$null;$passed=$false;$failure=$null
try{
  $arguments=@{JavaHome=$JavaHome;InstanceDirectory=$instance;EvidenceDirectory=(Join-Path $directory $phase);FixturePhase=$phase;WorldBlocks=$true;GroundPatchFile=$patch}
  if($ReceiverPath){$arguments.ReceiverPath=$ReceiverPath}
  $result=@(& (Join-Path $PSScriptRoot 'Start-GameplayGuest.ps1') @arguments | ForEach-Object {if($_ -isnot [string] -and $_.PSObject.Properties['VerificationFile']){$_}else{Write-Host $_}})
  if($result.Count -ne 1){throw "Missing $phase result."}
  $v=Get-Content -LiteralPath $result[0].VerificationFile -Raw|ConvertFrom-Json
  $file=Join-Path $result[0].EvidenceDirectory 'gameplay-session.json';$s=Get-Content -LiteralPath $file -Raw|ConvertFrom-Json -Depth 30
  $f=$s.fixture;$m=$s.movement;$b=$s.blocks
  if($v.result -cne 'passed' -or -not $v.normal_client_exit -or -not $s.world_blocks_enabled -or
   $f.kind -cne 'minecome_gameplay_raid_fixture_v1' -or $f.mode -cne $phase -or $f.result -cne 'passed' -or $f.failure -or
   -not $f.actual_minecraft -or -not $f.standalone_scripted -or $f.native_input_verified -or $f.live_kcd_verified -or $f.position_writes_used -or
   $f.world_id -cne $s.world_id -or $s.kcd_movement_connected -or $s.host_command_typing_verified){throw "Raid verification scope differs: $phase"}
  if($m.failure -or -not $m.cleanup_complete -or -not $m.controls_released -or -not $m.terrain_cells_valid -or
   $m.patch_run -cne $run -or $m.patch_sha256 -cne $hash -or (Get-FileHash -LiteralPath $patch).Hash.ToLowerInvariant() -cne $hash -or
   $b.failure -or $b.pending -or -not $b.cleanup_complete -or -not $b.controls_released){throw 'Raid terrain/block cleanup differs.'}
  if(!$s.new_world -or $s.stop_reason -cne 'raid_fixture_complete' -or
     $b.owned_count -ne 0 -or $b.places -ne 0 -or $b.breaks -ne 0 -or $b.rejections -ne 0 -or
     $b.egg_uses -ne 1 -or $b.mob_interactions -ne 0 -or $b.mob_attacks -ne 0 -or $b.mob_refusals -ne 0 -or
     $f.direct_command_api_used -or $f.direct_world_inventory_entity_writes -or $f.movement_keys -ne 0 -or $f.forced_ai -or
     ($f.submitted_commands -join '|') -cne ($commands -join '|')){
     throw 'Unexpected raid setup, world or input.'
  }
  $id=$f.spawned.$idField;$arrow=$f.launch.arrow_id
  if($Skeleton -and (!$f.initial.fixed_night -or !$f.spawned.fixed_night -or !$f.charge.fixed_night -or
      !$f.hit.fixed_night -or $f.charge.draw_ticks -lt 1)){
    throw 'Skeleton needs a tracked bow draw and a fixed night through the hit.'
  }
  if([guid]::ParseExact($id,'D') -eq [guid]::Empty -or [guid]::ParseExact($arrow,'D') -eq [guid]::Empty -or
     [guid]::ParseExact($f.player_id,'D') -eq [guid]::Empty -or $id -ceq $arrow -or $f.player_id -cin $id,$arrow -or
     !$f.client_match -or !$f.initial.survival -or !$f.spawned.survival -or !$f.charge.survival -or !$f.hit.survival -or
     $f.initial.eggs -ne 1 -or $f.spawned.eggs -ne 0 -or $f.charge.eggs -ne 0 -or $f.hit.eggs -ne 0 -or
     $f.spawn_surface_y -ne 64 -or $f.charge.position.y -ne 64 -or !$f.charge.grounded -or
     !$f.charge.targeting -or !$f.charge.charging -or $f.charge.$idField -cne $id -or $f.drift_before_hit -gt .05){
     throw 'Missing consumed egg, grounded shooter or Survival targeting and charging evidence.'
  }
  $velocity=$f.launch.velocity
  $speed=[Math]::Sqrt($velocity.x*$velocity.x+$velocity.y*$velocity.y+$velocity.z*$velocity.z)
  if($f.shots -lt 1 -or $f.launch.owner -cne $id -or $f.launch.target -cne $f.player_id -or
     $f.launch.weapon -cne $weapon -or $speed -le 0 -or [Math]::Abs($speed-$f.launch.speed) -gt .0001 -or
     $f.launch.aim_alignment -le .8 -or $f.hit.$idField -cne $id -or $f.hit.attacker_id -cne $id -or
     $f.hit.arrow_id -cne $arrow -or $f.hit.source -cne 'arrow' -or $f.stage -cne 'hit' -or
     $f.initial.health -ne 20 -or $f.charge.health -ne 20 -or $f.hit.health -ge 20 -or $f.hit.health -le 0 -or
     $f.client_health -ge 20 -or $f.client_health -le 0 -or $f.spawned.tick -lt $f.initial.tick -or
     $f.charge.tick -lt $f.spawned.tick -or $f.launch.tick -le $f.charge.tick -or $f.hit.tick -le $f.launch.tick){
     throw 'Weapon launch, arrow ownership or subsequent player damage differs.'
  }
  foreach($stage in 'charge','flight'){
    $capture=$f.($stage+'_image');$meta=$capture.metadata
    $name=if($stage -ceq 'charge'){'raid-charge.png'}else{"raid-$arrow.png"}
    $actors=@($meta.world_mob_details|Where-Object {$_.id -ceq $id -and $_.type -ceq $mob -and $_.health -gt 0})
    if($actors.Count -ne 1 -or $meta.world_mobs -lt 1 -or $meta.world_id -cne $s.world_id -or
       $meta.raid_fixture_stage -cne $stage -or $meta.screen_kind -cne 'none' -or $meta.screen -ne 0 -or
       $meta.rendered_world_blocks -ne 0 -or $meta.frame_format -ne 2 -or $capture.hud_pixels -lt 1000 -or
       !$capture.depth_finite_unit_range -or $capture.world_with_depth_pixels -lt 100 -or
       $capture.world_with_depth_pixels -gt $capture.world_pixels -or $capture.file -cne $name -or
       (Get-FileHash -LiteralPath (Join-Path $result[0].EvidenceDirectory $name)).Hash.ToLowerInvariant() -cne $capture.sha256){
       throw "Raid $stage rendering, identity, layers or depth differs."
    }
  }
  $drawn=@($f.flight_image.metadata.projectiles|Where-Object {$_.id -ceq $arrow -and $_.owner -ceq $id -and $_.type -ceq 'minecraft:arrow'})
  if($drawn.Count -ne 1 -or $f.flight_image.metadata.projectile_render_count -lt 1 -or
     $f.flight_image.metadata.captured_utc_ms -le $f.charge_image.metadata.captured_utc_ms){
     throw 'The damaging arrow and its shooter were not rendered together after charging.'
  }
  $proof=[pscustomobject]@{phase=$phase;directory=$result[0].EvidenceDirectory;session_sha256=(Get-FileHash -LiteralPath $file).Hash.ToLowerInvariant();session=$s}
  $passed=$true
}catch{$failure=$_.Exception.Message;throw}
finally{
 [ordered]@{schema=1;kind='minecome_gameplay_raid_verification_v1';run=$run;result=$(if($passed){'passed'}else{'failed'});
    failure=$failure;actual_minecraft=$true;scripted_guest_input=$true;native_input_verified=$false;kcd_connected=$false;
    instance=$instance;patch_sha256=$hash;launch=$proof}|ConvertTo-Json -Depth 30|Set-Content -LiteralPath (Join-Path $directory 'verification.json') -Encoding utf8NoBOM
}
$label=if($Skeleton){'GAMEPLAY_SKELETON_PASS'}else{'GAMEPLAY_RAID_PASS'}
Write-Output "$label shots=$($f.shots) arrow=$arrow flight_ticks=$($f.hit.tick-$f.launch.tick) health=$($f.hit.health) evidence=$directory"
