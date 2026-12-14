#Requires -Version 7.3
# SPDX-License-Identifier: GPL-3.0-or-later
# Synthetic raw counter pairs, without process or graphics access.
$ErrorActionPreference='Stop'
Set-StrictMode -Version Latest
. (Join-Path $PSScriptRoot 'GameplayCourtyardWorkload.ps1')
function New-CounterFixture([int]$Seconds){
    $clock=$Seconds*[long][Diagnostics.Stopwatch]::Frequency
    $ticks=$Seconds*10000000L
    @{
        game=@{id=22;start=1;timestamp=$clock;cpu=4*$ticks;engines=@{'3d'=@($ticks,($ticks/2))}}
        bridge=@{id=44;start=2;timestamp=$clock;cpu=$ticks/4;engines=@{}}
    }
}
$before=New-CounterFixture 10
$pan=@{markers=@(@{frame=100},@{frame=1600})}
$ok=Measure-CourtyardLoad $before (New-CounterFixture 25) $pan
if($ok.game.cpu_cores -ne 4 -or $ok.game.cpu_ms_per_host_frame -ne 40 -or
   $ok.game.engine_3d_percent -ne 50 -or $ok.game.engine_3d_ms_per_host_frame -ne 5 -or
   $ok.bridge.cpu_cores -ne .25 -or $null -ne $ok.bridge.engine_3d_percent){throw 'Workload units differ.'}
$cases=@(
    {$after.game.id++}
    {$after.game.start++}
    {$after.game.timestamp+=[Diagnostics.Stopwatch]::Frequency}
    {$after.bridge.cpu=0}
    {$after.game.engines.Clear()}
    {$after.game.engines=@{renamed=@(250000000,125000000)}}
    {$after.game.engines['3d'][0]=100000000}
    {$after.game.engines['3d'][1]=0}
    {$after.game.engines['3d'][1]=250000000}
)
foreach($case in $cases){
    $after=New-CounterFixture 25
    & $case
    try{$null=Measure-CourtyardLoad $before $after $pan}
    catch{if($_.Exception.Message -match '^(Invalid workload|Invalid GPU|3D engine instance)'){continue};throw}
    throw "Invalid counter interval accepted for $case."
}
'PASS courtyard CPU and GPU units plus nine invalid counter intervals'

function New-StandingPanFixture([string]$Phase){
    $guest=$Phase -ceq 'guest'
    $first=if($guest){100}else{1200}
    $utc=if($guest){20000}else{40000}
    $frames=if($guest){900}else{899}
    @{
        run=$run;phase=$Phase;origin=@{x=1.0;y=2.0;z=3.0}
        pan=@{tag=if($guest){'b'*32}else{'c'*32};fps=if($guest){125}else{100}}
        first=@{seq=$first;utc=$utc};last=@{seq=$first+$frames;utc=$utc+15000}
        guest_fps=[math]::Round($frames/15,2)
    }
}
$run='a'*32
$background=New-StandingPanFixture guest
$composed=New-StandingPanFixture composed
$comparison=Compare-CourtyardComposition $background $composed $run
if($comparison.background_fps -ne 125 -or $comparison.composed_fps -ne 100 -or
   $comparison.background_guest_fps -ne 60 -or $comparison.composed_guest_fps -ne 59.93 -or
   $comparison.difference_ms_per_frame -ne 2){throw 'Composition rates or frame cost differ.'}
$invalidPans=@(
    {$background.run='d'*32}
    {$composed.phase='guest'}
    {$composed.pan.tag=$background.pan.tag}
    {$background.pan.tag=$run}
    {$composed.first.seq=$background.last.seq;$composed.last.seq=$composed.first.seq+899}
    {$composed.first.utc=$background.last.utc;$composed.last.utc=$composed.first.utc+15000}
    {$composed.origin.z+=.31}
    {$background.origin.y=[double]::NaN}
    {$background.last.utc+=1000;$background.guest_fps=56.25}
    {$composed.guest_fps=60}
    {$background.pan.fps=0}
    {$composed.pan.fps=[double]::PositiveInfinity}
)
foreach($case in $invalidPans){
    $background=New-StandingPanFixture guest
    $composed=New-StandingPanFixture composed
    & $case
    try{$null=Compare-CourtyardComposition $background $composed $run}
    catch{if($_.Exception.Message -like 'Composition comparison *'){continue};throw}
    throw "Invalid standing pan accepted for $case."
}
"PASS composition frame cost, distinct guest rates and $($invalidPans.Count) invalid standing pan pairs"
