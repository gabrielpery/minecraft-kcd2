# Persistent guest foundation. Actual Minecraft window; no KCD launch or input capture.
[CmdletBinding()]
param([string]$JavaHome='C:/Program Files/Java/jdk-24',[string]$InstanceDirectory,
 [ValidateSet('furnace','blast_furnace','smoker')][string]$FurnaceKind='furnace',
 [ValidateSet('release','cancel','disconnect')][string]$PreloadProbe,
 [string]$EvidenceDirectory,[string]$ReceiverPath,[ValidateSet('','create','resume','walking','walking-resume','walking-starts','blocks','blocks-resume','blocks-survival','food','food-resume','food-drinks','food-drinks-resume','drops','drops-resume','drops-keys','crafting','crafting-resume','tnt','tnt-hover','tnt-resume','furnace','furnace-resume','brewing','brewing-resume','chest','chest-resume','hopper-build','hopper-reopen','garden-plant','garden-harvest','swimming','orchard','orchard-oak','orchard-reopen','orchard-oak-reopen','glazing','bed','bed-reopen','bed-life','lava','lava-reopen','generator','chain','chain-stack','chain-reopen','ore','mining','powered-tnt','creeper','sand','sand-reopen','cane','cane-reopen','cooling','heat','travel','travel-reopen','portable','portable-reopen','observer','observer-reopen','pearl','pearl-reopen','throwing','target','range','supplies','supplies-reopen','supplies-return','supplies-survey','trail','trail-reopen','trail-graze','bank','bank-reopen','encounters','encounters-reopen','campfire','campfire-reopen','signal-fire','meadow','meadow-reopen','curing','curing-reopen','trading','trading-reopen','rocket-life','boat','boat-reopen','chain-life','display','display-reopen','hitch','hitch-reopen','scute','scute-reopen','wolf','wolf-reopen','pasture','pasture-reopen','horse','horse-reopen','air-wall','ride-edge','ride-edge-reopen','ride','ride-reopen','cart','cart-reopen','rail','rail-reopen','wall','wall-reopen','pick','riptide','riptide-hit','scenery','rocket','volley','volley-reopen','piercing','waypoint','waypoint-reopen','sign-blast','sign','sign-reopen','scaffold','scaffold-reopen','fishing','powder','powder-reopen','comparator','comparator-resume','piston','piston-resume','irrigation','irrigation-open','water-fill','water-resume','waterlog-fill','waterlog-resume','tools-use','tools-resume','mobs','mobs-resume','mobs-pursuit','mobs-raid','mobs-skeleton','storage','storage-resume','enchanting','enchanting-resume','anvil','anvil-resume','anvil-fall','anvil-edges','anvil-wear','anvil-overflow','grindstone','grindstone-resume','grindstone-mounts','stonecutting','smithing','smithing-resume','respawn','respawn-resume','combat','combat-shield','terrain','terrain-resume','chat','chat-resume','flight','flight-resume','flight-fall','flight-fall-resume','elytra','elytra-offhand','elytra-save','elytra-resume','hands','world-blocks','world-blocks-resume','world-blocks-full','world-blocks-full-resume','shapes','shapes-resume','shapes-materials','shapes-materials-resume','shapes-lights','shapes-lights-resume','shapes-windows','shapes-windows-resume','depth','connected','connected-resume','redstone','redstone-resume','redstone-gates','redstone-gates-resume','redstone-access','redstone-access-resume','redstone-doors','redstone-doors-resume','shape-walking','shape-walking-ladder','shape-walking-plates','player')][string]$FixturePhase='',
 [switch]$Movement,[switch]$Blocks,[switch]$Explore,[switch]$Chat,[switch]$Flight,[switch]$Hands,[switch]$WorldBlocks,[switch]$Combat,[switch]$BowCheck,[switch]$OffhandRanged,[switch]$ProjectileCheck,[switch]$CrossbowCheck,[switch]$DelayedVolley,[string]$GroundPatchFile,[switch]$CapacityFrames,[switch]$PreflightOnly,
 [switch]$TridentCheck,[ValidateSet('leave','recover','verify')][string]$RecoveryStage)
. (Join-Path $PSScriptRoot 'powershell7.ps1')
if($PSVersionTable.PSVersion.Major -lt 7){
 $code=Invoke-MineComePowerShell7 -ScriptPath $PSCommandPath -BoundParameters $PSBoundParameters
 if($code -ne 0){throw "Gameplay guest failed: $code"};return
}
$ErrorActionPreference='Stop';Set-StrictMode -Version Latest
if($RecoveryStage -and $FixturePhase -cne 'respawn'){throw 'RecoveryStage requires the respawn fixture.'}
if($TridentCheck -and ($FixturePhase -cne 'combat' -or !$BowCheck -or !$ProjectileCheck -or $CrossbowCheck)){
 throw 'TridentCheck requires isolated -FixturePhase combat -BowCheck -ProjectileCheck without CrossbowCheck.'
}
$root=[IO.Path]::GetFullPath((Split-Path -Parent $PSScriptRoot))
. (Join-Path $PSScriptRoot 'HudGroundMovement.ps1')
if($RecoveryStage){
 . (Join-Path $PSScriptRoot 'GameplayRecoveryEvidence.ps1')
 $InstanceDirectory=Resolve-MineComeRecoveryInstance $InstanceDirectory
}
$witness=$null
if($CapacityFrames){
 if(!$WorldBlocks -or $FixturePhase -cnotin 'world-blocks-full','world-blocks-full-resume'){throw 'Frame capture requires the scripted build capacity fixture.'}
 . (Join-Path $PSScriptRoot 'GameplayCapacityCapture.ps1')
}
if($Combat -or $FixturePhase -in 'combat','combat-shield'){$Combat=$true;$WorldBlocks=$true};if($WorldBlocks){$Hands=$true};if($Hands){$Flight=$true};if($Flight){$Chat=$true}
if($Explore -or $Chat){$Blocks=$true};if($Blocks){$Movement=$true}
if($CrossbowCheck){$ProjectileCheck=$true};if($ProjectileCheck){$BowCheck=$true};if($BowCheck -and $FixturePhase -cne 'combat'){throw 'BowCheck requires the isolated standalone combat fixture.'}
if($OffhandRanged -and (!$ProjectileCheck -or $TridentCheck)){throw 'OffhandRanged requires ProjectileCheck or CrossbowCheck without TridentCheck.'}
if($DelayedVolley -and !$CrossbowCheck){throw 'DelayedVolley requires the standalone CrossbowCheck.'}
if(($FixturePhase.StartsWith('flight') -or $FixturePhase.StartsWith('elytra')) -and -not $Flight){throw 'Flight fixture requires -Flight.'}
if(($FixturePhase.StartsWith('tnt') -or $FixturePhase.StartsWith('respawn') -or $FixturePhase.StartsWith('furnace') -or $FixturePhase.StartsWith('brewing') -or $FixturePhase.StartsWith('chest') -or $FixturePhase.StartsWith('hopper') -or $FixturePhase.StartsWith('garden') -or $FixturePhase -in 'boat','boat-reopen','trading','trading-reopen','curing','curing-reopen','rocket-life','chain-life','scenery','swimming','orchard','orchard-oak','orchard-reopen','orchard-oak-reopen','glazing','bed','bed-reopen','bed-life','lava','lava-reopen','generator','chain','chain-stack','chain-reopen','ore','mining','powered-tnt','creeper','sand','sand-reopen','cane','cane-reopen','cooling','heat','travel','travel-reopen','portable','portable-reopen','observer','observer-reopen','pearl','pearl-reopen','throwing','target','range','supplies','supplies-reopen','supplies-return','supplies-survey','trail','trail-reopen','trail-graze','bank','bank-reopen','encounters','encounters-reopen','pasture','pasture-reopen' -or $FixturePhase -in @('comparator','comparator-resume') -or $FixturePhase -in @('piston','piston-resume') -or $FixturePhase -in 'irrigation','irrigation-open' -or $FixturePhase.StartsWith('water-') -or $FixturePhase.StartsWith('waterlog-') -or $FixturePhase.StartsWith('tools-') -or $FixturePhase.StartsWith('mobs') -or $FixturePhase -eq 'stonecutting' -or $FixturePhase.StartsWith('storage') -or $FixturePhase.StartsWith('enchanting') -or $FixturePhase.StartsWith('anvil') -or $FixturePhase.StartsWith('grindstone') -or $FixturePhase.StartsWith('smithing') -or $FixturePhase.StartsWith('crafting') -or $FixturePhase.StartsWith('drops') -or $FixturePhase.StartsWith('world-blocks') -or $FixturePhase.StartsWith('shapes') -or $FixturePhase -eq 'depth' -or $FixturePhase.StartsWith('connected') -or $FixturePhase.StartsWith('redstone') -or $FixturePhase -in 'shape-walking','shape-walking-ladder','shape-walking-plates' -or $FixturePhase -eq 'player') -and -not $WorldBlocks){throw 'World block fixtures require -WorldBlocks.'};if($FixturePhase -eq 'hands' -and -not $Hands){throw 'Hands fixture requires -Hands.'}
if(($FixturePhase -ceq 'scenery' -or $FixturePhase.StartsWith('terrain') -or $FixturePhase.StartsWith('trail') -or $FixturePhase.StartsWith('bank') -or $FixturePhase.StartsWith('encounters') -or $FixturePhase.StartsWith('pasture')) -and -not $Explore){throw 'Terrain fixture requires -Explore.'}
if($FixturePhase.StartsWith('chat') -and -not $Chat){throw 'Chat fixture requires -Chat.'}
if(($FixturePhase.StartsWith('blocks') -or $FixturePhase.StartsWith('food')) -and -not $Blocks){throw 'Block fixtures require -Blocks.'}
if($Movement){
 if(-not $GroundPatchFile){throw 'Gameplay movement requires its persistent captured ground patch.'}
 $GroundPatchFile=[IO.Path]::GetFullPath($GroundPatchFile)
 if(-not (Test-Path -LiteralPath $GroundPatchFile -PathType Leaf)){throw 'Gameplay ground patch does not exist.'}
}elseif($GroundPatchFile -or $FixturePhase.StartsWith('walking')){throw 'Ground patches and walking fixtures require -Movement.'}
if(-not $InstanceDirectory){$InstanceDirectory=Join-Path $root 'runtime/gameplay/instance'}
$InstanceDirectory=[IO.Path]::GetFullPath($InstanceDirectory)
if(-not $InstanceDirectory.StartsWith($root+[IO.Path]::DirectorySeparatorChar,[StringComparison]::OrdinalIgnoreCase)){throw 'Gameplay instance must stay inside the project.'}
if($PreloadProbe){
 . (Join-Path $PSScriptRoot 'PlayMineComeHelpers.ps1')
 if($PreloadProbe -ceq 'disconnect' -and $FixturePhase -cne 'resume'){throw 'Owner-loss checks require a disposable saved world.'}
 $InstanceDirectory=Resolve-MineComeGameplayPath $InstanceDirectory -InRuntime
 if($FixturePhase -cnotin 'create','resume' -or $Movement -or
   !$InstanceDirectory.StartsWith((Join-Path $root 'runtime/evidence/gameplay-persistence-'),[StringComparison]::OrdinalIgnoreCase)){
  throw 'Use an isolated persistence fixture for Play preload checks.'
 }
}
if(-not $ReceiverPath){$ReceiverPath=Join-Path $root 'build/native/kcd2/hud/stream/Release/minecome_hud_stream_receiver.exe'}
if(-not (Test-Path -LiteralPath (Join-Path $JavaHome 'bin/java.exe')) -or -not (Test-Path -LiteralPath $ReceiverPath)){throw 'Build the gameplay receiver and select an installed JDK first.'}
$clients=@(Get-CimInstance Win32_Process -Filter "Name='java.exe' OR Name='javaw.exe'"|Where-Object {$_.CommandLine -match 'net\.fabricmc\.devlaunchinjector\.Main' -and $_.CommandLine.IndexOf($root,[StringComparison]::OrdinalIgnoreCase) -ge 0})
if($clients.Count){throw 'A MineCome client is already open; preserving its session.'}
if($PreflightOnly){Write-Output 'GAMEPLAY_GUEST_PREFLIGHT_PASS no_changes=true';return}
$run=[guid]::NewGuid().ToString('N')
if(-not $EvidenceDirectory){$EvidenceDirectory=Join-Path $root ('runtime/evidence/gameplay-'+[DateTime]::UtcNow.ToString('yyyyMMdd-HHmmss')+'-'+$run)}
$EvidenceDirectory=Resolve-HudMovementEvidencePath $EvidenceDirectory $root
if(Test-Path -LiteralPath $EvidenceDirectory){throw 'Use a new evidence directory; the gameplay world is reused separately.'}
[void][IO.Directory]::CreateDirectory($EvidenceDirectory)
$self=Get-Process -Id $PID
try{$targetStart=$self.StartTime.ToUniversalTime().ToFileTimeUtc().ToString()}finally{$self.Dispose()}
$expires=[DateTimeOffset]::UtcNow.ToUnixTimeMilliseconds()+86400000L
$powerShell=Get-MineComePowerShell7
$helper=$null;$receiver=$null;$ready=$null;$passed=$false;$failure=$null
$probeOwner=$null;$ownerEnd=$null
function Start-GameplayChild([string]$File,[string[]]$Arguments,[string]$Name){
 $quoted=@($Arguments|ForEach-Object {ConvertTo-MineComeWindowsArgument $_})
 return Start-Process -FilePath $File -ArgumentList ([string]::Join(' ',$quoted)) -WorkingDirectory $root -WindowStyle Hidden -PassThru -RedirectStandardOutput (Join-Path $EvidenceDirectory "$Name.log") -RedirectStandardError (Join-Path $EvidenceDirectory "$Name-errors.log")
}
try{
 $childArgs=@('-NoProfile','-File',(Join-Path $PSScriptRoot 'Run-GameplayClient.ps1'),'-EvidenceDirectory',$EvidenceDirectory,
 '-InstanceDirectory',$InstanceDirectory,'-Run',$run,'-TargetPid',[string]$PID,'-TargetStart',$targetStart,'-Expires',[string]$expires,'-JavaHome',$JavaHome)
 if($FixturePhase){$childArgs+=@('-FixturePhase',$FixturePhase)}
 if($RecoveryStage){$childArgs+=@('-RecoveryStage',$RecoveryStage)}
 if($FixturePhase -in 'furnace','furnace-resume'){$childArgs+=@('-FurnaceKind',$FurnaceKind)}
 if($Movement){$childArgs+=@('-Movement','-GroundPatchFile',$GroundPatchFile)}
 if($Blocks){$childArgs+='-Blocks'}
 if($Explore){$childArgs+='-Explore'}
 if($Chat){$childArgs+='-Chat'}
 if($Flight){$childArgs+='-Flight'}
 if($Hands){$childArgs+='-Hands'};if($WorldBlocks){$childArgs+='-WorldBlocks'};if($Combat){$childArgs+='-Combat'};if($BowCheck){$childArgs+='-BowCheck'};if($ProjectileCheck){$childArgs+='-ProjectileCheck'};if($CrossbowCheck){$childArgs+='-CrossbowCheck'}
 if($TridentCheck){$childArgs+='-TridentCheck'}
 if($OffhandRanged){$childArgs+='-OffhandRanged'}
 if($DelayedVolley){$childArgs+='-DelayedVolley'}
 if($PreloadProbe){
  $owner="$PID-$targetStart"
  if($PreloadProbe -ceq 'disconnect'){
   # A separate, cooperative launcher lifetime. The target and this test
   # stay up so an ordinary target shutdown cannot conceal a stale guest.
   $eventName="Local\MineComeOwnerTest_$run"
   $ownerEnd=[Threading.EventWaitHandle]::new($false,[Threading.EventResetMode]::ManualReset,$eventName)
   $wait="if(![Threading.EventWaitHandle]::OpenExisting('$eventName').WaitOne(150000)){exit 2}"
   $probeOwner=Start-GameplayChild $powerShell @('-NoProfile','-NonInteractive','-Command',$wait) 'owner'
   $owner="$($probeOwner.Id)-$($probeOwner.StartTime.ToUniversalTime().ToFileTimeUtc())"
  }
  $childArgs+=@('-PlayLaunch',$owner)
 }
 $helper=Start-GameplayChild $powerShell $childArgs 'client'
 $deadline=[DateTime]::UtcNow.AddSeconds(120)
 $readyPath=Join-Path $EvidenceDirectory 'capture/stream-ready.json'
 if($PreloadProbe){
  $notice=Join-Path $EvidenceDirectory 'play-resources.ready'
  while(![IO.File]::Exists($notice)){
   if($helper.HasExited -or [DateTime]::UtcNow -ge $deadline){throw 'Minecraft did not reach the hidden resources stage.'}
   Start-Sleep -Milliseconds 100
  }
  Start-Sleep -Milliseconds 900
  if($helper.HasExited -or [IO.File]::Exists($readyPath) -or [IO.File]::Exists((Join-Path $EvidenceDirectory 'gameplay-ready.json')) -or
     [IO.File]::ReadAllText($notice) -cne "MineComePlay1 $run $owner $PID-$targetStart"){
   throw 'Guest failed to wait with the correct owner and no publication.'
  }
  if($PreloadProbe -ceq 'cancel'){
   [IO.File]::WriteAllText((Join-Path $EvidenceDirectory 'session.stop'),'cancel before world load')
   if(!$helper.WaitForExit(25000) -or $helper.ExitCode -ne 0){throw 'Preload cancellation did not exit cleanly.'}
   $session=Read-MineComeGameplayJson (Join-Path $EvidenceDirectory 'gameplay-session.json')
   if($session.run -cne $run -or $session.stop_reason -cne 'stop_requested' -or $session.failure -or !$session.normal_shutdown_requested -or
      !$session.started_hidden -or $session.startup_focus_gains -ne 0 -or $session.PSObject.Properties['world_id'] -or
      $session.input_connected -or [IO.File]::Exists($readyPath)){throw 'Cancelled preload touched a world, input or publication.'}
   $passed=$true
   Write-Output 'GAMEPLAY_PRELOAD_CANCEL_PASS no_world=true no_input=true'
   return
  }
  Publish-MineComePlayWorld $EvidenceDirectory $run $owner $PID $targetStart
  if($probeOwner){
   $log=Join-Path $EvidenceDirectory 'client.log'
   while(!(Select-String -LiteralPath $log -SimpleMatch 'Starting integrated minecraft server version' -Quiet)){
    if($helper.HasExited -or $probeOwner.HasExited -or [DateTime]::UtcNow -ge $deadline){throw 'Save did not open under the temporary launcher.'}
    Start-Sleep -Milliseconds 50
   }
   [void]$ownerEnd.Set()
   if(!$probeOwner.WaitForExit(5000) -or $probeOwner.ExitCode -ne 0 -or
      !$helper.WaitForExit(30000) -or $helper.ExitCode -ne 0){throw 'Launcher loss left the hidden client running or caused an abnormal exit.'}
   $session=Read-MineComeGameplayJson (Join-Path $EvidenceDirectory 'gameplay-session.json')
   if($session.run -cne $run -or $session.stop_reason -cne 'play_cancelled' -or $session.failure -or !$session.normal_shutdown_requested -or
      !$session.started_hidden -or $session.input_connected -or [IO.File]::Exists($readyPath) -or
      !(Select-String -LiteralPath $log -SimpleMatch 'All dimensions are saved' -Quiet)){
    throw 'Lost launcher did not stop after saving or the unpublished guest handed off input.'
   }
   $passed=$true
   Write-Output 'GAMEPLAY_PRELOAD_DISCONNECT_PASS normal_save=true no_input=true'
   return
  }
 }
 do{
  if(Test-Path -LiteralPath $readyPath){$ready=Get-Content -LiteralPath $readyPath -Raw|ConvertFrom-Json;break}
  if($helper.HasExited){throw 'Gameplay client exited before readiness; inspect client-errors.log and client.log.'}
  Start-Sleep -Milliseconds 50
 }while([DateTime]::UtcNow -lt $deadline)
 if(-not $ready -or $ready.schema -ne 3 -or $ready.session_kind -cne 'gameplay' -or $ready.run -cne $run -or
  $ready.save -cne 'MineCome-Gameplay' -or $ready.target_pid -ne $PID -or $ready.target_start_filetime -cne $targetStart -or $ready.expires_utc_ms -ne $expires){throw 'Gameplay readiness identity does not match this session.'}
 $producer=Get-Process -Id $ready.producer_pid
 try{if($producer.StartTime.ToUniversalTime().ToFileTimeUtc().ToString() -cne $ready.producer_start_filetime -or $producer.Path -ine (Join-Path $JavaHome 'bin/java.exe')){throw 'Gameplay producer process identity changed.'}}finally{$producer.Dispose()}
 $receiverOutput=Join-Path $EvidenceDirectory 'receiver.json'
 $receiver=Start-GameplayChild $ReceiverPath @('--gameplay','--run',$run,'--target-pid',[string]$PID,'--target-start',$targetStart,
  '--producer-pid',[string]$ready.producer_pid,'--producer-start',[string]$ready.producer_start_filetime,'--expires',[string]$expires,'--output',$receiverOutput) 'receiver'
 Write-Output "GAMEPLAY_READY persistent_world=MineCome-Gameplay stop_file=$(Join-Path $EvidenceDirectory 'session.stop')"
 if($FixturePhase){
  Write-Output 'The scripted Minecraft guest runs in the background and closes automatically.'
 }else{
  Write-Output 'The guest window uses normal Minecraft controls. Close it normally to save. This launch is independent of KCD2.'
 }
 if($CapacityFrames){$witness=New-GameplayCapacityReader $ready $EvidenceDirectory}
 $fixtureSeconds=if($FixturePhase -ceq 'curing-reopen'){390}else{90}
 $fixtureDeadline=[DateTime]::UtcNow.AddSeconds($fixtureSeconds)
 while(-not $helper.HasExited){
  if($receiver.HasExited){
   if($receiver.ExitCode -ne 0){throw 'Gameplay receiver failed while the Minecraft session was open.'}
   if(-not $helper.WaitForExit(10000)){throw 'Stream closed but Minecraft did not finish its normal save/shutdown.'}
   break
  }
  if($FixturePhase -and [DateTime]::UtcNow -gt $fixtureDeadline){throw 'Gameplay fixture did not finish normally.'}
  if($CapacityFrames -and $witness.Captured.Count -lt 4){
   Save-GameplayCapacityFrame $witness
   Start-Sleep -Milliseconds 50
  }else{Start-Sleep -Milliseconds 100}
 }
 if($helper.ExitCode -ne 0){throw "Gameplay client exit code $($helper.ExitCode)."}
 if(-not $receiver.WaitForExit(5000) -or $receiver.ExitCode -ne 0){throw 'Gameplay receiver did not verify a normal closed stream.'}
 # A failed guest may deliberately omit stream-result.json. Report the
 # original diagnostic before checking the normal transport receipts.
 $session=Get-Content -LiteralPath (Join-Path $EvidenceDirectory 'gameplay-session.json') -Raw|ConvertFrom-Json -Depth 24
 if($session.kind -cne 'minecome_gameplay_session_v1' -or $session.run -cne $run){throw 'Guest receipt does not belong to this run.'}
 if($session.failure){throw "Gameplay client failed: $($session.failure)"}
 if($session.producer_failure){throw "Gameplay producer failed: $($session.producer_failure)"}
 $stream=Get-Content -LiteralPath (Join-Path $EvidenceDirectory 'capture/stream-result.json') -Raw|ConvertFrom-Json -Depth 24
 $received=Get-Content -LiteralPath $receiverOutput -Raw|ConvertFrom-Json
 if($stream.schema -ne 3 -or $stream.result -cne 'stopped' -or
  $session.world_id -cne $stream.lab_evidence.world_id -or -not $session.producer_finished -or
  -not $session.normal_shutdown_requested -or -not $session.controls_released -or
  -not $session.persistent_world -or $received.result -cne 'passed' -or $received.stream_schema -ne 3 -or -not $received.closed_seen){throw 'Gameplay close/persistence/transport proof failed.'}
 if($CapacityFrames -and $witness.Captured.Count -ne 4){throw "Incomplete turning views ($($witness.Captured.Count)/4)."}
 if($FixturePhase -and $session.fixture.result -cne 'passed'){throw 'Gameplay fixture failed.'}
 if($FixturePhase -and (!$session.started_hidden -or !$session.owned_window_hidden -or $session.focused_before_hide -or
    $session.startup_focus_gains -ne 0 -or !$session.window_cleanup.cleanup_succeeded -or
    $session.window_cleanup.original_visible -or !$session.window_cleanup.hidden_for_exit)){
    throw 'Scripted guest did not stay hidden and unfocused.'
 }
 if($Movement -and ($session.movement.failure -or -not $session.movement.cleanup_complete -or
  -not $session.movement.controls_released -or -not $session.movement.client_collision_released -or
  -not $session.movement.server_collision_released -or $session.movement.blocks_written -ne 0 -or
  -not $session.movement.terrain_cells_valid)){throw 'Gameplay movement did not release its controls and ephemeral collision cleanly.'}
 if($Blocks -and ($session.blocks.failure -or -not $session.blocks.cleanup_complete -or -not $session.blocks.controls_released)){throw 'Gameplay block ledger did not save or release controls cleanly.'}
 $passed=$true
}catch{$failure=$_.Exception.Message;throw}
finally{
 if($ownerEnd){
  [void]$ownerEnd.Set()
  if($probeOwner){[void]$probeOwner.WaitForExit(5000);$probeOwner.Dispose()}
  $ownerEnd.Dispose()
 }
 if($null -ne $witness){
  $witness.Lock.Dispose()
  $witness.Reader.Dispose()
  $witness.Map.Dispose()
 }
 if($helper -and -not $helper.HasExited){
  Set-Content -LiteralPath (Join-Path $EvidenceDirectory 'session.stop') -Value 'stop' -Encoding utf8NoBOM
  [void]$helper.WaitForExit(10000)
 }
 [ordered]@{schema=1;kind='minecome_gameplay_guest_session_v1';run=$run;result=$(if($passed){'passed'}else{'failed'});failure=$failure;
  instance=$InstanceDirectory;fixture=$FixturePhase;preload=$PreloadProbe;movement=[bool]$Movement;blocks=[bool]$Blocks;explore=[bool]$Explore;chat=[bool]$Chat;flight=[bool]$Flight;hands=[bool]$Hands;world_blocks=[bool]$WorldBlocks;kcd_connected=$false;normal_client_exit=($helper -and $helper.HasExited -and $helper.ExitCode -eq 0)}|
  ConvertTo-Json|Set-Content -LiteralPath (Join-Path $EvidenceDirectory 'verification.json') -Encoding utf8NoBOM
}
[pscustomobject]@{EvidenceDirectory=$EvidenceDirectory;VerificationFile=(Join-Path $EvidenceDirectory 'verification.json')}
