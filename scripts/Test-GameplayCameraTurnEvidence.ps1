#Requires -Version 7.3
# Read-only replay of a Play smoke with a scripted camera sweep. Counters prove
# compositor execution. They cannot measure pixel error or physical input lag.
[CmdletBinding()]
param([Parameter(Mandatory)][string]$EvidenceDirectory,[switch]$RequireContinuousTurns,[switch]$RequireGpuDepth,[switch]$RequireInputWake)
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
function Assert-CameraTiming($Timing,[long]$Requests,[long]$Views){
    $aims=$Timing.request_to_aim_ms.count
    $pairs=$Timing.aim_to_view_ms.count
    if($Requests -lt 2 -or $Views -lt 2 -or $Views -gt $Requests -or
       $Timing.request_to_http_ms.count -ne $Requests -or $Timing.request_interval_ms.count -ne $Requests-1 -or
       $Timing.request_to_view_ms.count -ne $Views -or $Timing.view_interval_ms.count -ne $Views-1 -or
       $aims -gt $Requests -or $pairs -gt $aims -or $pairs -gt $Views -or $pairs -lt $Views+$aims-$Requests){
        throw 'Camera timing counts disagree with the completed requests or publications.'
    }
    foreach($name in 'request_interval_ms','request_to_http_ms','request_to_aim_ms','aim_to_view_ms','request_to_view_ms','view_interval_ms'){
        $d=$Timing.$name
        foreach($field in 'count','invalid','p50','p95','max'){
            if($d.$field -isnot [long] -or $d.$field -lt 0){throw "Invalid or unavailable camera timing $name.$field."}
        }
        if(!$d.count -or $d.invalid -or $d.p50 -gt $d.p95 -or $d.p95 -gt $d.max){throw "Inconsistent camera timing $name."}
    }
}
$proof=Read-Receipt 'verification.json'
$launch=Read-Receipt 'play-launch.json'
$session=Read-Receipt 'gameplay-session.json'
$movement=Read-Receipt 'host-movement.json'
$stream=Read-Receipt 'capture/stream-result.json'
$run=$proof.run
if($run -cnotmatch '^[a-f0-9]{32}$' -or $proof.result -cne 'passed' -or !$proof.normal_client_exit -or
   $stream.run -cne $run -or $stream.result -cne 'stopped' -or $stream.target_pid -ne $proof.target_pid -or
   !$proof.world_blocks_profile -or $proof.smoke_seconds -le 0 -or $launch.kind -cne 'minecome_play_saved_v1' -or
   $launch.target_pid -ne $proof.target_pid -or $launch.target_start_filetime -ne $proof.target_start_filetime -or
   $launch.instance -ne $proof.instance -or $launch.run -cne $run -or $session.run -cne $run -or
   $session.standalone -or $session.failure -or !$session.normal_shutdown_requested -or !$session.controls_released -or
   !$session.producer_finished -or $session.producer_failure -or $session.world_block_render_frames -le 0 -or
   $movement.Failure -or !$movement.ResourcesClosed -or $movement.Terminal.run -cne $run -or
   $movement.Terminal.result -cne 'explicit_stop' -or $movement.LastView.run -cne $run){throw 'Missing matching Play, world rendering or normal shutdown evidence.'}
$inputWake=$null
if($session.PSObject.Properties['input'] -and $session.input -and $session.input.PSObject.Properties['input_ready_opened']){
    $channel=$session.input
    if($channel.input_ready_opened -isnot [bool] -or $channel.input_ready_wakes -isnot [long] -or
       $channel.input_ready_timeouts -isnot [long] -or $channel.input_ready_wakes -lt 0 -or $channel.input_ready_timeouts -lt 0 -or
       (!$channel.input_ready_opened -and ($channel.input_ready_wakes -or $channel.input_ready_timeouts)) -or
       $session.input_cleanup_complete -isnot [bool] -or !$session.input_cleanup_complete){
        throw 'Invalid input wake counters or incomplete input cleanup.'
    }
    $inputWake=[ordered]@{opened=$channel.input_ready_opened;wakes=$channel.input_ready_wakes;timeouts=$channel.input_ready_timeouts}
}
if($RequireInputWake -and (!$inputWake -or !$inputWake.opened -or !$inputWake.wakes)){
    throw 'Expected an active input wake event during the camera test.'
}
$sideBlocks=$null
if($session.PSObject.Properties['side_block_draws'] -or $session.PSObject.Properties['side_block_culled']){
    $sideDraws=$session.side_block_draws
    $sideCulled=$session.side_block_culled
    if($sideDraws -isnot [long] -or $sideDraws -lt 0 -or $sideCulled -isnot [long] -or $sideCulled -lt 0){
        throw 'Invalid side panel block counts.'
    }
    $sideBlocks=[ordered]@{draws=$sideDraws;culled=$sideCulled
        saved_percent=if($sideDraws -or $sideCulled){[math]::Round(100.0*$sideCulled/($sideDraws+$sideCulled),2)}}
}
$capture=$session.capture
$worldReads=$null
if($capture.PSObject.Properties['direct_world_reads']){
    if($capture.direct_world_pairs -lt 0 -or $capture.direct_world_pairs -gt $capture.enqueued -or
       $capture.direct_world_discarded -lt 0 -or $capture.direct_world_busy_fallbacks -lt 0 -or
       $capture.direct_world_reads -ne ($capture.direct_world_pairs+$capture.direct_world_discarded)){
        throw 'Unaccounted direct world capture.'
    }
    $worldReads=[ordered]@{paired=$capture.direct_world_pairs;discarded=$capture.direct_world_discarded;busy=$capture.direct_world_busy_fallbacks}
    if($capture.PSObject.Properties['gpu_depth_packs']){
        $packs=$capture.gpu_depth_packs
        if($packs -isnot [long] -or $packs -lt 0 -or $packs -gt $capture.direct_world_reads -or
           ($packs -gt 0 -and (!$capture.storage_supported -or $capture.mapped_allocations -lt 1))){
            throw 'Inconsistent GPU depth transfer count.'
        }
        $worldReads.gpu_depth_packs=$packs
        $worldReads.direct_depth_reads=$capture.direct_world_reads-$packs
    }
}
if($RequireGpuDepth -and (!$worldReads -or !$worldReads.Contains('gpu_depth_packs') -or
   $worldReads.gpu_depth_packs -le $worldReads.discarded -or $worldReads.direct_depth_reads -ne 0)){
    throw 'Expected GPU packing for every direct world depth transfer.'
}
$replyCounts=$null
if($movement.ViewTiming.PSObject.Properties['DirectReplies']){
    $vt=$movement.ViewTiming
    # A prefetched reply can be admitted just before cancellation and still
    # be awaiting the normal pose pass. There is at most one such reply.
    $accepted=$vt.DirectReplies+$vt.LogReplies
    if($vt.DirectReplies -lt 0 -or $vt.LogReplies -lt 0 -or $accepted -lt $vt.Count -or $accepted -gt $vt.Count+1){
        throw 'Camera reply counts differ from completed requests.'
    }
    $replyCounts=[ordered]@{direct=$vt.DirectReplies;log=$vt.LogReplies}
    if($vt.PSObject.Properties['PosesWithView']){
        if($vt.PosesWithView -isnot [long] -or $vt.PosesJustBeforeView -isnot [long] -or
           $vt.PosesWithView -lt 0 -or $vt.PosesJustBeforeView -lt 0 -or
           $vt.PosesWithView+$vt.PosesJustBeforeView -gt $movement.PoseCount){throw 'Invalid pose scheduling counts.'}
        $replyCounts.poses_with_view=$vt.PosesWithView
        $replyCounts.poses_just_before_view=$vt.PosesJustBeforeView
    }
    if($vt.PSObject.Properties['PreparedReplies']){
        if($vt.PreparedReplies -lt 0 -or $vt.PreparedReplies -gt $vt.DirectReplies){throw 'Invalid prepared camera count.'}
        $replyCounts.prepared=$vt.PreparedReplies
    }
    if($vt.PSObject.Properties['CameraHttpRequests']){
        if($vt.CameraConnections -lt 0 -or $vt.CameraHttpRequests -lt $vt.CameraConnections -or
           $vt.CameraHttpRequests -gt $movement.RequestCount){throw 'Invalid camera transport counters.'}
        $replyCounts.http_requests=$vt.CameraHttpRequests
        $replyCounts.connections=$vt.CameraConnections
        if($vt.PSObject.Properties['DuplicatePoses']){
            if($vt.DuplicatePoses -lt 0){throw 'Invalid duplicate pose count.'}
            $replyCounts.duplicate_poses=$vt.DuplicatePoses
        }
    }
}
# HudReadback.close deletes the fences for up to three in-flight slots on
# shutdown. Report those separately from real completed frame deliveries.
$outstanding=$capture.enqueued-$capture.completed
$early=$null
if($capture.PSObject.Properties['idle_polls']){
    # Accepted retries are bounded inside the original vanilla wait.
    $pollLimit=if($stream.PSObject.Properties['frame_signals']){2}else{1}
    if($capture.PSObject.Properties['idle_poll_limit']){
        if($pollLimit -ne 2 -or $capture.idle_poll_limit -ne 3 -or $capture.third_polls -isnot [long] -or
           $capture.third_completions -isnot [long] -or $capture.third_polls -lt 0 -or
           3*$capture.third_polls -gt $capture.idle_polls -or $capture.third_completions -lt 0 -or
           $capture.third_completions -gt $capture.third_polls -or $capture.third_completions -gt $capture.idle_completions -or
           $capture.idle_polls-$capture.third_polls -gt 2*($capture.enqueued-$capture.post_flush_completions)){
            throw 'Invalid third readback poll accounting.'
        }
        $pollLimit=3
    }
    if($capture.idle_polls -lt 0 -or $capture.idle_polls -gt $pollLimit*($capture.enqueued-$capture.post_flush_completions) -or
       $capture.idle_completions -lt 0 -or $capture.idle_completions -gt $capture.idle_polls -or
       $capture.post_flush_completions -lt 0 -or
       ($capture.idle_completions+$capture.post_flush_completions) -gt $capture.completed){
        throw 'Invalid frame limiter readback counts.'
    }
    $early=[ordered]@{
        post_flush=$capture.post_flush_completions;idle_polls=$capture.idle_polls
        idle_completions=$capture.idle_completions
        later_completions=$capture.completed-$capture.post_flush_completions-$capture.idle_completions
    }
    if($pollLimit -eq 3){
        $early.third_polls=$capture.third_polls
        $early.third_completions=$capture.third_completions
    }
    if($capture.PSObject.Properties['pre_draw_polls']){
        if($capture.pre_draw_polls -isnot [long] -or $capture.pre_draw_completions -isnot [long] -or
           $capture.pre_draw_completions -lt 0 -or $capture.pre_draw_completions -gt $capture.pre_draw_polls -or
           $capture.pre_draw_completions -gt $early.later_completions -or $capture.pre_draw_completions -gt $capture.mapped_frames){
            throw 'Invalid mapped pre-draw readback counts.'
        }
        $early.pre_draw_polls=$capture.pre_draw_polls
        $early.pre_draw_completions=$capture.pre_draw_completions
        $early.later_completions-=$capture.pre_draw_completions
    }
}
# A completed raw capture may now lend its slot directly to the writer.
# Count each completion exactly once, even if the mailbox later drops it.
$borrowed=0L
$mappingReused=$false
if($capture.PSObject.Properties['storage_supported']){
    foreach($value in $capture.mapped_frames,$capture.mapped_allocations,$capture.mapping_fallbacks,$stream.mapped_frames){
        if($value -isnot [long] -or $value -lt 0){throw 'Invalid persistent readback counter.'}
    }
    $borrowed=$capture.mapped_frames
    $mappingReused=$borrowed -gt $capture.mapped_allocations
    if($capture.storage_supported -isnot [bool] -or $capture.mapping_fallbacks -gt 1 -or
       (!$capture.storage_supported -and ($capture.mapped_allocations -or $capture.mapping_fallbacks)) -or
       (!$capture.mapped_allocations -and $borrowed) -or
       $borrowed -gt $capture.direct_world_pairs -or $borrowed -gt $capture.completed -or
       $stream.mapped_frames -gt $borrowed -or $stream.mapped_frames -gt $stream.raw_layer_frames){
        throw 'Mapped layer counts disagree with completed and published frames.'
    }
}
if($outstanding -lt 0 -or $outstanding -gt 3 -or $capture.pending_slots -ne 0 -or
   $capture.layer_buffers_reused -lt 0 -or $capture.layer_buffers_allocated -lt 0 -or
   (!$capture.layer_buffers_allocated -and $capture.layer_buffers_reused) -or
   (!$capture.layer_buffers_reused -and !$mappingReused) -or
   $capture.completed -ne ($capture.layer_buffers_allocated+$capture.layer_buffers_reused+$borrowed)){
    throw 'Missing completed captures or buffer reuse.'
}
$timing=$stream.publication_timing
$publishedFps=$null
if($timing.PSObject.Properties['published_fps']){
    $rate=[double]$timing.published_fps
    if(![double]::IsFinite($rate) -or $rate -le 0 -or $timing.publication_span_ms -le 0 -or
       $timing.published_frames -ne $stream.published_frames -or
       [math]::Abs($rate*$timing.publication_span_ms/1000-($stream.published_frames-1)) -gt .001){
        throw 'Guest publication rate and frame count disagree.'
    }
    $publishedFps=[math]::Round($rate,2)
}

# ReShade writes local clock timestamps without a date. Support a midnight
# crossing but reject regressing counters and long gaps in this bounded check.
$previous=$null
$depth=$null
$final=$null
$seconds=0
$frames=0
$uploads=0
$samples=[Collections.Generic.List[object]]::new()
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
            if($dt -le 0 -or $dt -gt 15 -or $row.submitted -lt $previous.submitted -or $row.uploaded -lt $previous.uploaded){throw 'Invalid periodic counter interval.'}
            $seconds+=$dt
            $frames+=$row.submitted-$previous.submitted
            $uploads+=$row.uploaded-$previous.uploaded
        }
        $previous=$row
        $previousStamp=$stamp
    }elseif($row.event -ceq 'host_depth'){
        if($row.strict_fallback -ne 0 -or $row.reprojected -ne $row.composited -or
           $row.considered -ne ($row.reprojected+$row.no_sample+$row.bad_view+$row.bad_source) -or
           ($depth -and ($row.considered -lt $depth.considered -or $row.reprojected -lt $depth.reprojected))){
            throw 'World composition included fallback, or depth counters disagree.'
        }
        $surround=[bool]$row.PSObject.Properties['surround_frames']
        $adaptive=[bool]$row.PSObject.Properties['adaptive_frames']
        if($adaptive -and (!$surround -or $row.adaptive_frames -lt 0 -or $row.adaptive_frames -gt $row.surround_frames -or
            $row.rotation_frames -lt 0 -or $row.rotation_frames -gt $row.reprojected -or
            $row.full_height_frames -lt 0 -or $row.full_height_frames -gt $row.adaptive_frames -or
            ($depth -and ($row.rotation_frames -lt $depth.rotation_frames -or $row.adaptive_frames -lt $depth.adaptive_frames -or
             $row.full_height_frames -lt $depth.full_height_frames)))){
            throw 'Invalid adaptive camera counters.'
        }
        $compact=[bool]$row.PSObject.Properties['compact_frames']
        $shortRows=[bool]$row.PSObject.Properties['half_row_frames']
        if($shortRows -ne [bool]$row.PSObject.Properties['wide_row_frames'] -or
           ($depth -and $shortRows -ne [bool]$depth.PSObject.Properties['half_row_frames']) -or
           ($shortRows -and (!$compact -or $row.half_row_frames -lt 0 -or $row.wide_row_frames -lt 0 -or
            ($row.half_row_frames+$row.wide_row_frames+$row.compact_frames+$row.rotation_frames+$row.empty_frames) -gt $row.reprojected -or
            ($depth -and ($row.half_row_frames -lt $depth.half_row_frames -or $row.wide_row_frames -lt $depth.wide_row_frames))))){
            throw 'Invalid reduced geometry frame counts.'
        }
        $culled=[bool]$row.PSObject.Properties['offscreen_strips']
        if(($depth -and $culled -ne [bool]$depth.PSObject.Properties['offscreen_strips']) -or
           ($culled -and (!$compact -or !$adaptive -or $row.offscreen_strips -lt 0 -or
            $row.offscreen_strips -gt ($row.adaptive_frames-$row.full_height_frames) -or
            $row.offscreen_strips -gt ($row.reprojected-$row.rotation_frames-$row.empty_frames) -or
            ($depth -and $row.offscreen_strips -lt $depth.offscreen_strips)))){
            throw 'Invalid offscreen strip counters.'
        }
        if($compact -ne [bool]$row.PSObject.Properties['empty_frames'] -or
           ($depth -and $compact -ne [bool]$depth.PSObject.Properties['compact_frames']) -or
           ($compact -and (!$adaptive -or $row.compact_frames -lt 0 -or $row.empty_frames -lt 0 -or
             ($row.compact_frames+$row.empty_frames+$row.rotation_frames) -gt $row.reprojected -or
             ($depth -and ($row.compact_frames -lt $depth.compact_frames -or $row.empty_frames -lt $depth.empty_frames))))){
            throw 'Invalid compact camera counters.'
        }
        if($surround -ne [bool]$row.PSObject.Properties['reverse_frames'] -or
           ($depth -and $surround -ne [bool]$depth.PSObject.Properties['surround_frames'])){throw 'Incomplete directional counters.'}
        if($surround -and ($row.reverse_frames -lt 0 -or $row.reverse_frames -gt $row.surround_frames -or
            $row.surround_frames -gt $row.reprojected -or ($depth -and
            ($row.surround_frames -lt $depth.surround_frames -or $row.reverse_frames -lt $depth.reverse_frames)))){
            throw 'Directional counters disagree with projected frames.'
        }
        # Each native report writes the submission/upload counters immediately
        # before depth. Keep both timestamps to exclude partial sweep intervals.
        $stamp=[DateTime]::ParseExact($time,'HH:mm:ss:fff',[cultureinfo]::InvariantCulture).TimeOfDay
        $samples.Add(@{start=$previousStamp.TotalMilliseconds;end=$stamp.TotalMilliseconds;frames=$previous;depth=$row})
        $depth=$row
    }else{$final=$row}
}
if($depth -and $depth.reprojected -eq 0 -and $depth.PSObject.Properties['native_layout_missing'] -and
   $depth.native_layout_missing -gt 0){
    throw "No world projections in $($depth.considered) frames. Missing native layout on $($depth.native_layout_missing) draws. Check ReShade startup order."
}
$axes=$null
if($capture.PSObject.Properties['orientation_timing']){
    $axes=$capture.orientation_timing
    if($axes.draws -le 0 -or $axes.presentation_axes -le 0 -or $axes.presentation_axes -gt $axes.draws -or
       $axes.draw_p50_ms -lt 0 -or $axes.draw_p95_ms -lt $axes.draw_p50_ms -or
       $axes.original_p50_ms -lt $axes.draw_p50_ms -or $axes.original_p95_ms -lt $axes.draw_p95_ms -or
       $axes.original_p95_ms -lt $axes.original_p50_ms -or $axes.original_p95_ms -gt 250){
        throw 'Missing presentation axes or incoherent same-frame camera ages.'
    }
}
if(!$final -or !$depth -or $frames -le 0 -or $seconds -le 0 -or $depth.reprojected -le 0 -or
   $final.submitted -lt $previous.submitted -or $final.uploaded -lt $previous.uploaded -or
   $final.uploaded -gt $stream.published_frames){throw 'Incomplete live compositor evidence.'}
$staging=$null
$delivery=$null
if($final.PSObject.Properties['upload_age_p50_ms']){
    if($final.upload_age_p50_ms -lt 0 -or
       $final.upload_age_p95_ms -lt $final.upload_age_p50_ms -or $final.upload_age_p95_ms -gt 251){
        throw 'Invalid layered frame delivery counters.'
    }
    $delivery=[ordered]@{
        capture_to_upload_p50_ms=$final.upload_age_p50_ms
        capture_to_upload_p95_ms=$final.upload_age_p95_ms
    }
    if($stream.PSObject.Properties['frame_signals'] -and $final.PSObject.Properties['frame_wakes']){
        if($stream.frame_signals -lt 0 -or $stream.frame_signals -gt $stream.published_frames -or
           $final.frame_wakes -lt 0 -or $final.frame_wakes -gt $stream.frame_signals -or
           $final.frames_on_wake -lt 0 -or $final.frames_on_wake -gt $final.frame_wakes -or
           $stream.capture_to_publish_p50_ms -lt 0 -or $stream.capture_to_publish_p95_ms -gt 251 -or
           $stream.capture_to_publish_p50_ms -gt $stream.capture_to_publish_p95_ms){throw 'Invalid frame signal counters.'}
        $delivery.signals=$stream.frame_signals
        $delivery.wakes=$final.frame_wakes
        $delivery.frames_on_wake=$final.frames_on_wake
        $delivery.capture_to_publish_p50_ms=$stream.capture_to_publish_p50_ms
        $delivery.capture_to_publish_p95_ms=$stream.capture_to_publish_p95_ms
        if($stream.PSObject.Properties['raw_layer_frames']){
            if($stream.raw_layer_frames -lt 0 -or $stream.raw_layer_frames -gt $stream.published_frames){
                throw 'Invalid raw layer count.'
            }
            $delivery.raw_frames=$stream.raw_layer_frames
            if($capture.PSObject.Properties['storage_supported']){
                $delivery.mapped_frames=$stream.mapped_frames
                $delivery.mapping_fallbacks=$capture.mapping_fallbacks
                $delivery.heap_copy_bytes_avoided=1280L*720*12*$stream.mapped_frames
            }
        }
    }
}
if($final.PSObject.Properties['payload_bytes']){
    if($final.payload_bytes -ne 1280L*720*12*$final.uploaded -or $final.copied_bytes -le 0 -or
       $final.copied_bytes -gt $final.payload_bytes -or $final.metadata_only -lt 0 -or $final.metadata_only -ge $final.uploaded){
        throw 'GPU staging counters differ from accepted Play frames.'
    }
    $staging=[ordered]@{
        payload_bytes=$final.payload_bytes;copied_bytes=$final.copied_bytes
        saved_percent=[math]::Round(100*(1-$final.copied_bytes/$final.payload_bytes),2)
        identical_frames=$final.metadata_only
    }
    if($final.PSObject.Properties['worker_copies']){
        $copies=$final.uploaded-$final.metadata_only
        if($final.worker_copies -isnot [long] -or $final.worker_copies -lt 0 -or $final.worker_copies -gt $copies){
            throw 'Worker copies exceed staged images.'
        }
        $staging.worker_copies=$final.worker_copies
        $staging.render_copies=$copies-$final.worker_copies
    }
}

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
# The first half second includes the abrupt reversal into the pan. The last
# observation precedes camera reset. Earlier drivers did not save UTC times.
$pan=$null
$turnWindow=$null
if($sweep[0].PSObject.Properties['observed_utc_ms']){
    $origin=[DateTimeOffset]::FromUnixTimeMilliseconds($sweep[0].observed_utc_ms).LocalDateTime.TimeOfDay.TotalMilliseconds
    $span=$sweep[-1].observed_utc_ms-$sweep[0].observed_utc_ms
    if([math]::Abs($span-1000*($sweep[-1].t-$sweep[0].t)) -gt 500){throw 'Sweep clocks differ.'}
    # Bracket both abrupt cuts with full counter samples. Exclude initial
    # world attach, where the disposable player can spawn far from the host.
    $before=$null;$after=$null
    foreach($sample in $samples){
        $offset=(($sample.end-$origin+129600000)%86400000)-43200000
        if($offset -le -500){$before=$sample}
        if($offset -ge $span+500){$after=$sample;break}
    }
    if($before -and $after){
        $first=$before.depth;$last=$after.depth
        $turnWindow=[ordered]@{
            considered=$last.considered-$first.considered
            reprojected=$last.reprojected-$first.reprojected
            skipped_world_frames=($last.considered-$first.considered)-($last.reprojected-$first.reprojected)
            basis_rejections=$last.basis-$first.basis
            reverse_frames=if($surround){$last.reverse_frames-$first.reverse_frames}
            rotation_frames=if($adaptive){$last.rotation_frames-$first.rotation_frames}
            compact_frames=if($compact){$last.compact_frames-$first.compact_frames}
            half_row_frames=if($shortRows){$last.half_row_frames-$first.half_row_frames}
            wide_row_frames=if($shortRows){$last.wide_row_frames-$first.wide_row_frames}
            empty_frames=if($compact){$last.empty_frames-$first.empty_frames}
            offscreen_strips=if($culled){$last.offscreen_strips-$first.offscreen_strips}
            full_height_frames=if($adaptive){$last.full_height_frames-$first.full_height_frames}
        }
    }
    $inside=@(foreach($sample in $samples){
        $start=($sample.start-$origin+86400000)%86400000
        $end=($sample.end-$origin+86400000)%86400000
        if($start -ge 500 -and $start -le $end -and $end -le $span){$sample}
    })
    if($inside.Count -lt 2){throw 'No complete native counter interval inside the timed pan.'}
    $a=$inside[0];$b=$inside[-1]
    $duration=(($b.start-$a.start+86400000)%86400000)/1000
    $considered=$b.depth.considered-$a.depth.considered
    $projected=$b.depth.reprojected-$a.depth.reprojected
    if($duration -le 0 -or $considered -le 0 -or $projected -gt $considered){throw 'Invalid pan counters.'}
    $pan=[ordered]@{
        seconds=$duration;host_fps=[math]::Round(($b.frames.submitted-$a.frames.submitted)/$duration,2)
        upload_fps=[math]::Round(($b.frames.uploaded-$a.frames.uploaded)/$duration,2)
        considered=$considered;reprojected=$projected;skipped_world_frames=$considered-$projected
        surround_frames=if($surround){$b.depth.surround_frames-$a.depth.surround_frames}
        reverse_frames=if($surround){$b.depth.reverse_frames-$a.depth.reverse_frames}
    }
}
if($RequireContinuousTurns -and (!$tagged -or !$pan -or !$turnWindow -or
    $turnWindow.considered -lt $pan.considered -or $turnWindow.skipped_world_frames -ne 0 -or
    $turnWindow.basis_rejections -ne 0 -or $pan.skipped_world_frames -ne 0)){
    throw 'Camera turn coverage was incomplete. Replay without -RequireContinuousTurns to inspect the counters.'
}
$tail=$movement.ViewTiming.Samples
# Older receipts only have the 64-view tail. Never substitute that stationary
# tail for either a full run or the concurrent walk/turn window.
$cameraRun=$null;$cameraWalk=$null
if($movement.ViewTiming.PSObject.Properties['Run']){
    $cameraRun=$movement.ViewTiming.Run
    Assert-CameraTiming $cameraRun $movement.ViewTiming.Count $movement.ViewCount
    if([IO.File]::Exists((Join-Path $dir 'courtyard-walk.json'))){
        $walk=Read-Receipt 'courtyard-walk.json'
        $window=$movement.ViewTiming.Walk
        if(!$window -or $walk.run -cne $run -or $walk.started_utc_ms -isnot [long] -or $walk.ended_utc_ms -isnot [long] -or
           $walk.started_utc_ms -ge $walk.ended_utc_ms -or $walk.started_utc_ms -lt $sweep[0].observed_utc_ms-500 -or
           $walk.ended_utc_ms -gt $sweep[-1].observed_utc_ms -or $window.started_utc_ms -ne $walk.started_utc_ms -or
           $window.ended_utc_ms -ne $walk.ended_utc_ms){throw 'Walk camera timing does not match the recorded courtyard window.'}
        $cameraWalk=$window.timing
        Assert-CameraTiming $cameraWalk $cameraWalk.request_to_http_ms.count $cameraWalk.request_to_view_ms.count
        foreach($item in $cameraWalk.PSObject.Properties){
            $name=$item.Name
            if($item.Value.count -gt $cameraRun.$name.count -or $item.Value.max -gt $cameraRun.$name.max){
                throw "Walk camera timing exceeds full-run $name."
            }
        }
    }elseif($movement.ViewTiming.PSObject.Properties['Walk']){throw 'Missing guest walk receipt for camera timings.'}
}
[pscustomobject][ordered]@{
    run=$run;normal_shutdown=$true;physical_input_verified=$false;visual_verified=$false
    periodic_host_fps=[math]::Round($frames/$seconds,2);periodic_frames=$frames;periodic_seconds=[math]::Round($seconds,3)
    periodic_upload_fps=[math]::Round($uploads/$seconds,2);periodic_uploads=$uploads
    guest_published_fps=$publishedFps;guest_published=$stream.published_frames
    final_submitted=$final.submitted;final_uploaded=$final.uploaded;final_dropped=$final.dropped
    considered=$depth.considered;reprojected=$depth.reprojected;strict_fallback=$depth.strict_fallback
    skipped_world_frames=$depth.considered-$depth.reprojected;pan=$pan;including_turns=$turnWindow
    surround_frames=if($surround){$depth.surround_frames}
    adaptive_frames=if($adaptive){$depth.adaptive_frames}
    rotation_frames=if($adaptive){$depth.rotation_frames}
    compact_frames=if($compact){$depth.compact_frames}
    half_row_frames=if($shortRows){$depth.half_row_frames}
    wide_row_frames=if($shortRows){$depth.wide_row_frames}
    empty_frames=if($compact){$depth.empty_frames}
    offscreen_strips=if($culled){$depth.offscreen_strips}
    full_height_frames=if($adaptive){$depth.full_height_frames}
    gpu_staging=$staging;delivery=$delivery
    reverse_frames=if($surround){$depth.reverse_frames}
    reprojected_percent=[math]::Round(100*$depth.reprojected/$depth.considered,3)
    no_sample=$depth.no_sample;bad_view=$depth.bad_view;bad_source=$depth.bad_source
    sweep_run_tagged=$tagged;sweep_views=$views.Count;sweep_direction_changes=$changes
    negative_x_range=@($x.Minimum,$x.Maximum);z_range=@($z.Minimum,$z.Maximum)
    sweep_first_observation_age_ms=Get-Distribution $views.age
    # Include repeated observations here only. The reader of the current
    # aim file can see the same confirmed view between publications.
    sweep_poll_age_ms=Get-Distribution $sweep.age
    orientation_age_at_draw_ms=$axes
    camera_replies=$replyCounts;direct_world_readback=$worldReads;input_wake=$inputWake
    side_blocks=$sideBlocks
    movement_host_requests=$movement.RequestCount;published_views=$movement.ViewCount
    camera_run=$cameraRun;camera_walk=$cameraWalk
    tail_request_interval_ms=if($tail.Count -gt 1){
        Get-Distribution @(for($i=1;$i -lt $tail.Count;$i++){$tail[$i].RequestedUtcMs-$tail[$i-1].RequestedUtcMs})
    }
    tail_request_to_aim_ms=Get-Distribution @(foreach($r in $tail){if($r.AimPublished){$r.AimPublicationUtcMs-$r.RequestedUtcMs}})
    tail_aim_to_view_ms=Get-Distribution @(foreach($r in $tail){if($r.Published -and $r.AimPublished){$r.ViewPublicationUtcMs-$r.AimPublicationUtcMs}})
    tail_request_to_view_ms=Get-Distribution @(foreach($r in $tail){if($r.Published){$r.ViewPublicationUtcMs-$r.RequestedUtcMs}})
    completed_readbacks=$capture.completed;uncompleted_at_stop=$outstanding;early_readbacks=$early
    layer_buffers_allocated=$capture.layer_buffers_allocated;layer_buffers_reused=$capture.layer_buffers_reused
}
