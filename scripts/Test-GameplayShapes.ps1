# Real vanilla shaped blocks, neighbour updates, model pixels and saved-state continuation.
[CmdletBinding()]
param([switch]$Lights,[string]$JavaHome='C:/Program Files/Java/jdk-24',[string]$ReceiverPath,[switch]$Windows,[switch]$Materials)
. (Join-Path $PSScriptRoot 'powershell7.ps1')
if($PSVersionTable.PSVersion.Major -lt 7){$code=Invoke-MineComePowerShell7 -ScriptPath $PSCommandPath -BoundParameters $PSBoundParameters;if($code -ne 0){throw "Shape check failed: $code"};return}
$ErrorActionPreference='Stop';Set-StrictMode -Version Latest
$root=Split-Path -Parent $PSScriptRoot
. (Join-Path $PSScriptRoot 'HudGroundMovement.ps1')
if(([int]$Windows.IsPresent+[int]$Lights.IsPresent+[int]$Materials.IsPresent) -gt 1){throw 'Select at most one of -Lights, -Windows and -Materials.'}
$slabItem=if($Materials){'deepslate_tile_slab'}else{'oak_slab'}
$stairItem=if($Materials){'waxed_weathered_cut_copper_stairs'}else{'oak_stairs'}
$name=if($Materials){'shapes-materials'}elseif($Windows){'shapes-windows'}elseif($Lights){'shapes-lights'}else{'shapes'}
$run=[guid]::NewGuid().ToString('N');$directory=Join-Path $root ('runtime/evidence/gameplay-'+$name+'-'+[DateTime]::UtcNow.ToString('yyyyMMdd-HHmmss')+'-'+$run)
[void][IO.Directory]::CreateDirectory($directory)
$instance=Join-Path $directory 'instance';$patch=Join-Path $directory 'ground-patch.json'
$terrain=New-HudGroundMovementPatch $run -WideWalking
# Fractional plateau away from the established A/B/C/D shape scene. The
# surrounding half-height ring keeps every neighboring sample delta <=0.3m.
foreach($point in $terrain.points){
 if($point.x -ge 118 -and $point.x -le 119 -and $point.y -ge 2037 -and $point.y -le 2038){$point.z=56.6}
 elseif($point.x -ge 117 -and $point.x -le 120 -and $point.y -ge 2036 -and $point.y -le 2039){$point.z=56.3}
}
$terrain|ConvertTo-Json -Depth 12 -Compress|Set-Content -LiteralPath $patch -Encoding utf8NoBOM
$patchHash=(Get-FileHash -LiteralPath $patch).Hash.ToLowerInvariant();$passed=$false;$failure=$null;$proofs=[Collections.Generic.List[object]]::new()
try{
 foreach($phase in @($name,"$name-resume")){
  if((Get-FileHash -LiteralPath $patch).Hash.ToLowerInvariant() -cne $patchHash){throw 'Terrain bytes changed between launches.'}
  $arguments=@{JavaHome=$JavaHome;InstanceDirectory=$instance;EvidenceDirectory=(Join-Path $directory $phase);FixturePhase=$phase;WorldBlocks=$true;GroundPatchFile=$patch}
  if($ReceiverPath){$arguments.ReceiverPath=$ReceiverPath}
  $result=@(& (Join-Path $PSScriptRoot 'Start-GameplayGuest.ps1') @arguments | ForEach-Object {if($_ -isnot [string] -and $_.PSObject.Properties['VerificationFile']){$_}else{Write-Host $_}})
  if($result.Count -ne 1){throw "Missing $phase result."}
  $verification=Get-Content -LiteralPath $result[0].VerificationFile -Raw|ConvertFrom-Json
  if($verification.result -cne 'passed' -or -not $verification.normal_client_exit -or -not $verification.movement -or -not $verification.blocks){throw 'Shapes did not save and close normally.'}
  $session=Get-Content -LiteralPath (Join-Path $result[0].EvidenceDirectory 'gameplay-session.json') -Raw|ConvertFrom-Json -Depth 24
  $f=$session.fixture;$m=$session.movement;$b=$session.blocks
  if($f.kind -cne 'minecome_gameplay_shapes_fixture_v1' -or $f.mode -cne $phase -or $f.result -cne 'passed' -or $f.failure -or
   -not $f.actual_minecraft -or -not $f.standalone_scripted -or $f.native_input_verified -or $f.live_kcd_verified -or $f.direct_command_api_used -or $f.position_writes_used -or $f.walking_verified -or
   $f.world_id -cne $session.world_id -or $session.kcd_movement_connected -or -not $session.world_blocks_enabled -or -not $f.render_pixels_verified -or -not $f.shape_support_verified){throw 'Shape fixture state/scope differs.'}
  if($m.failure -or $m.patch_run -cne $run -or $m.patch_sha256 -cne $patchHash -or $m.world_id -cne $session.world_id -or
   -not $m.cleanup_complete -or -not $m.terrain_cells_valid -or -not $m.controls_released -or -not $m.client_collision_released -or -not $m.server_collision_released -or
   $b.failure -or $b.pending -or -not $b.cleanup_complete -or -not $b.controls_released -or $b.minecraft_blocks_removed_on_stop -ne 0 -or $b.persisted_revision -ne $b.revision){throw 'Shape/collision ownership or cleanup failed.'}
  if($Windows){
   $air='minecraft:air';$glass='minecraft:glass';$stone='minecraft:stone'
   $pane='minecraft:glass_pane[east=false,north=false,south=false,waterlogged=false,west=false]'
   $joined='minecraft:glass_pane[east=false,north=false,south=true,waterlogged=false,west=false]'
   $bars='minecraft:iron_bars[east=false,north=true,south=true,waterlogged=false,west=false]'
   if($b.rejections -ne 0 -or $session.stop_reason -cne 'shapes_fixture_complete'){throw 'Window action refused or incomplete.'}
   if($phase -ceq 'shapes-windows'){
    $names=@('empty','raised_slab','raised_mined','backing','window','pane','bars')
    $items=@('oak_slab','stone','glass','glass_pane','iron_bars')|ForEach-Object{"/item replace entity @s hotbar.0 with minecraft:$_"}
    if(-not $session.new_world -or $b.owned_count -ne 4 -or $b.places -ne 5 -or $b.breaks -ne 1 -or
       ($f.submitted_commands -join '|') -cne ($items -join '|') -or
       ($f.actual_states -join '|') -cne "$stone|$glass|$bars|$joined|$air" -or
       $f.shape_checks[4].cells[3].state -cne $pane -or $f.shape_checks[5].cells[3].state -cne $joined -or
       $f.shape_checks[5].cells[2].state -cne $bars -or $f.shape_checks[5].slot_zero -cne 'minecraft:iron_bars*1'){
     throw 'Glass, isolated pane, connected bars or saved item differs.'
    }
   }else{
    $names=@('resumed','disconnected','pane_mined','glass_only','cleared')
    if($session.new_world -or $session.world_id -cne $proofs[0].session.world_id -or
       $f.player_id -cne $proofs[0].session.fixture.player_id -or !$f.resume_verified -or !$m.resume_position_restored -or
       $f.submitted_commands.Count -ne 0 -or $b.owned_count -ne 0 -or $b.places -ne 0 -or $b.breaks -ne 4 -or
       $f.shape_checks[0].cells[3].state -cne $pane -or $f.shape_checks[0].cells[2].state -cne $air -or
       $f.shape_checks[2].cells[0].state -cne $air -or $f.shape_checks[2].cells[1].state -cne $glass -or
       $f.shape_checks[3].slot_zero -cne 'minecraft:iron_bars*1' -or
       ($f.actual_states -join '|') -cne "$air|$air|$air|$air|$air"){throw 'Window reload, disconnect or mining differs.'}
   }
   if(($f.shape_checks.stage -join '|') -cne ($names[1..($names.Count-1)] -join '|')){throw 'Missing window checks.'}
   foreach($proof in $f.shape_checks){
    if($proof.cells.Count -ne 5){throw 'Window scene cell count differs.'}
    foreach($cell in $proof.cells){
     $volume=switch -CaseSensitive ($cell.state){
      $glass{1};$stone{1};$air{0};$pane{4/256};$joined{18/256};$bars{32/256}
      'minecraft:oak_slab[type=bottom,waterlogged=false]'{0.5}
      default{throw "Unexpected window state $($cell.state)"}
     }
     if([Math]::Abs($cell.server_collision_volume-$volume) -gt 1e-8 -or [Math]::Abs($cell.collision_volume-$volume) -gt 1e-8){
      throw "Client or server window collision differs at $($proof.stage)."
     }
    }
   }
  }elseif($Lights){
   $air='minecraft:air';$lantern='minecraft:lantern[hanging=false,waterlogged=false]'
   $start=$phase -ceq 'shapes-lights'
   if($start){
    $names=@('empty','raised_torch','raised_mined','backing','ladder','ladder_mined','wall_torch','backing_mined','lantern')
    $items=@('torch','stone','ladder','soul_torch','lantern')|ForEach-Object{"/item replace entity @s hotbar.0 with minecraft:$_"}
    if(-not $session.new_world -or $b.owned_count -ne 1 -or $b.places -ne 5 -or $b.breaks -ne 3 -or
      ($f.submitted_commands -join '|') -cne ($items -join '|') -or
      ($f.actual_states -join '|') -cne "$air|$air|$air|$lantern|$air"){throw 'Light placement, support mining or save differs.'}
    $raised=$f.shape_checks[0]
    if([Math]::Abs($raised.host_ground_y-64.6) -gt .000001 -or $raised.placed_y -ne 65 -or -not $raised.heightfield_aim_checked){
     throw 'Raised torch placement did not use the fractional ground sample.'
    }
    $lamp=$f.shape_checks[7].cells[3];$wall=$f.shape_checks[5].cells[1]
    if($raised.cells[4].state -cne 'minecraft:torch' -or $raised.cells[4].luminance -ne 14 -or
       $f.shape_checks[3].cells[1].state -cne 'minecraft:ladder[facing=west,waterlogged=false]' -or
       $wall.state -cne 'minecraft:soul_wall_torch[facing=west]' -or $wall.luminance -ne 10 -or
       $f.shape_checks[6].cells[0].state -cne $air -or $f.shape_checks[6].cells[1].state -cne $air -or
       $lamp.state -cne $lantern -or $lamp.luminance -ne 15){throw 'Attached model, support removal or light state differs.'}
   }else{
    $names=@('resumed','cleared')
    if($session.new_world -or $session.world_id -cne $proofs[0].session.world_id -or $f.player_id -cne $proofs[0].session.fixture.player_id -or
       -not $f.resume_verified -or -not $m.resume_position_restored -or $b.owned_count -ne 0 -or $b.places -ne 0 -or $b.breaks -ne 1 -or
       ($f.actual_states -join '|') -cne "$air|$air|$air|$air|$air"){throw 'Saved lantern restoration/mining failed.'}
   }
   if(($f.shape_checks.stage -join '|') -cne ($names[1..($names.Count-1)] -join '|')){throw 'Missing light checks.'}
   foreach($proof in $f.shape_checks){
    if($proof.cells.Count -ne 5){throw 'Light scene cell count differs.'}
    foreach($cell in $proof.cells){
     if($cell.server_luminance -ne $cell.luminance -or [Math]::Abs($cell.server_collision_volume-$cell.collision_volume) -gt 1e-8){
      throw 'Client/server light or collision differs.'
     }
    }
   }
  }elseif($phase -ceq $name){
   $placed=@("minecraft:$slabItem[type=double,waterlogged=false]","minecraft:$slabItem[type=top,waterlogged=false]",
     "minecraft:$stairItem[facing=north,half=bottom,shape=straight,waterlogged=false]",'minecraft:air','minecraft:air')
   $commands=@($slabItem,$slabItem,$slabItem,$slabItem,$stairItem,$stairItem)|ForEach-Object {"/item replace entity @s hotbar.0 with minecraft:$_"}
   if(-not $session.new_world -or $b.owned_count -ne 3 -or $b.places -ne 6 -or $b.breaks -ne 2 -or
      ($f.actual_states -join '|') -cne ($placed -join '|')){throw 'Merged/top slabs and restored stair did not persist.'}
   $names=@('empty','raised_slab','raised_mined','bottom_slab','double_slab','top_slab','straight_stair','corner_stair','restored_stair')
   if(@($f.shape_checks).Count -ne 8 -or @($f.submitted_commands).Count -ne 6 -or
      ($f.submitted_commands -join '|') -cne ($commands -join '|')){throw 'Real chat/shape check sequence differs.'}
   $raised=@($f.shape_checks | Where-Object stage -CEQ raised_slab)
   if($raised.Count -ne 1 -or [Math]::Abs($raised[0].host_ground_y-64.6) -gt .000001 -or $raised[0].placed_y -ne 65 -or $raised[0].visible_top_y -ne 65.5 -or -not $raised[0].heightfield_aim_checked){throw 'Fractional native-ground placement and targeting regression was not covered.'}
  }else{
   if($session.new_world -or $session.world_id -cne $proofs[0].session.world_id -or $f.player_id -cne $proofs[0].session.fixture.player_id -or
    -not $f.resume_verified -or -not $m.resume_position_restored -or $b.owned_count -ne 0 -or $b.places -ne 0 -or $b.breaks -ne 3 -or
    ($f.actual_states -join '|') -cne 'minecraft:air|minecraft:air|minecraft:air|minecraft:air|minecraft:air'){throw 'Saved shape restoration/mining failed.'}
   $names=@('resumed','mined_stair','mined_top','cleared')
  }
  if(@($f.images).Count -ne $names.Count -or (@($f.images.stage) -join '|') -cne ($names -join '|')){throw 'Shape image set incomplete.'}
  foreach($capture in $f.images){
   $file=Join-Path $result[0].EvidenceDirectory $capture.file
   if($capture.file -cne ('shapes-'+$capture.stage+'.png') -or -not (Test-Path -LiteralPath $file -PathType Leaf) -or
    (Get-FileHash -LiteralPath $file).Hash.ToLowerInvariant() -cne $capture.sha256 -or $capture.metadata.world_id -cne $session.world_id -or
    $capture.metadata.world_blocks_fixture_stage -cne $capture.stage){throw 'Shape PNG bytes/identity differ.'}
   $count=if($Windows){
    switch($capture.stage){
     {$_ -cin @('empty','cleared','raised_mined')}{0;break}
     {$_ -cin @('backing','raised_slab','glass_only')}{1;break}
     {$_ -cin @('window','pane_mined')}{2;break}
     {$_ -cin @('pane','disconnected')}{3;break}
     {$_ -cin @('bars','resumed')}{4;break}
     default{throw 'Unexpected window render stage.'}
    }
   }elseif($Lights){
    switch($capture.stage){
     {$_ -cin @('empty','cleared','raised_mined','backing_mined')}{0;break}
     {$_ -cin @('wall_torch','ladder')}{2;break}
     default{1}
    }
   }else{switch($capture.stage){'empty'{0};'cleared'{0};'raised_mined'{0};'raised_slab'{1};'bottom_slab'{1};'double_slab'{1};'mined_top'{1};'top_slab'{2};'mined_stair'{2};'corner_stair'{4};default{3}}}
   if($capture.metadata.rendered_world_blocks -ne $count -or [bool]$capture.metadata.world_block_pixels -ne ($count -gt 0) -or
      $capture.metadata.screen -ne 0 -or -not $capture.metadata.hand_pass_rendered -or [bool]$capture.metadata.world_block_outline -ne ($count -gt 0)){throw 'Actual shape render/outline pass missing.'}
   if($Windows){
    if($capture.metadata.frame_format -ne 2 -or ($count -gt 0 -and $capture.focus_depth_pixels -lt 40)){
     throw "Missing window depth at $($capture.stage)."
    }
    if($capture.stage -cin @('window','resumed','pane_mined','glass_only')){
     $through=if($capture.stage -ceq 'glass_only'){$capture.clear_pixels}else{$capture.backing_pixels}
     if($capture.window_rays -lt 100 -or $capture.glass_pixels -lt 20 -or 3*$through -lt $capture.window_rays){
      throw "Glass or unobstructed pixels missing at $($capture.stage)."
     }
    }
    continue
   }
   if($Lights){
    if($capture.metadata.frame_format -ne 2 -or ($count -gt 0 -and $capture.focus_depth_pixels -lt 40)){
     throw "Missing light geometry in target cell at $($capture.stage)."
    }
    continue
   }
   if($count -gt 0 -and ($capture.occupied_samples -lt 50 -or $capture.occupied_mismatches -gt $capture.occupied_samples*.02)){throw 'Actual shape interior pixels absent.'}
   if($capture.stage -cin @('raised_slab','bottom_slab','top_slab','straight_stair','corner_stair','restored_stair') -and
      ($capture.empty_samples -lt 20 -or $capture.empty_mismatches -gt $capture.empty_samples*.02)){throw 'Shape vacancies rendered as full cubes.'}
  }
  $proofs.Add([pscustomobject]@{phase=$phase;directory=$result[0].EvidenceDirectory;session=$session})
 }
 $passed=$true
}catch{$failure=$_.Exception.Message;throw}
finally{[ordered]@{schema=1;kind='minecome_gameplay_shapes_verification_v1';run=$run;result=$(if($passed){'passed'}else{'failed'});failure=$failure;actual_minecraft=$true;scripted_ui=$true;direct_command_api_used=$false;native_input_verified=$false;kcd_connected=$false;walking_verified=$false;instance=$instance;patch_sha256=$patchHash;launches=$proofs.ToArray()}|ConvertTo-Json -Depth 24|Set-Content -LiteralPath (Join-Path $directory 'verification.json') -Encoding utf8NoBOM}
if($Windows){Write-Output "GAMEPLAY_WINDOWS_PASS evidence=$directory"}
elseif($Lights){Write-Output "GAMEPLAY_LIGHTS_PASS evidence=$directory"}
else{Write-Output "GAMEPLAY_SHAPES_PASS evidence=$directory"}
