#Requires -Version 7.3
# Isolated Windows/Java transport check. No game or desktop interaction.
[CmdletBinding()]
param([string]$JavaHome='C:/Program Files/Java/jdk-24')
$ErrorActionPreference='Stop';Set-StrictMode -Version Latest
$root=Split-Path -Parent $PSScriptRoot
. (Join-Path $PSScriptRoot 'GameplayMovementHost.ps1')
if(!$IsWindows){throw 'This cross-process test requires Windows.'}
# The worker lives on a CLR thread so the regular PowerShell thread can run
# the offline Java test. Both paths use identical request/acknowledgement gates.
if(!('MineCome.Tests.ExchangeEcho' -as [type])){
 Add-Type -TypeDefinition @'
using System;
using System.IO;
using System.IO.MemoryMappedFiles;
using System.Text;
using System.Threading;
using System.Threading.Tasks;
namespace MineCome.Tests {
 public static class ExchangeEcho {
  static readonly UTF8Encoding Utf8 = new UTF8Encoding(false,true);
  static void Write(string directory,string name,byte[] bytes) {
   var file = Path.Combine(directory,name);
   File.WriteAllBytes(file+".tmp",bytes);
   File.Move(file+".tmp",file,true);
  }
  public static Task Start(string directory,string run,EventWaitHandle request,EventWaitHandle ack,
       Func<string> read,Func<byte[],byte[],long,long> publish) {
   return Task.Run(() => {
    for (int i=-4;i<578;i++) {
     if (!request.WaitOne(i==-4 ? 120000 : 5000)) throw new TimeoutException("Missing guest request " + i);
     if (i < -1) {
      var pair=read().Split('\n');
      if(pair.Length!=2 || publish(Utf8.GetBytes(pair[0]),Utf8.GetBytes(pair[1]),DateTimeOffset.UtcNow.ToUnixTimeMilliseconds())==0)
       throw new IOException("Could not send guest reader pair.");
     } else if (i==577) {
      using var map=MemoryMappedFile.OpenExisting(@"Local\MineComeCameraV1_"+run);
      using var region=map.CreateViewAccessor();
      region.Write(8,4097); // Guest is waiting. Damaged header must be refused.
     } else if(i==576) {
      foreach(var prefix in new[]{"first","last"})
       if(publish(Utf8.GetBytes(prefix),Utf8.GetBytes(prefix+"View"),DateTimeOffset.UtcNow.ToUnixTimeMilliseconds())==0)
        throw new IOException("Missing coalesced camera");
     } else if(i<0) {
      if(read()!=new string('x',20480) || publish(new byte[4096],new byte[4096],DateTimeOffset.UtcNow.ToUnixTimeMilliseconds())==0)
       throw new IOException("Maximum payload failed.");
     } else {
      bool memory=i%4==0 || i%4==3;
      string pose=memory?read():File.ReadAllText(Path.Combine(directory,"pose.json"),Utf8);
      if(pose==null)throw new IOException("Unexpected missing pose: "+i);
      var first=Utf8.GetBytes(pose);
      var second=Utf8.GetBytes("view:"+pose);
      if(memory) {
       if(publish(first,second,DateTimeOffset.UtcNow.ToUnixTimeMilliseconds())==0)
        throw new IOException("Unexpected camera rejection: "+i);
      } else {
       Write(directory,"aim.json",first);Write(directory,"view.json",second);
      }
     }
     ack.Set();
    }
   });
  }
 }
}
'@
}
$run=[guid]::NewGuid().ToString('N')
$dir=Join-Path $root "runtime/evidence/exchange-$run"
$null=New-Item -ItemType Directory -Path $dir
$exchange=[MineCome.Probes.GameplayExchange]::new($run)
$ask=$null;$done=$null;$task=$null;$handoff=$null;$stride=$null
$handoffRun=[guid]::NewGuid().ToString('N')
$walkRun=[guid]::NewGuid().ToString('N');$walk=$null;$walking=$null
$oldHome=$env:JAVA_HOME;$oldGradle=$env:GRADLE_USER_HOME
try{
 $handoff=[MineCome.Probes.GameplayExchange]::new($handoffRun)
 $walk=[MineCome.Probes.GameplayExchange]::new($walkRun)
 $walking=[MineCome.Probes.GameplayPoseSignal]::new($walkRun,[Threading.CancellationToken]::None.WaitHandle)
 $stride=[MineCome.Probes.GameplayPoseSignal]::new($handoffRun,[Threading.CancellationToken]::None.WaitHandle)
 $ask=[Threading.EventWaitHandle]::new($false,[Threading.EventResetMode]::AutoReset,"Local\MineComeExchangeRequest_$run")
 $done=[Threading.EventWaitHandle]::new($false,[Threading.EventResetMode]::AutoReset,"Local\MineComeExchangeAck_$run")
 if($exchange.Publish([byte[]](65,66),[byte[]](67,68),[DateTimeOffset]::UtcNow.ToUnixTimeMilliseconds()-251) -ne 0){throw 'Expired camera published.'}
 $method=$exchange.GetType()
 $read=$method.GetMethod('ReadPose').CreateDelegate([Func[string]],$exchange)
 $publish=$method.GetMethod('Publish').CreateDelegate([Func[byte[],byte[],long,long]],$exchange)
 $task=[MineCome.Tests.ExchangeEcho]::Start($dir,$run,$ask,$done,$read,$publish)
 $env:JAVA_HOME=$JavaHome
 $env:GRADLE_USER_HOME=Join-Path $root 'minecraft/.gradle-user-home'
 & (Join-Path $root 'minecraft/gradlew.bat') '-p' (Join-Path $root 'minecraft') --offline --console=plain --no-daemon --max-workers=2 gameplayExchangeTest "-PminecomeExchangeTestRun=$run" "-PminecomeExchangeHandoff=$handoffRun" "-PminecomeExchangeWalk=$walkRun"
 if($LASTEXITCODE){throw 'Java exchange test failed.'}
 if(!$task.Wait(5000)){throw 'Echo worker did not finish.'}
 if($handoff.WalkReady.WaitOne(0)){throw 'A coalesced first-step signal also woke the walking channel.'}
 $stride.Wait(10)
 $sample=$handoff.ReadPose()
 if($stride.Counters().wakes -ne 1 -or $sample -cne [IO.File]::ReadAllText((Join-Path $dir 'handoff/gameplay-pose.json')) -or
    ($sample|ConvertFrom-Json).seq -ne 2 -or ($sample|ConvertFrom-Json).run -cne $handoffRun -or $null -ne $handoff.ReadPose()){
  throw 'The committed movement, archive and coalesced first-step signal must agree.'
 }
 Write-Output 'EXCHANGE_POSE_PASS committed=1 seq=2 wakes=1'
 $walking.WaitBetweenViews($walk.WalkReady,10,0,20)
 $step=$walk.ReadPose()
 if($walking.Counters().walkWakes -ne 1 -or $walking.Counters().wakes -or $walking.TryTake() -or
    $step -cne [IO.File]::ReadAllText((Join-Path $dir 'walking/gameplay-pose.json')) -or
    ($step|ConvertFrom-Json).seq -ne 2 -or ($step|ConvertFrom-Json).run -cne $walkRun -or
    $null -ne $walk.ReadPose() -or $walk.WalkReady.WaitOne(0)){throw 'The committed continuing step lost its independent hint.'}
 Write-Output 'EXCHANGE_WALK_PASS committed=1 seq=2 idle_wakes=1 first_wakes=0'
 $total=$exchange.Counters()
 if($total.received -ne 292 -or $total.published -ne 294 -or $total.busy -or $total.stale -ne 1 -or $total.coalesced){throw 'Unexpected exchange counters.'}
 $exchange.SaveLast((Join-Path $dir 'last-aim.json'),(Join-Path $dir 'last-view.json'))
 if([IO.File]::ReadAllText((Join-Path $dir 'last-aim.json')) -cne 'last' -or
    [IO.File]::ReadAllText((Join-Path $dir 'last-view.json')) -cne 'lastView'){throw 'Final camera archive mismatch.'}
 Write-Output "GAMEPLAY_EXCHANGE_PASS run=$run"
}finally{
 $env:JAVA_HOME=$oldHome;$env:GRADLE_USER_HOME=$oldGradle
 if($task -and !$task.IsCompleted){$null=$ask.Set();try{[void]$task.Wait(6000)}catch{}}
 if($task -and $task.IsFaulted){Write-Warning $task.Exception.GetBaseException().Message}
 if($walking){$walking.Dispose()};if($walk){$walk.Dispose()}
 if($stride){$stride.Dispose()};if($handoff){$handoff.Dispose()}
 if($ask){$ask.Dispose()};if($done){$done.Dispose()};$exchange.Dispose()
}
