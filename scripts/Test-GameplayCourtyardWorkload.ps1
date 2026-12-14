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
