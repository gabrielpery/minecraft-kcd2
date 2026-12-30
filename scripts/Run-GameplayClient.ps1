#Requires -Version 7.3
# Internal child: persistent guest process, separate from every diagnostic save.
[CmdletBinding()]
param([Parameter(Mandatory)][string]$EvidenceDirectory,[Parameter(Mandatory)][string]$InstanceDirectory,
 [Parameter(Mandatory)][string]$Run,[Parameter(Mandatory)][int]$TargetPid,
 [ValidatePattern('^[1-9][0-9]{0,9}-[1-9][0-9]{0,18}$')][string]$PlayLaunch,
 [long]$WaitPlayWorldUntil=0,
 [ValidateSet('furnace','blast_furnace','smoker')][string]$FurnaceKind='furnace',
 [ValidateSet('0','60','70','90')][int]$MinecraftFps=60,[switch]$GameplaySounds,[switch]$MemoryBridge,
 [switch]$ScriptedWorld,[switch]$SavedTripCheck,[ValidateRange(0,1024)][int]$TravelMetres=0,
 [Parameter(Mandatory)][string]$TargetStart,[Parameter(Mandatory)][long]$Expires,[switch]$RawLayers,
 [switch]$TridentCheck,[switch]$NativeTridentCheck,[switch]$NativeRiptideCheck,[switch]$NativePiercingCheck,
 [ValidateSet('','plain','edge','fire',IgnoreCase=$false)][string]$NativeSweepCheck='',[switch]$NativeFlameCheck,[switch]$HarmingAmmo,[switch]$RideCheck,[switch]$Survival,
 [ValidateSet('leave','recover','verify')][string]$RecoveryStage,
 [Parameter(Mandatory)][string]$JavaHome,[ValidateSet('','create','resume','walking','walking-resume','walking-starts','blocks','blocks-resume','blocks-survival','food','food-resume','food-drinks','food-drinks-resume','drops','drops-resume','drops-keys','crafting','crafting-resume','tnt','tnt-hover','tnt-resume','furnace','furnace-resume','brewing','brewing-resume','chest','chest-resume','hopper-build','hopper-reopen','garden-plant','garden-harvest','swimming','orchard','orchard-oak','orchard-reopen','orchard-oak-reopen','glazing','bed','bed-reopen','bed-life','lava','lava-reopen','generator','chain','chain-stack','chain-reopen','ore','mining','powered-tnt','creeper','sand','sand-reopen','cane','cane-reopen','cooling','heat','travel','travel-reopen','portable','portable-reopen','observer','observer-reopen','pearl','pearl-reopen','throwing','supplies','supplies-reopen','supplies-return','supplies-survey','trail','trail-reopen','trail-graze','bank','bank-reopen','encounters','encounters-reopen','campfire','campfire-reopen','signal-fire','meadow','meadow-reopen','curing','curing-reopen','trading','trading-reopen','rocket-life','boat','boat-reopen','chain-life','display','display-reopen','hitch','hitch-reopen','scute','scute-reopen','wolf','wolf-reopen','pasture','pasture-reopen','horse','horse-reopen','air-wall','ride-edge','ride-edge-reopen','ride','ride-reopen','cart','cart-reopen','rail','rail-reopen','wall','wall-reopen','pick','riptide','riptide-hit','scenery','rocket','volley','volley-reopen','piercing','waypoint','waypoint-reopen','sign-blast','sign','sign-reopen','range','target','scaffold','scaffold-reopen','fishing','powder','powder-reopen','comparator','comparator-resume','piston','piston-resume','irrigation','irrigation-open','water-fill','water-resume','waterlog-fill','waterlog-resume','tools-use','tools-resume','mobs','mobs-resume','mobs-pursuit','mobs-raid','mobs-skeleton','storage','storage-resume','enchanting','enchanting-resume','anvil','anvil-resume','anvil-fall','anvil-edges','anvil-wear','anvil-overflow','grindstone','grindstone-resume','grindstone-mounts','stonecutting','smithing','smithing-resume','respawn','respawn-resume','combat','combat-shield','terrain','terrain-resume','chat','chat-resume','flight','flight-resume','flight-fall','flight-fall-resume','elytra','elytra-offhand','elytra-save','elytra-resume','hands','world-blocks','world-blocks-resume','world-blocks-full','world-blocks-full-resume','shapes','shapes-resume','shapes-materials','shapes-materials-resume','shapes-lights','shapes-lights-resume','shapes-windows','shapes-windows-resume','depth','connected','connected-resume','redstone','redstone-resume','redstone-gates','redstone-gates-resume','redstone-access','redstone-access-resume','redstone-doors','redstone-doors-resume','shape-walking','shape-walking-ladder','shape-walking-plates','player')][string]$FixturePhase='',
 [switch]$Connected,[switch]$Movement,[switch]$Blocks,[switch]$Explore,[switch]$Chat,[switch]$Flight,[switch]$Hands,[switch]$WorldBlocks,[switch]$Combat,[switch]$BowCheck,[switch]$OffhandRanged,[switch]$ProjectileCheck,[switch]$CrossbowCheck,[switch]$DelayedVolley,[switch]$CombatCheck,[switch]$IncomingCombatCheck,[switch]$ShieldGuard,[ValidateSet('unarmed','sword','bow','crossbow')][string]$IncomingWeapon='unarmed',[string]$GroundPatchFile,[switch]$CourtyardCheck,[switch]$ThirdPersonWalkingCheck,[switch]$DropsCheck,[switch]$CraftingCheck,[switch]$FurnaceCheck,[switch]$StorageCheck,[switch]$TradingCheck,[switch]$EnchantingCheck,[switch]$AnvilCheck,[switch]$GrindstoneCheck,[switch]$SmithingCheck,[switch]$AnvilKeyboardCheck,[switch]$ElytraCheck,[switch]$OffhandElytra,[switch]$LandAfterBoost,[switch]$TntCheck,[ValidateSet(0,10,20,30)][int]$TntChainSize=0,[switch]$TntCombatCheck,[switch]$RespawnCheck)
$ErrorActionPreference='Stop'
if($HarmingAmmo -and !$NativeFlameCheck){throw 'HarmingAmmo requires the connected Flame bow fixture.'}
if(($NativeSweepCheck -or $NativeFlameCheck) -and (!$Connected -or !$CombatCheck -or !$Combat -or !$WorldBlocks -or
   $PlayLaunch -or $ScriptedWorld -or $FixturePhase -or $TridentCheck -or $NativeTridentCheck -or
   $NativeRiptideCheck -or ($NativeFlameCheck -and $NativeSweepCheck) -or
   $NativePiercingCheck -or ([bool]$ProjectileCheck -ne [bool]$NativeFlameCheck) -or $CrossbowCheck -or $BowCheck -or $IncomingCombatCheck)){
 throw 'A sword sweep or Flame bow requires a separate connected combat check with WorldBlocks.'
}
if($NativePiercingCheck){
 if(!$Connected -or !$CombatCheck -or !$Combat -or !$WorldBlocks -or $PlayLaunch -or $ScriptedWorld -or $FixturePhase -or
    $TridentCheck -or $NativeTridentCheck -or $NativeRiptideCheck -or $CrossbowCheck -or $BowCheck){
  throw 'NativePiercingCheck requires a separate connected combat check with WorldBlocks.'
 }
 $ProjectileCheck=$true
}
if($NativeRiptideCheck -and (!$Connected -or !$CombatCheck -or !$Combat -or !$Explore -or !$WorldBlocks -or
   $PlayLaunch -or $ScriptedWorld -or $FixturePhase -or $NativeTridentCheck -or $TridentCheck -or
   $CrossbowCheck -or $ProjectileCheck -or $BowCheck)){
 throw 'NativeRiptideCheck requires the connected Explore combat check without Play, standalone or projectile fixtures.'
}
if($NativeTridentCheck){
 if(!$Connected -or !$CombatCheck -or !$Combat -or $PlayLaunch -or $ScriptedWorld -or $FixturePhase -or $TridentCheck -or $CrossbowCheck -or $BowCheck){
  throw 'NativeTridentCheck requires the connected CombatCheck without Play, standalone fixtures or crossbows.'
 }
 $ProjectileCheck=$true
}
if($TridentCheck -and ($Connected -or $PlayLaunch -or $FixturePhase -cne 'combat' -or !$BowCheck -or !$ProjectileCheck -or $CrossbowCheck)){
 throw 'TridentCheck requires isolated -FixturePhase combat -BowCheck -ProjectileCheck without CrossbowCheck.'
}
if($CrossbowCheck){$ProjectileCheck=$true;if(-not $Connected){$BowCheck=$true}}
if($TntCombatCheck){$Combat=$true;$TntCheck=$true}
if($IncomingCombatCheck){$Combat=$true}
if($Combat -or $FixturePhase -in 'combat','combat-shield'){$Combat=$true;$WorldBlocks=$true};if($WorldBlocks){$Hands=$true};if($Hands){$Flight=$true};if($Flight){$Chat=$true}
if($Explore -or $Chat){$Blocks=$true};if($Blocks){$Movement=$true}
$root=Split-Path -Parent $PSScriptRoot
if($RideCheck){
 # The scenario enters Survival through chat. Never provision a supplies world.
 if(!$Connected -or !$WorldBlocks -or !$Explore -or $ScriptedWorld -or $Survival -or $PlayLaunch -or $Combat -or $FixturePhase -or
    $TravelMetres -or $RecoveryStage -or $TntChainSize -or $IncomingWeapon -cne 'unarmed' -or
    ($PSBoundParameters.Keys | Where-Object {$_ -like '*Check' -and $_ -ne 'RideCheck' -and $PSBoundParameters[$_]}) -or
    $Run -cnotmatch '\A[0-9a-f]{32}\z'){throw 'RideCheck requires a separate connected Explore and WorldBlocks run.'}
 . (Join-Path $PSScriptRoot 'GameplayHudProfile.ps1')
 $copy=Resolve-MineComeGameplayPath $InstanceDirectory -InRuntime
 if($copy -ine (Join-Path $root ('runtime/gameplay/ride-'+$Run)) -or (Test-Path -LiteralPath $copy)){
    throw 'Connected minecart checks require a fresh disposable world bound to this run.'
 }
}
if($RecoveryStage){
 . (Join-Path $PSScriptRoot 'GameplayRecoveryEvidence.ps1')
 $InstanceDirectory=Resolve-MineComeRecoveryInstance $InstanceDirectory
}
$supplies=$FixturePhase -cin 'supplies','supplies-reopen','supplies-return','supplies-survey','trail','trail-reopen','trail-graze','bank','bank-reopen','encounters','encounters-reopen','pasture','pasture-reopen'
$survivalStart=$Survival -or $supplies
if($survivalStart){
 if(!$WorldBlocks -or $ScriptedWorld -or ($supplies -and ($Connected -or $PlayLaunch)) -or
    (!$supplies -and (!$Connected -or $FixturePhase)) -or
    ($PSBoundParameters.Keys | Where-Object {$_ -like '*Check' -and $PSBoundParameters[$_]})){
  throw 'Survival requires connected WorldBlocks or the standalone supplies fixture.'
 }
 . (Join-Path $PSScriptRoot 'GameplayHudProfile.ps1')
 $InstanceDirectory=Resolve-MineComeSurvivalInstance $InstanceDirectory
}
$env:JAVA_HOME=$JavaHome
$env:GRADLE_USER_HOME=Join-Path $root 'minecraft/.gradle-user-home'
$arguments=@('-p',(Join-Path $root 'minecraft'),'--offline','--no-daemon','prepareMineComeClient','--console=plain',
 '-PminecomeGameplay',"-PminecomeGameplayInstance=$InstanceDirectory",
 "-PminecomeHudStreamDirectory=$(Join-Path $EvidenceDirectory 'capture')",
 "-PminecomeHudStreamRun=$Run","-PminecomeHudStreamTargetPid=$TargetPid",
 "-PminecomeHudStreamTargetStart=$TargetStart","-PminecomeHudStreamExpiresUtcMs=$Expires")
if(-not $Connected){$arguments+='-PminecomeGameplayStandalone'}
if($survivalStart){$arguments+='-PminecomeGameplaySurvival'}
if($RideCheck){$arguments+='-PminecomeGameplayRideCheck'}
# Interactive standalone launches need the Minecraft window. Scripted fixtures
# and attached guests have their own stop channel and don't need desktop focus.
if($Connected -or $FixturePhase){$arguments+='-PminecomeGameplayHiddenStart'}
if($MemoryBridge){
 if(!$Connected -or !$WorldBlocks -or $FixturePhase){throw 'The memory bridge requires a connected world.'}
 $arguments+='-PminecomeGameplayExchange'
}
if($WaitPlayWorldUntil -and (!$Connected -or !$PlayLaunch -or $WaitPlayWorldUntil -lt 0 -or
   $WaitPlayWorldUntil -gt [DateTimeOffset]::UtcNow.ToUnixTimeMilliseconds()+240000L)){
 throw 'Invalid Play preparation deadline.'
}
if($PlayLaunch){
    $testPreload=!$Connected -and $FixturePhase -in 'create','resume'
    if(!$testPreload -and (!$Connected -or !$WorldBlocks -or !$Explore -or !$Combat -or $ScriptedWorld -or $FixturePhase)){
        throw 'Play launch requires the full interactive profile or an isolated startup check.'
    }
    $arguments+="-PminecomePlayLaunch=$PlayLaunch"
}
if($SavedTripCheck -and !$ScriptedWorld){throw 'Saved trips require an isolated scripted world.'}
if($ScriptedWorld){
    $scriptedCount=[int][bool]$ElytraCheck+[int][bool]$TntCheck+[int]($TravelMetres -gt 0)+[int][bool]$SavedTripCheck+[int][bool]$CourtyardCheck
    if(!$Connected -or !$Explore -or !$WorldBlocks -or $Combat -or $FixturePhase -or
       $scriptedCount -ne 1){throw 'Select one dedicated scripted check.'}
    if($SavedTripCheck){$arguments+='-PminecomeGameplaySavedTrip'}
    $arguments+=@('-PminecomeGameplayScriptedWorld',"-PminecomeGameplayTravelMetres=$TravelMetres")
}
if($GameplaySounds -and $Connected -and $WorldBlocks -and -not $FixturePhase -and
   -not ($PSBoundParameters.Keys | Where-Object {
       $_ -like '*Check' -and $PSBoundParameters[$_] -and !($OffhandElytra -and $_ -eq 'ElytraCheck')
   })){
    $arguments+='-PminecomeGameplaySounds'
}
if($MinecraftFps -ne 60){
    if(!$Connected -or !$WorldBlocks -or !$RawLayers){throw 'Frame rate override requires connected Play.'}
    $arguments+="-PminecomeGameplayFps=$MinecraftFps"
}
if($RawLayers){
    if(!$Connected -or !$WorldBlocks){throw 'Raw layer delivery requires connected WorldBlocks.'}
    $arguments+='-PminecomeGameplayRawLayers'
}
if($FixturePhase.StartsWith('world-blocks-full')){
 if($Connected -or !$WorldBlocks){throw 'Standalone WorldBlocks required.'}
 . (Join-Path $PSScriptRoot 'GameplayHudProfile.ps1')
 $copy=Resolve-MineComeGameplayPath $InstanceDirectory -InRuntime
 $layout=Read-MineComeGameplayJson (Join-Path $copy 'native-depth-fixture.json')
 $expanded=$layout.PSObject.Properties['explore_capacity'] -and $layout.explore_capacity -is [bool] -and $layout.explore_capacity
 $seeds=if($expanded){4095}else{255}
 if($copy -ine $layout.destination_instance -or $layout.source_instance -ieq $copy -or
    $copy -notmatch '[\\/]runtime[\\/]evidence[\\/]build-capacity-[a-f0-9]{32}[\\/]instance$' -or
    !$layout.fixture_only -or !$layout.capacity_fixture -or $expanded -ne [bool]$Explore -or $layout.cells.Count -ne $seeds){
    throw 'Requires a dedicated capacity fixture.'
 }
 # This isolated receiver handles MCV2 and cannot arm host input.
 $arguments+='-PminecomeGameplayRawLayers'
}
if($FixturePhase){$arguments+="-PminecomeGameplayFixture=$FixturePhase"}
if($FurnaceCheck -or $FixturePhase -in 'furnace','furnace-resume'){
    $arguments+="-PminecomeFurnaceKind=$($FurnaceKind.ToLowerInvariant())"
}
if($CourtyardCheck){
 if(!$Connected -or !$WorldBlocks -or !$Explore -or $FixturePhase -or $ThirdPersonWalkingCheck -or $CombatCheck){throw 'Courtyard requires an isolated, connected Play test.'}
 . (Join-Path $PSScriptRoot 'GameplayCourtyard.ps1')
 . (Join-Path $PSScriptRoot 'GameplayHudProfile.ps1')
 $copy=Resolve-MineComeGameplayPath $InstanceDirectory -InRuntime
 $layout=Read-MineComeGameplayJson (Join-Path $copy 'native-depth-fixture.json')
 if($copy -eq (Join-Path $root 'runtime/gameplay/play/instance') -or $copy -ne $layout.destination_instance -or
    $layout.source_instance -eq $copy -or $layout.fixture_only -ne $true -or $layout.kind -cne 'minecome_native_depth_fixture_preparation_v1'){throw 'Disposable walking copy required.'}
 Assert-GameplayCourtyard $layout.cells
 if($ScriptedWorld){Assert-ScriptedCourtyard $root $copy $layout}
 $arguments+='-PminecomeGameplayCourtyardCheck'
}
if($IncomingCombatCheck){if(-not $Connected -or $FixturePhase -or $CombatCheck -or $BowCheck -or $ProjectileCheck -or $ThirdPersonWalkingCheck -or $DropsCheck -or $CraftingCheck -or $FurnaceCheck -or $RespawnCheck -or $TntCheck){throw 'Incoming combat check requires connected Combat without another fixture.'};$arguments+=@('-PminecomeGameplayIncomingCombatCheck',"-PminecomeGameplayIncomingWeapon=$IncomingWeapon")}
if($ShieldGuard){
 if(!$IncomingCombatCheck -or $IncomingWeapon -cnotin @('bow','crossbow')){throw 'ShieldGuard requires an incoming bow or crossbow check.'}
 $arguments+='-PminecomeGameplayShieldGuard'
}
if($BowCheck){if($Connected -or -not $Combat -or $FixturePhase -cne 'combat'){throw 'BowCheck requires isolated standalone combat.'};$arguments+='-PminecomeGameplayBowFixture'}
if($OffhandRanged){
 if(!$BowCheck -or !$ProjectileCheck -or $TridentCheck -or $Connected){throw 'OffhandRanged requires the standalone bow or crossbow projectile fixture.'}
 $arguments+='-PminecomeGameplayOffhandRanged'
}
if($CrossbowCheck){$arguments+=if($Connected){'-PminecomeGameplayCrossbowCheck'}else{'-PminecomeGameplayCrossbowFixture'}}
if($DelayedVolley){
 if($Connected -or !$CrossbowCheck -or $FixturePhase -cne 'combat'){throw 'DelayedVolley requires the standalone CrossbowCheck.'}
 $arguments+='-PminecomeGameplayDelayedVolley'
}
if($TridentCheck){$arguments+='-PminecomeGameplayTridentFixture'}
if($NativeTridentCheck){$arguments+='-PminecomeGameplayTridentCheck'}
if($NativeRiptideCheck){$arguments+='-PminecomeGameplayRiptideCheck'}
if($NativePiercingCheck){$arguments+='-PminecomeGameplayPiercingCheck'}
if($NativeSweepCheck){$arguments+="-PminecomeGameplaySweepCheck=$NativeSweepCheck"}
if($HarmingAmmo){$arguments+='-PminecomeGameplayFlameCheck=strong_harming'}
elseif($NativeFlameCheck){$arguments+='-PminecomeGameplayFlameCheck'}
if($ProjectileCheck){if($Connected){if(-not $CombatCheck){throw 'Connected ProjectileCheck requires CombatCheck.'};$arguments+='-PminecomeGameplayProjectileCheck'}else{if(-not $BowCheck){throw 'Standalone ProjectileCheck requires BowCheck.'};$arguments+='-PminecomeGameplayProjectileFixture'}}
if($CombatCheck){if(-not $Connected -or -not $Combat -or $FixturePhase -or $ThirdPersonWalkingCheck -or $DropsCheck -or $CraftingCheck -or $FurnaceCheck -or $RespawnCheck){throw 'Native combat check requires connected Combat without another fixture.'};$arguments+='-PminecomeGameplayCombatCheck'}
if($RespawnCheck){if(-not $Connected -or -not $WorldBlocks -or $FixturePhase -or $ThirdPersonWalkingCheck -or $DropsCheck -or $CraftingCheck -or $FurnaceCheck){throw "Native respawn check requires connected WorldBlocks without another fixture."};$arguments+="-PminecomeGameplayRespawnCheck"}
if($RecoveryStage){
 if(($Connected -and !$RespawnCheck) -or (!$Connected -and $FixturePhase -cne 'respawn') -or $PlayLaunch -or $ScriptedWorld){
  throw 'RecoveryStage is limited to the isolated respawn check.'
 }
 $arguments+="-PminecomeGameplayRecoveryStage=$RecoveryStage"
}
if($TntCombatCheck){$arguments+='-PminecomeGameplayTntCombatCheck'}
if($TntCheck){if(-not $Connected -or -not $WorldBlocks -or $FixturePhase -or $ThirdPersonWalkingCheck -or $DropsCheck -or $CraftingCheck -or $FurnaceCheck -or $RespawnCheck -or $CombatCheck){throw 'Native TNT check requires connected WorldBlocks without another fixture.'};$arguments+='-PminecomeGameplayTntCheck'}
if($FurnaceCheck){if(-not $Connected -or -not $WorldBlocks -or $FixturePhase -or $ThirdPersonWalkingCheck -or $DropsCheck -or $CraftingCheck){throw "Native furnace check requires connected WorldBlocks without another fixture."};$arguments+="-PminecomeGameplayFurnaceCheck"}
if($ElytraCheck){if(-not $Connected -or -not $WorldBlocks -or $FixturePhase -or $ThirdPersonWalkingCheck -or $DropsCheck -or $CraftingCheck -or $FurnaceCheck -or $StorageCheck -or $TntCheck -or $RespawnCheck -or $CombatCheck -or $IncomingCombatCheck){throw "Native Elytra check requires connected WorldBlocks without another fixture."};$arguments+="-PminecomeGameplayElytraCheck"}
if($OffhandElytra -and (!$ElytraCheck -or $ScriptedWorld)){throw 'OffhandElytra requires the live ElytraCheck HUD session.'}
if($LandAfterBoost -and !$OffhandElytra){throw 'LandAfterBoost requires the offhand Elytra HUD check.'}
if($OffhandElytra){$arguments+="-PminecomeGameplayOffhandElytra"}
if($LandAfterBoost){$arguments+="-PminecomeGameplayLandAfterBoost"}
if($TntChainSize){
 . (Join-Path $PSScriptRoot 'GameplayHudProfile.ps1')
 $copy=Resolve-MineComeGameplayPath $InstanceDirectory -InRuntime
 if(!$Connected -or !$TntCheck -or !$Combat -or !$Explore -or $ScriptedWorld -or $Survival -or $PlayLaunch -or $FixturePhase -or
    ($PSBoundParameters.Keys | Where-Object {$_ -like '*Check' -and $_ -ne 'TntCheck' -and $PSBoundParameters[$_]}) -or
    $Run -cnotmatch '^[0-9a-f]{32}$' -or $copy -ine (Join-Path $root ('runtime/gameplay/chain-'+$Run)) -or
    (Test-Path -LiteralPath $copy)){throw 'Connected TNT chains require a fresh disposable world bound to this run.'}
 $arguments+="-PminecomeGameplayTntChainSize=$TntChainSize"
}
if($TradingCheck){
 . (Join-Path $PSScriptRoot 'GameplayHudProfile.ps1')
 $copy=Resolve-MineComeGameplayPath $InstanceDirectory -InRuntime
 if(!$Connected -or !$WorldBlocks -or !$Explore -or $ScriptedWorld -or $Survival -or $PlayLaunch -or $Combat -or $FixturePhase -or
    ($PSBoundParameters.Keys | Where-Object {$_ -like '*Check' -and $_ -ne 'TradingCheck' -and $PSBoundParameters[$_]}) -or
    $Run -cnotmatch '^[0-9a-f]{32}$' -or $copy -ine (Join-Path $root ('runtime/gameplay/trading-'+$Run)) -or
    (Test-Path -LiteralPath $copy)){throw 'Connected trading requires a fresh disposable world bound to this run.'}
 $arguments+='-PminecomeGameplayTradingCheck'
}
if($StorageCheck){if(-not $Connected -or -not $WorldBlocks -or $FixturePhase -or $ThirdPersonWalkingCheck -or $DropsCheck -or $CraftingCheck -or $FurnaceCheck -or $TntCheck -or $RespawnCheck -or $CombatCheck -or $IncomingCombatCheck){throw "Native storage check requires connected WorldBlocks without another fixture."};$arguments+="-PminecomeGameplayStorageCheck"}
if($AnvilKeyboardCheck -and -not $AnvilCheck){throw 'AnvilKeyboardCheck requires AnvilCheck.'}
if($EnchantingCheck -or $AnvilCheck -or $GrindstoneCheck -or $SmithingCheck){
 if(-not $Connected -or -not $WorldBlocks -or $FixturePhase -or $BowCheck -or $ProjectileCheck -or (([int][bool]$EnchantingCheck + [int][bool]$AnvilCheck + [int][bool]$GrindstoneCheck + [int][bool]$SmithingCheck) -gt 1) -or
    $ThirdPersonWalkingCheck -or $DropsCheck -or $CraftingCheck -or $FurnaceCheck -or $StorageCheck -or
    $ElytraCheck -or $TntCheck -or $RespawnCheck -or $CombatCheck -or $IncomingCombatCheck -or $CourtyardCheck){throw 'SmithingCheck, GrindstoneCheck, AnvilCheck and EnchantingCheck each require their own connected WorldBlocks session.'}
 if($SmithingCheck){$arguments+='-PminecomeGameplaySmithingCheck'}elseif($GrindstoneCheck){$arguments+='-PminecomeGameplayGrindstoneCheck'}elseif($AnvilCheck){$arguments+='-PminecomeGameplayAnvilCheck'}else{$arguments+='-PminecomeGameplayEnchantingCheck'}
 if($AnvilKeyboardCheck){$arguments+='-PminecomeGameplayAnvilKeyboardCheck'}
}
if($CraftingCheck){if(-not $Connected -or -not $WorldBlocks -or $FixturePhase -or $ThirdPersonWalkingCheck -or $DropsCheck){throw "Native crafting check requires connected WorldBlocks without another fixture."};$arguments+="-PminecomeGameplayCraftingCheck"}
if($DropsCheck){if(-not $Connected -or -not $WorldBlocks -or $FixturePhase -or $ThirdPersonWalkingCheck){throw "Native drops check requires connected WorldBlocks without another fixture."};$arguments+="-PminecomeGameplayDropsCheck"}
if($ThirdPersonWalkingCheck){if(-not $Connected -or -not $WorldBlocks -or $FixturePhase){throw 'Native walking check requires connected WorldBlocks without another fixture.'};$arguments+='-PminecomeGameplayThirdPersonWalkingCheck'}
if($Combat){$arguments+='-PminecomeGameplayCombat'}
if($Blocks){$arguments+='-PminecomeGameplayBlocks'}
if($Explore){$arguments+='-PminecomeGameplayExplore'}
if($Chat){$arguments+='-PminecomeGameplayChat'}
if($Flight){$arguments+='-PminecomeGameplayFlight'}
if($Hands){$arguments+='-PminecomeGameplayHands'};if($WorldBlocks){$arguments+='-PminecomeGameplayWorldBlocks'}
if($Movement){if(-not $GroundPatchFile){throw 'Movement requires its persistent captured terrain file.'};$arguments+=@('-PminecomeGameplayMovement',"-PminecomeGameplayGroundFile=$GroundPatchFile")}
$code=1
try{
 . (Join-Path $PSScriptRoot 'GameplayHudProfile.ps1')
 . (Join-Path $PSScriptRoot 'GameplayClientLaunch.ps1')
 $instance=Resolve-MineComeGameplayPath $InstanceDirectory
 if(($NativeTridentCheck -or $NativeRiptideCheck -or $NativePiercingCheck -or $NativeSweepCheck -or $NativeFlameCheck) -and (Test-Path -LiteralPath (Resolve-MineComeGameplayPath $instance -InRuntime))){
    throw 'Native weapon checks require an unused runtime instance.'
 }
 if(!$instance.StartsWith($root+[IO.Path]::DirectorySeparatorChar,[StringComparison]::OrdinalIgnoreCase)){
    throw 'Gameplay instance must stay in the project.'
 }
 if($Connected -and $PlayLaunch){
    $buildOption=Get-MineComeGradlePreparationOption $root $JavaHome
    if($buildOption){$arguments+=$buildOption}
 }
 $timer=[Diagnostics.Stopwatch]::StartNew()
 $prefix="MINECOME_CLIENT_$Run="
 $payload=$null
 & (Join-Path $root 'minecraft/gradlew.bat') @arguments | ForEach-Object {
    if($_.StartsWith($prefix,[StringComparison]::Ordinal)){
        if($null -ne $payload){throw 'Duplicate gameplay launch plan.'}
        $payload=$_.Substring($prefix.Length)
    }else{Write-Output $_}
 }
 if($LASTEXITCODE){throw "Offline client preparation exited with $LASTEXITCODE."}
 $isolatedPhase=if(!$Connected){$FixturePhase}
 $plan=ConvertFrom-MineComeClientPlan $payload $root $instance $Run (Join-Path $EvidenceDirectory 'capture') $TargetPid $TargetStart $Expires -StandaloneFixture $isolatedPhase
 if(($plan.vm -ccontains '-Dminecome.gameplaySurvival=true') -ne $survivalStart){
    throw 'Resolved Survival startup differs from the requested session.'
 }
 if(($plan.vm -ccontains '-Dminecome.gameplayRideCheck=true') -ne [bool]$RideCheck){
    throw 'Resolved minecart check differs from the requested session.'
 }
 # Preparation can take time. Recheck the path before Java opens any save.
 if($RideCheck -and (Test-Path -LiteralPath (Resolve-MineComeGameplayPath (Join-Path $instance 'saves') -InRuntime))){
    throw 'The minecart instance acquired a saves directory during preparation.'
 }
 $resolvedSweep=@($plan.vm | Where-Object {$_ -clike '-Dminecome.gameplaySweepCheck=*'})
 if($resolvedSweep.Count -ne [int][bool]$NativeSweepCheck -or
    ($NativeSweepCheck -and $resolvedSweep[0] -cne "-Dminecome.gameplaySweepCheck=$NativeSweepCheck")){
    throw 'Resolved sweep fixture differs from the requested session.'
 }
 if(($plan.vm -ccontains '-Dminecome.gameplayTridentFixture=true') -ne [bool]$TridentCheck -or
    ($plan.vm -ccontains '-Dminecome.gameplayTridentCheck=true') -ne [bool]$NativeTridentCheck -or
    ($plan.vm -ccontains '-Dminecome.gameplayPiercingCheck=true') -ne [bool]$NativePiercingCheck -or
    ($plan.vm -ccontains '-Dminecome.gameplayFlameCheck=true') -ne [bool]$NativeFlameCheck -or
    ($plan.vm -ccontains '-Dminecome.gameplayFlameHarming=true') -ne [bool]$HarmingAmmo -or
    ($plan.vm -ccontains '-Dminecome.gameplayRiptideCheck=true') -ne [bool]$NativeRiptideCheck){
    throw 'Resolved combat fixture differs from the requested session.'
 }
 $null=[IO.Directory]::CreateDirectory($instance)
 $launch=[Diagnostics.ProcessStartInfo]::new((Join-Path $JavaHome 'bin/java.exe'))
 $launch.UseShellExecute=$false
 $launch.WorkingDirectory=$instance
 $launch.CreateNoWindow=$true
 $launch.RedirectStandardOutput=$true
 $launch.RedirectStandardError=$true
 $launch.WindowStyle=[Diagnostics.ProcessWindowStyle]::Hidden
 foreach($v in @($plan.vm)+@($plan.main)+@($plan.args)){$launch.ArgumentList.Add($v)}
 Write-Output "GAMEPLAY_CLIENT_PREPARED elapsed_ms=$($timer.ElapsedMilliseconds)"
 if($PlayLaunch -and $Connected){
    . (Join-Path $PSScriptRoot 'PlayMineComeHelpers.ps1')
    Wait-MineComePlayClientRelease $EvidenceDirectory $Run $PlayLaunch $TargetPid $TargetStart $WaitPlayWorldUntil
 }
 $process=[Diagnostics.Process]::Start($launch)
 try{
    # Drain both pipes concurrently without routing each Java log line
    # through the PowerShell pipeline on every frame.
    $outCopy=$process.StandardOutput.BaseStream.CopyToAsync([Console]::OpenStandardOutput())
    $errCopy=$process.StandardError.BaseStream.CopyToAsync([Console]::OpenStandardError())
    $process.WaitForExit()
    $null=$outCopy.GetAwaiter().GetResult()
    $null=$errCopy.GetAwaiter().GetResult()
    $code=$process.ExitCode
 }finally{$process.Dispose()}
}
finally{[ordered]@{run=$Run;exit_code=$code;ended_utc=[DateTime]::UtcNow.ToString('o')}|
 ConvertTo-Json|Set-Content -LiteralPath (Join-Path $EvidenceDirectory 'client-exit.json') -Encoding utf8NoBOM}
exit $code
