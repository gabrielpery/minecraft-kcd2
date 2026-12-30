#Requires -Version 7.3
# An interrupted launcher can leave its activation file behind. Archive only
# after matching closed-session evidence and rechecking that no owner remains.
function Read-MineComePlayArmEvidence([string]$Path,[long]$Maximum=1MB){
 $path=Resolve-MineComeGameplayPath $Path
 $item=Get-Item -LiteralPath $path -Force -ErrorAction Stop
 if($item.PSIsContainer -or $item.LinkType -or $item.Length -lt 1 -or $item.Length -gt $Maximum){throw "Invalid or linked Play evidence preserved at $path"}
 return [Text.UTF8Encoding]::new($false,$true).GetString([IO.File]::ReadAllBytes($path))
}
function Read-MineComePlayArmReceipt([string]$Path,[System.Collections.IDictionary]$Expected){
 $document=[Text.Json.JsonDocument]::Parse([string](Read-MineComePlayArmEvidence $Path))
 try{
  $record=$document.RootElement
  $seen=[Collections.Generic.HashSet[string]]::new([StringComparer]::OrdinalIgnoreCase)
  foreach($field in $record.EnumerateObject()){
   if(-not $seen.Add($field.Name)){throw "Duplicate Play evidence field in $Path"}
  }
  foreach($name in $Expected.Keys){
   $value=$Expected[$name];$field=$record.GetProperty($name)
   $valid=if($null -eq $value){$field.ValueKind -eq [Text.Json.JsonValueKind]::Null}
    elseif($value -is [bool]){$field.GetBoolean() -eq $value}
    elseif($value -is [string]){$field.GetString() -ceq $value}
    else{$field.GetInt64() -eq $value}
   if(-not $valid){throw "Play evidence field '$name' differs in $Path"}
  }
  return $record.Clone()
 }finally{$document.Dispose()}
}
function Get-MineComePlayArmProcesses {
 Get-Process -ErrorAction Stop | Select-Object Id,ProcessName
}
function Assert-MineComePlayArmClosed([int]$Target,[int]$Producer,[int]$Launcher=0,[switch]$InspectTarget){
 foreach($process in Get-MineComePlayArmProcesses){
  # Read-only planning may find the exact tools game still open. The
  # archive operation below never opts into this exception.
  if($InspectTarget -and $process.Id -eq $Target -and $process.ProcessName -ieq 'KingdomCome'){continue}
  if($process.ProcessName -ieq 'KingdomCome' -or $process.Id -in $Target,$Producer -or ($Launcher -and $process.Id -eq $Launcher)){
   throw 'The HUD activation file was preserved because KCD2 or a recorded process ID is still present.'
  }
 }
}
function Get-MineComeExpiredPlayArm([string]$InstanceDirectory,[string]$Level='trosecko',[switch]$InspectInterrupted){
 $profile=Get-MineComeGameplayProfile -Chat
 $bin=Get-MineComeGameplayToolsBin $profile
 $files=@(Get-MineComeGameplayArmFiles $bin)
 if($files.Count -eq 0){return $null}
 $arm=Resolve-MineComeGameplayPath (Join-Path $bin $profile.arm_config_relative_path)
 if($files.Count -ne 1 -or $files[0].FullName -ine $arm -or $files[0].Name -cne [IO.Path]::GetFileName($arm)){throw 'Unexpected or multiple HUD activation files were preserved.'}
 $text=Read-MineComePlayArmEvidence $arm 4096
 # Match the exact ordered UTF-8 bytes written by Start-GameplaySession.ps1.
 $pattern='\A\[HudStream\]\nSchema=3\nRun=([a-f0-9]{32})\nTargetPid=([1-9][0-9]{0,9})\nTargetStart=([1-9][0-9]{0,18})\nProducerPid=([1-9][0-9]{0,9})\nProducerStart=([1-9][0-9]{0,18})\nExpiresUtcMs=([1-9][0-9]{0,18})\n\z'
 if($text -cnotmatch $pattern){throw 'Unrecognized HUD activation file was preserved.'}
 $run=$Matches[1];$target=[int]$Matches[2];$targetStart=$Matches[3];$producer=[int]$Matches[4];$producerStart=$Matches[5];$expiry=[long]$Matches[6]
 $expiryTime=[DateTimeOffset]::FromUnixTimeMilliseconds($expiry)
 if($target -eq $producer -or [long]$targetStart -ge [long]$producerStart -or
    [DateTime]::FromFileTimeUtc([long]$producerStart) -ge $expiryTime.UtcDateTime){throw 'HUD activation process times differ. The file was preserved.'}
 $interrupted=$expiryTime -ge [DateTimeOffset]::UtcNow
 $launcher=0
 $evidence=Resolve-MineComeGameplayPath (Join-Path $script:mcGameplayRoot 'runtime/evidence') -InRuntime
 $dirs=@([IO.Directory]::EnumerateDirectories($evidence,"gameplay-kcd-*-$run",[IO.SearchOption]::TopDirectoryOnly))
 if($dirs.Count -ne 1 -or [IO.Path]::GetFileName($dirs[0]) -cnotmatch "^gameplay-kcd-[0-9]{8}-[0-9]{6}-$run$"){throw 'Unique owned session evidence is missing. The HUD activation was preserved.'}
 $directory=Resolve-MineComeGameplayPath $dirs[0] -InRuntime
 $saved=Read-MineComePlayArmEvidence (Join-Path $directory 'arm.ini') 4096
 if(-not [string]::Equals($saved,$text,[StringComparison]::Ordinal)){throw 'The installed HUD activation differs from its saved copy and was preserved.'}
 if(-not $InstanceDirectory){$InstanceDirectory=Join-Path $script:mcGameplayRoot 'runtime/gameplay/play/instance'}
 $instance=Resolve-MineComeGameplayPath $InstanceDirectory -InRuntime
 $null=Read-MineComePlayArmReceipt (Join-Path $instance 'minecome-play-world.json') @{schema=1;kind='minecome_play_world_v1';level=$Level}
 $world=Read-MineComePlayArmReceipt (Join-Path $instance 'saves/MineCome-Gameplay/minecome-world.json') @{schema=1;kind='minecome_gameplay_world_v1';save='MineCome-Gameplay'}
 $worldId=$world.GetProperty('world_id').GetString()
 if($worldId -cnotmatch '^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$'){throw 'Invalid persistent Play world identity.'}
 $stream=@{schema=3;session_kind='gameplay';run=$run;target_pid=$target;target_start_filetime=$targetStart;pid=$producer;producer_pid=$producer;producer_start_filetime=$producerStart;expires_utc_ms=$expiry;save='MineCome-Gameplay';source_kind='minecraft_vanilla_ui_stream_v1';frame_format=2;ui_input_protocol=6;ui_input_fixture=$false}
 $null=Read-MineComePlayArmReceipt (Join-Path $directory 'capture/stream-ready.json') $stream
 $null=Read-MineComePlayArmReceipt (Join-Path $directory 'capture/stream-result.json') ($stream+@{result='stopped';closed_published=$true;mapping_unmapped=$true;mapping_handle_closed=$true;mutex_handle_closed=$true})
 $session=Read-MineComePlayArmReceipt (Join-Path $directory 'gameplay-session.json') @{schema=1;kind='minecome_gameplay_session_v1';run=$run;world_id=$worldId;save='MineCome-Gameplay';persistent_world=$true;standalone=$false;world_blocks_enabled=$true;failure=$null;producer_failure=$null;normal_shutdown_requested=$true;input_cleanup_complete=$true;producer_finished=$true}
 if($interrupted){
  # Before the normal 24-hour expiry, require both halves of the Play
  # handshake and an explicit Java acknowledgement of launcher loss.
  $release=Read-MineComePlayArmEvidence (Join-Path $directory 'play-world.ready') 256
  $resources=Read-MineComePlayArmEvidence (Join-Path $directory 'play-resources.ready') 256
  if($release -cne $resources -or
     $release -cnotmatch "\AMineComePlay1 $run ([1-9][0-9]{0,9})-([1-9][0-9]{0,18}) $target-$targetStart\z"){
   throw 'The earlier Play handoff differs. Its HUD activation was preserved.'
  }
  $launcher=[int]$Matches[1]
  if($launcher -in $target,$producer -or [long]$Matches[2] -ge [long]$producerStart){
   throw 'The earlier Play launcher identity differs. Its HUD activation was preserved.'
  }
  $reason=$session.GetProperty('stop_reason').GetString()
  if($reason -cnotin 'play_cancelled','launcher_closed' -or $session.GetProperty('scripted_world').GetBoolean() -or
     !$session.GetProperty('controls_released').GetBoolean() -or
     $session.GetProperty('input_armed_seen').GetBoolean() -ne ($reason -ceq 'launcher_closed')){
   throw 'The previous session did not confirm a clean stop after launcher loss. Its HUD activation was preserved.'
  }
  $null=Read-MineComePlayArmReceipt (Join-Path $directory 'gameplay-stopping.json') @{schema=1;kind='minecome_gameplay_stopping_v1';run=$run;reason=$reason}
 }
 Assert-MineComePlayArmClosed $target $producer $launcher -InspectTarget:($InspectInterrupted -and $interrupted)
 # The helper writes its exit receipt after Java exits and both redirected
 # pipes drain. Only a relaunch which has already proved launcher loss can
 # wait for it. Read-only preflight and archival never wait or waive it.
 $exitPath=Resolve-MineComeGameplayPath (Join-Path $directory 'client-exit.json') -InRuntime
 if($InspectInterrupted -and $interrupted){
  $until=[Environment]::TickCount64+2000L
  while([Environment]::TickCount64 -lt $until -and
        (![IO.File]::Exists($exitPath) -or [IO.FileInfo]::new($exitPath).Length -eq 0)){
   Start-Sleep -Milliseconds 50
  }
 }
 $null=Read-MineComePlayArmReceipt $exitPath @{run=$run;exit_code=0}
 $archive=Resolve-MineComeGameplayPath (Join-Path $directory 'MineComeHudGameplayChat.expired.ini') -InRuntime
 if(Test-Path -LiteralPath $archive){throw 'HUD activation archive already exists. Both copies were preserved.'}
 $hash=[Convert]::ToHexString([Security.Cryptography.SHA256]::HashData([Text.Encoding]::UTF8.GetBytes($text))).ToLowerInvariant()
 return [pscustomobject]@{Run=$run;Path=$arm;Archive=$archive;Hash=$hash;Target=$target;TargetStart=$targetStart
  Producer=$producer;Launcher=$launcher;Interrupted=$interrupted}
}
function Move-MineComeExpiredPlayArm([string]$InstanceDirectory,[string]$Level='trosecko',[string]$ExpectedHash){
 # Recheck file ownership after launcher selection and acquisition of the Play mutex.
 $owned=Get-MineComeExpiredPlayArm $InstanceDirectory $Level
 if(-not $owned){return}
 if($ExpectedHash -and $owned.Hash -cne $ExpectedHash){throw 'HUD activation changed since preflight. It was preserved.'}
 Assert-MineComePlayArmClosed $owned.Target $owned.Producer $owned.Launcher
 $null=Resolve-MineComeGameplayPath $owned.Archive -InRuntime
 if((Get-MineComeGameplayHash $owned.Path) -cne $owned.Hash){throw 'HUD activation changed before archival. It was preserved.'}
 [IO.File]::Move($owned.Path,$owned.Archive)
 if((Get-MineComeGameplayHash $owned.Archive) -cne $owned.Hash){throw "HUD activation changed during archival. Inspect $($owned.Archive)"}
 return $owned.Archive
}
