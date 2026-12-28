# Survival ground pour, cross-chunk flow, farmland hydration, pickup and drainage.
[CmdletBinding()]
param([string]$JavaHome='C:/Program Files/Java/jdk-24',[string]$ReceiverPath,[switch]$OpenSpread)
. (Join-Path $PSScriptRoot 'powershell7.ps1')
if($PSVersionTable.PSVersion.Major -lt 7){
 $code=Invoke-MineComePowerShell7 -ScriptPath $PSCommandPath -BoundParameters $PSBoundParameters
 if($code -ne 0){throw "Irrigation check failed with exit code $code"}
 return
}
$ErrorActionPreference='Stop';Set-StrictMode -Version Latest
$root=Split-Path -Parent $PSScriptRoot
. (Join-Path $PSScriptRoot 'HudGroundMovement.ps1')

function Assert-IrrigationState($State,[int]$Slot,[int]$Walls,[int]$Slabs,[string]$Soil,[bool]$Flow=$false,[int]$Speed=0){
 $count=$Walls+$Slabs+[int]($Soil -cne 'air')+3*[int]$Flow
 $source=if($Flow){'minecraft:water[level=0]'}else{'minecraft:air'}
 $first=if($Flow){'minecraft:water[level=1]'}else{'minecraft:air'}
 $second=if($Flow){'minecraft:water[level=2]'}else{'minecraft:air'}
 if($State.mode -cne 'survival' -or $State.raining -or $State.touching_water -or $State.random_tick_speed -ne $Speed -or
    ($Slot -ge 0 -and $State.slot -ne $Slot) -or $State.walls -ne $Walls -or $State.slabs -ne $Slabs -or
    $State.soil -cne "minecraft:$Soil" -or $State.source -cne $source -or $State.first -cne $first -or $State.second -cne $second -or
    $State.owned_count -ne $count -or $State.stones -ne (4-$Walls) -or $State.stone_slabs -ne (3-$Slabs) -or
    $State.dirt -ne [int]($Soil -ceq 'air') -or $State.hoes -ne 1 -or $State.hoe_damage -ne [int]($Soil -clike 'farmland*') -or
    $State.empty_buckets -ne [int]$Flow -or $State.water_buckets -ne [int](!$Flow)){
  throw "Channel, farmland, inventory or weather differs at server tick $($State.tick)."
 }
}
function Assert-IrrigationSequence($Fixture,[string[]]$Names){
 $tick=-1
 if(($Fixture.checks.PSObject.Properties.Name -join '|') -cne ($Names -join '|')){throw 'Irrigation checkpoints differ.'}
 foreach($name in $Names){
  $next=$Fixture.checks.$name.tick
  if($next -le $tick){throw "Out-of-order server observation for $name."}
  $tick=$next
 }
 if($Fixture.final_state.tick-$tick -lt 10){throw 'Missing stable final irrigation checkpoint.'}
}
function Assert-OpenState($State,[int]$Slot,[int]$Guards,[string]$Held,[bool]$Flow=$false){
 # Rows run north to south. Columns run west to east, starting at (-4,-4).
 # Each digit is the water level at its shortest horizontal distance from
 # the source. The eight stone cells leave the west side of the player open.
 $rows=if($Flow){
  @('434567..','3234567.','212###..','10123#..','21234#..','323###..','434567..','54567...')
 }elseif($Guards){
  @('........','........','...###..','.....#..','.....#..','...###..','........','........')
 }else{@('........')*8}
 if($State.mode -cne 'survival' -or $State.raining -or $State.random_tick_speed -ne 0 -or (!$Flow -and $State.touching_water) -or
    ($Slot -ge 0 -and ($State.slot -ne $Slot -or $State.held -cne $Held)) -or
    $State.guards -ne $Guards -or $State.water_cells -ne (40*[int]$Flow) -or $State.owned_count -ne ($Guards+40*[int]$Flow) -or
    ($State.rows -join '|') -cne ($rows -join '|') -or $State.stones -ne (8-$Guards) -or $State.stone_slabs -ne 0 -or
    $State.dirt -ne 0 -or $State.hoes -ne 0 -or $State.hoe_damage -ne 0 -or
    $State.empty_buckets -ne [int]$Flow -or $State.water_buckets -ne [int](!$Flow)){
  throw "Open spread map, weather or bucket differs at server tick $($State.tick)."
 }
}
function Assert-IrrigationImages($Fixture,[string[]]$Names,[string]$Folder){
 if(($Fixture.images.stage -join '|') -cne ($Names -join '|')){throw 'Missing irrigation capture stages.'}
 foreach($image in $Fixture.images){
  $name=$image.stage;$meta=$image.metadata
  $models=$Fixture.checks.$name.owned_count
  if($image.file -cne "irrigation-$name.png" -or $image.world_file -cne "irrigation-$name-world.png" -or
     $meta.world_id -cne $Fixture.world_id -or $meta.irrigation_fixture_stage -cne $name -or
     $meta.frame_format -ne 2 -or $meta.screen_kind -cne 'none' -or $meta.screen -ne 0 -or
     $meta.selected_slot -ne $Fixture.checks.$name.slot -or !$meta.world_block_pixels -or $meta.rendered_world_blocks -ne $models -or
     $image.hud_pixels -lt 1000 -or !$image.depth_finite_unit_range -or $image.world_with_depth_pixels -lt 100 -or
     $image.world_with_depth_pixels -gt $image.world_pixels -or $image.flow_blue_pixels -lt 0 -or
     $image.flow_blue_pixels -gt $image.world_with_depth_pixels -or
     (Get-FileHash -LiteralPath (Join-Path $Folder $image.file)).Hash.ToLowerInvariant() -cne $image.sha256 -or
     (Get-FileHash -LiteralPath (Join-Path $Folder $image.world_file)).Hash.ToLowerInvariant() -cne $image.world_sha256){
   throw "Irrigation HUD, world model or depth differs in $name."
  }
 }
 $wet=$Fixture.images[1]
 foreach($dry in @($Fixture.images[0],$Fixture.images[2])){
  if($wet.width -ne $dry.width -or $wet.height -ne $dry.height -or $wet.world_sha256 -ceq $dry.world_sha256 -or
     $wet.flow_blue_pixels-$dry.flow_blue_pixels -lt 32){throw 'Flow was not visible in the water layer.'}
 }
}
$run=[guid]::NewGuid().ToString('N')
$phase=if($OpenSpread){'irrigation-open'}else{'irrigation'}
$directory=Join-Path $root ('runtime/evidence/gameplay-'+$phase+'-'+[DateTime]::UtcNow.ToString('yyyyMMdd-HHmmss')+'-'+$run)
[void][IO.Directory]::CreateDirectory($directory)
$instance=Join-Path $directory 'instance';$patch=Join-Path $directory 'ground-patch.json'
New-HudGroundMovementPatch $run -WideWalking|ConvertTo-Json -Depth 12 -Compress|Set-Content -LiteralPath $patch -Encoding utf8NoBOM
$hash=(Get-FileHash -LiteralPath $patch).Hash.ToLowerInvariant()
$proofs=[Collections.Generic.List[object]]::new();$passed=$false;$failure=$null
try{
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
 if($v.result -cne 'passed' -or !$v.normal_client_exit -or !$s.world_blocks_enabled -or $s.stop_reason -cne 'irrigation_fixture_complete' -or
    $f.kind -cne 'minecome_gameplay_irrigation_fixture_v1' -or $f.mode -cne $phase -or $f.result -cne 'passed' -or $f.failure -or
    !$f.actual_minecraft -or !$f.standalone_scripted -or $f.native_input_verified -or $f.live_kcd_verified -or $f.position_writes_used -or
    $f.direct_command_api_used -or $f.direct_world_inventory_entity_writes -or $f.world_id -cne $s.world_id -or
    $s.kcd_movement_connected -or $s.host_command_typing_verified){throw "Irrigation verification scope differs in $phase."}
 if($m.failure -or !$m.cleanup_complete -or !$m.controls_released -or !$m.terrain_cells_valid -or
    $m.patch_run -cne $run -or $m.patch_sha256 -cne $hash -or (Get-FileHash -LiteralPath $patch).Hash.ToLowerInvariant() -cne $hash -or
    $b.failure -or $b.pending -or !$b.cleanup_complete -or !$b.controls_released -or !$f.render_pixels_verified -or
    $b.rejections -ne 0 -or $b.cancellations -ne 0 -or $b.minecraft_blocks_removed_on_stop -ne 0 -or
    $b.persisted_revision -ne $b.revision -or $b.snapshot_writes -lt 1 -or $b.breaks -ne 0 -or $b.survival_breaks -ne 0 -or
    $b.food_use.starts -ne 0 -or $b.food_use.server_consumptions -ne 0 -or !$b.food_use.controls_released -or $b.food_use.server_using_item){
  throw "Irrigation controller, terrain or cleanup differs in $phase."
 }
 if($OpenSpread){
  $commands=@('/gamemode survival','/weather clear','/gamerule randomTickSpeed 0',
   '/item replace entity @s hotbar.0 with minecraft:stone 8','/item replace entity @s hotbar.4 with minecraft:water_bucket')
  if(!$s.new_world -or $f.resume_verified -or $f.stage -cne 'DONE' -or ($f.submitted_commands -join '|') -cne ($commands -join '|') -or
     !$f.floor_and_perimeter_verified -or $f.server_water_contact -isnot [bool] -or $f.client_water_contact -isnot [bool] -or
     $b.owned_count -ne 8 -or $b.places -ne 8 -or $b.ground_places -ne 8 -or $b.tillings -ne 0 -or $b.fertilizations -ne 0 -or
     $b.water_pours -ne 1 -or $b.water_pickups -ne 1 -or $b.water_flows -lt 39){
   throw 'Open spread setup, coverage or water counters differ.'
  }
  Assert-IrrigationSequence $f @('supplied','dry','ready','flowing','spread','drained')
  Assert-OpenState $checks.supplied -1 0 ''
  Assert-OpenState $checks.dry 0 8 empty
  Assert-OpenState $checks.ready 4 8 water_bucket
  Assert-OpenState $checks.flowing 4 8 bucket $true
  Assert-OpenState $checks.spread 4 8 bucket $true
  Assert-OpenState $checks.drained 4 8 water_bucket
  Assert-OpenState $end 4 8 water_bucket
  if($checks.spread.tick-$checks.flowing.tick -lt 15 -or $end.tick-$checks.drained.tick -lt 15){
   throw 'Missing stable open spread or drainage observations.'
  }
  Assert-IrrigationImages $f @('dry','spread','drained') $folder
  $ledger=Get-Content -LiteralPath (Join-Path $instance 'saves/MineCome-Gameplay/minecome-blocks.json') -Raw|ConvertFrom-Json
  if($ledger.world_id -cne $s.world_id -or $ledger.patch_run -cne $run -or $ledger.patch_sha256 -cne $hash -or
     $ledger.revision -ne $b.revision){throw 'The drained ledger belongs to another save, floor or revision.'}
  foreach($record in @($b,$ledger)){
   $layout=@($record.blocks | ForEach-Object {"$($_.x),$($_.y),$($_.z)=$($_.state)"})
   if($layout.Count -ne 8){throw 'Open spread left extra saved cells.'}
   foreach($pos in @('1,64,-2','1,64,1','1,64,-1','1,64,0','0,64,-2','0,64,1','-1,64,-2','-1,64,1')){
    if("$pos=minecraft:stone" -cnotin $layout){throw "Missing backstop block at $pos."}
   }
  }
 }else{
 $commands=@('/gamemode survival','/weather clear','/gamerule randomTickSpeed 0',
  '/item replace entity @s hotbar.0 with minecraft:stone 4','/item replace entity @s hotbar.1 with minecraft:dirt',
  '/item replace entity @s hotbar.2 with minecraft:iron_hoe','/item replace entity @s hotbar.3 with minecraft:stone_slab 3',
  '/item replace entity @s hotbar.4 with minecraft:water_bucket','/gamerule randomTickSpeed 1024','/gamerule randomTickSpeed 0')
 if(!$s.new_world -or $f.resume_verified -or $f.stage -cne 'DONE' -or ($f.submitted_commands -join '|') -cne ($commands -join '|') -or
    $b.owned_count -ne 8 -or $b.places -ne 8 -or $b.ground_places -ne 8 -or $b.tillings -ne 1 -or $b.fertilizations -ne 0 -or
    $b.water_pours -ne 1 -or $b.water_pickups -ne 1 -or $b.water_flows -lt 2){
  throw 'Irrigation setup, placement, tilling or water counters differ.'
 }
 $layout=@($b.blocks | ForEach-Object {"$($_.x),$($_.y),$($_.z)=$($_.state)"})
 $dry='farmland[moisture=0]';$wet='farmland[moisture=7]'
 if($layout.Count -ne 8 -or "-3,64,-2=minecraft:$wet" -cnotin $layout -or '-3,64,2=minecraft:stone' -cnotin $layout){
  throw 'Drained channel ends or hydrated farmland differ.'
 }
 foreach($z in -1..1){
  if("-4,64,$z=minecraft:stone" -cnotin $layout -or "-2,64,$z=minecraft:stone_slab[type=bottom,waterlogged=false]" -cnotin $layout){
   throw "Missing wall or dry slab at Z=$z."
  }
 }
 Assert-IrrigationSequence $f @('supplied','west_north','west_middle','west_south','end_wall','dirt','tilled',
  'guard_south','guard_north','dry','flowing','stable','hydrated','pickup_ready','drained')
 Assert-IrrigationState $checks.supplied -1 0 0 air
 Assert-IrrigationState $checks.west_north 0 1 0 air
 Assert-IrrigationState $checks.west_middle 0 2 0 air
 Assert-IrrigationState $checks.west_south 0 3 0 air
 Assert-IrrigationState $checks.end_wall 0 4 0 air
 Assert-IrrigationState $checks.dirt 1 4 0 dirt
 Assert-IrrigationState $checks.tilled 2 4 0 $dry
 Assert-IrrigationState $checks.guard_south 3 4 1 $dry
 Assert-IrrigationState $checks.guard_north 3 4 2 $dry
 Assert-IrrigationState $checks.dry 3 4 3 $dry
 Assert-IrrigationState $checks.flowing 4 4 3 $dry $true
 Assert-IrrigationState $checks.stable 4 4 3 $dry $true
 if($checks.stable.tick-$checks.flowing.tick -lt 15){throw 'Horizontal flow did not persist before hydration.'}
 Assert-IrrigationState $checks.hydrated 4 4 3 $wet $true 1024
 Assert-IrrigationState $checks.pickup_ready 4 4 3 $wet $true
 Assert-IrrigationState $checks.drained 4 4 3 $wet
 Assert-IrrigationState $end 4 4 3 $wet
 Assert-IrrigationImages $f @('dry','hydrated','drained') $folder
 }
 $proofs.Add([pscustomobject]@{phase=$phase;directory=$folder;session_sha256=(Get-FileHash -LiteralPath $file).Hash.ToLowerInvariant();session=$s})
 $passed=$true
}catch{$failure=$_.Exception.Message;throw}
finally{
 [ordered]@{schema=1;kind='minecome_gameplay_irrigation_verification_v1';run=$run;result=$(if($passed){'passed'}else{'failed'})
  failure=$failure;actual_minecraft=$true;scripted_guest_input=$true;native_input_verified=$false;kcd_connected=$false
  instance=$instance;patch_sha256=$hash;launches=$proofs.ToArray()}|ConvertTo-Json -Depth 30|
    Set-Content -LiteralPath (Join-Path $directory 'verification.json') -Encoding utf8NoBOM
}
if($OpenSpread){Write-Output "GAMEPLAY_IRRIGATION_OPEN_PASS evidence=$directory"}
else{Write-Output "GAMEPLAY_IRRIGATION_PASS evidence=$directory"}
