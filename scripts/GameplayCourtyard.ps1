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
