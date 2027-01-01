# Evidence-only helpers. Keep the frame data out of the normal Play path.
# Keep all-start statistics, then split uniquely matched steps by the
# foreground state at dispatch. Older evidence has no focus sample.
function Measure-GameplayStartFocus($Joined){
 foreach($active in $true,$false){
    $times=@(foreach($item in $Joined){
        $flag=$item.step.PSObject.Properties['target_foreground']
        if($flag -and $flag.Value -is [bool] -and $flag.Value -eq $active){[long]$item.edge.camera_return_us}
    })
    $count=$times.Count
    if(!$count){continue}
    [array]::Sort($times)
    $median=($times[($count-1) -shr 1]+$times[$count -shr 1])/2000.0
    $p95=$times[[int][math]::Ceiling($count*.95)-1]/1000.0
    Write-Output "KCD_START_FOCUS foreground=$active count=$count camera_median_ms=$median camera_p95_ms=$p95"
 }
}

function Start-GameplayFrameSample($Context,[string]$Run,[bool]$Flight){
 if($Run -cnotmatch '\A[0-9a-f]{32}\z'){throw 'Bad movement test identity.'}
 $mode=$Flight.ToString().ToLowerInvariant()
 Invoke-MineComeProbeConsole $Context "#local ok=MineCome.GameplayMeasureFrames('$Run',$mode);System.LogAlways('[MineComeFrameStart] $Run '..tostring(ok))"|Out-Null
}
function Save-GameplayFrameSample($Context,$Capture,[string]$Directory,[string]$Run){
 $log=Read-MineComeProbeLog $Context $Capture.Offset
 $parts=@(Get-MineComeProbeReceipts $log 'MineComeFrameSample' $Run)
 if(!$parts.Count -or !$log.Contains("[MineComeFrameStart] $Run true")){throw 'No native frame samples for this run.'}
 $frames=[Collections.Generic.List[object]]::new()
 foreach($part in $parts){
  if($part.first -ne $frames.Count+1 -or $part.count -ne $parts[0].count -or $part.count -gt 1400){throw 'Unexpected frame sample sequence.'}
  foreach($row in $part.samples){
   if($row.Count -ne 17 -or $row[14] -notin 0,1 -or $row[15] -notin 0,1){throw 'Missing frame coordinates or motion flags.'}
   foreach($v in $row){if($v -isnot [ValueType] -or $v -is [bool] -or ![double]::IsFinite([double]$v)){throw 'Invalid native coordinate.'}}
   if($frames.Count -and ($row[0] -le $frames[$frames.Count-1][0] -or $row[10] -lt $frames[$frames.Count-1][10])){throw 'Native time or pose went backwards.'}
   $frames.Add($row)
  }
 }
 if($frames.Count -ne $parts[0].count -or $frames.Count -lt 16){throw 'Incomplete native movement capture.'}
 $record=[ordered]@{schema=1;kind='minecome_test_native_frames_v1';run=$Run
    fields=@('t','x','y','z','camera_x','camera_y','camera_z','target_x','target_y','target_z','seq','source_ms','received','duration','falling','stationary','timer')
    samples=$frames.ToArray()}
 $shots=@(Get-MineComeProbeReceipts $log 'MineComeGlideShot' $Run)
 if($shots.Count -gt 1){throw 'Multiple launch samples for a single flight.'}
 if($shots.Count){$record['shot']=$shots[0]}
 $record|ConvertTo-Json -Depth 6 -Compress|Out-File -LiteralPath (Join-Path $Directory 'native-frames.json') -Encoding utf8NoBOM -NoClobber
}
function Measure-GameplayFramePacing($Directory,$Run,[bool]$Flight,[switch]$LongWalk){
 $capture=Get-Content -LiteralPath (Join-Path $Directory 'native-frames.json') -Raw|ConvertFrom-Json -Depth 8
 if($capture.schema -ne 1 -or $capture.kind -cne 'minecome_test_native_frames_v1' -or $capture.run -cne $Run){throw 'Native frame run identity differs.'}
 $rows=$capture.samples
 # Use the horizontal path. Trim the acceleration and final coast by
 # distance, keeping pauses and slow frames inside the held-key interval.
 $dx=$rows[-1][1]-$rows[0][1];$dy=$rows[-1][2]-$rows[0][2]
 $length=[math]::Sqrt($dx*$dx+$dy*$dy)
 if($length -lt 3){throw "Native frame span too short ($length m)."}
 $dx/=$length;$dy/=$length
 $lo=0;$hi=$rows.Count-1
 for($i=0;$i -lt $rows.Count;$i++){
    $r=$rows[$i];$dist=($r[1]-$rows[0][1])*$dx+($r[2]-$rows[0][2])*$dy
    # F5 moves the camera 2.5 m in one frame. End the first-person
    # comparison at that intentional change, keeping all raw samples.
    if($Flight -and (($r[4]-$r[1])*($r[4]-$r[1])+($r[5]-$r[2])*($r[5]-$r[2])) -gt 1){$hi=$i-1;break}
    if($dist -lt .35){$lo=$i}
    if($dist -gt $length-1.0){$hi=$i-1;break}
 }
 if($hi-$lo -lt 12){throw 'Missing sustained movement window.'}
 $seconds=$rows[$hi][0]-$rows[$lo][0]
 $summary=[ordered]@{run=$Run;glide=$Flight;frames=$hi-$lo;duration_s=[math]::Round($seconds,3);path_m=[math]::Round($length,3)
    start=$lo;end=$hi;measured_m=[math]::Round(($rows[$hi][1]-$rows[$lo][1])*$dx+($rows[$hi][2]-$rows[$lo][2])*$dy,3)}
 if($LongWalk -and ($Flight -or $summary.measured_m -lt 28)){throw 'Less than 28 m of continuous native walking evidence.'}
 foreach($pair in @(@('feet',1),@('camera',4))){
    $offset=$pair[1]
    $v=(($rows[$hi][$offset]-$rows[$lo][$offset])*$dx+($rows[$hi][$offset+1]-$rows[$lo][$offset+1])*$dy)/$seconds
    if($v -le 0){throw 'No net movement during the test.'}
    $square=0.;$stalls=0;$longest=0.;$hold=0.;$maxDt=0.
    for($i=$lo+1;$i -le $hi;$i++){
      $a=$rows[$i-1];$b=$rows[$i];$dt=$b[0]-$a[0]
      $maxDt=[math]::Max($maxDt,$dt)
      $step=($b[$offset]-$a[$offset])*$dx+($b[$offset+1]-$a[$offset+1])*$dy
      if($step -le .0002){$stalls++;$hold+=$dt;$longest=[math]::Max($hold,$longest)}else{$hold=0.}
      $errorRatio=$step/($dt*$v)-1
      $square+=$dt*$errorRatio*$errorRatio
    }
    $summary[$pair[0]]=[ordered]@{speed_m_s=[math]::Round($v,3);stalled_frames=$stalls;longest_stall_ms=[math]::Round($longest*1000,1);
       longest_frame_ms=[math]::Round($maxDt*1000,1);speed_rms_pct=[math]::Round(100*[math]::Sqrt($square/$seconds),2)}
 }
 Write-Output ('KCD_FRAME_PACING '+($summary|ConvertTo-Json -Depth 4 -Compress))
}
