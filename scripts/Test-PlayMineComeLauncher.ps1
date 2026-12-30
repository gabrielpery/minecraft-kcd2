#Requires -Version 7.3
$ErrorActionPreference='Stop';Set-StrictMode -Version Latest
. (Join-Path $PSScriptRoot 'PlayMineComeHelpers.ps1')
. (Join-Path $PSScriptRoot 'Kcd2ToolsSteam.ps1')
function Require([bool]$Result,[string]$Message){if(-not $Result){throw $Message}}
$closed='CSystem::Quit invoked from thread 23 (main is 23), reason: WM_CLOSE, exit code: 0'
Require (Test-MineComePlayWindowClosed ("loading`r`n"+$closed+"`r`n")) 'Closing KCD2 during the handoff lost its diagnostic.'
foreach($line in @('',"test $closed",$closed.Replace('WM_CLOSE','other'),$closed.Replace('code: 0','code: 1'))){
 Require (!(Test-MineComePlayWindowClosed $line)) 'Unrelated log output masked a startup failure.'
}
$client='java.exe "-Dminecome.gameplay=true" -Dminecome.gameplayHiddenStart=true'
$standalone="$client -Dminecome.gameplayStandalone=true"
Require ($null -eq (Get-MineComePlayClientConflict -CommandLines @())) 'No client reported a conflict.'
$conflict=Get-MineComePlayClientConflict $client
Require ($conflict -match 'starts automatically' -and $conflict -match 'F8 saves and stops') 'A second launcher must never suggest F8 to start the HUD.'
Require ((Get-MineComePlayClientConflict $standalone) -match 'standalone') 'Standalone guest sent to KCD2.'
foreach($check in @(
 "$standalone -Dminecome.gameplayFixture=redstone-resume",
 ($standalone+' "-Dminecome.gameplayFixture=redstone-gates" net.fabricmc.devlaunchinjector.Main'),
 "$client -Dminecome.gameplayScriptedWorld=true",
 "$client -Dminecome.gameplayCourtyardCheck=true"
)){
 $message=Get-MineComePlayClientConflict $check
 Require ($message -match 'automated' -and $message -notmatch 'F8|KCD2|java.exe') 'Automated check prompted for manual input or exposed process arguments.'
}
foreach($other in @('java.exe','java.exe -Dminecome.gameplay=trueish', 'java.exe -Dfoo=-Dminecome.gameplay=true')){
 Require ((Get-MineComePlayClientConflict $other) -match 'Another MineCome session') 'Unknown client prompted for input.'
}
Require ((Get-MineComePlayClientConflict @($standalone,$client)) -match 'Another MineCome session') 'Multiple clients prompted for input.'
Require ((Get-MineComePlayClientConflict "$client -Dminecome.gameplayStandalone=trueish -Dminecome.gameplayScriptedWorld=false") -match 'F8') 'A partial or disabled flag changed the instructions.'
$thisStart=(Get-Process -Id $PID).StartTime.ToUniversalTime().ToFileTimeUtc()
$alive="$PID-$thisStart"
$reused="$PID-$($thisStart-1)"
Require (!(Test-MineComePlayReleasing "$client -Dminecome.playLaunch=$alive")) 'Live owner was treated as a closing launcher.'
Require (Test-MineComePlayReleasing "$client `"-Dminecome.playLaunch=$reused`"") 'Reused PID left a false live conflict.'
Require (Test-MineComePlayReleasing "$client -Dminecome.playLaunch=2147483647-123") 'Exited owner left a false active session.'
foreach($line in @("$client -Dminecome.playLaunch=$($reused)x","$client -Dminecome.playLaunch=$reused -Dminecome.playLaunch=$alive",
 "$client -Dminecome.playLaunch=9999999999-1","$standalone -Dminecome.playLaunch=$reused","$client -Dminecome.gameplayTntCheck=true -Dminecome.playLaunch=$reused")){
 Require (!(Test-MineComePlayReleasing $line)) 'Malformed or non-Play client triggered a launch wait.'
}
foreach($budget in @(@{game=$false;ram=12288;commit=21504},@{game=$true;ram=3072;commit=6144})){
 $reading=@{ram_free_mib=$budget.ram;commit_free_mib=$budget.commit}
 Require (Test-MineComePlayHeadroom $reading $budget.game) 'Unattended budget refused its boundary.'
 Require (!(Test-MineComePlayHeadroom $null $budget.game)) 'Unknown memory admitted.'
 $reading.ram_free_mib--
 Require (!(Test-MineComePlayHeadroom $reading $budget.game)) 'Unattended budget admitted low RAM.'
 $reading.ram_free_mib++;$reading.commit_free_mib--
 Require (!(Test-MineComePlayHeadroom $reading $budget.game)) 'Unattended budget admitted low commit.'
}
$sample=@{FreePhysicalMemory=8GB/1KB;FreeVirtualMemory=15GB/1KB}
Require (!(Get-MineComePlayMemory $false $sample).low) 'Enough headroom warned at startup.'
$sample.FreeVirtualMemory--
Require (Get-MineComePlayMemory $false $sample).low 'Missed low commit at startup.'
Require (!(Get-MineComePlayMemory $true $sample).low) 'Already open game counted twice.'
$sample.FreePhysicalMemory=1GB/1KB
Require (Get-MineComePlayMemory $true $sample).low 'Missed low physical memory.'
$sample.FreePhysicalMemory=4GB/1KB;$sample.FreeVirtualMemory=635MB/1KB
$low=Get-MineComePlayMemory $true $sample
Require ($low.low -and $low.commit_free_mib -eq 635 -and $low.ram_free_mib -eq 4096) 'Missed low launch headroom.'
Require ($null -eq (Get-MineComePlayMemory $true $null)) 'Missing memory data must remain optional.'
Require ($null -eq (Get-MineComePlayMemory $false @{})) 'Incomplete data must not change launch.'
$run='a'*32
$before=@{ram_free_mib=14336;commit_free_mib=21504};$after=@{ram_free_mib=7168;commit_free_mib=11264}
Require (Test-MineComePlayPreload $before $after) 'Sufficient memory refused parallel loading.'
Require (!(Test-MineComePlayPreload $null $after)) 'Missing initial memory admitted parallel load.'
Require (!(Test-MineComePlayPreload $before $null)) 'Missing current memory admitted parallel load.'
foreach($key in @('ram_free_mib','commit_free_mib')){
 foreach($reading in @($before,$after)){
  $reading[$key]--
  Require (!(Test-MineComePlayPreload $before $after)) "Low $key admitted parallel load."
  $reading[$key]++
 }
}
$room=@{ram_free_mib=12288;commit_free_mib=21504}
Require ((Test-MineComePlayPreparation $room $after) -and !(Test-MineComePlayPreload $room $after)) 'The build-only window started both games.'
Require (!(Test-MineComePlayPreparation $null $after)) 'Unknown memory admitted concurrent preparation.'
Require (!(Test-MineComePlayPreparation $room $null)) 'Missing live memory admitted preparation.'
foreach($key in @('ram_free_mib','commit_free_mib')){
 foreach($reading in @($room,$after)){
  $reading[$key]--
  Require (!(Test-MineComePlayPreparation $room $after)) 'Insufficient memory admitted offline preparation.'
  $reading[$key]++
 }
}
$dir=[IO.Directory]::CreateTempSubdirectory('minecome-play-check-').FullName
try{
 $signal=Join-Path $dir 'play-world.ready';$stop=Join-Path $dir 'session.stop'
 $deadline=[DateTimeOffset]::UtcNow.ToUnixTimeMilliseconds()+5000
 $value="MineComePlay1 $run $alive $alive"
 Require ((Get-MineComePlayLoadingMessage $dir) -match 'Preparing') 'First loading stage missing.'
 [IO.File]::WriteAllText((Join-Path $dir 'client.log'),'GAMEPLAY_CLIENT_PREPARED elapsed_ms=8900')
 Require ((Get-MineComePlayLoadingMessage $dir) -match 'resources') 'Java loading stage missing.'
 [IO.File]::WriteAllText((Join-Path $dir 'play-resources.ready'),$value)
 Require ((Get-MineComePlayLoadingMessage $dir) -match 'opening') 'World loading stage missing.'
 Wait-MineComePlayClientRelease $dir $run $alive $PID $thisStart 0
 [IO.File]::WriteAllText($signal,$value)
 Wait-MineComePlayClientRelease $dir $run $alive $PID $thisStart $deadline
 foreach($case in @('target','launcher','wrong','timeout','stop')){
  $end=$deadline;$time=$thisStart;$owner=$alive
  [IO.File]::WriteAllText($signal,$value)
  switch($case){
   'target' {$time--}
   'launcher' {$owner=$reused}
   'wrong' {[IO.File]::WriteAllText($signal,$value.Replace($run,('b'*32)))}
   'timeout' {$end=1L}
   'stop' {[IO.File]::WriteAllText($stop,'launcher cleanup')}
  }
  $refused=$false
  try{Wait-MineComePlayClientRelease $dir $run $owner $PID $time $end}catch{$refused=$true}
  Require $refused "Play release accepted $case."
 }
}finally{
 foreach($file in @('play-world.ready','client.log','play-resources.ready','session.stop')){[IO.File]::Delete((Join-Path $dir $file))}
 [IO.Directory]::Delete($dir,$false)
}
$armed='[MineComeHudInput] {"schema":1,"event":"input_armed","run":"'+$run+'","host_state":1,"guest_state":1}'+"`n"
Require ((Get-MineComePlayActivation $armed $run) -ceq 'active') 'Correct active session missed.'
Require (!$((Get-MineComePlayActivation $armed ('b'*32)))) 'Foreign arm reported as current.'
Require (!$((Get-MineComePlayActivation $armed.TrimEnd() $run))) 'Truncated record reported as current.'
Require (!$((Get-MineComePlayActivation ($armed.Replace('"guest_state":1','"guest_state":0')) $run))) 'Guest not ready.'
Require (!$((Get-MineComePlayActivation ($armed.Replace('"host_state":1','"host_state":"1"')) $run))) 'Malformed state reported as current.'
Require ((Get-MineComePlayActivation ($armed+$armed.Replace('input_armed','input_closed')) $run) -ceq 'closed') 'Ended session still reported ready.'
foreach($case in @(@(4,0,0,0,'focus'),@(6,1,1,1,'focus'),@(2,0,0,0,'overlay'),@(0,1,0,0,'release'),@(0,0,1,0,'release'),@(512,0,0,1,'release'),@(512,0,0,0,'mouse'),@(0,0,0,0,'sync'))){
 $record=@{schema=1;event='counters';run=$run;prearm_samples=1000;prearm_observation_age_ms=14;
   prearm_failures=$case[0];prearm_keys=$case[1];prearm_f8=$case[2];prearm_mouse_buttons=$case[3]}
 $line='[MineComeHudInput] '+($record|ConvertTo-Json -Compress)+"`n"
 Require ((Get-MineComePlayActivation $line $run) -ceq $case[4]) "Incorrect startup guidance for $($case[4])."
 Require (!$((Get-MineComePlayActivation ($line.Replace('age_ms":14','age_ms":914')) $run))) 'Stale readiness sample admitted.'
 Require ((Get-MineComePlayActivation ($line+$armed) $run) -ceq 'active') 'Prompt superseded valid activation.'
}
# A fresh process can replace an old ReShade log during resource loading.
# Start at the new pre-arm offset. Exercise split UTF-8, JSON, and CRLF
# writes through the same reader that prints Play's one-time status.
Require ((Get-MineComeSteamStatus @() 45 $true) -ceq 'stopped') 'Stale Steam state admitted after shutdown.'
Require ((Get-MineComeSteamStatus @(45) 0 $true) -ceq 'starting') 'Missing Steam owner admitted.'
Require ((Get-MineComeSteamStatus @(44) 45 $true) -ceq 'starting') 'Replaced Steam process admitted.'
Require ((Get-MineComeSteamStatus @(45) 45 $false) -ceq 'starting') 'Unready Steam client admitted.'
Require ((Get-MineComeSteamStatus @(44,45) 45 $true) -ceq 'ready') 'Ready Steam client rejected.'
$since=-1L
foreach($sample in @(
 @(500,'stopped',-1),@(1000,'starting',-1),@(1500,'ready',1500),
 @(2000,'starting',-1),@(2500,'ready',2500),@(4000,'ready',2500)
)){
 $since=Update-MineComeSteamWait $sample[1] $sample[0] $since
 Require ($since -eq $sample[2]) 'Intermittent Steam signals changed the stability window.'
}
$tempLog=[IO.Path]::GetTempFileName()
try{
 [IO.File]::WriteAllText($tempLog,'[Warning] License not verified - No SteamApps')
 $stamp=[IO.File]::GetLastWriteTimeUtc($tempLog)
 Require (Test-MineComeToolsSteamFailure $tempLog $stamp) 'A current Steam failure was missed.'
 Require (!(Test-MineComeToolsSteamFailure $tempLog $stamp.AddSeconds(1))) 'An older Steam failure stopped a new game.'
 [IO.File]::WriteAllText($tempLog,'[Error] [Steam] SteamApi_Init failed')
 Require (!(Test-MineComeToolsSteamFailure $tempLog $stamp.AddMinutes(-1))) 'A transient startup line ended the launch.'
 [IO.File]::WriteAllText($tempLog,('old log '*512))
 $oldLength=[IO.FileInfo]::new($tempLog).Length
 [IO.File]::WriteAllText($tempLog,$armed.Replace('input_armed','session_end'))
 $beforeArm=[IO.FileInfo]::new($tempLog).Length
 $watch=New-MineComePlayActivation $tempLog $run $beforeArm
 $data=[Text.Encoding]::UTF8.GetBytes(([string][char]0x2713+"`r`n"+$armed.Replace($run,('b'*32))+$armed.TrimEnd()+"`r`n"))
 $stream=[IO.FileStream]::new($tempLog,[IO.FileMode]::Append,[IO.FileAccess]::Write,[IO.FileShare]::ReadWrite)
 try{
  Require ($stream.Position -eq $beforeArm -and $oldLength -gt $beforeArm+$data.Length) 'Invalid log rollover fixture.'
  for($i=0;$i -lt $data.Length;$i++){
   $stream.WriteByte($data[$i]);$stream.Flush()
   $status=@(Update-MineComePlayActivation $watch 6>&1)
   if($i -lt $data.Length-1){
    Require (!$watch.Done -and !$watch.Last -and $status.Count -eq 0) 'Old, foreign or incomplete log line changed readiness.'
    if($data[$i] -eq 10){Require ($watch.Cursor -eq $stream.Position) 'Complete lines were not retired.'}
   }
  }
  Require ($watch.Done -and $watch.Last -ceq 'active' -and $watch.Cursor -eq $stream.Position -and
           $status.Count -eq 1 -and [string]$status[0] -like 'MineCome ready.*') 'One-byte writes lost automatic activation.'
  Require (@(Update-MineComePlayActivation $watch 6>&1).Count -eq 0) 'Repeated the activation message.'
 }finally{$stream.Dispose()}
 $watch=New-MineComePlayActivation $tempLog $run $beforeArm
 [IO.File]::WriteAllText($tempLog,'')
 Update-MineComePlayActivation $watch
 Require ($watch.Done -and !$watch.Last) 'Log truncation was not handled.'
}finally{[IO.File]::Delete($tempLog)}
$pose=[ordered]@{schema=1;player=@{x=120.;y=2040.;z=56.};camera=@{x=120.;y=2040.;z=57.6};forward=@{x=0.;y=1.;z=0.};up=@{x=0.;y=0.;z=1.};fov_raw=1.26;calibrated=$false}
function Log-Pose($Value){return "[12:00:00] [MineComePlayPose] $run begin`n[12:00:00] [MineComePose] $($Value|ConvertTo-Json -Depth 5 -Compress)`n[12:00:00] [MineComePlayPose] $run end true`n"}
$log=Log-Pose $pose
$loading="C_NewGameHelper::PrepareNewGame(), debug:Y, force level name:'trosecko'`r`n"
$graphics="C_NewGameHelper::FinishNewGame() - Graphics and script ready`n"
$started="Gameplay started`r`n[Test] Game claims it's ready`r`n"
Require (!(Test-MineComePlayLevelStarted ($loading+$log) $run)) 'Valid player pose during the loading screen was accepted.'
Require (!(Test-MineComePlayLevelStarted ($loading+$graphics+$log+$started) $run)) 'Later HUD readiness retroactively validated an earlier pose.'
Require (!(Test-MineComePlayLevelStarted ($started+$loading+$log) $run)) 'Previous level supplied readiness.'
Require (!(Test-MineComePlayLevelStarted ($loading+"[log] Gameplay started`n"+$log) $run)) 'Embedded message supplied readiness.'
Require (!(Test-MineComePlayLevelStarted ($loading+$started+$log) ('b'*32))) 'Another pose supplied readiness.'
Require (Test-MineComePlayLevelStarted ($loading+$graphics+$started+$log) $run) 'Post-load pose refused.'
Require (Test-MineComePlayLevelStarted $log $run) 'Already-open game without startup history refused.'
Require (Test-MineComePlayPoseReceipt $log $run) 'Fresh native player pose refused.'
Require (-not(Test-MineComePlayPoseReceipt $log ('b'*32))) 'An old/foreign readiness receipt was admitted.'
Require (-not(Test-MineComePlayPoseReceipt ($log.Replace('end true','end false')) $run)) 'Failed native pose call admitted.'
$old=$pose.player;$pose.player=$null;Require (-not(Test-MineComePlayPoseReceipt (Log-Pose $pose) $run)) 'Loading/menu camera without player admitted.';$pose.player=$old
$pose.player.x='120';Require (-not(Test-MineComePlayPoseReceipt (Log-Pose $pose) $run)) 'String coordinate admitted.';$pose.player.x=120.
$pose.forward.y=0.;Require (-not(Test-MineComePlayPoseReceipt (Log-Pose $pose) $run)) 'Uninitialized view admitted.';$pose.forward.y=1.
$pose.fov_raw=0.;Require (-not(Test-MineComePlayPoseReceipt (Log-Pose $pose) $run)) 'Uninitialized projection admitted.';$pose.fov_raw=1.26
$instance=[IO.Path]::GetFullPath((Join-Path $PSScriptRoot '../runtime/gameplay/play/instance'))
$context=[pscustomobject]@{GamePid=123;GameStartedUtc=[DateTime]::SpecifyKind([DateTime]'2026-11-09T12:00:00',[DateTimeKind]::Utc)}
$start=$context.GameStartedUtc.ToFileTimeUtc().ToString()
$utc=1798400000000L
Require ((Get-MineComePlayDeadline "123-$start-0" $context $utc) -eq 0) 'Sequential Play launch refused.'
Require ((Get-MineComePlayDeadline "123-$start-$($utc+240000)" $context $utc) -eq ($utc+240000)) 'Warm Play deadline lost.'
foreach($bad in @("124-$start-0","123-1-0","123-$start-$utc","123-$start-$($utc+240001)",'auto','')){
 $rejected=$false
 try{$null=Get-MineComePlayDeadline $bad $context $utc}catch{$rejected=$true}
 Require $rejected "Invalid Play launch admitted $bad."
}
$saved=[pscustomobject]@{schema=1;kind='minecome_gameplay_kcd_session_v1';run=$run;result='passed';failure=$null;normal_client_exit=$true;target_pid=123;target_start_filetime=$start;instance=$instance}
$play=[pscustomobject]@{schema=1;kind='minecome_play_saved_v1';run=$run;target_pid=123;target_start_filetime=$start;instance=$instance}
Require (Test-MineComePlaySavedProcess $saved $play $context $run $instance) 'Exact completed Play session refused.'
Require (-not(Test-MineComePlaySavedProcess $saved $null $context $run $instance)) 'A session not owned by Play permitted restart.'
$saved.result='failed';Require (-not(Test-MineComePlaySavedProcess $saved $play $context $run $instance)) 'Failed save permitted automatic quit.';$saved.result='passed'
$saved.normal_client_exit='true';Require (-not(Test-MineComePlaySavedProcess $saved $play $context $run $instance)) 'Malformed normal exit permitted automatic quit.';$saved.normal_client_exit=$true
$saved.target_start_filetime='133000000000000000';Require (-not(Test-MineComePlaySavedProcess $saved $play $context $run $instance)) 'Reused PID permitted automatic quit.';$saved.target_start_filetime=$start
$play.run='b'*32;Require (-not(Test-MineComePlaySavedProcess $saved $play $context $run $instance)) 'Foreign launcher receipt permitted automatic quit.';$play.run=$run
Require (-not(Test-MineComePlaySavedProcess $saved $play $context $run ($instance+'-other'))) 'Different saved world permitted automatic quit.'
Require (Test-MineComePlayReadOnlyRetry ([Exception]::new('Official tools request exceeded its absolute timeout'))) 'Loading HTTP timeout was not retryable.'
Require (Test-MineComePlayReadOnlyRetry ([Exception]::new('HTTP wrapper',[Net.Sockets.SocketException]::new(10061)))) 'Read-only connection refusal was not retryable.'
foreach($message in @('Captured tools process identity changed.','The captured tools process does not own the numeric loopback endpoint; no request sent.','Official tools response exceeded the bounded diagnostic size','Official tools returned HTTP 403; redirects are disabled')){
 Require (-not(Test-MineComePlayReadOnlyRetry ([Exception]::new($message)))) "Unrelated or identity failure became retryable: $message"
}
. (Join-Path $PSScriptRoot 'powershell7.ps1')
foreach($fps in 0,60,70,90){
 $args7=Get-MineComePowerShell7Arguments (Join-Path $PSScriptRoot 'Play-MineCome.ps1') @{MinecraftFps=$fps;PreflightOnly=$true}
 Require (($args7[-3..-1] -join ' ') -ceq "-MinecraftFps $fps -PreflightOnly:`$true") 'Windows PowerShell lost the Minecraft limit or preflight switch.'
}
foreach($name in @('Play-MineCome.ps1','PlayMineComeHelpers.ps1','Kcd2ToolsSteam.ps1','Start-Kcd2ToolsTest.ps1','Run-GameplayClient.ps1','Start-GameplaySession.ps1')){
 $tokens=$null;$errors=$null;[void][Management.Automation.Language.Parser]::ParseFile((Join-Path $PSScriptRoot $name),[ref]$tokens,[ref]$errors)
 Require ($errors.Count -eq 0) "PowerShell syntax failed: $name"
}
Write-Output 'PASS Play readiness identity, menu rejection, save ownership and restart preservation (isolated logs only, no games).'
