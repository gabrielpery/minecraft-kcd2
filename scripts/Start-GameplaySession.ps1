# Sustained HUD/inventory, with an explicit Minecraft walking profile.
[CmdletBinding()]
param([string]$BundleDirectory,[string]$InstanceDirectory,[string]$JavaHome='C:/Program Files/Java/jdk-24',
 [ValidateSet('furnace','blast_furnace','smoker')][string]$FurnaceKind='furnace',
 [ValidateSet('0','60','70','90')][int]$MinecraftFps=60,[switch]$GameplaySounds,[string]$PlayLaunch,[switch]$FileBridge,
 [switch]$PrepareDuringLoad,[switch]$RequireMemoryHeadroom,
 [switch]$ScriptedWorld,[string]$ResumeScriptedFrom,[string]$ResumeBackupDirectory,[ValidateRange(0,1024)][int]$TravelMetres=0,
 [switch]$TridentCheck,[switch]$RiptideCheck,[switch]$PiercingCheck,
 [ValidateSet('','plain','edge','fire',IgnoreCase=$false)][string]$SweepCheck='',[switch]$FlameCheck,[switch]$HarmingAmmo,[switch]$RideCheck,[switch]$Survival,
 [ValidateSet('leave','recover','verify')][string]$RecoveryStage,
 [ValidateRange(0,300)][int]$SmokeSeconds=0,[switch]$PreflightOnly,[switch]$HideNativeVitals,[switch]$Movement,[switch]$Blocks,[switch]$Explore,[switch]$Scenery,[switch]$Chat,[switch]$Flight,[switch]$Hands,[switch]$WorldBlocks,[switch]$Combat,[switch]$CombatCheck,[switch]$IncomingCombatCheck,[switch]$ShieldGuard,[ValidateSet('unarmed','sword','bow','crossbow')][string]$IncomingWeapon='unarmed',[switch]$ProjectileCheck,[switch]$CrossbowCheck,[string]$CombatFixtureRun,[string]$GroundPatchFile,[switch]$CourtyardCheck,[switch]$ThirdPersonWalkingCheck,[switch]$DropsCheck,[switch]$CraftingCheck,[switch]$FurnaceCheck,[switch]$StorageCheck,[switch]$TradingCheck,[switch]$EnchantingCheck,[switch]$AnvilCheck,[switch]$GrindstoneCheck,[switch]$SmithingCheck,[switch]$AnvilKeyboardCheck,[switch]$ElytraCheck,[switch]$OffhandElytra,[switch]$LandAfterBoost,[switch]$TntCheck,[ValidateSet(0,10,20,30)][int]$TntChainSize=0,[switch]$TntCombatCheck,[switch]$RespawnCheck,[ValidateRange(0,1)][int]$InitialTerrainRadius=0,
 [string]$RocketFixtureRun,[switch]$NoCreativeRetaliation)
. (Join-Path $PSScriptRoot 'powershell7.ps1')
if($PSVersionTable.PSVersion.Major -lt 7){
 $code=Invoke-MineComePowerShell7 -ScriptPath $PSCommandPath -BoundParameters $PSBoundParameters
 if($code -ne 0){throw "Gameplay session failed: $code"};return
}
$ErrorActionPreference='Stop';Set-StrictMode -Version Latest
$root=[IO.Path]::GetFullPath((Split-Path -Parent $PSScriptRoot))
. (Join-Path $PSScriptRoot 'GameplayHudProfile.ps1')
. (Join-Path $PSScriptRoot 'KcdToolsProbeHelpers.ps1')
. (Join-Path $PSScriptRoot 'GameplayMovementHost.ps1')
. (Join-Path $PSScriptRoot 'GameplayHudSessionGuard.ps1')
if($TntChainSize){
 if(!$Explore -or $PlayLaunch -or $InstanceDirectory -or $GroundPatchFile -or $SmokeSeconds -or
    $ScriptedWorld -or $Survival -or $ResumeScriptedFrom -or
    ($PSBoundParameters.Keys | Where-Object {$_ -like '*Check' -and $_ -ne 'TntCheck' -and $PSBoundParameters[$_]})){
  throw 'TNT chains require their own connected Explore run in a fresh disposable world.'
 }
 $TntCheck=$true;$Combat=$true;$InitialTerrainRadius=1
}
if($TntCombatCheck){$TntCheck=$true;$Combat=$true;$InitialTerrainRadius=1}
if($ShieldGuard -and (!$IncomingCombatCheck -or $IncomingWeapon -cnotin @('bow','crossbow'))){throw 'ShieldGuard requires an incoming bow or crossbow check.'}
if($IncomingCombatCheck){$InitialTerrainRadius=1}
elseif($IncomingWeapon -cne 'unarmed'){throw 'IncomingWeapon requires IncomingCombatCheck.'}
if($RespawnCheck){$InitialTerrainRadius=1}
if($RecoveryStage -and (!$RespawnCheck -or !$InstanceDirectory -or $PlayLaunch -or $ScriptedWorld)){throw 'RecoveryStage requires its own respawn test instance.'}
if($RecoveryStage){
 . (Join-Path $PSScriptRoot 'GameplayRecoveryEvidence.ps1')
 $InstanceDirectory=Resolve-MineComeRecoveryInstance $InstanceDirectory
}
if($HarmingAmmo -and !$FlameCheck){throw 'HarmingAmmo requires the connected FlameCheck fixture.'}
if($FlameCheck){
 if($CrossbowCheck -or $TridentCheck -or $RiptideCheck -or $PiercingCheck -or $SweepCheck){throw 'Run the Flame bow separately.'}
 $ProjectileCheck=$true
}
if($SweepCheck -and ($ProjectileCheck -or $CrossbowCheck -or $TridentCheck -or $RiptideCheck -or $PiercingCheck)){
 throw 'Run the sword sweep separately from the other weapons.'
}
if($PiercingCheck -and ($TridentCheck -or $RiptideCheck -or $CrossbowCheck)){
 throw 'Piercing uses a separate pair of passive targets.'
}
if($RiptideCheck){
 if($ProjectileCheck -or $TridentCheck){throw 'Riptide cannot share a projectile fixture.'}
 $InitialTerrainRadius=1
}
if($InitialTerrainRadius -eq 1){$Explore=$true}
if($TridentCheck -or $RiptideCheck -or $PiercingCheck -or $SweepCheck -or $FlameCheck){
 if(!$CombatCheck -or $CrossbowCheck -or $PlayLaunch -or $ScriptedWorld -or $CombatFixtureRun -cnotmatch '\A[0-9a-f]{32}\z'){
  throw 'Use Test-KcdCombat.ps1 to own each disposable weapon check.'
 }
 if(!$InstanceDirectory -or (Test-Path -LiteralPath (Resolve-MineComeGameplayPath $InstanceDirectory -InRuntime))){
  if($SweepCheck -or $FlameCheck){throw 'Native enchantment checks require a new disposable instance in runtime.'}
  if($PiercingCheck){throw 'Native Piercing requires a new disposable instance in runtime.'}
  throw 'Native trident checks require a new disposable instance in runtime.'
 }
}
if($CrossbowCheck -or $TridentCheck -or $PiercingCheck){$ProjectileCheck=$true}
if($ProjectileCheck -and -not $CombatCheck){throw 'ProjectileCheck requires the owned CombatCheck.'}
if($CombatCheck -or $TntCombatCheck -or $IncomingCombatCheck){if($CombatFixtureRun -cnotmatch '\A[0-9a-f]{32}\z'){throw 'Use the Test-Kcd combat wrapper to own the isolated NPC lifecycle.'};$Combat=$true}
elseif($CombatFixtureRun){throw 'CombatFixtureRun requires the owned automated combat or TNT combat check.'}
if($CrossbowCheck){
 if($RocketFixtureRun -cnotmatch '\A[0-9a-f]{32}\z' -or $RocketFixtureRun -ceq $CombatFixtureRun -or $PlayLaunch -or $ScriptedWorld){
  throw 'Use Test-KcdCombat -CrossbowCheck with two distinct disposable NPC identities.'
 }
}elseif($RocketFixtureRun){throw 'A firework target requires the connected crossbow check.'}
if($Combat){$WorldBlocks=$true};if($WorldBlocks){$Hands=$true};if($Hands){$Flight=$true};if($Flight){$Chat=$true}
if($RideCheck -and (!$WorldBlocks -or !$Explore -or $PlayLaunch -or $InstanceDirectory -or $GroundPatchFile -or
   $SmokeSeconds -or $ScriptedWorld -or $Combat -or $Survival -or $ResumeScriptedFrom -or $ResumeBackupDirectory -or $TravelMetres -or $PrepareDuringLoad -or
   ($PSBoundParameters.Keys | Where-Object {$_ -like '*Check' -and $_ -ne 'RideCheck' -and $PSBoundParameters[$_]}))){
 throw 'RideCheck requires its own connected Explore and WorldBlocks run with a new automatic world.'
}
if($TradingCheck -and (!$WorldBlocks -or !$Explore -or $PlayLaunch -or $InstanceDirectory -or $GroundPatchFile -or
   $SmokeSeconds -or $ScriptedWorld -or $Combat -or $Survival -or
   ($PSBoundParameters.Keys | Where-Object {$_ -like '*Check' -and $_ -ne 'TradingCheck' -and $PSBoundParameters[$_]}))){
 throw 'TradingCheck requires its own connected Explore and WorldBlocks run with a new automatic world.'
}
if($Scenery -and !$Explore){throw 'Scenery requires Explore.'}
if($Explore -or $Chat){$Blocks=$true};if($Blocks){$Movement=$true}
if($Survival){
 if(!$WorldBlocks -or $ScriptedWorld -or ($PSBoundParameters.Keys | Where-Object {$_ -like '*Check' -and $PSBoundParameters[$_]})){
  throw 'Survival requires connected WorldBlocks without a scripted world or diagnostic fixture.'
 }
 $InstanceDirectory=Resolve-MineComeSurvivalInstance $InstanceDirectory
}
if($IncomingCombatCheck -and ($SmokeSeconds -ne 0 -or $CombatCheck -or $ProjectileCheck -or $TntCheck -or $TntCombatCheck -or $ThirdPersonWalkingCheck -or $DropsCheck -or $CraftingCheck -or $FurnaceCheck -or $RespawnCheck)){throw 'IncomingCombatCheck owns its bounded session; omit other checks/SmokeSeconds.'}
if($CombatCheck -and ($SmokeSeconds -ne 0 -or $ThirdPersonWalkingCheck -or $DropsCheck -or $CraftingCheck -or $FurnaceCheck -or $RespawnCheck)){throw 'CombatCheck owns its bounded session; omit other checks/SmokeSeconds.'}
if($RespawnCheck -and (-not $WorldBlocks -or $SmokeSeconds -ne 0 -or $ThirdPersonWalkingCheck -or $DropsCheck -or $CraftingCheck -or $FurnaceCheck)){throw 'RespawnCheck requires WorldBlocks and owns its bounded duration; omit other checks/SmokeSeconds.'}
if($TntCheck -and (-not $WorldBlocks -or $SmokeSeconds -ne 0 -or $ThirdPersonWalkingCheck -or $DropsCheck -or $CraftingCheck -or $FurnaceCheck -or $RespawnCheck -or $CombatCheck)){throw 'TntCheck requires WorldBlocks and owns its bounded duration; omit other checks/SmokeSeconds.'}
if($FurnaceCheck -and (-not $WorldBlocks -or $SmokeSeconds -ne 0 -or $ThirdPersonWalkingCheck -or $DropsCheck -or $CraftingCheck)){throw "FurnaceCheck requires WorldBlocks and owns its bounded duration; omit other checks/SmokeSeconds."}
if($ElytraCheck -and (-not $WorldBlocks -or $SmokeSeconds -ne 0 -or $ThirdPersonWalkingCheck -or $DropsCheck -or $CraftingCheck -or $FurnaceCheck -or $StorageCheck -or $TntCheck -or $RespawnCheck -or $CombatCheck -or $IncomingCombatCheck)){throw "ElytraCheck requires WorldBlocks and owns its duration; omit other checks/SmokeSeconds."}
if($OffhandElytra -and (!$ElytraCheck -or $ScriptedWorld)){throw 'OffhandElytra requires the live ElytraCheck HUD session.'}
if($LandAfterBoost -and !$OffhandElytra){throw 'LandAfterBoost requires the offhand Elytra HUD check.'}
if($StorageCheck -and (-not $WorldBlocks -or $SmokeSeconds -ne 0 -or $ThirdPersonWalkingCheck -or $DropsCheck -or $CraftingCheck -or $FurnaceCheck -or $TntCheck -or $RespawnCheck -or $CombatCheck -or $IncomingCombatCheck)){throw "StorageCheck requires WorldBlocks and owns its bounded duration; omit other checks/SmokeSeconds."}
if($AnvilKeyboardCheck -and -not $AnvilCheck){throw 'AnvilKeyboardCheck requires AnvilCheck.'}
if(($AnvilCheck -or $EnchantingCheck -or $GrindstoneCheck -or $SmithingCheck) -and (-not $WorldBlocks -or $SmokeSeconds -ne 0 -or (([int][bool]$EnchantingCheck + [int][bool]$AnvilCheck + [int][bool]$GrindstoneCheck + [int][bool]$SmithingCheck) -gt 1) -or
    $ThirdPersonWalkingCheck -or $DropsCheck -or $CraftingCheck -or $FurnaceCheck -or $StorageCheck -or
    $ElytraCheck -or $TntCheck -or $RespawnCheck -or $CombatCheck -or $IncomingCombatCheck -or $CourtyardCheck)){
 throw 'SmithingCheck, GrindstoneCheck, AnvilCheck and EnchantingCheck each require their own connected WorldBlocks session.'
}
if($CraftingCheck -and (-not $WorldBlocks -or $SmokeSeconds -ne 0 -or $ThirdPersonWalkingCheck -or $DropsCheck)){throw "CraftingCheck requires WorldBlocks and owns its bounded duration; omit other checks/SmokeSeconds."}
if($DropsCheck -and (-not $WorldBlocks -or $SmokeSeconds -ne 0 -or $ThirdPersonWalkingCheck)){throw "DropsCheck requires WorldBlocks and owns its bounded duration; omit other checks/SmokeSeconds."}
if($ThirdPersonWalkingCheck -and (-not $WorldBlocks -or $SmokeSeconds -ne 0)){throw 'ThirdPersonWalkingCheck requires WorldBlocks and owns its bounded duration; omit SmokeSeconds.'}
if($CourtyardCheck -and !$ScriptedWorld){
 if(!$Combat -or !$Explore){throw 'Courtyard walking requires Combat and Explore.'}
 Assert-GameplayCourtyardDuration $SmokeSeconds
}
if($HideNativeVitals -and -not $Movement){throw 'HideNativeVitals requires the movement session that owns its cleanup lease.'}
if(-not $Movement -and $GroundPatchFile){throw 'GroundPatchFile requires Movement.'}
if(-not $BundleDirectory){$BundleDirectory=Join-Path $root $(if($Chat){'runtime/hud-compositor-gameplay-chat'}elseif($Blocks){'runtime/hud-compositor-gameplay-blocks'}elseif($Movement){'runtime/hud-compositor-gameplay-movement'}else{'runtime/hud-compositor-gameplay'})}
$installation=Get-MineComeGameplayInstallation -BundleDirectory $BundleDirectory -RequireUnarmed -Movement:$Movement -Blocks:$Blocks -Chat:$Chat
$context=Get-MineComeProbeContext
if($context.GamePath -ine $installation.ToolsExe){throw 'Installed HUD and running game differ.'}
$playDeadline=0L;$playReuse=@{}
if($PlayLaunch){
 if(!$Combat -or !$WorldBlocks -or !$Explore -or !$HideNativeVitals -or $ScriptedWorld -or $SmokeSeconds -or
    !$InstanceDirectory -or $GroundPatchFile -or
    ($PSBoundParameters.Keys|Where-Object {$_ -like '*Check' -and $PSBoundParameters[$_]})){
  throw 'Automatic Play activation requires the interactive gameplay profile.'
 }
 . (Join-Path $PSScriptRoot 'PlayMineComeHelpers.ps1')
 $playReuse=@{PlayInstance=$InstanceDirectory;PlayBundle=$BundleDirectory}
 $playDeadline=Get-MineComePlayDeadline $PlayLaunch $context ([DateTimeOffset]::UtcNow.ToUnixTimeMilliseconds())
}
if($PrepareDuringLoad -and !$playDeadline){throw 'Early build preparation requires a returning Play session with a live world deadline.'}
if($ResumeBackupDirectory -and !$ResumeScriptedFrom){throw 'A backup requires its source evidence.'}
if($ScriptedWorld){
 $scriptedCount=[int][bool]$ElytraCheck+[int][bool]$TntCheck+[int]($TravelMetres -gt 0)+[int][bool]$ResumeScriptedFrom+[int][bool]$CourtyardCheck
 if(!$Explore -or !$WorldBlocks -or $Combat -or (!$CourtyardCheck -and $SmokeSeconds) -or $HideNativeVitals -or
    $scriptedCount -ne 1 -or ($TravelMetres -gt 0 -and $TravelMetres -lt 72) -or
    ($PSBoundParameters.Keys|Where-Object {$_ -like '*Check' -and $_ -notin 'ElytraCheck','TntCheck','CourtyardCheck' -and $PSBoundParameters[$_]})){
    throw 'Select exactly one isolated travel, courtyard, Elytra, TNT or saved trip check without desktop input.'
 }
 if($ResumeScriptedFrom){
    if($InstanceDirectory -or $GroundPatchFile){throw 'Saved trip copies choose their own disposable instance and original terrain.'}
    . (Join-Path $PSScriptRoot 'GameplaySavedTrip.ps1')
    $trip=Get-GameplayTripProof $ResumeScriptedFrom $ResumeBackupDirectory
 }elseif($CourtyardCheck){
    if(!$InstanceDirectory -or $GroundPatchFile -or $SmokeSeconds -ne 36){throw 'Use the scripted camera sweep on a prepared copy.'}
    . (Join-Path $PSScriptRoot 'GameplayCourtyard.ps1')
    $copy=Resolve-MineComeGameplayPath $InstanceDirectory -InRuntime
    $layout=Read-MineComeGameplayJson (Join-Path $copy 'native-depth-fixture.json')
    Assert-ScriptedCourtyard $root $copy $layout
    if(Test-Path -LiteralPath (Join-Path $copy 'logs')){throw 'Prepare an unused scripted sweep copy.'}
 }elseif(!$InstanceDirectory -or (Test-Path -LiteralPath (Resolve-MineComeGameplayPath $InstanceDirectory -InRuntime))){
    throw 'The scripted world requires a new disposable instance in runtime.'
 }
}elseif($TravelMetres -or $ResumeScriptedFrom){throw 'Scripted test parameters require ScriptedWorld.'}
elseif(!$playDeadline -or $PreflightOnly){Assert-GameplayHudSessionUnused $context $installation.ToolsBin @playReuse}
$run=[guid]::NewGuid().ToString('N')
if($RideCheck){
 $InstanceDirectory=Resolve-MineComeGameplayPath (Join-Path $root ('runtime/gameplay/ride-'+$run)) -InRuntime
 if(Test-Path -LiteralPath $InstanceDirectory){throw 'The isolated minecart world already exists.'}
}
if($TradingCheck){
 $InstanceDirectory=Resolve-MineComeGameplayPath (Join-Path $root ('runtime/gameplay/trading-'+$run)) -InRuntime
 if(Test-Path -LiteralPath $InstanceDirectory){throw 'The isolated trading world already exists.'}
}
if($TntChainSize){
 $InstanceDirectory=Resolve-MineComeGameplayPath (Join-Path $root ('runtime/gameplay/chain-'+$run)) -InRuntime
 if(Test-Path -LiteralPath $InstanceDirectory){throw 'The isolated TNT world already exists.'}
}
if($ResumeScriptedFrom){$InstanceDirectory=Join-Path $root ('runtime/gameplay/saved-trip-'+$run)}
if(-not $InstanceDirectory){$InstanceDirectory=Join-Path $root 'runtime/gameplay/instance'}
$InstanceDirectory=[IO.Path]::GetFullPath($InstanceDirectory)
if(-not $InstanceDirectory.StartsWith($root+[IO.Path]::DirectorySeparatorChar,[StringComparison]::OrdinalIgnoreCase)){throw 'Gameplay instance must stay inside the project.'}
if(-not (Test-Path -LiteralPath (Join-Path $JavaHome 'bin/java.exe'))){throw 'Select an installed JDK.'}
$clients=@(Get-CimInstance Win32_Process -Filter "Name='java.exe' OR Name='javaw.exe'"|Where-Object {$_.CommandLine -match 'net\.fabricmc\.devlaunchinjector\.Main' -and $_.CommandLine.IndexOf($root,[StringComparison]::OrdinalIgnoreCase) -ge 0})
if($clients.Count){throw 'A MineCome client is already open; preserving its session.'}
if($PreflightOnly){Write-Output 'GAMEPLAY_SESSION_PREFLIGHT_PASS no_changes=true';return}
$directory=Join-Path $root ('runtime/evidence/gameplay-kcd-'+[DateTime]::UtcNow.ToString('yyyyMMdd-HHmmss')+'-'+$run)
[void][IO.Directory]::CreateDirectory($directory)
$targetStart=$context.GameStartedUtc.ToFileTimeUtc().ToString()
$expires=[DateTimeOffset]::UtcNow.ToUnixTimeMilliseconds()+86400000L
$arm=Join-Path $installation.ToolsBin $installation.Profile.arm_config_relative_path
$renderLog=Join-Path $installation.ToolsBin 'ReShade.log'
# ReShade may still be replacing the previous log during parallel load.
# No run-specific receipt is possible before the arm is published.
$logOffset=$null
$playLogStart=$null
if($PlayLaunch){try{$playLogStart=(Get-Item -LiteralPath $context.GameLog -ErrorAction Stop).Length}catch{}}
$helper=$null;$armText=$null;$armWritten=$false;$passed=$false;$failure=$null;$smokeStop=$false
$hostFollower=$null;$hostProof=$null;$patch=$null;$exchange=$null
$incomingFixtureProbe=$null;$incomingFixtureStarted=$false;$incomingFixtureRemoved=$false
$combatFixtureStarted=$false
$rocketFixtureStarted=$false
$projectileFixtureRemoved=$false
$rocketFixtureRemoved=$false
function Start-GameplayPassiveTarget([string]$FixtureId){
 Assert-MineComeProbeContext $context
 $fixtureOffset=(Get-Item -LiteralPath $context.GameLog).Length
 # A Riptide III contact checks the body at the end of the first step,
 # about three metres from the feet. Keep other targets on the original ray.
 $target=if($RiptideCheck){
  'local len=math.sqrt(d.x*d.x+d.y*d.y);if len<0.99 then return end;local x=p.x+3*d.x/len;local y=p.y+3*d.y/len'
 }else{'local x=h.x+d.x*1.5;local y=h.y+d.y*1.5'}
 $pair=$SweepCheck -or $PiercingCheck -or ($CrossbowCheck -and $FixtureId -ceq $RocketFixtureRun)
 $begin=if($SweepCheck){
  # Adjacent to the first actor, clear of the crosshair and within sword reach.
  "MineCome.GameplayCombatFixturePairBegin('$FixtureId',120000,x,y,p.z,x+d.y*1.12,y-d.x*1.12,p.z)"
 }elseif($pair){
  # Use the same line for a Piercing hit and for checking the exposure
  # of a second actor standing behind the firework's direct target.
  "MineCome.GameplayCombatFixturePairBegin('$FixtureId',120000,h.x+d.x*1.28,h.y+d.y*1.28,p.z,h.x+d.x*2.44,h.y+d.y*2.44,p.z)"
 }else{"MineCome.GameplayCombatFixtureBegin('$FixtureId',120000,x,y,p.z)"}
 Invoke-MineComeProbeConsole $context ("#local p=player:GetWorldPos();local h=player.actor:GetHeadPos();local d=player.actor:GetHeadDir();$target;local ok,why=$begin;System.LogAlways('[MineComeCombatFixtureCall] $FixtureId '..tostring(ok)..' '..tostring(why))")
 $fixtureUntil=[DateTime]::UtcNow.AddSeconds(2);$fixtureSpawned=$false
 do{
  Invoke-MineComeProbeConsole $context ("#System.LogAlways('[MineComeCombatFixtureFlush] $FixtureId')")
  $fixtureReceipts=@(Get-MineComeProbeReceipts (Read-MineComeProbeLog $context $fixtureOffset) 'MineComeCombatFixture' $FixtureId)
  $fixtureSpawned=@($fixtureReceipts|Where-Object {$_.event -ceq 'begin' -and $_.result -ceq 'spawned' -and $_.mode -ceq 'passive' -and $_.active -eq $true -and (!$pair -or $_.target_count -eq 2)}).Count -eq 1
  if($fixtureSpawned){break};Start-Sleep -Milliseconds 25
 }while([DateTime]::UtcNow -lt $fixtureUntil)
 if(-not $fixtureSpawned){throw 'The isolated combat target was not confirmed.'}
 if(!$pair -and !$RiptideCheck -and !$TridentCheck -and !$FlameCheck -and $FixtureId -ceq $CombatFixtureRun){
  # Test-only. Read the existing NPC skeleton on both sides of the HP change.
  Invoke-MineComeProbeConsole $context "#MineCome.GameplayCombatFixtureObserve('$FixtureId')"|Out-Null
 }
}
function Stop-GameplayPassiveTarget([string]$FixtureId){
 $removeOffset=(Get-Item -LiteralPath $context.GameLog).Length
 Invoke-MineComeProbeConsole $context "#MineCome.GameplayCombatFixtureEnd('$FixtureId')"|Out-Null
 $pair=$SweepCheck -or $PiercingCheck -or ($CrossbowCheck -and $FixtureId -ceq $RocketFixtureRun)
 $removeDeadline=[DateTime]::UtcNow.AddSeconds(3)
 do{
  Invoke-MineComeProbeConsole $context "#System.LogAlways('[MineComeProjectileFixtureRemove] $FixtureId')"|Out-Null
  $removedReceipts=@(Get-MineComeProbeReceipts (Read-MineComeProbeLog $context $removeOffset) 'MineComeCombatFixture' $FixtureId)
  $removed=@($removedReceipts|Where-Object {$_.event -ceq 'terminal' -and $_.result -ceq 'explicit_stop' -and $_.removed -eq $true -and $_.path_restored -eq $true -and $_.active -eq $false -and (!$pair -or $_.target_count -eq 2)}).Count -gt 0
  if(-not $removed){Start-Sleep -Milliseconds 50}
 }while(-not $removed -and [DateTime]::UtcNow -lt $removeDeadline)
 if(-not $removed){throw "Owned NPC removal was not confirmed for $FixtureId."}
}
function Remove-GameplayPassiveTarget([string]$FixtureId,[string]$Phase,[int]$ExpectedToken){
 $remove=Read-MineComeGameplayJson (Join-Path $directory "$Phase-fixture-remove.json")
 Assert-GameplayCombatKeys $remove @('schema','kind','world_id','actor_token')
 if(!(Test-GameplayCombatInteger $remove.schema 1 1) -or $remove.kind -isnot [string] -or
    $remove.kind -cne "minecome_native_${Phase}_fixture_remove_v1" -or $remove.world_id -isnot [string] -or
    $remove.world_id -cne $guest.world_id -or !(Test-GameplayCombatInteger $remove.actor_token $ExpectedToken $ExpectedToken)){
  throw 'Projectile fixture removal identity differs.'
 }
 Stop-GameplayPassiveTarget $FixtureId
 $removedText=[ordered]@{schema=1;world_id=$guest.world_id;actor_token=$ExpectedToken;removed=$true}|ConvertTo-Json -Compress
 $removedTemporary=Join-Path $directory "$Phase-fixture-removed.tmp"
 [IO.File]::WriteAllText($removedTemporary,$removedText);[IO.File]::Move($removedTemporary,(Join-Path $directory "$Phase-fixture-removed.json"),$false)
}
function Stop-IncomingCombatFixture {
 if(-not $incomingFixtureStarted -or $script:incomingFixtureRemoved){return}
 Invoke-MineComeProbeConsole $context "#MineCome.GameplayCombatFixtureEnd('$CombatFixtureRun')"|Out-Null
 $until=[DateTime]::UtcNow.AddSeconds(3)
 do{
  Invoke-MineComeProbeConsole $context "#System.LogAlways('[MineComeIncomingFixtureCleanup] $CombatFixtureRun')"|Out-Null
  $records=@(Get-MineComeProbeReceipts (Read-MineComeProbeLog $context $incomingFixtureProbe.Offset) 'MineComeCombatFixture' $CombatFixtureRun)
  $script:incomingFixtureRemoved=@($records|Where-Object {$_.event -ceq 'terminal' -and $_.removed -eq $true -and $_.path_restored -eq $true -and $_.active -eq $false}).Count -gt 0
  if(-not $script:incomingFixtureRemoved){Start-Sleep -Milliseconds 50}
 }while(-not $script:incomingFixtureRemoved -and [DateTime]::UtcNow -lt $until)
 [ordered]@{schema=1;run=$CombatFixtureRun;started=$incomingFixtureStarted;removed=$script:incomingFixtureRemoved;receipts=$records}|ConvertTo-Json -Depth 8|Set-Content -LiteralPath (Join-Path $directory 'incoming-fixture-native.json') -Encoding utf8NoBOM
 if(-not $script:incomingFixtureRemoved){throw 'Incoming combat fixture removal was not confirmed.'}
}
try{
 if($IncomingCombatCheck){$incomingFixtureProbe=New-MineComeProbeRun $context 'incoming-combat-fixture' (Join-Path $root 'kcd2/gameplay/combat_fixture.lua') 'GameplayCombatFixtureBegin'}
 if($ResumeScriptedFrom){New-GameplaySavedTrip $trip $InstanceDirectory $directory $run}
 if($Movement){
  $bindingDirectory=Join-Path $InstanceDirectory 'saves/MineCome-Gameplay/minecome-terrain'
  $cached=Join-Path $bindingDirectory 'ground-patch.json'
  if(Test-Path -LiteralPath $bindingDirectory){
   # A persisted capture keeps its origin across launches. It is not represented
   # as a new capture from this process; the native follower checks local bounds.
   $binding=Read-MineComeGameplayJson (Join-Path $bindingDirectory 'binding.json')
   $data=Read-MineComeGameplayJson $cached;$hash=Get-MineComeGameplayHash $cached
   if($binding.schema -ne 1 -or $binding.kind -cne 'minecome_gameplay_terrain_v1' -or
      $binding.patch_sha256 -cne $hash -or $binding.patch_run -cne $data.run -or
      $data.provenance.kind -cne 'live_kcd_ground_patch' -or $data.provenance.game_exe_hash -ine $context.GameHash){throw 'Saved gameplay terrain identity differs.'}
   if($GroundPatchFile -and (Get-MineComeGameplayHash $GroundPatchFile) -cne $hash){throw 'This save is already bound to different terrain; preserving it.'}
   $patch=[pscustomobject]@{Path=$cached;Hash=$hash;Run=$data.run;Data=$data}
  }else{
   if($playDeadline){throw 'Play preload requires a verified existing terrain binding.'}
   if(-not $GroundPatchFile){
    $capture=@(& (Join-Path $PSScriptRoot 'Test-KcdGroundProbe.ps1') -Patch -WideWalking -Explore:$Explore | ForEach-Object {
     if($_ -isnot [string] -and $_.PSObject.Properties['GroundPatchFile']){$_}elseif($_ -is [string]){Add-Content -LiteralPath (Join-Path $directory 'terrain-capture.log') -Value $_ -Encoding utf8}
    })
    if($capture.Count -ne 1){throw 'No complete live terrain capture.'};$GroundPatchFile=$capture[0].GroundPatchFile
   }
   $patch=Read-HudLiveGroundPatch $GroundPatchFile $root $context -WideWalking
  }
 }
 $arguments=@('-NoProfile','-File',(Join-Path $PSScriptRoot 'Run-GameplayClient.ps1'),'-EvidenceDirectory',$directory,
  '-InstanceDirectory',$InstanceDirectory,'-Run',$run,'-TargetPid',[string]$context.GamePid,'-TargetStart',$targetStart,
  '-Expires',[string]$expires,'-JavaHome',$JavaHome,'-Connected')
 if($WorldBlocks -and !$FileBridge){
  # Bind both sides to exactly one transport before Minecraft starts.
  # Do not switch from a live mapping to an older on-disk snapshot.
  try{$exchange=[MineCome.Probes.GameplayExchange]::new($run)}
  catch [PlatformNotSupportedException],[UnauthorizedAccessException],[IO.IOException]{
   Write-Warning 'Local snapshot transport unavailable. Using the original file bridge for this session.'
  }
  if($exchange){$arguments+='-MemoryBridge'}
 }
 if($PlayLaunch){
  $self=Get-Process -Id $PID
  try{$owner="$PID-$($self.StartTime.ToUniversalTime().ToFileTimeUtc())"}finally{$self.Dispose()}
  $arguments+=@('-PlayLaunch',$owner)
  if($PrepareDuringLoad){$arguments+=@('-WaitPlayWorldUntil',[string]$playDeadline)}
 }
 if($Movement){$arguments+=@('-Movement','-GroundPatchFile',$patch.Path)}
 if($Blocks){$arguments+='-Blocks'}
 if($Explore){$arguments+='-Explore'}
 if($Chat){$arguments+='-Chat'}
 if($Flight){$arguments+='-Flight'}
 if($Hands){$arguments+='-Hands'}
 if($WorldBlocks){$arguments+='-WorldBlocks';$arguments+='-RawLayers'}
 if($Survival){$arguments+='-Survival'}
 if($GameplaySounds -and $SmokeSeconds -eq 0){$arguments+='-GameplaySounds'}
 if($MinecraftFps -ne 60){$arguments+=@('-MinecraftFps',[string]$MinecraftFps)}
 if($Combat){$arguments+='-Combat'}
 if($CombatCheck){$arguments+='-CombatCheck'};if($ProjectileCheck){$arguments+='-ProjectileCheck'};if($CrossbowCheck){$arguments+='-CrossbowCheck'}
 if($TridentCheck){$arguments+='-NativeTridentCheck'}
 if($RiptideCheck){$arguments+='-NativeRiptideCheck'}
 if($PiercingCheck){$arguments+='-NativePiercingCheck'}
 if($SweepCheck){$arguments+=@('-NativeSweepCheck',$SweepCheck)}
 if($FlameCheck){$arguments+='-NativeFlameCheck'}
 if($HarmingAmmo){$arguments+='-HarmingAmmo'}
 if($IncomingCombatCheck){$arguments+=@('-IncomingCombatCheck','-IncomingWeapon',$IncomingWeapon)}
 if($ShieldGuard){$arguments+='-ShieldGuard'}
 if($RespawnCheck){$arguments+='-RespawnCheck'}
 if($RecoveryStage){$arguments+=@('-RecoveryStage',$RecoveryStage)}
 if($TntCheck){$arguments+='-TntCheck'}
 if($TntChainSize){$arguments+=@('-TntChainSize',[string]$TntChainSize)}
 if($TntCombatCheck){$arguments+='-TntCombatCheck'}
 if($FurnaceCheck){$arguments+=@('-FurnaceCheck','-FurnaceKind',$FurnaceKind)}
 if($TradingCheck){$arguments+='-TradingCheck'}
 if($RideCheck){$arguments+='-RideCheck'}
 if($StorageCheck){$arguments+='-StorageCheck'}
 if($EnchantingCheck){$arguments+='-EnchantingCheck'}
 if($AnvilCheck){$arguments+='-AnvilCheck'}
 if($GrindstoneCheck){$arguments+='-GrindstoneCheck'}
 if($SmithingCheck){$arguments+='-SmithingCheck'}
 if($AnvilKeyboardCheck){$arguments+='-AnvilKeyboardCheck'}
 if($ElytraCheck){$arguments+='-ElytraCheck'}
 if($OffhandElytra){$arguments+='-OffhandElytra'}
 if($LandAfterBoost){$arguments+='-LandAfterBoost'}
 if($CraftingCheck){$arguments+='-CraftingCheck'}
 if($DropsCheck){$arguments+='-DropsCheck'}
 if($ScriptedWorld){$arguments+=@('-ScriptedWorld','-TravelMetres',[string]$TravelMetres)}
 if($ResumeScriptedFrom){$arguments+='-SavedTripCheck'}
 if($ThirdPersonWalkingCheck){$arguments+='-ThirdPersonWalkingCheck'}
 if($CourtyardCheck){$arguments+='-CourtyardCheck'}
 $quoted=@($arguments|ForEach-Object {ConvertTo-MineComeWindowsArgument $_})
 $audioCheck=$null
 $checkMixer=$PlayLaunch -and $GameplaySounds -and $SmokeSeconds -eq 0
 if($checkMixer){
  . (Join-Path $PSScriptRoot 'PlayMineComeAudio.ps1')
  Initialize-MineComePlayAudio
 }
 $helper=Start-Process -FilePath (Get-MineComePowerShell7) -ArgumentList ([string]::Join(' ',$quoted)) -WorkingDirectory $root -WindowStyle Hidden -PassThru -RedirectStandardOutput (Join-Path $directory 'client.log') -RedirectStandardError (Join-Path $directory 'client-errors.log')
 if($playDeadline){
  $nextNotice=[DateTime]::UtcNow.AddSeconds(12)
  while($true){
   if($helper.HasExited){throw (Get-GameplayClientError $directory $run 'Minecraft exited during preload.')}
   if([DateTimeOffset]::UtcNow.ToUnixTimeMilliseconds() -ge $playDeadline){throw 'KCD2 did not finish loading. Minecraft will close without opening the save.'}
   if(Test-MineComePlayWorldOnce $context){break}
   if([DateTime]::UtcNow -ge $nextNotice){
    if($PrepareDuringLoad){Write-Host 'Preparing Minecraft. Waiting for KCD2 to finish loading.'}
    elseif([IO.File]::Exists((Join-Path $directory 'play-resources.ready'))){Write-Host 'Minecraft is waiting for the KCD2 player.'}
    else{Write-Host 'KCD2 and Minecraft are still loading.'}
    $nextNotice=[DateTime]::UtcNow.AddSeconds(15)
   }
   Start-Sleep -Milliseconds 500
  }
  # A new ReShade log can briefly be empty during engine initialization.
  # The hidden client cannot open its save before this check succeeds.
  Assert-GameplayHudSessionUnused $context $installation.ToolsBin @playReuse
 }
 if($PlayLaunch){
  Assert-MineComeProbeContext $context
  Assert-MineComeGameplayNoArms $installation.ToolsBin
  if($playDeadline -and [DateTimeOffset]::UtcNow.ToUnixTimeMilliseconds() -ge $playDeadline){throw 'KCD2 player readiness arrived too late.'}
  if($PrepareDuringLoad -and $RequireMemoryHeadroom -and !(Test-MineComePlayHeadroom (Get-MineComePlayMemory $true) $true)){
   throw 'Unattended launch needs 3 GiB available RAM and 6 GiB commit headroom before Minecraft starts.'
  }
  Publish-MineComePlayWorld $directory $run $owner $context.GamePid $targetStart
  if($PrepareDuringLoad){Write-Host 'KCD2 is ready. Minecraft is loading in the background. Keep both windows open.'}
  elseif($playDeadline){Write-Host 'KCD2 is ready. Opening your Minecraft world.'}
 }
 $deadline=[DateTime]::UtcNow.AddSeconds(120);$ready=$null
 $readyPath=Join-Path $directory 'capture/stream-ready.json'
 $guestStart=[Environment]::TickCount64;$pollGame=$guestStart;$nextNotice=$guestStart+7000L
 do{
  if((Test-Path -LiteralPath $readyPath) -and (Test-Path -LiteralPath (Join-Path $directory 'gameplay-ready.json'))){$ready=Get-Content -LiteralPath $readyPath -Raw|ConvertFrom-Json;break}
  if($helper.HasExited){throw (Get-GameplayClientError $directory $run 'Gameplay client exited before readiness.')}
  if($PlayLaunch -and [Environment]::TickCount64 -ge $pollGame){
   if(Test-MineComePlayProcessGone $context.GamePid ([long]$targetStart)){
    throw 'KCD2 closed before the Minecraft HUD was ready. Keep KCD2 and this terminal open until MineCome is ready.'
   }
   $pollGame=[Environment]::TickCount64+400L
   if($pollGame -ge $nextNotice){
    $seconds=[int](([Environment]::TickCount64-$guestStart)/1000)
    Write-Host ("{0} ({1}s) Keep KCD2 and this terminal open." -f (Get-MineComePlayLoadingMessage $directory),$seconds)
    $nextNotice=$pollGame+7000L
   }
  }
  Start-Sleep -Milliseconds 50
 }while([DateTime]::UtcNow -lt $deadline)
 if(-not $ready -or $ready.schema -ne 3 -or $ready.session_kind -cne 'gameplay' -or $ready.run -cne $run -or
  $ready.save -cne 'MineCome-Gameplay' -or $ready.target_pid -ne $context.GamePid -or $ready.target_start_filetime -cne $targetStart -or $ready.expires_utc_ms -ne $expires){throw 'Gameplay stream readiness identity differs.'}
 if($ready.ui_input_protocol -ne $(if($Chat){6}elseif($Blocks){5}elseif($Movement){4}else{3})){throw 'Gameplay input profile differs.'}
 if($ready.frame_format -ne $(if($WorldBlocks){2}else{1}) -or $ready.mapping_bytes -ne (256+1920*1080*12)){throw 'Gameplay frame layout differs.'}
 $producer=Get-Process -Id $ready.producer_pid
 try{if($producer.StartTime.ToUniversalTime().ToFileTimeUtc().ToString() -cne $ready.producer_start_filetime -or $producer.Path -ine (Join-Path $JavaHome 'bin/java.exe')){throw 'Gameplay producer identity changed.'}}finally{$producer.Dispose()}
 if($checkMixer){$audioCheck=Start-MineComePlayAudio $ready.producer_pid $ready.producer_start_filetime $JavaHome}
 if($PlayLaunch -and (Test-MineComePlayProcessGone $context.GamePid ([long]$targetStart))){
  throw 'KCD2 closed just before HUD attachment. Keep both windows open while Minecraft loads.'
 }
 Assert-MineComeProbeContext $context
 if($PlayLaunch){Write-Host 'Minecraft is loaded. Connecting the HUD and controls to KCD2.'}
 if($Movement){
  $guest=Read-MineComeGameplayJson (Join-Path $directory 'gameplay-ready.json')
  if($TntCombatCheck){
   $fixtureOffset=(Get-Item -LiteralPath $context.GameLog).Length
   Invoke-MineComeProbeConsole $context ("#local ok,why=MineCome.GameplayTntCombatFixtureBegin('$CombatFixtureRun',120000);System.LogAlways('[MineComeTntCombatFixtureCall] $CombatFixtureRun '..tostring(ok)..' '..tostring(why))")
   $fixtureUntil=[DateTime]::UtcNow.AddSeconds(2);$fixtureSpawned=$false
   do{
    Invoke-MineComeProbeConsole $context ("#System.LogAlways('[MineComeTntCombatFixtureFlush] $CombatFixtureRun')")
    $fixtureReceipts=@(Get-MineComeProbeReceipts (Read-MineComeProbeLog $context $fixtureOffset) 'MineComeTntCombatFixture' $CombatFixtureRun)
    $fixtureSpawned=@($fixtureReceipts|Where-Object {$_.event -ceq 'begin' -and $_.result -ceq 'spawned' -and @($_.actors).Count -eq 2}).Count -eq 1
    if($fixtureSpawned){break};Start-Sleep -Milliseconds 25
   }while([DateTime]::UtcNow -lt $fixtureUntil)
   if(-not $fixtureSpawned){throw 'The isolated TNT NPCs were not confirmed; combat was not armed.'}
  }
  if($ScriptedWorld -and $ResumeScriptedFrom -and $trip.Glide){
   # The test requires a horizontal glide. A previous downward look would
   # dive straight into the slope before measuring a single lateral step.
   # Same actor binding as Test-KcdExploration, Tools 1.5.5 script_bind_2025_01_14
   # C_ScriptBind_Actor__PlayerSetViewAngles and Scripts/GameRules/SinglePlayer.lua.
   Assert-MineComeProbeContext $context
   Invoke-MineComeProbeConsole $context '#player.actor:PlayerSetViewAngles({x=0,y=0,z=0})' | Out-Null
  }
  $hostFollower=Start-GameplayMovementHost -Context $context -Run $run -WorldId $guest.world_id -Patch $patch -PoseFile (Join-Path $directory 'gameplay-pose.json') -ViewFile (Join-Path $directory 'host-view.json') -ExpiresUtcMs $expires -Blocks:$Blocks -Explore:$Explore -Scenery:$Scenery -TerrainCacheFile (Join-Path $bindingDirectory 'coverage.json') -Flight:$Flight -WorldBlocks:$WorldBlocks -InitialTerrainRadius $InitialTerrainRadius -Combat:$Combat -NoCreativeRetaliation:$NoCreativeRetaliation -Dialogue:([bool]$PlayLaunch) -HideNativeVitals:$HideNativeVitals -Exchange $exchange -MeasureStartFocus:($TravelMetres -gt 0)
  $movementPath=Join-Path $directory 'gameplay-movement-ready.json';$until=[DateTime]::UtcNow.AddSeconds(12)
  while(-not (Test-Path -LiteralPath $movementPath)){
   $state=Get-GameplayMovementHostState $hostFollower
   if($state.Failure -or $state.Stopped){throw "Gameplay follower failed during attachment: $($state.Failure)"}
   if($helper.HasExited -or [DateTime]::UtcNow -gt $until){throw (Get-GameplayClientError $directory $run 'Gameplay terrain attachment did not become ready.')}
   Start-Sleep -Milliseconds 20
  }
  $attached=Read-MineComeGameplayJson $movementPath
  if(-not $attached.ready -or $attached.fixture -or $attached.run -cne $run -or $attached.world_id -cne $guest.world_id -or $attached.patch_sha256 -cne $patch.Hash){throw 'Gameplay movement attachment proof differs.'}
 }
 # A synchronous consumer of the dedicated courtyard test may measure
 # the running guest before the renderer and input channel are attached.
 if($CourtyardCheck){Write-Output "COURTYARD_ATTACHED run=$run directory=$directory"}
 $logOffset=if(Test-Path -LiteralPath $renderLog -PathType Leaf){(Get-Item -LiteralPath $renderLog).Length}else{0L}
 if(!$ScriptedWorld){
 $armText="[HudStream]`nSchema=3`nRun=$run`nTargetPid=$($context.GamePid)`nTargetStart=$targetStart`nProducerPid=$($ready.producer_pid)`nProducerStart=$($ready.producer_start_filetime)`nExpiresUtcMs=$expires`n"
 $file=[IO.FileStream]::new($arm,[IO.FileMode]::CreateNew,[IO.FileAccess]::Write,[IO.FileShare]::Read)
 try{$bytes=[Text.Encoding]::UTF8.GetBytes($armText);$file.Write($bytes,0,$bytes.Length);$file.Flush($true);$armWritten=$true}finally{$file.Dispose()}
 [IO.File]::WriteAllText((Join-Path $directory 'arm.ini'),$armText)
 }elseif(Test-Path -LiteralPath $arm){throw 'Another session armed the native input channel.'}
 $activation=$null
 if($PlayLaunch){
  $activation=New-MineComePlayActivation $renderLog $run $logOffset
  Write-Host 'Minecraft has loaded. Keep KCD2 in front and release the controls to begin automatically.'
 }else{Write-Output "GAMEPLAY_READY run=$run stop_file=$(Join-Path $directory 'session.stop')"}
 if($ScriptedWorld){Write-Output 'SCRIPTED_WORLD testing through the game APIs with desktop capture disabled.'}
 elseif($RiptideCheck){Write-Output 'AUTOMATED_RIPTIDE_CHECK scripted wet trident spin at a native NPC, followed by inventory and walking checks.'}
 elseif($TridentCheck){Write-Output 'AUTOMATED_TRIDENT_CHECK scripted Loyalty throws at a native NPC and scenery, followed by inventory and walking checks.'}
 elseif($PiercingCheck){Write-Output 'AUTOMATED_PIERCING_CHECK one Survival bolt through two native NPCs, followed by inventory and walking checks.'}
 elseif($SweepCheck){Write-Output "AUTOMATED_SWEEP_CHECK $SweepCheck Survival sword against two side-by-side NPCs, then inventory and walking."}
 elseif($FlameCheck){Write-Output 'AUTOMATED_FLAME_CHECK Flame bow and burn damage, then offhand scenery shot, inventory and walking.'}
 elseif($ProjectileCheck){Write-Output 'AUTOMATED_PROJECTILE_CHECK: actual vanilla bow/crossbow arrows against native NPCs and scenery; no physical input or reciprocal native damage claim.'}
 elseif($CombatCheck){Write-Output 'AUTOMATED_COMBAT_CHECK: production native NPC snapshots and vanilla primary melee; no physical input or reciprocal native damage claim.'}
 if($RecoveryStage){Write-Output "AUTOMATED_RECOVERY_CHECK $RecoveryStage, keep KCD2 focused. Gameplay input is scripted."}
 elseif($RespawnCheck){Write-Output 'AUTOMATED_RESPAWN_CHECK: keep KCD2 focused; scripted guest walking, death and a real Respawn-button click verify native relocation and continued play. Physical input is not claimed.'}
 if($TntCheck){Write-Output 'AUTOMATED_TNT_CHECK: actual vanilla priming, chain explosions, owned block destruction and saved cleanup; no physical input or native geometry destruction claim.'}
 if($FurnaceCheck){Write-Output 'AUTOMATED_FURNACE_CHECK: keep KCD2 focused; actual guest UI clicks load fuel/input, smelt and collect output, then save. Physical input is not claimed.'}
 if($ElytraCheck){Write-Output 'AUTOMATED_ELYTRA_CHECK: actual guest glide and inventory hold; no physical input is claimed.'}
 if($TradingCheck){Write-Output 'AUTOMATED_TRADING_CHECK A Survival trade will use the vanilla offer and output buttons. Leave KCD2 in front.'}
 if($RideCheck){Write-Output 'AUTOMATED_RIDE_CHECK A Survival minecart ride will run automatically. Leave KCD2 in front with controls released.'}
 if($StorageCheck){Write-Output 'AUTOMATED_STORAGE_CHECK: keep KCD2 focused; actual guest UI clicks store and retrieve barrel contents, then save. Physical input is not claimed.'}
 if($EnchantingCheck){Write-Output 'AUTOMATED_ENCHANTING_CHECK: scripted Minecraft clicks place the table, load lapis and a tool, select an offer and save. Keep KCD2 focused.'}
 if($SmithingCheck){Write-Output 'AUTOMATED_SMITHING_CHECK Scripted Minecraft clicks upgrade armour and apply a trim. Keep KCD2 focused.'}
 if($GrindstoneCheck){Write-Output 'AUTOMATED_GRINDSTONE_CHECK Scripted Minecraft clicks repair tools, disenchant a book and collect XP. Keep KCD2 focused.'}
 if($AnvilKeyboardCheck){Write-Output 'ANVIL_KEY_CHECK Follow the five Press prompts above the anvil. Wait for each change.'}
 elseif($AnvilCheck){Write-Output 'AUTOMATED_ANVIL_CHECK: scripted Minecraft clicks repair a tool and apply an enchanted book. Keep KCD2 focused.'}
 if($CraftingCheck){Write-Output 'AUTOMATED_CRAFTING_CHECK: keep KCD2 focused; real guest UI clicks craft ingredients/table/tool, verify unused-input return, then save. Physical input is not claimed.'}
 if($DropsCheck){Write-Output 'AUTOMATED_DROPS_CHECK: keep KCD2 focused and controls released; scripted guest actions mine, render and walk to collect a drop, then save. Physical mouse/keys are not claimed.'}
 if($ThirdPersonWalkingCheck){Write-Output 'AUTOMATED_THIRD_PERSON_WALKING_CHECK: keep KCD2 focused and controls released; the guest will test back/front walking, inventory suppression and first-person return, then save and close. Physical keyboard input is not claimed by this check.'}
 if(!$ScriptedWorld -and !$PlayLaunch){
 if($Explore){Write-Output 'Terrain loads ahead as you travel. Unverified ground can pause a step. The save keeps up to 32,768 tiles at their original coordinates.'}
 if($Chat){Write-Output 'T opens Minecraft chat; / opens commands. Type a command and press Enter; Escape cancels. Walking and mining pause while chat is open.'}
 if($Flight){Write-Output 'Elytra: equip in the chest slot, press Space while falling, steer with the mouse, and right-click a held rocket to boost. Inventory holds a glide; captured collision and height limits apply.'}
 if($Hands){Write-Output $(if($WorldBlocks){'Minecraft hands and Steve use the layered HUD stream. F5 requests first/back/front perspective while inventory and chat are closed; the view changes after native camera acknowledgement.'}else{'Minecraft first-person hands and held items share the HUD stream. Inventory hides them; use WorldBlocks for Steve and F5 perspective controls.'})}
 if($Flight){Write-Output 'Creative flight: /gamemode creative, double-tap Space to toggle; Space rises, Shift descends, Ctrl sprints. Flight stays within captured terrain and its vertical limit; F8 saves airborne position.'}
 Write-Output $(if($WorldBlocks){'Use the mouse wheel or 1-9 to select a slot. Right-click to place a supported block or press a button. Left-click to mine. Middle-click to pick the outlined block. E opens inventory and F8 saves. Captured ground occludes blocks. Native scenery depth is used when camera/projection checks match.'}elseif($Blocks){'Focus KCD2 with controls released. Walking, HUD and stone controls activate automatically: right-click places held stone, left-click mines owned stone. E opens inventory; F8 stops and saves. Terrain coverage and owned stone capacity are bounded.'}elseif($Movement){'Focus KCD2 with controls released. Minecraft walking and HUD activate automatically. F8 stops and saves at the last safe position. Walking is limited to the captured terrain; blocks, commands and flight are not connected in this path yet.'}else{'Focus KCD2 with controls released. HUD activates automatically; F8 stops and saves. KCD owns walking; Minecraft commands/flight are not connected yet.'})
 }
 $smokeDeadline=[DateTime]::UtcNow.AddSeconds($SmokeSeconds)
 $scriptedDeadline=$smokeDeadline.AddSeconds(200+.15*[math]::Max(0,$TravelMetres-700))
 while(-not $helper.HasExited){
  if($audioCheck -and $audioCheck.IsCompleted){Show-MineComePlayAudioWarning $audioCheck;$audioCheck=$null}
  if($activation -and [Environment]::TickCount64 -ge $activation.Next){
   Update-MineComePlayActivation $activation
   if($activation.Done){$activation=$null}
  }
  if($ScriptedWorld -and ([DateTime]::UtcNow -gt $scriptedDeadline -or (Test-Path -LiteralPath $arm))){throw 'Scripted world exceeded its duration or encountered an external HUD session.'}
  # Waiting for the initial foreground lease can outlast the passive NPC.
  # The live guest requests its target only once it has an armed first-person view.
  if($CombatCheck -and !$combatFixtureStarted -and (Test-Path -LiteralPath (Join-Path $directory 'combat-fixture-ready.json'))){
   $readyFixture=Read-MineComeGameplayJson (Join-Path $directory 'combat-fixture-ready.json')
   Assert-GameplayCombatKeys $readyFixture @('schema','kind','world_id')
   if($readyFixture.schema -ne 1 -or $readyFixture.kind -cne 'minecome_native_combat_fixture_ready_v1' -or $readyFixture.world_id -cne $guest.world_id){throw 'Combat fixture readiness identity differs.'}
   $combatFixtureStarted=$true
   Start-GameplayPassiveTarget $CombatFixtureRun
  }
  if($IncomingCombatCheck -and -not $incomingFixtureStarted -and (Test-Path -LiteralPath (Join-Path $directory 'incoming-fixture-ready.json'))){
   $readyFixture=Read-MineComeGameplayJson (Join-Path $directory 'incoming-fixture-ready.json')
   Assert-GameplayCombatKeys $readyFixture @('schema','kind','world_id')
   if($readyFixture.schema -ne 1 -or $readyFixture.kind -cne 'minecome_native_incoming_fixture_ready_v1' -or $readyFixture.world_id -cne $guest.world_id){throw 'Incoming fixture readiness identity differs.'}
   $incomingState=Get-GameplayMovementHostState $hostFollower
   if($incomingState.Combat -and $incomingState.Combat.Incoming -and $incomingState.Combat.Incoming.Begin){
    $incomingFixtureStarted=$true
    $incomingMode=if($IncomingWeapon -ceq 'unarmed'){'hostile'}else{'hostile_'+$IncomingWeapon}
    $incomingDistance=if($IncomingWeapon -cin @('bow','crossbow')){6}else{2}
    Invoke-MineComeProbeConsole $context "#local p=player:GetWorldPos();local d=player.actor:GetHeadDir();local len=math.sqrt(d.x*d.x+d.y*d.y);if len>.1 then local x,y,z=p.x+d.x/len*$incomingDistance,p.y+d.y/len*$incomingDistance,p.z;if $incomingDistance==6 then local hits={};local n=Physics.RayWorldIntersection({x=x,y=y,z=z+3},{x=0,y=0,z=-6},16,ent_all,player.id,nil,hits);assert(n==1 and hits[1] and hits[1].pos,'incoming_fixture_ground');z=hits[1].pos.z+.02 end;local ok,why=MineCome.GameplayCombatFixtureBegin('$CombatFixtureRun',60000,x,y,z,'$incomingMode');System.LogAlways('[MineComeIncomingFixtureSpawn] '..tostring(ok)..' '..tostring(why)) end"|Out-Null
    $spawnDeadline=[DateTime]::UtcNow.AddSeconds(2);$spawned=$false
    do{
     Invoke-MineComeProbeConsole $context "#System.LogAlways('[MineComeIncomingFixtureReady] $CombatFixtureRun')"|Out-Null
     $spawnReceipts=@(Get-MineComeProbeReceipts (Read-MineComeProbeLog $context $incomingFixtureProbe.Offset) 'MineComeCombatFixture' $CombatFixtureRun)
     $spawned=@($spawnReceipts|Where-Object {$_.event -ceq 'begin' -and $_.mode -ceq $incomingMode -and $_.active -eq $true}).Count -eq 1
     if(-not $spawned){Start-Sleep -Milliseconds 50}
    }while(-not $spawned -and [DateTime]::UtcNow -lt $spawnDeadline)
    if(-not $spawned){throw 'Incoming hostile spawn was not confirmed; use a horizontal native view.'}
   }
  }
  if($IncomingCombatCheck -and $incomingFixtureStarted -and -not $incomingFixtureRemoved -and (Test-Path -LiteralPath (Join-Path $directory 'incoming-fixture-remove.json'))){
   $remove=Read-MineComeGameplayJson (Join-Path $directory 'incoming-fixture-remove.json')
   Assert-GameplayCombatKeys $remove @('schema','kind','world_id')
   if($remove.schema -ne 1 -or $remove.kind -cne 'minecome_native_incoming_fixture_remove_v1' -or $remove.world_id -cne $guest.world_id){throw 'Incoming fixture removal identity differs.'}
   Stop-IncomingCombatFixture
   $text=[ordered]@{schema=1;world_id=$guest.world_id;removed=$true}|ConvertTo-Json -Compress
   $temporary=Join-Path $directory 'incoming-fixture-removed.tmp';[IO.File]::WriteAllText($temporary,$text);[IO.File]::Move($temporary,(Join-Path $directory 'incoming-fixture-removed.json'),$false)
  }
  if($ProjectileCheck -and -not $projectileFixtureRemoved -and (Test-Path -LiteralPath (Join-Path $directory 'projectile-fixture-remove.json'))){
   if(!$combatFixtureStarted){throw 'Unexpected target removal before combat startup.'}
   Remove-GameplayPassiveTarget $CombatFixtureRun 'projectile' 1
   $projectileFixtureRemoved=$true
   # A wounded actor can flee the fixed aim. Only spawn the fresh firework
   # target once the first removal and path restoration are both confirmed.
   if($CrossbowCheck){
    $rocketFixtureStarted=$true
    Start-GameplayPassiveTarget $RocketFixtureRun
   }
  }
  if($CrossbowCheck -and $projectileFixtureRemoved -and !$rocketFixtureRemoved -and (Test-Path -LiteralPath (Join-Path $directory 'rocket-fixture-remove.json'))){
   Remove-GameplayPassiveTarget $RocketFixtureRun 'rocket' 2
   $rocketFixtureRemoved=$true
  }
  if($hostFollower){
   $stoppingPath=Join-Path $directory 'gameplay-stopping.json'
   if(-not $hostFollower.Final -and (Test-Path -LiteralPath $stoppingPath)){
    $stopping=Read-MineComeGameplayJson $stoppingPath
    if($stopping.schema -ne 1 -or $stopping.kind -cne 'minecome_gameplay_stopping_v1' -or $stopping.run -cne $run){throw 'Gameplay stop notice identity differs.'}
    if($IncomingCombatCheck){Stop-IncomingCombatFixture}
    $hostProof=Stop-GameplayMovementHost $hostFollower
   }
   $state=Get-GameplayMovementHostState $hostFollower
   # The death-drop check alone needs all nine tiles. Refused tiles are
   # never retried by this session, so waiting for input cannot fix them.
   if($RespawnCheck -and $state.Terrain -and $state.Terrain.InitialCaptureRefused -gt 0){
    throw "Respawn check needs the full terrain ring. A capture was refused ($($state.Terrain.LastRefusal)). Missing tiles [$($state.Terrain.InitialCaptureMissing -join ' | ')]."
   }
   # A normal guest shutdown stops pose publication first. Let its existing
   # stop receipt finish; an unexpected follower failure stops/saves the guest.
   if(($state.Failure -or $state.Stopped) -and -not $hostFollower.Final -and -not $smokeStop){throw "Gameplay follower stopped: $($state.Failure)"}
  }
  if($SmokeSeconds -gt 0 -and -not $smokeStop -and [DateTime]::UtcNow -ge $smokeDeadline){
   [IO.File]::WriteAllText((Join-Path $directory 'session.stop'),'automated smoke complete');$smokeStop=$true
  }
  if($smokeStop -and [DateTime]::UtcNow -gt $smokeDeadline.AddSeconds(15)){throw 'Smoke stop did not finish normal save/shutdown.'}
  Start-Sleep -Milliseconds 100
 }
 if($helper.ExitCode -ne 0){throw (Get-GameplayClientError $directory $run "Gameplay client exit code $($helper.ExitCode).")}
 $stream=Get-Content -LiteralPath (Join-Path $directory 'capture/stream-result.json') -Raw|ConvertFrom-Json -Depth 24
 $session=Get-Content -LiteralPath (Join-Path $directory 'gameplay-session.json') -Raw|ConvertFrom-Json -Depth 24
 if($stream.schema -ne 3 -or $stream.result -cne 'stopped' -or $session.run -cne $run -or $session.failure -or
  -not $session.producer_finished -or $session.producer_failure -or -not $session.controls_released -or -not $session.normal_shutdown_requested -or
  $session.memory_bridge -isnot [bool] -or $session.memory_bridge -ne [bool]$exchange -or
  $session.scripted_world -ne [bool]$ScriptedWorld){throw (Get-GameplayClientError $directory $run 'Gameplay publication/save/shutdown proof failed.')}
 # A stopped worker can finish between polls. Surface its reason before
 # looking for a fixture that never had a chance to publish its result.
 if($hostFollower){
  $workerState=Get-GameplayMovementHostState $hostFollower
  if($workerState.Failure){throw "Gameplay follower stopped: $($workerState.Failure)"}
 }
 if($ScriptedWorld){
  if($session.new_world -isnot [bool] -or $session.new_world -ne (!$ResumeScriptedFrom -and !$CourtyardCheck) -or $session.input_connected -or $session.input_armed_seen -or $session.input_events_applied -ne 0 -or
     -not $session.owned_window_hidden -or $armWritten){throw 'Scripted session acquired input or left its isolated world.'}
  if($CourtyardCheck){
   $walk=Read-MineComeGameplayJson (Join-Path $directory 'courtyard-walk.json')
   if($session.world_id -cne $layout.world_id -or $walk.run -cne $run -or $walk.distance -lt 4 -or
      $walk.strides -lt 20 -or $session.world_block_render_frames -le 0){throw 'Scripted courtyard walk incomplete.'}
  }
  if(($TravelMetres -or $ResumeScriptedFrom) -and (!$session.PSObject.Properties['fixture'] -or !$session.fixture)){
   $stage=if($session.PSObject.Properties['interrupted_travel'] -and $session.interrupted_travel -and
             $session.interrupted_travel.PSObject.Properties['stage']){" at stage $($session.interrupted_travel.stage)"}else{''}
   throw "Scripted travel stopped$stage before completing ($($session.stop_reason)). See gameplay-session.json."
  }
  if($ResumeScriptedFrom -and ($session.fixture.kind -cne 'minecome_saved_trip_check_v1' -or $session.fixture.result -cne 'passed' -or
     $session.fixture.run -cne $run -or $session.fixture.source_run -cne $trip.Run -or $session.world_id -cne $trip.WorldId -or
     $session.fixture.restored_digest -cne $trip.Digest -or $session.fixture.restored_tiles -ne $trip.Tiles -or
     !$session.movement.resume_position_restored)){throw 'Saved trip proof incomplete.'}
  if($TravelMetres -and ($session.fixture.kind -cne 'minecome_exploration_check_v1' -or $session.fixture.result -cne 'passed' -or
     $session.fixture.run -cne $run -or $session.fixture.flight_excursion_m -lt $TravelMetres)){throw 'Exploration check incomplete.'}
 }elseif(-not $session.input_connected -or -not $session.input_armed_seen){throw 'Gameplay native input proof failed.'}
 if($Movement -and (-not $session.movement.ready -or $session.movement.failure -or -not $session.movement.cleanup_complete)){throw 'Gameplay movement/save/cleanup proof failed.'}
 if($RideCheck){
  $f=$session.fixture
  if(!$session.new_world -or $session.standalone -or $session.stop_reason -cne 'scenario_fixture_complete' -or
     $f.kind -cne 'minecome_gameplay_scenario_v1' -or $f.mode -cne 'ride-native' -or $f.result -cne 'passed' -or $f.failure -or
     $f.world_id -cne $session.world_id -or !$f.scripted_guest_input -or $f.standalone_scripted -or $f.submitted_commands[0] -cne '/gamemode survival'){
   throw 'Connected minecart check did not complete in its fresh Survival world.'
  }
 }
 if($Blocks -and (-not $session.blocks.ready -or $session.blocks.failure -or -not $session.blocks.cleanup_complete)){throw 'Gameplay block ledger/save proof failed.'}
 if($Combat -and (-not $session.combat.cleanup_complete -or $session.combat.pending -or ($session.combat.PSObject.Properties['failure'] -and $session.combat.failure))){throw 'Gameplay combat cleanup/acknowledgment proof incomplete.'}
 if($Combat -and ($session.combat.projectiles.memory_bridge -isnot [bool] -or $session.combat.projectiles.memory_bridge -ne [bool]$exchange)){
  throw 'Projectile bridge does not match the transport selected for this run.'
 }
 if($TridentCheck){
  $f=$session.fixture
  if(!$projectileFixtureRemoved -or !$session.new_world -or $session.standalone -or
     $f.kind -cne 'minecome_native_combat_fixture_v1' -or $f.world_id -cne $session.world_id -or $f.result -cne 'passed' -or $f.failure -or
     !$f.projectile_check -or !$f.trident_check -or $f.crossbow_check -or !$f.trident_return_verified -or !$f.native_projectile_scenery_verified){
   throw 'Native trident session did not verify the owned NPC, scenery and return.'
  }
 }
 if($ThirdPersonWalkingCheck){
  $f=$session.fixture
  if($f.kind -cne 'minecome_native_third_person_walking_v1' -or $f.result -cne 'passed' -or $f.failure -or -not $f.actual_minecraft -or -not $f.scripted_guest_input -or $f.physical_native_keys_verified -or $f.position_writes_used -or $f.velocity_writes_used -or $f.camera_writes_used -or
   -not $f.back_walking_verified -or -not $f.front_walking_verified -or -not $f.inventory_suppression_verified -or -not $f.first_person_return_verified -or @($f.images).Count -ne 8 -or $session.movement.movement_events -lt 2 -or $session.movement.held_ticks -lt 8 -or -not $session.native_perspective_connected -or $session.native_perspective_last_acknowledged -ne 0){throw 'Native third-person walking acceptance proof incomplete.'}
 }
 if($RecoveryStage){
  Assert-MineComeRecoveryStage -Session $session -Stage $RecoveryStage -Connected
 }elseif($RespawnCheck){
  $f=$session.fixture;$r=$session.respawn;$m=$session.movement
  if($f.kind -cne 'minecome_gameplay_respawn_fixture_v1' -or $f.mode -cne 'respawn-native' -or $f.result -cne 'passed' -or $f.failure -or
   -not $f.actual_minecraft -or $f.standalone_scripted -or $f.native_input_verified -or $f.position_writes_used -or $f.direct_respawn_request_used){throw 'Native respawn fixture identity/scope differs.'}
  foreach($flag in @('construction_placement_verified','death_verified','death_drops_verified','respawn_button_verified','respawn_verified','construction_preserved_verified','walking_after_respawn_verified','render_pixels_verified','client_player_replaced','server_player_replaced')){
   if($f.$flag -ne $true){throw "Native respawn capability missing: $flag"}
  }
  if(-not $r.native_required -or $r.pending -or ($r.PSObject.Properties['failure'] -and $r.failure) -or $f.respawn_epoch -ne 1 -or $f.respawn_pending -or
   $r.death_ack_epoch -ne 1 -or $r.respawn_ack_epoch -ne 1 -or $r.client_rebound_epoch -ne 1 -or
   $m.death_pending -or $m.respawn_pending -or $m.server_respawns -ne 1 -or $m.client_respawns -ne 1 -or $m.death_acknowledged -ne 1 -or $m.respawn_acknowledged -ne 1){throw 'Native respawn replacement/acknowledgment proof incomplete.'}
 }
 if($TntChainSize){
  $f=$session.fixture
  if($f.kind -cne 'minecome_gameplay_scenario_v1' -or $f.mode -cne $(if($TntChainSize -gt 10){'chain-stack-native'}else{'chain-native'}) -or
     $f.result -cne 'passed' -or $f.failure -or !$f.actual_minecraft -or !$f.scripted_guest_input -or $f.standalone_scripted -or
     $f.fixture_camera_writes_used -or $f.position_writes_used -or $f.direct_world_inventory_entity_writes -or
     $session.blocks.tnt.explosions -ne $TntChainSize -or $session.blocks.tnt.frozen_on_stop -or $session.blocks.tnt.active){
   throw 'Connected TNT chain fixture identity or result differs.'
  }
 }elseif($TntCheck){
  if(-not $session.PSObject.Properties['fixture']){throw "Native TNT check ended before completion: stop_reason=$($session.stop_reason). Inspect native-hud.log and gameplay-session.json."}
  $f=$session.fixture
  if($f.kind -cne 'minecome_gameplay_tnt_fixture_v1' -or $f.mode -cne $(if($TntCombatCheck){'tnt-combat-native'}else{'tnt-native'}) -or $f.result -cne 'passed' -or $f.failure -or
   -not $f.actual_minecraft -or $f.standalone_scripted -or $f.native_input_verified -or $f.position_writes_used){throw 'Native TNT fixture identity/scope differs.'}
  foreach($flag in @('tnt_placement_verified','ignition_verified','fuse_verified','chain_reaction_verified','fragile_destruction_verified','resistant_preservation_verified','tool_durability_verified','ledger_removal_verified','render_pixels_verified')){
   if($f.$flag -ne $true){throw "Native TNT capability missing: $flag"}
  }
 }
 if($ElytraCheck){
  if(-not $session.PSObject.Properties['fixture']){throw "Native Elytra check ended before completion: stop_reason=$($session.stop_reason). Inspect native-hud.log and gameplay-session.json."}
  $f=$session.fixture
  if($f.kind -cne 'minecome_gameplay_elytra_fixture_v1' -or $f.mode -cne 'elytra-native' -or $f.result -cne 'passed' -or $f.failure -or
   -not $f.actual_minecraft -or $f.standalone_scripted -or $f.native_input_verified -or $f.position_writes_used){throw 'Native Elytra fixture identity/scope differs.'}
  $required=@('creative_takeoff_verified','glide_verified','glide_pose_verified','inventory_hold_verified','glide_resumed_verified')
  if($LandAfterBoost){$required+=@('rocket_boost_verified','third_person_glide_verified','landing_verified','walking_after_landing_verified')}
  else{$required+='gliding_save_verified'}
  foreach($flag in $required){
   if($f.$flag -ne $true){throw "Native Elytra capability missing: $flag"}
  }
 }
 if($StorageCheck){
  $f=$session.fixture
  if($f.kind -cne 'minecome_gameplay_storage_fixture_v1' -or $f.mode -cne 'storage-native' -or $f.result -cne 'passed' -or $f.failure -or
   -not $f.actual_minecraft -or $f.standalone_scripted -or $f.native_input_verified -or $f.position_writes_used){throw 'Native storage fixture identity/scope differs.'}
  foreach($flag in @('barrel_placement_verified','barrel_open_verified','deposit_verified','inventory_suppression_verified','contents_persistence_verified','retrieval_verified','render_pixels_verified','survival_mining_verified','contents_drops_verified')){
   if($f.$flag -ne $true){throw "Native storage capability missing: $flag"}
  }
 }
 if($GrindstoneCheck){
  . (Join-Path $PSScriptRoot 'GameplayGrindstoneChecks.ps1')
  Assert-GameplayGrindstone -Session $session -Phase 'grindstone-native' -Directory $directory
 }
 if($SmithingCheck){
  . (Join-Path $PSScriptRoot 'GameplaySmithingChecks.ps1')
  Assert-GameplaySmithing -Session $session -Phase 'smithing-native' -Directory $directory
 }
 if($AnvilCheck){
  . (Join-Path $PSScriptRoot 'GameplayAnvilChecks.ps1')
  Assert-GameplayAnvil -Session $session -Phase 'anvil-native' -Directory $directory
 }
 if($EnchantingCheck){
  . (Join-Path $PSScriptRoot 'GameplayEnchantingChecks.ps1')
  Assert-GameplayEnchanting -Session $session -Phase 'enchanting-native' -Directory $directory
 }
 if($FurnaceCheck){
  $f=$session.fixture
  if($f.kind -cne 'minecome_gameplay_furnace_fixture_v1' -or $f.mode -cne 'furnace-native' -or $f.result -cne 'passed' -or $f.failure -or
   -not $f.actual_minecraft -or $f.standalone_scripted -or $f.native_input_verified -or $f.position_writes_used){throw 'Native furnace fixture identity/scope differs.'}
  . (Join-Path $PSScriptRoot 'GameplayFurnaceChecks.ps1')
  Assert-GameplayFurnaceRecipe -Fixture $f -FurnaceKind $FurnaceKind
 }
 if($CraftingCheck){
  $f=$session.fixture
  if($f.kind -cne 'minecome_gameplay_crafting_fixture_v1' -or $f.mode -cne 'crafting-native' -or $f.result -cne 'passed' -or $f.failure -or
   -not $f.actual_minecraft -or $f.standalone_scripted -or $f.native_input_verified -or $f.position_writes_used){throw 'Native crafting fixture identity/scope differs.'}
  foreach($flag in @('inventory_crafting_verified','table_placement_verified','table_open_verified','table_crafting_verified','ingredient_return_verified','inventory_suppression_verified','render_pixels_verified')){
   if($f.$flag -ne $true){throw "Native crafting capability missing: $flag"}
  }
 }
 if($DropsCheck){
  $f=$session.fixture
  if($f.kind -cne 'minecome_gameplay_drops_fixture_v1' -or $f.mode -cne 'drops-native' -or $f.result -cne 'passed' -or $f.failure -or
   -not $f.actual_minecraft -or $f.standalone_scripted -or $f.native_input_verified -or $f.position_writes_used){throw 'Native drop fixture identity/scope differs.'}
  foreach($flag in @('survival_placement_verified','survival_mining_verified','real_drop_verified','drop_ground_collision_verified','render_pixels_verified','walking_pickup_verified','durability_verified')){
   if($f.$flag -ne $true){throw "Native drop capability missing: $flag"}
  }
 }
 if($SmokeSeconds -gt 0 -and (-not $smokeStop -or $session.active_ms -lt $SmokeSeconds*1000)){throw 'Gameplay smoke ended before the requested sustained duration.'}
 $passed=$true
}catch{
 $failure=$_.Exception.Message
 if($PlayLaunch -and !$hostFollower -and $_.Exception.GetBaseException() -is [ComponentModel.Win32Exception]){
  $ended=$false
  try{$ended=Test-MineComePlayProcessGone $context.GamePid ([long]$targetStart)}catch{}
  if(!$ended -and $null -ne $playLogStart){
   try{$ended=Test-MineComePlayWindowClosed (Read-MineComeProbeLog $context $playLogStart)}catch{}
  }
  if($ended){
   $failure="KCD2 closed before the HUD could attach. Keep both windows open during startup. Windows reported $failure"
   throw $failure
  }
 }
 throw
}
finally{
 # The first error brought down the session. Preserve it even when shutdown
 # also lacks an acknowledgement from a dependent subsystem.
 $primaryFailure=$failure
 if($IncomingCombatCheck){try{Stop-IncomingCombatFixture}catch{$passed=$false;$failure=$_.Exception.Message}}
 # The second actor may have spawned even if the console reply failed.
 # Clean up each attempted target independently on interrupted checks.
 if($ProjectileCheck){
  if($rocketFixtureStarted -and !$rocketFixtureRemoved){
   try{Stop-GameplayPassiveTarget $RocketFixtureRun;$rocketFixtureRemoved=$true}
   catch{$passed=$false;$failure=$_.Exception.Message}
  }
  if($combatFixtureStarted -and !$projectileFixtureRemoved){
   try{Stop-GameplayPassiveTarget $CombatFixtureRun;$projectileFixtureRemoved=$true}
   catch{$passed=$false;$failure=$_.Exception.Message}
  }
 }
 if($helper -and -not $helper.HasExited){[IO.File]::WriteAllText((Join-Path $directory 'session.stop'),'launcher cleanup');[void]$helper.WaitForExit(10000)}
 if($hostFollower){
  try{
   $hostProof=Stop-GameplayMovementHost $hostFollower
   if(!$primaryFailure -and $hostProof.Failure){$primaryFailure=$hostProof.Failure}
   $hostProof|ConvertTo-Json -Depth 10|Set-Content -LiteralPath (Join-Path $directory 'host-movement.json') -Encoding utf8NoBOM
   if(-not $hostProof.ResourcesClosed -or -not $hostProof.Terminal -or $hostProof.PoseCount -lt 1 -or $hostProof.Failure){$passed=$false;$failure='Gameplay host cleanup/pose proof incomplete: '+$hostProof.Failure}
   if($passed -and $exchange -and ($hostProof.ViewTiming.Exchange.received -lt $hostProof.PoseCount -or
       $hostProof.ViewTiming.Exchange.published -lt 1 -or
       !(Test-Path -LiteralPath (Join-Path $directory 'gameplay-pose.json') -PathType Leaf) -or
       !(Test-Path -LiteralPath (Join-Path $directory 'gameplay-aim.json') -PathType Leaf) -or
       !(Test-Path -LiteralPath (Join-Path $directory 'host-view.json') -PathType Leaf))){
    $passed=$false;$failure='Gameplay shared snapshots or final archives incomplete.'
   }
   if($Blocks -and -not $WorldBlocks -and (-not $hostProof.Blocks -or -not $hostProof.Blocks.CleanupComplete -or $hostProof.Blocks.Failure)){$passed=$false;$failure='Gameplay native block cleanup proof incomplete.'}
   if($Combat -and (-not $hostProof.Combat -or -not $hostProof.Combat.CleanupComplete -or $hostProof.Combat.Failure)){$passed=$false;$failure='Gameplay native combat cleanup proof incomplete.'}
   if($passed -and $Combat -and $exchange){
    $shots=$hostProof.Combat.Projectiles
    $channel=$hostProof.ViewTiming.Exchange
    if(!$shots.MemoryBridge -or $channel.projectile_requests -ne $shots.Messages -or
       $channel.projectile_replies -ne ($shots.Messages-[int]($shots.Abandoned -gt 0)) -or
       $shots.Timing.Count -ne ($shots.Requests-$shots.Abandoned) -or
       ($channel.projectile_requests -gt 0 -and ![IO.File]::Exists((Join-Path $directory 'projectiles.json'))) -or
       ($channel.projectile_replies -gt 0 -and ![IO.File]::Exists((Join-Path $directory 'host-projectiles.json')))){
     $passed=$false;$failure='Gameplay projectile exchange or final archives incomplete.'
    }
   }
   if($Explore -and (-not $hostProof.Terrain -or -not $hostProof.Terrain.CleanupComplete -or $hostProof.Terrain.Failure)){$passed=$false;$failure='Gameplay native terrain cleanup proof incomplete.'}
  }catch{$passed=$false;$failure='Gameplay host cleanup: '+$_.Exception.Message}
 }
 if($armWritten -and (Test-Path -LiteralPath $arm)){
  if([IO.File]::ReadAllText($arm) -ceq $armText){Remove-Item -LiteralPath $arm}else{$passed=$false;$failure='Arm changed; preserved instead of removing it.'}
 }
 if($exchange){$exchange.Dispose()}
 if($null -ne $logOffset -and (Test-Path -LiteralPath $renderLog)){
  $reader=[IO.FileStream]::new($renderLog,[IO.FileMode]::Open,[IO.FileAccess]::Read,[IO.FileShare]::ReadWrite)
  try{
   if($reader.Length -ge $logOffset -and $reader.Length-$logOffset -le 8MB){
    $reader.Position=$logOffset;$copy=[IO.StreamReader]::new($reader);try{[IO.File]::WriteAllText((Join-Path $directory 'native-hud.log'),$copy.ReadToEnd())}finally{$copy.Dispose()}
   }
  }finally{$reader.Dispose()}
 }
 $cleanupFailure=if($primaryFailure -and $failure -and $failure -cne $primaryFailure){$failure}else{$null}
 if($primaryFailure){$passed=$false;$failure=$primaryFailure}
 [ordered]@{schema=1;kind='minecome_gameplay_kcd_session_v1';run=$run;result=$(if($passed){'passed'}else{'failed'});failure=$failure;cleanup_failure=$cleanupFailure;
  target_pid=$context.GamePid;target_start_filetime=$targetStart;instance=$InstanceDirectory;smoke_seconds=$SmokeSeconds;
  combat_fixture_run=$CombatFixtureRun;projectile_check=[bool]$ProjectileCheck;projectile_fixture_removed=$projectileFixtureRemoved;crossbow_check=[bool]$CrossbowCheck;trident_check=[bool]$TridentCheck;riptide_check=[bool]$RiptideCheck;
  piercing_check=[bool]$PiercingCheck;
  sweep_check=$SweepCheck;
  dialogue_profile=[bool]$PlayLaunch;
  outfit_profile=[bool]$PlayLaunch;
  flame_check=[bool]$FlameCheck;
  flame_harming=[bool]$HarmingAmmo;
  ride_check=[bool]$RideCheck;
  rocket_fixture_run=$RocketFixtureRun;rocket_fixture_started=$rocketFixtureStarted;rocket_fixture_removed=$rocketFixtureRemoved;
  hide_native_crosshair=[bool]$HideNativeVitals;
  memory_bridge=[bool]$exchange;scripted_world=[bool]$ScriptedWorld;courtyard_check=[bool]$CourtyardCheck;saved_trip_check=[bool]$ResumeScriptedFrom;travel_metres=$TravelMetres;minecraft_movement_connected=[bool]($Movement -and $passed);movement_profile=[bool]$Movement;blocks_profile=[bool]$Blocks;explore_profile=[bool]$Explore;chat_profile=[bool]$Chat;flight_profile=[bool]$Flight;hands_profile=[bool]$Hands;world_blocks_profile=[bool]$WorldBlocks;drops_check=[bool]$DropsCheck;crafting_check=[bool]$CraftingCheck;furnace_check=[bool]$FurnaceCheck;storage_check=[bool]$StorageCheck;trading_check=[bool]$TradingCheck;enchanting_check=[bool]$EnchantingCheck;anvil_check=[bool]$AnvilCheck;grindstone_check=[bool]$GrindstoneCheck;smithing_check=[bool]$SmithingCheck;anvil_keyboard_check=[bool]$AnvilKeyboardCheck;elytra_check=[bool]$ElytraCheck;offhand_elytra=[bool]$OffhandElytra;land_after_boost=[bool]$LandAfterBoost;tnt_check=[bool]$TntCheck;tnt_chain_size=$TntChainSize;tnt_combat_check=[bool]$TntCombatCheck;respawn_check=[bool]$RespawnCheck;recovery_stage=$RecoveryStage;combat_profile=[bool]$Combat;combat_check=[bool]$CombatCheck;hide_native_vitals=[bool]$HideNativeVitals;host_command_typing_verified=$false;normal_client_exit=($helper -and $helper.HasExited -and $helper.ExitCode -eq 0)}|
  ConvertTo-Json|Set-Content -LiteralPath (Join-Path $directory 'verification.json') -Encoding utf8NoBOM
}
if(-not $passed){throw $failure}
Write-Output "GAMEPLAY_SESSION_SAVED evidence=$directory"
