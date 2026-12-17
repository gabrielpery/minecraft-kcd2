#Requires -Version 7.3
# Read-only, paired KCD2 engine, Minecraft render, publication and upload rates.
[CmdletBinding()]
param([Parameter(Mandatory)][string]$EvidenceDirectory,[string]$CompareWith)
$ErrorActionPreference='Stop'
Set-StrictMode -Version Latest
. (Join-Path $PSScriptRoot 'GameplayHudProfile.ps1')
$dir=Resolve-MineComeGameplayPath $EvidenceDirectory -InRuntime
function Read-PhaseFile([string]$Name){Read-MineComeGameplayJson (Join-Path $dir $Name)}
$proof=Read-PhaseFile 'verification.json'
$session=Read-PhaseFile 'gameplay-session.json'
$run=$proof.run
if($proof.result -cne 'passed' -or !$proof.normal_client_exit -or $run -cnotmatch '^[0-9a-f]{32}$'){throw 'Missing completed Play run.'}
$phases=@(Get-ChildItem -LiteralPath $dir -File -Filter 'courtyard-rate-*.json')
$count=$phases.Count
if($count -lt 1 -or $count -gt 9 -or @(Get-ChildItem -LiteralPath $dir -File -Filter 'rate-pan-*.json').Count -ne $count){
    throw 'Expected one to nine paired rate phases.'
}
if($session.run -cne $run -or $session.failure -or !$session.controls_released -or !$session.normal_shutdown_requested -or
   !$session.producer_finished -or $session.producer_failure -or $session.capture.pending_slots -ne 0 -or
   $session.input_events_applied -ne 0 -or $session.movement.source_pauses -or $session.movement.held_source_pauses -or
   !$session.movement.cleanup_complete -or $session.capture.render_paced_fps_sweep.Count -ne $count -or
   $proof.smoke_seconds -ne 54+20*($count-1)){throw 'Interrupted or incomplete rate comparison.'}

# Each periodic submission record immediately precedes its depth record.
# Retain both local clock stamps to exclude partially overlapping intervals.
$log=Resolve-MineComeGameplayPath (Join-Path $dir 'native-hud.log') -InRuntime
if((Get-Item -LiteralPath $log).Length -gt 16MB){throw 'Oversized native smoke log.'}
$frames=$previous=$null
$samples=@(foreach($line in [IO.File]::ReadLines($log)){
    if($line -cnotmatch '^(\d\d:\d\d:\d\d:\d\d\d) .*\[MineComeHudInput\] (\{.*\})$'){continue}
    $row=$Matches[2]|ConvertFrom-Json
    if($row.event -cnotin 'counters','host_depth'){continue}
    if($row.run -cne $run){throw 'Native counter run differs.'}
    $at=[datetime]::ParseExact($Matches[1],'HH:mm:ss:fff',[cultureinfo]::InvariantCulture).TimeOfDay.TotalMilliseconds
    if($row.event -ceq 'counters'){
        if($frames -or $row.uploaded -lt 0 -or $row.submitted -lt 0){throw 'Invalid submission report.'}
        $frames=$row;$stamp=$at
        continue
    }
    if(!$frames -or $row.strict_fallback -ne 0 -or $row.composited -ne $row.reprojected -or
       $row.considered -ne ($row.reprojected+$row.no_sample+$row.bad_view+$row.bad_source) -or
       ($previous -and ($row.considered -lt $previous.depth.considered -or $row.reprojected -lt $previous.depth.reprojected -or
        $frames.submitted -lt $previous.frames.submitted -or $frames.uploaded -lt $previous.frames.uploaded))){
        throw 'Inconsistent native frame counters.'
    }
    $previous=@{start=$stamp;end=$at;frames=$frames;depth=$row}
    $previous
    $frames=$null
})

function Measure-EngineRate($Pan){
    $marks=$Pan.markers
    if($Pan.tag -cnotmatch '^[0-9a-f]{32}$' -or ($marks.mark -join ',') -cne '3,8,13,18'){throw 'Invalid engine markers.'}
    foreach($mark in $marks){
        if($mark.frame -isnot [long] -or $mark.frame -lt 0 -or $mark.seconds -isnot [ValueType] -or
           ![double]::IsFinite($mark.seconds)){throw 'Invalid engine sample.'}
    }
    foreach($j in 1..3){
        $dt=$marks[$j].seconds-$marks[$j-1].seconds
        if(![double]::IsFinite($dt) -or [math]::Abs($dt-5) -gt .2 -or $marks[$j].frame -le $marks[$j-1].frame){
            throw 'Incomplete engine frame interval.'
        }
    }
    $fps=[math]::Round(($marks[-1].frame-$marks[0].frame)/($marks[-1].seconds-$marks[0].seconds),2)
    if($fps -ne $Pan.fps){throw 'Engine rate differs from marker counts.'}
    return $fps
}

$lastEnd=$lastSeq=0L
$tags=[Collections.Generic.HashSet[string]]::new()
$report=foreach($i in 1..$count){
    $rate=Read-PhaseFile "courtyard-rate-$i.json"
    $p=Read-PhaseFile "rate-pan-$i.json"
    foreach($item in $rate,$p){
        if($item.run -cne $run -or $item.phase -isnot [long] -or $item.phase -ne $i -or
           $item.fps_limit -isnot [long] -or $item.fps_limit -notin 0,60,70,80,90,100,120 -or $item.fps_limit -ne $rate.fps_limit){
            throw "Phase $i identity or limit differs."
        }
    }
    if($p.walking -isnot [bool] -or $p.walking -ne ($i -eq $count) -or !$tags.Add($p.pan.tag) -or
       $p.walking -ne ($p.pan.tag -ceq $run) -or $session.capture.render_paced_fps_sweep[$i-1] -ne $p.fps_limit){
        throw "Unexpected pan $i."
    }
    $kcd=Measure-EngineRate $p.pan
    $span=$rate.end_utc_ms-$rate.start_utc_ms
    $ms=$rate.elapsed_ms
    $headers=$p.last.utc-$p.first.utc
    if($rate.start_utc_ms -isnot [long] -or $rate.end_utc_ms -isnot [long] -or
       $p.first.utc -isnot [long] -or $p.last.utc -isnot [long] -or $p.first.seq -isnot [long] -or $p.last.seq -isnot [long] -or
       $rate.start_utc_ms -le $lastEnd -or ![double]::IsFinite($ms) -or [math]::Abs($ms-15000) -gt 500 -or
       [math]::Abs($span-$ms) -gt 200 -or [math]::Abs($headers-15000) -gt 500 -or
       [math]::Abs($rate.start_utc_ms-$p.first.utc) -gt 500 -or [math]::Abs($rate.end_utc_ms-$p.last.utc) -gt 500 -or
       $p.first.seq -le $lastSeq -or $p.last.seq -le $p.first.seq){throw "Phase $i clocks or sequences differ."}
    $lastSeq=$p.last.seq;$lastEnd=$rate.end_utc_ms
    foreach($n in $rate.renders,$rate.published,$rate.draws,$rate.orientation_samples){
        if($n -isnot [long] -or $n -le 0){throw "Missing phase $i frame samples."}
    }
    foreach($kind in 'draw','publish','orientation_publish'){
        $median=$rate."${kind}_p50_ms";$tail=$rate."${kind}_p95_ms"
        if($median -isnot [long] -or $tail -isnot [long] -or $median -lt 0 -or $median -gt $tail -or $tail -gt 1001){
            throw "Invalid $kind ages in phase $i."
        }
    }
    $published=$rate.published*1000/$ms
    # Older receipts and JVMs without per-thread CPU counters omit this
    # group. CPU time is distinct from the elapsed time of a server tick.
    $thread=$null
    if($rate.PSObject.Properties['threads']){
        $thread=$rate.threads
        foreach($field in 'server_ticks','server_cpu_ns','render_cpu_ns','simulation_chunks','view_chunks'){
            if(!$thread -or !$thread.PSObject.Properties[$field] -or $thread.$field -isnot [long] -or $thread.$field -lt 0){
                throw "Invalid thread counters in phase $i."
            }
        }
        if($thread.server_ticks -eq 0 -or $thread.simulation_chunks -notin (5..32) -or
           $thread.view_chunks -notin (2..32) -or $thread.server_cpu_ns -gt ($ms+50)*1e6 -or
           $thread.render_cpu_ns -gt ($ms+50)*1e6){throw "Invalid thread counters in phase $i."}
    }
    $headerRate=[math]::Round(($p.last.seq-$p.first.seq)*1000/$headers,2)
    if($headerRate -ne $p.guest_fps -or [math]::Abs($published-$headerRate) -gt [math]::Max(2,.05*$headerRate) -or
       $rate.orientation_samples -gt $rate.published -or $rate.published -gt $rate.renders+4 -or
       $rate.draws -gt $rate.renders+1){throw "Phase $i frame counts disagree."}

    # ReShade reports local time of day. Modulo handles crossing midnight.
    $origin=[DateTimeOffset]::FromUnixTimeMilliseconds($rate.start_utc_ms).LocalDateTime.TimeOfDay.TotalMilliseconds
    $inside=@(foreach($sample in $samples){
        $a=($sample.start-$origin+86400000)%86400000
        $b=($sample.end-$origin+86400000)%86400000
        if($a -gt 0 -and $a -le $b -and $b -lt $span){$sample}
    })
    if($inside.Count -lt 2){throw "Missing complete native interval in phase $i."}
    $first=$inside[0];$last=$inside[-1]
    $seconds=(($last.start-$first.start+86400000)%86400000)/1000
    $total=$last.depth.considered-$first.depth.considered
    $projected=$last.depth.reprojected-$first.depth.reprojected
    if($seconds -le 0 -or $seconds -gt 15 -or $total -le 0 -or $projected -gt $total){throw "Bad phase $i depth interval."}
    [pscustomobject]@{
        run=$run;phase=$i;fps_limit=$rate.fps_limit;walking=$p.walking;kcd_fps=$kcd
        render_fps=[math]::Round($rate.renders*1000/$ms,2);published_fps=[math]::Round($published,2);header_fps=$headerRate
        upload_fps=[math]::Round(($last.frames.uploaded-$first.frames.uploaded)/$seconds,2);native_seconds=$seconds
        considered=$total;reprojected=$projected;skipped_world_frames=$total-$projected
        coverage_percent=[math]::Round(100*$projected/$total,3)
        draw_p50_ms=$rate.draw_p50_ms;draw_p95_ms=$rate.draw_p95_ms
        publish_p50_ms=$rate.publish_p50_ms;publish_p95_ms=$rate.publish_p95_ms
        orientation_publish_p50_ms=$rate.orientation_publish_p50_ms;orientation_publish_p95_ms=$rate.orientation_publish_p95_ms
        orientation_samples=$rate.orientation_samples
        simulation_chunks=if($thread){$thread.simulation_chunks}
        view_chunks=if($thread){$thread.view_chunks}
        server_tps=if($thread){[math]::Round($thread.server_ticks*1000/$ms,2)}
        server_cpu_ms_per_tick=if($thread){[math]::Round($thread.server_cpu_ns/1e6/$thread.server_ticks,3)}
        render_cpu_ms_per_frame=if($thread){[math]::Round($thread.render_cpu_ns/1e6/$rate.renders,3)}
    }
}
if(!$CompareWith){$report;return}

# Compare the same sequence of workload phases. Use the engine clock in
# both directions. A faster inactive session can inflate the raw FPS delta.
function Get-SweepCost([string]$Folder,[object[]]$Rows){
    $last=$Rows[-1]
    $idle=Read-MineComeGameplayJson (Join-Path $Folder 'inactive-pan.json')
    $walk=(Read-MineComeGameplayJson (Join-Path $Folder "rate-pan-$($last.phase).json")).pan
    if($idle.run -cne $last.run -or $idle.active_engine.tag -cne $last.run -or
       ($idle.active_engine.markers.frame -join ',') -cne ($walk.markers.frame -join ',') -or
       ($idle.active_engine.markers.seconds -join ',') -cne ($walk.markers.seconds -join ',') -or
       $idle.read_only_camera_load -or (Measure-EngineRate $idle.active_engine) -ne $last.kcd_fps){
        throw 'Inactive comparison does not match the walking phase.'
    }
    $inactive=Measure-EngineRate ([pscustomobject]@{tag=$last.run;markers=$idle.markers;fps=$idle.inactive_pan_fps})
    $cost=[math]::Round(1000/$last.kcd_fps-1000/$inactive,3)
    if($cost -ne $idle.extra_ms_per_frame){throw 'Inactive comparison frame cost differs.'}
    return $cost
}
$other=Resolve-MineComeGameplayPath $CompareWith -InRuntime
$reference=@(& $PSCommandPath -EvidenceDirectory $other)
$current=@($report)
$previous=Read-MineComeGameplayJson (Join-Path $other 'gameplay-session.json')
if(!$session.world_id -or $previous.world_id -cne $session.world_id -or $previous.run -ceq $run -or
   $reference.Count -ne $count -or ($reference.fps_limit -join ',') -cne ($current.fps_limit -join ',')){
    throw 'Expected two distinct trials of the same world and ordered frame limits.'
}
foreach($folder in $dir,$other){
    $null=& (Join-Path $PSScriptRoot 'Test-GameplayCameraTurnEvidence.ps1') -EvidenceDirectory $folder -RequireContinuousTurns
}
$cost=Get-SweepCost $dir $current
$priorCost=Get-SweepCost $other $reference
for($i=0;$i -lt $count;$i++){
    $a=$reference[$i];$b=$current[$i]
    $sameRange=$null -ne $a.simulation_chunks -and $b.simulation_chunks -eq $a.simulation_chunks -and
        $b.view_chunks -eq $a.view_chunks
    [pscustomobject]@{
        run=$run;reference_run=$previous.run
        simulation_chunks=$b.simulation_chunks;reference_simulation_chunks=$a.simulation_chunks
        view_chunks=$b.view_chunks;reference_view_chunks=$a.view_chunks
        server_tps=$b.server_tps;server_cpu_ms_per_tick=$b.server_cpu_ms_per_tick
        server_cpu_delta_ms_per_tick=if($sameRange){[math]::Round($b.server_cpu_ms_per_tick-$a.server_cpu_ms_per_tick,3)}
        render_cpu_ms_per_frame=$b.render_cpu_ms_per_frame
        render_cpu_delta_ms_per_frame=if($sameRange){[math]::Round($b.render_cpu_ms_per_frame-$a.render_cpu_ms_per_frame,3)}
        phase=$b.phase;fps_limit=$b.fps_limit;walking=$b.walking
        kcd_fps=$b.kcd_fps;kcd_delta=[math]::Round($b.kcd_fps-$a.kcd_fps,2)
        render_fps=$b.render_fps;render_delta=[math]::Round($b.render_fps-$a.render_fps,2)
        published_fps=$b.published_fps;published_delta=[math]::Round($b.published_fps-$a.published_fps,2)
        orientation_p50_ms=$b.orientation_publish_p50_ms;p50_delta_ms=$b.orientation_publish_p50_ms-$a.orientation_publish_p50_ms
        orientation_p95_ms=$b.orientation_publish_p95_ms;p95_delta_ms=$b.orientation_publish_p95_ms-$a.orientation_publish_p95_ms
        skipped_world_frames=$b.skipped_world_frames
        extra_ms_per_frame=if($b.walking){$cost}
        extra_delta_ms=if($b.walking){[math]::Round($cost-$priorCost,3)}
    }
}
