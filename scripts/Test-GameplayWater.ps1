# Isolated Survival bucket pour, persisted source and bucket pickup on captured ground.
# -Waterlogged repeats the round trip inside a bottom slab, then mines it underwater.
[CmdletBinding()]
param([string]$JavaHome='C:/Program Files/Java/jdk-24',[string]$ReceiverPath,[switch]$Waterlogged)
. (Join-Path $PSScriptRoot 'powershell7.ps1')
if($PSVersionTable.PSVersion.Major -lt 7){
 $code=Invoke-MineComePowerShell7 -ScriptPath $PSCommandPath -BoundParameters $PSBoundParameters
 if($code -ne 0){throw "Water check failed with exit code $code"}
 return
}
$ErrorActionPreference='Stop';Set-StrictMode -Version Latest
$root=Split-Path -Parent $PSScriptRoot
. (Join-Path $PSScriptRoot 'HudGroundMovement.ps1')

$wetSlab='minecraft:stone_slab[type=bottom,waterlogged=true]'
$drySlab='minecraft:stone_slab[type=bottom,waterlogged=false]'
$source='minecraft:water[level=0]'
$prefix=if($Waterlogged){'waterlog'}else{'water'}
$wallPositions=if($Waterlogged){@('2,64,1','1,64,2','1,64,0','0,64,1')}else{@('3,64,0','2,64,1','2,64,-1','1,64,0')}
function Assert-WaterState($State,[int]$Slot,[int]$Walls,[bool]$Filled,[bool]$Slab=$false,[int]$SlabsLeft=0){
 $center=if($Slab){if($Filled){$wetSlab}else{$drySlab}}elseif($Filled){$source}else{'minecraft:air'}
 if($State.mode -cne 'survival' -or ($Slot -ge 0 -and $State.slot -ne $Slot) -or
    $State.center -cne $center -or !$State.items_in_slots -or $State.stones -ne (4-$Walls) -or
    $State.stone_slabs -ne $SlabsLeft -or $State.empty_buckets -ne [int]$Filled -or $State.water_buckets -ne [int](!$Filled)){
  throw "Water source, inventory or slot differs at server tick $($State.tick)."
 }
 $sides=@('far','south','north','near')
 for($i=0;$i -lt $sides.Count;$i++){
  $side=$sides[$i];$block=if($i -lt $Walls){'minecraft:stone'}else{'minecraft:air'}
  if($State.$side -cne $block){throw "Unexpected $side wall at server tick $($State.tick)."}
 }
 if($Waterlogged){
  # GameplayCameraCollision packs each min/max XYZ box in sixteenths.
  # The half-height box persists when wet, but bare water has no camera box.
  $boxes=for($i=0;$i -lt $Walls;$i++){
   $x,$y,$z=[int[]]$wallPositions[$i].Split(',')
   '{0:x4}{1:x4}{2:x4}{3:x4}{4:x4}{5:x4}' -f ($x*16),($y*16),($z*16),(($x+1)*16),(($y+1)*16),(($z+1)*16)
  }
  if($Slab){$boxes=@($boxes)+'001004000010002004080020'} # (1,64,1) to (2,64.5,2)
  if($State.camera_boxes -cne (($boxes | Sort-Object) -join '')){throw "Water camera shape differs at server tick $($State.tick)."}
 }
}
function Assert-WaterSequence($Fixture,[string[]]$Names){
 $tick=-1
 if(($Fixture.checks.PSObject.Properties.Name -join '|') -cne ($Names -join '|')){throw 'Water checkpoints differ.'}
 foreach($name in $Names){
  $next=$Fixture.checks.$name.tick
  if($next -le $tick){throw "Out-of-order server observation for $name."}
  $tick=$next
 }
 if($Fixture.final_state.tick-$tick -lt 10){throw 'Missing stable final water checkpoint.'}
}
function Assert-WaterContrast($Wet,$Dry){
 if($Wet.width -ne $Dry.width -or $Wet.height -ne $Dry.height -or $Wet.world_sha256 -ceq $Dry.world_sha256 -or
    $Wet.basin_blue_pixels-$Dry.basin_blue_pixels -lt 32){throw "The visible basin did not change between $($Wet.stage) and $($Dry.stage)."}
}
function Assert-WaterImages($Fixture,[string[]]$Names,[string]$Folder){
 if(($Fixture.images.stage -join '|') -cne ($Names -join '|')){throw 'Missing water capture stages.'}
 $frames=@{}
 foreach($image in $Fixture.images){
  $name=$image.stage;$meta=$image.metadata
  $models=if($Fixture.checks.$name.center -ceq 'minecraft:air'){4}else{5}
  $frames[$name]=$image
  if($image.file -cne "water-$name.png" -or $image.world_file -cne "water-$name-world.png" -or
     $meta.world_id -cne $Fixture.world_id -or $meta.water_fixture_stage -cne $name -or
     $meta.frame_format -ne 2 -or $meta.screen_kind -cne 'none' -or $meta.screen -ne 0 -or
     $meta.selected_slot -ne $Fixture.checks.$name.slot -or !$meta.world_block_pixels -or $meta.rendered_world_blocks -ne $models -or
     $image.hud_pixels -lt 1000 -or !$image.depth_finite_unit_range -or $image.world_with_depth_pixels -lt 100 -or
     $image.world_with_depth_pixels -gt $image.world_pixels -or $image.basin_blue_pixels -lt 0 -or
     $image.basin_blue_pixels -gt $image.world_with_depth_pixels -or
     (Get-FileHash -LiteralPath (Join-Path $Folder $image.file)).Hash.ToLowerInvariant() -cne $image.sha256 -or
     (Get-FileHash -LiteralPath (Join-Path $Folder $image.world_file)).Hash.ToLowerInvariant() -cne $image.world_sha256){
   throw "Water HUD, world model or depth differs in $name."
  }
 }
 if($frames.ContainsKey('filled')){Assert-WaterContrast $frames.filled $frames.dry}
 else{
  Assert-WaterContrast $frames.reloaded $frames.collected
  if($Waterlogged){
   Assert-WaterContrast $frames.refilled $frames.collected
   Assert-WaterContrast $frames.source $frames.drained
  }
 }
}
$run=[guid]::NewGuid().ToString('N')
$directory=Join-Path $root ("runtime/evidence/gameplay-$prefix-"+[DateTime]::UtcNow.ToString('yyyyMMdd-HHmmss')+'-'+$run)
[void][IO.Directory]::CreateDirectory($directory)
$instance=Join-Path $directory 'instance';$patch=Join-Path $directory 'ground-patch.json'
New-HudGroundMovementPatch $run -WideWalking|ConvertTo-Json -Depth 12 -Compress|Set-Content -LiteralPath $patch -Encoding utf8NoBOM
$hash=(Get-FileHash -LiteralPath $patch).Hash.ToLowerInvariant()
$proofs=[Collections.Generic.List[object]]::new();$passed=$false;$failure=$null
try{
 foreach($phase in @("$prefix-fill","$prefix-resume")){
  $arguments=@{JavaHome=$JavaHome;InstanceDirectory=$instance;EvidenceDirectory=(Join-Path $directory $phase)
    FixturePhase=$phase;WorldBlocks=$true;GroundPatchFile=$patch}
  if($ReceiverPath){$arguments.ReceiverPath=$ReceiverPath}
  $result=@(& (Join-Path $PSScriptRoot 'Start-GameplayGuest.ps1') @arguments | ForEach-Object {
   if($_ -isnot [string] -and $_.PSObject.Properties['VerificationFile']){$_}else{Write-Host $_}
  })
  if($result.Count -ne 1){throw "Missing $phase result."}
  $folder=$result[0].EvidenceDirectory;$file=Join-Path $folder 'gameplay-session.json'
  $v=Get-Content -LiteralPath $result[0].VerificationFile -Raw|ConvertFrom-Json
  $s=Get-Content -LiteralPath $file -Raw|ConvertFrom-Json -Depth 30
  $f=$s.fixture;$m=$s.movement;$b=$s.blocks;$checks=$f.checks;$end=$f.final_state
  $breaks=[int]($phase -ceq 'waterlog-resume')
  if($v.result -cne 'passed' -or !$v.normal_client_exit -or !$s.world_blocks_enabled -or $s.stop_reason -cne 'water_fixture_complete' -or
     $f.kind -cne 'minecome_gameplay_water_fixture_v1' -or $f.mode -cne $phase -or $f.result -cne 'passed' -or $f.failure -or
     !$f.actual_minecraft -or !$f.standalone_scripted -or $f.native_input_verified -or $f.live_kcd_verified -or $f.position_writes_used -or
     $f.direct_command_api_used -or $f.direct_world_inventory_entity_writes -or $f.world_id -cne $s.world_id -or
     $s.kcd_movement_connected -or $s.host_command_typing_verified){throw "Water verification scope differs in $phase."}
  if($m.failure -or !$m.cleanup_complete -or !$m.controls_released -or !$m.terrain_cells_valid -or
     $m.patch_run -cne $run -or $m.patch_sha256 -cne $hash -or (Get-FileHash -LiteralPath $patch).Hash.ToLowerInvariant() -cne $hash -or
     $b.failure -or $b.pending -or !$b.cleanup_complete -or !$b.controls_released -or !$f.render_pixels_verified -or
     $b.rejections -ne 0 -or $b.cancellations -ne 0 -or $b.minecraft_blocks_removed_on_stop -ne 0 -or
     $b.persisted_revision -ne $b.revision -or $b.snapshot_writes -lt 1 -or $b.breaks -ne $breaks -or $b.survival_breaks -ne $breaks -or
     $b.final_strikes -ne $breaks -or $b.partial_releases -ne 0 -or
     ($breaks -gt 0 -and $b.survival_preserved_ticks -lt 2) -or
     $b.food_use.starts -ne 0 -or $b.food_use.server_consumptions -ne 0 -or !$b.food_use.controls_released -or $b.food_use.server_using_item){
   throw "Water controller, terrain or cleanup differs in $phase."
  }
  $layout=@($b.blocks | ForEach-Object {"$($_.x),$($_.y),$($_.z)=$($_.state)"})
  foreach($pos in $wallPositions){
   if("$pos=minecraft:stone" -cnotin $layout){throw "Missing basin wall at $pos in $phase."}
  }
  if($phase -ceq "$prefix-fill"){
   $commands=@('/gamemode survival','/item replace entity @s hotbar.0 with minecraft:stone 4',
    '/item replace entity @s hotbar.1 with minecraft:water_bucket')
   $names=@('supplied','far','south')
   $center=if($Waterlogged){"1,64,1=$wetSlab"}else{"2,64,0=$source"}
   $slabs=[int]$Waterlogged.IsPresent
   if($Waterlogged){$commands+='/item replace entity @s hotbar.2 with minecraft:stone_slab';$names+='slab'}
   if(!$s.new_world -or $f.resume_verified -or $f.stage -cne 'SAVE' -or ($f.submitted_commands -join '|') -cne ($commands -join '|') -or
      $b.owned_count -ne 5 -or $b.places -ne (4+$slabs) -or $b.ground_places -ne (4+$slabs) -or $b.water_pours -ne 1 -or $b.water_pickups -ne 0 -or
      $layout.Count -ne 5 -or $center -cnotin $layout){
    throw 'Water setup, pour counters or saved source layout differ.'
   }
   Assert-WaterSequence $f ($names+@('north','dry','filled'))
   Assert-WaterState $checks.supplied -1 0 $false $false $slabs
   Assert-WaterState $checks.far 0 1 $false $false $slabs
   Assert-WaterState $checks.south 0 2 $false $false $slabs
   if($Waterlogged){Assert-WaterState $checks.slab 2 2 $false $true}
   Assert-WaterState $checks.north 0 3 $false $Waterlogged.IsPresent
   Assert-WaterState $checks.dry 0 4 $false $Waterlogged.IsPresent
   Assert-WaterState $checks.filled 1 4 $true $Waterlogged.IsPresent
   Assert-WaterState $end 1 4 $true $Waterlogged.IsPresent
   Assert-WaterImages $f @('dry','filled') $folder
  }else{
   $prior=$proofs[0].session
   if($s.new_world -or !$f.resume_verified -or !$m.resume_position_restored -or $s.world_id -cne $prior.world_id -or
      $f.player_id -cne $prior.fixture.player_id -or $f.stage -cne 'DONE' -or $f.submitted_commands.Count -ne 0 -or
      $b.revision -le $prior.blocks.revision -or $b.owned_count -ne 4 -or $layout.Count -ne 4 -or
      $b.places -ne 0 -or $b.ground_places -ne 0 -or $b.water_pours -ne $breaks -or $b.water_pickups -ne (1+$breaks)){
    throw 'Water source reload, bucket pickup counters or final dry layout differ.'
   }
   $names=@('reloaded','collected')
   if($Waterlogged){$names+=@('refilled','source','drained')}
   Assert-WaterSequence $f $names
   Assert-WaterState $checks.reloaded -1 4 $true $Waterlogged.IsPresent
   Assert-WaterState $checks.collected 1 4 $false $Waterlogged.IsPresent
   if($Waterlogged){
    Assert-WaterState $checks.refilled 1 4 $true $true
    Assert-WaterState $checks.source 1 4 $true
    Assert-WaterState $checks.drained 1 4 $false
   }
   Assert-WaterState $end 1 4 $false
   Assert-WaterImages $f $names $folder
  }
  $proofs.Add([pscustomobject]@{phase=$phase;directory=$folder;session_sha256=(Get-FileHash -LiteralPath $file).Hash.ToLowerInvariant();session=$s})
 }
 $passed=$true
}catch{$failure=$_.Exception.Message;throw}
finally{
 [ordered]@{schema=1;kind='minecome_gameplay_water_verification_v1';run=$run;result=$(if($passed){'passed'}else{'failed'})
  failure=$failure;actual_minecraft=$true;scripted_guest_input=$true;native_input_verified=$false;kcd_connected=$false
  instance=$instance;waterlogged=$Waterlogged.IsPresent;patch_sha256=$hash;launches=$proofs.ToArray()}|ConvertTo-Json -Depth 30|
    Set-Content -LiteralPath (Join-Path $directory 'verification.json') -Encoding utf8NoBOM
}
Write-Output "GAMEPLAY_$($prefix.ToUpperInvariant())_PASS evidence=$directory"
