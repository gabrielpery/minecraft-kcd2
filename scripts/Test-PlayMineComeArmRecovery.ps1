#Requires -Version 7.3
# Run recovery against a separate fake installation and synthetic Play world.
$ErrorActionPreference='Stop';Set-StrictMode -Version Latest
. (Join-Path $PSScriptRoot 'PlayMineComeHelpers.ps1')
$fixtureParent=Resolve-MineComeGameplayPath (Join-Path $script:mcGameplayRoot 'runtime/evidence') -InRuntime
$fixtureName='play-arm-test-'+[guid]::NewGuid().ToString('N')
$fixture=Join-Path $fixtureParent $fixtureName
$script:mcGameplayRoot=$fixture
$binPath=Join-Path $fixture 'test-game'
$addonPath=Join-Path $binPath 'minecome-hud/addons'
$instance=Join-Path $fixture 'runtime/gameplay/play/instance'
$world=Join-Path $instance 'saves/MineCome-Gameplay'
$run='a'*32
$dir=Join-Path $fixture "runtime/evidence/gameplay-kcd-20260101-111111-$run"
$capture=Join-Path $dir 'capture'
$arm=Join-Path $addonPath 'MineComeHudGameplayChat.ini'
$copy=Join-Path $dir 'arm.ini'
$archive=Join-Path $dir 'MineComeHudGameplayChat.expired.ini'
$readyPath=Join-Path $capture 'stream-ready.json'
$resultPath=Join-Path $capture 'stream-result.json'
$exitPath=Join-Path $dir 'client-exit.json'
$sessionPath=Join-Path $dir 'gameplay-session.json'
$worldId=[guid]::NewGuid().ToString()
$expiry=[DateTimeOffset]::UtcNow.AddHours(-1).ToUnixTimeMilliseconds()
$targetStart=[DateTime]::UtcNow.AddHours(-3).ToFileTimeUtc().ToString()
$producerStart=[DateTime]::UtcNow.AddHours(-2).ToFileTimeUtc().ToString()
$text=@('[HudStream]','Schema=3',"Run=$run",'TargetPid=123',"TargetStart=$targetStart",'ProducerPid=456',"ProducerStart=$producerStart","ExpiresUtcMs=$expiry",'') -join [char]10
$stream=@{schema=3;session_kind='gameplay';run=$run;target_pid=123;target_start_filetime=$targetStart;pid=456;producer_pid=456;producer_start_filetime=$producerStart;expires_utc_ms=$expiry;save='MineCome-Gameplay';source_kind='minecraft_vanilla_ui_stream_v1';frame_format=2;ui_input_protocol=6;ui_input_fixture=$false}
$session=@{schema=1;kind='minecome_gameplay_session_v1';run=$run;world_id=$worldId;save='MineCome-Gameplay';persistent_world=$true;standalone=$false;world_blocks_enabled=$true;failure=$null;producer_failure=$null;normal_shutdown_requested=$true;input_cleanup_complete=$true;producer_finished=$true}
$script:processList=@()
function Get-MineComeGameplayProfile([switch]$Chat){if(-not $Chat){throw 'Expected chat profile.'};[pscustomobject]@{arm_config_relative_path='minecome-hud/addons/MineComeHudGameplayChat.ini'}}
function Get-MineComeGameplayToolsBin($Profile){return $binPath}
function Get-MineComePlayArmProcesses {return $script:processList}
function Write-Receipt([string]$Path,$Data){[IO.File]::WriteAllText($Path,($Data|ConvertTo-Json -Compress))}
function Assert-Preserved([string]$Reason,[string]$Hash){
 $before=Get-MineComeGameplayHash $arm
 $rejected=$false
 try{$null=Move-MineComeExpiredPlayArm $instance 'trosecko' $Hash}catch{$rejected=$true}
 if(-not $rejected -or -not [IO.File]::Exists($arm) -or (Get-MineComeGameplayHash $arm) -cne $before){throw "Recovery did not preserve $Reason"}
}
try{
 foreach($path in @($addonPath,$world,$capture)){[void][IO.Directory]::CreateDirectory($path)}
 if($null -ne (Get-MineComeExpiredPlayArm)){throw 'Unexpected recovery when unarmed.'}
 [IO.File]::WriteAllText($arm,$text);[IO.File]::WriteAllText($copy,$text)
 Write-Receipt (Join-Path $instance 'minecome-play-world.json') @{schema=1;kind='minecome_play_world_v1';level='trosecko'}
 Write-Receipt (Join-Path $world 'minecome-world.json') @{schema=1;kind='minecome_gameplay_world_v1';save='MineCome-Gameplay';world_id=$worldId}
 Write-Receipt $readyPath $stream
 Write-Receipt $resultPath ($stream+@{result='stopped';closed_published=$true;mapping_unmapped=$true;mapping_handle_closed=$true;mutex_handle_closed=$true})
 Write-Receipt $sessionPath $session
 Assert-Preserved 'missing exit evidence'
 Write-Receipt $exitPath @{run=$run;exit_code=1}
 Assert-Preserved 'failed Java exit'
 Write-Receipt $exitPath @{run=$run;exit_code=0}
 $plan=Get-MineComeExpiredPlayArm
 if($plan.Run -cne $run -or $plan.Hash -cne (Get-MineComeGameplayHash $arm) -or [IO.File]::Exists($archive)){throw 'Read-only recovery plan differs.'}
 foreach($p in @(@{Id=123;ProcessName='other'},@{Id=456;ProcessName='other'},@{Id=789;ProcessName='KingdomCome'})){
  $script:processList=@($p);Assert-Preserved 'live or recycled process'
 }
 $script:processList=@()
 Assert-Preserved 'different preflight hash' ('f'*64)
 [IO.File]::WriteAllText($copy,$text+' ')
 Assert-Preserved 'altered ownership copy'
 [IO.File]::WriteAllText($copy,$text)
 [IO.File]::WriteAllText($arm,$text+' ')
 Assert-Preserved 'altered installed arm'
 [IO.File]::WriteAllText($arm,$text)
 $future=[DateTimeOffset]::UtcNow.AddHours(1).ToUnixTimeMilliseconds()
 foreach($path in @($arm,$copy,$readyPath,$resultPath)){
  [IO.File]::WriteAllText($path,[IO.File]::ReadAllText($path).Replace([string]$expiry,[string]$future))
 }
 Assert-Preserved 'unexpired arm'
 # A closed terminal can leave an activation with most of its 24 hours
 # remaining. Require complete, matching Play, Java and producer receipts.
 $launcherStart=[DateTime]::UtcNow.AddHours(-4).ToFileTimeUtc().ToString()
 $release="MineComePlay1 $run 789-$launcherStart 123-$targetStart"
 $worldRelease=Join-Path $dir 'play-world.ready'
 $readyRelease=Join-Path $dir 'play-resources.ready'
 $notice=Join-Path $dir 'gameplay-stopping.json'
 $interrupted=$session+@{scripted_world=$false;input_armed_seen=$true;controls_released=$true;stop_reason='launcher_closed'}
 $closing=@{schema=1;kind='minecome_gameplay_stopping_v1';run=$run;reason='launcher_closed'}
 Write-Receipt $sessionPath $interrupted
 [IO.File]::WriteAllText($worldRelease,$release)
 [IO.File]::WriteAllText($readyRelease,$release)
 Assert-Preserved 'interruption with missing stop notice'
 Write-Receipt $notice $closing
 $reopen=Get-MineComeExpiredPlayArm $instance 'trosecko'
 if(!$reopen.Interrupted -or $reopen.Launcher -ne 789 -or $reopen.TargetStart -cne $targetStart){throw 'Wrong interrupted Play identity.'}
 [IO.File]::WriteAllText($readyRelease,$release+' ')
 Assert-Preserved 'mismatched handoff'
 foreach($malformed in @($release.Replace($launcherStart,$producerStart),$release.Replace('789-','456-'),$release.Replace('123-','124-'))){
  foreach($path in @($worldRelease,$readyRelease)){[IO.File]::WriteAllText($path,$malformed)}
  Assert-Preserved 'wrong launcher, producer or target identity'
 }
 foreach($path in @($worldRelease,$readyRelease)){[IO.File]::WriteAllText($path,$release)}
 foreach($field in 'controls_released','input_armed_seen','scripted_world'){
  $bad=$interrupted.Clone();$bad[$field]=!$bad[$field];Write-Receipt $sessionPath $bad
  Assert-Preserved "interrupted Play with wrong $field"
 }
 Write-Receipt $sessionPath $interrupted
 foreach($p in @(@{Id=789;ProcessName='pwsh'},@{Id=456;ProcessName='java'},@{Id=121;ProcessName='KingdomCome'},@{Id=123;ProcessName='other'})){
  $script:processList=@($p);Assert-Preserved 'live launcher, client or other game'
  $blocked=$false
  try{$null=Get-MineComeExpiredPlayArm $instance 'trosecko' -InspectInterrupted}catch{$blocked=$true}
  if(!$blocked){throw 'Inspection accepted an unrelated or live owner.'}
 }
 $script:processList=@(@{Id=123;ProcessName='KingdomCome'})
 # Reproduce a second Play launch in the gap after Java exits but before
 # the helper has written the final receipt. Never accept an empty file.
 [IO.File]::WriteAllText($exitPath,'')
 Assert-Preserved 'incomplete helper exit'
 $started=[Threading.ManualResetEventSlim]::new($false)
 $job=Start-ThreadJob -ArgumentList $exitPath,$run,$started -ScriptBlock {
  param($file,$id,$signal)
  $signal.Set()
  Start-Sleep -Milliseconds 300
  [IO.File]::WriteAllText($file,(@{run=$id;exit_code=0}|ConvertTo-Json -Compress))
 }
 try{
  if(!$started.Wait(10000)){throw 'Delayed exit writer did not start.'}
  $waiting=Get-MineComeExpiredPlayArm $instance 'trosecko' -InspectInterrupted
  $null=Receive-Job -Job $job -Wait -ErrorAction Stop
 }finally{
  Remove-Job -Job $job -Force;$started.Dispose()
 }
 if($waiting.Hash -cne $reopen.Hash){throw 'Live game inspection lost the earlier activation.'}
 Assert-Preserved 'matching KCD2 still in use' $waiting.Hash
 $script:processList=@()
 $closing.reason='play_cancelled';Write-Receipt $notice $closing
 Assert-Preserved 'inconsistent stop reason'
 $interrupted.stop_reason='play_cancelled';$interrupted.input_armed_seen=$false;Write-Receipt $sessionPath $interrupted
 $recovered=Move-MineComeExpiredPlayArm $instance 'trosecko' $waiting.Hash
 if($recovered -cne $archive -or [IO.File]::Exists($arm) -or (Get-MineComeGameplayHash $archive) -cne $waiting.Hash){throw 'Cancelled activation archive differs.'}
 [IO.File]::Move($recovered,$arm)
 Write-Receipt $sessionPath $session
 foreach($path in @($arm,$copy,$readyPath,$resultPath)){
  [IO.File]::WriteAllText($path,[IO.File]::ReadAllText($path).Replace([string]$future,[string]$expiry))
 }
 $stream.producer_pid=457;Write-Receipt $readyPath $stream
 Assert-Preserved 'foreign stream producer'
 $stream.producer_pid=456;Write-Receipt $readyPath $stream
 $session.world_id=[guid]::NewGuid().ToString();Write-Receipt $sessionPath $session
 Assert-Preserved 'different persistent world'
 $session.world_id=$worldId;Write-Receipt $sessionPath $session
 [IO.File]::WriteAllText($exitPath,'{"exit_code":1,"exit_code":0,"run":"'+$run+'"}')
 Assert-Preserved 'duplicate exit data'
 Write-Receipt $exitPath @{run=$run;exit_code=0}
 [IO.File]::WriteAllText($archive,'already here')
 Assert-Preserved 'pre-existing archive'
 if([IO.File]::ReadAllText($archive) -cne 'already here'){throw 'Pre-existing archive was changed.'}
 [IO.File]::Delete($archive)
 $extra=Join-Path $addonPath 'unknown.ini'
 [IO.File]::WriteAllText($extra,'unknown');Assert-Preserved 'unrelated additional arm';[IO.File]::Delete($extra)
 $other=Join-Path $dir 'second-arm.ini'
 $null=New-Item -Path $other -ItemType HardLink -Target $copy
 Assert-Preserved 'hard-linked ownership evidence'
 [IO.File]::Delete($other)
 $dest=Move-MineComeExpiredPlayArm $instance 'trosecko' $plan.Hash
 if($dest -cne $archive -or [IO.File]::Exists($arm) -or [IO.File]::ReadAllText($archive) -cne $text -or [IO.File]::ReadAllText($copy) -cne $text){throw 'Exact archive or saved evidence differs.'}
 if($null -ne (Move-MineComeExpiredPlayArm)){throw 'Repeated recovery changed an unarmed install.'}
 Assert-MineComeGameplayNoArms $binPath
 Write-Output 'PASS Play interrupted and expired activation archival, evidence ownership, stale PID, unlinked paths, preflight and preservation cases.'
}finally{
 $resolved=Resolve-MineComeGameplayPath $fixture
 if([IO.Path]::GetDirectoryName($resolved) -ine $fixtureParent -or [IO.Path]::GetFileName($resolved) -cne $fixtureName){throw 'Unexpected test directory.'}
 if([IO.Directory]::Exists($resolved)){Remove-Item -LiteralPath $resolved -Recurse -Force}
}
