#Requires -Version 7.3
# Run only on a disposable Prepare-NativeDepthFixture copy in a fresh tools
# game. Normally uses Play with foreground input. The explicit scripted
# courtyard uses the live camera and guest mapping without arming input.
[CmdletBinding()]
param([Parameter(Mandatory)][string]$InstanceDirectory,
      [Parameter(Mandatory)][int]$ExpectedGamePid,
      [ValidateSet('Wall','Pillars','Courtyard')][string]$Replay,
      [switch]$MeasureBaseline,[switch]$MeasureWorkload,[switch]$MeasureComposition,[switch]$RequireGpuDepth,[switch]$RequireInputWake,
      [switch]$WaitForNativeHud,[string]$ScriptedBundleDirectory,
      [ValidateCount(1,9)][ValidateSet(0,60,70,80,90,100,120)][int[]]$MinecraftFpsSweep)
$ErrorActionPreference='Stop'
Set-StrictMode -Version Latest
. (Join-Path $PSScriptRoot 'GameplayHudProfile.ps1')
. (Join-Path $PSScriptRoot 'KcdToolsProbeHelpers.ps1')
$context=Get-MineComeProbeContext
if($context.GamePid -ne $ExpectedGamePid){throw 'Different KCD2 tools process.'}
$instance=Resolve-MineComeGameplayPath $InstanceDirectory -InRuntime
$fixture=Get-Content -LiteralPath (Resolve-MineComeGameplayPath (Join-Path $instance 'native-depth-fixture.json') -InRuntime) -Raw | ConvertFrom-Json
if($fixture.kind -cne 'minecome_native_depth_fixture_preparation_v1' -or $fixture.fixture_only -ne $true -or
   $instance -ne $fixture.destination_instance -or $instance -eq $fixture.source_instance -or
   $instance -eq (Join-Path $script:mcGameplayRoot 'runtime/gameplay/play/instance') -or !$fixture.cells.Count){
    throw 'Camera sweeps require a separate, prepared block fixture.'
}
$walk=$Replay -eq 'Courtyard'
if($MeasureBaseline -and !$walk){throw 'The paired baseline requires a courtyard walk.'}
if($MeasureWorkload -and !$MeasureBaseline){throw 'Process counters require the paired baseline.'}
if($MeasureComposition -and !$MeasureWorkload){throw 'Composition comparison requires the paired workload counters.'}
$scripted=[bool]$ScriptedBundleDirectory
if($scripted -and (!$walk -or $MeasureBaseline -or $WaitForNativeHud -or $RequireInputWake -or
    $MinecraftFpsSweep -is [array])){throw 'Only a dedicated courtyard sweep can run without native input.'}
$duration=54
$initialFps=60
if($MinecraftFpsSweep -is [array]){
    if(!$MeasureWorkload -or $MeasureComposition){throw 'A rate sweep requires the courtyard workload and its own standing pans.'}
    # The last setting applies to the usual walk. Each prior setting
    # adds one 20 second stationary pan, with all gameplay guards on.
    $duration+=20*($MinecraftFpsSweep.Length-1)
    if($MinecraftFpsSweep[0] -in 0,60,70,90){$initialFps=$MinecraftFpsSweep[0]}
}
if($walk){
    . (Join-Path $PSScriptRoot 'GameplayCourtyard.ps1')
    Assert-GameplayCourtyard $fixture.cells
    if($scripted){Assert-ScriptedCourtyard $script:mcGameplayRoot $instance $fixture}
}
# The fresh tools world can already answer pose queries while its HUD
# is still hidden by loading. Observe the same three UIAction clips as
# kcd2/gameplay/hud_session.lua before starting the timed test. Never
# write visibility here or override a later change during the session.
if($WaitForNativeHud){
    $timeout=[Diagnostics.Stopwatch]::StartNew()
    $seen=0
    while($seen -lt 2){
        if($timeout.Elapsed.TotalSeconds -ge 60){throw 'KCD2 gameplay HUD did not become visible before the camera test.'}
        $nonce=[guid]::NewGuid().ToString('N')
        $offset=(Get-Item -LiteralPath $context.GameLog).Length
        $query="#local function v(c) local ok,b=pcall(UIAction.IsVisible,'hud',0,c) return ok and b==true end if v('Stats') and v('QAMWeapon') and v('QAMFood') then System.LogAlways('[MineComeHudReady] $nonce') end"
        Invoke-MineComeProbeConsole $context $query
        Invoke-MineComeProbeConsole $context "#System.LogAlways('[MineComeHudCheck] $nonce')"
        Start-Sleep -Milliseconds 500
        if((Read-MineComeProbeLog $context $offset) -cmatch "(?m)^\[MineComeHudReady\] $nonce\r?$"){$seen++}else{$seen=0}
    }
}
$sweep={
    param($Scripts,$Directory,$Run,$World,$Target,$Started,$CapturePan,$Walking,$Workload,$Compare=$false,$BeforeArm=$false,[int[]]$Rates,$ScriptedSweep=$false)
    $ErrorActionPreference='Stop'
    Set-StrictMode -Version Latest
    . (Join-Path $Scripts 'GameplayMovementHost.ps1')
    $ctx=Get-MineComeProbeContext
    if($ctx.GamePid -ne $Target -or $ctx.GameStartedUtc -ne $Started){throw 'Camera test target changed.'}
    $path=Join-Path $Directory 'gameplay-aim.json'
    $stop=Join-Path $Directory 'gameplay-stopping.json'
    function Read-SweepView {
        $view=Read-GameplayAimSnapshot $path -LiveRun $Run
        $age=[DateTimeOffset]::UtcNow.ToUnixTimeMilliseconds()-$view.utc_ms
        if($view.run -cne $Run -or $view.kind -cne 'minecome_gameplay_aim_v3' -or $view.world_id -cne $World -or
           $view.target_pid -ne $Target -or $view.target_start_filetime -ne $Started.ToFileTimeUtc() -or
           $view.perspective -ne 0 -or $age -lt 0 -or $age -gt 250 -or (Test-Path -LiteralPath $stop)){
            throw 'Fresh first-person session required.'
        }
        return $view
    }
    # Capture guest atlases directly. Never read the desktop or hold
    # the producer's mutex over validation or disk I/O.
    function Save-TurnAtlas([string]$Name,[switch]$HeaderOnly) {
        Assert-MineComeProbeContext $ctx
        $ready=Get-Content -LiteralPath (Join-Path $Directory 'capture/stream-ready.json') -Raw | ConvertFrom-Json
        $producer=[int]$ready.producer_pid
        $source=(Get-Process -Id $producer).StartTime.ToFileTimeUtc()
        $targetTime=$Started.ToFileTimeUtc()
        $expiry=[long]$ready.expires_utc_ms
        $arm="[HudStream]`nSchema=3`nRun=$Run`nTargetPid=$Target`nTargetStart=$targetTime`nProducerPid=$producer`nProducerStart=$source`nExpiresUtcMs=$expiry`n"
        $receipt=Join-Path $Directory 'arm.ini'
        if($ready.run -cne $Run -or $ready.schema -ne 3 -or $ready.frame_format -ne 2 -or $ready.target_pid -ne $Target -or
           $ready.target_start_filetime -ne $targetTime -or $ready.producer_start_filetime -ne $source){throw 'Camera fixture identity differs.'}
        if($ScriptedSweep){
            if([IO.File]::Exists($receipt)){throw 'Unexpected input lease during the scripted sweep.'}
            Assert-MineComeGameplayNoArms (Split-Path -Parent $ctx.GamePath)
        }elseif($BeforeArm){
            if(!$HeaderOnly -or [IO.File]::Exists($receipt)){throw 'Expected the pre-activation interval.'}
            Assert-MineComeGameplayNoArms (Split-Path -Parent $ctx.GamePath)
        }elseif([IO.File]::ReadAllText($receipt) -cne $arm){throw 'Camera fixture activation differs.'}
        $length=if($HeaderOnly){256}else{256+1280*720*12}
        $bytes=[byte[]]::new($length)
        $map=$lock=$reader=$null
        try{
            $map=[IO.MemoryMappedFiles.MemoryMappedFile]::OpenExisting("Local\MineComeHud_$Run",[IO.MemoryMappedFiles.MemoryMappedFileRights]::Read)
            $reader=$map.CreateViewStream(0,$bytes.Length,[IO.MemoryMappedFiles.MemoryMappedFileAccess]::Read)
            $lock=[Threading.Mutex]::OpenExisting("Local\MineComeHudLock_$Run")
            try{if(!$lock.WaitOne(100)){throw 'Camera fixture mapping busy.'}}
            catch [Threading.AbandonedMutexException]{$lock.ReleaseMutex();throw}
            try{$reader.ReadExactly($bytes,0,$bytes.Length)}finally{$lock.ReleaseMutex()}
        }finally{
            foreach($item in $lock,$reader,$map){if($null -ne $item){$item.Dispose()}}
        }
        $now=[DateTimeOffset]::UtcNow.ToUnixTimeMilliseconds()
        $age=$now-[BitConverter]::ToInt64($bytes,88)
        if([Text.Encoding]::ASCII.GetString($bytes,0,8) -cne 'MCHUDS03' -or [Text.Encoding]::ASCII.GetString($bytes,16,32) -cne $Run -or
           [BitConverter]::ToInt64($bytes,56) -ne $source -or [BitConverter]::ToInt64($bytes,64) -ne $targetTime -or
           [BitConverter]::ToInt64($bytes,72) -ne $expiry -or $now -ge $expiry -or $age -lt 0 -or $age -gt 250 -or
           [BitConverter]::ToInt64($bytes,80) -le 0 -or [BitConverter]::ToInt64($bytes,128) -le 0){throw 'Stale or foreign camera fixture frame.'}
        $fields=@{8=3;12=256;48=$producer;52=$Target;96=1280;100=720;104=5120;108=(1280*720*12);112=2;116=1;184=1}
        foreach($entry in $fields.GetEnumerator()){
            if([BitConverter]::ToInt32($bytes,$entry.Key) -ne $entry.Value){throw "Camera fixture header differs at $($entry.Key)."}
        }
        if($HeaderOnly){
            if([Text.Encoding]::ASCII.GetString($bytes,188,4) -cne 'MCV2'){throw 'Expected the raw Play stream.'}
            return [pscustomobject]@{seq=[BitConverter]::ToInt64($bytes,80);utc=[BitConverter]::ToInt64($bytes,88)}
        }
        $file=[IO.File]::Open((Join-Path $Directory $Name),[IO.FileMode]::CreateNew,[IO.FileAccess]::Write)
        try{$file.Write($bytes,0,$bytes.Length)}finally{$file.Dispose()}
    }
    Start-Sleep -Seconds 5
    if($Walking -and !$BeforeArm -and !$ScriptedSweep){
        # A guest can publish frames while KCD2 is in the background.
        # Wait for the compositor's own input lease on this exact run.
        # Do not start scripted camera or movement on guest readiness alone.
        $renderLog=Join-Path (Split-Path -Parent $ctx.GamePath) 'ReShade.log'
        $armed='"event":"input_armed","run":"'+$Run+'","reason":"","host_state":1,"guest_state":1'
        $until=[DateTime]::UtcNow.AddSeconds(16)
        while(!((Get-Content -LiteralPath $renderLog -Tail 300) -like ('*'+$armed+'*'))){
            Assert-MineComeProbeContext $ctx
            if([DateTime]::UtcNow -ge $until -or (Test-Path -LiteralPath $stop)){
                throw 'Courtyard test requires an active foreground KCD2 compositor and input lease.'
            }
            Start-Sleep -Milliseconds 200
        }
    }
    if(!$BeforeArm){Save-TurnAtlas 'turn-before.bin'}
    if($Workload){
        . (Join-Path $Scripts 'GameplayCourtyardWorkload.ps1')
        $guest=Get-Content -LiteralPath (Join-Path $Directory 'capture/stream-ready.json') -Raw|ConvertFrom-Json
        if($guest.run -cne $Run){throw 'Workload producer differs.'}
        $null=Get-CourtyardLoadSnapshot $ctx $guest
    }
    function Start-RatePhase([int]$Index){
        $base=Join-Path $Directory "courtyard-rate-$Index"
        $text="$Run $($Rates[$Index-1])"
        [IO.File]::WriteAllText("$base.tmp",$text)
        [IO.File]::Move("$base.tmp","$base.start")
        $until=[DateTime]::UtcNow.AddSeconds(2)
        $ack=$null
        do{
            if([IO.File]::Exists("$base.ready")){
                try{$ack=[IO.File]::ReadAllText("$base.ready");break}
                catch [IO.IOException]{if(($_.Exception.HResult -band 0xffff) -notin 32,33){throw}}
            }
            if([DateTime]::UtcNow -ge $until){throw "No acknowledgement for rate phase $Index."}
            Start-Sleep -Milliseconds 5
        }while($true)
        if($ack -cne $text){throw 'Rate acknowledgement differs.'}
    }
    function Save-RatePhase([int]$Index,$Pan,[bool]$Moving){
        $span=$headerB.utc-$headerA.utc
        if($span -lt 14500 -or $span -gt 15500 -or $headerB.seq -le $headerA.seq){throw 'Missing guest frame interval.'}
        [ordered]@{run=$Run;phase=$Index;fps_limit=$Rates[$Index-1];walking=$Moving;pan=$Pan
            first=$headerA;last=$headerB;guest_fps=[math]::Round(($headerB.seq-$headerA.seq)*1000/$span,2)
        }|ConvertTo-Json -Depth 7|Out-File -LiteralPath (Join-Path $Directory "rate-pan-$Index.json") -Encoding utf8NoBOM -NoClobber
    }
    $panShot=0
    $standing=if($Compare){1}elseif($null -ne $Rates){$Rates.Length-1}else{0}
    for($index=1;$index -le $standing;$index++){
        . (Join-Path $Scripts 'GameplayHudProfile.ps1')
        . (Join-Path $Scripts 'GameplayCourtyard.ps1')
        $phase=if($BeforeArm){'guest'}else{'composed'}
        $tag=[guid]::NewGuid().ToString('N')
        $offset=(Get-Item -LiteralPath $ctx.GameLog).Length
        $markAt=3
        $startEye=(Read-SweepView).camera_origin
        $minimum=1.;$maximum=-1.
        if(!$Compare){Start-RatePhase $index}
        $timer=[Diagnostics.Stopwatch]::StartNew()
        try{
            while($timer.Elapsed.TotalSeconds -lt 20){
                $t=$timer.Elapsed.TotalSeconds
                $code=Get-CourtyardCameraCommand $t
                if($t -ge $markAt){
                    if($markAt -eq 3){$headerA=Save-TurnAtlas -HeaderOnly;$before=Get-CourtyardLoadSnapshot $ctx $guest}
                    if($markAt -eq 18){$headerB=Save-TurnAtlas -HeaderOnly;$after=Get-CourtyardLoadSnapshot $ctx $guest}
                    $code+=Get-CourtyardPanMarker $tag $markAt
                    $markAt+=5
                }
                Invoke-MineComeProbeConsole $ctx $code
                Start-Sleep -Milliseconds 12
                $v=Read-SweepView
                foreach($axis in 'x','y','z'){
                    if([Math]::Abs($v.camera_origin.$axis-$startEye.$axis) -gt .3){throw 'Standing camera moved.'}
                }
                $minimum=[math]::Min($minimum,[double]$v.camera_direction.x)
                $maximum=[math]::Max($maximum,[double]$v.camera_direction.x)
            }
        }finally{Invoke-MineComeProbeConsole $ctx '#CryAction.ResetToNormalCamera()'}
        $span=$headerB.utc-$headerA.utc
        if($span -lt 14500 -or $span -gt 15500 -or $headerB.seq -le $headerA.seq -or $maximum-$minimum -lt .65){
            throw 'Incomplete standing camera or guest frame interval.'
        }
        $record=Measure-CourtyardPanMarkers $tag (Read-MineComeProbeLog $ctx $offset)
        $control=[ordered]@{run=$Run;phase=$phase;pan=$record;origin=$startEye;log_offset=$offset;first=$headerA;last=$headerB
            guest_fps=[math]::Round(($headerB.seq-$headerA.seq)*1000/$span,2);workload=Measure-CourtyardLoad $before $after $record}
        if(!$Compare){
            $record|Add-Member -NotePropertyName workload -NotePropertyValue $control.workload
            $record|Add-Member -NotePropertyName log_offset -NotePropertyValue $offset
            Save-RatePhase $index $record $false
        }else{
            $control|ConvertTo-Json -Depth 6|Out-File -LiteralPath (Join-Path $Directory "$phase-pan.json") -Encoding utf8NoBOM -NoClobber
        }
        if($BeforeArm){return}
    }
    Start-Sleep -Seconds 2
    $p=(Read-SweepView).camera_origin
    foreach($value in $p.x,$p.y,$p.z){
        if($value -isnot [ValueType] -or ![double]::IsFinite($value)){throw 'Invalid camera origin.'}
    }
    $samples=[Collections.Generic.List[object]]::new()
    if($Walking){
        . (Join-Path $Scripts 'GameplayCourtyard.ps1')
        $offset=(Get-Item -LiteralPath $ctx.GameLog).Length
        $markAt=3
        $marker=Join-Path $Directory 'courtyard-walk.start'
        if($null -ne $Rates){Start-RatePhase $Rates.Length}
        # Publish only after closing the file. The client polls every tick.
        [IO.File]::WriteAllText("$marker.tmp",$Run)
        [IO.File]::Move("$marker.tmp",$marker)
    }
    $clock=[Diagnostics.Stopwatch]::StartNew()
    # Same official camera calls as kcd2/probes/perspective_probe.lua. The
    # angular speed rises during the run. Sample the returned KCD view rather
    # than treating a requested direction as evidence of an actual turn.
    try{
        while($clock.Elapsed.TotalSeconds -lt 21){
            $t=$clock.Elapsed.TotalSeconds
            if($Walking){
                # Follow confirmed feet on the game thread, as read in
                # movement_session.lua snapshot(). Only the view is scripted.
                $code=Get-CourtyardCameraCommand $t
                if($t -ge $markAt){
                    if($null -ne $Rates -and $markAt -eq 3){$headerA=Save-TurnAtlas -HeaderOnly}
                    if($null -ne $Rates -and $markAt -eq 18){$headerB=Save-TurnAtlas -HeaderOnly}
                    if($Workload -and $markAt -eq 3){$before=Get-CourtyardLoadSnapshot $ctx $guest}
                    if($Workload -and $markAt -eq 18){$after=Get-CourtyardLoadSnapshot $ctx $guest}
                    $code+=Get-CourtyardPanMarker $Run $markAt
                    $markAt+=5
                }
                Invoke-MineComeProbeConsole $ctx $code
            }else{
                $pan=.70 + .60*[Math]::Sin(6.28*$t*(0.55+0.018*$t))
                $tilt=.2*[Math]::Sin(5*$t)
                $x=-[math]::Sin($pan)*[Math]::Cos($tilt)
                $y=-[math]::Cos($pan)*[Math]::Cos($tilt)
                $z=[math]::Sin($tilt)
                Invoke-MineComeProbeConsole $ctx "#CryAction.SetViewCamera({x=$($p.x),y=$($p.y),z=$($p.z)},{$x,$y,$z})"
            }
            Start-Sleep -Milliseconds 12
            $v=Read-SweepView
            $observed=[DateTimeOffset]::UtcNow.ToUnixTimeMilliseconds()
            $sample=@{run=$Run;t=$t;seq=$v.seq;x=$v.camera_direction.x;z=$v.camera_direction.z;age=$observed-$v.utc_ms;observed_utc_ms=$observed}
            if($Walking){$sample.eye=$v.camera_origin}
            $samples.Add($sample)
            # Sample actual guest layouts on both sides of a pan and
            # during a faster crossing. Keep the wall benchmark unchanged.
            if($CapturePan -and (
                ($panShot -eq 0 -and $t -gt 2 -and $v.camera_direction.x -gt -.23) -or
                ($panShot -eq 1 -and $t -gt 8 -and $v.camera_direction.x -lt -.9) -or
                ($panShot -eq 2 -and $t -gt 17 -and [Math]::Abs($v.camera_direction.x+.61) -lt .12))){
                $panShot++
                Save-TurnAtlas "turn-pan-$panShot.bin"
            }
        }
    }finally{
        Invoke-MineComeProbeConsole $ctx '#CryAction.ResetToNormalCamera()'
    }
    $samples | ConvertTo-Json -Compress | Out-File -LiteralPath (Join-Path $Directory 'sweep.json') -Encoding utf8NoBOM -NoClobber
    if($Walking){
        $live=Measure-CourtyardPanMarkers $Run (Read-MineComeProbeLog $ctx $offset)
        if($Workload){$live|Add-Member -NotePropertyName workload -NotePropertyValue (Measure-CourtyardLoad $before $after $live)}
        $live | Add-Member -NotePropertyName log_offset -NotePropertyValue $offset
        if($null -ne $Rates){Save-RatePhase $Rates.Length $live $true}
        $live | ConvertTo-Json -Depth 4 | Out-File -LiteralPath (Join-Path $Directory 'courtyard-pan.json') -Encoding utf8NoBOM -NoClobber
    }
}
$job=$null
$saved=$null
$sessionFailure=$null
try{
    $entry='Play-MineCome.ps1'
    $options=@{InstanceDirectory=$instance;SmokeSeconds=$duration;CourtyardCheck=$walk;MinecraftFps=$initialFps}
    if($scripted){
        $entry='Start-GameplaySession.ps1'
        $options.SmokeSeconds=36
        $options.BundleDirectory=$ScriptedBundleDirectory
        $options.ScriptedWorld=$true
        $options.Explore=$true
        $options.WorldBlocks=$true
    }
    & (Join-Path $PSScriptRoot $entry) @options | ForEach-Object {
        if($MeasureComposition -and $_ -is [string] -and $_ -cmatch '^COURTYARD_ATTACHED run=([0-9a-f]{32}) directory=(.+)$'){
            $attachedRun=$Matches[1]
            $attachedDirectory=Resolve-MineComeGameplayPath $Matches[2] -InRuntime
            if(!$attachedDirectory.EndsWith("-$attachedRun") -or $job){throw 'Unexpected guest-only phase.'}
            & $sweep $PSScriptRoot $attachedDirectory $attachedRun $fixture.world_id $ExpectedGamePid $context.GameStartedUtc $false $true $true $true $true
        }
        if($_ -is [string] -and $_ -cmatch '^GAMEPLAY_READY run=([0-9a-f]{32}) stop_file=(.+)$'){
            if($job){throw 'Duplicate Play activation.'}
            $run=$Matches[1]
            $dir=Resolve-MineComeGameplayPath (Split-Path -Parent $Matches[2]) -InRuntime
            if(!$dir.EndsWith("-$run")){throw 'Different session directory.'}
            if($MeasureComposition -and ($dir -cne $attachedDirectory -or $run -cne $attachedRun)){throw 'Guest comparison run changed.'}
            $job=Start-ThreadJob -ScriptBlock $sweep -ArgumentList $PSScriptRoot,$dir,$run,$fixture.world_id,$ExpectedGamePid,$context.GameStartedUtc,($Replay -eq 'Pillars' -or $walk),$walk,([bool]$MeasureWorkload),([bool]$MeasureComposition),$false,$MinecraftFpsSweep,$scripted
        }
        if($_ -is [string] -and $_ -cmatch '^GAMEPLAY_SESSION_SAVED evidence=(.+)$'){$saved=$Matches[1]}
        Write-Host $_
    }
}catch{
    $sessionFailure=$_
}finally{
    # A stopped producer also ends the sampler. Preserve Play's original
    # failure instead of replacing it with a missing-process error.
    if($job){
        try{Receive-Job -Job $job -Wait -AutoRemoveJob -ErrorAction Stop}
        catch{if(!$sessionFailure){throw};Write-Warning "Camera sampler also stopped. $($_.Exception.Message)"}
    }
}
if($sessionFailure){throw $sessionFailure}
if(!$job -or !$saved -or $saved -ne $dir){throw 'No confirmed camera sweep save.'}
if($scripted){
    & (Join-Path $PSScriptRoot 'Test-GameplayTurnWall.ps1') -EvidenceDirectory $saved -Courtyard -DuringSweep -ScriptedWorld -RequireGpuDepth:$RequireGpuDepth
    return
}
$report=& (Join-Path $PSScriptRoot 'Test-GameplayCameraTurnEvidence.ps1') -EvidenceDirectory $saved -RequireContinuousTurns -RequireGpuDepth:$RequireGpuDepth -RequireInputWake:$RequireInputWake
if($MeasureComposition){
    . (Join-Path $PSScriptRoot 'GameplayCourtyardWorkload.ps1')
    $unarmed=Read-MineComeGameplayJson (Join-Path $saved 'guest-pan.json')
    $composed=Read-MineComeGameplayJson (Join-Path $saved 'composed-pan.json')
    $composition=Compare-CourtyardComposition $unarmed $composed $report.run
    foreach($p in $unarmed,$composed){
        $log=Read-MineComeProbeLog $context $p.log_offset
        $confirmed=Measure-CourtyardPanMarkers $p.pan.tag $log
        if($confirmed.fps -ne $p.pan.fps -or ($confirmed.markers.frame -join ',') -cne ($p.pan.markers.frame -join ',') -or
           ($confirmed.markers.seconds -join ',') -cne ($p.pan.markers.seconds -join ',')){throw 'Standing pan log markers differ.'}
    }
    $report | Add-Member -NotePropertyName composition -NotePropertyValue $composition
}
if($Replay){
    $result=& (Join-Path $PSScriptRoot 'Test-GameplayTurnWall.ps1') -EvidenceDirectory $saved -Pillars:($Replay -eq 'Pillars') -DuringSweep:($Replay -eq 'Pillars' -or $walk) -Courtyard:$walk
    $report | Add-Member -NotePropertyName shader_replay -NotePropertyValue $result
}
if($MeasureBaseline){
    $comparison=& (Join-Path $PSScriptRoot 'Measure-KcdCourtyardBaseline.ps1') -ExpectedGamePid $ExpectedGamePid -EvidenceDirectory $saved -MeasureWorkload:$MeasureWorkload
    $comparison | ConvertTo-Json -Depth 5 | Out-File -LiteralPath (Join-Path $saved 'inactive-pan.json') -Encoding utf8NoBOM -NoClobber
    $report | Add-Member -NotePropertyName comparison -NotePropertyValue $comparison
}
if($MinecraftFpsSweep -is [array]){
    $rates=@(& (Join-Path $PSScriptRoot 'Measure-GameplayFpsSweep.ps1') -EvidenceDirectory $saved)
    if(($rates.fps_limit -join ',') -cne ($MinecraftFpsSweep -join ',')){throw 'Incomplete Minecraft rate sweep.'}
    foreach($rate in $rates){
        $p=Read-MineComeGameplayJson (Join-Path $saved "rate-pan-$($rate.phase).json")
        $logged=Measure-CourtyardPanMarkers $p.pan.tag (Read-MineComeProbeLog $context $p.pan.log_offset)
        if($logged.fps -ne $p.pan.fps -or ($logged.markers.frame -join ',') -cne ($p.pan.markers.frame -join ',') -or
           ($logged.markers.seconds -join ',') -cne ($p.pan.markers.seconds -join ',')){
            throw "KCD2 engine markers changed for rate phase $($p.phase)."
        }
    }
    $report | Add-Member -NotePropertyName minecraft_rates -NotePropertyValue $rates
}
$report
