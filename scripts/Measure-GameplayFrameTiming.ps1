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
    if($offset -ge 500 -and $offset -le $span){@{offset=$offset;timing=$timing}}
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
[pscustomobject]@{
    run=$proof.run;elapsed_ms=$elapsed;unavailable=$last.unavailable-$first.unavailable
    stages=$summary
}
