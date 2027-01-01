# Live KCD camera + terrain, real Minecraft inputs/physics, no desktop hooks.
[CmdletBinding(DefaultParameterSetName='Live')]
param(
 [Parameter(Mandatory,ParameterSetName='Live')][string]$BundleDirectory,
 [Parameter(ParameterSetName='Live')][ValidateRange(72,1024)][int]$Metres=280,
 [Parameter(ParameterSetName='Live')][switch]$Effects,
 [Parameter(ParameterSetName='Live')][switch]$Circuit,
 [Parameter(ParameterSetName='Live')][switch]$MeasureStarts,
 [Parameter(ParameterSetName='Live')][switch]$MeasureStride,
 # Extend the on-foot phase across four tile widths before takeoff.
 [Parameter(ParameterSetName='Live')][switch]$LongWalk,
 [Parameter(ParameterSetName='Live')][switch]$Scenery,
 [Parameter(ParameterSetName='Live')][switch]$FileBridge,
 [Parameter(ParameterSetName='Live')][ValidateRange(-45,45)][int]$RouteDegrees=0,
 [Parameter(ParameterSetName='Live')][string]$JavaHome='C:/Program Files/Java/jdk-24',
 [Parameter(ParameterSetName='Live')][switch]$CommandTravel,
 [Parameter(Mandatory,ParameterSetName='Verify')][string]$VerifyEvidenceDirectory
)
. (Join-Path $PSScriptRoot 'powershell7.ps1')
if($PSVersionTable.PSVersion.Major -lt 7){
 $code=Invoke-MineComePowerShell7 -ScriptPath $PSCommandPath -BoundParameters $PSBoundParameters
 if($code -ne 0){throw "Exploration failed with exit code $code"}
 return
}
$ErrorActionPreference='Stop'
Set-StrictMode -Version Latest
if($CommandTravel -and $Circuit){throw 'CommandTravel and Circuit require separate exploration runs.'}
if($LongWalk){$MeasureStride=$true}
$root=Split-Path -Parent $PSScriptRoot
. (Join-Path $PSScriptRoot 'GameplayMovementHost.ps1')
. (Join-Path $PSScriptRoot 'KcdToolsProbeHelpers.ps1')
. (Join-Path $PSScriptRoot 'GameplayHudProfile.ps1')
. (Join-Path $PSScriptRoot 'GameplayFrameSample.ps1')

function Invoke-TravelCircuit($Probe,[string]$Directory,[string]$Run){
 # Match gameplay/movement_session.lua's live pitch mapping. The guest
 # publishes unit directions to the centres of its lamp and button.
 # The diagnostic turns the actor. It cannot submit a fabricated hit.
 $targets=@('lamp','switch')
 $done=Join-Path $Directory 'travel-circuit.done'
 $end=[DateTime]::UtcNow.AddSeconds(19)
 $targetIndex=0
 # A second cube on the near face must not overlap the actual player.
 # Match GameplayCircuitCheck's ground-distance predicate. Try shallower
 # views uphill. Only turn the actor, never insert a hit or move its feet.
 $aimPath=Join-Path $Directory 'gameplay-aim.json'
 $chosen=$false
 :surface foreach($degrees in -32,-26,-37){
  foreach($yawDegrees in -12,12,0,-23,23){
    Assert-MineComeProbeContext $Probe
    $sent=[DateTimeOffset]::UtcNow.ToUnixTimeMilliseconds()
    Invoke-MineComeProbeConsole $Probe "#player.actor:PlayerSetViewAngles({x=math.rad($degrees),y=0,z=math.rad($yawDegrees)})"|Out-Null
    for($n=0;$n -lt 4;$n++){
        Start-Sleep -Milliseconds 65
        $v=Read-GameplayAimSnapshot $aimPath -LiveRun $Run
        if($v.run -cne $Run -or $v.perspective -ne 0){throw 'Unexpected circuit terrain camera identity.'}
        if($v.utc_ms -le $sent -or !$v.known -or $v.direction.y -lt .65 -or $v.direction.z -gt -.3){continue}
        if($v.terrain_hit -and $v.distance*$v.direction.y -ge 2.25){
            Write-Output "KCD_CIRCUIT_TERRAIN pitch=$degrees yaw=$yawDegrees ray=$($v.seq)"
            $chosen=$true
            break surface
        }
    }
    if(Test-Path -LiteralPath (Join-Path $Directory 'travel-lamp.json')){$chosen=$true;break surface}
  }
 }
 if(!$chosen){throw 'No clear terrain with room for the second circuit block.'}
 while([DateTime]::UtcNow -lt $end){
    if((Test-Path -LiteralPath $done) -and (Get-Item $done).Length -eq 32){
        if($targetIndex -ne $targets.Count -or [IO.File]::ReadAllText($done) -cne $Run){throw 'Missing circuit view acceptance.'}
        return
    }
    if(Test-Path -LiteralPath (Join-Path $Directory 'gameplay-session.json')){throw 'Client stopped before completing the circuit.'}
    $targetFile=if($targetIndex -lt $targets.Count){Join-Path $Directory ('travel-'+$targets[$targetIndex]+'.json')}
    if($targetFile -and (Test-Path -LiteralPath $targetFile)){
        $target=Read-MineComeGameplayJson $targetFile
        if($target.run -cne $Run){throw 'Circuit check identity differs.'}
        $x=[double]$target.x;$y=[double]$target.y;$z=[double]$target.z
        $norm=$x*$x+$y*$y+$z*$z
        if(![double]::IsFinite($norm) -or [math]::Abs($norm-1) -gt .0001 -or $z -gt -.25 -or $y -gt .1){throw 'Invalid circuit eye direction.'}
        $yaw=[math]::Atan2(-$x,-$z)
        $angle=-[math]::Asin([math]::Clamp($y,-1.,1.))*180/[math]::PI
        $lo=0.;$hi=68.
        for($i=0;$i -lt 16;$i++){
            $mid=($lo+$hi)*.5;$t=[math]::Clamp(($mid-30)/38,0.,1.)
            if(($mid+21.95*$t*$t*(2-$t)) -lt $angle){$lo=$mid}else{$hi=$mid}
        }
        $pitch=-($lo+$hi)*[math]::PI/360
        # The tools actor applies its own horizontal offset. Correct against
        # the actual native view while the guest still raycasts the button.
        $wanted=$yaw
        for($attempt=0;$attempt -lt 4;$attempt++){
            $turn=[string]::Format([Globalization.CultureInfo]::InvariantCulture,
                '#player.actor:PlayerSetViewAngles({{x={0:R},y=0,z={1:R}}})',$pitch,$yaw)
            Assert-MineComeProbeContext $Probe
            $stamp=[DateTimeOffset]::UtcNow.ToUnixTimeMilliseconds()
            Invoke-MineComeProbeConsole $Probe $turn|Out-Null
            Start-Sleep -Milliseconds 190
            $pose=Read-GameplayAimSnapshot (Join-Path $Directory 'gameplay-aim.json') -LiveRun $Run
            if($pose.run -cne $Run -or $pose.perspective -ne 0){throw 'Circuit camera identity differs.'}
            if($pose.utc_ms -le $stamp){continue}
            $errorAngle=$wanted-[math]::Atan2(-$pose.direction.x,$pose.direction.y)
            if(![double]::IsFinite($errorAngle) -or [math]::Abs($errorAngle) -gt .3){throw 'Circuit camera moved outside the test.'}
            if([math]::Abs($errorAngle) -lt .003){break}
            $yaw+=$errorAngle
        }
        $targetIndex++
    }
    Start-Sleep -Milliseconds 45
 }
 throw 'Timed out waiting for the native-view circuit check.'
}

function Test-MineComeDownwardHit($View,[bool]$WithScenery){
 # Static surfaces above the measured ground can be the nearer hit. In
 # scenery mode check the native obstruction, without calling it bare terrain.
 # The native movement_session.lua aim ray is 4.5 metres long.
 return ((Test-GameplayTerrainNumber $View.range) -and $View.range -eq 4.5 -and
         (Test-GameplayTerrainNumber $View.distance) -and
         (Test-GameplayTerrainNumber $View.direction.z) -and (Test-GameplayTerrainNumber $View.camera_direction.z) -and
         $View.direction.z -ge -1.00001 -and $View.direction.z -lt -.99999 -and
         $View.camera_direction.z -ge -1.00001 -and $View.camera_direction.z -lt -.99999 -and
         $View.known -is [bool] -and $View.known -and $View.terrain_hit -is [bool] -and
         ($View.terrain_hit -or $WithScenery) -and $View.distance -gt 0 -and $View.distance -le $View.range)
}

function Test-MineComeTravelView($Probe,[string]$Directory,[string]$Run){
 $guest=Read-MineComeGameplayJson (Join-Path $Directory 'gameplay-ready.json')
 $stream=Read-MineComeGameplayJson (Join-Path $Directory 'capture/stream-ready.json')
 if($guest.run -cne $Run -or !$guest.new_world -or !$guest.scripted_world -or
    $stream.run -cne $Run -or $stream.session_kind -cne 'gameplay' -or
    $stream.target_pid -ne $Probe.GamePid -or $stream.target_start_filetime -cne $Probe.GameStartedUtc.ToFileTimeUtc().ToString()){
    throw 'Travel check requires its own matching test session.'
 }
 $ready=Join-Path $Directory 'travel.ready'
 $until=[DateTime]::UtcNow.AddSeconds(12)
 while(!(Test-Path -LiteralPath $ready) -or (Get-Item $ready).Length -lt 32){
    if([DateTime]::UtcNow -gt $until){throw 'Travel client did not signal readiness.'}
    Start-Sleep -Milliseconds 50
 }
 if([IO.File]::ReadAllText($ready) -cne $Run){throw 'Travel check identity changed.'}
 $aim=Join-Path $Directory 'gameplay-aim.json'
 $results=[Collections.Generic.List[object]]::new()
 # Inspected KCD2 Modding Tools 1.5.5 script_bind_2025_01_14
 # C_ScriptBind_Actor__PlayerSetViewAngles and Scripts/GameRules/SinglePlayer.lua.
 # Exercise the native actor limits. No desktop mouse or direct camera override.
 if($MeasureStride){
    Set-Content -LiteralPath (Join-Path $Directory 'travel-stride.request') -Value $Run -Encoding utf8NoBOM -NoNewline
    if($LongWalk){
       Set-Content -LiteralPath (Join-Path $Directory 'travel-long-walk.request') -Value $Run -Encoding utf8NoBOM -NoNewline
    }
 }
 if($MeasureStarts){
    Set-Content -LiteralPath (Join-Path $Directory 'travel-timing.request') -Value $Run -Encoding utf8NoBOM -NoNewline
 }
 if($CommandTravel){
    if($Run -cnotmatch '\A[a-f0-9]{32}\z'){throw 'Invalid command travel run.'}
    Set-Content -LiteralPath (Join-Path $Directory 'travel-command.request') -Value $Run -Encoding utf8NoBOM -NoNewline
 }
 if($Circuit){
    $path=Join-Path $Directory 'travel-circuit.request'
    Set-Content -LiteralPath $path -Value $Run -Encoding utf8NoBOM -NoNewline
 }
 $heading=-90+$RouteDegrees
 $a=$RouteDegrees*[math]::PI/180
 foreach($pitch in @(-75,85,0)){
    if($pitch -eq 0 -and $Circuit){Invoke-TravelCircuit $Probe $Directory $Run}
    Assert-MineComeProbeContext $Probe
    $until=[DateTime]::UtcNow.AddSeconds(6)
    $commandYaw=[double]$heading
    do{
        $sent=[DateTimeOffset]::UtcNow.ToUnixTimeMilliseconds()
        $turn=[string]::Format([Globalization.CultureInfo]::InvariantCulture,
            '#player.actor:PlayerSetViewAngles({{x=math.rad({0}),y=0,z=math.rad({1:R})}})',$pitch,$commandYaw)
        Invoke-MineComeProbeConsole $Probe $turn|Out-Null
        Start-Sleep -Milliseconds 240
        $v=Read-GameplayAimSnapshot $aim -LiveRun $Run
        if($v.schema -ne 3 -or $v.run -cne $Run -or $v.world_id -cne $guest.world_id -or $v.perspective -ne 0){throw 'Travel camera identity changed.'}
        $passed=$v.utc_ms -gt $sent -and $(if($pitch -lt 0){
            Test-MineComeDownwardHit $v ([bool]$Scenery)
        }elseif($pitch -gt 0){
            $v.direction.z -gt .99999 -and $v.camera_direction.z -gt .99999
        }else{
            ($v.direction.x*[math]::Cos($a)+$v.direction.y*[math]::Sin($a)) -gt .99999 -and [math]::Abs($v.camera_direction.z) -lt .01
        })
        if(!$passed -and $pitch -eq 0 -and $v.utc_ms -gt $sent -and [math]::Abs($v.camera_direction.z) -lt .01){
            $drift=$RouteDegrees-[math]::Atan2($v.direction.y,$v.direction.x)*180/[math]::PI
            if(![double]::IsFinite($drift) -or [math]::Abs($drift) -gt 25){throw 'Travel yaw outside the scripted alignment range.'}
            $commandYaw+=$drift
        }
        if(!$passed -and [DateTime]::UtcNow -gt $until){throw "Travel view failed at pitch $pitch. Direction $($v.direction), ray known=$($v.known), terrain=$($v.terrain_hit), distance=$($v.distance)."}
    }while(!$passed)
    if($pitch -eq 0){$v|Add-Member -NotePropertyName route_degrees -NotePropertyValue $RouteDegrees}
    $results.Add($v)
    Start-Sleep -Milliseconds 240
 }
 if($MeasureStride){Start-GameplayFrameSample $Probe $Run $false}
 $results|ConvertTo-Json -Depth 6|Out-File -LiteralPath (Join-Path $Directory 'travel-view.json') -Encoding utf8NoBOM -NoClobber
}

function Assert-CommandTravelProof($Session,$Verification,$Ack){
 $movement=$Session.movement
 $trip=$Session.fixture.command_travel
 if($Session.fixture.landing_verified -isnot [bool] -or !$Session.fixture.landing_verified -or
    $movement.travel_pending -isnot [bool] -or $movement.travel_pending -or
    !(Test-GameplayTerrainInteger $movement.command_refusals 0 0)){throw 'Command travel was refused, pending or airborne.'}
 foreach($field in 'command_travels','travel_confirmed_epoch','departure_ack_epoch','arrival_ack_epoch'){
    if(!(Test-GameplayTerrainInteger $movement.$field 2 2)){throw "Expected two completed travel legs in $field."}
 }
 $outbound=$trip.outbound;$inbound=$trip.inbound
 $epoch=0
 foreach($leg in $outbound,$inbound){
    $epoch++
    if($leg -isnot [pscustomobject] -or !(Test-GameplayTerrainInteger $leg.epoch $epoch $epoch) -or
       !(Test-GameplayTerrainInteger $leg.elapsed_ms 1 7000) -or !(Test-GameplayTerrainInteger $leg.samples 3 ([int]::MaxValue)) -or
       !(Test-GameplayTerrainNumber $leg.camera_error_m) -or $leg.camera_error_m -lt 0 -or $leg.camera_error_m -gt .20){
        throw "Invalid command travel epoch, timing or camera confirmation on leg $epoch."
    }
 }
 # The shared lifecycle file is replaced after each native readback. The
 # last receipt must confirm the return trip against this exact capture.
 if(!$Ack -or !(Test-GameplayTerrainInteger $Ack.schema 1 1) -or
    $Ack.kind -isnot [string] -or !$Ack.kind.Equals('minecome_gameplay_respawn_ack_v1') -or
    $Ack.lifecycle -isnot [string] -or !$Ack.lifecycle.Equals('arrive') -or
    !(Test-GameplayTerrainInteger $Ack.respawn_epoch 2 2) -or !(Test-GameplayTerrainInteger $Ack.utc_ms 1 ([long]::MaxValue)) -or
    !(Test-GameplayTerrainInteger $Ack.target_pid 1 ([int]::MaxValue)) -or $Ack.target_pid -ne $Verification.target_pid -or
    $Ack.target_start_filetime -isnot [string] -or !$Ack.target_start_filetime.Equals($Verification.target_start_filetime) -or
    $Ack.run -isnot [string] -or !$Ack.run.Equals($Session.run) -or
    $Ack.world_id -isnot [string] -or !$Ack.world_id.Equals($Session.world_id) -or
    $Ack.patch_run -isnot [string] -or !$Ack.patch_run.Equals($movement.patch_run) -or
    $Ack.patch_sha256 -isnot [string] -or !$Ack.patch_sha256.Equals($movement.patch_sha256)){
    throw 'Final command travel receipt differs from the native return, world or capture.'
 }
 Assert-GameplayTerrainFields $Ack @('schema','kind','run','world_id','target_pid','target_start_filetime','patch_run',
    'patch_sha256','lifecycle','respawn_epoch','from','target','utc_ms')
 foreach($point in $Ack.from,$Ack.target){Assert-GameplayTerrainFields $point @('x','y','z')}
 $checkpoint=$movement.resume_checkpoint
 foreach($point in $outbound,$inbound,$checkpoint,$Ack.from,$Ack.target){
    foreach($axis in 'x','y','z'){
        if(!(Test-GameplayTerrainNumber $point.$axis) -or [math]::Abs([double]$point.$axis) -ge 10000000){throw 'Invalid travel coordinate.'}
    }
 }
 $radius=[math]::Sqrt($outbound.x*$outbound.x+$outbound.z*$outbound.z)
 $dx=$inbound.x-$outbound.x;$dy=$inbound.y-$outbound.y;$dz=$inbound.z-$outbound.z
 if($radius -lt 30 -or $radius -gt 38 -or $outbound.x -le 0 -or $dx*$dx+$dz*$dz -le 144){
    throw 'The ground command did not reach a distinct captured column on the eastward route.'
 }
 $cx=$inbound.x-$checkpoint.x;$cy=$inbound.y-$checkpoint.y;$cz=$inbound.z-$checkpoint.z
 if($cx*$cx+$cy*$cy+$cz*$cz -gt .02*.02){throw 'The return did not reach the saved movement checkpoint.'}
 # Compare signed displacement to catch reversed or swapped axes. Guest
 # +Z maps to native -Y and guest vertical +Y maps to native +Z.
 $ex=$Ack.target.x-$Ack.from.x-$dx;$ey=$Ack.target.y-$Ack.from.y+$dz;$ez=$Ack.target.z-$Ack.from.z-$dy
 $errorM=[math]::Sqrt($ex*$ex+$ey*$ey+$ez*$ez)
 if($errorM -gt .02){throw 'Native command travel displacement differs from the Minecraft return.'}
 Write-Output "KCD_COMMAND_TRAVEL outbound_ms=$($outbound.elapsed_ms) inbound_ms=$($inbound.elapsed_ms) outbound_m=$radius native_error_m=$errorM camera_out_m=$($outbound.camera_error_m) camera_back_m=$($inbound.camera_error_m)"
}

if($PSCmdlet.ParameterSetName -eq 'Verify'){
 $saved=Resolve-MineComeGameplayPath $VerifyEvidenceDirectory -InRuntime
}else{
 $probe=Get-MineComeProbeContext
 if($MeasureStride){$frameProbe=New-MineComeProbeRun $probe 'walk-frames' (Join-Path $root 'kcd2/gameplay/cadence_fixture.lua') 'GameplayMeasureFrames'}
 $instance=Join-Path $root ('runtime/gameplay/travel-'+[guid]::NewGuid().ToString('N'))
 $saved=$null
 & (Join-Path $PSScriptRoot 'Start-GameplaySession.ps1') -BundleDirectory $BundleDirectory -InstanceDirectory $instance `
    -JavaHome $JavaHome -WorldBlocks -Explore -Scenery:$Scenery -ScriptedWorld -TravelMetres $Metres -GameplaySounds:$Effects -FileBridge:$FileBridge | ForEach-Object {
    if($_ -match '^GAMEPLAY_READY run=([a-f0-9]{32}) stop_file=(.+)$'){
        $id=$Matches[1];$dir=Split-Path -Parent $Matches[2]
        Test-MineComeTravelView $probe $dir $id
    }elseif($_ -match '^GAMEPLAY_SESSION_SAVED evidence=(.+)$'){$saved=$Matches[1]}
    Write-Host $_
 }
 if(!$saved){throw 'Missing saved travel session.'}
 if($MeasureStride){Save-GameplayFrameSample $probe $frameProbe $saved $id}
}
$s=Read-MineComeGameplayJson (Join-Path $saved 'gameplay-session.json')
$v=Read-MineComeGameplayJson (Join-Path $saved 'verification.json')
$hostState=Get-Content -LiteralPath (Join-Path $saved 'host-movement.json') -Raw|ConvertFrom-Json -Depth 32
$views=@(Read-MineComeGameplayJson (Join-Path $saved 'travel-view.json'))
$m=$s.movement;$f=$s.fixture
if($v.result -cne 'passed' -or !$v.normal_client_exit -or !$v.scripted_world -or $v.run -cne $s.run -or
   !$s.new_world -or !$s.scripted_world -or $s.input_armed_seen -or $s.input_connected -or $s.input_events_applied -ne 0 -or
   (Test-Path (Join-Path $saved 'arm.ini')) -or $s.failure -or !$s.owned_window_hidden -or
   !$s.controls_released -or !$s.producer_finished -or $s.producer_failure -or !$s.normal_shutdown_requested){throw 'Travel session ownership or cleanup failed.'}
$live=$PSCmdlet.ParameterSetName -eq 'Live'
$angle=if($views.Count -eq 3 -and $views[2].PSObject.Properties['route_degrees']){[int]$views[2].route_degrees}else{0}
$a=$angle*[math]::PI/180
if(($live -and ($angle -ne $RouteDegrees -or $Effects.IsPresent -ne $s.audio.effects_enabled -or $v.travel_metres -ne $Metres)) -or
   [Math]::Abs($angle) -gt 45 -or $views.Count -ne 3 -or @($views|Where-Object {$_.run -cne $s.run -or $_.world_id -cne $s.world_id}).Count -or
   !(Test-MineComeDownwardHit $views[0] ([bool]$hostState.Terrain.PSObject.Properties['ScenerySamples'])) -or $views[1].camera_direction.z -lt .99999 -or
   ($views[2].camera_direction.x*[math]::Cos($a)+$views[2].camera_direction.y*[math]::Sin($a)) -lt .998 -or $f.down_degrees -lt 89 -or $f.up_degrees -lt 89){throw 'Vertical aiming did not reach both games.'}
if($f.run -cne $s.run -or $f.kind -cne 'minecome_exploration_check_v1' -or $f.result -cne 'passed' -or
   $f.target_m -ne $v.travel_metres -or $v.travel_metres -lt 72 -or $f.return_distance_m -gt 18 -or $f.walk_m -lt 1.65 -or
   !$f.inventory_held -or $s.hotbar_scroll.steps -ne 2 -or $s.hotbar_scroll.discarded -ne 1 -or
   $m.world_id -cne $s.world_id -or $m.server_walk -lt $f.target_m-2 -or !$m.cleanup_complete -or $m.failure -or
   !$m.terrain_cells_valid -or $m.terrain_failure -or !$m.resume_checkpoint_present -or $m.resume_checkpoint.falling -or $m.resume_checkpoint.gliding -or
   $m.max_server_altitude -lt 26 -or $m.terrain_tiles -lt [math]::Floor($f.target_m/8)){throw 'Vanilla movement, controls, terrain or flight proof incomplete.'}
$walkRequest=Join-Path $saved 'travel-long-walk.request'
$longRequested=Test-Path -LiteralPath $walkRequest -PathType Leaf
if(($live -and $LongWalk.IsPresent -ne $longRequested) -or
   $longRequested -ne [bool]$f.PSObject.Properties['long_walk'] -or
   ($longRequested -and ((Get-Item -LiteralPath $walkRequest).Length -ne 32 -or
     [IO.File]::ReadAllText($walkRequest) -cne $s.run -or
     $f.long_walk -isnot [bool] -or !$f.long_walk -or $f.walk_m -lt 32))){
   throw 'Missing or mismatched long walk evidence.'
}
if($MeasureStride -or $longRequested -or $f.PSObject.Properties['measured_stride']){
    if(!$f.measured_stride -or $f.walk_m -lt 5){throw 'Sustained vanilla walk not observed.'}
    Measure-GameplayFramePacing $saved $s.run $false -LongWalk:$longRequested
}
if($f.PSObject.Properties['landing_verified']){
    if(!$f.landing_verified -or $m.resume_checkpoint.flying -or $m.server_flying -or $m.max_server_altitude -lt 76 -or
        $f.max_descent_step -lt 1.7){throw 'Expected high-altitude flight and a confirmed grounded checkpoint.'}
}elseif($live -or !$m.resume_checkpoint.flying){throw 'Missing the landing proof or the legacy airborne checkpoint.'}
if($hostState.Failure -or !$hostState.ResourcesClosed -or $hostState.Terminal.run -cne $s.run -or
   $hostState.Terminal.result -cne 'explicit_stop' -or !$hostState.Terminal.timers_cancelled -or !$hostState.Terminal.camera_restored -or
   $hostState.Terrain.CoverageDigest -cne $m.terrain_digest -or !$hostState.Terrain.CleanupComplete -or
   $hostState.Terrain.TileCount -ne $m.terrain_tiles){throw 'KCD motion, terrain digest or cleanup differs.'}
if($Scenery -or $hostState.Terrain.PSObject.Properties['ScenerySamples']){
    if($hostState.Terrain.ScenerySamples -lt 2 -or $m.scenery_samples -lt 2 -or $m.scenery_samples -gt $hostState.Terrain.ScenerySamples){
        throw 'Missing paired native scenery samples.'
    }
    Write-Output "KCD_STATIC_SCENERY downward_terrain=$($views[0].terrain_hit) downward_m=$($views[0].distance) published=$($hostState.Terrain.ScenerySamples) accepted=$($m.scenery_samples) host_refusals=$($hostState.Terrain.SceneryRefusals) guest_refusals=$($m.scenery_refusals) contact_steps=$($m.scenery_steps)"
}
$hasCircuit=$Circuit -or (Test-Path -LiteralPath (Join-Path $saved 'travel-circuit.request'))
$commandRequest=Join-Path $saved 'travel-command.request'
$hasCommands=Test-Path -LiteralPath $commandRequest
if(($live -and $CommandTravel.IsPresent -ne $hasCommands) -or ($hasCommands -and $hasCircuit) -or
   $hasCommands -ne ($null -ne $f.PSObject.Properties['command_travel']) -or
   (!$hasCommands -and $m.PSObject.Properties['command_travels'] -and $m.command_travels -ne 0)){
    throw 'Command travel request differs from the fixture or conflicts with the circuit route.'
}
if($hasCommands){
    $commandRequest=Resolve-MineComeGameplayPath $commandRequest -InRuntime
    if($s.run -isnot [string] -or $s.run -cnotmatch '\A[a-f0-9]{32}\z' -or
       (Get-Item -LiteralPath $commandRequest).Length -ne 32 -or ![IO.File]::ReadAllText($commandRequest).Equals($s.run)){
        throw 'Command travel request identity changed.'
    }
    $ackPath=Resolve-MineComeGameplayPath (Join-Path $saved 'respawn-ack.json') -InRuntime
    $travelProof=Assert-CommandTravelProof $s $v (Read-GameplayTerrainJsonFile $ackPath 4096)
}
if($hasCircuit){
    $b=$s.blocks
    if($f.circuit.steps -ne 12 -or !$f.circuit.lamp -or !$f.circuit.source -or $f.circuit.lamp -eq $f.circuit.source -or
        $f.circuit.unloaded -ne $f.circuit.returned -or ($v.travel_metres -ge 512 -and !$f.circuit.unloaded) -or
        $b.places -ne 3 -or $b.breaks -ne 2 -or $b.rejections -or
        $b.button_presses -ne 1 -or $b.queue_to_world_frame.count -ne 6 -or $b.failure -or
        [IO.File]::ReadAllText((Join-Path $saved 'travel-circuit.done')) -cne $s.run){throw 'Native circuit action, power, rendering or return proof incomplete.'}
}
$timingRequest=Join-Path $saved 'travel-timing.request'
$extended=Test-Path -LiteralPath $timingRequest
if(($live -and $MeasureStarts.IsPresent -ne $extended) -or
   ($extended -and ((Get-Item -LiteralPath $timingRequest).Length -ne 32 -or [IO.File]::ReadAllText($timingRequest) -cne $s.run))){
    throw 'Walking timing request differs.'
}
$responseCount=if($extended){48}else{12}
if($f.walking_response.Count -ne $responseCount -or @($f.walking_response|Where-Object {$_.guest_us -lt 1 -or $_.camera_return_us -lt $_.guest_us}).Count){throw 'Walking timing evidence differs.'}
$timeline=$live -or $null -ne $v.PSObject.Properties['memory_bridge']
if($timeline){
    if($v.memory_bridge -isnot [bool] -or $s.memory_bridge -isnot [bool] -or $s.memory_bridge -ne $v.memory_bridge -or
       ($live -and $FileBridge -and $v.memory_bridge) -or
       ($v.memory_bridge -and ($hostState.ViewTiming.Exchange.received -lt $hostState.PoseCount -or $hostState.ViewTiming.Exchange.published -lt 1))){
        throw 'Walking snapshot transport differs.'
    }
    $previous=0
    foreach($row in $f.walking_response){
        # Only compare monotonic values within one JVM. The UTC join below
        # is informative because a Windows clock step can skew it.
        if($row.aim_received_us -lt 1 -or $row.aim_wait_for_frame_us -lt 0 -or $row.press_utc_ms -le $previous -or
           $row.sample_request_utc_ms -lt $row.press_utc_ms-50 -or $row.sample_age_ms -lt -50 -or
           ($row.camera_return_us-$row.aim_received_us-$row.aim_wait_for_frame_us) -notin 0,1){
            throw 'Walking response clocks do not describe one received camera.'
        }
        $previous=$row.press_utc_ms
    }
}
if($extended){
    $fields=@('guest_us','camera_return_us','motion_to_camera_us')
    if($timeline){$fields+=@('aim_received_us','aim_wait_for_frame_us')}
    foreach($field in $fields){
        # Preserve the pairing for every start. A difference of two percentiles
        # mixes unrelated steps when the timing order changes.
        if($field -eq 'motion_to_camera_us'){
            $values=@($f.walking_response | ForEach-Object { $_.camera_return_us - $_.guest_us } | Sort-Object)
        }else{
            $values=@($f.walking_response.$field | Sort-Object)
        }
        $median=($values[23]+$values[24])/2000.0
        $p95=$values[45]/1000.0
        Write-Output "KCD_START_TIMING sample=$field count=48 median_ms=$median p95_ms=$p95"
    }
    if($timeline){
        # Join only a unique step after each edge and before its own
        # returned camera. Missing/ambiguous samples must remain unpaired.
        $joined=@(foreach($row in $f.walking_response){
            $match=@($hostState.ViewTiming.Pose.first_steps|Where-Object {
                $_.captured -ge $row.press_utc_ms -and $_.read -ge $_.captured -and
                $_.batch -ge $_.read -and $_.batch -le $row.sample_request_utc_ms
            })
            if($match.Count -ne 1){continue}
            $p=$match[0]
            [pscustomobject]@{server=$p.captured-$row.press_utc_ms;host=$p.batch-$p.captured;
                next_camera=$row.sample_request_utc_ms-$p.batch;paired=$p.paired;sample_age=$row.sample_age_ms;
                step=$p;edge=$row}
        })
        $count=$joined.Count
        if($count){
            Measure-GameplayStartFocus $joined
            # Keep the slowest complete pulse together. Whole-run maxima
            # often come from unrelated frames. Wall-clock joins below
            # are diagnostics only, never a deadline or a pass criterion.
            $slow=$joined|Sort-Object {$_.edge.camera_return_us} -Descending|Select-Object -First 1
            $pulse=$slow.edge;$step=$slow.step;$query=$pulse.sample_request_utc_ms
            $afterRequest=$pulse.aim_received_us/1000.0-($query-$pulse.press_utc_ms)
            Write-Output ("KCD_SLOW_START edge=$($pulse.press_utc_ms) total_ms=$($pulse.camera_return_us/1000.0) "+
                "server_ms=$($slow.server) read_ms=$($step.read-$step.captured) batch_ms=$($step.batch-$step.read) "+
                "to_returned_request_ms=$($slow.next_camera) to_guest_ms=$afterRequest frame_ms=$($pulse.aim_wait_for_frame_us/1000.0)")
            $poseTiming=$hostState.ViewTiming.Pose
            if($poseTiming.PSObject.Properties['start_views'] -and $step.PSObject.Properties['seq']){
                $views=@($poseTiming.start_views|Where-Object {$_.request -eq $query})
                if($views.Count -eq 1){
                    $sample=$views[0]
                    Write-Output ("KCD_SLOW_VIEW pose=$($step.seq) paired_view=$($step.view) returned_view=$($sample.seq) "+
                        "returned_pose=$($sample.pose) poll_ms=$($step.poll-$step.captured) validation_ms=$($step.read-$step.poll) "+
                        "http_ms=$($sample.response-$query) parsed_ms=$($sample.parsed-$query) published_ms=$($sample.published-$query)")
                }
            }
            $markers=foreach($name in 'paired_start_writes','paired_start_views','solo_start_writes'){
                if($hostState.Terminal.PSObject.Properties[$name]){$hostState.Terminal.$name}else{'n/a'}
            }
            Write-Output "KCD_START_MATCHES transport=$(if($v.memory_bridge){'memory'}else{'files'}) count=$count paired=$(@($joined|Where-Object paired).Count) deferred=$($hostState.Terminal.deferred_step_views) same_tick=$($hostState.Terminal.same_tick_step_views) paired_writes=$($markers[0]) paired_views=$($markers[1]) solo_writes=$($markers[2])"
            $timing=$hostState.ViewTiming
            if($timing.PSObject.Properties['AdvancedTurnViews'] -and $timing.PSObject.Properties['PoseWake']){
                $wake=$timing.PoseWake
                Write-Output "KCD_START_WAKE turn_samples_advanced=$($timing.AdvancedTurnViews) step_samples_advanced=$($timing.AdvancedStepViews) follow_samples_advanced=$($timing.AdvancedFollowViews) pose_wakes=$($wake.wakes) during_camera_wait=$($wake.cameraInterrupts) timer_arms=$($wake.timerWaits) timer_fires=$($wake.timerFires)"
                if($timing.PSObject.Properties['JoinedWalkViews']){
                    Write-Output "KCD_WALK_VIEWS joined=$($timing.JoinedWalkViews) just_before=$($timing.PosesJustBeforeView)"
                }
                if($wake.PSObject.Properties['walkWakes']){
                    Write-Output "KCD_WALK_WAKE host_idle=$($wake.walkWakes) late=$($wake.walkLate)"
                }
            }
            foreach($field in 'server','host','next_camera','sample_age'){
                $values=@($joined.$field|Sort-Object)
                $median=($values[[int][math]::Floor(($count-1)/2)]+$values[[int][math]::Floor($count/2)])/2.0
                $p95=$values[[int][math]::Ceiling($count*.95)-1]
                Write-Output "KCD_START_SLICE sample=$field count=$count median_ms=$median p95_ms=$p95"
            }
        }
    }
}
if($s.audio.effects_enabled -and ($s.audio.sources_submitted.music -ne 0 -or $s.audio.terrain_step_requests -lt 1 -or $s.audio.inventory_cue_requests -lt 2 -or
    $s.audio.sources_submitted.player -lt 1 -or $s.audio.sources_submitted.master -lt 2)){throw 'Missing in-game audio source submissions.'}
if($hasCommands){Write-Output $travelProof}
Write-Output "KCD_EXPLORATION_PASS metres=$($m.server_walk) tiles=$($m.terrain_tiles) evidence=$saved"
