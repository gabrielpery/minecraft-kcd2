# SPDX-License-Identifier: GPL-3.0-or-later
# Shared geometry for the disposable walking and turn replay.
function Get-GameplayCourtyard {
    foreach($x in -4..3){
        foreach($z in -4..3){
            if($x -ne -4 -and $z -ne 3){continue}
            foreach($y in 66..69){
                $type=if(($x+$z+$y)%2 -eq 0){'white_concrete'}elseif($y -eq 67){'bricks'}else{'black_concrete'}
                [pscustomobject]@{x=$x;y=$y;z=$z;state="minecraft:$type"}
            }
        }
    }
}
function Assert-GameplayCourtyard($Cells){
    $expect=@(Get-GameplayCourtyard | ForEach-Object {"$($_.x),$($_.y),$($_.z),$($_.state)"})
    $actual=@(foreach($cell in $Cells){
        if($cell.x -isnot [long] -or $cell.y -isnot [long] -or $cell.z -isnot [long]){throw 'Non-integer courtyard coordinate.'}
        "$($cell.x),$($cell.y),$($cell.z),$($cell.state)"
    })
    if($actual.Count -ne 60 -or (Compare-Object $expect $actual -CaseSensitive)){throw 'Unexpected courtyard block layout.'}
}

# A scripted sweep never arms a foreground input channel. Only a prepared
# disposable copy can be its writable instance, never Play or an arbitrary save.
function Assert-ScriptedCourtyard([string]$Root,[string]$Instance,$Fixture){
    $base=[IO.Path]::GetFullPath((Join-Path $Root 'runtime/gameplay'))
    $copy=Resolve-MineComeGameplayPath $Instance -InRuntime
    $source=Resolve-MineComeGameplayPath $Fixture.source_instance -InRuntime
    if([IO.Path]::GetDirectoryName($copy) -ine $base -or
       [IO.Path]::GetFileName($copy) -cnotmatch '^turn-courtyard-scripted-[a-f0-9]{32}$' -or
       $Fixture.kind -cne 'minecome_native_depth_fixture_preparation_v1' -or $Fixture.fixture_only -isnot [bool] -or
       !$Fixture.fixture_only -or $Fixture.destination_instance -ine $copy -or $source -ieq $copy -or
       $Fixture.run -cnotmatch '^[a-f0-9]{32}$' -or $Fixture.result -cne 'prepared_not_run'){
        throw 'Prepare a separate scripted courtyard copy in runtime/gameplay.'
    }
    Assert-GameplayCourtyard $Fixture.cells
    $ledger=Read-MineComeGameplayJson (Join-Path $copy 'saves/MineCome-Gameplay/minecome-blocks.json')
    if($ledger.kind -cne 'minecome_gameplay_block_ledger_v1' -or $ledger.world_id -cne $Fixture.world_id -or
       $ledger.patch_run -cne $Fixture.patch_run -or $ledger.patch_sha256 -cne $Fixture.patch_sha256){
        throw 'Courtyard save identity differs from its preparation record.'
    }
    Assert-GameplayCourtyard $ledger.blocks
}

# This proves publication and a changing native view, never composition.
# Physical Play keeps the stricter compositor and input evidence checks.
function Read-ScriptedCourtyardStream([string]$Directory,[switch]$RequireGpuDepth){
    $d=Resolve-MineComeGameplayPath $Directory -InRuntime
    $p=Read-MineComeGameplayJson (Join-Path $d 'verification.json')
    $s=Read-MineComeGameplayJson (Join-Path $d 'gameplay-session.json')
    $hostProof=Read-MineComeGameplayJson (Join-Path $d 'host-movement.json')
    $stream=Read-MineComeGameplayJson (Join-Path $d 'capture/stream-result.json')
    $pan=Read-MineComeGameplayJson (Join-Path $d 'courtyard-pan.json')
    $run=$p.run
    if($run -cnotmatch '^[a-f0-9]{32}$' -or $p.kind -cne 'minecome_gameplay_kcd_session_v1' -or
       $p.result -cne 'passed' -or !$p.normal_client_exit -or !$p.scripted_world -or !$p.courtyard_check -or
       !$p.world_blocks_profile -or !$p.explore_profile -or $p.combat_profile -or $p.smoke_seconds -ne 36 -or
       $s.run -cne $run -or $s.kind -cne 'minecome_gameplay_session_v1' -or $s.standalone -or !$s.scripted_world -or
       $s.failure -or $s.new_world -or !$s.normal_shutdown_requested -or !$s.controls_released -or
       !$s.producer_finished -or $s.producer_failure -or !$s.owned_window_hidden -or
       $s.input_connected -or $s.input_events_applied -or $s.input_armed_seen -or (Test-Path -LiteralPath (Join-Path $d 'arm.ini')) -or
       !$s.movement.cleanup_complete -or !$s.blocks.cleanup_complete -or !$s.movement.resume_position_restored -or
       $stream.run -cne $run -or $stream.result -cne 'stopped' -or $stream.target_pid -ne $p.target_pid -or
       $stream.target_start_filetime -ne $p.target_start_filetime -or $hostProof.Terminal.run -cne $run -or
       $hostProof.Terminal.result -cne 'explicit_stop' -or !$hostProof.ResourcesClosed -or $hostProof.Failure -or
       $hostProof.LastView.run -cne $run -or $pan.tag -cne $run -or ($pan.markers.mark -join ',') -cne '3,8,13,18'){
        throw 'Missing isolated courtyard stream, camera or normal save evidence.'
    }
    $layout=Read-MineComeGameplayJson (Join-Path $p.instance 'native-depth-fixture.json')
    Assert-ScriptedCourtyard $script:mcGameplayRoot $p.instance $layout
    if($s.world_id -cne $layout.world_id){throw 'Wrong courtyard world.'}
    $timing=$stream.publication_timing
    $capture=$s.capture
    $view=$hostProof.ViewTiming.Run.request_to_view_ms
    if($s.world_block_render_frames -lt 200 -or $capture.pending_slots -ne 0 -or $capture.enqueued -lt $capture.completed -or
       $capture.enqueued-$capture.completed -gt 3 -or $timing.published_frames -lt 200 -or
       $timing.published_frames -gt $capture.completed -or $timing.publication_span_ms -lt 30000 -or
       $view.count -lt 200 -or $view.invalid -or $view.p50 -lt 0 -or $view.p95 -lt $view.p50 -or
       ($RequireGpuDepth -and ($capture.gpu_depth_packs -le $capture.direct_world_discarded -or
        $capture.gpu_depth_packs -ne $capture.direct_world_reads))){throw 'Incomplete camera or guest GPU frame timing.'}
    $sweep=Read-MineComeGameplayJson (Join-Path $d 'sweep.json')
    $last=$null
    $changes=0
    foreach($v in $sweep){
        if($v.run -cne $run -or $v.seq -lt 1 -or $v.seq -gt $hostProof.LastView.seq -or
           $v.x*$v.x+$v.z*$v.z -gt 1.001 -or $v.age -lt 0 -or $v.age -gt 250 -or
           ($last -and ($v.t -le $last.t -or $v.seq -lt $last.seq -or $v.observed_utc_ms -lt $last.observed_utc_ms))){
            throw 'Invalid scripted sweep sample or sequence.'
        }
        if($last -and ($v.x -ne $last.x -or $v.z -ne $last.z)){
            if($v.seq -eq $last.seq){throw 'Conflicting sweep directions.'}
            $changes++
        }
        $last=$v
    }
    $x=$sweep | Where-Object x -LT 0 | Measure-Object x -Minimum -Maximum
    $z=$sweep | Measure-Object z -Minimum -Maximum
    if($changes -lt 50 -or !$x.Count -or $x.Minimum -gt -.8 -or $x.Maximum -lt -.25 -or
       $z.Minimum -gt -.14 -or $z.Maximum -lt .14){throw 'Expected horizontal and vertical turns were not observed.'}
    [pscustomobject]@{run=$run;sweep_run_tagged=$true;native_composition=$false;guest_fps=[math]::Round($timing.published_fps,2)
        rendered=$s.world_block_render_frames;pan_fps=$pan.fps;camera_ms=$view.p50;camera_p95_ms=$view.p95}
}

function Get-CourtyardCameraCommand([double]$Seconds){
    if(![double]::IsFinite($Seconds) -or $Seconds -lt 0 -or $Seconds -gt 22){throw 'Invalid pan time.'}
    $pan=.70+.60*[Math]::Sin(6.28*$Seconds*(.55+.018*$Seconds))
    $tilt=.2*[Math]::Sin(5*$Seconds)
    $x=-[math]::Sin($pan)*[Math]::Cos($tilt)
    $y=-[math]::Cos($pan)*[Math]::Cos($tilt)
    $z=[math]::Sin($tilt)
    "#local p=player:GetWorldPos();CryAction.SetViewCamera({x=p.x,y=p.y,z=p.z+1.62},{$x,$y,$z})"
}
# Pinned KCD2 System bindings as in kcd2/probes/timer_cadence_probe.lua.
# Piggyback on a normal camera request. Additional requests inside the
# measured window would perturb the timings we are trying to collect.
function Get-CourtyardPanMarker([string]$Tag,[int]$Mark){
    if($Tag -cnotmatch '^[0-9a-f]{32}$' -or $Mark -notin 3,8,13,18){throw 'Invalid courtyard marker identity.'}
    return ";System.LogAlways('[MineComePan] $Tag $Mark '..System.GetFrameID()..' '..string.format('%.9f',System.GetCurrTime()))"
}
function Measure-CourtyardPanMarkers([string]$Tag,[string]$Log){
    if($Tag -cnotmatch '^[0-9a-f]{32}$'){throw 'Invalid courtyard log identity.'}
    $rows=@(foreach($line in $Log.Split("`n")){
        if($line -cmatch "\[MineComePan\] $Tag (\d+) (\d+) (\d+\.\d+)\s*$"){
            [pscustomobject]@{mark=[int]$Matches[1];frame=[long]$Matches[2];seconds=[double]$Matches[3]}
        }
    })
    if(($rows.mark -join ',') -ne '3,8,13,18'){throw 'No matching game-thread pan markers.'}
    $rates=foreach($i in 1..3){
        $span=$rows[$i].seconds-$rows[$i-1].seconds
        $frames=$rows[$i].frame-$rows[$i-1].frame
        if(![double]::IsFinite($span) -or [math]::Abs($span-5) -gt .2 -or $frames -le 0){throw 'Incomplete frame measurements.'}
        [math]::Round($frames/$span,2)
    }
    [pscustomobject]@{tag=$Tag;fps=[math]::Round(($rows[3].frame-$rows[0].frame)/($rows[3].seconds-$rows[0].seconds),2);segments=$rates;markers=$rows}
}

function Measure-GameplayMovingTurns($Sweep,$Walk){
    # Use pose timestamps, not the time the polling loop noticed the file.
    # X and Z alone bound the chord from below, even if the omitted
    # component changes sign. Skip initial alignment and the return.
    $rates=[Collections.Generic.List[double]]::new()
    $fast=0
    $until=0L
    for($i=0;$i -lt $Sweep.Count-1;$i++){
        $s=$Sweep[$i]
        $start=$s.observed_utc_ms-$s.age
        if($start -lt $Walk.started_utc_ms+500){continue}
        for($j=$i+1;$j -lt $Sweep.Count;$j++){
            $t=$Sweep[$j]
            $end=$t.observed_utc_ms-$t.age
            $dt=$end-$start
            if($dt -lt 100){continue}
            if($dt -gt 150 -or $end -gt $Walk.ended_utc_ms){break}
            $travel=[math]::Sqrt([math]::Pow($s.eye.x-$t.eye.x,2)+[math]::Pow($s.eye.y-$t.eye.y,2))
            if($travel -ge .03){
                $chord=[math]::Sqrt([math]::Pow($s.x-$t.x,2)+[math]::Pow($s.z-$t.z,2))
                $rate=2*[math]::Asin([math]::Min(1.,$chord/2))*180/[math]::PI*1000/$dt
                $rates.Add($rate)
                # Count disjoint intervals so one fast step cannot pass.
                if($rate -ge 150 -and $start -ge $until){$fast++;$until=$end}
            }
            break
        }
    }
    if($fast -lt 5){throw "Insufficient fast camera turns while walking ($fast distinct intervals)."}
    $rates.Sort()
    [pscustomobject]@{fast=$fast;windows=$rates.Count;p95=[Math]::Round($rates[[Math]::Ceiling($rates.Count*.95)-1],1);peak=[Math]::Round($rates[-1],1)}
}
