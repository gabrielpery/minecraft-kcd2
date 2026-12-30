#Requires -Version 7.3
# Plan selection is read-only. Only Play archives a verified, closed activation.
. (Join-Path $PSScriptRoot 'GameplayHudProfile.ps1')
. (Join-Path $PSScriptRoot 'PlayMineComeArmRecovery.ps1')
# A PID alone cannot identify either side after the console closes.
function Test-MineComePlayProcessGone([int]$ProcessId,[long]$Started){
 try{$p=[Diagnostics.Process]::GetProcessById($ProcessId)}
 catch [ArgumentException]{return $true}
 try{
  if($p.HasExited){return $true}
  return $p.StartTime.ToUniversalTime().ToFileTimeUtc() -ne $Started
 }catch [InvalidOperationException]{return $true}
 finally{$p.Dispose()}
}
function Test-MineComePlayReleasing([string]$CommandLine){
 # Only wait on a Play guest that lost its launcher. Other clients
 # keep their normal conflict handling, including live checks.
 if($CommandLine -cnotmatch '(?:^|[\s"])-Dminecome\.gameplay=true(?:[\s"]|$)' -or
    $CommandLine -cmatch '(?:^|[\s"])-Dminecome\.gameplay(?:Fixture=|(?:Standalone|ScriptedWorld|[A-Za-z]+Check)=true)'){return $false}
 $ids=[regex]::Matches($CommandLine,'(?:^|[\s"])-Dminecome\.playLaunch=([1-9][0-9]{0,9})-([1-9][0-9]{0,18})(?=[\s"]|$)')
 if($ids.Count -ne 1){return $false}
 try{return Test-MineComePlayProcessGone ([int]$ids[0].Groups[1].Value) ([long]$ids[0].Groups[2].Value)}
 catch{return $false}
}
# The caller has already matched this checkout's running Fabric clients.
# Diagnose the conflict without printing arguments or operating the guest.
function Get-MineComePlayClientConflict([string[]]$CommandLines){
 if(!$CommandLines){return}
 $unknown='Another MineCome session is running. Wait for it to finish before starting Play.'
 if($CommandLines.Count -ne 1){return $unknown}
 $line=$CommandLines[0]
 if($line -cnotmatch '(?:^|[\s"])-Dminecome\.gameplay=true(?:[\s"]|$)'){return $unknown}
 if($line -cmatch '(?:^|[\s"])-Dminecome\.gameplay(?:Fixture=[a-z0-9_-]+|(?:ScriptedWorld|[A-Za-z]+Check)=true)(?:[\s"]|$)'){
  return 'An automated MineCome check is running. Wait for it to save and close before starting Play.'
 }
 if($line -cmatch '(?:^|[\s"])-Dminecome\.gameplayStandalone=true(?:[\s"]|$)'){
  return 'The standalone MineCome client is open. Save and close its Minecraft window before starting Play.'
 }
 return 'A Minecraft session is already running. Keep its Play terminal open and bring KCD2 to the front. Play starts automatically. F8 saves and stops an active session.'
}
# Observed local pressure levels, not requirements. A tools load can use
# about 11 GiB of commit before starting the guest. Never gate Play on
# telemetry, change the page file, or close any other application.
function Get-MineComePlayMemory([bool]$GameOpen,$Reading){
 try{
  if(!$PSBoundParameters.ContainsKey('Reading')){
   $Reading=Get-CimInstance -ClassName Win32_OperatingSystem -Property FreePhysicalMemory,FreeVirtualMemory -OperationTimeoutSec 2 -ErrorAction Stop
  }
  if($null -eq $Reading -or $null -eq $Reading.FreePhysicalMemory -or $null -eq $Reading.FreeVirtualMemory){return}
  # Values from Win32_OperatingSystem are in KiB.
  $ram=[long]$Reading.FreePhysicalMemory * 1KB
  $commit=[long]$Reading.FreeVirtualMemory * 1KB
  if($ram -lt 0 -or $commit -lt 0){return}
  $low=if($GameOpen){$ram -lt 2GB -or $commit -lt 4GB}
       else{$ram -lt 8GB -or $commit -lt 15GB}
  [pscustomobject]@{ram_free_mib=[math]::Floor($ram/1MB);commit_free_mib=[math]::Floor($commit/1MB);low=$low}
 }catch{return}
}
# Optional headroom check for unattended launches. When the guest
# cannot preload, KCD2 must finish loading and pass a second check before
# starting Java. Parallel loading has its own stricter gates below.
function Test-MineComePlayHeadroom($Reading,[bool]$GameOpen){
 if(!$Reading){return $false}
 if($GameOpen){return $Reading.ram_free_mib -ge 3072 -and $Reading.commit_free_mib -ge 6144}
 return $Reading.ram_free_mib -ge 12288 -and $Reading.commit_free_mib -ge 21504
}
function Write-MineComePlayMemoryWarning($Reading){
 if($Reading -and $Reading.low){
  Write-Warning ("Windows has {0:N1} GiB of RAM available and {1:N1} GiB of commit headroom. Running both games may stutter or run out of memory. Closing other large apps can help." -f ($Reading.ram_free_mib/1024),($Reading.commit_free_mib/1024))
 }
}

# Overlap only the hidden resource load. Keep sequential startup if either
# reading is missing or memory is tight. These checks never refuse Play.
function Test-MineComePlayPreload($Before,$Current){
 return [bool]($Before -and $Current -and $Before.ram_free_mib -ge 14336 -and $Before.commit_free_mib -ge 21504 -and
  $Current.ram_free_mib -ge 7168 -and $Current.commit_free_mib -ge 11264)
}
# With room for offline preparation but not parallel games, run the
# same Gradle task during the level load. Java still waits for the
# world signal and the second memory check. Never cache a launch plan.
function Test-MineComePlayPreparation($Before,$Current){
 return [bool]((Test-MineComePlayHeadroom $Before $false) -and $Current -and
  $Current.ram_free_mib -ge 7168 -and $Current.commit_free_mib -ge 11264)
}
function Get-MineComePlayDeadline([string]$Launch,$Context,[long]$NowMs){
 if($Launch -cnotmatch '^([1-9][0-9]{0,9})-([1-9][0-9]{0,18})-(0|[1-9][0-9]{12})$' -or
    $Matches[1] -cne [string]$Context.GamePid -or $Matches[2] -cne $Context.GameStartedUtc.ToFileTimeUtc().ToString()){
    throw 'KCD2 changed between Play and the session. The replacement was left untouched.'
 }
 $end=[long]$Matches[3]
 if($end -and ($end -le $NowMs -or $end-$NowMs -gt 240000)){throw 'Play world readiness deadline expired or out of bounds.'}
 return $end
}
function Publish-MineComePlayWorld([string]$Directory,[string]$Run,[string]$Owner,[int]$TargetPid,[string]$TargetStart){
 if($Run -cnotmatch '^[0-9a-f]{32}$' -or $Owner -cnotmatch '^[1-9][0-9]{0,9}-[1-9][0-9]{0,18}$' -or
    $TargetPid -lt 1 -or $TargetStart -cnotmatch '^[1-9][0-9]{0,18}$'){throw 'Invalid Play preload signal identity.'}
 $dir=Resolve-MineComeGameplayPath $Directory -InRuntime
 $bytes=[Text.Encoding]::ASCII.GetBytes("MineComePlay1 $Run $Owner $TargetPid-$TargetStart")
 $tmp=Join-Path $dir 'play-world.tmp'
 $file=[IO.FileStream]::new($tmp,[IO.FileMode]::CreateNew,[IO.FileAccess]::Write,[IO.FileShare]::None)
 try{$file.Write($bytes,0,$bytes.Length);$file.Flush($true)}finally{$file.Dispose()}
 [IO.File]::Move($tmp,(Join-Path $dir 'play-world.ready'),$false)
}
function Wait-MineComePlayClientRelease {
 param([string]$Directory,[string]$Run,[string]$Owner,[int]$TargetPid,[string]$TargetStart,[long]$DeadlineMs)
 if($Owner -cnotmatch '^([1-9][0-9]{0,9})-([1-9][0-9]{0,18})$'){throw 'Invalid Play launcher identity.'}
 $ownerId=[int]$Matches[1];$ownerTime=[long]$Matches[2]
 $signal=Join-Path $Directory 'play-world.ready'
 $stop=Join-Path $Directory 'session.stop'
 $expected="MineComePlay1 $Run $Owner $TargetPid-$TargetStart"
 while($true){
  if([IO.File]::Exists($stop) -or (Test-MineComePlayProcessGone $ownerId $ownerTime)){
   throw 'The Play terminal closed or stopped during setup. Minecraft was not started.'
  }
  if(Test-MineComePlayProcessGone $TargetPid ([long]$TargetStart)){throw 'KCD2 closed during setup. Minecraft was not started.'}
  if(!$DeadlineMs){return}
  if([DateTimeOffset]::UtcNow.ToUnixTimeMilliseconds() -ge $DeadlineMs){throw 'KCD2 did not finish loading before the Play deadline.'}
  if([IO.File]::Exists($signal)){
   $item=Get-Item -LiteralPath $signal -Force
   if(($item.Attributes -band [IO.FileAttributes]::ReparsePoint) -or $item.Length -ne $expected.Length -or
      [IO.File]::ReadAllText($signal) -cne $expected){throw 'Play release belongs to another session.'}
   return
  }
  Start-Sleep -Milliseconds 100
 }
}
# Diagnostic only. A tools window can begin closing while its PID is
# still visible and Windows has already stopped allowing identity queries.
# The caller supplies only bytes appended during this specific startup.
function Test-MineComePlayWindowClosed([string]$FreshLog){
 return $FreshLog -cmatch '(?m)^CSystem::Quit invoked from thread [0-9]+ \(main is [0-9]+\), reason: WM_CLOSE, exit code: 0\r?$'
}
function Get-MineComePlayLoadingMessage([string]$Directory){
 if([IO.File]::Exists((Join-Path $Directory 'play-resources.ready'))){return 'Minecraft is opening the world.'}
 $log=Join-Path $Directory 'client.log'
 if([IO.File]::Exists($log)){
  # A status hint only. Automatic activation still requires both native
  # and guest input receipts for this run.
  $line=Select-String -LiteralPath $log -SimpleMatch 'GAMEPLAY_CLIENT_PREPARED elapsed_ms=' -Quiet -ErrorAction SilentlyContinue
  if($line){return 'Minecraft is loading resources in the background.'}
 }
 return 'Preparing the Minecraft client.'
}
# In the supported tools build the player exists well before the load
# screen releases the HUD. In a fresh +map log, PrepareNewGame and even
# OnNewGamePrepared precede the engine's own "Gameplay started" line.
# Match the last transition before this exact pose. Leave an already-open
# world with no new-game history on its normal validated pose path.
function Test-MineComePlayLevelStarted([string]$Text,[string]$Run){
 if($Run -cnotmatch '^[a-f0-9]{32}$'){throw 'Invalid world readiness identity.'}
 $at=$Text.LastIndexOf("[MineComePlayPose] $Run begin",[StringComparison]::Ordinal)
 if($at -lt 0){return $false}
 $transitions=[regex]'(?m)^(?:C_NewGameHelper::(?:PrepareNewGame|OnNewGamePrepared|FinishNewGame)\(\)[^\r\n]*|Gameplay started)\r?$'
 $last=$null
 foreach($event in $transitions.Matches($Text,0)){
  if($event.Index -ge $at){break}
  $last=$event
 }
 return $null -eq $last -or $last.Value.TrimEnd() -ceq 'Gameplay started'
}
function Test-MineComePlayWorldOnce($Context){
 $nonce=[guid]::NewGuid().ToString('N');$offset=(Get-Item -LiteralPath $Context.GameLog).Length
 $command="#System.LogAlways('[MineComePlayPose] $nonce begin'); local ok=MineCome and type(MineCome.SamplePose)=='function' and MineCome.SamplePose(); System.LogAlways('[MineComePlayPose] $nonce end '..tostring(ok))"
 try{
  Invoke-MineComeProbeConsole $Context $command
  # One harmless log line flushes the preceding original pose receipt.
  Invoke-MineComeProbeConsole $Context ("#System.LogAlways('[MineComePlayFlush] $nonce')")
 }catch{
  if(-not(Test-MineComePlayReadOnlyRetry $_)){throw}
  Assert-MineComeProbeContext $Context
  return $false
 }
 $poseDeadline=[DateTime]::UtcNow.AddSeconds(1)
 do{
  if(Test-MineComePlayPoseReceipt (Read-MineComeProbeLog $Context $offset) $nonce){
   # The active KCD log is recreated on boot. Read a bounded window
   # only when a fresh, well-formed pose has actually arrived.
   $history=Read-MineComeProbeLog $Context ([math]::Max(0L,$offset-4MB))
   return Test-MineComePlayLevelStarted $history $nonce
  }
  Start-Sleep -Milliseconds 50
 }while([DateTime]::UtcNow -lt $poseDeadline)
 return $false
}
# Display-only status from this session's native receipts. This watcher has
# no input or activation rights and is discarded as soon as Play is active.
function Get-MineComePlayActivation([string]$Text,[string]$Run){
 if($Run -cnotmatch '^[a-f0-9]{32}$'){return}
 $state=$null
 foreach($line in [regex]::Matches($Text,'\[MineComeHudInput\] (\{[^\r\n]{1,4096}\})\r?\n')){
  try{
   $r=$line.Groups[1].Value | ConvertFrom-Json -AsHashtable -Depth 5 -ErrorAction Stop
   if($r['schema'] -isnot [long] -or $r['schema'] -ne 1 -or $r['run'] -cne $Run){continue}
   if($r['event'] -cin 'input_closed','input_final','session_end'){return 'closed'}
   if($r['event'] -ceq 'input_armed' -and $r['host_state'] -is [long] -and $r['host_state'] -eq 1 -and
      $r['guest_state'] -is [long] -and $r['guest_state'] -eq 1){$state='active';continue}
   if($state -eq 'active' -or $r['event'] -cne 'counters' -or $r['prearm_samples'] -lt 1 -or
      $r['prearm_observation_age_ms'] -isnot [long] -or $r['prearm_observation_age_ms'] -lt 0 -or
     $r['prearm_observation_age_ms'] -gt 500){continue}
   $failures=[long]$r['prearm_failures']
   $state=if($failures -band 4){'focus'}
    elseif($failures -band 2){'overlay'}
    elseif($r['prearm_f8'] -or $r['prearm_keys'] -or $r['prearm_mouse_buttons']){'release'}
    elseif($failures -band 512){'mouse'}
    else{'sync'}
  }catch{continue}
 }
 return $state
}
function New-MineComePlayActivation([string]$GameLog,[string]$Run,[long]$Offset){
 return [pscustomobject]@{GameLog=$GameLog;Run=$Run;Cursor=$Offset;Length=$Offset;Last='';Done=$false;Next=0L}
}
function Update-MineComePlayActivation($Watch){
 if($Watch.Done){return}
 $Watch.Next=[Environment]::TickCount64+400
 try{
  $length=[IO.FileInfo]::new($Watch.GameLog).Length
  if($length -eq $Watch.Length){return}
  if($length -lt $Watch.Length -or $length-$Watch.Cursor -gt 1MB){$Watch.Done=$true;return}
  # Only reread the unfinished line. Work in raw bytes so a split UTF-8
  # character or CRLF never moves the next read beyond the receipt.
  $bytes=[byte[]]::new([int]($length-$Watch.Cursor))
  $file=[IO.FileStream]::new($Watch.GameLog,[IO.FileMode]::Open,[IO.FileAccess]::Read,([IO.FileShare]::ReadWrite -bor [IO.FileShare]::Delete))
  try{
   $file.Position=$Watch.Cursor
   $file.ReadExactly($bytes,0,$bytes.Length)
  }finally{$file.Dispose()}
  $Watch.Length=$length
  $count=1+[array]::LastIndexOf($bytes,[byte]10)
  if(!$count){return}
  $Watch.Cursor+=$count
  $state=Get-MineComePlayActivation ([Text.Encoding]::UTF8.GetString($bytes,0,$count)) $Watch.Run
  if(!$state -or $Watch.Last -eq $state){return}
  $Watch.Last=$state
  switch($state){
   'closed' {$Watch.Done=$true}
   'active' {$Watch.Done=$true;Write-Host 'MineCome ready. Controls are active. F8 saves and stops.'}
   'focus' {Write-Host 'Waiting for KCD2 to be in front. No start key is needed.'}
   'overlay' {Write-Host 'Close the ReShade overlay to finish starting MineCome.'}
   'release' {Write-Host 'Release the keys and mouse buttons. MineCome starts automatically.'}
   'mouse' {Write-Host 'Waiting for the KCD2 mouse to be available.'}
   'sync' {Write-Host 'Waiting for the Minecraft HUD and KCD2 controls to be ready.'}
  }
 }catch [IO.IOException]{}catch{$Watch.Done=$true}
}
function Get-MineComePlayPlan([string]$BundleDirectory,[string]$InstanceDirectory,[string]$Level='trosecko',[switch]$InspectInterrupted){
 $profile=Get-MineComeGameplayProfile -Chat;$bin=Get-MineComeGameplayToolsBin $profile
 $expiredArm=Get-MineComeExpiredPlayArm $InstanceDirectory $Level -InspectInterrupted:$InspectInterrupted
 $hash=Get-MineComeGameplayHash (Get-MineComeGameplayProfilePath -Chat)
 $candidates=@()
 if($BundleDirectory){$candidates=@(Resolve-MineComeGameplayPath $BundleDirectory -InRuntime)}
 else{
  $candidates=@(Get-ChildItem -LiteralPath (Join-Path $script:mcGameplayRoot 'runtime') -Directory -Filter 'hud*' | Sort-Object LastWriteTimeUtc -Descending | ForEach-Object {$_.FullName})
 }
 foreach($candidate in $candidates){
  $receiptPath=Join-Path $candidate 'installed.json';$restored=Test-Path -LiteralPath (Join-Path $candidate 'restored.json')
  if($restored){continue}
  if(-not(Test-Path -LiteralPath $receiptPath)){continue}
  $receipt=Read-MineComeGameplayJson $receiptPath
  if(-not $receipt.PSObject.Properties['profile_sha256'] -or $receipt.profile_sha256 -cne $hash){continue}
  # A matching claimed current deployment must validate completely; never skip
  # a damaged receipt or foreign installed file and silently replace it.
  $installed=Get-MineComeGameplayInstallation -BundleDirectory $candidate -RequireUnarmed:($null -eq $expiredArm) -Chat
  return [pscustomobject]@{Bundle=$candidate;Installed=$true;Profile=$profile;ToolsBin=$bin;ToolsExe=$installed.ToolsExe;ExpiredArm=$expiredArm}
 }
 if($BundleDirectory -and -not(Test-Path -LiteralPath (Join-Path $BundleDirectory 'restored.json'))){
  $bundle=Resolve-MineComeGameplayPath $BundleDirectory -InRuntime
  if(Test-Path -LiteralPath $bundle){$null=Assert-MineComeGameplayBundle $bundle $profile}
 }else{
  $bundle=Join-Path $script:mcGameplayRoot ('runtime/hud-play-'+[DateTime]::UtcNow.ToString('yyyyMMdd-HHmmss')+'-'+[guid]::NewGuid().ToString('N'))
 }
 # Verify the exact reversible base deployment before offering installation.
 $previous=Join-Path $script:mcGameplayRoot $profile.previous_bundle
 if((Get-MineComeGameplayHash (Join-Path $previous 'bundle.json')) -cne $profile.previous_manifest_sha256 -or
    (Get-MineComeGameplayHash (Join-Path $previous 'installed.json')) -cne $profile.previous_receipt_sha256){throw 'The recorded base HUD installation changed; its files are preserved.'}
 $old=Read-MineComeGameplayJson (Join-Path $previous 'bundle.json');Assert-MineComeGameplayRecords $old.files
 if(-not $expiredArm){Assert-MineComeGameplayNoArms $bin}
 foreach($record in $old.files){Assert-MineComeGameplayFile (Join-Path $bin $record.path) $record}
 $buildPath=Join-Path $script:mcGameplayRoot $profile.build_receipt
 if((Get-MineComeGameplayHash $buildPath) -cne $profile.build_receipt_sha256){throw 'The recorded gameplay build changed.'}
 $build=Read-MineComeGameplayJson $buildPath
 foreach($record in $profile.files){
  $source=if($record.path -ceq 'dxgi.dll'){$build.output}elseif($record.path -ceq 'minecome-hud/addons/MineComeHudCompositor.addon64'){Join-Path $script:mcGameplayRoot $profile.addon_source}elseif($record.path -ceq 'minecome-hud/shaders/MineComeHud.fx' -and $profile.PSObject.Properties['shader_source']){Join-Path $script:mcGameplayRoot $profile.shader_source}else{Join-Path $previous $record.path}
  Assert-MineComeGameplayFile $source $record
 }
 return [pscustomobject]@{Bundle=$bundle;Installed=$false;Profile=$profile;ToolsBin=$bin;ToolsExe=(Join-Path $bin 'KingdomCome.exe');ExpiredArm=$expiredArm}
}
function Test-MineComePlayPoseReceipt([string]$Text,[string]$Run){
 if($Run -cnotmatch '^[a-f0-9]{32}$'){throw 'Invalid world readiness identity.'}
 $pattern='\[MineComePlayPose\] '+$Run+' begin\r?\n[^\r\n]*\[MineComePose\] (\{[^\r\n]*\})\r?\n[^\r\n]*\[MineComePlayPose\] '+$Run+' end true(?:\r?\n|$)'
 $match=[regex]::Match($Text,$pattern);if(-not $match.Success){return $false}
 try{
  $pose=$match.Groups[1].Value|ConvertFrom-Json -Depth 5
  if($pose.schema -ne 1 -or $null -eq $pose.player -or $pose.fov_raw -isnot [ValueType] -or
     -not[double]::IsFinite([double]$pose.fov_raw) -or $pose.fov_raw -le 0 -or $pose.fov_raw -ge [Math]::PI){return $false}
  foreach($name in @('player','camera','forward','up')){foreach($axis in @('x','y','z')){
   $value=$pose.$name.$axis
   if($value -isnot [ValueType] -or $value -is [bool] -or -not[double]::IsFinite([double]$value)){return $false}
  }}
  $length=[Math]::Sqrt($pose.forward.x*$pose.forward.x+$pose.forward.y*$pose.forward.y+$pose.forward.z*$pose.forward.z)
  return $length -gt .9 -and $length -lt 1.1
 }catch{return $false}
}
function Test-MineComePlaySavedProcess($Verification,$PlayReceipt,$Context,[string]$Run,[string]$Instance){
 try{
  return $Verification.schema -eq 1 -and $Verification.kind -ceq 'minecome_gameplay_kcd_session_v1' -and
   $Verification.run -ceq $Run -and $Verification.result -ceq 'passed' -and $null -eq $Verification.failure -and
   $Verification.normal_client_exit -is [bool] -and $Verification.normal_client_exit -eq $true -and
   $Verification.target_pid -eq $Context.GamePid -and
   $Verification.target_start_filetime -ceq $Context.GameStartedUtc.ToFileTimeUtc().ToString() -and
   [IO.Path]::GetFullPath($Verification.instance) -ieq $Instance -and
   $PlayReceipt.schema -eq 1 -and $PlayReceipt.kind -ceq 'minecome_play_saved_v1' -and
   $PlayReceipt.run -ceq $Run -and $PlayReceipt.target_pid -eq $Context.GamePid -and
   $PlayReceipt.target_start_filetime -ceq $Context.GameStartedUtc.ToFileTimeUtc().ToString() -and
   [IO.Path]::GetFullPath($PlayReceipt.instance) -ieq $Instance
 }catch{return $false}
}
function Test-MineComePlayReadOnlyRetry($Failure){
 # Only use for the read-only binding/pose stage. Never wrap installation,
 # gameplay, normal quit, or another mutating operation with this retry policy.
 $errorException=if($Failure -is [Management.Automation.ErrorRecord]){$Failure.Exception}else{$Failure}
 while($errorException){
  if($errorException.Message -ceq 'Official tools request exceeded its absolute timeout' -or
     $errorException.Message -ceq 'Official tools Console ExecuteString binding is not ready' -or
     $errorException -is [OperationCanceledException]){return $true}
  if($errorException -is [Net.Sockets.SocketException] -and $errorException.SocketErrorCode -in @(
    [Net.Sockets.SocketError]::ConnectionRefused,[Net.Sockets.SocketError]::ConnectionReset,[Net.Sockets.SocketError]::ConnectionAborted,[Net.Sockets.SocketError]::TimedOut)){return $true}
  $errorException=$errorException.InnerException
 }
 return $false
}
