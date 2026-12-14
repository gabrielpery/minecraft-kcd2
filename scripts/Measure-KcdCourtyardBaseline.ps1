#Requires -Version 7.3
# SPDX-License-Identifier: GPL-3.0-or-later
# Repeat the pan on the same test process after the guest has shut down.
# This is a comparison against idle installed Play, not an unmodified game.
[CmdletBinding()]
param([Parameter(Mandatory)][string]$EvidenceDirectory,[Parameter(Mandatory)][int]$ExpectedGamePid)
$ErrorActionPreference='Stop'
Set-StrictMode -Version Latest
. (Join-Path $PSScriptRoot 'GameplayHudProfile.ps1')
. (Join-Path $PSScriptRoot 'KcdToolsProbeHelpers.ps1')
$dir=Resolve-MineComeGameplayPath $EvidenceDirectory -InRuntime
$live=& (Join-Path $PSScriptRoot 'Test-GameplayCameraTurnEvidence.ps1') -EvidenceDirectory $dir -RequireContinuousTurns
$proof=Read-MineComeGameplayJson (Join-Path $dir 'verification.json')
$walk=Read-MineComeGameplayJson (Join-Path $dir 'courtyard-walk.json')
$ctx=Get-MineComeProbeContext
if($walk.run -cne $proof.run -or $ctx.GamePid -ne $ExpectedGamePid -or
   $proof.target_pid -ne $ExpectedGamePid -or $ctx.GameStartedUtc.ToFileTimeUtc() -ne $proof.target_start_filetime){
    throw 'A completed courtyard run in this exact tools process is required.'
}
$bin=Split-Path -Parent $ctx.GamePath
Assert-MineComeGameplayNoArms $bin
$sweep=Read-MineComeGameplayJson (Join-Path $dir 'sweep.json')
$first=$sweep[0].eye
$points=foreach($s in $sweep){
    foreach($axis in 'x','y','z'){
        $n=$s.eye.$axis
        if($n -isnot [ValueType] -or ![double]::IsFinite($n) -or [math]::Abs($n) -gt 100000 -or
           [math]::Abs($n-$first.$axis) -gt 3){throw 'Expected a local walk.'}
    }
    [pscustomobject]@{t=$s.t;x=[double]$s.eye.x;y=[double]$s.eye.y;z=[double]$s.eye.z}
}
$tag=[guid]::NewGuid().ToString('N')
$index=0
$clock=[Diagnostics.Stopwatch]::StartNew()
$markAt=3
$calls=0
try{
    while($clock.Elapsed.TotalSeconds -lt 21){
        $t=$clock.Elapsed.TotalSeconds
        while($index+1 -lt $points.Count -and $points[$index+1].t -le $t){$index++}
        $eye=$points[$index]
        # Same public camera API and angular path as Test-KcdGameplayCameraTurn.
        $pan=.70+.60*[Math]::Sin(6.28*$t*(.55+.018*$t))
        $tilt=.2*[Math]::Sin(5*$t)
        $x=-[math]::Sin($pan)*[Math]::Cos($tilt)
        $y=-[math]::Cos($pan)*[Math]::Cos($tilt)
        $z=[math]::Sin($tilt)
        $code="#CryAction.SetViewCamera({x=$($eye.x),y=$($eye.y),z=$($eye.z)},{$x,$y,$z})"
        if($t -ge $markAt){
            # Pinned System bindings as in kcd2/probes/timer_cadence_probe.lua.
            $code+=";System.LogAlways('[MineComePan] $tag $markAt '..System.GetFrameID()..' '..string.format('%.9f',System.GetCurrTime()))"
            $markAt+=5
        }
        Invoke-MineComeProbeConsole $ctx $code
        $calls++
        Start-Sleep -Milliseconds 12
    }
}finally{Invoke-MineComeProbeConsole $ctx '#CryAction.ResetToNormalCamera()'}
Invoke-MineComeProbeConsole $ctx "#System.LogAlways('[MineComePanEnd] $tag')"
$rows=@(foreach($line in Get-Content -LiteralPath $ctx.GameLog -Tail 300){
    if($line -match "\[MineComePan\] $tag (\d+) (\d+) ([\d.]+)"){
        [pscustomobject]@{mark=[int]$Matches[1];frame=[long]$Matches[2];seconds=[double]$Matches[3]}
    }
})
if(($rows.mark -join ',') -ne '3,8,13,18'){throw 'No matching game-thread pan markers.'}
$rates=foreach($i in 1..3){
    $span=$rows[$i].seconds-$rows[$i-1].seconds
    $frames=$rows[$i].frame-$rows[$i-1].frame
    if([math]::Abs($span-5) -gt .2 -or $frames -le 0){throw 'Incomplete frame measurements.'}
    [math]::Round($frames/$span,2)
}
[pscustomobject]@{run=$proof.run;live_pan_fps=$live.pan.host_fps;inactive_pan_fps=[math]::Round(($rows[3].frame-$rows[0].frame)/($rows[3].seconds-$rows[0].seconds),2);segments=$rates;calls=$calls;markers=$rows}
