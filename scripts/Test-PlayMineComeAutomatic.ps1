# Exercise the normal launcher without a countdown, virtual keys or desktop
# capture. The only writable instance is a disposable automatic-launch check.
[CmdletBinding()]
param([switch]$LaunchTestWorld,[string]$FirstEvidenceDirectory,[switch]$KeepTestWorld,
 [ValidateRange(0,5)][int]$FocusCycles=0)
. (Join-Path $PSScriptRoot 'powershell7.ps1')
if($PSVersionTable.PSVersion.Major -lt 7){
 $code=Invoke-MineComePowerShell7 -ScriptPath $PSCommandPath -BoundParameters $PSBoundParameters
 if($code -ne 0){throw "Automatic launch check failed: $code"}
 return
}
$ErrorActionPreference='Stop'; Set-StrictMode -Version Latest
if($FocusCycles -and $FirstEvidenceDirectory){throw 'Focus checks need a new disposable instance.'}
$resumedAt=$null
. (Join-Path $PSScriptRoot 'PlayMineComeHelpers.ps1')
. (Join-Path $PSScriptRoot 'KcdToolsProbeHelpers.ps1')
. (Join-Path $PSScriptRoot 'Kcd2ToolsSteam.ps1')
$root=Split-Path -Parent $PSScriptRoot
$evidence=Join-Path $root 'runtime/evidence'
if($FirstEvidenceDirectory){
 $first=Resolve-MineComeGameplayPath $FirstEvidenceDirectory -InRuntime
 $previous=Read-MineComeGameplayJson (Join-Path $first 'play-launch.json')
 $name=Split-Path -Leaf $previous.instance
 if($name -cnotmatch '^auto-play-[0-9a-f]{32}$' -or $previous.level -cne 'trosecko' -or
    $previous.instance -ine (Join-Path $root "runtime/gameplay/$name")){
  throw 'Only an earlier disposable automatic check can be resumed.'
 }
 $proof=Read-MineComeGameplayJson (Join-Path $first 'play-automatic-verification.json')
 if($proof.kind -cne 'minecome_automatic_launch_verification_v1' -or $proof.result -cne 'passed' -or
    $proof.launch.run -cne $previous.run -or $proof.launch.evidence_sha256.'play-launch.json' -ine (Get-MineComeGameplayHash (Join-Path $first 'play-launch.json'))){
  throw 'First automatic launch proof missing or changed.'
 }
}else{$name='auto-play-'+[guid]::NewGuid().ToString('N')}
$relative="runtime/gameplay/$name"
$instance=Resolve-MineComeGameplayPath (Join-Path $root $relative) -InRuntime
if((Test-Path -LiteralPath $instance) -ne [bool]$FirstEvidenceDirectory){throw 'Unexpected test instance state.'}
$plan=Get-MineComePlayPlan '' $instance
if(!$plan.Installed -or $plan.ExpiredArm){throw 'This check requires the installed Play profile and an unused input channel.'}
if(Get-Process KingdomCome -ErrorAction SilentlyContinue){throw 'Existing KCD2 preserved. This test needs a fresh tools process.'}
$memory=Get-MineComePlayMemory $false
$room=Test-MineComePlayHeadroom $memory $false
$steamStatus=Get-MineComeSteamClient
if(!$LaunchTestWorld){
 [pscustomobject]@{installed=$true;fresh_process=$true;launch_headroom=$room;steam_client=$steamStatus;current_memory=$memory;resuming=[bool]$FirstEvidenceDirectory;game_launched=$false}
 return
}
if(!$room){throw 'Waiting for 12 GiB available RAM and 21 GiB commit headroom before the live check.'}
if($steamStatus -ne 'ready'){throw 'Waiting for Steam before starting the unattended KCD2 check.'}
$trial=Join-Path $evidence ('auto-check-'+[guid]::NewGuid().ToString('N'))
[void][IO.Directory]::CreateDirectory($trial)
$stdout=Join-Path $trial 'launcher.log'
$stderr=Join-Path $trial 'launcher-errors.log'
$target=$null;$run=$null;$session=$null;$activeAt=$null;$armedAt=$null;$stopRequested=$false
$started=[DateTime]::UtcNow
$launcher=Start-Process -FilePath (Join-Path $env:SystemRoot 'System32/cmd.exe') -ArgumentList @('/d','/c','Play-MineCome.cmd','-InstanceDirectory',$relative,'-RequireMemoryHeadroom') -WorkingDirectory $root -RedirectStandardOutput $stdout -RedirectStandardError $stderr -WindowStyle Hidden -PassThru
Write-Output "PLAY_CHECK_STARTED instance=$name record=$trial ram_mib=$($memory.ram_free_mib) commit_mib=$($memory.commit_free_mib)"
function Request-TestStop([string]$Directory){
 $path=Resolve-MineComeGameplayPath (Join-Path $Directory 'session.stop') -InRuntime
 if(![IO.File]::Exists($path)){[IO.File]::Open($path,[IO.FileMode]::CreateNew,[IO.FileAccess]::Write,[IO.FileShare]::Read).Dispose()}
}
try{
 while(!$launcher.WaitForExit(250)){
  $now=[DateTime]::UtcNow
  if(!$target){
   $games=@(Get-Process KingdomCome -ErrorAction SilentlyContinue)
   if($games.Count -eq 1 -and $games[0].Path -ieq $plan.ToolsExe -and $games[0].StartTime.ToUniversalTime() -ge $started){
    # Bind only a child of the unique Play command. Never borrow or
    # close another game if someone else opened it during preflight.
    $parentId=(Get-CimInstance Win32_Process -Filter "ProcessId=$($games[0].Id)" -Property ParentProcessId).ParentProcessId
    $parent=Get-CimInstance Win32_Process -Filter "ProcessId=$parentId" -Property CommandLine
    if($parent.CommandLine -notmatch 'Play-MineCome\.ps1' -or !$parent.CommandLine.Contains($name)){throw 'Unrelated launcher, preserving game.'}
    $target=$games[0];$stamp=$target.StartTime.ToUniversalTime().ToFileTimeUtc().ToString()
    $owner="$parentId-$((Get-Process -Id $parentId).StartTime.ToUniversalTime().ToFileTimeUtc())"
    Write-Output "PLAY_CHECK_KCD pid=$($target.Id)"
   }
  }elseif(!$session){
   if($target.HasExited){throw 'Test game exited before guest release.'}
   $time=$started.ToString('yyyyMMdd-HHmmss')
   foreach($folder in [IO.Directory]::EnumerateDirectories($evidence,'gameplay-kcd-*')){
    $leaf=[IO.Path]::GetFileName($folder)
    if([string]::CompareOrdinal($leaf,"gameplay-kcd-$time") -lt 0 -or $leaf -cnotmatch '^gameplay-kcd-[0-9]{8}-[0-9]{6}-([a-f0-9]{32})$'){continue}
    $id=$Matches[1];$signal=Join-Path $folder 'play-world.ready'
    if(![IO.File]::Exists($signal)){continue}
    if([IO.File]::ReadAllText($signal) -cne "MineComePlay1 $id $owner $($target.Id)-$stamp"){continue}
    $session=Resolve-MineComeGameplayPath $folder -InRuntime;$run=$id
    Write-Output "PLAY_CHECK_GUEST_RELEASED evidence=$session"
    break
   }
  }
  if($session -and !$stopRequested){
   if(!$armedAt -and [IO.File]::Exists((Join-Path $session 'arm.ini'))){$armedAt=$now}
   if($armedAt -and !$activeAt){
    $liveLog=Join-Path $instance 'logs/latest.log'
    if([IO.File]::Exists($liveLog) -and (Select-String -LiteralPath $liveLog -SimpleMatch "MINECOME_CONTROLS_ACTIVE run=$run" -Quiet -ErrorAction SilentlyContinue)){
     $activeAt=$now
     Write-Output "PLAY_CHECK_AUTOMATIC_READY run=$run"
    }
    if(!$activeAt -and ($now-$armedAt).TotalSeconds -ge 65){throw 'No guest activation within 65 seconds of native handoff.'}
   }
   if($activeAt -and $FocusCycles){
    # No virtual input in the test driver. A real window switch must
    # produce an ordered suspension and reattachment in the same client.
    if(($now-$activeAt).TotalSeconds -gt 180){throw 'Did not observe the requested focus cycles within three minutes.'}
    if(!$resumedAt){
     $resumes=@(Select-String -LiteralPath $liveLog -SimpleMatch "MINECOME_FOCUS_RESUMED run=$run " -ErrorAction SilentlyContinue)
     if($resumes.Count -ge $FocusCycles){
      $resumedAt=$now
      Write-Output "PLAY_CHECK_FOCUS_RETURNED cycles=$($resumes.Count)"
     }
    }
    if(!$resumedAt -or ($now-$resumedAt).TotalSeconds -lt 12){continue}
   }
   if($activeAt -and ($now-$activeAt).TotalSeconds -ge 16){
    Request-TestStop $session;$stopRequested=$true
    Write-Output 'PLAY_CHECK_SAVE_REQUESTED'
   }
  }
  if(($now-$started).TotalMinutes -gt 8){throw 'Automatic launcher check exceeded its startup and observation budget.'}
 }
 if($launcher.ExitCode -ne 0 -or !$session -or !$stopRequested){throw "Play exited before completing unattended save. See $trial"}
 $verify=Join-Path $PSScriptRoot 'Test-PlayMineCome.ps1'
 & $verify -Automatic -FirstEvidenceDirectory $session -FocusCycles $FocusCycles
 if($FirstEvidenceDirectory){& $verify -Automatic -FirstEvidenceDirectory $first -SecondEvidenceDirectory $session}
}finally{
 if($session -and !$launcher.HasExited -and !$stopRequested){Request-TestStop $session}
 if(!$launcher.HasExited){[void]$launcher.WaitForExit(40000)}
 if($target -and !$target.HasExited -and $launcher.HasExited -and !$KeepTestWorld){
  # Normal development console quit for the process we launched only.
  $ctx=Get-MineComeProbeContext
  if($ctx.GamePid -eq $target.Id -and $ctx.GameStartedUtc.ToFileTimeUtc().ToString() -ceq $stamp -and $ctx.GamePath -ieq $plan.ToolsExe){
   Assert-MineComeGameplayNoArms $plan.ToolsBin
   try{Invoke-MineComeProbeConsole $ctx 'quit'|Out-Null}catch{if(!$target.WaitForExit(5000)){throw}}
   if(!$target.WaitForExit(30000)){throw 'Test process did not close normally.'}
  }
 }
 if($target){$target.Dispose()}
 $launcher.Dispose()
}
