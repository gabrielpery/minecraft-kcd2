#Requires -Version 7.3
# SPDX-License-Identifier: GPL-3.0-or-later
# Repeat the pan on the same test process after the guest has shut down.
# This is a comparison against idle installed Play, not an unmodified game.
[CmdletBinding()]
param([Parameter(Mandatory)][string]$EvidenceDirectory,[Parameter(Mandatory)][int]$ExpectedGamePid,
      [switch]$MeasureWorkload,[switch]$ReadOnlyCameraLoad)
$ErrorActionPreference='Stop'
Set-StrictMode -Version Latest
. (Join-Path $PSScriptRoot 'GameplayHudProfile.ps1')
. (Join-Path $PSScriptRoot 'KcdToolsProbeHelpers.ps1')
. (Join-Path $PSScriptRoot 'GameplayCourtyard.ps1')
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
$active=$null
$activePath=Join-Path $dir 'courtyard-pan.json'
if([IO.File]::Exists($activePath)){
    $record=Read-MineComeGameplayJson $activePath
    if($record.tag -cne $proof.run){throw 'Mismatched active pan tag.'}
    # Confirm the saved markers against the same process's log.
    if($record.log_offset -isnot [long] -or $record.log_offset -lt 0){throw 'Invalid active game log offset.'}
    $active=Measure-CourtyardPanMarkers $proof.run (Read-MineComeProbeLog $ctx $record.log_offset)
    if($active.fps -ne $record.fps -or ($active.markers.frame -join ',') -cne ($record.markers.frame -join ',') -or
       ($active.markers.seconds -join ',') -cne ($record.markers.seconds -join ',')){throw 'Live game log and saved pan differ.'}
}
$offset=(Get-Item -LiteralPath $ctx.GameLog).Length
$tag=[guid]::NewGuid().ToString('N')
$index=0
if($MeasureWorkload){
    . (Join-Path $PSScriptRoot 'GameplayCourtyardWorkload.ps1')
    $null=Get-CourtyardLoadSnapshot $ctx
}
$clock=[Diagnostics.Stopwatch]::new()
$reader=$null
$traffic=$null
if($ReadOnlyCameraLoad){
    # Isolate a second stream of loopback commands at Play's observed
    # cadence. No movement, XML publication or Minecraft process here.
    if(-not ('MineCome.Probes.GameplayToolsConnection' -as [type])){
        Add-Type -Path (Join-Path $PSScriptRoot 'GameplayToolsConnection.cs')
    }
    $cancel=[Threading.CancellationTokenSource]::new()
    $reader=Start-ThreadJob -ArgumentList $PSScriptRoot,$ctx,$clock,$cancel.Token -ScriptBlock {
        param($Scripts,$Context,$Timer,$Token)
        $ErrorActionPreference='Stop'
        . (Join-Path $Scripts 'KcdToolsProbeHelpers.ps1')
        $connection=[MineCome.Probes.GameplayToolsConnection]::new()
        try{
            $command='#local p=System.GetViewCameraPos();local d=System.GetViewCameraDir();local u=System.GetViewCameraUpDir();local f=System.GetViewCameraFov()'
            $path='/api/System/Console/ExecuteString?command='+[Uri]::EscapeDataString($command)
            $next=100.0
            $timed=0
            while(!$Token.IsCancellationRequested -and $Timer.Elapsed.TotalSeconds -lt 21){
                $remaining=$next-$Timer.Elapsed.TotalMilliseconds
                if($remaining -gt 0){Start-Sleep -Milliseconds ([int][math]::Ceiling($remaining));continue}
                Assert-MineComeProbeContext $Context
                $now=$Timer.Elapsed.TotalMilliseconds
                if($Token.IsCancellationRequested -or $now -ge 21000){break}
                $next=$now+24
                $null=Invoke-MineComeToolsRequest -PathAndQuery $path -TimeoutMilliseconds 150 -GameplayConnection $connection
                if($now -ge 3000 -and $now -lt 18000){$timed++}
            }
            [pscustomobject]@{requests=$connection.Requests;connections=$connection.Connections;timed_requests=$timed}
        }finally{$connection.Dispose()}
    }
}
$clock.Start()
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
            if($MeasureWorkload -and $markAt -eq 3){$before=Get-CourtyardLoadSnapshot $ctx}
            if($MeasureWorkload -and $markAt -eq 18){$after=Get-CourtyardLoadSnapshot $ctx}
            $code+=Get-CourtyardPanMarker $tag $markAt
            $markAt+=5
        }
        Invoke-MineComeProbeConsole $ctx $code
        $calls++
        Start-Sleep -Milliseconds 12
    }
}finally{
    if($reader){$cancel.Cancel()}
    try{Invoke-MineComeProbeConsole $ctx '#CryAction.ResetToNormalCamera()'}
    finally{
        if($reader){
            try{$traffic=Receive-Job -Job $reader -Wait -AutoRemoveJob -ErrorAction Stop}
            finally{$cancel.Dispose()}
        }
    }
}
if($ReadOnlyCameraLoad -and (!$traffic -or $traffic.timed_requests -lt 525 -or
   $traffic.timed_requests -gt 626 -or $traffic.connections -ne 1)){throw 'Unrepresentative camera traffic interval.'}
Invoke-MineComeProbeConsole $ctx "#System.LogAlways('[MineComePanEnd] $tag')"
$idle=Measure-CourtyardPanMarkers $tag (Read-MineComeProbeLog $ctx $offset)
[pscustomobject]@{run=$proof.run;live_pan_fps=$live.pan.host_fps;inactive_pan_fps=$idle.fps;segments=$idle.segments;calls=$calls;markers=$idle.markers
    read_only_camera_load=$traffic
    inactive_workload=if($MeasureWorkload){Measure-CourtyardLoad $before $after $idle}
    active_engine=$active;extra_ms_per_frame=if($active){[math]::Round(1000/$active.fps-1000/$idle.fps,3)}}
