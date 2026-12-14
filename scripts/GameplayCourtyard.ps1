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
