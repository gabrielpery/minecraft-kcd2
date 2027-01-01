# One entry point for the persistent, full gameplay profile.
[CmdletBinding()]
param([string]$BundleDirectory,[string]$InstanceDirectory,[string]$JavaHome='C:/Program Files/Java/jdk-24',
 [ValidateSet('trosecko','kutnohorsko','klaster')][string]$Level='trosecko',
 [ValidateSet('0','60','70','90')][int]$MinecraftFps=60,
 [ValidateRange(0,300)][int]$SmokeSeconds=0,[switch]$PreflightOnly,[switch]$CourtyardCheck,[switch]$MuteMinecraft,[switch]$FileBridge,[switch]$RequireMemoryHeadroom,[switch]$Survival,[switch]$NoSceneryCollision,[switch]$NoCreativeRetaliation)
. (Join-Path $PSScriptRoot 'powershell7.ps1')
if($PSVersionTable.PSVersion.Major -lt 7){
 $playExit=Invoke-MineComePowerShell7 -ScriptPath $PSCommandPath -BoundParameters $PSBoundParameters
 if($playExit -ne 0){throw "MineCome exited with code $playExit."};return
}
if($PSVersionTable.PSVersion -lt [version]'7.3'){throw 'MineCome requires PowerShell 7.3 or newer. Use the bundled runtime or update PowerShell 7.'}
$ErrorActionPreference='Stop';Set-StrictMode -Version Latest
. (Join-Path $PSScriptRoot 'PlayMineComeHelpers.ps1')
. (Join-Path $PSScriptRoot 'KcdToolsProbeHelpers.ps1')
. (Join-Path $PSScriptRoot 'Kcd2ToolsSteam.ps1')
. (Join-Path $PSScriptRoot 'GameplayHudSessionGuard.ps1')
. (Join-Path $PSScriptRoot 'GameplayOutfit.ps1')
if($Survival -and $CourtyardCheck){throw 'CourtyardCheck uses a prepared fixture and cannot start a Survival world.'}
if($CourtyardCheck){Assert-GameplayCourtyardDuration $SmokeSeconds}
$root=[IO.Path]::GetFullPath((Join-Path $PSScriptRoot '..'))
if($Survival){
 $InstanceDirectory=Resolve-MineComeSurvivalInstance $InstanceDirectory
}else{
 if(-not $InstanceDirectory){$InstanceDirectory=Join-Path $root 'runtime/gameplay/play/instance'}
 $InstanceDirectory=Resolve-MineComeGameplayPath $InstanceDirectory -InRuntime
}
$worldIdentityPath=Join-Path $InstanceDirectory 'minecome-play-world.json'
if(Test-Path -LiteralPath $worldIdentityPath){
 $worldIdentity=Read-MineComeGameplayJson $worldIdentityPath
 if($worldIdentity.schema -ne 1 -or $worldIdentity.kind -cne 'minecome_play_world_v1' -or $worldIdentity.level -cne $Level){throw 'This persistent MineCome instance belongs to a different KCD2 level. Use its original -Level or a different -InstanceDirectory.'}
}
if(-not(Test-Path -LiteralPath (Join-Path $JavaHome 'bin/java.exe') -PathType Leaf)){throw "Java is missing at $JavaHome. Set -JavaHome to your installed JDK; administrator mode is unnecessary."}
function Assert-PlayNoClient {
 $until=[Environment]::TickCount64+35000L;$waiting=$null
 while($true){
  $clients=@(Get-CimInstance Win32_Process -Filter "Name='java.exe' OR Name='javaw.exe'" | Where-Object {$_.CommandLine -match 'net\.fabricmc\.devlaunchinjector\.Main' -and $_.CommandLine.IndexOf($root,[StringComparison]::OrdinalIgnoreCase) -ge 0})
  if(!$clients.Count){return}
  if(!$PreflightOnly -and $clients.Count -eq 1 -and (Test-MineComePlayReleasing $clients[0].CommandLine)){
   if(!$waiting){
    $waiting=$clients[0].ProcessId
    Write-Host 'The previous Play terminal closed. Waiting for Minecraft to finish shutting down automatically.'
   }
   if($waiting -ne $clients[0].ProcessId -or [Environment]::TickCount64 -ge $until){
    throw 'The previous Minecraft process has not finished closing. Its save and process were left alone.'
   }
   Start-Sleep -Milliseconds 450
   continue
  }
  throw (Get-MineComePlayClientConflict -CommandLines $clients.CommandLine)
 }
}
function Get-PlayGame {
 $games=@(Get-Process KingdomCome -ErrorAction SilentlyContinue | Where-Object {
  try{
   # Keep an OS process handle before inspecting Path. During normal shutdown,
   # enumeration may still return a process whose executable has disappeared.
   if($_.HasExited){$false}
   elseif(-not $_.Path -and $_.WaitForExit(250)){$false}
   else{$true}
  }catch [InvalidOperationException]{$false}
 })
 if($games.Count -gt 1){throw 'Multiple KCD2 games are open; close them normally before using MineCome.'}
 if($games.Count -eq 0){return $null}
 if($games[0].Path -ine $plan.ToolsExe){throw 'Another KCD2 installation is open. Close it normally before using MineCome; it was left untouched.'}
 return $games[0]
}
function Wait-PlayGameClosed($Game){
 if($Game.HasExited){return}
 Write-Host 'Close KCD2 normally. MineCome will continue automatically when it closes.'
 $nextNotice=[DateTime]::UtcNow.AddSeconds(30)
 while(-not $Game.WaitForExit(500)){
  if([DateTime]::UtcNow -ge $nextNotice){Write-Host 'Still waiting for KCD2 to close normally. No confirmation message is needed.';$nextNotice=[DateTime]::UtcNow.AddSeconds(30)}
 }
}
# An orphan can still be writing its final receipts. Wait for its Java
# process before inspecting the activation, never before an unrelated client.
Assert-PlayNoClient
$plan=Get-MineComePlayPlan $BundleDirectory $InstanceDirectory $Level -InspectInterrupted:(!$PreflightOnly)
$gameRoot=Split-Path -Parent (Split-Path -Parent $plan.ToolsBin)
if(-not(Test-Path -LiteralPath (Join-Path $gameRoot 'Mods/minecome/Data/minecome-diagnostics.pak'))){throw 'The MineCome diagnostics package is missing from the official tools installation.'}
$game=Get-PlayGame
$memory=Get-MineComePlayMemory ($null -ne $game)
$interactive=$SmokeSeconds -eq 0 -and -not $CourtyardCheck
if($interactive){Assert-GameplayOutfitTables $gameRoot}
$gameplaySounds=$interactive -and -not $MuteMinecraft
$scenery=$interactive -and -not $NoSceneryCollision
if($PreflightOnly){
 [pscustomobject]@{kind='minecome_play_preflight_v1';bundle=$plan.Bundle;installed=$plan.Installed;tools_exe=$plan.ToolsExe;instance=$InstanceDirectory;survival_start=[bool]$Survival;game_open=($null -ne $game);steam_client=(Get-MineComeSteamClient);requires_installation=(-not $plan.Installed);expired_arm_to_archive=($null -ne $plan.ExpiredArm);combat=$true;native_dialogue=$interactive;native_outfit=$interactive;creative_retaliation=(!$NoCreativeRetaliation);explore=$true;hide_native_vitals=$true;smoke_seconds=$SmokeSeconds;minecraft_fps_limit=$MinecraftFps;minecraft_effects=$gameplaySounds;automatic_activation=$interactive;scenery_collision=$scenery;prefer_memory_bridge=!$FileBridge;memory=$memory;files_changed=$false;game_launched=$false}
 Write-Output 'MINECOME_PLAY_PREFLIGHT_PASS no_changes=true';return
}
$rootHash=[Convert]::ToHexString([Security.Cryptography.SHA256]::HashData([Text.Encoding]::UTF8.GetBytes($root.ToLowerInvariant())))
$playMutex=[Threading.Mutex]::new($false,('Local\MineComePlay_'+$rootHash));$playLocked=$false
try{
 try{$playLocked=$playMutex.WaitOne(0)}catch [Threading.AbandonedMutexException]{$playLocked=$true}
 if(-not $playLocked){throw 'MineCome Play is already preparing or running a session. Use its existing window.'}
 Write-MineComePlayMemoryWarning $memory
 if($plan.ExpiredArm){
  Assert-PlayNoClient
  if($plan.ExpiredArm.Interrupted -and $game){
   if($game.Id -ne $plan.ExpiredArm.Target -or $game.StartTime.ToUniversalTime().ToFileTimeUtc().ToString() -cne $plan.ExpiredArm.TargetStart){
    throw 'Another game has replaced the interrupted session. Its HUD activation was left alone.'
   }
   # The terminal could not verify the native shutdown. Never quit a
   # running game on the strength of a Minecraft save alone.
   Write-Host 'Minecraft saved after its terminal closed. Play will resume after this KCD2 session closes.'
   Wait-PlayGameClosed $game
   $game=$null
  }
  $archived=Move-MineComeExpiredPlayArm $InstanceDirectory $Level $plan.ExpiredArm.Hash
  if($archived){Write-Host "Archived the previous closed HUD activation in $archived"}
 }
 Assert-MineComeGameplayNoArms $plan.ToolsBin
Write-Host 'MineCome: preparing your saved Minecraft world inside KCD2.'
if($Survival){Write-Host 'New worlds start in Survival. Existing worlds keep their saved game mode.'}
if($MinecraftFps -eq 0){Write-Host 'Minecraft is uncapped for this session. This can slow KCD2 and increase camera delay.'}
else{Write-Host "Minecraft is limited to $MinecraftFps FPS for this session."}
Write-Host 'This uses the separate KCD2 development world; retail saves are not loaded.'
if(-not $plan.Installed){
 if($game){Wait-PlayGameClosed $game;$game=$null}
 Write-Host 'Preparing the verified gameplay HUD. Existing installation receipts and backups are kept.'
 & (Join-Path $PSScriptRoot 'Prepare-GameplayHud.ps1') -BundleDirectory $plan.Bundle -WorldBlocks
 & (Join-Path $PSScriptRoot 'Install-GameplayHud.ps1') -BundleDirectory $plan.Bundle -WorldBlocks
}
$installation=Get-MineComeGameplayInstallation -BundleDirectory $plan.Bundle -RequireUnarmed -Chat
$restartChecked=$false
if($interactive){Write-Host 'Keep this terminal and KCD2 open until you finish playing. MineCome starts automatically. No start key is needed.'}
while($true){
 $game=Get-PlayGame
 $considerPreload=$false;$preloadUntil=0L;$prepareOnly=$false
 if(-not $game){
  Wait-MineComeToolsSteam
  # Steam may have opened another game or another client while we waited.
  Assert-PlayNoClient
  if(Get-PlayGame){continue}
  # A first visit still needs a real terrain capture. A returning instance
  # can load resources concurrently, before the verified player is ready.
  if($interactive -and (Test-Path -LiteralPath $worldIdentityPath -PathType Leaf) -and
     (Test-Path -LiteralPath (Join-Path $InstanceDirectory 'saves/MineCome-Gameplay/minecome-terrain/binding.json') -PathType Leaf)){
   $beforeGame=Get-MineComePlayMemory $false
   $considerPreload=$true
  }
  if($RequireMemoryHeadroom -and !(Test-MineComePlayHeadroom (Get-MineComePlayMemory $false) $false)){
   throw 'Unattended launch needs 12 GiB available RAM and 21 GiB commit headroom before KCD2 starts.'
  }
  Write-Host 'Starting the KCD2 development world. Setup continues after loading.'
  & (Join-Path $PSScriptRoot 'Start-Kcd2ToolsTest.ps1') -GameRoot $gameRoot -Level $Level | Out-Null
  $restartChecked=$true
 }
 $game=Get-PlayGame;if(-not $game){throw 'KCD2 exited before its world was ready.'}
 $expectedPid=$game.Id;$expectedStart=$game.StartTime.ToUniversalTime()
 $deadline=[DateTime]::UtcNow.AddMinutes(4);$nextNotice=[DateTime]::UtcNow.AddSeconds(15);$context=$null;$ready=$false
 while([DateTime]::UtcNow -lt $deadline){
  $game=Get-PlayGame;if(-not $game){throw 'KCD2 exited before its world was ready. Its log remains in the official tools folder.'}
  if($game.Id -ne $expectedPid -or $game.StartTime.ToUniversalTime() -ne $expectedStart){throw 'The KCD2 process changed during loading; the replacement was left untouched.'}
  if([DateTime]::UtcNow -ge $nextNotice -and (Test-MineComeToolsSteamFailure (Join-Path $gameRoot 'kcd.log') $expectedStart)){
   throw 'KCD2 reported No SteamApps. Close its licence message, confirm Steam is running with the game in your library, then start MineCome again.'
  }
  if(-not $context){try{$context=Get-MineComeProbeContext}catch{
   $message=$_.Exception.Message
   # Absence of the endpoint is normal during boot. A listener owned by any
   # other process, changed executable, or changed process identity is not.
   $missingEndpoint=$message -ceq 'The captured tools process does not own the numeric loopback endpoint; no request sent.' -and
    @([Net.NetworkInformation.IPGlobalProperties]::GetIPGlobalProperties().GetActiveTcpListeners()|Where-Object Port -eq 1403).Count -eq 0
   if(-not $missingEndpoint -and $message -cne 'Current tools game log is missing.'){throw}
   if([DateTime]::UtcNow -ge $nextNotice){Write-Host 'Waiting for KCD2 to finish starting its development interface...';$nextNotice=[DateTime]::UtcNow.AddSeconds(15)}
   Start-Sleep -Milliseconds 500;continue
  }}
  Assert-MineComeProbeContext $context
  if(-not $restartChecked){
   $reuse=@{}
   if($interactive){$reuse=@{PlayInstance=$InstanceDirectory;PlayBundle=$plan.Bundle}}
   $consumed=Get-GameplayHudConsumedRun $context $plan.ToolsBin @reuse;$restartChecked=$true
   if($consumed){
    # The official CommandExecutor/test_capture_cutscene.xml:20 uses normal
    # console 'quit'. Only a confirmed saved session of this exact persistent
    # instance permits it here; active/failed/foreign sessions are preserved.
    $savedPath=Join-Path $root ('runtime/evidence/gameplay-kcd-*-'+$consumed+'/verification.json')
    $saved=@(Get-ChildItem -Path $savedPath -File -ErrorAction SilentlyContinue)
    $playReceiptPath=if($saved.Count -eq 1){Join-Path $saved[0].DirectoryName 'play-launch.json'}else{''}
    if($saved.Count -eq 1 -and (Test-Path -LiteralPath $playReceiptPath) -and (Test-MineComePlaySavedProcess (Read-MineComeGameplayJson $saved[0].FullName) (Read-MineComeGameplayJson $playReceiptPath) $context $consumed $InstanceDirectory)){
     Assert-PlayNoClient;Assert-MineComeGameplayNoArms $plan.ToolsBin
     Write-Host 'Restarting the completed KCD2 session normally so the HUD can open again.'
     try{Invoke-MineComeProbeConsole $context 'quit'}catch{Write-Host 'Waiting for the normal KCD2 shutdown.'}
     # Wait on the captured process handle, not PID enumeration. A reused PID
     # or a dying process with Path=null must never be treated as a new game.
     [void]$game.WaitForExit(15000)
    }
    Wait-PlayGameClosed $game
    break
   }
  }
  if($considerPreload){
   $considerPreload=$false
   $currentMemory=Get-MineComePlayMemory $true
   $preload=Test-MineComePlayPreload $beforeGame $currentMemory
   $prepareOnly=!$preload -and (Test-MineComePlayPreparation $beforeGame $currentMemory)
   if(($preload -or $prepareOnly) -and [DateTime]::UtcNow.AddSeconds(10) -lt $deadline){
    $preloadUntil=([DateTimeOffset]$deadline).ToUnixTimeMilliseconds()
    $ready=$true;break
   }
  }
  if(Test-MineComePlayWorldOnce $context){$ready=$true;break}
  if([DateTime]::UtcNow -ge $nextNotice){Write-Host 'Waiting for the KCD2 world and player to finish loading...';$nextNotice=[DateTime]::UtcNow.AddSeconds(15)}
  Start-Sleep -Milliseconds 500
 }
 if($ready){break}
 if(Get-PlayGame){throw 'KCD2 did not produce a fresh ready-player pose within four minutes. Finish any launcher/loading prompt and run the same launcher again.'}
}
if($RequireMemoryHeadroom){
 $available=Get-MineComePlayMemory $true
 if($available){Write-Host "PLAY_MEMORY_BEFORE_GUEST ram_mib=$($available.ram_free_mib) commit_mib=$($available.commit_free_mib)"}
 if(!(Test-MineComePlayHeadroom $available $true)){
  throw 'Unattended launch needs 3 GiB available RAM and 6 GiB commit headroom before Minecraft starts.'
 }
}elseif(!$memory -or !$memory.low){Write-MineComePlayMemoryWarning (Get-MineComePlayMemory $true)}
$playLaunch=''
if($interactive){$playLaunch="$expectedPid-$($expectedStart.ToFileTimeUtc())-$preloadUntil"}
if($preloadUntil -and $prepareOnly){Write-Host 'Preparing Minecraft during the KCD2 load. The client will start when the world is ready.'}
elseif($preloadUntil){Write-Host 'Loading Minecraft alongside KCD2. Your save will open once the KCD2 player is ready.'}
else{Write-Host 'KCD2 is ready. Minecraft can take another 30-60 seconds to load in the background.'}
if($interactive){
 Write-Host 'Keep KCD2 in front, close menus and release the controls. Wait for MineCome ready.'
 Write-Host 'Controls: WASD move | mouse look | left-click mine/attack | right-click use/place | middle-click pick block'
 Write-Host 'E inventory | 1-9/wheel hotbar | T or / commands | Space jump | F5 perspective'
 Write-Host 'Creative flight: /gamemode creative, double-tap Space; Space up, Shift down.'
 Write-Host 'Tap R while standing still in first person to talk to a nearby KCD2 character. Follow the native conversation prompts.'
 Write-Host 'From a standstill in first person, tap I for KCD2 inventory and choose Journal. E opens Minecraft inventory.'
 Write-Host 'F8 saves and stops an active session. Leave it alone during startup.'
}else{
 Write-Host 'Keep KCD2 in front for this timed diagnostic.'
}
if(-not(Test-Path -LiteralPath $worldIdentityPath)){
 [void][IO.Directory]::CreateDirectory($InstanceDirectory)
 Write-MineComeGameplayJson $worldIdentityPath ([ordered]@{schema=1;kind='minecome_play_world_v1';level=$Level})
}
$savedDirectory=$null
& (Join-Path $PSScriptRoot 'Start-GameplaySession.ps1') -BundleDirectory $plan.Bundle -InstanceDirectory $InstanceDirectory -JavaHome $JavaHome -Combat -NoCreativeRetaliation:$NoCreativeRetaliation -Explore -Scenery:$scenery -HideNativeVitals -SmokeSeconds $SmokeSeconds -CourtyardCheck:$CourtyardCheck -MinecraftFps $MinecraftFps -GameplaySounds:$gameplaySounds -PlayLaunch $playLaunch -PrepareDuringLoad:($prepareOnly -and $preloadUntil) -RequireMemoryHeadroom:$RequireMemoryHeadroom -FileBridge:$FileBridge -Survival:$Survival | ForEach-Object {
 if($_ -is [string] -and $_ -cmatch '^GAMEPLAY_SESSION_SAVED evidence=(.+)$'){$savedDirectory=Resolve-MineComeGameplayPath $Matches[1] -InRuntime}
 Write-Output $_
}
if(-not $savedDirectory){throw 'The session ended without a confirmed save receipt. Its existing evidence and world were preserved.'}
$verification=Read-MineComeGameplayJson (Join-Path $savedDirectory 'verification.json')
$playReceipt=[ordered]@{schema=1;kind='minecome_play_saved_v1';run=$verification.run;target_pid=$context.GamePid;target_start_filetime=$context.GameStartedUtc.ToFileTimeUtc().ToString();instance=$InstanceDirectory;level=$Level;bundle=$plan.Bundle}
if($interactive){$playReceipt['activation']=if($preloadUntil -and !$prepareOnly){'parallel'}else{'sequential'}}
if(-not(Test-MineComePlaySavedProcess $verification ([pscustomobject]$playReceipt) $context $verification.run $InstanceDirectory)){throw 'The completed session save identity did not match this launcher.'}
Write-MineComeGameplayJson (Join-Path $savedDirectory 'play-launch.json') $playReceipt
$canReopen=$false
if($interactive){
 try{$canReopen=Complete-MineComePlayHandoff $context $savedDirectory $verification.run $InstanceDirectory $plan.Bundle}
 catch{Write-Warning "Saved successfully. Fast restart unavailable. $($_.Exception.Message)"}
}
if($Survival){Write-Host 'MineCome saved and stopped. Run Play-Survival.cmd again with the same options to reopen this world.'}
else{Write-Host 'MineCome saved and stopped. Run Play-MineCome.cmd again to reopen this same world.'}
if($canReopen){Write-Host 'For a faster restart, leave KCD2 open and run the same launcher again.'}
else{Write-Host 'The completed KCD2 development session can now be closed normally.'}
}finally{
 if($playLocked){$playMutex.ReleaseMutex()}
 $playMutex.Dispose()
}
