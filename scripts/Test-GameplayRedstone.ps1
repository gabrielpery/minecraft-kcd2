# Two isolated Creative launches. Recheck their receipts and captured pixels without starting another client.
[CmdletBinding(DefaultParameterSetName='Launch')]
param([switch]$Repeaters,[switch]$Entrances,[switch]$Doors,[Parameter(ParameterSetName='Launch')][string]$JavaHome='C:/Program Files/Java/jdk-24',
      [Parameter(ParameterSetName='Launch')][string]$ReceiverPath,
      [Parameter(ParameterSetName='Verify',Mandatory)][string]$VerifyEvidenceDirectory)
. (Join-Path $PSScriptRoot 'powershell7.ps1')
if($PSVersionTable.PSVersion.Major -lt 7){
 $code=Invoke-MineComePowerShell7 -ScriptPath $PSCommandPath -BoundParameters $PSBoundParameters
 if($code -ne 0){throw "Redstone check failed with exit code $code"}
 return
}
$ErrorActionPreference='Stop';Set-StrictMode -Version Latest
function Read-RedstoneFile([string]$Path){Get-Content -LiteralPath $Path -Raw|ConvertFrom-Json -Depth 36}
function Get-RedstoneHash([string]$Path){(Get-FileHash -LiteralPath $Path -Algorithm SHA256).Hash.ToLowerInvariant()}
if(($Repeaters -and ($Entrances -or $Doors)) -or ($Doors -and $Entrances)){throw 'Choose a single redstone check.'}
$verify=$PSCmdlet.ParameterSetName -eq 'Verify'
if($verify){
 $directory=(Resolve-Path -LiteralPath $VerifyEvidenceDirectory).Path
}else{
 . (Join-Path $PSScriptRoot 'HudGroundMovement.ps1')
 $run=[guid]::NewGuid().ToString('N')
 $prefix=if($Doors){'gameplay-doors-'}elseif($Entrances){'gameplay-gates-'}else{'gameplay-redstone-'}
 $directory=Join-Path (Split-Path -Parent $PSScriptRoot) ('runtime/evidence/'+$prefix+[DateTime]::UtcNow.ToString('yyyyMMdd-HHmmss')+'-'+$run)
 [void][IO.Directory]::CreateDirectory($directory)
 New-HudGroundMovementPatch $run -WideWalking|ConvertTo-Json -Depth 12 -Compress|
  Set-Content -LiteralPath (Join-Path $directory 'ground-patch.json') -Encoding utf8NoBOM
}
$patch=Join-Path $directory 'ground-patch.json'
$run=(Read-RedstoneFile $patch).run;$hash=Get-RedstoneHash $patch
$dark='minecraft:redstone_lamp[lit=false]';$lit='minecraft:redstone_lamp[lit=true]'
$oak='minecraft:oak_button[face=wall,facing=west,powered=false]'
$stone='minecraft:stone_button[face=floor,facing=east,powered=false]'
$off='minecraft:lever[face=floor,facing=east,powered=false]'
$on=$off.Replace('false','true')
$air='minecraft:air';$power='minecraft:redstone_block'
$base='minecraft:stone'
$cross='minecraft:redstone_wire[east=side,north=side,power=0,south=side,west=side]'
$dot=$cross.Replace('side','none')
$line='minecraft:redstone_wire[east=none,north=side,power=0,south=side,west=none]'
$live=@($lit,$oak,$stone,$base,$on,$lit,$line.Replace('power=0','power=15'),$line.Replace('power=0','power=14'))
$expected=@{
 wall=@($dark,$oak,$air,$air,$air)
 pressed=@($lit,$oak.Replace('false','true'),$air,$air,$air)
 released=@($dark,$oak,$air,$air,$air)
 floor=@($dark,$oak,$stone,$air,$air)
 floor_pressed=@($lit,$oak,$stone.Replace('false','true'),$air,$air)
 powered=@($lit,$oak,$stone,$power,$air)
 lever_off=@($lit,$oak,$stone,$power,$off)
 lever_on=@($lit,$oak,$stone,$power,$on)
 wire_cross=@($lit,$oak,$stone,$base,$on,$dark,$air,$cross)
 wire_dot=@($lit,$oak,$stone,$base,$on,$dark,$air,$dot)
 wire_power=$live
 wire_dark=@($dark,$oak,$stone,$base,$off,$dark,$line,$line)
 wire_saved=$live
 resumed=$live
 wire_detached=@($lit,$oak,$stone,$air,$on,$dark,$air,$cross)
 lever_power=@($lit,$oak,$stone,$air,$on)
 unpowered=@($dark,$oak,$stone,$air,$off)
 ground_lever=@($dark,$oak,$stone,$off,$off)
 ground_power=@($lit,$oak,$stone,$on,$off)
 ground_removed=@($dark,$oak,$stone,$air,$off)
 lever_relit=@($lit,$oak,$air,$air,$on)
 cleared=@($air,$air,$air,$air,$air)
}
$phases='redstone','redstone-resume'
if($Repeaters){
 $phases='redstone-gates','redstone-gates-resume'
 $delays=@(1..4|ForEach-Object {"minecraft:repeater[delay=$_,facing=west,locked=false,powered=false]"})
 $side='minecraft:repeater[delay=1,facing=south,locked=false,powered=false]'
 $sideOn=$side.Replace('powered=false','powered=true')
 $active=$delays[3].Replace('powered=false','powered=true')
 $locked=$active.Replace('locked=false','locked=true')
 $expected=@{
  idle=@($dark,$delays[3],$off,$air,$power,$base,$base,$base,$base,$base)
  driving=@($lit,$active,$on,$air,$power,$base,$base,$base,$base,$base)
  locked=@($lit,$locked,$on,$sideOn,$power,$base,$base,$base,$base,$base)
  held=@($lit,$locked,$off,$sideOn,$power,$base,$base,$base,$base,$base)
  unlocked=@($dark,$delays[3],$off,$side,$air,$base,$base,$base,$base,$base)
  detached=@($dark,$air,$air,$side,$air,$base,$air,$air,$base,$base)
  cleared=@($air)*10
 }
 foreach($n in 1..4){$expected["delay_$n"]=@($dark,$delays[$n-1],$air,$air,$power,$base,$base,$base,$base,$base)}
 $expected.wrapped=$expected.delay_1
 $expected.resumed=$expected.held
}
if($Entrances){
 $phases='redstone-access','redstone-access-resume'
 $closed='minecraft:oak_fence_gate[facing=east,in_wall=false,open=false,powered=false]'
 $open=$closed.Replace('open=false','open=true')
 $down='minecraft:oak_trapdoor[facing=west,half=bottom,open=false,powered=false,waterlogged=false]'
 $up=$down.Replace('open=false','open=true')
 $shut=$down.Replace('oak','iron')
 $raised=$up.Replace('oak','iron').Replace('powered=false','powered=true')
 $expected=@{
  gate_closed=@($air,$air,$closed,$air)
  gate_open=@($air,$air,$open,$air)
  wood_closed=@($air,$down,$open,$air)
  wood_open=@($air,$up,$open,$air)
  iron_closed=@($shut,$up,$open,$air)
  iron_open=@($raised,$up,$open,$power)
  cleared=@($air)*4
 }
 $expected.resumed=$expected.iron_open
 $expected.unpowered=$expected.iron_closed
 $expected.wood_shut=$expected.wood_closed
 $expected.gate_shut=$expected.gate_closed
}
if($Doors){
 $phases='redstone-doors','redstone-doors-resume'
 $shut='minecraft:oak_door[facing=east,half=lower,hinge=left,open=false,powered=false]'
 $open=$shut.Replace('open=false','open=true')
 $iron=$shut.Replace('oak','iron').Replace('left','right')
 $raised=$iron.Replace('false','true')
 $expected=@{
  blocked=@($air,$air,$air,$base,$air)
  oak_shut=@($air,$air,$shut,$shut.Replace('lower','upper'),$air)
  oak_open=@($air,$air,$open,$open.Replace('lower','upper'),$air)
  iron_shut=@($iron,$iron.Replace('lower','upper'),$open,$open.Replace('lower','upper'),$air)
  iron_open=@($raised,$raised.Replace('lower','upper'),$open,$open.Replace('lower','upper'),$power)
  cleared=@($air)*5
 }
 $expected.resumed=$expected.iron_open
 $expected.unpowered=$expected.iron_shut
 $expected.iron_removed=$expected.oak_open
 $expected.oak_closed=$expected.oak_shut
}
$proofs=@()
foreach($phase in $phases){
 $d=Join-Path $directory $phase
 if(-not $verify){
  $guest=@{FixturePhase=$phase;WorldBlocks=$true;JavaHome=$JavaHome;EvidenceDirectory=$d
    InstanceDirectory=(Join-Path $directory 'instance');GroundPatchFile=$patch}
  if($ReceiverPath){$guest.ReceiverPath=$ReceiverPath}
  & (Join-Path $PSScriptRoot 'Start-GameplayGuest.ps1') @guest |ForEach-Object {if($_ -is [string]){Write-Host $_}}
 }
 $receipt=Read-RedstoneFile (Join-Path $d 'verification.json')
 $sessionFile=Join-Path $d 'gameplay-session.json'
 $s=Read-RedstoneFile $sessionFile
 $f=$s.fixture;$b=$s.blocks;$m=$s.movement
 if($receipt.kind -cne 'minecome_gameplay_guest_session_v1' -or $receipt.fixture -cne $phase -or
    $receipt.run -cne $s.run -or $receipt.result -cne 'passed' -or -not $receipt.normal_client_exit -or
    $receipt.kcd_connected -or -not $receipt.world_blocks -or $s.new_world -ne ($phase -ceq $phases[0]) -or
    $s.failure -or -not $s.world_blocks_enabled -or -not $s.controls_released -or -not $s.normal_shutdown_requested -or
    $m.patch_run -cne $run -or $m.patch_sha256 -cne $hash -or (Get-RedstoneHash $patch) -cne $hash -or
    $m.failure -or -not $m.cleanup_complete -or -not $m.terrain_cells_valid -or
    -not $m.client_collision_released -or -not $m.server_collision_released -or
    $b.failure -or $b.pending -or -not $b.cleanup_complete -or -not $b.controls_released -or
    $b.persisted_revision -ne $b.revision -or $b.minecraft_blocks_removed_on_stop -ne 0){
  throw "Invalid terrain, shutdown or persistence in $phase."
 }
 # Historical saved results predate the 64 repeater states. New launches
 # must always prove the full installed registry.
 $registry=($verify -and !$Repeaters -and !$Entrances -and !$Doors -and $f.registry_states_verified -eq 1635) -or
    ($f.registry_states_verified -eq 1699 -and $f.registry_repeater_states_verified -eq 64)
 if($f.kind -cne 'minecome_gameplay_redstone_fixture_v1' -or $f.mode -cne $phase -or $f.result -cne 'passed' -or
    $f.failure -or $f.world_id -cne $s.world_id -or -not $f.actual_minecraft -or -not $f.standalone_scripted -or
    $f.native_input_verified -or $f.live_kcd_verified -or $f.direct_command_api_used -or $f.position_writes_used -or
    $f.registry_buttons_verified -ne 13 -or $f.registry_lever_states_verified -ne 24 -or
    $f.registry_wire_states_verified -ne 1296 -or !$registry -or
    -not $f.power_verified -or (!$Repeaters -and !$Entrances -and !$Doors -and !$f.gap_verified) -or -not $f.render_pixels_verified){throw "Invalid $phase scope or redstone proof."}
 if($Doors){
  $first=$phase -ceq $phases[0]
  if($f.registry_door_states_verified -ne 1280 -or !$f.collision_verified -or $f.headroom_refused -ne $first -or
     $b.door_toggles -ne 1 -or $b.rejections -ne [int]$first -or $b.cancellations){
   throw "Unexpected door registry, collision, headroom or interaction in $phase."
  }
  if($first){
   $names=@('blocked','oak_shut','oak_open','iron_shut','iron_open')
   $items=@('stone','oak_door','iron_door','redstone_block')|ForEach-Object {"/item replace entity @s hotbar.0 with minecraft:$_"}
   if($f.resume_verified -or $b.owned_count -ne 5 -or $b.ground_places -ne 4 -or $b.places -ne 5 -or $b.breaks -ne 2 -or
      ($f.submitted_commands -join '|') -cne ($items -join '|') -or
      $f.images[1].world_sha256 -ceq $f.images[2].world_sha256 -or $f.images[3].world_sha256 -ceq $f.images[4].world_sha256){
    throw 'Expected protected headroom, a manual upper-half toggle and powered iron door.'
   }
  }else{
   $names=@('resumed','unpowered','iron_removed','oak_closed','cleared')
   if(!$f.resume_verified -or !$m.resume_position_restored -or $s.world_id -cne $proofs[0].world_id -or
      $f.player_id -cne $proofs[0].player_id -or $s.run -ceq $proofs[0].run -or $b.owned_count -or $b.places -or
      $b.breaks -ne 3 -or @($f.submitted_commands).Count -or $f.images[4].world_pixels -or
      $f.images[2].world_sha256 -ceq $f.images[3].world_sha256){
    throw 'Expected command-free reopen, a lower-half toggle and complete removal from either half.'
   }
  }
 }elseif($Entrances){
  if($f.registry_access_states_verified -ne 992 -or $f.registry_waterlogged_refused -ne 640 -or !$f.collision_verified -or
     $b.gate_toggles -ne 1 -or $b.trapdoor_toggles -ne 1 -or $b.rejections -or $b.cancellations){
   throw "Unexpected gate or trapdoor coverage, collision or interaction in $phase."
  }
  if($phase -ceq $phases[0]){
   $names=@('gate_closed','gate_open','wood_closed','wood_open','iron_closed','iron_open')
   $items=@('oak_fence_gate','oak_trapdoor','iron_trapdoor','redstone_block')|ForEach-Object {"/item replace entity @s hotbar.0 with minecraft:$_"}
   if($f.resume_verified -or $b.owned_count -ne 4 -or $b.ground_places -ne 4 -or $b.places -ne 4 -or $b.breaks -or
      ($f.submitted_commands -join '|') -cne ($items -join '|') -or
      $f.images[0].world_sha256 -ceq $f.images[1].world_sha256 -or
      $f.images[2].world_sha256 -ceq $f.images[3].world_sha256 -or
      $f.images[4].world_sha256 -ceq $f.images[5].world_sha256){
    throw 'Expected visible gate, wood and powered iron trapdoor changes after four ground placements.'
   }
  }else{
   $names=@('resumed','unpowered','wood_shut','gate_shut','cleared')
   if(!$f.resume_verified -or !$m.resume_position_restored -or $s.world_id -cne $proofs[0].world_id -or
      $f.player_id -cne $proofs[0].player_id -or $s.run -ceq $proofs[0].run -or $b.owned_count -or $b.places -or
      $b.breaks -ne 4 -or @($f.submitted_commands).Count -or $f.images[0].world_sha256 -ceq $f.images[1].world_sha256){
    throw 'Expected command-free reopen, iron trapdoor power loss, two manual closures and four breaks.'
   }
  }
 }elseif($Repeaters){
  if($f.held_lock_ticks -lt 12 -or $b.button_presses -ne 0 -or $b.wire_toggles -ne 0 -or
     $b.rejections -ne [int]($phase -ceq $phases[0]) -or $f.bare_ground_refused -ne ($phase -ceq $phases[0]) -or
     $b.cancellations -ne 0){throw "Repeater support, lock or action evidence differs for $phase."}
  if($phase -ceq $phases[0]){
   $names=@('delay_1','delay_2','delay_3','delay_4','wrapped','idle','driving','locked','held')
   $items=@('stone','redstone_lamp','redstone_block','repeater','lever','repeater')|ForEach-Object {"/item replace entity @s hotbar.0 with minecraft:$_"}
   if($f.resume_verified -or $b.owned_count -ne 10 -or $b.places -ne 10 -or $b.breaks -ne 0 -or
      $b.lever_toggles -ne 2 -or $b.repeater_adjustments -ne 7 -or ($f.submitted_commands -join '|') -cne ($items -join '|') -or
      @($f.images[0..3].world_sha256|Sort-Object -Unique).Count -ne 4 -or
      $f.images[5].world_sha256 -ceq $f.images[6].world_sha256 -or $f.images[6].world_sha256 -ceq $f.images[7].world_sha256){
    throw 'Expected four visible delays, a powered lamp and a locked gate after removing the input signal.'
   }
  }else{
   $names=@('resumed','unlocked','detached','cleared')
   if(!$f.resume_verified -or !$m.resume_position_restored -or $f.world_id -cne $proofs[0].world_id -or
      $f.player_id -cne $proofs[0].player_id -or $s.run -ceq $proofs[0].run -or $b.owned_count -ne 0 -or
      $b.places -ne 0 -or $b.breaks -ne 7 -or $b.lever_toggles -ne 0 -or $b.repeater_adjustments -ne 0 -or
      @($f.submitted_commands).Count -ne 0 -or $f.images[0].world_sha256 -ceq $f.images[1].world_sha256){
    throw 'Expected command-free lock recovery, unlock, support loss and cleanup.'
   }
  }
 }elseif($phase -ceq 'redstone'){
  $names=@('wall','pressed','released','floor','floor_pressed','powered','lever_off','lever_on','wire_cross','wire_dot','wire_power','wire_dark','wire_saved')
  $items=@('redstone_lamp','oak_button','stone_button','redstone_block','lever','redstone_lamp','stone','redstone','lever')|ForEach-Object {"/item replace entity @s hotbar.0 with minecraft:$_"}
  if($f.resume_verified -or $b.owned_count -ne 8 -or $b.places -ne 9 -or $b.breaks -ne 1 -or $b.button_presses -ne 2 -or
     $b.lever_toggles -ne 3 -or $b.wire_toggles -ne 2 -or $f.images[6].world_sha256 -ceq $f.images[7].world_sha256 -or
     $f.images[8].world_sha256 -ceq $f.images[9].world_sha256 -or $f.images[10].world_sha256 -ceq $f.images[11].world_sha256 -or
     ($f.submitted_commands -join '|') -cne ($items -join '|') -or $f.images[0].world_sha256 -ceq $f.images[1].world_sha256 -or
     $f.images[1].world_sha256 -ceq $f.images[2].world_sha256){throw 'Placement, button use, lever toggle or rendered state differs.'}
 }else{
  $names=@('resumed','wire_detached','lever_power','unpowered','ground_lever','ground_power','ground_removed','lever_relit','cleared')
  if(-not $f.resume_verified -or -not $m.resume_position_restored -or $f.world_id -cne $proofs[0].world_id -or
     $f.player_id -cne $proofs[0].player_id -or $s.run -ceq $proofs[0].run -or $b.owned_count -ne 0 -or
     $b.places -ne 1 -or $b.breaks -ne 5 -or $b.button_presses -ne 0 -or $b.lever_toggles -ne 3 -or $b.wire_toggles -ne 0 -or
     @($f.submitted_commands).Count -ne 0){
   throw 'Saved redstone build, command-free reopen or support removal differs.'
  }
 }
 if(($f.steps.stage -join '|') -cne ($names -join '|') -or ($f.images.stage -join '|') -cne ($names -join '|')){
  throw "Missing or reordered $phase steps."
 }
 for($i=0;$i -lt $names.Count;$i++){
  $name=$names[$i];$states=$expected[$name];$image=$f.images[$i];$step=$f.steps[$i];$meta=$image.metadata
  if(!$Doors -and $states.Count -eq 5){$states=$states+@($air,$air,$air)}
  $count=@($states|Where-Object {$_ -cne $air}).Count
  $isPowered=if($Entrances -or $Doors){$states[0] -ceq $raised}else{$states[0] -ceq $lit}
  $remotePowered=$states.Count -gt 5 -and $states[5] -ceq $lit
  if($Doors -and $count){
   $target=$meta.outline_position
   $y=if($name -cin 'unpowered','iron_removed','oak_closed'){64}else{65}
   $z=if($name -cin 'iron_shut','iron_open','resumed','unpowered'){1}else{-2}
   if($target.x -ne 2 -or $target.y -ne $y -or $target.z -ne $z){throw "Wrong door half under the crosshair for $name."}
  }
  if(($step.states -join '|') -cne ($states -join '|') -or $step.powered -ne $isPowered -or $step.remote_powered -ne $remotePowered -or
     $meta.world_id -cne $s.world_id -or $meta.world_blocks_fixture_stage -cne $name -or
     $meta.rendered_world_blocks -ne $count -or $meta.world_block_outline -ne ($count -gt 0) -or
     $meta.screen -ne 0 -or ($count -gt 0 -and $image.world_pixels -lt 100) -or
     $image.world_file -cne "redstone-$name-world.png" -or $image.file -cne "redstone-$name.png" -or
     (Get-RedstoneHash (Join-Path $d $image.world_file)) -cne $image.world_sha256 -or
     (Get-RedstoneHash (Join-Path $d $image.file)) -cne $image.sha256){throw "Invalid signal, states or frame for $name."}
 }
 $record=[ordered]@{phase=$phase;run=$s.run;world_id=$s.world_id;player_id=$f.player_id;steps=$f.steps
  button_presses=$b.button_presses;lever_toggles=$b.lever_toggles;wire_toggles=$b.wire_toggles;places=$b.places;breaks=$b.breaks;session_sha256=(Get-RedstoneHash $sessionFile)}
 if($Repeaters){
  $record.repeater_adjustments=$b.repeater_adjustments
  $record.held_lock_ticks=$f.held_lock_ticks
  $record.bare_ground_refused=$f.bare_ground_refused
 }
 if($Entrances){
  $record.gate_toggles=$b.gate_toggles
  $record.trapdoor_toggles=$b.trapdoor_toggles
  $record.collision_verified=$f.collision_verified
  $record.registry_access_states_verified=$f.registry_access_states_verified
  $record.registry_waterlogged_refused=$f.registry_waterlogged_refused
 }
 if($Doors){
  $record.door_toggles=$b.door_toggles
  $record.collision_verified=$f.collision_verified
  $record.headroom_refused=$f.headroom_refused
  $record.registry_door_states_verified=$f.registry_door_states_verified
 }
 $proofs+=$record
}
if(-not $verify){
 [ordered]@{schema=1;kind='minecome_gameplay_redstone_verification_v1';result='passed';run=$run;actual_minecraft=$true
  scripted_guest_input=$true;native_input_verified=$false;kcd_connected=$false;launches=$proofs}|
  ConvertTo-Json -Depth 12|Set-Content -LiteralPath (Join-Path $directory 'verification.json') -Encoding utf8NoBOM
}
if($Doors){Write-Output "GAMEPLAY_DOORS_PASS evidence=$directory"}
elseif($Entrances){Write-Output "GAMEPLAY_GATES_PASS evidence=$directory"}
else{Write-Output "GAMEPLAY_REDSTONE_PASS evidence=$directory"}
