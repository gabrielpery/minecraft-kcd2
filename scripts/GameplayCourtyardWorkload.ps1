#Requires -Version 7.3
# SPDX-License-Identifier: GPL-3.0-or-later
# Optional process accounting for the two timed courtyard pans. Only
# session participants are retained. No elevation or system trace is used.
function Get-CourtyardLoadSnapshot($Context,$Guest=$null) {
    $players=[ordered]@{game=@($Context.GamePid,$Context.GameStartedUtc.ToFileTimeUtc());bridge=@($PID,0)}
    if($Guest){
        if($Guest.target_pid -ne $Context.GamePid -or $Guest.target_start_filetime -ne $Context.GameStartedUtc.ToFileTimeUtc()){
            throw 'Workload stream target differs.'
        }
        $players.guest=@($Guest.producer_pid,[long]$Guest.producer_start_filetime)
    }
    $gpu=[Diagnostics.PerformanceCounterCategory]::new('GPU Engine').ReadCategory()['Utilization Percentage']
    $result=@{}
    foreach($key in $players.Keys){
        $id,$born=$players[$key]
        $process=[Diagnostics.Process]::GetProcessById($id)
        try{
            $start=$process.StartTime.ToFileTimeUtc()
            if($born -and $start -ne $born){throw "Workload process changed for $key."}
            $cpu=$process.TotalProcessorTime.Ticks
            $utc=[Diagnostics.Stopwatch]::GetTimestamp()
            $engines=@{}
            if($key -ne 'bridge'){
                foreach($name in $gpu.Keys){
                    if($name -notlike "pid_$($id)_*_engtype_3d"){continue}
                    $value=$gpu[$name].Sample
                    if($value.CounterType -ne [Diagnostics.PerformanceCounterType]::Timer100Ns){throw 'Unexpected GPU counter type.'}
                    $engines[$name]=@($value.TimeStamp100nSec,$value.RawValue)
                }
                if(!$engines.Count){throw "No Windows 3D engine counter for $key."}
            }
            $result[$key]=@{id=$id;start=$start;cpu=$cpu;timestamp=$utc;engines=$engines}
        }finally{$process.Dispose()}
    }
    return $result
}
function Measure-CourtyardLoad($Before,$After,$Pan){
    $frames=$Pan.markers[-1].frame-$Pan.markers[0].frame
    if($frames -le 0 -or $Before.Count -ne $After.Count){throw 'Missing workload interval.'}
    $result=[ordered]@{}
    foreach($key in $Before.Keys){
        $a=$Before[$key];$b=$After[$key]
        $seconds=($b.timestamp-$a.timestamp)/[double][Diagnostics.Stopwatch]::Frequency
        if($a.id -ne $b.id -or $a.start -ne $b.start -or $b.cpu -lt $a.cpu -or
           [math]::Abs($seconds-15) -gt .5 -or $a.engines.Count -ne $b.engines.Count){throw 'Invalid workload sample.'}
        $busy=0.0
        foreach($name in $a.engines.Keys){
            if(!$b.engines.ContainsKey($name)){throw '3D engine instance changed.'}
            $dt=$b.engines[$name][0]-$a.engines[$name][0]
            $ticks=$b.engines[$name][1]-$a.engines[$name][1]
            if([math]::Abs($dt/1e7-$seconds) -gt .1 -or $ticks -lt 0 -or $ticks -gt $dt){
                throw "Invalid GPU timer delta for $key. Counter interval $dt, active $ticks (100 ns units), process interval $seconds s."
            }
            $busy+=$ticks/[double]$dt
        }
        $result[$key]=[ordered]@{
            seconds=[math]::Round($seconds,3)
            cpu_cores=[math]::Round(($b.cpu-$a.cpu)/1e7/$seconds,3)
            cpu_ms_per_host_frame=[math]::Round(($b.cpu-$a.cpu)/1e4/$frames,3)
            engine_count=$a.engines.Count
            engine_3d_percent=if($a.engines.Count){[math]::Round($busy*100,2)}
            engine_3d_ms_per_host_frame=if($a.engines.Count){[math]::Round($busy*1000*$seconds/$frames,3)}
        }
    }
    return [pscustomobject]$result
}

# Compare the two stationary pans separately from walking. Only one
# captures input and composites the world. Report both producer rates
# so a slower guest cannot be mistaken for a host optimization.
function Compare-CourtyardComposition($Background,$Composed,[string]$Run){
    if($Run -cnotmatch '^[0-9a-f]{32}$' -or $Background.run -cne $Run -or $Composed.run -cne $Run -or
       $Background.phase -cne 'guest' -or $Composed.phase -cne 'composed' -or
       $Background.pan.tag -ceq $Composed.pan.tag -or $Background.last.seq -ge $Composed.first.seq -or
       $Background.last.utc -ge $Composed.first.utc){throw 'Composition comparison phases differ.'}
    foreach($axis in 'x','y','z'){
        $a=$Background.origin.$axis;$b=$Composed.origin.$axis
        if($a -isnot [ValueType] -or $b -isnot [ValueType] -or ![double]::IsFinite($a-$b) -or
           [Math]::Abs($a-$b) -gt .3){throw 'Composition comparison origins differ.'}
    }
    foreach($p in $Background,$Composed){
        $ms=$p.last.utc-$p.first.utc
        if($p.pan.tag -cnotmatch '^[0-9a-f]{32}$' -or $p.pan.tag -ceq $Run -or
           $ms -lt 14500 -or $ms -gt 15500 -or $p.first.seq -le 0 -or $p.last.seq -le $p.first.seq -or
           [math]::Round(($p.last.seq-$p.first.seq)*1000/$ms,2) -ne $p.guest_fps -or
           ![double]::IsFinite($p.pan.fps) -or $p.pan.fps -le 0){throw 'Composition comparison interval invalid.'}
    }
    [pscustomobject]@{
        background_fps=$Background.pan.fps;composed_fps=$Composed.pan.fps
        background_guest_fps=$Background.guest_fps;composed_guest_fps=$Composed.guest_fps
        difference_ms_per_frame=[math]::Round(1000/$Composed.pan.fps-1000/$Background.pan.fps,3)
    }
}
