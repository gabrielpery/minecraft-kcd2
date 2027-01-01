#Requires -Version 7.3
# SPDX-License-Identifier: GPL-3.0-or-later
# Standalone pose-file and worker transport fixture; no game or network calls.
param([switch]$MeasureWaits)
$ErrorActionPreference='Stop';Set-StrictMode -Version Latest
. (Join-Path $PSScriptRoot 'GameplayMovementHost.ps1')
. (Join-Path $PSScriptRoot 'GameplayCourtyard.ps1')
. (Join-Path $PSScriptRoot 'GameplayFrameSample.ps1')
if(-not ('MineCome.Tests.DelayedGameplayLog' -as [type])){Add-Type -TypeDefinition @'
using System;using System.IO;using System.Threading.Tasks;using System.Collections.Concurrent;
using System.IO.MemoryMappedFiles;using System.Threading;using System.Text;
namespace MineCome.Tests { public static class DelayedGameplayLog {
 public static void Pose(string run, string json, int sequence) {
     string name = @"Local\MineComeMotionV1_" + run;
     using var mutex = Mutex.OpenExisting(name + "_lock");
     using var file = MemoryMappedFile.OpenExisting(name);
     using var view = file.CreateViewAccessor();
     if (!mutex.WaitOne(30)) throw new TimeoutException("Pose fixture lock.");
     try {
         byte[] bytes = Encoding.UTF8.GetBytes(json);
         view.WriteArray(16,bytes,0,bytes.Length);
         view.Write(8,bytes.Length);
         view.Write(4,sequence);
     } finally { mutex.ReleaseMutex(); }
 }
 static readonly ConcurrentBag<Task> jobs=new ConcurrentBag<Task>();
 public static void Append(string path,string text,int delay){jobs.Add(Task.Run(async()=>{await Task.Delay(delay);File.AppendAllText(path,text);}));}
 public static void Replace(string path,string text,int delay){jobs.Add(Task.Run(async()=>{await Task.Delay(delay);File.WriteAllText(path,text);}));}
 public static void Rename(string from,string to,int delay){jobs.Add(Task.Run(async()=>{await Task.Delay(delay);File.Move(from,to);}));}
 public static void Drain(){Task job;while(jobs.TryTake(out job))job.GetAwaiter().GetResult();}
}}
'@}
$directory=Join-Path ([IO.Path]::GetTempPath()) ('minecome-gameplay-host-test-'+[guid]::NewGuid().ToString('N'))
$null=New-Item -ItemType Directory -Path (Join-Path $directory 'scripts')
$poseFile=Join-Path $directory 'pose.json';$viewFile=Join-Path $directory 'view.json';$gameLog=Join-Path $directory 'game.log'
$identity=[pscustomobject]@{Run='a'*32;WorldId='11111111-1111-4111-8111-111111111111';Pid=123;Start='133456789012345678';PatchRun='b'*32;PatchHash='c'*64;CameraOrigin=[pscustomobject]@{x=0.;y=0.;z=-64.}}
$bounds=[pscustomobject]@{MinX=-10.;MaxX=10.;MinY=-10.;MaxY=10.;MinZ=-10.;MaxZ=10.}
$now=[DateTimeOffset]::UtcNow.ToUnixTimeMilliseconds()
$valid=[ordered]@{schema=1;kind='minecome_gameplay_pose_v1';run=$identity.Run;world_id=$identity.WorldId;target_pid=$identity.Pid;target_start_filetime=$identity.Start;patch_run=$identity.PatchRun;patch_sha256=$identity.PatchHash;seq=1;utc_ms=$now;source_ms=0;position=@{x=1.;y=2.;z=3.}}
$passed=0;$pipeline=$null;$runspace=$null;$cancel=$null;$cadenceAverage=$null;$bufferedAverage=$null;$exchange=$null
function Require([bool]$Condition,[string]$Message){if(-not $Condition){throw $Message}}
function Write-Pose($Value){$Value|ConvertTo-Json -Depth 6 -Compress|Set-Content -LiteralPath $poseFile -Encoding utf8NoBOM}
function Copy-Pose{$copy=@{};foreach($key in $valid.Keys){$copy[$key]=$valid[$key]};return $copy}
function New-CameraCollision{[ordered]@{generation=1;complete=$true;origin=@{x=0.;y=0.;z=-64.};boxes='000004000000001004100010'}}
function Copy-WorldPose{$copy=Copy-Pose;$copy.perspective_request=1;$copy.camera_collision=New-CameraCollision;return $copy}
function Refuses([scriptblock]$Action){$threw=$false;try{& $Action|Out-Null}catch{$threw=$true};Require $threw 'Invalid pose was accepted.'}
try{
    # Compare exact encoded bytes on a single request, a full batch and a
    # split. Exactly 2,000 ASCII bytes still fit including the trailing flush.
    $prefix='/api/System/Console/ExecuteString?command='
    $suffix=";System.LogAlways('[MineComeGameplayFlush] $($identity.Run)')"
    $full='x'*(2000-$prefix.Length-[Uri]::EscapeDataString('#'+$suffix).Length)
    $camera="MineCome.GameplayMovementSample('$($identity.Run)',17,true)"
    $pose="System.LogAlways('a b+/%&?é')"
    foreach($batch in @(
        @{Bodies=@($camera);Expected=@($camera)},
        @{Bodies=@($pose,$camera);Expected=@("$pose;$camera")},
        @{Bodies=@($full,$pose,$camera,$full);Expected=@($full,"$pose;$camera",$full)}
    )){
        $requests=@(ConvertTo-GameplayMovementRequests $identity.Run $batch.Bodies)
        Require ($requests.Count -eq $batch.Expected.Count) 'Console request grouping changed.'
        for($index=0;$index -lt $requests.Count;$index++){
            $code='#'+$batch.Expected[$index]+$suffix
            $expected=$prefix+[Uri]::EscapeDataString($code)
            Require ($requests[$index].Command.Equals($code) -and $requests[$index].PathAndQuery.Equals($expected)) 'Encoded command bytes changed.'
        }
    }
    Refuses {ConvertTo-GameplayMovementRequests $identity.Run @($camera,($full+'x'))}
    Refuses {ConvertTo-GameplayMovementRequests ($identity.Run+"`n") @($camera)}
    Refuses {ConvertTo-GameplayMovementRequests $identity.Run (,$camera*9)}
    Refuses {ConvertTo-GameplayMovementRequests $identity.Run @($camera," `t")}
    Refuses {ConvertTo-GameplayMovementRequests $identity.Run @()}
    Refuses {ConvertTo-GameplayMovementRequests $identity.Run @($full,$full,('é'*400))}
    $packed=[MineCome.Probes.GameplayToolsRequest]::Plan($identity.Run,[string[]](,$full*8))
    Require ($packed.Length -eq 8 -and !@($packed|Where-Object {$_.PathAndQuery.Length -ne 2000}).Count) 'Eight exact-size commands were truncated.'
    $passed+=6
    $passed+=4

    $tag=$identity.Run
    $markers=(3,8,13,18 | ForEach-Object {"[MineComePan] $tag $_ $($_*112) $_.012345678"}) -join "`r`n"
    $mixed=$markers.Replace($tag,'e'*32)+"`n"+$markers
    $pan=Measure-CourtyardPanMarkers $tag $mixed
    Require ($pan.fps -eq 112 -and ($pan.segments -join ',') -eq '112,112,112') 'Engine pan counted other runs or lost a segment.'
    Refuses {Get-CourtyardPanMarker 'bad-tag' 8}
    Refuses {Get-CourtyardPanMarker $tag 23}
    Refuses {Measure-CourtyardPanMarkers $tag ($markers+"`n"+$markers)}
    Refuses {Measure-CourtyardPanMarkers $tag $markers.Replace('18.012','19.012')}
    Refuses {Measure-CourtyardPanMarkers $tag $markers.Replace('2016','1456')}
    $passed+=6

    # More than a ring of samples. An earlier, slower walk must not be
    # represented by the last 64 stationary replies or lose its endpoints.
    $tracker=[MineCome.Probes.GameplayCameraTiming]::new()
    for($i=1;$i -le 5000;$i++){
        $at=20L*$i
        $delay=if($i -ge 2001 -and $i -le 2100){12}else{4}
        $tracker.Add($at,$at+2,$at+$delay,$at+$delay+1)
    }
    $whole=$tracker.Run()
    $walk=$tracker.Walk(40020,42000)
    Require ($whole.request_to_view_ms.count -eq 5000 -and $whole.request_interval_ms.count -eq 4999 -and
        $whole.request_interval_ms.p50 -eq 20 -and $whole.request_to_aim_ms.p95 -eq 4 -and
        $whole.request_to_view_ms.max -eq 13) 'Full-run timing lost earlier requests.'
    Require ($walk.timing.request_to_aim_ms.count -eq 100 -and $walk.timing.request_to_aim_ms.p95 -eq 12 -and
        $walk.timing.view_interval_ms.count -eq 99 -and $walk.timing.view_interval_ms.max -eq 20 -and
        $walk.timing.request_to_view_ms.p50 -eq 13) 'Walk timing included out-of-window requests.'
    Require (!$tracker.Walk(20,42000) -and !$tracker.Walk(40020,100001)) 'An incomplete window was reported as a full walk.'
    # A stand can only be skipped after ordinary pose validation.
    $stand=[pscustomobject]@{seq=10;source_ms=500.;position=[pscustomobject]@{x=1.;y=2.;z=3.}
        gliding=$false;eyeHeight=1.62;perspective_request=0;camera_collision=[pscustomobject]@{generation=4}}
    $echo=$stand.PSObject.Copy();$echo.seq++;$echo.source_ms+=50
    Require (Test-GameplayRestRepeat $stand $echo) 'An identical stationary report was not recognized.'
    foreach($key in 'lifecycle','riptide','minecart','horse','boat','falling','grounded_start','terrain_rise'){
        $other=$echo.PSObject.Copy();$other|Add-Member -NotePropertyName $key -NotePropertyValue $true
        Require (!(Test-GameplayRestRepeat $stand $other)) "A $key report was dropped."
    }
    foreach($change in @(@('seq',12),@('source_ms',566.),@('source_ms',500.),@('gliding',$true),@('eyeHeight',1.619),
        @('perspective_request',1),@('position',[pscustomobject]@{x=1.;y=2.;z=3.000001}),
        @('camera_collision',[pscustomobject]@{generation=5}))){
        $other=$echo.PSObject.Copy();$other.($change[0])=$change[1]
        Require (!(Test-GameplayRestRepeat $stand $other)) "A change to $($change[0]) was dropped."
    }
    $passed+=17
    $idleStep=[MineCome.Probes.GameplayStepCadence]::new()
    $idleStep.Dispatched(0)
    [void]$idleStep.Pair(0,0,1,2,3,$true)
    [void]$idleStep.Pair(50,50,1,2,3,$true)
    Require (!$idleStep.Resting) 'A single short pause was mistaken for ordinary rest.'
    [void]$idleStep.Pair(100,100,1,2,3,$true)
    Require $idleStep.Resting 'Steady grounded rest was not recognized.'
    $slowStep=[MineCome.Probes.GameplayStepCadence]::new()
    foreach($n in 0,1,2){[void]$slowStep.Pair(($n*50),($n*50),0,1,2,$true)}
    $slowStep.Dispatched(110)
    [void]$slowStep.AfterView(137,1,0,0,1,26)
    Require (!$slowStep.IdleMilliseconds(137)) 'One long call cannot establish a slow camera.'
    $slowStep.Dispatched(143)
    [void]$slowStep.AfterView(170,1,0,0,1.033,26)
    Require ($slowStep.IdleMilliseconds(170) -in 23,24 -and !$slowStep.IdleMilliseconds(169) -and
        !$slowStep.IdleMilliseconds(194)) 'Slow camera did not bound the next interruptible wait.'
    $slowStep.Dispatched(189)
    [void]$slowStep.AfterView(203,1,0,0,1.066,13)
    Require ($slowStep.IdleMilliseconds(204) -in 22,23) 'Shorter HTTP wait lost stable native timing.'
    $slowStep.Dispatched(222)
    [void]$slowStep.AfterView(233,0,1,0,1.096,10)
    Require (!$slowStep.IdleMilliseconds(233)) 'A turn did not release the slow-frame wait.'
    $slowStep.Dispatched(240)
    [void]$slowStep.AfterView(265,0,1,0,1.128,23)
    $slowStep.Dispatched(272)
    [void]$slowStep.AfterView(298,0,1,0,1.161,25)
    Require ($slowStep.IdleMilliseconds(298) -gt 0) 'Steady replies after a turn never resumed the wait.'
    [void]$slowStep.Pair(300,150,.2,1,2,$true)
    Require (!$slowStep.IdleMilliseconds(300)) 'A moving pose inherited an idle wait.'
    $paced=[MineCome.Probes.GameplayStepCadence]::new()
    foreach($n in 0,1,2){[void]$paced.Pair(($n*50),($n*50),0,1,2,$true)}
    foreach($i in 0,1,2){
        $at=110+22*$i
        $paced.Dispatched($at)
        Require ($paced.AfterView(($at+8),1,0,0,(1+.022*$i),7) -eq 20) 'Rest changed the dispatch budget.'
        if($i -lt 2){Require (!$paced.IdleMilliseconds(($at+8))) 'A single interval scheduled a wait.'}
    }
    Require ($paced.IdleMilliseconds(162) -in 15,16 -and !$paced.IdleMilliseconds(178)) 'Two stable intervals did not yield a bounded wait.'
    $paced.Dispatched(176)
    [void]$paced.AfterView(184,0,1,0,1.066,7)
    Require (!$paced.IdleMilliseconds(184)) 'An active turn inherited an idle frame.'
    $quick=[MineCome.Probes.GameplayStepCadence]::new()
    foreach($n in 0,1,2){[void]$quick.Pair(($n*50),($n*50),0,1,2,$true)}
    foreach($i in 0..2){
        $at=110+20*$i
        $quick.Dispatched($at)
        [void]$quick.AfterView(($at+9-$i),1,0,0,(1+.019*$i),(8-$i))
    }
    Require ($quick.IdleMilliseconds(157) -in 12,13 -and !$quick.IdleMilliseconds(170)) 'Two 19 ms samples missed their interruptible phase.'
    $quick.Dispatched(171)
    [void]$quick.AfterView(174,1,0,0,1.053,2)
    Require (!$quick.IdleMilliseconds(174)) 'A single short frame set an invalid idle phase.'
    $passed+=2
    $passed+=7
    $passed+=2
    foreach($case in @(@(1.033,28,0),@(1.033,28,3),@(1.01,28,25),@(1.050,28,25),@(1.033,48,25),@([double]::NaN,28,25))){
        $slowStep=[MineCome.Probes.GameplayStepCadence]::new()
        foreach($n in 0,1,2){[void]$slowStep.Pair(($n*50),($n*50),0,1,2,$true)}
        $slowStep.Dispatched(110)
        [void]$slowStep.AfterView(137,1,0,0,1,26)
        $slowStep.Dispatched(143)
        [void]$slowStep.AfterView((143+$case[1]),1,0,0,$case[0],$case[2])
        Require (!$slowStep.IdleMilliseconds((143+$case[1]))) 'Unstable clock or worker stall reserved bridge time.'
    }
    $passed+=10
    $idleStep.Dispatched(101)
    [void]$idleStep.AfterView(105,1,0,0)
    $idleStep.Dispatched(121)
    [void]$idleStep.AfterView(126,0,1,0)
    Require (!$idleStep.Resting) 'Active camera turn yielded to a press.'
    [void]$idleStep.Pair(150,150,1.2,2,3,$true)
    Require (!$idleStep.Resting) 'Movement did not clear rest.'
    $passed+=4
    # A view can only advance after real dispatch slack and a confirmed
    # first step. Phase offsets in ticks and on the wire are independent.
    $cadence=[MineCome.Probes.GameplayStepCadence]::new()
    $cadence.Dispatched(0);$cadence.Dispatched(20)
    Require (!$cadence.Pair(20,0,1,2,3,$true) -and !$cadence.Pair(21,50,1,2,3,$true) -and
        !$cadence.Pair(39,100,1.1,2,3,$true)) 'A baseline at 50 Hz has no unused capacity.'
    $cadence.Dispatched(50)
    Require (!$cadence.Pair(53,150,1.1,2,3,$true) -and !$cadence.Pair(58,200,1.1,2,3,$true) -and
        $cadence.Pair(60,250,1.2,2,3,$true)) 'A confirmed step did not use the previous 10 ms of slack.'
    $cadence.Dispatched(60)
    Require (!$cadence.Pair(70,300,1.2,2,3,$true) -and !$cadence.Pair(71,350,1.2,2,3,$true) -and
        !$cadence.Pair(79,400,1.3,2,3,$true)) 'Dispatch slack was spent twice.'
    # A first step that arrives too early to pair must not wait a full
    # interval after the solo pose. A pending ACK does not renew credit.
    foreach($delay in @(20.0,22.25,30.0,80.0)){
        $cadence=[MineCome.Probes.GameplayStepCadence]::new()
        $cadence.Dispatched(0);$cadence.Dispatched($delay)
        $null=$cadence.Pair(1,0,1,2,3,$true)
        $null=$cadence.Pair(5,50,1,2,3,$true)
        Require (!$cadence.Pair(($delay+6),100,1.12,2,3.0625,$true)) 'First step was held for a premature view.'
        $interval=[Math]::Max(10.0,40.0-$delay)
        Require ($cadence.FollowInterval -eq $interval) 'Solo step did not retain the exact remaining credit.'
        $null=$cadence.AfterView(($delay+7),1,0,0)
        Require ($cadence.FollowInterval -eq $interval) 'Completing the previous camera changed its dispatch time.'
        $cadence.Dispatched(($delay+$interval))
        Require ($cadence.FollowInterval -eq 20) 'Spent or unused first-step credit was carried into another view.'
        $null=$cadence.Pair(($delay+21),150,1.12,2,3.0625,$true)
        $null=$cadence.Pair(($delay+31),200,1.12,2,3.0625,$true)
        Require (!$cadence.Pair(($delay+$interval+15),250,1.2,2,3.0625,$true)) 'Follow-up credit was spent twice.'
    }
    foreach($reset in @('next_pose','compound','turn','invalid')){
        $cadence=[MineCome.Probes.GameplayStepCadence]::new()
        $cadence.Dispatched(1);$cadence.Dispatched(51)
        $null=$cadence.Pair(2,0,1,2,3,$true)
        $null=$cadence.Pair(40,50,1,2,3,$true)
        $null=$cadence.Pair(59,100,1.12,2,3,$true,($reset -ne 'compound'))
        if($reset -eq 'turn'){$cadence.Dispatched(68)}
        if($reset -eq 'next_pose' -or $reset -eq 'invalid'){
            $null=$cadence.Pair(60,150,1.2,2,3,($reset -eq 'next_pose'))
        }
        Require ($cadence.FollowInterval -eq 20) "A $reset kept an obsolete first-step deadline."
    }
    $passed++
    foreach($height in @(2.9375,3.0625)){
        $cadence=[MineCome.Probes.GameplayStepCadence]::new()
        $cadence.Dispatched(10);$cadence.Dispatched(40)
        $null=$cadence.Pair(12,0,1,2,3,$true)
        $null=$cadence.Pair(36,50,1,2,3,$true)
        Require (($cadence.Pair(50,100,1.12,2,$height,$true)) -and $cadence.StartsWalk) 'A shallow first step lost its paired view.'
    }
    foreach($kind in @('short','long','height','vertical','diagonal','special','continuous','late','repeated','due','gap')){
        $cadence=[MineCome.Probes.GameplayStepCadence]::new()
        $cadence.Dispatched(100);$cadence.Dispatched(1000)
        $null=$cadence.Pair(992,0,1,2,3,$true)
        $null=$cadence.Pair(999,50,$(if($kind -eq 'continuous'){1.01}else{1}),2,3,$true)
        $dispatch=switch($kind){short{1009.999}due{1020}default{1014}}
        $step=switch($kind){late{99.99}repeated{50}gap{151}default{100}}
        $x=switch($kind){long{1.321}vertical{1}diagonal{1.319}default{1.15}}
        $z=switch($kind){height{3.081}vertical{3.0625}diagonal{3.0625}default{3}}
        Require (!$cadence.Pair($dispatch,$step,$x,2,$z,($kind -ne 'special'))) "Invalid stride advance for $kind"
    Require ($cadence.StartsWalk -eq ($kind -in 'short','due')) "A paired write was armed for the wrong step ($kind)."
    $null=$cadence.Pair(($dispatch+50),($step+50),$x,2,$z,$true)
    Require (!$cadence.StartsWalk) "Repeated feet retained a paired write ($kind)."
    }
    $passed++
    $cadence=[MineCome.Probes.GameplayStepCadence]::new()
$cadence.Dispatched(20)
$null=$cadence.Pair(25,0,1,2,3,$true)
$null=$cadence.Pair(27,50,1,2,3,$true)
$null=$cadence.Pair(45,100,1.12,2,3,$true,$false)
Require (!$cadence.StartsWalk) 'Compound pose armed a paired write.'
    # A server-confirmed departure can carry a camera on an already
    # necessary pose request. It must pay for the entire advance, and
    # never re-use idle time after the dispatch or a change of owner.
    foreach($mode in 'early','paid','unmarked','compound','flight','late','moving','turn'){
        $credit=[MineCome.Probes.GameplayStepCadence]::new()
        $credit.Dispatched(0)
        foreach($n in 0,1,2){$null=$credit.Pair(1+5*$n,50*$n,0,0,1,$true)}
        $null=$credit.AfterView(12,1,0,0)
        $credit.Dispatched(35)
        if($mode -eq 'turn'){$null=$credit.AfterView(37,0,1,0)}
        $at=if($mode -eq 'early'){39.999}else{40}
        $source=if($mode -eq 'late'){201}else{150}
        if($mode -eq 'moving'){$null=$credit.Pair(36,130,.15,0,1,$true)}
        $joined=$credit.Pair($at,$source,.20,0,1,($mode -ne 'flight'),($mode -ne 'compound'),($mode -ne 'unmarked'))
        Require ($joined -eq ($mode -eq 'paid') -and !$credit.JoinedWalk) "Invalid ground start budget $mode"
        if($joined){
            $credit.Dispatched($at)
            foreach($n in 0,1,2){$null=$credit.Pair($at+1+$n,$source+50*($n+1),.2,0,1,$true)}
            Require (!$credit.Pair(59.99,350,.4,0,1,$true,$true,$true)) 'A short departure pair reused its idle time.'
        }
    }
    $passed+=9
    # Adjacent straight strides may spend only prior surplus. Check
    # the boundary in both directions and preserve the full start reserve.
    foreach($case in 'straight','slope','earliest','later','short_credit','too_early','due','turn','reverse','compound','long','gap','rise','duplicate','special','stationary'){
        $cadence=[MineCome.Probes.GameplayStepCadence]::new()
        $cadence.Dispatched(0)
        $credit=if($case -eq 'short_credit'){31.9}else{33}
        $cadence.Dispatched($credit)
        $null=$cadence.Pair(0,50,0,0,1,$true)
        $last=if($case -eq 'stationary'){0}else{.20}
        $null=$cadence.Pair(15,100,$last,0,1,$true)
        $x=switch($case){turn{.20}reverse{0}long{.54}default{.4}}
        $y=if($case -eq 'turn'){.20}else{0}
        $z=switch($case){slope{1.0625}rise{1.125}default{1}}
        $source=switch($case){duplicate{100}gap{201}default{150}}
        $elapsed=switch($case){earliest{17}too_early{16.999}due{20}later{19.8}default{18}}
        $at=$credit+$elapsed
        $actual=$cadence.Pair($at,$source,$x,$y,$z,($case -ne 'special'),($case -ne 'compound'))
        $eligible=$case -in 'straight','slope','earliest','later'
        Require ($actual -eq $eligible -and $cadence.JoinedWalk -eq $eligible -and
            $cadence.FollowInterval -eq 20) "Early walking view admission: $case"
        if($eligible){
            $cadence.Dispatched($at)
            $null=$cadence.Pair(($at+1),200,$x,$y,$z,$true)
            $null=$cadence.Pair(($at+2),250,$x,$y,$z,$true)
            Require ($cadence.Pair(($at+10),300,($x+.12),$y,$z,$true) -and !$cadence.JoinedWalk -and
                $cadence.FollowInterval -eq 10) 'Walking spent first-step credit or allowed an interval below 10 ms.'
        }
    }
    $cadence=[MineCome.Probes.GameplayStepCadence]::new()
    $cadence.Dispatched(0);$cadence.Dispatched(33)
    $null=$cadence.Pair(1,0,0,0,1,$true)
    $null=$cadence.Pair(15,50,.15,0,1,$true)
    Require ($cadence.Pair(50,100,.3,0,1,$true) -and $cadence.JoinedWalk) 'Missing first 17 ms walk pair.'
    $cadence.Dispatched(50)
    Require (!$cadence.Pair(69.999,150,.45,0,1,$true)) 'Walking reused spent surplus.'
    $passed+=22
    $cadence=[MineCome.Probes.GameplayStepCadence]::new()
    $cadence.Dispatched(0)
    $at=0.0;$x=0.0;$paired=0;$starts=0
    for($i=1;$i -le 4096;$i++){
        if(($i%21) -lt 16){$x+=.21}
        $offset=17+($i%13)*.25
        $pair=$cadence.Pair(($at+$offset),($i*50),$x,1.0,3.0,$true)
        if($pair){
            if($cadence.JoinedWalk){$paired++}else{$starts++}
            $gap=$offset
        }else{$gap=$cadence.FollowInterval}
        if($gap -lt 10 -or ($cadence.JoinedWalk -and $gap -lt 17)){
            throw 'A joined camera was dispatched before its allowed interval.'
        }
        $at+=$gap+($i%7)*.5
        if($at+.000001 -lt $i*20){throw 'Walking overspent camera dispatch time.'}
        $cadence.Dispatched($at)
    }
    Require ($paired -gt 1000 -and $starts -gt 100) 'Continuous walking blocked first-step pairing.'
    $passed++
    $cadence=[MineCome.Probes.GameplayStepCadence]::new()
    $cadence.Dispatched(0)
    Require ($cadence.AfterView(11,1,0,0) -eq 20) 'A first camera cannot establish a turn.'
    $cadence.Dispatched(20)
    Require ($cadence.AfterView(30,0,1,0) -eq 20) 'A turn cannot accelerate without previous dispatch credit.'
    $cadence.Dispatched(43)
    Require ($cadence.AfterView(53,0,0,1) -eq 17) 'A vertical turn could not recover a late delivery.'
    $cadence.Dispatched(60)
    Require ($cadence.AfterView(67,1,0,0) -eq 20) 'A second turn reused the preceding credit.'
    $cadence.Dispatched(90)
    Require ($cadence.AfterView(98,1,.001,0) -eq 20) 'Stable camera noise accelerated a view.'
    $cadence.Dispatched(110)
    Require ($cadence.AfterView(118,0,1,0) -eq 1000.0/60) 'A rapid turn exceeded the frame budget.'
    $cadence.Dispatched(130)
    Require ($cadence.AfterView(151,1,0,0) -eq 20) 'A stalled reply triggered a burst.'
    $cadence.Dispatched(155)
    Require ($cadence.AfterView(159,0,1,0) -eq 20) 'Old direction survived the stalled reply.'
    $cadence.Dispatched(175)
    Require ($cadence.AfterView(181,[double]::NaN,0,1) -eq 20) 'A malformed camera contributed to turn timing.'
    $at=0.0;$fast=0
    $cadence=[MineCome.Probes.GameplayStepCadence]::new()
    for($i=0;$i -lt 1000;$i++){
        $cadence.Dispatched($at)
        $gap=$cadence.AfterView(($at+10),[Math]::Sin($i*.03),[Math]::Cos($i*.03),0)
        if($gap -lt 20){$fast++}
        if($gap -lt 1000.0/60 -or $gap -gt 20 -or $at+$gap+.000001 -lt ($i+1)*20){throw 'Turn cadence violated per-frame or long-run budget.'}
        $at+=$gap+($i%7)*.5
    }
    Require ($fast -gt 500) 'Sustained turns did not use actual prior dispatch slack.'
    $passed+=10
    $tracker.AddPose(100,102,104, 5,3)
    $tracker.AddPose(150,153,154, 5,3)
    $tracker.AddPose(200,204,209, 5.004,3.12,$true)
    $tracker.AddPose(250,251,258, 5.14,3.12)
    $tracker.AddPose(300,299,301, 5.14,3.12)
    $timingPose=$tracker.Pose()
    Require ($timingPose.first_steps.Count -eq 1 -and $timingPose.first_steps[0].paired -and
        $timingPose.first_steps[0].captured -eq 200 -and $timingPose.first_steps[0].read -eq 204 -and
        $timingPose.first_steps[0].batch -eq 209) 'Initial pose timeline changed.'
    Require ($timingPose.capture_to_validated_ms.invalid -eq 1 -and $timingPose.capture_to_validated_ms.count -eq 4 -and
        $timingPose.capture_to_batch_ms.count -eq 5 -and $timingPose.capture_to_batch_ms.p50 -eq 4 -and
        $timingPose.first_step_to_batch_ms.count -eq 1 -and $timingPose.first_step_to_batch_ms.max -eq 9) 'Pose timing counted repeated movement, a duplicate or clock skew incorrectly.'
    $passed++
    Require ($null -eq $timingPose.first_steps[0].target_foreground) 'An ordinary host must not query focus.'
    $focused=[MineCome.Probes.GameplayCameraTiming]::new(19,[Func[int,bool]]{param($target) $target -eq 19})
    $lost=[MineCome.Probes.GameplayCameraTiming]::new(19,[Func[int,bool]]{param($target) $false})
    $unknown=[MineCome.Probes.GameplayCameraTiming]::new(19,[Func[int,bool]]{param($target) throw 'unavailable'})
    foreach($sample in $focused,$lost,$unknown){
        $sample.AddPose(1,2,3,5,3)
        $sample.AddPose(112,113,114,5,4)
    }
    $yes=$focused.Pose().first_steps[0];$no=$lost.Pose().first_steps[0];$missing=$unknown.Pose().first_steps[0]
    Require ($yes.target_foreground -eq $true -and $no.target_foreground -is [bool] -and !$no.target_foreground -and
        $null -eq $missing.target_foreground) 'Foreground measurement must distinguish unavailable data from an inactive game.'
    $rows=@(foreach($item in @(@($yes,35000),@($no,90000),@($yes,25000),@($no,72000),@($no,88000),
                               @($missing,1000),@([pscustomobject]@{},2000),@([pscustomobject]@{target_foreground='false'},3000))){
        [pscustomobject]@{step=$item[0];edge=[pscustomobject]@{camera_return_us=$item[1]}}
    })
    $groups=@(Measure-GameplayStartFocus $rows)
    Require ($groups.Count -eq 2 -and
        $groups[0] -ceq 'KCD_START_FOCUS foreground=True count=2 camera_median_ms=30 camera_p95_ms=35' -and
        $groups[1] -ceq 'KCD_START_FOCUS foreground=False count=3 camera_median_ms=88 camera_p95_ms=90') 'Focus buckets mixed or included unknown starts.'
    Require (@(Measure-GameplayStartFocus $rows[5..7]).Count -eq 0) 'Older evidence should still verify without a focus label.'
    $passed+=4
    $trace=[MineCome.Probes.GameplayCameraTiming]::new()
    $reply=@{pose_seq=1L;sampled_engine_seconds=.125;camera=@{x=12.25;y=7L}}
    for($i=1;$i -le 3;$i++){$trace.Observe($i,20*$i,20*$i+3,20*$i+2,20*$i+4,20*$i+4,20*$i+5,$reply)}
    $trace.AddPose(5,7,9,5,2)
    $trace.AddPose(130,132,134,5,2.11,$true,13,131,4)
    $trace.Observe(4,135,210,225,230,232,232,$reply)
    $reply.camera.x=-9.0
    for($i=5;$i -le 5000;$i++){$trace.Observe($i,200+$i*20,204+$i*20,203+$i*20,205+$i*20,206+$i*20,206+$i*20,$null)}
    $window=$trace.Pose().start_views
    Require ($window.Count -eq 8 -and $window[0].seq -eq 2 -and $window[-1].seq -eq 9) 'Slow start was evicted by later camera samples.'
    Require ($window[2].request -eq 135 -and $window[2].response -eq 210 -and $window[2].parsed -eq 225 -and
        $window[2].ack -eq 230 -and $window[2].published -eq 232 -and $window[2].camera_x -eq 12.25 -and
        $window[2].engine_ms -eq 125 -and $window[2].pose -eq 1 -and $window[2].gc_total_ms -ge 0 -and
        $null -eq $window[3].engine_ms) 'First step timing replaced, misordered or retained a live reference.'
    $proof=$trace.Pose()|ConvertTo-Json -Depth 6 -Compress|ConvertFrom-Json
    Require ($proof.first_steps[0].poll -eq 131 -and $proof.first_steps[0].seq -eq 13 -and
        $proof.first_steps[0].view -eq $proof.start_views[2].seq) 'Cannot link a delayed read to its exact camera request.'
    Require ($proof.start_views[2].response -eq 210 -and $trace.Run().request_to_view_ms.count -eq 5000) 'Timing capture altered normal statistics or failed to serialize.'
    $measured=[MineCome.Probes.GameplayCameraTiming]::new()
    $schedule=[MineCome.Probes.GameplayStepCadence]::new()
    $schedule.Dispatched(0)
    foreach($n in 0,1,2){
        $null=$schedule.Pair($n+1,$n*50,1,2,3,$true)
        $measured.AddPose(5+$n*50,6+$n*50,7+$n*50,1,2)
    }
    $schedule.Dispatched(35)
    $window=$schedule.DepartureWindow(40,150,$true,$false)
    Require ($schedule.Pair(40,150,1.12,2,3,$true,$true,$true)) 'Measuring a start spent its dispatch credit.'
    $measured.AddPose(155,156,158,1.12,2,$true,4,155,8,$window)
    $schedule.Dispatched(40)
    $frozen=($measured.Pose()|ConvertTo-Json -Depth 6 -Compress|ConvertFrom-Json).first_steps[0].window
    Require ($frozen.solo -and !$frozen.pending -and !$frozen.turning -and $frozen.source_gap_ms -eq 50 -and
        $frozen.dispatch_gap_ms -eq 5 -and $frozen.still_ms -eq 150 -and $frozen.departure_credit_ms -eq 15 -and
        $frozen.ordinary_credit_ms -eq 10 -and $null -eq $proof.first_steps[0].window) 'Start evidence changed after dispatch or leaked into ordinary samples.'
    $passed+=2
    $gaps=[MineCome.Probes.GameplayCameraTiming]::new()
    $gaps.AddPose(5,7,9,5,2,$false,1,6)
    $gaps.Observe(1,10,68,65,69,71,72,$null)
    $gaps.AddPose(105,120,125,5,2.22,$true,3,116,2)
    Require ($gaps.Pose().first_steps[0].previous_seq -eq 1 -and $gaps.Pose().first_steps[0].seq -eq 3) 'Departure lost an overwritten pose.'
    $passed++
    $one=$gaps.Pose().delayed_steps[0]
    Require ($one.seq -eq 3 -and $one.previous_seq -eq 1 -and $one.source_gap_ms -eq 100 -and
        $one.batch_gap_ms -eq 116 -and $one.poll_age_ms -eq 11 -and $one.preparation_ms -eq 9 -and
        $one.host_gc_ms -ge 0 -and $one.longest_http_ms -eq 58 -and $one.longest_camera_ms -eq 62) 'Missing delivery or camera gap.'
    $gaps.AddPose(180,184,186,5,2.42,$false,4,182)
    $gaps.AddPose(280,284,286,5,2.42,$false,5,282)
    Require ($gaps.Pose().delayed_count -eq 1) 'Normal batch or idle pause reported as a delayed step.'
    foreach($n in 6..45){$gaps.AddPose(100*$n,100*$n+4,100*$n+6,5,$n,$false,$n,100*$n+2)}
    $recent=$gaps.Pose().delayed_steps
    Require ($recent.Count -eq 32 -and $recent[0].seq -eq 14 -and $recent[-1].seq -eq 45 -and
        $recent[0].longest_http_ms -eq 0 -and $recent[-1].longest_camera_ms -eq 0) 'Unbounded or inherited stride delays.'
    $passed+=3
    $passed+=4
    if($IsWindows){
        $signalRun=[guid]::NewGuid().ToString('N')
        $cts=[Threading.CancellationTokenSource]::new()
        $wake=[MineCome.Probes.GameplayPoseSignal]::new($signalRun,$cts.Token.WaitHandle)
        $name='Local\MineComeFirstStride_'+$signalRun
        $writer=$null
        try{
            Refuses {[MineCome.Probes.GameplayPoseSignal]::new($signalRun,$cts.Token.WaitHandle)}
            Refuses {[MineCome.Probes.GameplayPoseSignal]::new('invalid',$cts.Token.WaitHandle)}
            $writer=[Threading.EventWaitHandle]::OpenExisting($name)
            [void]$writer.Set();[void]$writer.Set();$wake.Wait(25);$wake.Wait(1)
            Require (!$wake.TryTake()) 'Empty camera poll manufactured a stride.'
            [void]$writer.Set();[void]$writer.Set()
            Require ($wake.TryTake() -and !$wake.TryTake()) 'Camera wait did not consume one coalesced stride.'
            $camera=[Threading.AutoResetEvent]::new($false)
            try{
                Refuses {$wake.WaitForCamera($camera,-1)}
                Refuses {$wake.WaitForCamera($camera,21)}
                Require (!$wake.WaitForCamera($camera,1)) 'Camera timeout manufactured a stride.'
                [void]$writer.Set();[void]$camera.Set()
                Require (!$wake.WaitForCamera($camera,2) -and !$camera.WaitOne(0)) 'A ready camera was delayed behind a stride.'
                Require ($wake.WaitForCamera($camera,2) -and !$wake.TryTake()) 'The simultaneous stride was lost or replayed.'
                Require (!$wake.TryRecheck(7)) 'An empty stride signal postponed a camera.'
                [void]$writer.Set()
                Require ($wake.TryRecheck(7)) 'A late first step could not join the due camera.'
                [void]$writer.Set()
                Require (!$wake.TryRecheck(7) -and !$wake.TryRecheck(6) -and $wake.TryRecheck(8)) 'Duplicate or older camera recheck consumed a second event.'
                $cts.Cancel();[void]$writer.Set();[void]$camera.Set()
                Require (!$wake.TryRecheck(9)) 'A cancelled worker repeated its pose pass.'
                Require (!$wake.WaitForCamera($camera,2) -and $camera.WaitOne(0)) 'A cancellation consumed the waiting camera.'
                $wake.Wait(25)
                Require (!$wake.TryTake() -and $writer.WaitOne(0)) 'Camera wait consumed a stride after cancellation.'
                $counts=$wake.Counters()
                Require ($counts.wakes -eq 5 -and $counts.rechecks -eq 2 -and $counts.timeouts -eq 1 -and $counts.cameraInterrupts -eq 1) 'Stride probes changed idle timeout or cancellation accounting.'
                $passed+=10
            }finally{$camera.Dispose()}
        }finally{if($writer){$writer.Dispose()};$wake.Dispose();$cts.Dispose()}
        Refuses {[Threading.EventWaitHandle]::OpenExisting($name)}
        $press=[Threading.AutoResetEvent]::new($true)
        $stopPress=[Threading.CancellationTokenSource]::new()
        $waiter=[MineCome.Probes.GameplayPoseSignal]::new($signalRun,$stopPress.Token.WaitHandle)
        $first=[Threading.EventWaitHandle]::OpenExisting($name)
        try{
            Require (!$waiter.TryRecheck(1,$press,$false) -and $press.WaitOne(0)) 'Moving input yielded a camera.'
            [void]$first.Set()
            Require ($waiter.TryRecheck(2,$press,$true)) 'First accepted pose lost precedence over an intent.'
            [void]$press.Set()
            $held=$waiter.TryRecheck(3,$press,$true)
            if($held){
                Require (!$waiter.TryRecheck(3,$press,$true) -and !$press.WaitOne(0) -and
                    $waiter.Counters().anticipated -eq 1 -and !$waiter.Counters().joinedStarts) 'Empty press rechecked twice or created a step.'
            }else{Require ($press.WaitOne(0)) 'Missing high-resolution clock consumed a press.'}
            $stopPress.Cancel();[void]$press.Set()
            Require (!$waiter.TryRecheck(4,$press,$true) -and $press.WaitOne(0)) 'Canceled work consumed the pending press.'
            $passed+=4
        }finally{$first.Dispose();$waiter.Dispose();$press.Dispose();$stopPress.Dispose()}
        $passed+=7
        $cad=[MineCome.Probes.GameplayPoseSignal]
        Require ($cad::WalkFits(10,20) -and !$cad::WalkFits(10.001,20) -and
            $cad::WalkFits(6.66,(1000/60)) -and !$cad::WalkFits(6.67,(1000/60)) -and
            !$cad::WalkFits(-1,20) -and !$cad::WalkFits(0,[double]::NaN) -and
            !$cad::WalkFits(0,21) -and !$cad::WalkFits([double]::PositiveInfinity,20)) 'A walk could consume reserved camera time.'
        $optional=[Threading.AutoResetEvent]::new($true)
        $stopWalk=[Threading.CancellationTokenSource]::new()
        $idle=[MineCome.Probes.GameplayPoseSignal]::new($signalRun,$stopWalk.Token.WaitHandle)
        $first=[Threading.EventWaitHandle]::OpenExisting($name)
        try{
            $idle.WaitBetweenViews($optional,1,11,20)
            Require ($optional.WaitOne(0) -and !$idle.Counters().walkWakes) 'A late step triggered an unpaired request.'
            [void]$optional.Set();[void]$first.Set()
            $idle.WaitBetweenViews($optional,2,0,20)
            Require ($idle.Counters().wakes -eq 1 -and !$idle.Counters().walkWakes) 'A walk superseded a simultaneous first step.'
            $idle.WaitBetweenViews($optional,2,0,20)
            Require ($idle.Counters().walkWakes -eq 1 -and !$optional.WaitOne(0)) 'An early walk failed to interrupt idle time exactly once.'
            # Enter exactly at the last admissible instant. When the
            # waiter resumes the same deadline must still own this wait.
            [void]$optional.Set()
            $arms=$idle.Counters().timerWaits
            $idle.WaitBetweenViews($optional,3,10,20)
            $counts=$idle.Counters()
            Require ($counts.walkLate -eq 1 -and $counts.walkWakes -eq 1 -and $counts.timeouts -eq 2 -and
                $counts.timerWaits-$arms -le 1) 'A signal crossing the cutoff renewed or interrupted the wait.'
            [void]$optional.Set();$stopWalk.Cancel()
            $idle.WaitBetweenViews($optional,2,0,20)
            Require ($optional.WaitOne(0) -and $idle.Counters().walkWakes -eq 1) 'A walk escaped cancellation.'
            $passed+=6
        }finally{$first.Dispose();$idle.Dispose();$stopWalk.Dispose();$optional.Dispose()}
        $pending=[Threading.AutoResetEvent]::new($true)
        $walkGate=[Threading.AutoResetEvent]::new($true)
        $exitGate=[Threading.CancellationTokenSource]::new()
        $notify=[MineCome.Probes.GameplayPoseSignal]::new($signalRun,$exitGate.Token.WaitHandle,$pending)
        $first=[Threading.EventWaitHandle]::OpenExisting($name)
        try{
            Require (!$notify.TryTake() -and !$notify.TryRecheck(1)) 'A projectile impersonated a first stride.'
            $notify.WaitBetweenViews($walkGate,5,15,20)
            Require ($notify.Counters().projectileWakes -eq 1 -and $walkGate.WaitOne(0)) 'The late walking cutoff suppressed a shot.'
            [void]$pending.Set();[void]$first.Set()
            $notify.Wait(5)
            Require ($notify.Counters().wakes -eq 1 -and $notify.Counters().projectileWakes -eq 1) 'A simultaneous shot superseded a first step.'
            $notify.WaitBetweenViews($walkGate,5,1,20)
            Require ($notify.Counters().projectileWakes -eq 2 -and !$pending.WaitOne(0)) 'The projectile wake did not survive the first step.'
            [void]$pending.Set();$exitGate.Cancel()
            $notify.Wait(5)
            Require ($pending.WaitOne(0) -and $notify.Counters().projectileWakes -eq 2) 'Projectile wake escaped cancellation.'
            $passed+=5
        }finally{$first.Dispose();$notify.Dispose();$exitGate.Dispose();$walkGate.Dispose();$pending.Dispose()}
    }
    if($MeasureWaits -and $IsWindows){
        # An idle worker and identical deadlines on this Windows host.
        # Keep the measurement separate from assertions and game timing.
        $source=[Threading.CancellationTokenSource]::new()
        $timer=[MineCome.Probes.GameplayPoseSignal]::new([guid]::NewGuid().ToString('N'),$source.Token.WaitHandle)
        $replySignal=[Threading.AutoResetEvent]::new($false)
        try{
            foreach($ms in 1,2,5,10){
                $a=[Collections.Generic.List[double]]::new()
                $b=[Collections.Generic.List[double]]::new()
                $watch=[Diagnostics.Stopwatch]::new()
                for($i=-4;$i -lt 96;$i++){
                    $ordinary=(($i+5)%4 -lt 2)
                    $watch.Restart()
                    if($ordinary){$null=$replySignal.WaitOne($ms)}
                    elseif($ms -eq 2){$null=$timer.WaitForCamera($replySignal,$ms)}
                    else{$timer.Wait($ms)}
                    $watch.Stop()
                    if($i -ge 0){
                        if($ordinary){$a.Add($watch.Elapsed.TotalMilliseconds)}
                        else{$b.Add($watch.Elapsed.TotalMilliseconds)}
                    }
                }
                $a.Sort();$b.Sort()
                Write-Output ('HOST_WAIT target_ms={0} samples=48 ordinary_p50={1:F3} ordinary_p95={2:F3} worker_p50={3:F3} worker_p95={4:F3}' -f $ms,$a[23],$a[45],$b[23],$b[45])
            }
            $stats=$timer.Counters()
            Write-Output "HOST_TIMER armed=$($stats.timerWaits) fired=$($stats.timerFires) no_games=true"
        }finally{$replySignal.Dispose();$timer.Dispose();$source.Dispose()}
    }
    $tracker.Add(100020,100025,100028,0)
    $partial=$tracker.Run()
    Require ($partial.request_to_aim_ms.count -eq 5001 -and $partial.request_to_view_ms.count -eq 5000 -and
        $partial.aim_to_view_ms.count -eq 5000) 'An unpublished view was counted.'
    $passed+=4
    $directDir=Join-Path $directory "runtime/evidence/gameplay-kcd-20261214-123456-$($identity.Run)"
    [void][IO.Directory]::CreateDirectory($directDir)
    $channel=New-GameplayViewChannel (Join-Path $directDir 'view.json') $directory $identity.Run
    Require ($channel -and (Test-Path (Join-Path $channel 'camera-layout.xml'))) 'Missing XML reply definition.'
    Require (!(New-GameplayViewChannel $viewFile $directory $identity.Run)) 'Unowned output path admitted.'
    $reply=Join-Path $channel 'camera-reply.xml'
    $encoded='<Data sample="{&quot;schema&quot;:1,&quot;run&quot;:&quot;'+$identity.Run+'&quot;,&quot;event&quot;:&quot;view&quot;,&quot;seq&quot;:2}" />'
    [IO.File]::WriteAllText($reply,$encoded)
    Require ((Read-GameplayViewReply $reply $identity.Run 2).seq -eq 2) 'Direct reply did not round-trip.'
    # Keep the direct transport's scalar types, even with a non-English
    # decimal separator. Field names belong to the native Lua writer.
    # A malformed ambient dialogue error in kcd.log must not terminate
    # movement or hide an adjacent rejection. Keep relay-owned lines strict.
    $logReader=[MineCome.Probes.GameplayReceiptLog]
    $ambient=[byte[]](91,65,73,93,32,171,249,99,10)
    $oneReceipt="[MineComeGameplayMovement] {}`r`n"
    $twoReceipt="prefix [MineComeGameplayDialogue] run=x`n"
    $first=[Text.Encoding]::UTF8.GetBytes($oneReceipt)
    $second=[Text.Encoding]::UTF8.GetBytes($twoReceipt)
    $mixed=[byte[]]($first+$ambient+$second+[byte]240)
    Require ($logReader::Decode($mixed,$mixed.Length-1) -ceq ($oneReceipt+$twoReceipt)) 'Ambient bytes corrupted valid or prefixed receipts.'
    Require ($logReader::Decode($ambient,$ambient.Length) -ceq '') 'An ambient error became a gameplay receipt.'
    Refuses {$logReader::Decode($mixed,$mixed.Length)}
    $dirty=[byte[]]($first[0..($first.Length-3)]+$ambient)
    Refuses {$logReader::Decode($dirty,$dirty.Length)}
    $passed+=4
    $codec=[MineCome.Probes.GameplayCameraReply]
    foreach($badSample in @('{"seq":1,"seq":2}','{"seq":1,"Seq":2}',
            '{"eye":{"x":1,"\u0078":2}}','{"eye":{"x":1e400}}',
            '{"eye":[]}','{"1":{"2":{"3":{"4":{"5":{"6":{}}}}}}}','null')){
        Refuses {$codec::Decode($badSample)}
        $passed++
    }
    $beforeCulture=[Globalization.CultureInfo]::CurrentCulture
    try{
        [Globalization.CultureInfo]::CurrentCulture=[Globalization.CultureInfo]::GetCultureInfo('de-DE')
        $raw='{"eye":{"x":1.2345678901234567,"y":-1.047e-14,"z":-0},"active":true,"seq":11,"terrain_hit":false,"run":"'+$identity.Run+'"}'
        $decoded=$codec::Decode($raw)
        $encodedFields=$codec::Encode([ordered]@{eye=$decoded.eye;active=$decoded.active;seq=$decoded.seq;terrain_hit=$decoded.terrain_hit;run=$decoded.run})
        $pairFields=ConvertFrom-Json -InputObject ([Text.Encoding]::UTF8.GetString($encodedFields))
        Require ($pairFields.eye.x -eq 1.2345678901234567 -and $pairFields.eye.y -eq -1.047e-14 -and $pairFields.eye.z -eq 0 -and
            $pairFields.active -is [bool] -and $pairFields.active -and $pairFields.terrain_hit -is [bool] -and !$pairFields.terrain_hit -and
            $pairFields.seq -is [long] -and $pairFields.seq -eq 11 -and $pairFields.run -ceq $identity.Run) 'Direct camera scalar types or precision changed.'
        $passed++
    }finally{[Globalization.CultureInfo]::CurrentCulture=$beforeCulture}
    # Keep player look and render camera separate in third person. Only
    # the exact same run and request may publish both packets.
    $pairer=[MineCome.Probes.GameplayCameraReply+DirectCamera]::new($identity.Run,$identity.WorldId,$identity.PatchRun,$identity.PatchHash,$identity.Pid,$identity.Start)
    $cameraJson='{"schema":1,"run":"'+$identity.Run+'","seq":2,"event":"view","forward":{"x":0,"y":1,"z":0},"up":{"x":0,"y":0,"z":1},"camera":{"x":0,"y":2,"z":4},"eye":{"x":1,"y":2,"z":3},"camera_forward":{"x":1,"y":0,"z":0},"camera_up":{"x":0,"y":0,"z":1},"fov":1.125,"perspective":1,"aim_direction":{"x":0,"y":-1,"z":0},"aim":{"known":true,"terrain_hit":false,"range":4.5,"distance":-1}}'
    $directReply=$codec::Decode($cameraJson)
    $pair=$pairer.Pack($directReply,2,$now)
    $target=ConvertFrom-Json ([Text.Encoding]::UTF8.GetString($pair.AimBytes))
    $look=ConvertFrom-Json ([Text.Encoding]::UTF8.GetString($pair.ViewBytes))
    Require ($target.schema -eq 3 -and $target.origin.x -eq 1 -and $target.direction.y -eq -1 -and $target.camera_origin.x -eq 0 -and
        $target.camera_direction.x -eq 1 -and $target.world_id -ceq $identity.WorldId -and $target.perspective -eq 1 -and
        $target.known -eq $true -and $target.terrain_hit -is [bool] -and !$target.terrain_hit -and $target.vertical_fov -eq 1.125 -and
        $look.schema -eq 1 -and $look.forward.y -eq 1 -and $look.up.z -eq 1 -and $look.utc_ms -eq $target.utc_ms -and
        $look.seq -eq 2 -and $target.seq -eq 2 -and $look.target_start_filetime -is [string] -and
        $look.target_start_filetime -ceq $identity.Start -and $look.patch_sha256 -ceq $identity.PatchHash) 'Direct view and aim disagree.'
    Require (!$target.PSObject.Properties['wall_normal']) 'An ordinary aim acquired a wall field.'
    $normal='{"x":0.0,"y":1,"z":0}'
    $wallJson=$cameraJson.Replace('"distance":-1','"distance":0.1,"wall_normal":'+$normal)
    foreach($sample in @($wallJson,$wallJson.Replace('0.1,','4.5,').Replace($normal,'{"x":0.2,"y":0.96,"z":-0.2}'))){
        $wallPair=$pairer.Pack($codec::Decode($sample),2,$now)
        $wall=ConvertFrom-Json ([Text.Encoding]::UTF8.GetString($wallPair.AimBytes))
        Require ($wall.schema -eq 3 -and $wall.wall_normal.y -eq ($sample|ConvertFrom-Json).aim.wall_normal.y -and
            $wall.wall_normal.z -eq ($sample|ConvertFrom-Json).aim.wall_normal.z -and
            [Text.Encoding]::UTF8.GetString($wallPair.ViewBytes) -ceq [Text.Encoding]::UTF8.GetString($pair.ViewBytes)) 'Native wall axes or paired view changed.'
        $passed++
    }
    foreach($badNormal in @('null','false','[]','{"x":0,"y":1}','{"x":0,"y":1,"z":0,"w":0}',
        '{"x":0,"y":1,"z":0,"x":0}','{"x":0,"y":"1","z":0}','{"x":0,"y":true,"z":0}',
        '{"x":0,"y":1e400,"z":0}','{"x":0,"y":0.99,"z":0}','{"x":0,"y":1.01,"z":0}',
        '{"x":0,"y":0.97,"z":0.24}','{"x":0.6,"y":0.8,"z":0}','{"x":0,"y":-1,"z":0}',
        '{"x":0.99,"y":0.14,"z":0}')){
        Refuses {$pairer.Pack($codec::Decode($wallJson.Replace($normal,$badNormal)),2,$now)}
        $passed++
    }
    foreach($badWall in @($wallJson.Replace('"known":true','"known":false'),$wallJson.Replace('"known":true','"known":1'),
        $wallJson.Replace('"terrain_hit":false','"terrain_hit":true'),$wallJson.Replace('"terrain_hit":false','"terrain_hit":0'),
        $wallJson.Replace('0.1,','0.099,'),$wallJson.Replace('0.1,','4.501,'),$wallJson.Replace('0.1,','"1",'),
        $wallJson.Replace('"y":-1','"y":"-1"'))){
        Refuses {$pairer.Pack($codec::Decode($badWall),2,$now)}
        $passed++
    }
    Refuses {$pairer.Pack($directReply,3,$now)}
    Refuses {$pairer.Pack($codec::Decode($cameraJson.Replace($identity.Run,('f'*32))),2,$now)}
    Refuses {$pairer.Pack($codec::Decode($cameraJson.Replace('"seq":2','"seq":"2"')),2,$now)}
    Refuses {$pairer.Pack($codec::Decode($cameraJson.Replace('"seq":2','"seq":2.25')),2,$now)}
    $passed+=5
    Require (!(Read-GameplayViewReply $reply $identity.Run 3)) 'A prior view was reused.'
    Refuses {Read-GameplayViewReply $reply $identity.Run 1}
    Refuses {Read-GameplayViewReply $reply ('c'*32) 2}
    [IO.File]::WriteAllText($reply,'<Data sample="')
    Require (!(Read-GameplayViewReply $reply $identity.Run 2)) 'Partial write accepted.'
    [IO.File]::WriteAllText($reply,'<!DOCTYPE Data [<!ENTITY a "sample">]><Data sample="&a;" />')
    Require (!(Read-GameplayViewReply $reply $identity.Run 2)) 'Entity expansion allowed.'
    [IO.File]::WriteAllText($reply,'x'*16385)
    Refuses {Read-GameplayViewReply $reply $identity.Run 2}
    [IO.File]::Delete($reply)
    $passed+=9
    # A timed-out response may only discard a complete, single-purpose
    # camera request with an independent receipt for the same accepted pose.
    $r=$identity.Run
    $sampleCall="MineCome.GameplayMovementCheck('$r',MineCome.GameplayMovementSample('$r',4,true))"
    $sampleProof=@{schema=1;run=$r;event='view';seq=4;pose_seq=7;applied_seq=6;result='sampled'
        active=$true;camera_basis_valid=$true;perspective=0;fov=1.2}
    $one=[pscustomobject]@{seq=7;source_ms=250;utc_ms=1000;position=@{x=1.;y=2.;z=3.};eyeHeight=1.62
        perspective_request=0;camera_collision=@{generation=1};gliding=$false}
    $poseCall="MineCome.GameplayMovementCheck('$r',$(ConvertTo-GameplayMovementPoseCommand $r $one $true))"
    $pair=@($poseCall,$sampleCall)
    $xml='<Data sample="'+[Security.SecurityElement]::Escape(($sampleProof|ConvertTo-Json -Compress))+'" />'
    [IO.File]::WriteAllText($reply,$xml)
    Require (Test-GameplayTimeoutReceipt $reply $r 4 6 $pair $one 1010 1170) 'An observed pose and matching sample should allow a fresh frame.'
    Require (Test-GameplayTimeoutReceipt $reply $r 4 7 @($sampleCall) $null 1010 1238) 'A lone matched view should be disposable.'
    # PowerShell compares against the type of the left operand. A Boolean
    # true must not match a nonempty string or the numeric schema.
    foreach($field in 'schema','run','event','result'){
        $invalidProof=$sampleProof.Clone();$invalidProof[$field]=$true
        [IO.File]::WriteAllText($reply,'<Data sample="'+[Security.SecurityElement]::Escape(($invalidProof|ConvertTo-Json -Compress))+'" />')
        if($field -eq 'result'){
            Require (!(Test-GameplayTimeoutReceipt $reply $r 4 6 $pair $one 1010 1170)) 'A Boolean camera result acknowledged the request.'
        }else{
            Refuses {Read-GameplayViewReply $reply $r 4}
        }
        $passed++
    }
    [IO.File]::WriteAllText($reply,$xml)
    Require (!(Test-GameplayTimeoutReceipt $reply $r 4 6 @($sampleCall) $null 1010 1170)) 'A missing pose was treated as received.'
    Require (!(Test-GameplayTimeoutReceipt $reply $r 4 6 $pair $one 1010 1255)) 'An old pose received a new lease.'
    Require (!(Test-GameplayTimeoutReceipt $reply $r 4 6 $pair $one 1010 1009)) 'Backwards time should never permit recovery.'
    Require (!(Test-GameplayTimeoutReceipt $reply $r 4 6 @('MineCome.GameplayBlocksHeartbeat()',$sampleCall) $one 1010 1170)) 'Unacknowledged action accepted.'
    Require (!(Test-GameplayTimeoutReceipt $reply $r 4 6 (@('other')+$pair) $one 1010 1170)) 'Additional statement accepted.'
    $one.position.z=4.
    Require (!(Test-GameplayTimeoutReceipt $reply $r 4 6 $pair $one 1010 1170)) 'Incorrect position accepted.'
    $one.position.z=3.
    $spin=$one.PSObject.Copy();$spin|Add-Member -NotePropertyName riptide -NotePropertyValue $true
    $spinCall="MineCome.GameplayMovementCheck('$r',$(ConvertTo-GameplayMovementPoseCommand $r $spin $true))"
    Require (!(Test-GameplayTimeoutReceipt $reply $r 4 6 @($spinCall,$sampleCall) $spin 1010 1170)) 'Camera proof acknowledged Riptide as an ordinary stride.'
    $passed++
    $mountSuffix=[ordered]@{minecart=',nil,nil,nil,true';horse=',nil,nil,nil,nil,true';boat=',nil,nil,nil,nil,nil,true'}
    foreach($mount in $mountSuffix.Keys){
        $rider=$one.PSObject.Copy();$rider|Add-Member -NotePropertyName $mount -NotePropertyValue $true
        $riderCall="MineCome.GameplayMovementCheck('$r',$(ConvertTo-GameplayMovementPoseCommand $r $rider $true))"
        Require (!(Test-GameplayTimeoutReceipt $reply $r 4 6 @($riderCall,$sampleCall) $rider 1010 1170)) "Camera proof acknowledged a $mount pose as an ordinary stride."
        $passed++
    }
    $one|Add-Member -NotePropertyName lifecycle -NotePropertyValue dead
    $one|Add-Member -NotePropertyName respawn_epoch -NotePropertyValue 1
    foreach($phase in 'dead','depart','respawn','arrive'){
        $one.lifecycle=$phase
        if($phase -ceq 'respawn'){$one|Add-Member -NotePropertyName respawn_from -NotePropertyValue ([pscustomobject]@{x=0.;y=2.;z=3.})}
        # Use an exact matching body so only the lifecycle exclusion prevents
        # the camera proof from standing in for a missing relocation receipt.
        $pair[0]="MineCome.GameplayMovementCheck('$r',$(ConvertTo-GameplayMovementPoseCommand $r $one $true))"
        Require (!(Test-GameplayTimeoutReceipt $reply $r 4 6 $pair $one 1010 1170)) "Camera proof acknowledged $phase."
    }
    [IO.File]::Delete($reply)
    Require (!(Test-GameplayTimeoutReceipt $reply $r 4 7 @($sampleCall) $null 1010 1170)) 'Missing camera file accepted.'
    $passed+=10
    $readProbe=Join-Path $directory 'bounded.json'
    $max='x'*20480
    [IO.File]::WriteAllText($readProbe,$max)
    $bytes=[MineCome.Probes.GameplayPoseFields]::Snapshot($readProbe,20480,$null)
    Require ($bytes -ceq $max -and [object]::ReferenceEquals($bytes,[MineCome.Probes.GameplayPoseFields]::Snapshot($readProbe,20480,$bytes))) 'Repeat should reuse only a byte-identical string.'
    [IO.File]::WriteAllText($readProbe,('x'*20479+'y'))
    Require ([MineCome.Probes.GameplayPoseFields]::Snapshot($readProbe,20480,$bytes) -cne $bytes) 'Same-length replacement was hidden.'
    Refuses {[MineCome.Probes.GameplayPoseFields]::Snapshot($readProbe,4096,$bytes)}
    Refuses {[MineCome.Probes.GameplayPoseFields]::Snapshot($readProbe,20481,$bytes)}
    [IO.File]::WriteAllText($readProbe,'éa')
    Require ([MineCome.Probes.GameplayPoseFields]::Snapshot($readProbe,4096,'éa') -ceq 'éa') 'Valid UTF-8 changed.'
    [IO.File]::WriteAllBytes($readProbe,[byte[]]@(255,97))
    Refuses {[MineCome.Probes.GameplayPoseFields]::Snapshot($readProbe,4096,'ÿa')}
    [IO.File]::WriteAllText($readProbe,'')
    Refuses {[MineCome.Probes.GameplayPoseFields]::Snapshot($readProbe,4096,'')}
    $passed+=7
    Write-Pose $valid
    $p=Read-GameplayMovementPose $poseFile $identity $bounds 0 -1 $now
    Require ($p.seq -eq 1 -and $p.position.z -eq 3) 'Fresh pose read differs.';$passed++
    Require ($p.gliding -ceq $false -and $p.eyeHeight -eq 1.62) 'Legacy pose aerial defaults differ.'
    foreach($eye in @(.35,.4,1.27,1.62,1.7)){
        $v=Copy-Pose;$v.eyeHeight=$eye;$v.gliding=$false;Write-Pose $v
        $read=Read-GameplayMovementPose $poseFile $identity $bounds 0 -1 $now
        Require ($read.eyeHeight -eq $eye -and -not $read.gliding) 'Valid vanilla pose eye height rejected.'
    };$passed++
    foreach($change in @(@{gliding='true'},@{gliding=1},@{gliding=$null},@{eyeHeight='0.4'},@{eyeHeight=$true},@{eyeHeight=$null},@{eyeHeight=.349},@{eyeHeight=1.701},@{gliding=$true},@{gliding=$true;eyeHeight=1.62},@{gliding=$true;eyeHeight=.401},@{gliding=$false;eyeHeight=.4;extra=1})){
        $v=Copy-Pose;foreach($key in $change.Keys){$v[$key]=$change[$key]};Write-Pose $v
        Refuses {Read-GameplayMovementPose $poseFile $identity $bounds 0 -1 $now $false $true}
    };$passed++
    $v=Copy-Pose;$v.eyeHeight=.4;$v.gliding=$true;Write-Pose $v
    Refuses {Read-GameplayMovementPose $poseFile $identity $bounds 0 -1 $now}
    $read=Read-GameplayMovementPose $poseFile $identity $bounds 0 -1 $now $false $true
    Require ($read.gliding -and $read.eyeHeight -eq .4) 'Explicit flight pose rejected.'
    $command=ConvertTo-GameplayMovementPoseCommand $identity.Run $read
    Require ($command -ceq "MineCome.GameplayMovementPose('$($identity.Run)',1,0,1,2,3,nil,nil,nil,nil,nil,nil,nil,0.4,true)") 'New aerial arguments shifted legacy fields.'
    $hover=Copy-WorldPose;$hover.perspective_request=0;$hover.eyeHeight=1.62;$hover.gliding=$false;$hover.flying=$true;Write-Pose $hover
    $flyingPose=Read-GameplayMovementPose $poseFile $identity $bounds 0 -1 $now $true $true
    Require ($flyingPose.flying -is [bool] -and $flyingPose.flying) 'Hover flag lost.'
    $hover.grounded_start=$true;Write-Pose $hover
    Refuses {Read-GameplayMovementPose $poseFile $identity $bounds 0 -1 $now $true $true}
    $hover.Remove('grounded_start');$hover.flying=$false;Write-Pose $hover
    Refuses {Read-GameplayMovementPose $poseFile $identity $bounds 0 -1 $now $true $true}
    $passed+=3
    $v=Copy-WorldPose;$v.perspective_request=0;$v.eyeHeight=1.62;$v.gliding=$false;$v.grounded_start=$true;Write-Pose $v
    $start=Read-GameplayMovementPose $poseFile $identity $bounds 0 -1 $now $true $true
    Require ($start.grounded_start -is [bool] -and $start.grounded_start) 'Grounded server start missing.'
    $plain=ConvertTo-GameplayMovementPoseCommand $identity.Run $start $true
    $solo=ConvertTo-GameplayMovementPoseCommand $identity.Run $start $true $true
    Require ($plain.EndsWith(',1.62,false)') -and $solo -ceq ($plain.Substring(0,$plain.Length-1)+",nil,$($start.seq))")) 'Start token shifted pose arguments.'
    Refuses {ConvertTo-GameplayMovementPoseCommand $identity.Run $start $false $true}
    Refuses {ConvertTo-GameplayMovementPoseCommand $identity.Run $read $true $true}
    $passed+=3
    $passed++
    foreach($case in 'third','fall','glide','crouch','height','type','ignored','null','missing_glide','life'){
        $v=Copy-WorldPose;$v.perspective_request=0;$v.eyeHeight=1.62;$v.gliding=$false;$v.grounded_start=$true
        switch($case){
            third {$v.perspective_request=1}
            fall {$v.falling=$true}
            glide {$v.gliding=$true;$v.eyeHeight=.4}
            crouch {$v.eyeHeight=1.27}
            height {$v.Remove('eyeHeight')}
            type {$v.grounded_start='true'}
            ignored {$v.grounded_start=$false}
            null {$v.grounded_start=$null}
            missing_glide {$v.Remove('gliding')}
            life {$v.lifecycle='dead';$v.respawn_epoch=1}
        }
        Write-Pose $v
        Refuses {Read-GameplayMovementPose $poseFile $identity $bounds 0 -1 $now $true $true}
        $passed++
    }
    $v=Copy-WorldPose;$v.perspective_request=0;$v.eyeHeight=1.62;$v.gliding=$false;$v.terrain_rise=$true;Write-Pose $v
    $rise=Read-GameplayMovementPose $poseFile $identity $bounds 0 -1 $now $true $true
    Require ((ConvertTo-GameplayMovementPoseCommand $identity.Run $rise $true).EndsWith(',1.62,false,nil,nil,nil,nil,nil,nil,true)')) 'Terrain rise shifted pose arguments.'
    Refuses {ConvertTo-GameplayMovementPoseCommand $identity.Run $rise $true $true}
    Refuses {Read-GameplayMovementPose $poseFile $identity $bounds 0 -1 $now $true $false}
    $passed+=3
    foreach($change in @(@{terrain_rise=$false},@{terrain_rise='true'},@{terrain_rise=$null},@{grounded_start=$true},
                           @{riptide=$true},@{boat=$true},@{falling=$true},@{gliding=$true;eyeHeight=.4},@{lifecycle='dead';respawn_epoch=1})){
        $bad=$v.Clone()
        foreach($key in $change.Keys){$bad[$key]=$change[$key]}
        Write-Pose $bad
        Refuses {Read-GameplayMovementPose $poseFile $identity $bounds 0 -1 $now $true $true}
        Refuses {ConvertTo-GameplayMovementPoseCommand $identity.Run ([pscustomobject]$bad) $true}
        $passed+=2
    }
    $v=Copy-WorldPose;$v.eyeHeight=1.62;$v.falling=$true;$v.gliding=$false;Write-Pose $v
    $fall=Read-GameplayMovementPose $poseFile $identity $bounds 0 -1 $now $true $true
    Require ((ConvertTo-GameplayMovementPoseCommand $identity.Run $fall $true).EndsWith(',1.62,false,true)')) 'World fall did not reach the gravity profile.'
    Refuses { Read-GameplayMovementPose $poseFile $identity $bounds 0 -1 $now $false $true }
    foreach($flag in @('true',1,$false,$null)){$v.falling=$flag;Write-Pose $v;Refuses {Read-GameplayMovementPose $poseFile $identity $bounds 0 -1 $now $true $true}}
    $v.falling=$true;$v.gliding=$true;$v.eyeHeight=.4;Write-Pose $v
    Refuses {Read-GameplayMovementPose $poseFile $identity $bounds 0 -1 $now $true $true};$passed+=7
    # Riptide can start upright, then move through intermediate eye heights.
    # It has a dedicated argument after the two optional falling/start slots.
    $spin=Copy-WorldPose;$spin.perspective_request=0;$spin.riptide=$true;$spin.gliding=$false
    foreach($height in 1.62,1.27,.4000000059604645,.4){
        $spin.eyeHeight=$height;Write-Pose $spin
        $read=Read-GameplayMovementPose $poseFile $identity $bounds 0 -1 $now $true $true
        $eye=$height.ToString('R',[Globalization.CultureInfo]::InvariantCulture)
        $expected="MineCome.GameplayMovementPose('$($identity.Run)',1,0,1,2,3,0,1,nil,nil,nil,nil,nil,$eye,false,nil,nil,true)"
        Require ($read.riptide -is [bool] -and $read.riptide -and !$read.gliding -and
            (ConvertTo-GameplayMovementPoseCommand $identity.Run $read $true).Equals($expected)) 'Riptide shifted optional arguments or eye height.'
        $passed++
    }
    Refuses {ConvertTo-GameplayMovementPoseCommand $identity.Run $read $true $true}
    Refuses {ConvertTo-GameplayMovementPoseCommand $identity.Run $read $false}
    Refuses {Read-GameplayMovementPose $poseFile $identity $bounds 0 -1 $now $true $false}
    $legacy=Copy-Pose;$legacy.riptide=$true;$legacy.gliding=$false;$legacy.eyeHeight=.4;Write-Pose $legacy
    Refuses {Read-GameplayMovementPose $poseFile $identity $bounds 0 -1 $now $false $true}
    $passed+=4
    foreach($bad in @($false,$null,1,'true',@($true),@{value=$true})){
        $v=$spin.Clone();$v.riptide=$bad;Write-Pose $v
        Refuses {Read-GameplayMovementPose $poseFile $identity $bounds 0 -1 $now $true $true};$passed++
    }
    foreach($field in 'gliding','eyeHeight'){
        $v=$spin.Clone();$v.Remove($field);Write-Pose $v
        Refuses {Read-GameplayMovementPose $poseFile $identity $bounds 0 -1 $now $true $true};$passed++
    }
    foreach($change in @(@{gliding=$true},@{falling=$true},@{grounded_start=$true;eyeHeight=1.62},@{eyeHeight=.349},@{eyeHeight=1.701},
        @{lifecycle='dead';respawn_epoch=1},@{lifecycle='respawn';respawn_epoch=1;respawn_from=$spin.position},
        @{lifecycle='depart';respawn_epoch=1},@{lifecycle='arrive';respawn_epoch=1;respawn_from=$spin.position})){
        $v=$spin.Clone();foreach($key in $change.Keys){$v[$key]=$change[$key]};Write-Pose $v
        Refuses {Read-GameplayMovementPose $poseFile $identity $bounds 0 -1 $now $true $true};$passed++
    }
    $json=$spin|ConvertTo-Json -Depth 6 -Compress
    foreach($key in '"Riptide":','"riptide\u0000":','"riptide":true,"ript\u0069de":'){
        [IO.File]::WriteAllText($poseFile,$json.Replace('"riptide":',$key))
        Refuses {Read-GameplayMovementPose $poseFile $identity $bounds 0 -1 $now $true $true};$passed++
    }
    # A passenger supplies its actual eye. A dismounted player omits the flag entirely.
    foreach($mount in $mountSuffix.Keys){
        $suffix=$mountSuffix[$mount]
        $mountedPose=Copy-WorldPose;$mountedPose.perspective_request=0;$mountedPose[$mount]=$true;$mountedPose.gliding=$false
        foreach($height in .35,1.7,1.62){
            $mountedPose.eyeHeight=$height;Write-Pose $mountedPose
            $read=Read-GameplayMovementPose $poseFile $identity $bounds 0 -1 $now $true $true
            $eye=$height.ToString('R',[Globalization.CultureInfo]::InvariantCulture)
            $expected="MineCome.GameplayMovementPose('$($identity.Run)',1,0,1,2,3,0,1,nil,nil,nil,nil,nil,$eye,false$suffix)"
            Require ($read.$mount -is [bool] -and $read.$mount -and
                (ConvertTo-GameplayMovementPoseCommand $identity.Run $read $true).Equals($expected)) 'Mounted pose changed positional arguments.'
            $passed++
        }
        Refuses {ConvertTo-GameplayMovementPoseCommand $identity.Run $read $true $true}
        Refuses {ConvertTo-GameplayMovementPoseCommand $identity.Run $read $false}
        Refuses {Read-GameplayMovementPose $poseFile $identity $bounds 0 -1 $now $true $false}
        $legacy=Copy-Pose;$legacy[$mount]=$true;$legacy.gliding=$false;$legacy.eyeHeight=1.62;Write-Pose $legacy
        Refuses {Read-GameplayMovementPose $poseFile $identity $bounds 0 -1 $now $false $true}
        $passed+=4
        foreach($field in 'gliding','eyeHeight'){
            $v=$mountedPose.Clone();$v.Remove($field);Write-Pose $v
            Refuses {Read-GameplayMovementPose $poseFile $identity $bounds 0 -1 $now $true $true};$passed++
        }
        foreach($other in $mountSuffix.Keys){
            if($other -eq $mount){continue}
            $mixed=$mountedPose.Clone();$mixed[$other]=$true;Write-Pose $mixed
            Refuses {Read-GameplayMovementPose $poseFile $identity $bounds 0 -1 $now $true $true}
            Refuses {ConvertTo-GameplayMovementPoseCommand $identity.Run ([pscustomobject]$mixed) $true}
            $passed+=2
        }
        foreach($change in @(@{$mount=$false},@{$mount='true'},@{$mount=1},@{$mount=$null},@{$mount=@($true)},
            @{gliding=$true;eyeHeight=.4},@{falling=$true},@{grounded_start=$true},@{riptide=$true},@{solo_start=1},
            @{eyeHeight=.349},@{eyeHeight=1.701},@{eyeHeight='1.62'},@{lifecycle='dead';respawn_epoch=1},
            @{lifecycle='depart';respawn_epoch=1},@{lifecycle='respawn';respawn_epoch=1;respawn_from=$mountedPose.position},
            @{lifecycle='arrive';respawn_epoch=1;respawn_from=$mountedPose.position})){
            $v=$mountedPose.Clone();foreach($key in $change.Keys){$v[$key]=$change[$key]};Write-Pose $v
            Refuses {Read-GameplayMovementPose $poseFile $identity $bounds 0 -1 $now $true $true};$passed++
        }
        $json=$mountedPose|ConvertTo-Json -Depth 6 -Compress
        $badKeys=switch($mount){
            'minecart' {'"Minecart":','"minecart\u0000":','"minecart":true,"minec\u0061rt":'}
            'horse' {'"Horse":','"horse\u0000":','"horse":true,"h\u006frse":'}
            'boat' {'"Boat":','"boat\u0000":','"boat":true,"bo\u0061t":'}
        }
        foreach($key in $badKeys){
            [IO.File]::WriteAllText($poseFile,$json.Replace('"'+$mount+'":',$key))
            Refuses {Read-GameplayMovementPose $poseFile $identity $bounds 0 -1 $now $true $true};$passed++
        }
        $mountedPose.Remove($mount);Write-Pose $mountedPose
        $read=Read-GameplayMovementPose $poseFile $identity $bounds 0 -1 $now $true $true
        Require ((ConvertTo-GameplayMovementPoseCommand $identity.Run $read $true).Equals($expected.Replace($suffix+')',')'))) 'Dismount changed ordinary pose bytes.'
        $passed++
    }
    $v=Copy-WorldPose;$v.eyeHeight=.4000000059604645;$v.gliding=$true;Write-Pose $v
    $read=Read-GameplayMovementPose $poseFile $identity $bounds 0 -1 $now $true
    Require $read.gliding 'World-block flight rejected float32 eye height.'
    $command=ConvertTo-GameplayMovementPoseCommand $identity.Run $read $true
    Require ($command.Contains(',1,1,nil,nil,nil,nil,nil,0.4000000059604645,true)')) 'Perspective aerial arguments shifted.'
    $read|Add-Member -NotePropertyName lifecycle -NotePropertyValue respawn
    $read|Add-Member -NotePropertyName respawn_epoch -NotePropertyValue 2
    $read|Add-Member -NotePropertyName respawn_from -NotePropertyValue ([pscustomobject]@{x=4.;y=5.;z=6.})
    $command=ConvertTo-GameplayMovementPoseCommand $identity.Run $read $true
    Require ($command.Contains(",1,1,'respawn',2,4,5,6,0.4000000059604645,true)")) 'Respawn aerial arguments shifted.'
    foreach($field in @('gliding','eyeHeight')){
        $v=Copy-Pose;$v.gliding=$false;$v.eyeHeight=.4;$json=$v|ConvertTo-Json -Depth 6 -Compress
        $old=if($field -eq 'gliding'){'"gliding":false'}else{'"eyeHeight":0.4'}
        [IO.File]::WriteAllText($poseFile,$json.Replace($old,$old+','+$old));Refuses {Read-GameplayMovementPose $poseFile $identity $bounds 0 -1 $now $false $true}
    };$passed++
    Write-Pose $valid
    Require ($null -eq (Read-GameplayMovementPose $poseFile $identity $bounds 1 0 $now)) 'Duplicate pose was renewed.'
    $memo=@{Skipped=0L}
    $p=Read-GameplayMovementPose $poseFile $identity $bounds 0 -1 $now -LastValidated $memo
    Require ($p.seq -eq 1 -and $memo.Skipped -eq 0) 'First validated pose missing.'
    Require ((Read-GameplayMovementPose $poseFile $identity $bounds 0 -1 $now -LastValidated $memo).seq -eq 1) 'Unsent pose skipped.'
    Require ($null -eq (Read-GameplayMovementPose $poseFile $identity $bounds 1 0 $now -LastValidated $memo) -and $memo.Skipped -eq 1) 'Exact sent pose should be skipped.'
    Refuses {Read-GameplayMovementPose $poseFile $identity $bounds 1 0 ($now-51) -LastValidated $memo}
    $changed=Copy-Pose;$changed.run='d'*32;Write-Pose $changed
    Refuses {Read-GameplayMovementPose $poseFile $identity $bounds 1 0 $now -LastValidated $memo}
    Write-Pose $valid
    $passed+=5
    Require ($null -eq (Read-GameplayMovementPose $poseFile $identity $bounds 0 -1 ($now+251))) 'Stale pose was renewed.';$passed++
    foreach($change in @(@{run='d'*32},@{target_pid=999},@{seq=0},@{utc_ms=$now+51},@{source_ms=86400001},@{schema='1'},@{target_start_filetime=123})){
        $v=Copy-Pose;foreach($key in $change.Keys){$v[$key]=$change[$key]};Write-Pose $v
        Refuses {Read-GameplayMovementPose $poseFile $identity $bounds 0 -1 $now}
    };$passed++
    Write-Pose $valid;Refuses {Read-GameplayMovementPose $poseFile $identity $bounds 2 5 $now}
    $v=Copy-Pose;$v.seq=2;Write-Pose $v;Refuses {Read-GameplayMovementPose $poseFile $identity $bounds 1 0 $now};$passed++
    $v=Copy-Pose;$v.position=@{x=11.;y=2.;z=3.};Write-Pose $v
    Refuses {Read-GameplayMovementPose $poseFile $identity $bounds 0 -1 $now};$passed++
    $json=($valid|ConvertTo-Json -Depth 6 -Compress).Replace('"seq":1','"seq":1,"seq":2')
    [IO.File]::WriteAllText($poseFile,$json);Refuses {Read-GameplayMovementPose $poseFile $identity $bounds 0 -1 $now};$passed++
    [IO.File]::WriteAllText($poseFile,' '*4097);Refuses {Read-GameplayMovementPose $poseFile $identity $bounds 0 -1 $now};$passed++

    # Perspective is an explicit WorldBlocks request. Legacy consumers retain
    # their exact field set, clocks and identity instead of silently opting in.
    Write-Pose $valid;Refuses {Read-GameplayMovementPose $poseFile $identity $bounds 0 -1 $now $true}
    foreach($perspective in @(0,1,2)){
        $v=Copy-WorldPose;$v.perspective_request=$perspective;Write-Pose $v
        $p=Read-GameplayMovementPose $poseFile $identity $bounds 0 -1 $now $true
        Require ($p.perspective_request -eq $perspective) 'WorldBlocks perspective request changed.'
        Refuses {Read-GameplayMovementPose $poseFile $identity $bounds 0 -1 $now}
        Require ($null -eq (Read-GameplayMovementPose $poseFile $identity $bounds 1 0 $now $true)) 'WorldBlocks duplicate renewed its request.'
        Require ($null -eq (Read-GameplayMovementPose $poseFile $identity $bounds 0 -1 ($now+251) $true)) 'WorldBlocks stale request was admitted.'
    };$passed++
    foreach($perspective in @(-1,3,1.5,'1',$true,$null)){
        $v=Copy-WorldPose;$v.perspective_request=$perspective;Write-Pose $v
        Refuses {Read-GameplayMovementPose $poseFile $identity $bounds 0 -1 $now $true}
    };$passed++
    foreach($change in @(@{run='d'*32},@{world_id='other'},@{target_pid=999},@{target_start_filetime='different'},@{patch_run='e'*32},@{patch_sha256='f'*64},@{utc_ms=$now+51},@{source_ms=86400001},@{seq=0})){
        $v=Copy-WorldPose;foreach($key in $change.Keys){$v[$key]=$change[$key]};Write-Pose $v
        Refuses {Read-GameplayMovementPose $poseFile $identity $bounds 0 -1 $now $true}
    };$passed++
    foreach($key in 'kind','run','world_id','target_start_filetime','patch_run','patch_sha256'){
        # A Boolean on the left of a PowerShell comparison can match any
        # nonempty string. Identity checks must use the original JSON type.
        $v=Copy-WorldPose;$v[$key]=$true;Write-Pose $v
        Refuses {Read-GameplayMovementPose $poseFile $identity $bounds 0 -1 $now $true}
        $passed++
    }
    $v=Copy-WorldPose
    $json=($v|ConvertTo-Json -Depth 6 -Compress).Replace('"perspective_request":1','"perspective_request":1,"perspective_request":2')
    [IO.File]::WriteAllText($poseFile,$json);Refuses {Read-GameplayMovementPose $poseFile $identity $bounds 0 -1 $now $true};$passed++

    # PowerShell comparisons can ignore embedded NULs. Require the exact
    # JSON string for every identity field, including the numeric-looking filetime.
    foreach($field in 'kind','run','world_id','target_start_filetime','patch_run','patch_sha256'){
        $v=Copy-WorldPose;$v[$field]=([string]$v[$field]).Insert(1,[string][char]0);Write-Pose $v
        Refuses {Read-GameplayMovementPose $poseFile $identity $bounds 0 -1 $now $true}
        $passed++
    }
    # Packed collision geometry is allowed only on WorldBlocks, with exact
    # captured-origin binding and no partial, malformed or oversized boxes.
    $signed='8000fff07fdf802000107fff'
    Require ([MineCome.Probes.CameraGeometry]::ValidBoxes($signed*512)) 'Valid signed endpoints or exact two-block interval rejected.'
    foreach($bad in '8000fff07fdf802100107fff','8000fff07fdf802000108000','8000fff07fdf8020fff07fff','8000fff07fdf802000107ffF'){
        Require (![MineCome.Probes.CameraGeometry]::ValidBoxes(($signed*511)+$bad)) 'Malformed last collision cell accepted.'
    }
    # Field sets are ordinal and order-independent. An escaped duplicate
    # must fail before conversion into PowerShell properties loses a key.
    $v=Copy-WorldPose;$v.position=[ordered]@{z=3.;x=1.;y=2.};Write-Pose $v
    Require ((Read-GameplayMovementPose $poseFile $identity $bounds 0 -1 $now $true).position.x -eq 1) 'Reordered position rejected.'
    $json=$v|ConvertTo-Json -Depth 6 -Compress
    foreach($invalid in @(
        $json.Replace('"position":{','"position":{"\u0078":1,'),
        $json.Replace('"position":{','"position":{"extra":0,'),
        $json.Replace('"seq":','"Seq":'),
        $json.Replace('"generation":','"Generation":')
    )){
        [IO.File]::WriteAllText($poseFile,$invalid)
        Refuses {Read-GameplayMovementPose $poseFile $identity $bounds 0 -1 $now $true}
    }
    $v.position=@{'x,y'=1.;z=3.};Write-Pose $v
    Refuses {Read-GameplayMovementPose $poseFile $identity $bounds 0 -1 $now $true};$passed+=7
    foreach($complete in @($true,$false)){$v=Copy-WorldPose;$v.camera_collision.complete=$complete;$v.camera_collision.boxes='';Write-Pose $v
        $p=Read-GameplayMovementPose $poseFile $identity $bounds 0 -1 $now $true;Require ($p.camera_collision.complete -eq $complete) 'Empty collision completeness changed.'};$passed++
    foreach($change in @(@{generation=0},@{generation=1.5},@{generation='1'},@{generation=10000001},@{complete='true'},@{complete=$false},@{boxes='g'*24},@{boxes='F'*24},@{boxes='0000'},@{boxes='0'*24},@{boxes='000004000000002104100010'},@{boxes='000004000000001004100010'*513},@{boxes=$null},@{extra=1})){
        $v=Copy-WorldPose;foreach($key in $change.Keys){$v.camera_collision[$key]=$change[$key]};Write-Pose $v
        Refuses {Read-GameplayMovementPose $poseFile $identity $bounds 0 -1 $now $true}
    };$passed++
    foreach($origin in @(@{x=0.1;y=0.;z=-64.},@{x='0';y=0.;z=-64.},@{x=0.;y=0.;z=-63.},@{x=0.;y=0.;z=-64.;extra=1},@{x=1e10;y=0.;z=-64.})){
        $v=Copy-WorldPose;$v.camera_collision.origin=$origin;Write-Pose $v;Refuses {Read-GameplayMovementPose $poseFile $identity $bounds 0 -1 $now $true}
    };$passed++
    # Only Explore can move the camera grid. Test a fractional captured
    # anchor and both native signs at the outermost whole-block coordinates.
    $wide=$identity.PSObject.Copy()
    $wide.CameraOrigin=[pscustomobject]@{x=100.125;y=200.25;z=-14.5}
    $wideBounds=[pscustomobject]@{MinX=-8095.565;MaxX=8295.815;MinY=-7995.44;MaxY=8395.94;MinZ=-71.5;MaxZ=302.5}
    $v=Copy-WorldPose
    $v.position=@{x=8295.625;y=8395.75;z=299.5}
    $v.camera_collision.origin=@{x=8292.125;y=8392.25;z=-14.5}
    $v.camera_collision.boxes='003013a0ffc0004013b0ffd0'
    Write-Pose $v
    Refuses {Read-GameplayMovementPose $poseFile $wide $wideBounds 0 -1 $now $true}
    $wide|Add-Member -NotePropertyName ExploreCamera -NotePropertyValue $true
    Require ((Read-GameplayMovementPose $poseFile $wide $wideBounds 0 -1 $now $true).camera_collision.origin.x -eq 8292.125) 'Valid Explore camera rebase rejected.'
    # Identical packed boxes still need a fresh player/origin check. Memoize
    # only parsed extrema, never a blanket permission to use a camera.
    $geoMemo=@{Skipped=0L}
    $firstGeo=Read-GameplayMovementPose $poseFile $wide $wideBounds 0 -1 $now $true -LastValidated $geoMemo
    $oldGeometry=$geoMemo['Geometry']
    $v.seq=2;$v.source_ms=51;Write-Pose $v
    $moved=Read-GameplayMovementPose $poseFile $wide $wideBounds 1 0 $now $true -LastValidated $geoMemo
    Require ($moved.seq -eq 2 -and $null -ne $oldGeometry -and [object]::ReferenceEquals($oldGeometry,$geoMemo.Geometry) -and
        $moved.camera_collision.boxes -ceq $firstGeo.camera_collision.boxes) 'Unchanged bounds should be reusable on a fresh pose.'
    foreach($field in 'x','y'){
        $before=$v.position[$field];$v.position[$field]=[double]$before-36
        Write-Pose $v;Refuses {Read-GameplayMovementPose $poseFile $wide $wideBounds 1 0 $now $true -LastValidated $geoMemo}
        $v.position[$field]=$before
    }
    $v.camera_collision.boxes='003013a0ffc0004013b0ffdF';Write-Pose $v
    Refuses {Read-GameplayMovementPose $poseFile $wide $wideBounds 1 0 $now $true -LastValidated $geoMemo}
    $v.camera_collision.boxes='003013a0ffc0004013b0ffd1';Write-Pose $v
    $updated=Read-GameplayMovementPose $poseFile $wide $wideBounds 1 0 $now $true -LastValidated $geoMemo
    Require (![object]::ReferenceEquals($oldGeometry,$geoMemo.Geometry) -and
        $updated.camera_collision.boxes -ceq $v.camera_collision.boxes) 'Same-length box changes must be decoded.'
    $v.seq=1;$v.source_ms=0;$v.camera_collision.boxes='003013a0ffc0004013b0ffd0'
    $passed+=5
    foreach($change in @(
        @{origin=@{x=8292.12501;y=8392.25;z=-14.5}},
        @{origin=@{x=8292.125;y=8392.25;z=-13.5}},
        @{origin=@{x=7268.125;y=8392.25;z=-14.5};boxes='403013a0ffc0404013b0ffd0'},
        @{boxes='003013a0ffc0004113b0ffd0'},
        @{boxes='003013b0ffc0004013c1ffd0'},
        @{boxes='003013a0ffc0004013b0ffd0'+'f00004000000f01004100010'},
        @{boxes=''}
    )){
        $bad=@{};foreach($key in $v.camera_collision.Keys){$bad[$key]=$v.camera_collision[$key]}
        foreach($key in $change.Keys){$bad[$key]=$change[$key]}
        $badPose=Copy-WorldPose;$badPose.position=$v.position;$badPose.camera_collision=$bad;Write-Pose $badPose
        Refuses {Read-GameplayMovementPose $poseFile $wide $wideBounds 0 -1 $now $true}
    }
    $v.position=@{x=-8095.375;y=-7995.25;z=-70.5}
    $v.camera_collision.origin=@{x=-8091.875;y=-7991.75;z=-14.5}
    $v.camera_collision.boxes='ffc0fc800030ffd0fc900040';Write-Pose $v
    Require ((Read-GameplayMovementPose $poseFile $wide $wideBounds 0 -1 $now $true).camera_collision.origin.y -eq -7991.75) 'Negative Explore origin or minimum height rejected.'
    $passed+=10
    foreach($duplicate in @('"generation":1,"generation":2','"complete":true,"complete":false','"boxes":"","boxes":""')){
        $v=Copy-WorldPose;$v.camera_collision.boxes='';$json=$v|ConvertTo-Json -Depth 6 -Compress
        $name=$duplicate.Split(':')[0];$pattern=switch($name){'"generation"' {'"generation":1'};'"complete"' {'"complete":true'};'"boxes"' {'"boxes":""'}}
        [IO.File]::WriteAllText($poseFile,$json.Replace($pattern,$duplicate));Refuses {Read-GameplayMovementPose $poseFile $identity $bounds 0 -1 $now $true}
    }
    $v=Copy-WorldPose;$json=($v|ConvertTo-Json -Depth 6 -Compress).Replace('"origin":{','"origin":{"x":0,')
    [IO.File]::WriteAllText($poseFile,$json);Refuses {Read-GameplayMovementPose $poseFile $identity $bounds 0 -1 $now $true};$passed++
    $v=Copy-WorldPose;$v.camera_collision.boxes='000004000000001004100010'*512;Write-Pose $v
    Require ((Get-Item -LiteralPath $poseFile).Length -gt 4096) 'Large camera fixture did not exercise the extended file bound.'
    Require ((Read-GameplayMovementPose $poseFile $identity $bounds 0 -1 $now $true).camera_collision.boxes.Length -eq 12288) 'Maximum512 camera boxes rejected.'
    Refuses {Read-GameplayMovementPose $poseFile $identity $bounds 0 -1 $now}
    [IO.File]::WriteAllText($poseFile,(' '*20481));Refuses {Read-GameplayMovementPose $poseFile $identity $bounds 0 -1 $now $true};$passed++

    # Windows ReplaceFile can report the deletion phase as 1175 instead of a
    # normal sharing violation. Only that replacement error preserves both
    # paths; 1176/1177 must still fail closed even when wrapped by PowerShell.
    foreach($code in @(5,32,33,1175,1176,1177,2,87)){
        $io=[IO.IOException]::new('publication fixture',([int](-2147024896+$code)))
        $wrapped=[Reflection.TargetInvocationException]::new($io)
        Require ((Test-GameplayPublicationRetry $wrapped) -eq ($code -in @(5,32,33,1175))) "Wrong publication retry policy for Win32 $code."
    };$passed++

    # Exercise the actual Windows sharing conflict. Failed attempts retain the
    # original bytes/UTC and bounded retry succeeds after the reader releases.
    $replaceTarget=Join-Path $directory 'sharing-view.json';$replaceTemp=$replaceTarget+'.tmp'
    [IO.File]::WriteAllText($replaceTarget,'old');$original='{"utc_ms":123,"seq":4}'
    [IO.File]::WriteAllText($replaceTemp,$original)
    $held=[IO.FileStream]::new($replaceTarget,[IO.FileMode]::Open,[IO.FileAccess]::Read,[IO.FileShare]::Read)
    try{
        $watch=[Diagnostics.Stopwatch]::StartNew();Refuses {Publish-GameplayMovementView $replaceTemp $replaceTarget -RetryMilliseconds 25}
        Require ($watch.ElapsedMilliseconds -lt 500 -and [IO.File]::ReadAllText($replaceTemp) -ceq $original) 'Sharing retry was unbounded or rewrote original capture.'
    }finally{$held.Dispose()}
    $held=[IO.FileStream]::new($replaceTarget,[IO.FileMode]::Open,[IO.FileAccess]::Read,[IO.FileShare]::Read)
    $release=[PowerShell]::Create();$signal=[Collections.Concurrent.ConcurrentDictionary[string,object]]::new()
    try{
        $null=$release.AddScript('param($held,$signal);$signal["ready"]=$true;Start-Sleep -Milliseconds 40;$held.Dispose()').AddArgument($held).AddArgument($signal)
        $releaseAsync=$release.BeginInvoke();$until=[Diagnostics.Stopwatch]::StartNew()
        while(-not $signal.ContainsKey('ready') -and $until.ElapsedMilliseconds -lt 1000){Start-Sleep -Milliseconds 1}
        Require ($signal.ContainsKey('ready')) 'Sharing release worker did not start.'
        Publish-GameplayMovementView $replaceTemp $replaceTarget
        $null=$release.EndInvoke($releaseAsync)
        Require ([IO.File]::ReadAllText($replaceTarget) -ceq $original -and -not [IO.File]::Exists($replaceTemp)) 'Retried replacement lost original capture or atomic temp.'
    }finally{$held.Dispose();$release.Dispose()};$passed++

    # A live sweep samples a path that the real movement worker replaces.
    # Simulate a conflicting open, then publish repeatedly across a reader.
    $aimProbe=Join-Path $directory 'aim-probe.json'
    Refuses {Read-GameplayAimSnapshot $aimProbe -RetryMilliseconds 5}
    [IO.File]::WriteAllText($aimProbe+'.new','{"seq":0,"utc_ms":1000}')
    [MineCome.Tests.DelayedGameplayLog]::Rename($aimProbe+'.new',$aimProbe,15)
    $arrival=Read-GameplayAimSnapshot $aimProbe -RetryMilliseconds 100
    Require ($arrival.seq -eq 0 -and $arrival.utc_ms -eq 1000) 'Missing generation retry changed the camera sample.'
    $passed+=2
    $held=[IO.File]::Open($aimProbe,'Open','ReadWrite','None')
    try{
        $timer=[Diagnostics.Stopwatch]::StartNew()
        Refuses {Read-GameplayAimSnapshot $aimProbe -RetryMilliseconds 15}
        Require ($timer.ElapsedMilliseconds -lt 500) 'Aim reader did not time out on a permanent lock.'
    }finally{$held.Dispose()}
    $writer=[PowerShell]::Create()
    $signal=[Collections.Concurrent.ConcurrentDictionary[string,object]]::new()
    try{
        $null=$writer.AddScript({
            param($script,$path,$signal)
            $ErrorActionPreference='Stop'
            . $script
            $held=[IO.File]::Open($path,'Open','ReadWrite','None')
            try{$signal['ready']=$true;[Threading.Thread]::Sleep(12)}finally{$held.Dispose()}
            for($i=1;$i -le 250;$i++){
                [IO.File]::WriteAllText($path+'.tmp',('{"seq":'+$i+',"utc_ms":'+(1000+$i)+'}'))
                Publish-GameplayMovementView ($path+'.tmp') $path
                [Threading.Thread]::Sleep(1)
            }
        }).AddArgument((Join-Path $PSScriptRoot 'GameplayMovementHost.ps1')).AddArgument($aimProbe).AddArgument($signal)
        $async=$writer.BeginInvoke()
        $limit=[Diagnostics.Stopwatch]::StartNew()
        while(!$signal.ContainsKey('ready') -and !$async.IsCompleted -and $limit.ElapsedMilliseconds -lt 3000){[Threading.Thread]::Sleep(1)}
        $last=-1;$changes=0
        do{
            $sample=Read-GameplayAimSnapshot $aimProbe -RetryMilliseconds 80
            Require ($sample.seq -ge $last -and $sample.utc_ms -eq 1000+$sample.seq) 'Torn or regressing aim snapshot.'
            if($last -ne $sample.seq){$changes++}
            $last=$sample.seq
        }while(!$async.IsCompleted -and $limit.ElapsedMilliseconds -lt 5000)
        $null=$writer.EndInvoke($async)
        Require (!$writer.HadErrors -and $changes -gt 2 -and (Read-GameplayAimSnapshot $aimProbe).seq -eq 250) 'Concurrent sweep reads missed camera publications.'
        Write-Output "AIM_REPLACEMENT_PASS observed=$changes writes=250"
    }finally{$writer.Dispose()}
    [IO.File]::WriteAllText($aimProbe,'x'*8193)
    Refuses {Read-GameplayAimSnapshot $aimProbe}
    [IO.File]::WriteAllText($aimProbe,'{"seq":')
    Refuses {Read-GameplayAimSnapshot $aimProbe}
    $passed+=4

    # The real worker runs in a separate runspace against a simulated console/log.
    # Only this private fixture overrides the exact-process gate and transport.
    $helper=(Join-Path $PSScriptRoot 'GameplayMovementHost.ps1').Replace("'","''")
    $mock=@'
. '__HELPER__'
function New-GameplayCameraTiming([int]$MeasureTarget=0){
    # The scripted trace is opt-in. Never query the desktop in this fixture.
    [MineCome.Probes.GameplayCameraTiming]::new()
}
$script:originalWait=${function:Wait-GameplayMovementTick}
function Wait-GameplayMovementTick($Cancellation,[int]$Milliseconds){
    if(![object]::ReferenceEquals($Cancellation,$Token.WaitHandle)){throw 'Wait is not owned by the worker cancellation token.'}
    if($WorldBlocks -and $Context.FixtureFault -in @('pipeline','sample_cadence','buffered_view') -and $stage -eq 'running'){
        $Shared['FixtureSleeps'].Enqueue([pscustomobject]@{Milliseconds=$Milliseconds;PendingView=($null -ne $pendingViewRequest)})
    }
    & $script:originalWait $Cancellation $Milliseconds
}
function Assert-MineComeProbeContext($Context){
    if($WorldBlocks -and $Context.RestRace -and $viewSequence -ge 4 -and !$Shared.ContainsKey('StartPose') -and
       $request.Command.Contains('GameplayMovementSample(') -and $request.Command.Contains('GameplayMovementPose(')){
        # The producer commits a real start as the host finishes encoding a
        # stationary heartbeat. No other dispatch can manufacture this step.
        if($Exchange.NextPoseReady()){throw 'The current generation counted as new.'}
        $next=$script:restBytes|ConvertFrom-Json
        $Shared['RestPose']=[long]$next.seq
        $Shared['RestView']=$viewSequence
        $script:fixtureSequence++
        $next.seq=$script:fixtureSequence;$next.source_ms+=50;$next.position.x=1.1
        $next.utc_ms=[DateTimeOffset]::UtcNow.ToUnixTimeMilliseconds()
        $next|Add-Member -NotePropertyName grounded_start -NotePropertyValue $true
        [MineCome.Tests.DelayedGameplayLog]::Pose($Identity.Run,($next|ConvertTo-Json -Depth 5 -Compress),$next.seq)
        if(!$Exchange.NextPoseReady()){throw 'Adjacent commit not visible.'}
        $writer=[Threading.EventWaitHandle]::OpenExisting('Local\MineComeFirstStride_'+$Identity.Run)
        try{[void]$writer.Set()}finally{$writer.Dispose()}
        $Shared['StartPose']=[long]$next.seq
    }
    if($WorldBlocks -and $Context.LateStart -and $Shared.ContainsKey('LateReserved') -and !$Shared.ContainsKey('LatePost') -and
       $request.Command.Contains('GameplayMovementSample(') -and !$request.Command.Contains('GameplayMovementPose(')){
        # The real stride arrives after the normal pose poll and during
        # the final identity gate. No HTTP bytes have left the worker.
        $writer=[Threading.EventWaitHandle]::OpenExisting('Local\MineComeFirstStride_'+$Identity.Run)
        try{[void]$writer.Set()}finally{$writer.Dispose()}
        $Shared['LatePost']=$viewSequence
    }
    if($WorldBlocks -and $Context.FixtureFault -eq 'direct_pose_expiry' -and $Shared.ContainsKey('ExpectedTimeout') -and
       $request.Command.Contains('GameplayMovementSample(') -and $request.Command.Contains('GameplayMovementPose(')){
        # Age the pose after the receipt check while the request remains
        # fresh. No wall-clock sleep is needed to cross the lease boundary.
        $pose.utc_ms=$wire.RequestedUtc-251
        $Shared['FixtureExpiredPose']=$pose.seq
    }
    if($WorldBlocks -and $Context.FixtureFault -eq 'direct_cancel' -and $request.Command -match "GameplayMovementSample\('[a-f0-9]+',3,true\)"){
        $Shared['FixtureCancel'].Cancel()
    }
    if($WorldBlocks -and $Context.GuardStride -and $pendingViewRequest -and
       $pendingViewRequest.Sequence -eq 2 -and $request.Command.Contains('GameplayMovementPose(')){
        # The camera can arrive during validation of the independent
        # stride, after the worker's previous XML read but before Arm().
        [IO.File]::WriteAllText($directFile,$script:strideReply)
        $Shared['GuardWritten']=$true
    }
    if($WorldBlocks -and $Context.CancelStride -and $pendingViewRequest -and $request.Command.Contains('GameplayMovementPose(')){
        $Shared['CancelledStride']=$request.Command
        $Shared['FixtureCancel'].Cancel()
    }
    if($WorldBlocks -and $Context.FixtureFault -eq 'projectile_wait' -and $request.Command.Contains('GameplayProjectileTrace')){
        $Shared['FixtureProjectileGuard']=[pscustomobject]@{Sequence=$pendingViewRequest.Sequence;DeadlineAt=$pendingViewRequest.DeadlineAt;RequestedUtcMs=$pendingViewRequest.RequestedUtcMs}
    }
    if($WorldBlocks -and $Context.FixtureFault -eq 'dispatch_delay' -and $request.Command -match "GameplayMovementSample\('[a-f0-9]+',(\d+)(,true)?\)"){
        $script:fixtureGateStarted=[DateTimeOffset]::UtcNow.ToUnixTimeMilliseconds()
        Start-Sleep -Milliseconds 80
        $script:fixtureGateFinished=[DateTimeOffset]::UtcNow.ToUnixTimeMilliseconds()
    }
    if($WorldBlocks -and $Context.FixtureFault -eq 'prefetch_slow' -and $request.Command -match "GameplayMovementSample\('[a-f0-9]+',(\d+)(,true)?\)" -and [long]$Matches[1] -ge 2){Start-Sleep -Milliseconds 220}
}
$script:originalPublish=${function:Publish-GameplayMovementView}
$script:originalPoseRead=${function:Read-GameplayMovementPose}
$script:originalViewRead=${function:Read-GameplayViewReply}
$script:strideRequest=$null
function Read-GameplayViewReply {
    if($Context.FixtureFault -like 'direct_cold*' -and $pendingViewRequest -and
       $pendingViewRequest.Sequence -eq 1 -and !$Shared.ContainsKey('SlowFirstParse')){
        # The game has already written the answer. Stall the host reader
        # without changing the request clock or its original deadline.
        $reply=& $script:originalViewRead @args
        $Shared['SlowFirstParse']=$true
        [Threading.Thread]::Sleep(335)
        return $reply
    }
    if($Context.FixtureFault -eq 'direct_stride' -and $pendingViewRequest -and
       $pendingViewRequest.Sequence -eq 2 -and !$script:strideRequest){
        # The pose was committed at the end of the HTTP exchange. Signal
        # after the original camera wait starts, with only sample 1 visible.
        $script:strideRequest=$pendingViewRequest
        $script:strideDeadline=$pendingViewRequest.DeadlineAt
        $script:strideSequence=$script:fixtureSequence
        $writer=[Threading.EventWaitHandle]::OpenExisting('Local\MineComeFirstStride_'+$Identity.Run)
        try{[void]$writer.Set()}finally{$writer.Dispose()}
    }
    & $script:originalViewRead @args
}
$script:queuedView=''
function Read-GameplayMovementPose {
    if($WorldBlocks -and $Context.FixtureFault -like 'direct_cold*' -and !$viewSequence){return}
    if($WorldBlocks -and $Context.FixtureFault -eq 'direct' -and $viewTiming.DirectReplies){
        if($pendingViewRequest){throw 'Direct dispatch bypassed the pose batch.'}
        $paired=Read-GameplayAimSnapshot $ViewFile
        $aim=Read-GameplayAimSnapshot $aimFile
        if($paired.seq -ne $viewSequence -or $aim.seq -ne $paired.seq -or
            $paired.utc_ms -ne $aim.utc_ms -or $paired.utc_ms -ne $Shared['FixtureSamples'][[string]$viewSequence].RequestedUtc){
            throw 'Early camera acknowledgement was not paired before the next pose pass.'
        }
        $Shared['FixtureEarlyPair']=$true
    }
    if($Exchange -and $Exchange.Counters().published -ge $Context.MinimumViews -and $poses -ge $Context.MinimumPoses -and
       ($Context.FixtureFault -ne 'direct_memory' -or $Shared.ContainsKey('ObservedUnpaired'))){
        $Shared['FixtureCancel'].Cancel()
    }
    if($WorldBlocks -and $Context.LateStart -and $Shared.ContainsKey('StartPose') -and !$Shared.ContainsKey('LatePost')){
        # Keep the new pose pending in the producer until dispatch, then
        # let the worker read it through the regular validator.
        $Shared['LateReserved']=$viewSequence+1
        return
    }
    $pose=& $script:originalPoseRead @args
    if($WorldBlocks -and $Context.ReadyStride -and $pendingViewRequest -and $pendingViewRequest.Sequence -eq 2){
        # Complete the old timer synchronously during pose validation,
        # after the outer XML poll and with the next 20 ms sample due.
        if(!$pose -or $pose.seq -ne $script:strideSequence){throw 'Expected the signalled stride.'}
        [Threading.Thread]::Sleep(21)
        $Shared['ReadyPose']=$pose.seq
        [IO.File]::WriteAllText($directFile,$script:strideReply)
        if($Context.StrideLog){
            $rejection=@{schema=1;run=$Identity.Run;event='rejected';result='fixture_stride'}
            [IO.File]::AppendAllText($Context.GameLog,('[MineComeGameplayMovement] '+($rejection|ConvertTo-Json -Compress)+[Environment]::NewLine))
            $Shared['StrideEarly']=$Exchange.Counters().published
        }
    }
    if($Exchange -and $Context.FixtureFault -eq 'direct_start' -and $Context.SoloStart -and
           $pose -and $pose.PSObject.Properties['grounded_start']){
            # Model the marked frame arriving immediately after a
            # completed camera request, independent of machine load.
            $wire.LastViewAt=$stopwatch.Elapsed.TotalMilliseconds
            $stepCadence.Dispatched($wire.LastViewAt)
        }
    if($WorldBlocks -and $Context.FixtureFault -eq 'direct_memory' -and $pose -and $views -ge 2 -and !$Shared.ContainsKey('ObservedUnpaired')){
        # If the worker was descheduled before dispatch, the real cadence
        # may pair this pose. Wait for an actual unpaired call on a fresh
        # pose rather than ending the test on a hard-coded view number.
        $wire.LastViewAt=$stopwatch.Elapsed.TotalMilliseconds
        $stepCadence.Dispatched($wire.LastViewAt)
        $Shared['ForcedUnpaired']=$true
    }
    # A cold first pose read can outlast the 50 ms clock skew allowance.
    # The next feed can legitimately be newer than the loop start.
    if($WorldBlocks -and $Context.FixtureFault -eq 'direct' -and $CombatState.Begin -and !$Shared.ContainsKey('FixtureColdRead')){
        Start-Sleep -Milliseconds 80
        $published=[DateTimeOffset]::UtcNow.ToUnixTimeMilliseconds()
        $guest=[ordered]@{schema=1;kind='minecome_gameplay_combat_guest_v1';run=$Identity.Run;world_id=$Identity.WorldId;
            target_pid=$Identity.Pid;target_start_filetime=$Identity.Start;patch_run=$Identity.PatchRun;patch_sha256=$Identity.PatchHash;
            seq=1;utc_ms=$published;hurt_ack=0;hit=$null}
        [IO.File]::WriteAllText($CombatState.SnapshotFile,($guest|ConvertTo-Json -Compress))
        $Shared['FixtureColdRead']=$published
    }
    if($script:queuedView){
        # Simulate an ACK arriving just after the outer early poll, while
        # the worker reads the next pose and builds its command batch.
        [IO.File]::AppendAllText($Context.GameLog,$script:queuedView)
        $script:queuedView=''
    }
    return $pose
}
$script:originalCombatPublish=${function:Publish-GameplayCombatFile}
function Publish-GameplayCombatFile([string]$Temporary,[string]$Destination){
    & $script:originalCombatPublish $Temporary $Destination
    if($WorldBlocks -and $Context.FixtureFault -eq 'projectile_wait' -and $Destination -ceq $CombatState.Projectiles.HostFile){
        $Shared['FixtureProjectilePublished']=[pscustomobject]@{Sequence=$pendingViewRequest.Sequence;DeadlineAt=$pendingViewRequest.DeadlineAt;RequestedUtcMs=$pendingViewRequest.RequestedUtcMs;UtcMs=[DateTimeOffset]::UtcNow.ToUnixTimeMilliseconds()}
    }
}
function Publish-GameplayMovementView([string]$Temporary,[string]$Destination,[int]$RetryMilliseconds=100){
    $capture=$null;$started=0L
    if($WorldBlocks -and $Context.FixtureFault -eq 'buffered_view' -and $Destination -ceq $aimFile){
        if(-not $Shared.ContainsKey('FixtureSleepsAtFlush') -or $Shared['FixtureSleeps'].Count -ne $Shared['FixtureSleepsAtFlush']){$Shared['FixtureDelayedAfterFlush']=$true}
    }
    if($WorldBlocks -and $Context.FixtureFault -eq 'pipeline' -and $Destination -in @($ViewFile,$aimFile)){
        $capture=[IO.File]::ReadAllText($Temporary)|ConvertFrom-Json;$started=[DateTimeOffset]::UtcNow.ToUnixTimeMilliseconds()
        if($Destination -ceq $ViewFile){
            if($capture.seq -ge 6){$Shared['FixtureCancellationWasPending']=$Shared['FixtureSamples'].ContainsKey([string]($capture.seq+1));$Shared['FixtureCancel'].Cancel()}
            Start-Sleep -Milliseconds 70
        }
    }
    & $script:originalPublish $Temporary $Destination $RetryMilliseconds
    if($WorldBlocks -and $Context.FixtureFault -eq 'direct' -and $Destination -ceq $ViewFile -and $views -eq 2){
        $receipt=@{run=$Identity.Run;started_utc_ms=$Shared['FixtureSamples']['1'].RequestedUtc;ended_utc_ms=$Shared['FixtureSamples']['3'].RequestedUtc}
        [IO.File]::WriteAllText((Join-Path (Split-Path -Parent $PoseFile) 'courtyard-walk.json'),($receipt|ConvertTo-Json -Compress))
    }
    # Stop successful camera fixtures at the requested matched pair. Polling
    # the previous snapshot from the controller can race the next early aim.
    # The pipeline case independently cancels DURING its final delayed write.
    if($WorldBlocks -and $Destination -ceq $ViewFile -and $views+1 -ge $Context.MinimumViews -and $poses -ge $Context.MinimumPoses -and
       ($Context.FixtureFault -notin @('direct','direct_fallback') -or $views -ge $Context.MinimumViews)){
        $Shared['FixtureCancel'].Cancel()
    }
    if($capture){$queueKey=if($Destination -ceq $ViewFile){'FixturePublications'}else{'FixtureAimPublications'};$Shared[$queueKey].Enqueue([pscustomobject]@{Sequence=[long]$capture.seq;UtcMs=[long]$capture.utc_ms;StartedUtc=$started;CompletedUtc=[DateTimeOffset]::UtcNow.ToUnixTimeMilliseconds()})}
}
$script:fixtureSequence=0L
$script:fixtureUnterminated=$false
$script:fixtureBufferedSequence=0L
$script:fixtureGateStarted=0L;$script:fixtureGateFinished=0L
function Invoke-MineComeToolsRequest([string]$PathAndQuery,[int]$TimeoutMilliseconds,[scriptblock]$AfterDispatch,$GameplayConnection=$null){
    $body=[Uri]::UnescapeDataString($PathAndQuery.Substring($PathAndQuery.IndexOf('command=')+8))
    if($WorldBlocks){$Shared['FixtureCommands'].Enqueue($body)}
    # Exercise the worker's actual guards after the last direct or fallback
    # frame, out of the timed camera path. Do not issue these test calls.
    if($WorldBlocks -and $Context.FixtureFault -in @('direct','direct_fallback') -and $body.Contains('GameplayMovementEnd(')){
        $rows=foreach($id in '1','2','3'){
            "{'$($id*32)',6,123.81444018764438,2054.173477812398,58.31800241348713,125.53944777916487,2056.561230076138,58.00570106519426}"
        }
        $call="MineCome.GameplayProjectileVolley('$run',34,$($rows -join ','))"
        $bundle=@(
            (RejectWrapper "MineCome.GameplayCombatSample('$run',73)")
            (RejectWrapper $call)
            (RejectWrapper "MineCome.GameplayMovementPose('$run',172,8407.371,120.178703308,2040.65148752,56.293415188,0,1,nil,nil,nil,nil,nil,1.62,false)")
            (RejectWrapper "MineCome.GameplayMovementSample('$run',391,true)")
        )
        $Shared['VolleyGuards']=[pscustomobject]@{Calls=$bundle;Original=$call;Compound=(RejectWrapper "$call;$call")}
    }
    if($WorldBlocks -and $Context.ReadyStride -and $Shared.ContainsKey('ReadyPose') -and
       $body.Contains("GameplayMovementPose('$($Identity.Run)',$script:strideSequence,")){
        $Shared['StrideCommand']=$body
        $Shared['StrideEarly']=$Exchange.Counters().published
    }
    if($GameplayConnection -and !$body.Contains('GameplayMovementSample(') -and
       ($body.Contains('GameplayProjectileTrace(') -or $body.Contains('GameplayProjectileImpact('))){
        if($TimeoutMilliseconds -ne 150 -or $AfterDispatch -or ![object]::ReferenceEquals($GameplayConnection,$cameraConnection)){
            throw 'Unpaired projectile request contract differs.'
        }
        $Shared['UnpairedProjectile']=$true
    }elseif($GameplayConnection -and !$body.Contains('GameplayMovementSample(')){
        if($TimeoutMilliseconds -ne 150 -or ($AfterDispatch -and (!$Exchange -or !$pendingViewRequest -or $pendingViewRequest.Receipt)) -or !$body.Contains('GameplayMovementPose(') -or
           ![object]::ReferenceEquals($GameplayConnection,$cameraConnection)){throw 'Unpaired pose request contract differs.'}
        $Shared['UnpairedCommand']=$body
        if($Shared.ContainsKey('ForcedUnpaired')){$Shared['ObservedUnpaired']=$true}
        if($Context.FixtureFault -eq 'direct_stride' -and $script:strideRequest -and !$Shared.ContainsKey('StrideCommand')){
            if(![object]::ReferenceEquals($pendingViewRequest,$script:strideRequest) -or $pendingViewRequest.Receipt -or
               $pendingViewRequest.DeadlineAt -ne $script:strideDeadline -or
               $pendingViewRequest.RequestedUtcMs -ne $Shared['FixtureSamples']['2'].RequestedUtc -or
               !$body.Contains("GameplayMovementPose('$($Identity.Run)',$script:strideSequence,")){
                throw 'Stride changed the outstanding camera or bypassed the committed pose.'
            }
            $Shared['StrideCommand']=$body
            # This timer only answers once the signalled stride has been sent.
            if($Context.StrideLog){
                $rejection=@{schema=1;run=$Identity.Run;event='rejected';result='fixture_stride'}
                [IO.File]::AppendAllText($Context.GameLog,('[MineComeGameplayMovement] '+($rejection|ConvertTo-Json -Compress)+[Environment]::NewLine))
            }
            if($Context.GuardStride){
                if(!$Shared.ContainsKey('GuardWritten')){throw 'Skipped the process-check camera race.'}
                # A lost file notification cannot be a correctness dependency.
                $staged.Signal.Arm()
            }else{[IO.File]::WriteAllText($directFile,$script:strideReply)}
            if($Exchange){
                # Only sample 2's earlier HTTP exchange has succeeded. The
                # stride's own response stays pending until after this check.
                $delayed=[Threading.Tasks.TaskCompletionSource[bool]]::new()
                if($AfterDispatch){$null=& $AfterDispatch $delayed.Task}
                $Shared['StrideEarly']=$Exchange.Counters().published
                $delayed.SetResult($true)
                $AfterDispatch=$null
            }
        }
        if($Context.FailUnpaired -and $Shared.ContainsKey('ForcedUnpaired')){throw [TimeoutException]::new('simulated unpaired pose timeout')}
    }
    if($TimeoutMilliseconds -ne 150){
        if($TimeoutMilliseconds -ne 225 -or !$body.Contains('GameplayMovementSample(') -or
           $body.Contains('GameplayMovementPose(') -or $body.Contains('GameplayCameraGeometry(') -or
           $body.Contains('GameplayTerrain') -or $body.Contains('GameplayBlocks') -or $body.Contains('GameplayCombat')){
            throw 'Extended timeout applied outside standalone camera requests.'
        }
        $Shared['FixtureCameraBudget']=$true
    }
    if($WorldBlocks -and $Context.FixtureFault -in @('pipeline','assembly') -and $pendingViewRequest -and $body.Contains('GameplayMovementPose(')){
        # The 60ms ACK should have arrived during the previous 70ms movement
        # write. Inspect the actual guest file at dispatch, before this pose's
        # simulated HTTP response could unblock a late camera reader.
        $currentAim=[IO.File]::ReadAllText($aimFile)|ConvertFrom-Json
        if($currentAim.seq -eq $pendingViewRequest.Sequence -and $currentAim.utc_ms -eq $pendingViewRequest.RequestedUtcMs){
            $Shared['FixtureEarlyAimCount']++
        }
    }
    if($WorldBlocks -and $Context.FixtureFault -in @('projectile_wait','direct')){
        $combat=$null
        if($body.Contains('GameplayCombatBegin')){$combat=@{schema=1;run=$Identity.Run;event='begin';result='ready';active=$true;lock_policy_active=$true}}
        elseif($body.Contains('GameplayCombatEnd')){$combat=@{schema=1;run=$Identity.Run;event='terminal';result='explicit_stop';active=$false;timers_cancelled=$true;lock_policy_restored=$true}}
        elseif($body -match "GameplayCombatSample\('[a-f0-9]+',(\d+)\)"){$combat=@{schema=1;run=$Identity.Run;event='sample';seq=[long]$Matches[1];result='sampled';active=$true;hit_ack=0;actors=@()}}
        if($combat){[IO.File]::AppendAllText($Context.GameLog,('[MineComeGameplayCombat] '+($combat|ConvertTo-Json -Depth 5 -Compress)+"`n"))}
        if($body.Contains('GameplayProjectileTrace')){
            $p=$CombatState.Projectiles.Pending;$pr=$p.request
            $combat=@{schema=1;run=$Identity.Run;event='projectile_trace';seq=$p.seq;active=$true;projectile=$pr.projectile;segment=$pr.segment;result='clear';reason='';actor_token=0;contact=$pr.to;normal=@{x=0.;y=0.;z=0.};actor=$null;before=$null;after=$null}
            if($Identity.PSObject.Properties['CameraDirectory']){
                $encoded=[Security.SecurityElement]::Escape(($combat|ConvertTo-Json -Depth 5 -Compress))
                [IO.File]::WriteAllText((Join-Path $Identity.CameraDirectory 'projectile-reply.xml'),'<Data sample="'+$encoded+'" />')
            }else{
                [IO.File]::AppendAllText($Context.GameLog,('[MineComeGameplayCombat] '+($combat|ConvertTo-Json -Depth 5 -Compress)+"`n"))
            }
        }
    }
    # A native timer can emit its camera ACK after the request's flush. KCD's
    # latest log line then becomes readable only on a subsequent console flush.
    if($script:fixtureUnterminated){
        [IO.File]::AppendAllText($Context.GameLog,"`n");$script:fixtureUnterminated=$false
        if($WorldBlocks){$Shared['FixtureFlushes'][[string]$script:fixtureBufferedSequence]=[DateTimeOffset]::UtcNow.ToUnixTimeMilliseconds()}
        # A delimiter issued for a buffered view must be followed by a read,
        # not a fixed extra sleep while the complete receipt waits in the log.
        $Shared['FixtureSleepsAtFlush']=$Shared['FixtureSleeps'].Count
    }
    if($WorldBlocks -and $Context.FixtureFault -like 'travel*' -and
       $body -cmatch "GameplayMovementPose\('[a-f0-9]+',(\d+),\d+,(1|7),2,3,0,1,'(depart|arrive)',1,(nil,nil,nil|1,2,3),1\.62,false\)"){
        # Simulate one native readback per phase from the transmitted command,
        # independent of the host's current state or the generated pose file.
        $n=[long]$Matches[1];$x=[int]$Matches[2];$phase=$Matches[3]
        if(($phase -ceq 'depart') -ne ($Matches[4] -ceq 'nil,nil,nil')){throw 'Travel origin arguments shifted.'}
        if($Shared.TryAdd("Native-$phase",$n)){
            $target=@{x=$x;y=2;z=3}
            $life=@{schema=1;run=$Identity.Run;event='lifecycle';result='applied';active=$true;seq=$n;pose_seq=$n;applied_seq=$n
                lifecycle=$phase;respawn_epoch=1;from=@{x=1;y=2;z=3};target=$target;player=$target}
            [IO.File]::AppendAllText($Context.GameLog,('[MineComeGameplayMovement] '+($life|ConvertTo-Json -Depth 4 -Compress)+[Environment]::NewLine))
        }
    }
    $r=[ordered]@{schema=1;run=$Identity.Run;event='';result='';seq=0;active=$true;camera_basis_valid=$true;forward=@{x=0.;y=1.;z=0.};up=@{x=0.;y=0.;z=1.}}
    if($WorldBlocks -and $Context.FixtureFault -in @('hud_changed','hud_lost')){
        # Both leases ended before cleanup. There is no second terminal
        # line for the worker to recover when it calls End.
        if($body.Contains('GameplayMovementEnd')){return}
        if($body.Contains('GameplayHudBegin')){
            $clips=@('Stats','QAMWeapon','QAMFood','Cursor')|ForEach-Object {
                @{clip=$_;original_visible=$true;current_visible=$false;hidden=$true}
            }
            $lease=@{schema=1;run=$Identity.Run;backend='ui_movieclip';element='hud';instance=0;clip='Stats';
                event='begin';active=$true;hidden=$true;current_visible=$false;original_visible=$true;clips=$clips}
            $lines='[MineComeGameplayHud] '+($lease|ConvertTo-Json -Compress -Depth 4)+[Environment]::NewLine
            $lease.event='terminal';$lease.active=$false
            $lease.result=if($Context.FixtureFault -eq 'hud_lost'){'movement_stopped'}else{'visibility_changed'}
            $r.event='terminal';$r.active=$false;$r.result='fixture_stopped'
            $hudLine='[MineComeGameplayHud] '+($lease|ConvertTo-Json -Compress -Depth 4)+[Environment]::NewLine
            $moveLine='[MineComeGameplayMovement] '+($r|ConvertTo-Json -Compress -Depth 4)+[Environment]::NewLine
            $lines+=if($Context.FixtureFault -eq 'hud_lost'){$moveLine+$hudLine}else{$hudLine+$moveLine}
            [IO.File]::AppendAllText($Context.GameLog,$lines)
            return
        }
    }
    if($body.Contains('GameplayMovementBegin')){
        $r.event='begin';$r.result='ready'
        if($WorldBlocks){
            $r.body_hidden=$true;$r.body_restore_dispatched=$false
            switch($Context.FixtureFault){
                'begin_visible' {$r.body_hidden=$false}
                'begin_missing' {$r.Remove('body_hidden')}
                'begin_type' {$r.body_hidden='true'}
                'begin_released' {$r.body_restore_dispatched=$true}
            }
        }
    }
    elseif($body.Contains('GameplayMovementEnd')){
        $r.event='terminal';$r.result='explicit_stop';$r.active=$false
        if($WorldBlocks){
            $r.camera_override_changed=$Context.FixturePerspective -ne 0;$r.camera_restored=$Context.FixturePerspective -ne 0
            $r.body_visible_baseline_owned=$true;$r.body_restore_dispatched=$true;$r.body_hidden=$false
            switch($Context.FixtureFault){
                'cleanup_result' {$r.result='camera_restore_failed:explicit_stop'}
                'cleanup_active' {$r.active=$true}
                'cleanup_camera' {$r.camera_restored=$false}
                'cleanup_body' {$r.body_restore_dispatched=$false}
                'cleanup_hidden' {$r.body_hidden=$true}
                'cleanup_missing' {$r.Remove('body_restore_dispatched')}
                'cleanup_type' {$r.camera_restored='true'}
                'perspective_cleanup' {$r.camera_restored=$false}
            }
        }
    }
    elseif($body -match "GameplayMovementSample\('[a-f0-9]+',(\d+)(,true(,\d+)?)?\)"){
        $r.event='view';$r.result='sampled';$r.seq=[long]$Matches[1]
        if($WorldBlocks){
            $Shared['FixtureSamples'][[string]$r.seq]=[pscustomobject]@{GateStarted=$script:fixtureGateStarted;GateFinished=$script:fixtureGateFinished;RequestedUtc=$wire.RequestedUtc;ExecutedUtc=[DateTimeOffset]::UtcNow.ToUnixTimeMilliseconds()}
            # Simulate a late receipt after one good sample. The worker must
            # retain sample1's UTC, even when the transport returns sample2.
            if($Context.FixtureFault -eq 'receipt_delay' -and $r.seq -ge 2){
                if($AfterDispatch){$null=& $AfterDispatch;$AfterDispatch=$null}
                Start-Sleep -Milliseconds 270
            }
            $r.eye=@{x=1.;y=2.;z=4.62};$r.aim_direction=@{x=1.;y=0.;z=0.}
            $r.camera=@{x=1.;y=-1.;z=4.62};$r.camera_forward=@{x=0.;y=-1.;z=0.};$r.camera_up=@{x=0.;y=0.;z=1.}
            $r.perspective=$Context.FixturePerspective;$r.fov=1.2
            if($Context.FixtureFault -like 'direct_cold*' -and $r.seq -eq 1){
                $r.pose_seq=0;$r.applied_seq=0;$r.writes=0
                if($Context.FixtureFault -eq 'direct_cold_motion'){$r.pose_seq=1}
            }
            if($Context.FixtureFault -in @('direct_timeout','direct_mismatch','direct_repeat','direct_pose_expiry')){
                $r.pose_seq=if($body -match "GameplayMovementPose\('[a-f0-9]+',(\d+),"){[long]$Matches[1]}else{$sequence}
                $r.applied_seq=0
                if($Context.FixtureFault -eq 'direct_mismatch' -and $r.seq -eq 2){$r.pose_seq++}
                if($r.seq -eq 3 -and ((Read-GameplayAimSnapshot $aimFile).seq -ne 1 -or (Read-GameplayAimSnapshot $ViewFile).seq -ne 1)){
                    throw 'A cancelled camera pair became visible.'
                }
            }
            $r.aim=@{range=4.5;known=$true;distance=2.5;terrain_hit=$true}
            if($Context.FixtureWall){$r.aim.terrain_hit=$false;$r.aim.wall_normal=@{x=-1.;y=0.;z=0.}}
            switch($Context.FixtureFault){
                'perspective' {$r.perspective=3}
                'mode_type' {$r.perspective='1'}
                'active_type' {$r.active='false'}
                'basis_type' {$r.camera_basis_valid=1}
                'sequence_type' {$r.seq=[string]$r.seq}
                'perspective_cleanup' {$r.perspective=3}
                'fov' {$r.fov=0.0}
                'sequence' {$r.seq++}
            }
        }
    }
    if($r.event){
        $script:fixtureUnterminated=$WorldBlocks -and $Context.FixtureFault -eq 'buffered_view' -and $r.event -eq 'view'
        if($script:fixtureUnterminated){$script:fixtureBufferedSequence=$r.seq}
        $ending=if($script:fixtureUnterminated){''}else{"`n"}
        $line='[MineComeGameplayMovement] '+($r|ConvertTo-Json -Depth 5 -Compress)+$ending
        if($WorldBlocks -and $Context.FixtureFault -in @('direct','direct_cold','direct_cold_motion','direct_cold_late','direct_memory','direct_start','direct_stride','direct_cancel','direct_fallback','direct_failed_http','direct_timeout','direct_mismatch','direct_repeat','direct_pose_expiry') -and $r.event -eq 'view' -and
           ($Context.FixtureFault -ne 'direct_fallback' -or $r.seq -eq 1)){
            $encoded=[Security.SecurityElement]::Escape(($r|ConvertTo-Json -Depth 5 -Compress))
            if($Context.FixtureFault -eq 'direct' -and $r.seq -eq 1){Start-Sleep -Milliseconds 30}
            $directReply=Join-Path $Identity.CameraDirectory 'camera-reply.xml'
            if($Context.FixtureFault -eq 'direct_stride' -and $r.seq -eq 2){
                $script:strideReply='<Data sample="'+$encoded+'" />'
            }elseif($Context.FixtureFault -eq 'direct' -and $r.seq -eq 4){
                # First-stride camera reply written by a later native timer.
                # The previous XML must not be accepted for this sequence.
                $Shared['FixtureTimerSample']=$true
                [MineCome.Tests.DelayedGameplayLog]::Replace($directReply,'<Data sample="'+$encoded+'" />',9)
            }else{[IO.File]::WriteAllText($directReply,'<Data sample="'+$encoded+'" />')}
            if($Context.FixtureFault -eq 'direct_cold_late' -and $r.seq -eq 1){
                [IO.File]::SetLastWriteTimeUtc($directReply,[DateTimeOffset]::FromUnixTimeMilliseconds($wire.RequestedUtc+290).UtcDateTime)
            }
        }elseif($WorldBlocks -and $Context.FixtureFault -eq 'assembly' -and $r.event -eq 'view'){
            Start-Sleep -Milliseconds 25
            if($r.seq -eq 1){[IO.File]::AppendAllText($Context.GameLog,$line)}
            else{$script:queuedView=$line}
        }elseif($WorldBlocks -and $Context.FixtureFault -eq 'projectile_wait' -and $r.event -eq 'view' -and $r.seq -eq 1){
            # The request appears only AFTER the outer combat command pass.
            # Withhold this camera ACK so the original worker would stall it.
            $requestUtc=[DateTimeOffset]::UtcNow.ToUnixTimeMilliseconds()
            $guest=@{schema=1;kind='minecome_gameplay_projectiles_guest_v1';run=$Identity.Run;world_id=$Identity.WorldId;target_pid=$Identity.Pid;target_start_filetime=$Identity.Start;patch_run=$Identity.PatchRun;patch_sha256=$Identity.PatchHash;seq=1;utc_ms=$requestUtc;request=@{operation='trace';projectile='d'*32;segment=1;from=@{x=1.;y=2.;z=4.62};to=@{x=1.;y=5.;z=4.62};actor_token=0;damage_mc=0.;damage_fraction=0.}}
            [IO.File]::WriteAllText($CombatState.Projectiles.SnapshotFile,($guest|ConvertTo-Json -Depth 8 -Compress))
            $Shared['FixtureProjectileCreated']=$requestUtc
            [MineCome.Tests.DelayedGameplayLog]::Append($Context.GameLog,$line,180)
        }elseif($WorldBlocks -and $Context.FixtureFault -in @('pipeline','prefetch_slow') -and $r.event -eq 'view'){[MineCome.Tests.DelayedGameplayLog]::Append($Context.GameLog,$line,60)}
        elseif($WorldBlocks -and $Context.FixtureFault -eq 'prefetch_http' -and $r.event -eq 'view' -and $r.seq -eq 1){[MineCome.Tests.DelayedGameplayLog]::Append($Context.GameLog,$line,30)}
        else{[IO.File]::AppendAllText($Context.GameLog,$line)}
    }
    # The command and its delayed log receipt are now in flight. Only
    # the HTTP response is withheld, after the identity and command gates.
    $delayHttp=$WorldBlocks -and $Context.FixtureFault -eq 'prefetch_http' -and $r.event -eq 'view' -and $r.seq -eq 2
    if($delayHttp){$Shared['FixtureBeforeSend']=[IO.File]::Exists($ViewFile)}
    if($AfterDispatch){
        $mockHttp=[Threading.Tasks.TaskCompletionSource[bool]]::new()
        if($Context.FixtureFault -notin @('direct','direct_memory','direct_failed_http') -or $r.seq -gt 3){$mockHttp.SetResult($true)}
        $partial=$Context.FixtureFault -eq 'direct' -and $r.seq -eq 3
        if($partial){
            # Close the second file after both handles open. The real
            # aim write must succeed and the real view write must fail.
            # Scope both overrides to this mock dispatch.
            $clearPrivate=${function:Clear-CameraStaging}
            function Read-GameplayViewReply {
                $result=& $script:originalViewRead @args
                $staged.View.Dispose()
                return $result
            }
            function Clear-CameraStaging {
                if(!$staged.Aim.Length -or $staged.View.CanWrite){throw 'Expected a partial in-flight pair.'}
                $Shared['FixturePartial']=$true
                & $clearPrivate
            }
        }
        $null=& $AfterDispatch $mockHttp.Task
        if($partial -and ($staged.Prepared -or $staged.Aim -or $staged.View -or
            [IO.File]::Exists($aimTemp) -or [IO.File]::Exists($temp))){throw 'Partial camera pair survived a failed write.'}
        if($Exchange -and $Context.FixtureFault -in @('direct_memory','direct_failed_http') -and $r.seq -eq 2){
            if(!$staged.Prepared -or $staged.Prepared.Sequence -ne 2 -or !$staged.Prepared.AimBytes.Length -or
               !$staged.Prepared.ViewBytes.Length -or $staged.Aim -or $staged.View){throw 'Missing in-flight memory pair.'}
        }elseif($Context.FixtureFault -in @('direct','direct_failed_http') -and $r.seq -eq 2){
            if(!$staged.Prepared -or $staged.Prepared.Sequence -ne 2 -or !$staged.Aim.Length -or !$staged.View.Length){throw 'Missing in-flight camera preparation.'}
            foreach($private in $staged.Aim,$staged.View){
                try{[void][IO.File]::ReadAllBytes($private.Name);throw 'Private camera bytes were readable during HTTP.'}
                catch [IO.IOException]{if(($_.Exception.GetBaseException().HResult -band 0xffff) -ne 32){throw}}
            }
        }
        if($mockHttp.Task.IsCompleted -and $staged.Prepared){throw 'A completed request should take the normal read path.'}
        $null=$mockHttp.TrySetResult($true)
    }
    if($Exchange -and $Context.FixtureFault -in @('direct_memory','direct_failed_http') -and $r.event -eq 'view' -and $r.seq -eq 2){
        if([IO.File]::Exists($aimFile) -or [IO.File]::Exists($ViewFile) -or $Exchange.Counters().published -ne 1 -or
           (Read-GameplayAimSnapshot $aimFile -LiveRun $Identity.Run).seq -ne 1){
            throw 'Memory staging exposed an unacknowledged sample.'
        }
        $Shared['FixtureStaged']=$true
        if($Context.FixtureFault -eq 'direct_failed_http'){throw 'simulated camera HTTP failure'}
    }elseif($WorldBlocks -and $Context.FixtureFault -in @('direct','direct_failed_http','direct_fallback') -and $r.event -eq 'view' -and $r.seq -eq 2){
        if(!$staged.Aim -or !$staged.View -or (!$staged.Prepared -and ($staged.Aim.Length -or $staged.View.Length)) -or
           (Read-GameplayAimSnapshot $aimFile).seq -ne 1 -or (Read-GameplayAimSnapshot $ViewFile).seq -ne 1){
            throw 'Camera staging exposed an unacknowledged sample.'
        }
        $Shared['FixtureStaged']=$true
        if($Context.FixtureFault -eq 'direct_failed_http'){throw 'simulated camera HTTP failure'}
    }
    if($WorldBlocks -and $r.event -eq 'view' -and (($r.seq -eq 2 -and $Context.FixtureFault -in @('direct_timeout','direct_mismatch','direct_repeat','direct_pose_expiry')) -or
        ($r.seq -eq 3 -and $Context.FixtureFault -eq 'direct_repeat'))){
        $Shared['ExpectedTimeout']=$true
        if($Context.ReceiptDelay){
            # A request executed on time while the worker was descheduled.
            # Produce the next validated file only in the recovery cases.
            # Model the file clock independently of a slow worker. Exercise
            # both adjacent rejected timestamps as well as an on-time reply.
            $fileAge=switch($Context.ReceiptDelay){'early_file'{-1} 'late_file'{151} default{10}}
            [IO.File]::SetLastWriteTimeUtc($directReply,[DateTimeOffset]::FromUnixTimeMilliseconds($wire.RequestedUtc+$fileAge).UtcDateTime)
            [Threading.Thread]::Sleep(270)
            if($Context.ReceiptDelay -ne 'no_pose'){
                $next=$pose.PSObject.Copy()
                $next.seq=++$script:fixtureSequence
                $next.source_ms+=10
                $next.utc_ms=[DateTimeOffset]::UtcNow.ToUnixTimeMilliseconds()
                if($Context.ReceiptDelay -eq 'old_pose'){$next.utc_ms-=120}
                [IO.File]::WriteAllText($PoseFile,($next|ConvertTo-Json -Depth 5 -Compress))
                $Shared['RecoverySequence']=$next.seq
            }
        }
        throw [TimeoutException]::new('Official tools request exceeded its absolute timeout',[OperationCanceledException]::new())
    }
    if($delayHttp){
        $Shared['FixtureViewDuringHttp']=[IO.File]::ReadAllText($ViewFile)|ConvertFrom-Json
        Start-Sleep -Milliseconds 60
        $Shared['FixtureHttpResponse']=[DateTimeOffset]::UtcNow.ToUnixTimeMilliseconds()
    }
    # Unlike the other paired calls, the fourth read has no new pose.
    # A real 20 Hz source regularly leaves such gaps at 50 camera reads/s.
    # A combat-only call can land in the gap. Do not invent a new
    # 20 Hz pose in response to that request and accidentally turn the
    # next standalone camera check into a combined command.
    if($WorldBlocks -and $Context.FixtureFault -eq 'direct' -and $viewSequence -ge 3 -and
       ($viewSequence -eq 3 -or !$Shared.ContainsKey('FixtureCameraBudget'))){return}
    $script:fixtureSequence++
    $p=[ordered]@{schema=1;kind='minecome_gameplay_pose_v1';run=$Identity.Run;world_id=$Identity.WorldId;target_pid=$Identity.Pid;target_start_filetime=$Identity.Start;patch_run=$Identity.PatchRun;patch_sha256=$Identity.PatchHash;seq=$script:fixtureSequence;utc_ms=[DateTimeOffset]::UtcNow.ToUnixTimeMilliseconds();source_ms=$script:fixtureSequence*10;position=@{x=1.;y=2.;z=3.}}
    if($WorldBlocks){
        $p.perspective_request=$Context.FixturePerspective
        if($Context.FixtureFault -eq 'riptide_depart' -and $p.seq -gt 1){
            if($body.Contains(',1.62,false,nil,nil,true)')){$Shared['SentRiptide']=$true}
            if($Shared.ContainsKey('SentRiptide')){$p.lifecycle='depart';$p.respawn_epoch=1}
            else{$p.riptide=$true;$p.gliding=$false;$p.eyeHeight=1.62}
        }
        # Setup requests may coalesce several input poses. Wait for an actual
        # ordinary dispatch before the synthetic player mounts.
        if($Context.Passenger -and $body.Contains('GameplayMovementPose(')){$Shared['MountReady']=$true}
        if($Context.Passenger -and $Shared.ContainsKey('MountReady')){
            $firstMount=$Context.Passenger
            $tag=',1.62,false'+$Context.MountSuffix[$firstMount]+')'
            if($body.Contains($tag)){$Shared['SentMount']=$true}
            if($Context.FixtureFault -eq 'mounted_depart' -and $Shared.ContainsKey('SentMount')){
                $p.lifecycle='depart';$p.respawn_epoch=1
            }else{
                $p.gliding=$false;$p.eyeHeight=1.62
                if($Context.FixtureFault -in 'mount_switch','dismount_switch' -and $Shared.ContainsKey('SentMount')){
                    if($body.Contains(',1.62,false)')){$Shared['Dismounted']=$true}
                    if($Context.FixtureFault -eq 'mount_switch' -or $Shared.ContainsKey('Dismounted')){
                        $p[$Context.NextMount]=$true
                    }
                }else{$p[$firstMount]=$true}
                $p.position.x=1.0+.125*[Math]::Min(6,[int]$p.seq-1)
            }
        }
        if($Context.FixtureFault -like 'travel*' -and $p.seq -gt 1){
            # The simulated guest advances only on the actual published ACK.
            if([IO.File]::Exists($respawnFile)){
                $ack=[IO.File]::ReadAllText($respawnFile)|ConvertFrom-Json
                if($ack.run -cne $Identity.Run -or $ack.respawn_epoch -ne 1 -or $ack.from.x -ne 1){throw 'Travel ACK identity changed.'}
                $p.position.x=7.
                if($ack.lifecycle -ceq 'depart' -and $ack.target.x -eq 1){
                    $p.lifecycle='arrive';$p.respawn_epoch=1;$p.respawn_from=@{x=1.;y=2.;z=3.}
                }elseif($ack.lifecycle -cne 'arrive' -or $ack.target.x -ne 7){throw 'Travel target changed.'}
            }else{$p.lifecycle='depart';$p.respawn_epoch=1}
        }
        if($Context.FixtureFault -eq 'direct_stride' -and $viewSequence -ge 2){$p.position.x=1.125}
        if($Context.FixtureFault -eq 'direct_start'){
            $p.source_ms=$script:fixtureSequence*50
            if($Context.RestRace){$p.eyeHeight=1.62;$p.gliding=$false}
            if($Context.RestRace -and !$Shared.ContainsKey('StartPose')){
                Start-Sleep -Milliseconds 25
            }elseif($viewSequence -ge 4){
                $p.position.x=1.1
                if(!$Shared.ContainsKey('StartPose')){
                    # Usually make the next view due. Also run the registered
                # pose immediately after a fresh camera reply.
                    $Shared['StartPose']=[long]$p.seq
                    $p.grounded_start=$true;$p.eyeHeight=1.62;$p.gliding=$false
                    if(!$Context.SoloStart){Start-Sleep -Milliseconds 25}
                }
            }
        }
        $p.camera_collision=[ordered]@{generation=1;complete=$true;origin=@{x=0.;y=0.;z=-64.};boxes=('000004000000001004100010'*$Context.FixtureBoxCount)}
        if($Context.FixtureCameraFault -in @('incomplete','completeness')){$p.camera_collision.complete=$false;$p.camera_collision.boxes=''}
        if($Context.FixtureCameraFault -eq 'regress'){$p.camera_collision.generation=2}
        if($script:fixtureSequence -ge 5){
            switch($Context.FixtureCameraFault){
                'mutate' {$p.camera_collision.boxes='001004000000002004100010'}
                'completeness' {$p.camera_collision.complete=$true}
                'regress' {$p.camera_collision.generation=1}
                'fresh' {$p.camera_collision.generation=2;$p.camera_collision.boxes='001004000000002004100010'}
            }
        }
    }
    if($Exchange){
        if($Context.RestRace){$script:restBytes=$p|ConvertTo-Json -Depth 5 -Compress}
        [MineCome.Tests.DelayedGameplayLog]::Pose($Identity.Run,($p|ConvertTo-Json -Depth 5 -Compress),$script:fixtureSequence)
    }else{[IO.File]::WriteAllText($PoseFile,($p|ConvertTo-Json -Depth 5 -Compress))}
}
'@
    [IO.File]::WriteAllText((Join-Path $directory 'scripts/GameplayMovementHost.ps1'),$mock.Replace('__HELPER__',$helper))
    [IO.File]::WriteAllText($gameLog,'');[IO.File]::Delete($poseFile)
    $shared=[Collections.Concurrent.ConcurrentDictionary[string,object]]::new();$cancel=[Threading.CancellationTokenSource]::new()
    $runspace=[RunspaceFactory]::CreateRunspace();$runspace.Open();$pipeline=[PowerShell]::Create();$pipeline.Runspace=$runspace
    $expires=[DateTimeOffset]::UtcNow.ToUnixTimeMilliseconds()+5000
    $null=$pipeline.AddScript((Get-GameplayMovementWorker).ToString()).AddArgument([pscustomobject]@{GameLog=$gameLog}).AddArgument($identity).AddArgument($bounds).AddArgument($poseFile).AddArgument($viewFile).AddArgument($expires).AddArgument(0L).AddArgument($shared).AddArgument($cancel.Token).AddArgument($directory)
    $async=$pipeline.BeginInvoke();$watch=[Diagnostics.Stopwatch]::StartNew()
    do{
        if($shared.ContainsKey('Snapshot')){$s=$shared['Snapshot'];if($s.Stopped -or ($s.ViewCount -ge 3 -and $s.PoseCount -ge 3)){break}}
        Start-Sleep -Milliseconds 10
    }while($watch.ElapsedMilliseconds -lt 3000 -and -not $async.IsCompleted)
    $cancel.Cancel();Require ($async.AsyncWaitHandle.WaitOne(2000)) 'Fixture worker cleanup timed out.'
    $null=$pipeline.EndInvoke($async)
    Require (-not $pipeline.HadErrors) ('Worker errors: '+[string]$pipeline.Streams.Error+' '+$shared['Snapshot'].Failure)
    $s=$shared['Snapshot'];Require ($s.Stopped -and -not $s.Failure) ('Worker failed: '+$s.Failure)
    Require ($s.ViewCount -ge 3 -and $s.PoseCount -ge 3) 'Worker did not continue refreshing pose and view.'
    Require ($s.Terminal.result -eq 'explicit_stop') 'Worker omitted native stop acknowledgement.'
    $view=Get-Content -LiteralPath $viewFile -Raw|ConvertFrom-Json
    Require ($view.run -ceq $identity.Run -and $view.source_kind -ceq 'live_kcd_hud_view_v1' -and $view.utc_ms -le [DateTimeOffset]::UtcNow.ToUnixTimeMilliseconds()) 'Published live-view contract differs.'
    Require (-not [IO.File]::Exists($viewFile+'.'+$identity.Run+'.tmp')) 'Atomic publication temp file survived.';$passed++
    $pipeline.Dispose();$pipeline=$null;$runspace.Dispose();$runspace=$null;$cancel.Dispose();$cancel=$null

    # Run the production worker in all three requested perspectives. Deliberately
    # distinct eye/render rays catch accidental use of the orbit camera for reach.
    foreach($case in @(@{Perspective=0;Fault=''},@{Perspective=1;Fault=''},@{Perspective=2;Fault=''},
        @{Perspective=2;Fault='';Wall=$true},@{Perspective=1;Fault='';Memory=$true;Wall=$true},
        @{Perspective=2;Fault='direct_memory';Memory=$true;Wall=$true},
        @{Perspective=0;Fault='direct_cold';Memory=$true},@{Perspective=0;Fault='direct_cold_motion'},@{Perspective=0;Fault='direct_cold_late'},
        @{Perspective=0;Fault='travel';Memory=$true},@{Perspective=0;Fault='travel_gap'},@{Perspective=0;Fault='riptide_depart'},
        @{Perspective=0;Fault='mounted_depart';Passenger='minecart'},@{Perspective=0;Fault='direct_fallback';Passenger='minecart'},
        @{Perspective=0;Fault='direct_memory';Memory=$true;Passenger='minecart'},
        @{Perspective=0;Fault='mounted_depart';Passenger='horse'},@{Perspective=0;Fault='direct_fallback';Passenger='horse'},
        @{Perspective=0;Fault='direct_memory';Memory=$true;Passenger='horse'},
        @{Perspective=0;Fault='mounted_depart';Passenger='boat'},@{Perspective=2;Fault='direct_fallback';Passenger='boat'},
        @{Perspective=1;Fault='direct_memory';Memory=$true;Passenger='boat'},
        @{Perspective=1;Fault='';Passenger='boat';CameraFault='mutate'},
        @{Perspective=0;Fault='mount_switch';Passenger='minecart';NextMount='horse'},@{Perspective=0;Fault='mount_switch';Passenger='horse';NextMount='minecart'},
        @{Perspective=0;Fault='mount_switch';Passenger='minecart';NextMount='boat'},@{Perspective=0;Fault='mount_switch';Passenger='horse';NextMount='boat'},
        @{Perspective=0;Fault='mount_switch';Passenger='boat';NextMount='minecart'},@{Perspective=0;Fault='mount_switch';Passenger='boat';NextMount='horse'},
        @{Perspective=0;Fault='dismount_switch';Passenger='minecart';NextMount='horse'},
        @{Perspective=0;Fault='dismount_switch';Passenger='horse';NextMount='boat'},
        @{Perspective=0;Fault='dismount_switch';Passenger='boat';NextMount='minecart'},
        @{Perspective=0;Fault='hud_changed'},@{Perspective=0;Fault='hud_lost'},
        @{Perspective=0;Fault='begin_visible'},@{Perspective=0;Fault='begin_missing'},
        @{Perspective=0;Fault='begin_type'},@{Perspective=0;Fault='begin_released'},
        @{Perspective=1;Fault='direct'},@{Perspective=2;Fault='direct_fallback'},@{Perspective=0;Fault='direct_cancel'},
        @{Perspective=1;Fault='direct_failed_http'},
        @{Perspective=0;Fault='direct_stride'},@{Perspective=0;Fault='direct_stride';Memory=$true},
        @{Perspective=0;Fault='direct_stride';Memory=$true;ReadyStride=$true},
        @{Perspective=0;Fault='direct_stride';Memory=$true;ReadyStride=$true;StrideLog=$true},
        @{Perspective=0;Fault='direct_stride';Memory=$true;GuardStride=$true},
        @{Perspective=0;Fault='direct_stride';Memory=$true;GuardStride=$true;StrideLog=$true},
        @{Perspective=0;Fault='direct_stride';Memory=$true;CancelStride=$true},
        @{Perspective=0;Fault='direct_stride';Memory=$true;StrideLog=$true},
        @{Perspective=0;Fault='direct_start';Memory=$true},@{Perspective=0;Fault='direct_start'},
        @{Perspective=0;Fault='direct_start';Memory=$true;SoloStart=$true},
        @{Perspective=0;Fault='direct_start';Memory=$true;LateStart=$true},
        @{Perspective=0;Fault='direct_start';Memory=$true;RestRace=$true},
        @{Perspective=2;Fault='direct_memory';Memory=$true},@{Perspective=1;Fault='';Memory=$true},
        @{Perspective=0;Fault='direct_memory';Memory=$true;FailUnpaired=$true},
        @{Perspective=1;Fault='direct_failed_http';Memory=$true},
        @{Perspective=1;Fault='direct_timeout'},@{Perspective=1;Fault='direct_mismatch'},@{Perspective=1;Fault='direct_repeat'},
        @{Perspective=1;Fault='direct_pose_expiry'},
        @{Perspective=1;Fault='direct_timeout';Delay='current'},@{Perspective=1;Fault='direct_timeout';Delay='no_pose'},
        @{Perspective=1;Fault='direct_timeout';Delay='old_pose'},@{Perspective=1;Fault='direct_timeout';Delay='late_file'},
        @{Perspective=1;Fault='direct_timeout';Delay='early_file'},
        @{Perspective=1;Fault='perspective'},@{Perspective=1;Fault='fov'},@{Perspective=1;Fault='sequence'},
        @{Perspective=1;Fault='mode_type'},@{Perspective=1;Fault='active_type'},
        @{Perspective=1;Fault='basis_type'},@{Perspective=1;Fault='sequence_type'},
        @{Perspective=1;Fault='cleanup_result'},@{Perspective=1;Fault='cleanup_active'},@{Perspective=1;Fault='cleanup_camera'},
        @{Perspective=1;Fault='cleanup_body'},@{Perspective=1;Fault='cleanup_hidden'},@{Perspective=1;Fault='cleanup_missing'},
        @{Perspective=1;Fault='cleanup_type'},@{Perspective=1;Fault='perspective_cleanup'},@{Perspective=0;Fault='buffered_view'},
        @{Perspective=1;Fault='dispatch_delay'},@{Perspective=1;Fault='receipt_delay'},@{Perspective=1;Fault='sample_cadence'},@{Perspective=1;Fault='pipeline'},@{Perspective=1;Fault='assembly'},@{Perspective=1;Fault='prefetch_slow'},@{Perspective=1;Fault='projectile_wait'},@{Perspective=1;Fault='projectile_wait';DirectProjectile=$true},
        @{Perspective=1;Fault='prefetch_http'},@{Perspective=1;Fault='';Boxes=512},@{Perspective=1;Fault='';CameraFault='incomplete'},
        @{Perspective=1;Fault='';CameraFault='mutate'},@{Perspective=1;Fault='';CameraFault='completeness'},
        @{Perspective=1;Fault='';CameraFault='regress'},@{Perspective=1;Fault='';CameraFault='fresh'})){
        [IO.File]::WriteAllText($gameLog,'');[IO.File]::Delete($poseFile);[IO.File]::Delete($viewFile)
        $aimFile=Join-Path $directory 'gameplay-aim.json';[IO.File]::Delete($aimFile)
        $shared=[Collections.Concurrent.ConcurrentDictionary[string,object]]::new()
        if($case.Fault -eq 'projectile_wait'){
            [IO.File]::Delete((Join-Path $directory 'projectiles.json'))
            [IO.File]::Delete((Join-Path $directory 'host-projectiles.json'))
            [IO.File]::Delete((Join-Path $channel 'projectile-reply.xml'))
        }
        if($case.ContainsKey('DirectProjectile') -or $case.Fault -in @('direct','direct_cold','direct_cold_motion','direct_cold_late','direct_memory','direct_start','direct_stride','direct_fallback','direct_cancel','direct_failed_http','direct_timeout','direct_mismatch','direct_repeat','direct_pose_expiry')){
            [IO.File]::Delete($reply)
            $identity|Add-Member -NotePropertyName CameraDirectory -NotePropertyValue $channel -Force
        }else{$identity.PSObject.Properties.Remove('CameraDirectory')}
        $shared['FixtureCommands']=[Collections.Concurrent.ConcurrentQueue[string]]::new()
        $shared['FixtureSamples']=[Collections.Concurrent.ConcurrentDictionary[string,object]]::new()
        $shared['FixtureFlushes']=[Collections.Concurrent.ConcurrentDictionary[string,object]]::new()
        $shared['FixturePublications']=[Collections.Concurrent.ConcurrentQueue[object]]::new()
        $shared['FixtureAimPublications']=[Collections.Concurrent.ConcurrentQueue[object]]::new()
        $shared['FixtureEarlyAimCount']=0
        $shared['FixtureSleeps']=[Collections.Concurrent.ConcurrentQueue[object]]::new()
        $cancel=[Threading.CancellationTokenSource]::new();$runspace=[RunspaceFactory]::CreateRunspace();$runspace.Open()
        $shared['FixtureCancel']=$cancel
        $pipeline=[PowerShell]::Create();$pipeline.Runspace=$runspace
        $exchange=if($case.ContainsKey('Memory')){[MineCome.Probes.GameplayExchange]::new($identity.Run)}
        $boxCount=if($case.ContainsKey('Boxes')){[int]$case['Boxes']}else{1}
        $cameraFault=if($case.ContainsKey('CameraFault')){[string]$case['CameraFault']}else{''}
        $minimumPoses=if($boxCount -gt 32){[int][Math]::Ceiling($boxCount/32.0)+3}elseif($cameraFault){6}else{3}
        if($case.Fault -eq 'dismount_switch'){$minimumPoses=5}
        if($case.Fault -like 'travel*'){
            $minimumPoses=8
            $ackFile=Join-Path $directory 'respawn-ack.json';[IO.File]::Delete($ackFile)
            $cells=[Collections.Generic.HashSet[string]]::new([string[]]@('0,0','0,1','1,0','1,1'))
            if($case.Fault -eq 'travel_gap'){[void]$cells.Remove('1,1')}
            $tile=[pscustomobject]@{X=6.;Y=1.;Step=1.;Size=2;Valid=$cells}
            $identity|Add-Member -NotePropertyName RespawnCoverage -NotePropertyValue @($tile) -Force
        }
        $minimumViews=if($case.Fault -eq 'sample_cadence'){12}elseif($case.Fault -eq 'pipeline'){6}elseif($case.Fault -eq 'direct'){5}elseif($case.Fault -eq 'direct_start'){6}else{3}
        $context=[pscustomobject]@{GameLog=$gameLog;FixturePerspective=$case.Perspective;FixtureFault=$case.Fault;ReceiptDelay=[string]$case['Delay'];SoloStart=$case.ContainsKey('SoloStart');LateStart=$case.ContainsKey('LateStart');FixtureBoxCount=$boxCount;FixtureCameraFault=$cameraFault;FailUnpaired=$case.ContainsKey('FailUnpaired');GuardStride=$case.ContainsKey('GuardStride');CancelStride=$case.ContainsKey('CancelStride');StrideLog=$case.ContainsKey('StrideLog');MinimumViews=$minimumViews;MinimumPoses=$minimumPoses}
        $context|Add-Member -NotePropertyName RestRace -NotePropertyValue $case.ContainsKey('RestRace')
        if($context.RestRace){$identity|Add-Member -NotePropertyName MeasureStartFocus -NotePropertyValue $true -Force}
        else{$identity.PSObject.Properties.Remove('MeasureStartFocus')}
        $context|Add-Member -NotePropertyName FixtureWall -NotePropertyValue $case.ContainsKey('Wall')
        $context|Add-Member -NotePropertyName ReadyStride -NotePropertyValue $case.ContainsKey('ReadyStride')
        $context|Add-Member -NotePropertyName Passenger -NotePropertyValue $case['Passenger']
        $context|Add-Member -NotePropertyName MountSuffix -NotePropertyValue $mountSuffix
        $context|Add-Member -NotePropertyName NextMount -NotePropertyValue $case['NextMount']
        $expires=[DateTimeOffset]::UtcNow.ToUnixTimeMilliseconds()+5000
        $combatState=if($case.Fault -in @('projectile_wait','direct')){New-GameplayCombatState $identity $directory $expires}else{$null}
        if($case.Fault -eq 'direct'){$combatState.SnapshotFile=Join-Path $directory 'cold-read.json'}
        $flight=$case.Fault -eq 'riptide_depart' -or $context.Passenger -or $context.RestRace
        $null=$pipeline.AddScript((Get-GameplayMovementWorker).ToString()).AddArgument($context).AddArgument($identity).AddArgument($bounds).AddArgument($poseFile).AddArgument($viewFile).AddArgument($expires).AddArgument(0L).AddArgument($shared).AddArgument($cancel.Token).AddArgument($directory).AddArgument($null).AddArgument($null).AddArgument($flight).AddArgument($true).AddArgument($combatState).AddArgument($case.Fault -like 'hud_*').AddArgument($exchange)
        $async=$pipeline.BeginInvoke();$watch=[Diagnostics.Stopwatch]::StartNew()
        do{
            if($shared.ContainsKey('Snapshot')){$s=$shared['Snapshot'];if($s.Stopped -or ($s.ViewCount -ge $minimumViews -and $s.PoseCount -ge $minimumPoses -and ($case.Fault -ne 'direct_memory' -or $shared.ContainsKey('ObservedUnpaired'))) -or ($case.Fault -eq 'receipt_delay' -and $s.LastView -and $s.LastView.seq -ge 2) -or ($case.Fault -eq 'prefetch_slow' -and $s.LastView)){break}}
            Start-Sleep -Milliseconds 10
        }while($watch.ElapsedMilliseconds -lt 3000 -and -not $async.IsCompleted)
        $cancel.Cancel();Require ($async.AsyncWaitHandle.WaitOne(2000)) 'WorldBlocks worker cleanup timed out.'
        $null=$pipeline.EndInvoke($async)
        # PowerShell marks a thrown transport fault even when the worker
        # caught it. No unhandled error is allowed in the error stream.
        $injected=$case.Fault -eq 'direct_failed_http' -and !$pipeline.Streams.Error.Count -and
            $shared['Snapshot'].Failure -ceq 'simulated camera HTTP failure'
        if($case.Fault -like 'hud_*' -and !$pipeline.Streams.Error.Count){
            $hudReason=if($case.Fault -eq 'hud_lost'){'Native gameplay movement stopped: fixture_stopped'}
                       else{'Native stats visibility lease ended: visibility_changed'}
            $injected=$shared['Snapshot'].Failure -ceq $hudReason
        }
        if($context.FailUnpaired -and !$pipeline.Streams.Error.Count -and $shared['Snapshot'].Failure -ceq 'simulated unpaired pose timeout'){$injected=$true}
        if($context.StrideLog -and !$pipeline.Streams.Error.Count -and $shared['Snapshot'].Failure -ceq 'Native gameplay request rejected: fixture_stride'){$injected=$true}
        if($shared.ContainsKey('ExpectedTimeout') -and !$pipeline.Streams.Error.Count -and
           $case.Fault -in @('direct_timeout','direct_mismatch','direct_repeat','direct_pose_expiry')){$injected=$true}
        if($case.Fault -in @('direct_cold_motion','direct_cold_late') -and !$pipeline.Streams.Error.Count){
            $injected=$shared['Snapshot'].Failure -ceq 'Native gameplay camera acknowledgement expired.'
        }
        Require (!$pipeline.HadErrors -or $injected) ("WorldBlocks worker errors ($($case.Perspective), $($case.Fault), $cameraFault): "+($pipeline.Streams.Error|Out-String)+$shared['Snapshot'].Failure)
        [MineCome.Tests.DelayedGameplayLog]::Drain()
        $s=$shared['Snapshot'];Require ($s.Stopped -and $null -ne $s.Terminal) 'WorldBlocks did not return native cleanup acknowledgement.'
        $commands=@($shared['FixtureCommands'].ToArray())
        if($case.Fault -eq 'direct_start'){
            $starts=@($commands|Where-Object {$_ -match "GameplayMovementSample\('[a-f0-9]+',\d+,true,\d+\)"})
            $tag=[long]$shared['StartPose']
            $solo=@($commands|Where-Object {$_ -match "GameplayMovementPose\('[a-f0-9]+',\d+,[^)]*,1\.62,false,nil,\d+\)"})
            Require ($tag -gt 0 -and $starts.Count+$solo.Count -eq [int]($null -ne $exchange)) "Wrong first step count on $tag"
            if($context.SoloStart){Require ($solo.Count -eq 1) 'An immediate start waited for a camera.'}
            if($context.RestRace){
                $skipped=$shared['RestPose'];$retained=$shared['RestView']
                $edge=$s.ViewTiming.Pose.first_steps | Where-Object seq -eq $tag
                Require ($edge -and $edge.paired -and $edge.window.solo -and !$edge.window.pending -and
                    $edge.window.source_gap_ms -eq 50 -and $edge.window.still_ms -ge 100 -and
                    $null -eq $edge.target_foreground) 'Rebuilt start lost the measured dispatch window.'
                $passed++
                Require ($s.ViewTiming.ReplacedRestViews -eq 1 -and $skipped+1 -eq $tag -and
                    !@($commands|Where-Object {$_.Contains("GameplayMovementPose('$($identity.Run)',$skipped,")}).Count -and
                    $starts.Count -eq 1 -and $starts[0].Contains("GameplayMovementSample('$($identity.Run)',$retained,true,$tag)") -and
                    @($commands|Where-Object {$_.Contains("GameplayMovementSample('$($identity.Run)',$retained,")}).Count -eq 1
                ) 'A stationary heartbeat blocked the start or reused a sent ID.'
                $passed++
            }
            if($context.LateStart){
                $reserved=$shared['LateReserved']
                Require ($s.ViewTiming.PoseWake.rechecks -eq 1 -and $reserved -eq $shared['LatePost'] -and
                    $starts.Count -eq 1 -and $starts[0].Contains("GameplayMovementSample('$($identity.Run)',$reserved,true,$tag)") -and
                    @($commands|Where-Object {$_.Contains("GameplayMovementSample('$($identity.Run)',$reserved,")}).Count -eq 1) 'A late stride lost, replayed or renumbered its camera.'
            }
            if($solo.Count){
                Require ($context.SoloStart -and $solo[0].Contains("GameplayMovementPose('$($identity.Run)',$tag,") -and
                    $solo[0].Contains(",false,nil,$tag)") -and !$solo[0].Contains('GameplayMovementSample(')) 'Unexpected unpaired start.'
            }elseif($exchange){
                Require ($starts[0].Contains("GameplayMovementPose('$($identity.Run)',$tag,") -and
                    $starts[0].Contains(",true,$tag)")) 'Paired sample and step identities differ.'
            }
            Write-Output "START_DISPATCH mapped=$($null -ne $exchange) immediate=$($context.SoloStart) solo=$($solo.Count) paired=$($starts.Count)"
        }
        if($exchange){
            $stats=$s.ViewTiming.Exchange
            Require ($stats.received -ge 1 -and $stats.published -ge 1 -and
                !$stats.busy -and !$stats.stale -and ![IO.File]::Exists($poseFile)) "Memory exchange failed ($($case.Fault)): $($s.Failure)"
            $last=Read-GameplayAimSnapshot $aimFile
            $captured=ConvertFrom-Json -InputObject ([MineCome.Probes.GameplayExchange]::InspectAim($identity.Run))
            Require ($stats.published -eq ($last.seq-[int]($case.Fault -eq 'direct_cold')) -and $last.seq -eq $captured.seq -and
                $captured.utc_ms -eq $last.utc_ms) 'Final camera archive differs from accepted pair.'
            if($case.Fault -eq 'direct_memory'){
                Require ($shared.ContainsKey('ObservedUnpaired') -and $shared.ContainsKey('UnpairedCommand') -and
                    $s.ViewTiming.UnpairedPoseRequests -gt 0) "Missing persistent unpaired position request, views=$($s.ViewCount) failure=$($s.Failure)"
            }
            if($case.Fault -eq 'direct_memory' -and !$context.FailUnpaired){
                Require ($shared.ContainsKey('FixtureStaged') -and $s.ViewTiming.PreparedReplies -gt 0 -and
                    $s.ViewTiming.DirectReplies -ge 3 -and !$s.ViewTiming.LogReplies) 'Memory fixture never exercised early validated pairs.'
            }
            $exchange.Dispose();$exchange=$null
        }
        if($case.Fault -like 'hud_*'){
            Require ($injected -and $s.Hud.Begin -and $s.Hud.Terminal -and
                $s.Terminal.result -ceq 'fixture_stopped' -and !$s.PoseCount -and !$s.ViewCount -and
                ($commands -match 'GameplayHudEnd\(') -and ($commands -match 'GameplayMovementEnd\(')) "Simultaneous HUD and movement shutdown lost the cause: $($s.Failure)"
            $pipeline.Dispose();$pipeline=$null;$runspace.Dispose();$runspace=$null;$cancel.Dispose();$cancel=$null;$passed++
            continue
        }
        if($case.Fault -like 'begin_*'){
            Require ($s.Failure -ceq 'Native gameplay body suppression was not acknowledged.' -and
                $s.Terminal.body_restore_dispatched -and $s.PoseCount -eq 0 -and $s.ViewCount -eq 0 -and
                !($commands -match 'GameplayMovement(Pose|Sample)\(')) 'Missing hide acknowledgement must stop before movement and restore the slot.'
            $pipeline.Dispose();$pipeline=$null;$runspace.Dispose();$runspace=$null;$cancel.Dispose();$cancel=$null;$passed++
            continue
        }
        Require ($s.RequestCount -eq $commands.Count) 'Request count differs from the actual dispatches.'
        $longest=0
        foreach($cmd in $commands){$longest=[Math]::Max($longest,$prefix.Length+[Uri]::EscapeDataString($cmd).Length)}
        Require ($s.MaxRequestPathLength -eq $longest) 'Request length differs from the largest transmitted URL.'
        Require ($commands -ccontains $s.LastDispatch.Command -and !$s.LastDispatch.Command.Contains('GameplayMovementStop(')) 'Last dispatch includes cleanup or an unissued command.'
        Require (@($commands|Where-Object {$_ -match "GameplayMovementBegin\('[a-f0-9]+',[^)]*,true,true\)"}).Count -eq 1) 'WorldBlocks begin did not enable flight and camera authority.'
        if($case.Fault -in @('direct_cold_motion','direct_cold_late')){
            Require ($shared.ContainsKey('SlowFirstParse') -and $s.Failure -ceq 'Native gameplay camera acknowledgement expired.' -and
                !$s.ViewCount -and !$s.PoseCount -and !$s.ViewTiming.DiscardedAttach -and $s.Terminal.body_restore_dispatched -and
                ![IO.File]::Exists($aimFile) -and ![IO.File]::Exists($viewFile)) 'Late game reply or pose received startup recovery.'
            $pipeline.Dispose();$pipeline=$null;$runspace.Dispose();$runspace=$null;$cancel.Dispose();$cancel=$null;$passed++
            continue
        }
        Require (@($commands|Where-Object {$_ -match "GameplayMovementPose\('[a-f0-9]+',\d+,[0-9.]+,1,2,3,$($case.Perspective),[12],nil,nil,nil,nil,nil,1.62,false\)"}).Count -gt 0) 'WorldBlocks pose omitted its perspective request/collision generation or legacy aerial defaults.'
        Require (@($commands|Where-Object {$_ -match "GameplayMovementSample\('[a-f0-9]+',\d+,true\)"}).Count -gt 0) 'WorldBlocks did not request native aim.'
        Require ($s.MaxRequestPathLength -le 2000) 'Perspective request exceeded console URL bound.'
        $geometry=@(foreach($command in $commands){foreach($m in [regex]::Matches($command,"GameplayCameraGeometry\('[a-f0-9]+',(\d+),(\d+),(\d+),0,0,-64,(true|false),'([0-9a-f]*)'\)")){
            [pscustomobject]@{Generation=[int]$m.Groups[1].Value;Index=[int]$m.Groups[2].Value;Count=[int]$m.Groups[3].Value;Complete=$m.Groups[4].Value;Boxes=$m.Groups[5].Value}
        }})
        Require ($geometry.Count -gt 0) 'WorldBlocks never dispatched camera geometry.'
        foreach($chunk in $geometry){Require ($chunk.Boxes.Length -le 768 -and $chunk.Boxes.Length%24 -eq 0) 'Camera dispatch split a box or exceeded32 boxes.'}
        if($context.Passenger){
            Require ($shared.ContainsKey('SentMount') -and !$s.ViewTiming.AdvancedStepViews -and !$s.ViewTiming.JoinedWalkViews -and
                !($commands -match "GameplayMovementSample\('[a-f0-9]+',\d+,true,\d+\)")) 'Mounted pose lost its marker or received a walk grant.'
        }
        if($case.Fault -eq 'mounted_depart'){
            Require (!($commands -match "'depart'") -and $s.Failure -ceq 'Command travel follows a mounted pose.') "Mount allowed command travel: $($s.Failure)"
        }elseif($case.Fault -in 'mount_switch','dismount_switch'){
            $other=[regex]::Escape(',false'+$mountSuffix[$context.NextMount]+')')
            if($case.Fault -eq 'mount_switch'){
                Require (!($commands -match $other) -and $s.Failure -ceq 'Changing mounts requires an unmounted pose.') "Direct mount switch dispatched: $($s.Failure)"
            }else{
                Require (!$s.Failure -and $shared.ContainsKey('Dismounted') -and ($commands -match $other)) "Dismount failed to release the previous mount: $($s.Failure)"
            }
        }elseif($case.Fault -eq 'riptide_depart'){
            Require ($shared.ContainsKey('SentRiptide') -and !($commands -match "'depart'") -and
                $s.Failure -ceq 'Command travel follows an aerial pose.') "Riptide incorrectly allowed immediate command travel: $($s.Failure)"
        }elseif($case.Fault -like 'travel*'){
            $identity.PSObject.Properties.Remove('RespawnCoverage')
            Require ($shared.ContainsKey('Native-depart') -and [IO.File]::Exists($ackFile)) "Departure was not acknowledged: $($s.Failure)"
            $ack=[IO.File]::ReadAllText($ackFile)|ConvertFrom-Json
            if($case.Fault -eq 'travel_gap'){
                Require ($s.Failure -ceq 'Gameplay relocation leaves captured cells.' -and $ack.lifecycle -ceq 'depart' -and
                    !($commands -match "'arrive'")) 'An arrival crossed an unknown cell.'
            }else{
                Require (!$s.Failure -and $shared.ContainsKey('Native-arrive') -and $ack.lifecycle -ceq 'arrive' -and
                    $ack.target.x -eq 7 -and ($commands -match ',7,2,3,0,1,nil,nil,nil,nil,nil,1\.62,false\)').Count -gt 0) "Travel never resumed: $($s.Failure)"
            }
            [IO.File]::Delete($ackFile)
        }elseif($cameraFault -in @('mutate','completeness','regress')){
            Require ($s.Failure -ceq 'Gameplay camera collision generation regressed or changed.') "Camera $cameraFault was admitted: $($s.Failure)"
            Require ($geometry.Count -eq 1) 'Changed/replayed camera generation was partially dispatched.'
        }elseif($case.Fault.StartsWith('cleanup_')){
            $expected=switch($case.Fault){
                'cleanup_result' {'Native gameplay cleanup acknowledgement differs: camera_restore_failed:explicit_stop'}
                'cleanup_active' {'Native gameplay cleanup acknowledgement differs: explicit_stop'}
                'cleanup_camera' {'Native gameplay camera cleanup incomplete.'}
                'cleanup_body' {'Native gameplay body cleanup incomplete.'}
                'cleanup_hidden' {'Native gameplay body cleanup incomplete.'}
                'cleanup_missing' {'Native gameplay camera/body cleanup proof missing.'}
                'cleanup_type' {'Native gameplay camera/body cleanup proof missing.'}
            }
            Require ($s.Failure -ceq $expected -and $s.ViewCount -ge 3 -and $s.PoseCount -ge 3) "Native cleanup fault $($case.Fault) was accepted: $($s.Failure)"
        }elseif($context.FailUnpaired){
            Require ($s.Failure -ceq 'simulated unpaired pose timeout' -and !$s.ViewTiming.SkippedAfterTimeout -and
                @($commands|Where-Object {$_ -ceq $shared['UnpairedCommand']}).Count -eq 1 -and
                @($commands|Where-Object {$_.Contains('GameplayMovementEnd(')}).Count -eq 1) 'Lost or retried an unacknowledged pose.'
        }elseif($case.Fault -eq 'direct_cancel'){
            Require (!$s.Failure -and $s.ViewTiming.DirectReplies -eq 2 -and
                @($commands|Where-Object {$_.Contains('GameplayMovementSample(')}).Count -eq 2 -and
                @($commands|Where-Object {$_.Contains('GameplayMovementEnd(')}).Count -eq 1) 'Cancelled camera batch was sent or cleanup was skipped.'
        }elseif($case.Fault -in @('direct_timeout','direct_mismatch','direct_repeat','direct_pose_expiry')){
            Require ($shared.ContainsKey('ExpectedTimeout') -and
                @($commands|Where-Object {$_ -match "GameplayMovementSample\('[a-f0-9]+',2,true\)"}).Count -eq 1) 'Missing or replayed camera command.'
            if($context.ReceiptDelay -in @('no_pose','old_pose','early_file','late_file')){
                $reason=if($context.ReceiptDelay -in @('early_file','late_file')){'Official tools request exceeded its absolute timeout'}else{'Missing fresh gameplay pose after a delayed camera receipt.'}
                Require ($s.Failure -ceq $reason -and $null -eq $s.ViewTiming.LastTimeout.FreshPose -and
                    (Read-GameplayAimSnapshot $viewFile).seq -eq 1 -and (Read-GameplayAimSnapshot $aimFile).seq -eq 1 -and
                    @($commands|Where-Object {$_ -match "GameplayMovementSample\('[a-f0-9]+',3,"}).Count -eq 0) "Recovered without timely receipts and fresh motion ($($context.ReceiptDelay)), file $($s.ViewTiming.LastTimeout.FileAgeMs) ms, worker $($s.ViewTiming.LastTimeout.DispatchAgeMs) ms: $($s.Failure)"
            }elseif($case.Fault -eq 'direct_timeout'){
                if($context.ReceiptDelay -eq 'current'){
                    Require ($s.ViewTiming.LastSkippedAgeMs -ge 250 -and $s.ViewTiming.LastTimeout.FileAgeMs -le 150 -and
                        $s.ViewTiming.LastTimeout.FreshPose -eq $shared['RecoverySequence']) "Missing current pose after a late worker: $($s.Failure)"
                }
                Require (!$s.Failure -and $s.ViewTiming.SkippedAfterTimeout -eq 1 -and $s.ViewTiming.LastSkippedView -eq 2 -and
                    $s.ViewCount -ge 3 -and (Read-GameplayAimSnapshot $viewFile).seq -ge 4 -and
                    (Read-GameplayAimSnapshot $aimFile).seq -ge 4) "Exact timed-out receipt did not recover: $($s.Failure)"
            }else{
                $expectedSkips=if($case.Fault -eq 'direct_repeat'){1}else{0}
                Require ($s.Failure -ceq 'Official tools request exceeded its absolute timeout' -and
                    $s.ViewTiming.SkippedAfterTimeout -eq $expectedSkips -and
                    (Read-GameplayAimSnapshot $viewFile).seq -eq 1 -and (Read-GameplayAimSnapshot $aimFile).seq -eq 1) 'Wrong or repeated timeout was accepted.'
                if($case.Fault -eq 'direct_pose_expiry'){
                    Require ($shared.ContainsKey('FixtureExpiredPose') -and $s.LastPoseSequence -lt $shared['FixtureExpiredPose']) 'The pose expired during the context check but advanced the accepted sequence.'
                }
            }
        }elseif($case.Fault -eq 'direct_cold'){
            Require ($shared.ContainsKey('SlowFirstParse') -and $shared['FixtureSamples'].ContainsKey('1')) 'Missing cold camera delay.'
            $first=$s.ViewTiming.Samples.ToArray()[0]
            Require (!$s.Failure -and $s.ViewCount -ge 3 -and $s.PoseCount -ge 3 -and $first.Sequence -eq 2 -and
                $first.RequestedUtcMs -eq $shared['FixtureSamples']['2'].RequestedUtc -and $first.Published -and
                $s.ViewTiming.DiscardedAttach.AgeMs -ge 300 -and $s.ViewTiming.DiscardedAttach.FileMs -le 250 -and
                @($commands|Where-Object {$_ -match "GameplayMovementSample\('[a-f0-9]+',1,true\)"}).Count -eq 1) "Stale first camera leaked or was retried: $($s.Failure)"
        }elseif($case.Fault -eq 'direct_failed_http'){
            Require ($s.Failure -ceq 'simulated camera HTTP failure' -and $shared.ContainsKey('FixtureStaged') -and
                (Read-GameplayAimSnapshot $viewFile).seq -eq 1 -and (Read-GameplayAimSnapshot $aimFile).seq -eq 1) 'Failed HTTP exposed a staged camera or lost the original error.'
        }elseif($case.Fault -in @('direct','direct_fallback')){
            Require (!$s.Failure -and $s.ViewCount -ge 3 -and @($commands|Where-Object {$_ -match 'GameplayMovementViewChannel'}).Count -eq 1) "Direct camera channel failed: $($s.Failure)"
            Require ($shared.ContainsKey('FixtureStaged')) 'Camera staging did not run during HTTP.'
            $guarded=$shared['VolleyGuards'];$parts=$guarded.Calls
            Require ($guarded.Compound.StartsWith('local ok,why=') -and $parts[0].StartsWith('local ok,why=')) 'Compound or unrelated command used the compact guard.'
            if($case.Fault -eq 'direct'){
                Require ($parts[1] -ceq "MineCome.GameplayMovementCheck('$($identity.Run)',$($guarded.Original))") 'Volley lost the session rejection handler.'
                $packed=@(ConvertTo-GameplayMovementRequests $identity.Run $parts)
                Require ($packed.Count -eq 1 -and $packed[0].PathAndQuery.Length -le 2000) 'Direct volley added a second round trip.'
                $old=$parts.Clone()
                $old[1]=$parts[0].Replace("MineCome.GameplayCombatSample('$($identity.Run)',73)",$guarded.Original)
                Require (@(ConvertTo-GameplayMovementRequests $identity.Run $old).Count -eq 2) 'Test volley did not cross the original request limit.'
                Write-Output ("HOST_VOLLEY encoded_bytes="+$packed[0].PathAndQuery.Length+" requests=1 old_requests=2")
                $passed+=4
            }else{
                Require ($parts[1].StartsWith('local ok,why=') -and $parts[1].Contains($guarded.Original)) 'Log fallback changed the volley guard.'
                $passed+=2
            }
            if($case.Fault -eq 'direct'){
                Require ($shared.ContainsKey('FixtureTimerSample') -and $s.ViewTiming.DirectReplies -ge 5 -and
                    @($s.ViewTiming.Samples | Where-Object {$_.Sequence -eq 4 -and $_.Published -and $_.AimPublished}).Count -eq 1) 'Delayed timer reply was lost or duplicated.'
                if(!$shared.ContainsKey('FixtureCameraBudget')){
                    $summary=@(foreach($command in $commands){@(foreach($m in [regex]::Matches($command,'MineCome\.(Gameplay\w+)\(')){$m.Groups[1].Value}) -join '+'})
                    throw ('Standalone camera dispatch did not exercise the bounded stall allowance. Commands '+($summary -join ', '))
                }
                Require ($s.ViewTiming.DirectReplies -ge 3 -and $s.ViewTiming.LogReplies -eq 0) 'Direct view was not consumed exactly once.'
                Require ($s.ViewTiming.PreparedReplies -ge 1 -and $s.ViewTiming.PreparedReplies -le $s.ViewTiming.DirectReplies-2) 'Expected both prepared and ordinary direct camera reads.'
                Require ($shared.ContainsKey('FixtureEarlyPair')) 'The direct camera never exercised early paired publication.'
                Require ($shared.ContainsKey('FixturePartial') -and (Read-GameplayAimSnapshot $viewFile).seq -ge 3 -and
                    (Read-GameplayAimSnapshot $aimFile).seq -ge 3) 'Failed staging prevented a validated camera retry.'
                Require ($shared.ContainsKey('FixtureColdRead') -and $combatState.GuestSequence -eq 1 -and
                    $combatState.GuestUtcMs -eq $shared['FixtureColdRead']) 'Cold pose handling lost a newer valid snapshot.'
                Require (@($commands|Where-Object {$_.Contains('GameplayMovementPose(') -and $_.Contains('GameplayMovementSample(')}).Count -ge 2) 'Direct samples were not batched with available poses.'
                Require (@($commands|Where-Object {([regex]::Matches($_,'GameplayMovementCheck\(')).Count -eq 2}).Count -gt 0) 'Pose and sample did not use compact rejection checks.'
                $samples=$s.ViewTiming.Samples.ToArray()
                $report=$s.ViewTiming|ConvertTo-Json -Depth 8|ConvertFrom-Json
                Require ($report.Run.request_to_http_ms.count -eq $report.Count -and $report.Run.request_to_view_ms.count -eq $s.ViewCount -and
                    $report.Walk.timing.request_to_aim_ms.count -eq 3 -and $report.Walk.timing.view_interval_ms.count -eq 2) 'Worker timing was not saved for the matching walk.'
                [IO.File]::Delete((Join-Path $directory 'courtyard-walk.json'))
                for($n=1;$n -lt $samples.Count;$n++){
                    Require ($samples[$n].RequestedUtcMs-$samples[$n-1].RequestedUtcMs -ge 19) 'Direct camera exceeded the 50 Hz budget.'
                }
                $passed+=4
            }else{
                Require ($s.ViewTiming.DirectReplies -eq 1 -and !$s.ViewTiming.PreparedReplies -and $s.ViewTiming.LogReplies -ge 2) 'Fallback reused an old direct reply.'
            }
        }elseif($context.CancelStride){
            Require (!$s.Failure -and $shared.ContainsKey('CancelledStride') -and $commands -cnotcontains $shared['CancelledStride'] -and
                $s.ViewCount -eq 1 -and $s.LastDisplacements[-1].X -eq 1 -and $s.Terminal.result -ceq 'explicit_stop') 'Cancellation at the stride process check leaked a pose or camera, or suppressed cleanup.'
        }elseif($context.StrideLog){
            Require ($s.Failure -ceq 'Native gameplay request rejected: fixture_stride' -and
                $shared['StrideEarly'] -eq 1 -and $s.ViewTiming.Exchange.published -eq 1 -and
                !$s.ViewTiming.ViewsDuringPose) "Rejection did not take precedence over the pending camera: $($s.Failure)"
            if($context.ReadyStride){
                Require (!$shared.ContainsKey('StrideCommand') -and !$shared['FixtureSamples'].ContainsKey('3')) 'Rejected stride still sent a pose or next sample.'
            }
        }elseif($case.Fault -eq 'direct_stride'){
            $sample=@($s.ViewTiming.Samples|Where-Object Sequence -eq 2)
            if($context.ReadyStride){
                Require ($shared['StrideEarly'] -eq 2 -and $shared['StrideCommand'].Contains("GameplayMovementSample('$($identity.Run)',3,true)") -and
                    $s.ViewTiming.JoinedAfterReply -eq 1 -and !$s.ViewTiming.ViewsDuringPose -and
                    $s.ViewTiming.Exchange.published -eq $s.ViewCount) "A published camera held the due next sample behind the stride: $($shared['StrideCommand'])"
            }elseif($case.ContainsKey('Memory')){
                Require ($shared['StrideEarly'] -eq 2 -and $s.ViewTiming.ViewsDuringPose -eq 1) "Before stride HTTP completed expected two pairs, saw $($shared['StrideEarly']) failure=$($s.Failure)"
            }
            Require (!$s.Failure -and $s.ViewCount -ge 3 -and $shared.ContainsKey('StrideCommand') -and
                $shared['StrideCommand'].Contains(',1.125,2,3,') -and $s.ViewTiming.PoseWake.wakes -eq 1 -and
                @($commands|Where-Object {$_ -ceq $shared['StrideCommand']}).Count -eq 1 -and
                @($commands|Where-Object {$_.Contains("GameplayMovementSample('$($identity.Run)',2,true)")}).Count -eq 1 -and
                $sample.Count -eq 1 -and $sample[0].Published -and $sample[0].AimPublished -and
                $sample[0].RequestedUtcMs -eq $shared['FixtureSamples']['2'].RequestedUtc) "Stride stalled or replaced a delayed direct camera, mapped=$($case.ContainsKey('Memory')) failure=$($s.Failure)"
        }elseif($case.Fault -eq 'receipt_delay'){
            Require (-not $s.Failure -and $s.ViewCount -eq 1 -and $s.LastView.seq -ge 2) 'Late receipt did not exercise the original250ms publication limit.'
            $aim=Get-Content -LiteralPath $aimFile -Raw|ConvertFrom-Json;$view=Get-Content -LiteralPath $viewFile -Raw|ConvertFrom-Json
            $first=$shared['FixtureSamples']['1']
            Require ($view.seq -eq 1 -and $aim.seq -eq 1 -and $view.utc_ms -eq $aim.utc_ms -and $view.utc_ms -le $first.ExecutedUtc) 'Late receipt renewed or replaced the previous camera sample.'
        }elseif($case.Fault -eq 'prefetch_http'){
            Require (-not $s.Failure -and $s.ViewCount -ge 3 -and $shared.ContainsKey('FixtureHttpResponse')) 'Slow HTTP prefetch did not finish.'
            $prior=$shared['FixtureViewDuringHttp'];$first=$shared['FixtureSamples']['1'];$second=$shared['FixtureSamples']['2']
            $timing=@($s.ViewTiming.Samples|Where-Object Sequence -eq 1)[0]
            Require (-not $shared['FixtureBeforeSend'] -and $prior.seq -eq 1 -and $prior.utc_ms -eq $first.RequestedUtc) 'View did not overlap its successor or lost its original sample timestamp.'
            Require ($timing.AimPublicationUtcMs -le $second.ExecutedUtc -and $second.ExecutedUtc -le $timing.ViewPublicationUtcMs -and $timing.ViewPublicationUtcMs -lt $shared['FixtureHttpResponse']) 'Prior movement view waited for the next HTTP response or overtook aim.'
            Write-Output ('HOST_HTTP_PREFETCH prior_view_ahead_ms='+($shared['FixtureHttpResponse']-$timing.ViewPublicationUtcMs))
        }elseif($case.Fault -eq 'prefetch_slow'){
            Require (-not $s.Failure -and $s.ViewCount -eq 0 -and $s.LastView.seq -ge 1 -and $shared['FixtureSamples'].Count -ge 2) 'Slow prefetch did not complete/cancel its pending native query normally.'
            Require (-not [IO.File]::Exists($viewFile) -and [IO.File]::Exists($aimFile)) 'Slow prefetch did not retain the earlier fresh aim while rejecting the expired legacy view.'
            $aim=Get-Content -LiteralPath $aimFile -Raw|ConvertFrom-Json;$first=$shared['FixtureSamples']['1'];$firstTiming=@($s.ViewTiming.Samples|Where-Object Sequence -eq 1)[0]
            Require ($aim.seq -eq 1 -and $aim.utc_ms -eq $first.RequestedUtc -and $firstTiming.AimPublished -and $firstTiming.AimPublicationUtcMs-$aim.utc_ms -le 250 -and -not $firstTiming.Published) 'Early aim publication renewed its original timestamp or exceeded expiry.'
        }elseif($case.Fault -and $case.Fault -notin @('buffered_view','dispatch_delay','sample_cadence','pipeline','assembly','projectile_wait','direct_memory','direct_start')){
            $expected=switch($case.Fault){
                {$_ -in 'perspective','perspective_cleanup','mode_type'} {'Native gameplay perspective missing.'}
                'fov' {'World block camera FOV unavailable.'}
                {$_ -in 'sequence','active_type','basis_type','sequence_type'} {'Native gameplay view acknowledgement differs.'}
            }
            Require ($s.Failure -ceq $expected -and -not [IO.File]::Exists($aimFile)) "Malformed native $($case.Fault) was published: $($s.Failure)"
        }else{
            Require (-not $s.Failure -and $s.ViewCount -ge 3 -and $s.PoseCount -ge 3) ('WorldBlocks worker failed: '+$s.Failure)
            $aim=Get-Content -LiteralPath $aimFile -Raw|ConvertFrom-Json
            $view=Get-Content -LiteralPath $viewFile -Raw|ConvertFrom-Json
            Require ($aim.schema -eq 3 -and $aim.kind -ceq 'minecome_gameplay_aim_v3' -and $aim.perspective -eq $case.Perspective) 'WorldBlocks schema/perspective acknowledgement differs.'
            foreach($field in @('run','world_id','patch_run','patch_sha256','target_pid','target_start_filetime')){
                Require ($aim.$field -ceq $valid[$field]) "WorldBlocks aim identity differs: $field"
            }
            Require ($aim.seq -eq $view.seq -and $aim.utc_ms -eq $view.utc_ms -and $aim.utc_ms -le [DateTimeOffset]::UtcNow.ToUnixTimeMilliseconds()) "WorldBlocks aim renewed or mismatched camera capture ($($case.Fault), aim=$($aim.seq), view=$($view.seq))."
            $sampleTiming=$shared['FixtureSamples'][[string]$view.seq]
            Require ($view.utc_ms -le $sampleTiming.ExecutedUtc) 'View capture UTC was restamped after the actual sample executed.'
            if($case.Fault -eq 'dispatch_delay'){
                Require ($sampleTiming.GateFinished-$sampleTiming.GateStarted -ge 70 -and $view.utc_ms -ge $sampleTiming.GateFinished) 'View UTC includes pre-dispatch identity-gate delay.'
            }
            if($case.Fault -eq 'projectile_wait'){
                $guard=$shared['FixtureProjectileGuard'];$published=$shared['FixtureProjectilePublished'];$shotReply=$s.Combat.Projectiles.LastReply
                Require ($guard.Sequence -eq 1 -and $published.Sequence -eq 1 -and $published.DeadlineAt -eq $guard.DeadlineAt -and $published.RequestedUtcMs -eq $guard.RequestedUtcMs) 'Projectile did not dispatch/publish during the same original camera wait.'
                Require ($shotReply.request_utc_ms -eq $shared['FixtureProjectileCreated'] -and $shotReply.utc_ms -le $published.UtcMs -and $shotReply.utc_ms-$shotReply.request_utc_ms -lt 180) 'Projectile waited for the withheld camera ACK or renewed its original UTC.'
                Require (@($commands|Where-Object {$_ -match 'GameplayProjectileTrace'}).Count -eq 1 -and $s.Combat.Projectiles.Timing.Count -eq 1) 'Urgent projectile was dispatched or counted more than once.'
                Require ($s.Combat.CleanupComplete -and $s.Combat.Projectiles.CleanupComplete -and -not $s.Combat.Projectiles.Pending) 'Urgent projectile did not retain combat/worker cleanup.'
                $directShot=$case.ContainsKey('DirectProjectile')
                Require ($s.ViewTiming.ProjectileSetupMs -ge 0 -and $s.ViewTiming.UnpairedProjectileRequests -eq [int]$directShot -and
                    $shared.ContainsKey('UnpairedProjectile') -eq $directShot) 'Projectile setup or connection reuse differs.'
                Require ($s.Combat.Projectiles.DirectReplies -eq [int]$directShot -and $s.Combat.Projectiles.LogReplies -eq [int](!$directShot)) 'Projectile used the wrong reply path.'
                if($directShot){Require (@($commands|Where-Object {$_ -match "GameplayMovementViewChannel.*',true\)"}).Count -eq 1) 'Direct combat channel not selected.'}
                Write-Output ('HOST_PROJECTILE camera_ack_delay_ms=180 direct='+$directShot+' request_receipt_ms='+($shotReply.utc_ms-$shotReply.request_utc_ms))
            }
            Require ($aim.origin.x -eq 1 -and $aim.origin.y -eq 2 -and $aim.origin.z -eq 4.62 -and $aim.direction.x -eq 1 -and $aim.direction.y -eq 0) 'Interaction ray did not retain the player eye.'
            Require ($aim.camera_origin.y -eq -1 -and $aim.camera_direction.y -eq -1 -and $aim.camera_up.z -eq 1 -and $aim.vertical_fov -eq 1.2) 'Third-person render camera basis differs.'
            Require ($view.forward.y -eq 1 -and $view.up.z -eq 1 -and $aim.range -eq 4.5 -and $aim.known -and $aim.distance -eq 2.5) 'Movement direction or native occlusion was lost.'
            if($context.FixtureWall){
                Require (!$aim.terrain_hit -and $aim.wall_normal.x -eq -1 -and $aim.wall_normal.y -eq 0 -and $aim.wall_normal.z -eq 0) 'WorldBlocks publication lost the native wall normal.'
            }else{Require ($aim.terrain_hit -and !$aim.PSObject.Properties['wall_normal']) 'Terrain aim incorrectly advertised a wall.'}
            if($case.Fault -eq 'assembly'){
                Require ($shared['FixtureEarlyAimCount'] -ge 2) 'A camera received during pose assembly was queued behind the synchronous pose dispatch.'
            }
            if($case.Fault -eq 'buffered_view'){
                Require (@($shared['FixtureSleeps'].ToArray()|Where-Object {$_.Milliseconds -eq 2 -and $_.PendingView}).Count -ge 1) 'Pending receipt polling did not use the short first wait.'
                Require (-not $shared.ContainsKey('FixtureDelayedAfterFlush')) 'Buffered view receipt was left waiting after its delimiter arrived.'
                Require (@($commands|Where-Object {$_ -match 'MineComeGameplayViewFlush'}).Count -ge 1) 'Pending timer view fallback was never exercised.'
                $flushDelays=@(foreach($key in $shared['FixtureFlushes'].Keys){[long]$shared['FixtureFlushes'][$key]-[long]$shared['FixtureSamples'][$key].ExecutedUtc})
                $bufferedAverage=($flushDelays|Measure-Object -Average).Average
                Require ($flushDelays.Count -ge 3 -and $bufferedAverage -lt 45) "Buffered camera ACKs still waited for the old50ms fallback: average=$bufferedAverage ms."
            }
            if($case.Fault -eq 'sample_cadence'){
                Require (@($shared['FixtureSleeps'].ToArray()|Where-Object {$_.Milliseconds -eq 10 -and -not $_.PendingView}).Count -ge 1) 'No-query worker loop lost its idle wait.'
                $samples=@($shared['FixtureSamples'].Values|Sort-Object ExecutedUtc)
                # Compare across multiple samples so a single scheduling delay
                # does not mask a regression to the former 40 ms floor.
                $cadenceAverage=($samples[-1].ExecutedUtc-$samples[2].ExecutedUtc)/[double]($samples.Count-3)
                Require ($samples.Count -ge 12 -and $cadenceAverage -lt 40) "Native camera samples retain the old cadence: average=$cadenceAverage ms."
            }
            if($case.Fault -eq 'pipeline'){
                Require (@($shared['FixtureSleeps'].ToArray()|Where-Object {$_.Milliseconds -eq 10 -and $_.PendingView}).Count -eq 0) 'Prefetched camera query was delayed by the outer idle wait.'
                $publications=@($shared['FixturePublications'].ToArray());$aimPublications=@($shared['FixtureAimPublications'].ToArray());$overlaps=0;$shortIntervals=0;$poseGaps=0
                foreach($publication in $publications){
                    $sample=$shared['FixtureSamples'][[string]$publication.Sequence]
                    Require ($publication.UtcMs -eq $sample.RequestedUtc -and $publication.UtcMs -le $sample.ExecutedUtc) 'Pipelined publication mixed its sequence or original capture UTC.'
                    $earlyAim=@($aimPublications|Where-Object Sequence -eq $publication.Sequence)
                    Require ($earlyAim.Count -eq 1 -and $earlyAim[0].UtcMs -eq $publication.UtcMs -and $earlyAim[0].CompletedUtc -le $publication.StartedUtc) 'Renderer camera was not published before legacy view work.'
                    $nextKey=[string]($publication.Sequence+1)
                    if($shared['FixtureSamples'].ContainsKey($nextKey)){
                        $next=$shared['FixtureSamples'][$nextKey]
                        Require ($earlyAim[0].CompletedUtc -le $next.ExecutedUtc) 'Next camera dispatch delayed publication of the current renderer camera.'
                        if($next.ExecutedUtc -le $publication.StartedUtc -and $next.ExecutedUtc+60 -gt $publication.StartedUtc -and $next.ExecutedUtc -lt $publication.CompletedUtc){$overlaps++}
                        if($next.ExecutedUtc-$sample.ExecutedUtc -lt 125){$shortIntervals++}
                    }
                }
                for($n=2;$n -lt $s.ViewCount;$n++){
                    $previous=-1;$next=-1
                    for($i=0;$i -lt $commands.Count;$i++){if($commands[$i].Contains("GameplayMovementSample('$($identity.Run)',$n,true)")){$previous=$i};if($commands[$i].Contains("GameplayMovementSample('$($identity.Run)',$($n+1),true)")){$next=$i}}
                    if($previous -ge 0 -and $next -gt $previous+1 -and @($commands[($previous+1)..($next-1)]|Where-Object {$_ -match 'GameplayMovementPose'}).Count){$poseGaps++}
                }
                Require ($overlaps -ge 2 -and $shortIntervals -ge 2) "Camera pipeline did not overlap60ms native ACK waits with70ms publication: overlaps=$overlaps short_intervals=$shortIntervals."
                Require ($shared['FixtureEarlyAimCount'] -ge 2) 'Ready camera ACKs still waited behind the next pose dispatch.'
                Require ($poseGaps -ge 2 -and $s.PoseCount -ge $s.ViewCount) 'Pipelined ACKs starved the outer pose loop.'
                Require ($shared['FixtureCancellationWasPending'] -and $shared['FixtureSamples'].Count -gt $s.ViewCount -and $s.Terminal.result -ceq 'explicit_stop') 'Cancellation did not exercise cleanup with a prefetched view outstanding.'
                Write-Output "HOST_PIPELINE overlaps=$overlaps shortened_intervals=$shortIntervals pose_gaps=$poseGaps early_cameras=$($shared['FixtureEarlyAimCount'])"
            }
        }
        if(-not $case.Fault -and $cameraFault -notin @('mutate','completeness','regress')){
            if($cameraFault -eq 'fresh'){
                Require ($geometry.Count -eq 2 -and $geometry[0].Generation -eq 1 -and $geometry[1].Generation -eq 2 -and $geometry[0].Boxes -cne $geometry[1].Boxes) 'Fresh geometry replacement was lost or repeated.'
            }else{
                $expectedChunks=if($cameraFault -eq 'incomplete'){1}else{[int][Math]::Ceiling($boxCount/32.0)}
                Require ($geometry.Count -eq $expectedChunks) 'Stable geometry was resent or chunks were lost.'
                for($i=0;$i -lt $geometry.Count;$i++){Require ($geometry[$i].Index -eq $i+1 -and $geometry[$i].Count -eq $expectedChunks -and $geometry[$i].Generation -eq 1) 'Camera staging order/count/generation differed.'}
                $expectedPacked=if($cameraFault -eq 'incomplete'){''}else{'000004000000001004100010'*$boxCount}
                Require (($geometry.Boxes -join '') -ceq $expectedPacked) 'Atomic camera chunks changed or dropped packed geometry.'
                Require ($geometry[0].Complete -ceq $(if($cameraFault -eq 'incomplete'){'false'}else{'true'})) 'Camera completeness flag changed.'
            }
        }
        Require (-not [IO.File]::Exists($viewFile+'.'+$identity.Run+'.tmp') -and -not [IO.File]::Exists($aimFile+'.'+$identity.Run+'.tmp')) 'WorldBlocks temporary camera publication survived cleanup.'
        $pipeline.Dispose();$pipeline=$null;$runspace.Dispose();$runspace=$null;$cancel.Dispose();$cancel=$null;$passed++
    }
    Write-Output "PASS $passed gameplay host contract/worker checks (simulated transport; no game/network)"
    Write-Output ("HOST_TIMING sample_interval_average_ms={0:F1} buffered_ack_average_ms={1:F1}" -f $cadenceAverage,$bufferedAverage)
}finally{
    [MineCome.Tests.DelayedGameplayLog]::Drain()
    if($cancel){$cancel.Cancel()};if($pipeline){$pipeline.Dispose()};if($runspace){$runspace.Dispose()};if($cancel){$cancel.Dispose()}
    if($exchange){$exchange.Dispose()}
    $resolved=[IO.Path]::GetFullPath($directory);$temp=[IO.Path]::GetFullPath([IO.Path]::GetTempPath())
    if($resolved.StartsWith($temp,[StringComparison]::OrdinalIgnoreCase) -and [IO.Path]::GetFileName($resolved).StartsWith('minecome-gameplay-host-test-')){Remove-Item -LiteralPath $resolved -Recurse -Force}
}
