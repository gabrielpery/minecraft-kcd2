#Requires -Version 7.3
# Developer diagnostics only. CPU and GPU times overlap. The GPU samples
# arrive several frames late and are attributed to the sampled render path.
[CmdletBinding()]
param([Parameter(Mandatory)][string]$EvidenceDirectory)
$ErrorActionPreference='Stop'
Set-StrictMode -Version Latest
. (Join-Path $PSScriptRoot 'GameplayHudProfile.ps1')
$dir=Resolve-MineComeGameplayPath $EvidenceDirectory -InRuntime
$proof=& (Join-Path $PSScriptRoot 'Test-GameplayCameraTurnEvidence.ps1') -EvidenceDirectory $dir -RequireContinuousTurns
$sweep=Read-MineComeGameplayJson (Join-Path $dir 'sweep.json')
$origin=[DateTimeOffset]::FromUnixTimeMilliseconds($sweep[0].observed_utc_ms).LocalDateTime.TimeOfDay.TotalMilliseconds
$span=$sweep[-1].observed_utc_ms-$sweep[0].observed_utc_ms
$log=Resolve-MineComeGameplayPath (Join-Path $dir 'native-hud.log') -InRuntime
if((Get-Item -LiteralPath $log).Length -gt 16MB){throw 'Oversized native smoke log.'}
$names='stage_upload','record_copy','signal_copy','set_view','record_effects','gpu_copy','gpu_rotation','gpu_translation','gpu_empty'
$previous=$null
$inside=@(foreach($line in [IO.File]::ReadLines($log)){
    if($line -cnotmatch '^(\d\d:\d\d:\d\d:\d\d\d) .*\[MineComeHudInput\] (\{.*\})$'){continue}
    $stamp=[DateTime]::ParseExact($Matches[1],'HH:mm:ss:fff',[cultureinfo]::InvariantCulture).TimeOfDay
    $row=$Matches[2]|ConvertFrom-Json
    if($row.event -cne 'native_depth_profile' -or !$row.PSObject.Properties['frame_timing']){continue}
    if($row.run -cne $proof.run){throw 'Frame timing belongs to another session.'}
    $timing=$row.frame_timing
    if($timing.unavailable -isnot [long] -or $timing.unavailable -lt 0 -or
       ($previous -and $timing.unavailable -lt $previous.unavailable)){throw 'Invalid timestamp readiness counters.'}
    foreach($name in $names){
        $item=$timing.$name
        if($item.samples -isnot [long] -or $item.ns -isnot [long] -or $item.samples -lt 0 -or $item.ns -lt 0 -or
           ($previous -and ($item.samples -lt $previous.$name.samples -or $item.ns -lt $previous.$name.ns))){
            throw "Invalid cumulative frame timing for $name."
        }
    }
    $previous=$timing
    $offset=($stamp.TotalMilliseconds-$origin+86400000)%86400000
    if($offset -ge 500 -and $offset -le $span){@{offset=$offset;timing=$timing;locks=$row.categories}}
})
if($inside.Count -lt 2){throw 'No complete frame profile inside the pan. Enable MINECOME_DEPTH_PROFILE=1 before starting the tools.'}
for($i=1;$i -lt $inside.Count;$i++){
    $gap=$inside[$i].offset-$inside[$i-1].offset
    if($gap -le 0 -or $gap -gt 15000){throw 'Invalid pan sample interval.'}
}
$first=$inside[0].timing
$last=$inside[-1].timing
$elapsed=$inside[-1].offset-$inside[0].offset
$summary=[ordered]@{}
foreach($name in $names){
    $n=$last.$name.samples-$first.$name.samples
    $ns=$last.$name.ns-$first.$name.ns
    $summary[$name]=[ordered]@{samples=$n;mean_us=if($n){[math]::Round($ns/1000/$n,2)}}
}
# The list counters include the fast paths which finish without taking
# the device lock. Estimate aggregate thread time, including clock reads
# and excluding unlock. Do not add this to wall time or GPU durations.
$begin=$inside[0].locks
$end=$inside[-1].locks
$presents=$end.present.calls-$begin.present.calls
if($presents -le 0){throw 'No graphics presentations in the measured interval.'}
$locks=[ordered]@{}
foreach($name in $begin.PSObject.Properties.Name){
    $a=$begin.$name
    $b=$end.$name
    foreach($field in 'calls','samples','wait_ns','hold_ns'){
        if($a.$field -isnot [long] -or $b.$field -isnot [long] -or $a.$field -lt 0 -or $b.$field -lt $a.$field){
            throw "Invalid callback profile for $name.$field."
        }
    }
    $count=$b.calls-$a.calls
    $n=$b.samples-$a.samples
    $wait=$b.wait_ns-$a.wait_ns
    $hold=$b.hold_ns-$a.hold_ns
    if($n -gt $count -or (!$n -and ($wait -or $hold))){throw "Inconsistent profile sample count for $name."}
    $locks[$name]=[ordered]@{
        calls_per_frame=[math]::Round($count/$presents,2)
        samples=$n
        mean_wait_ns=if($n){[math]::Round($wait/$n,1)}
        mean_held_ns=if($n){[math]::Round($hold/$n,1)}
        estimated_thread_us_per_frame=if($n){[math]::Round(($wait+$hold)/1000/$n*$count/$presents,2)}
    }
}
[pscustomobject]@{
    run=$proof.run;elapsed_ms=$elapsed;unavailable=$last.unavailable-$first.unavailable
    stages=$summary;presents=$presents;callbacks=$locks
}
