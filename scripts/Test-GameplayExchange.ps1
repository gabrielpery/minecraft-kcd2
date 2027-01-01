#Requires -Version 7.3
# Isolated Windows/Java transport check. No game or desktop interaction.
[CmdletBinding()]
param([string]$JavaHome='C:/Program Files/Java/jdk-24',[switch]$ProjectilesOnly)
$ErrorActionPreference='Stop';Set-StrictMode -Version Latest
$root=Split-Path -Parent $PSScriptRoot
. (Join-Path $PSScriptRoot 'GameplayMovementHost.ps1')
if(!$IsWindows){throw 'This cross-process test requires Windows.'}

# Exercise the production JNA lane against the production CLR mapping. The
# console checkpoints stop the other process before deliberate corruption.
function Test-ProjectileExchange {
 $run=[guid]::NewGuid().ToString('N')
 $key="Local\MineComeFlightV1_$run"
 $dir=Join-Path $root "runtime/evidence/exchange-flight-$run"
 $null=New-Item -ItemType Directory -Path $dir
 $requestFile=Join-Path $dir 'projectiles.json';$replyFile=Join-Path $dir 'host-projectiles.json'
 $src=Join-Path $dir 'FlightExercise.java'
 $classpath=@($dir)
 foreach($lib in 'jna','jna-platform'){
  $jar=Get-ChildItem (Join-Path $root "minecraft/.gradle-user-home/caches/modules-2/files-2.1/net.java.dev.jna/$lib/5.14.0") -Recurse -Filter "$lib-5.14.0.jar" | Select-Object -First 1
  if(!$jar){throw "Missing cached $lib dependency."}
  $classpath+=$jar.FullName
 }
 $classpath=$classpath -join ';'
 [IO.File]::WriteAllText($src,@'
import com.sun.jna.platform.win32.*;
import dev.minecome.hud.GameplayExchange;
import static dev.minecome.hud.GameplayExchange.Lane.PROJECTILES;
import java.io.*;
public class FlightExercise {
 static final BufferedReader control=new BufferedReader(new InputStreamReader(System.in));
 static void stage(String label)throws IOException{
  System.out.println(label);
  if(!"next".equals(control.readLine()))throw new EOFException(label);
 }
 static void check(boolean condition){if(!condition)throw new AssertionError();}
 interface Attempt {void run()throws IOException;}
 static void refuse(Attempt attempt){
  try{attempt.run();throw new AssertionError("accepted invalid operation");}
  catch(IOException expected){}
 }
 static void hold(String run,String checkpoint)throws IOException{
  var api=Kernel32.INSTANCE;
  var handle=api.OpenMutex(WinNT.SYNCHRONIZE|WinNT.MUTEX_MODIFY_STATE,false,"Local\\MineComeFlightV1_"+run+"_lock");
  check(handle!=null&&api.WaitForSingleObject(handle,500)==WinBase.WAIT_OBJECT_0);
  try{stage(checkpoint);}finally{check(api.ReleaseMutex(handle));check(api.CloseHandle(handle));}
 }
 public static void main(String[] args)throws Exception{
  String run=args[0],first="Å🚀"+"a".repeat(8186);
  System.setProperty("minecome.gameplayExchange","false");
  check(GameplayExchange.connect(run,PROJECTILES)==null);
  System.setProperty("minecome.gameplayExchange","true");
  refuse(()->GameplayExchange.connect("bad",PROJECTILES));
  var lane=GameplayExchange.connect(run,PROJECTILES);
  try(lane){
   refuse(lane::readCamera);refuse(()->lane.awaitCamera(1));
   refuse(()->lane.awaitProjectileReply(0));refuse(()->lane.awaitProjectileReply(101));
   for(long seq:new long[]{-1,0,2,10000001})refuse(()->lane.writeProjectile(seq,first));
   for(String invalid:new String[]{null,"","\uD800",first+"a"})refuse(()->lane.writeProjectile(1,invalid));
   stage("take-lock");
   check(!lane.writeProjectile(1,first));
   stage("write-busy");
   check(lane.writeProjectile(1,first));
   stage("committed");
   check(lane.writeProjectile(1,first));
   refuse(()->lane.writeProjectile(1,"changed"));refuse(()->lane.writeProjectile(2,"second"));
   hold(run,"read-busy");
   stage("first");
   check(lane.awaitProjectileReply(100)&&!lane.awaitProjectileReply(2));
   check(lane.readProjectileReply()==null);
   stage("reply-busy");
   refuse(lane::readProjectileReply);
   stage("invalid-utf8");
   refuse(()->lane.writeProjectile(2,"second"));
   check("ö".repeat(65536).equals(lane.readProjectileReply()));
   check(lane.readProjectileReply()==null&&lane.writeProjectile(1,first));
   refuse(()->lane.writeProjectile(1,"changed"));
   stage("acknowledged");
   for(String stage:new String[]{"request-mutated","reply-mutated","identity-changed","ack-rollback"}){
    refuse(lane::readProjectileReply);refuse(()->lane.writeProjectile(2,"second"));stage(stage);
   }
   check(lane.writeProjectile(2,"second"));refuse(()->lane.writeProjectile(1,first));
   stage("second");hold(run,"publish-busy");
   stage("retry");
   check("reply-2".equals(lane.readProjectileReply()));
   check(lane.writeProjectile(3,"pending"));
   stage("pending");
   check(!lane.awaitProjectileReply(5)&&lane.readProjectileReply()==null);
  }
  lane.close();refuse(lane::readProjectileReply);refuse(()->lane.writeProjectile(3,"pending"));
  refuse(()->GameplayExchange.connect(run,PROJECTILES));
 }
}
'@,[Text.UTF8Encoding]::new($false))
 & (Join-Path $JavaHome 'bin/javac.exe') --release 21 -encoding UTF-8 -cp $classpath -d $dir (Join-Path $root 'minecraft/src/main/java/dev/minecome/hud/GameplayExchange.java') $src
 if($LASTEXITCODE){throw 'Projectile guest compilation failed.'}
 function Expect-Refusal([scriptblock]$Action,[type]$ErrorType=[IO.InvalidDataException]){
  try{$null=& $Action}catch{if($_.Exception.GetBaseException() -is $ErrorType){return};throw}
  throw "Projectile exchange accepted invalid operation: $Action"
 }
 function Wait-Checkpoint([string]$Label){
  if($Label -ne 'take-lock'){$guest.StandardInput.WriteLine('next')}
  $line=$guest.StandardOutput.ReadLineAsync()
  if(!$line.Wait(5000) -or $line.Result -cne $Label){throw "Guest failed at $Label."}
 }
 $guest=$null;$map=$null;$slot=$null;$mutex=$null;$locked=$false;$event=$null;$exchange=$null
 try{
  # Partial creation must release the other names. Retry the same run.
  $event=[Threading.EventWaitHandle]::new($false,[Threading.EventResetMode]::AutoReset,$key+'_reply')
  Expect-Refusal { [MineCome.Probes.GameplayExchange]::new($run) } ([IO.IOException])
  $event.Dispose();$event=$null
  $exchange=[MineCome.Probes.GameplayExchange]::new($run)
  $map=[IO.MemoryMappedFiles.MemoryMappedFile]::OpenExisting($key);$slot=$map.CreateViewAccessor()
  $mutex=[Threading.Mutex]::OpenExisting($key+'_lock')
  $event=[Threading.EventWaitHandle]::OpenExisting($key+'_reply')
  $exchange.SaveProjectiles($requestFile,$replyFile)
  if($exchange.HasProjectile() -or $null -ne $exchange.ReadProjectile()){throw 'Fresh projectile mapping was not empty.'}
  foreach($bad in @(@(0,1),@(4,2),@(4,-1),@(4,10000001),@(8,8193),@(12,1),@(16,1),@(20,1),@(24,-1))){
   $old=$slot.ReadInt32($bad[0]);$slot.Write($bad[0],[int]$bad[1])
   Expect-Refusal { $exchange.ReadProjectile() };$slot.Write($bad[0],$old)
  }
  $slot.Write(4,1);$slot.Write(8,1);$slot.Write(40,[byte]255)
  Expect-Refusal { $exchange.ReadProjectile() } ([Text.DecoderFallbackException])
  $slot.Write(4,0);$slot.Write(8,0)
  $start=[Diagnostics.ProcessStartInfo]::new((Join-Path $JavaHome 'bin/java.exe'))
  $start.UseShellExecute=$false;$start.CreateNoWindow=$true;$start.WindowStyle='Hidden'
  $start.RedirectStandardInput=$true;$start.RedirectStandardOutput=$true
  foreach($arg in '-Xmx48m','-cp',$classpath,'FlightExercise',$run){$start.ArgumentList.Add($arg)}
  $guest=[Diagnostics.Process]::Start($start)
  Wait-Checkpoint 'take-lock'
  $locked=$mutex.WaitOne(500);if(!$locked){throw 'Java write contention setup failed.'}
  Wait-Checkpoint 'write-busy'
  if($slot.ReadInt32(4) -or $exchange.ProjectileReady.WaitOne(0)){throw 'Busy Java write committed.'}
  $mutex.ReleaseMutex();$locked=$false
  Wait-Checkpoint 'committed'
  if(!$exchange.ProjectileReady.WaitOne(0) -or $exchange.ProjectileReady.WaitOne(0)){throw 'Missing or duplicated projectile wake.'}
  Wait-Checkpoint 'read-busy'
  if($exchange.ProjectileReady.WaitOne(0)){throw 'A repeated or invalid request woke the worker.'}
  if($exchange.HasProjectile() -or $null -ne $exchange.ReadProjectile()){throw 'Host consumed a locked request.'}
  if($exchange.Counters().projectile_busy -ne 1 -or $exchange.Counters().projectile_empty -ne 1){throw 'Busy reads were conflated with empty polls.'}
  Wait-Checkpoint 'first'
  if(!$exchange.HasProjectile() -or !$exchange.HasProjectile()){throw 'Camera preflight consumed or missed a waiting request.'}
  if($exchange.ReadProjectile() -cne ('Å🚀'+'a'*8186) -or $exchange.HasProjectile() -or $null -ne $exchange.ReadProjectile()){throw 'Initial request changed or replayed.'}
  Expect-Refusal { $exchange.PublishProjectile(2,'bad') }
  Expect-Refusal { $exchange.PublishProjectile(1,('ö'*65537)) }
  Expect-Refusal { $exchange.PublishProjectile(1,[string][char]0xD800) } ([Text.EncoderFallbackException])
  $slot.Write(4,2);Expect-Refusal { $exchange.ReadProjectile() };$slot.Write(4,1)
  $slot.Write(42,[byte]0)
  Expect-Refusal { $exchange.ReadProjectile() };Expect-Refusal { $exchange.PublishProjectile(1,'changed') }
  $slot.Write(42,[byte]240)
  $exchange.PublishProjectile(1,('ö'*65536))
  Expect-Refusal { $exchange.PublishProjectile(1,'duplicate') }
  $locked=$mutex.WaitOne(500);if(!$locked){throw 'Java read contention setup failed.'}
  Wait-Checkpoint 'reply-busy'
  if($slot.ReadInt32(20)){throw 'Busy Java reader consumed the reply.'}
  $mutex.ReleaseMutex();$locked=$false
  $slot.Write(8232,[byte]255);Wait-Checkpoint 'invalid-utf8';$slot.Write(8232,[byte]195)
  Wait-Checkpoint 'acknowledged'
  if($null -ne $exchange.ReadProjectile() -or $slot.ReadInt32(20) -ne 1){throw 'Acknowledged request replayed.'}
  foreach($change in @(@(40,'request-mutated'),@(8232,'reply-mutated'),@(24,'identity-changed'),@(20,'ack-rollback'))){
   $offset=$change[0];$old=$slot.ReadInt32($offset)
   $slot.Write($offset,[int]($old -bxor 1))
   Expect-Refusal { $exchange.ReadProjectile() }
   Wait-Checkpoint $change[1];$slot.Write($offset,$old)
  }
  Wait-Checkpoint 'second'
  if(!$exchange.ProjectileReady.WaitOne(0)){throw 'Second committed request did not wake the worker.'}
  if($exchange.ReadProjectile() -cne 'second'){throw 'Second request missing.'}
  Wait-Checkpoint 'publish-busy'
  Expect-Refusal { $exchange.PublishProjectile(2,'reply-2') } ([TimeoutException])
  Wait-Checkpoint 'retry'
  if($event.WaitOne(0)){throw 'Busy publisher woke Java.'}
  $exchange.PublishProjectile(2,'reply-2')
  if(!$event.WaitOne(0)){throw 'Missing reply signal.'}
  Wait-Checkpoint 'pending'
  if($exchange.ReadProjectile() -cne 'pending'){throw 'Final pending request missing.'}
  if($exchange.ProjectileReady.WaitOne(0)){throw 'A polled request left a stale wake.'}
  if([IO.File]::Exists($requestFile) -or [IO.File]::Exists($replyFile)){throw 'Exchange wrote gameplay files early.'}
  $stats=$exchange.Counters()
  if($stats.projectile_requests -ne 3 -or $stats.projectile_replies -ne 2 -or $stats.received -or $stats.published){throw 'Projectile counters differ.'}
  if($stats.projectile_busy -ne 1 -or $stats.projectile_empty -ne 3){throw 'Projectile read diagnostics differ.'}
  $exchange.SaveProjectiles($requestFile,$replyFile)
  Expect-Refusal { $exchange.SaveProjectiles($requestFile,$replyFile) } ([IO.IOException])
  if([IO.File]::ReadAllText($requestFile) -cne 'pending' -or [IO.File]::ReadAllText($replyFile) -cne 'reply-2'){throw 'Shutdown archive differed.'}
  $slot.Dispose();$map.Dispose();$mutex.Dispose();$event.Dispose();$exchange.Dispose()
  $guest.StandardInput.WriteLine('next')
  if(!$guest.WaitForExit(5000) -or $guest.ExitCode){throw 'Guest did not release its final pending request cleanly.'}
  $reuse=[MineCome.Probes.GameplayExchange]::new($run);$reuse.Dispose()
  Write-Output "GAMEPLAY_PROJECTILES_EXCHANGE_PASS requests=3 replies=2 run=$run"
 }finally{
  if($locked){$mutex.ReleaseMutex()}
  if($guest){$guest.StandardInput.Close();if(!$guest.WaitForExit(5000)){$guest.Kill();$guest.WaitForExit()};$guest.Dispose()}
  foreach($resource in $slot,$map,$event,$mutex,$exchange){if($resource){$resource.Dispose()}}
 }
}
Test-ProjectileExchange
if($ProjectilesOnly){return}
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
    using var pending=EventWaitHandle.OpenExisting(@"Local\MineComeMotionV1_"+run+"_starting");
    for (int i=-4;i<578;i++) {
     if (!request.WaitOne(i==-4 ? 120000 : 5000)) throw new TimeoutException("Missing guest request " + i);
     if(i==-1 && (!pending.WaitOne(0)||pending.WaitOne(0)))throw new IOException("Expected exactly one optional pending press.");
     if(i==0 && pending.WaitOne(0))throw new IOException("A withdrawn press replayed.");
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
