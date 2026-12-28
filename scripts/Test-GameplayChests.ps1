# Double chest storage, lid obstruction, reload and Survival split.
[CmdletBinding()]
param([string]$JavaHome='C:/Program Files/Java/jdk-24',[string]$ReceiverPath)
. (Join-Path $PSScriptRoot 'powershell7.ps1')
if($PSVersionTable.PSVersion.Major -lt 7){$code=Invoke-MineComePowerShell7 -ScriptPath $PSCommandPath -BoundParameters $PSBoundParameters;if($code -ne 0){throw "Chest check failed: $code"};return}
$ErrorActionPreference='Stop';Set-StrictMode -Version Latest
$root=Split-Path -Parent $PSScriptRoot
. (Join-Path $PSScriptRoot 'HudGroundMovement.ps1')
function Assert-ChestState($State,[int]$Rows,[string]$DiamondHalf,[bool]$Split){
 $other=if($DiamondHalf -ceq 'north'){'south'}else{'north'}
 $gems=$State.$DiamondHalf;$stone=$State.$other
 if($State.mode -cne 'survival' -or $State.rows -ne $Rows -or (($State.handler -gt 0) -ne ($Rows -gt 0)) -or
    $State.cursor -ne 0 -or $State.covered -or $State.player_planks -lt 0 -or $State.dropped_planks -lt 0 -or
    $State.player_chests -lt 0 -or $State.dropped_chests -lt 0 -or $State.player_diamonds -lt 0 -or $State.dropped_diamonds -lt 0 -or
    $State.player_cobble -ne 0 -or $stone.cobble -ne 16 -or $stone.diamonds -ne 0 -or $gems.cobble -ne 0 -or
    ($State.player_planks+$State.dropped_planks) -ne 1 -or $State.dropped_cobble -ne 0){
    throw 'Chest, menu, player, cover or drop counts differ.'
 }
 if($Split){
  if($gems.type -cne 'AIR' -or $gems.diamonds -ne 0 -or $stone.type -cne 'SINGLE' -or $State.axe_damage -ne 2 -or
     ($State.player_chests+$State.dropped_chests) -ne 1 -or ($State.player_diamonds+$State.dropped_diamonds) -ne 7){throw 'The wrong half dropped or the remaining chest changed.'}
 }elseif($gems.diamonds -ne 7 -or $State.axe_damage -ne 1 -or ($State.player_chests+$State.dropped_chests) -ne 0 -or ($State.player_diamonds+$State.dropped_diamonds) -ne 0 -or
    ((@($gems.type,$stone.type)|Sort-Object) -join ',') -cne 'LEFT,RIGHT'){throw 'Unexpected double chest halves, contents or drops.'}
}
$run=[guid]::NewGuid().ToString('N');$directory=Join-Path $root ('runtime/evidence/gameplay-chests-'+[DateTime]::UtcNow.ToString('yyyyMMdd-HHmmss')+'-'+$run)
[void][IO.Directory]::CreateDirectory($directory)
$instance=Join-Path $directory 'instance';$patch=Join-Path $directory 'ground-patch.json'
$terrain=New-HudGroundMovementPatch $run -WideWalking
$terrain|ConvertTo-Json -Depth 12 -Compress|Set-Content -LiteralPath $patch -Encoding utf8NoBOM
$hash=(Get-FileHash -LiteralPath $patch).Hash.ToLowerInvariant();$proofs=[Collections.Generic.List[object]]::new();$passed=$false;$failure=$null
try{
 foreach($phase in @('chest','chest-resume')){
  $arguments=@{JavaHome=$JavaHome;InstanceDirectory=$instance;EvidenceDirectory=(Join-Path $directory $phase);FixturePhase=$phase;WorldBlocks=$true;GroundPatchFile=$patch}
  if($ReceiverPath){$arguments.ReceiverPath=$ReceiverPath}
  $result=@(& (Join-Path $PSScriptRoot 'Start-GameplayGuest.ps1') @arguments | ForEach-Object {if($_ -isnot [string] -and $_.PSObject.Properties['VerificationFile']){$_}else{Write-Host $_}})
  if($result.Count -ne 1){throw "Missing $phase result."}
  $v=Get-Content -LiteralPath $result[0].VerificationFile -Raw|ConvertFrom-Json
  $file=Join-Path $result[0].EvidenceDirectory 'gameplay-session.json';$s=Get-Content -LiteralPath $file -Raw|ConvertFrom-Json -Depth 30
  $f=$s.fixture;$m=$s.movement;$b=$s.blocks
  if($v.result -cne 'passed' -or -not $v.normal_client_exit -or -not $s.world_blocks_enabled -or
   $f.kind -cne 'minecome_gameplay_chest_fixture_v1' -or $f.mode -cne $phase -or $f.result -cne 'passed' -or $f.failure -or
   -not $f.actual_minecraft -or -not $f.standalone_scripted -or $f.native_input_verified -or $f.live_kcd_verified -or $f.position_writes_used -or
   $f.world_id -cne $s.world_id -or $s.kcd_movement_connected -or $s.host_command_typing_verified){throw "Chest verification scope differs: $phase"}
  if($m.failure -or -not $m.cleanup_complete -or -not $m.controls_released -or -not $m.terrain_cells_valid -or
   $m.patch_run -cne $run -or $m.patch_sha256 -cne $hash -or (Get-FileHash -LiteralPath $patch).Hash.ToLowerInvariant() -cne $hash -or
   $b.failure -or $b.pending -or -not $b.cleanup_complete -or -not $b.controls_released){throw 'Chest terrain/block cleanup differs.'}
  if($s.stop_reason -cne 'chest_fixture_complete' -or $b.double_chest_opens -ne 1 -or $b.breaks -ne 1 -or
     $b.survival_breaks -ne 1 -or !$f.inventory_suppression_verified -or !$f.render_pixels_verified -or
     $f.direct_command_api_used -or $f.direct_world_inventory_entity_writes -or
     $f.pointer.mouse_click_calls -ne $f.mouse_clicks -or $f.pointer.mouse_release_calls -ne $f.mouse_clicks){
     throw "Chest input, mining or capture verification failed in $phase."
  }
  if($phase -ceq 'chest'){
   $diamondHalf=if($f.stored.north.diamonds -eq 7){'north'}else{'south'}
   $commands=@('/gamemode survival','/item replace entity @s hotbar.0 with minecraft:chest 2',
    '/item replace entity @s hotbar.1 with minecraft:diamond 7','/item replace entity @s hotbar.2 with minecraft:cobblestone 16',
    '/item replace entity @s hotbar.3 with minecraft:iron_axe','/item replace entity @s hotbar.4 with minecraft:oak_planks')
   if(!$s.new_world -or $b.owned_count -ne 2 -or $b.places -ne 3 -or $b.chest_opens -ne 0 -or
      !$f.blocked_lid_verified -or $b.rejections -ne 1 -or $f.mouse_clicks -ne 4 -or
      ($f.submitted_commands -join '|') -cne ($commands -join '|')){throw 'Setup, pairing, blocked lid or storage clicks differ.'}
   Assert-ChestState $f.stored 6 $diamondHalf $false
   Assert-ChestState $f.final_state 0 $diamondHalf $false
   $names=@('single','paired','stored')
  }else{
   $first=$proofs[0].session
   if($s.new_world -or !$f.split_drops_observed -or !$f.resume_verified -or $s.world_id -cne $first.world_id -or $f.player_id -cne $first.fixture.player_id -or
      !$m.resume_position_restored -or $b.owned_count -ne 1 -or $b.places -ne 0 -or $b.chest_opens -ne 1 -or
      $b.rejections -ne 0 -or $f.mouse_clicks -ne 0 -or $f.submitted_commands.Count -ne 0 -or
      $f.reopened.north.type -cne $first.fixture.stored.north.type){throw 'The resumed world, player, chest or menu identity changed.'}
   Assert-ChestState $f.stored 0 $diamondHalf $false
   Assert-ChestState $f.reopened 6 $diamondHalf $false
   Assert-ChestState $f.split 0 $diamondHalf $true
   Assert-ChestState $f.remaining 3 $diamondHalf $true
   Assert-ChestState $f.final_state 0 $diamondHalf $true
   $names=@('resumed','split','remaining')
  }
  if(($f.images.stage -join '|') -cne ($names -join '|')){throw 'Chest capture stages incomplete.'}
  foreach($capture in $f.images){
   $meta=$capture.metadata;$name=$capture.stage;$menu=$name -in 'stored','resumed','remaining'
   $models=if($name -ceq 'paired'){2}else{1}
   if($capture.file -cne "chest-$name.png" -or $meta.world_id -cne $s.world_id -or $meta.chest_fixture_stage -cne $name -or
      (Get-FileHash -LiteralPath (Join-Path $result[0].EvidenceDirectory $capture.file)).Hash.ToLowerInvariant() -cne $capture.sha256 -or
      $meta.frame_format -ne 2 -or $capture.hud_pixels -lt 1000 -or
      ($menu -and ($meta.screen_kind -cne 'GenericContainerScreen' -or $meta.screen -ne 1 -or $meta.state -cne 'inventory')) -or
      (!$menu -and ($meta.screen_kind -cne 'none' -or $meta.screen -ne 0 -or $meta.rendered_world_blocks -ne $models -or
         !$capture.depth_finite_unit_range -or $capture.world_with_depth_pixels -lt 100 -or
         $capture.world_with_depth_pixels -gt $capture.world_pixels))){throw "Chest menu, rendered model or depth differs in $name."}
  }
  $proofs.Add([pscustomobject]@{phase=$phase;directory=$result[0].EvidenceDirectory;session_sha256=(Get-FileHash -LiteralPath $file).Hash.ToLowerInvariant();session=$s})
 }
 $passed=$true
}catch{$failure=$_.Exception.Message;throw}
finally{[ordered]@{schema=1;kind='minecome_gameplay_chest_verification_v1';run=$run;result=$(if($passed){'passed'}else{'failed'});failure=$failure;actual_minecraft=$true;scripted_guest_input=$true;native_input_verified=$false;kcd_connected=$false;instance=$instance;patch_sha256=$hash;launches=$proofs.ToArray()}|ConvertTo-Json -Depth 30|Set-Content -LiteralPath (Join-Path $directory 'verification.json') -Encoding utf8NoBOM}
Write-Output "GAMEPLAY_CHESTS_PASS evidence=$directory"
