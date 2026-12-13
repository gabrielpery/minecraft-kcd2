#Requires -Version 7.3
# Read-only replay of a Play smoke with a scripted camera sweep. Counters prove
# compositor execution. They cannot measure pixel error or physical input lag.
[CmdletBinding()]
param([Parameter(Mandatory)][string]$EvidenceDirectory)
$ErrorActionPreference='Stop'
Set-StrictMode -Version Latest
. (Join-Path $PSScriptRoot 'GameplayHudProfile.ps1')
$dir=Resolve-MineComeGameplayPath $EvidenceDirectory -InRuntime
function Read-Receipt([string]$Name){Read-MineComeGameplayJson (Join-Path $dir $Name)}
function Get-Distribution([double[]]$Values){
    if(!$Values.Count){throw 'Missing timing samples.'}
    [Array]::Sort($Values)
    if($Values[0] -lt 0 -or ![double]::IsFinite($Values[-1])){throw 'Invalid timing sample.'}
    [ordered]@{count=$Values.Count;p50=$Values[[math]::Ceiling(.50*$Values.Count)-1];p95=$Values[[math]::Ceiling(.95*$Values.Count)-1]}
}
$proof=Read-Receipt 'verification.json'
$launch=Read-Receipt 'play-launch.json'
$session=Read-Receipt 'gameplay-session.json'
$movement=Read-Receipt 'host-movement.json'
$run=$proof.run
if($run -cnotmatch '^[a-f0-9]{32}$' -or $proof.result -cne 'passed' -or !$proof.normal_client_exit -or
   !$proof.world_blocks_profile -or $proof.smoke_seconds -le 0 -or $launch.kind -cne 'minecome_play_saved_v1' -or
   $launch.target_pid -ne $proof.target_pid -or $launch.target_start_filetime -ne $proof.target_start_filetime -or
   $launch.instance -ne $proof.instance -or $launch.run -cne $run -or $session.run -cne $run -or
   $session.standalone -or $session.failure -or !$session.normal_shutdown_requested -or !$session.controls_released -or
   !$session.producer_finished -or $session.producer_failure -or $session.world_block_render_frames -le 0 -or
   $movement.Failure -or !$movement.ResourcesClosed -or $movement.Terminal.run -cne $run -or
   $movement.Terminal.result -cne 'explicit_stop' -or $movement.LastView.run -cne $run){throw 'Missing matching Play, world rendering or normal shutdown evidence.'}
$capture=$session.capture
# HudReadback.close deletes the fences for up to three in-flight slots on
# shutdown. Report those separately from real completed frame deliveries.
$outstanding=$capture.enqueued-$capture.completed
if($outstanding -lt 0 -or $outstanding -gt 3 -or $capture.pending_slots -ne 0 -or
   $capture.layer_buffers_reused -le 0 -or $capture.layer_buffers_allocated -le 0 -or
   $capture.completed -ne ($capture.layer_buffers_allocated+$capture.layer_buffers_reused)){
    throw 'Missing completed captures or buffer reuse.'
}

# ReShade writes local clock timestamps without a date. Support a midnight
# crossing but reject regressing counters and long gaps in this bounded check.
$previous=$null
$depth=$null
$final=$null
$seconds=0
$frames=0
$log=Resolve-MineComeGameplayPath (Join-Path $dir 'native-hud.log') -InRuntime
if((Get-Item -LiteralPath $log).Length -gt 16MB){throw 'Oversized native smoke log.'}
foreach($line in [IO.File]::ReadAllLines($log)){
    if($line -cnotmatch '^(\d\d:\d\d:\d\d:\d\d\d) .*\[MineComeHudInput\] (\{.*\})$'){continue}
    $time=$Matches[1]
    $row=$Matches[2]|ConvertFrom-Json
    if($row.event -notin 'counters','host_depth','final_counters'){continue}
    if($row.run -cne $run){throw 'Native counter run differs.'}
    if($row.event -ceq 'counters'){
        $stamp=[DateTime]::ParseExact($time,'HH:mm:ss:fff',[cultureinfo]::InvariantCulture).TimeOfDay
        if($previous){
            $dt=($stamp-$previousStamp).TotalSeconds
            if($dt -lt 0){$dt+=86400}
            if($dt -le 0 -or $dt -gt 15 -or $row.submitted -lt $previous.submitted){throw 'Invalid periodic counter interval.'}
            $seconds+=$dt
            $frames+=$row.submitted-$previous.submitted
        }
        $previous=$row
        $previousStamp=$stamp
    }elseif($row.event -ceq 'host_depth'){
        if($row.strict_fallback -ne 0 -or $row.reprojected -ne $row.composited -or
           $row.considered -ne ($row.reprojected+$row.no_sample+$row.bad_view+$row.bad_source) -or
           ($depth -and ($row.considered -lt $depth.considered -or $row.reprojected -lt $depth.reprojected))){
            throw 'World composition included fallback, or depth counters disagree.'
        }
        $depth=$row
    }else{$final=$row}
}
if(!$final -or !$depth -or $frames -le 0 -or $seconds -le 0 -or $depth.reprojected -le 0 -or
   $final.submitted -lt $previous.submitted){throw 'Incomplete live compositor evidence.'}

# Only count each acknowledged view once. Repeated polls do not constitute
# camera updates. The initial view before the scripted turn may face away.
$sweep=Read-Receipt 'sweep.json'
$tagged=$true
$last=$null
$changes=0
$views=@(foreach($v in $sweep){
    if(!$v.PSObject.Properties['run']){$tagged=$false}
    if(($v.PSObject.Properties['run'] -and $v.run -cne $run) -or $v.seq -lt 1 -or $v.seq -gt $movement.LastView.seq -or
       $v.x*$v.x+$v.z*$v.z -gt 1.001 -or $v.t -lt 0 -or $v.age -lt 0 -or ($last -and ($v.t -le $last.t -or $v.seq -lt $last.seq))){
        throw 'Invalid sweep sample or sequence.'
    }
    $changed=$last -and ($v.x -ne $last.x -or $v.z -ne $last.z)
    if($changed -and $v.seq -eq $last.seq){throw 'A single view had conflicting directions.'}
    if($changed){$changes++}
    if(!$last -or $v.seq -ne $last.seq){$v}
    $last=$v
})
$x=$views | Where-Object x -LT 0 | Measure-Object x -Minimum -Maximum
$z=$views | Measure-Object z -Minimum -Maximum
if($changes -lt 50 -or !$x.Count -or $x.Minimum -gt -.8 -or $x.Maximum -lt -.25 -or $z.Minimum -gt -.14 -or $z.Maximum -lt .14){
    throw 'The expected horizontal and vertical turns were not observed.'
}
$tail=$movement.ViewTiming.Samples
[pscustomobject][ordered]@{
    run=$run;normal_shutdown=$true;physical_input_verified=$false;visual_verified=$false
    periodic_host_fps=[math]::Round($frames/$seconds,2);periodic_frames=$frames;periodic_seconds=[math]::Round($seconds,3)
    final_submitted=$final.submitted;final_uploaded=$final.uploaded;final_dropped=$final.dropped
    considered=$depth.considered;reprojected=$depth.reprojected;strict_fallback=$depth.strict_fallback
    reprojected_percent=[math]::Round(100*$depth.reprojected/$depth.considered,3)
    no_sample=$depth.no_sample;bad_view=$depth.bad_view;bad_source=$depth.bad_source
    sweep_run_tagged=$tagged;sweep_views=$views.Count;sweep_direction_changes=$changes
    negative_x_range=@($x.Minimum,$x.Maximum);z_range=@($z.Minimum,$z.Maximum)
    sweep_first_observation_age_ms=Get-Distribution $views.age
    tail_request_to_aim_ms=Get-Distribution @(foreach($r in $tail){if($r.AimPublished){$r.AimPublicationUtcMs-$r.RequestedUtcMs}})
    tail_request_to_view_ms=Get-Distribution @(foreach($r in $tail){if($r.Published){$r.ViewPublicationUtcMs-$r.RequestedUtcMs}})
    completed_readbacks=$capture.completed;uncompleted_at_stop=$outstanding
    layer_buffers_allocated=$capture.layer_buffers_allocated;layer_buffers_reused=$capture.layer_buffers_reused
}
