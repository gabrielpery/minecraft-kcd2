#Requires -Version 7.3
# Internal child: persistent guest process, separate from every diagnostic save.
[CmdletBinding()]
param([Parameter(Mandatory)][string]$EvidenceDirectory,[Parameter(Mandatory)][string]$InstanceDirectory,
 [Parameter(Mandatory)][string]$Run,[Parameter(Mandatory)][int]$TargetPid,
 [ValidatePattern('^[1-9][0-9]{0,9}-[1-9][0-9]{0,18}$')][string]$PlayLaunch,
 [ValidateSet('furnace','blast_furnace','smoker')][string]$FurnaceKind='furnace',
 [ValidateSet('0','60','70','90')][int]$MinecraftFps=60,[switch]$GameplaySounds,[switch]$MemoryBridge,
 [switch]$ScriptedWorld,[switch]$SavedTripCheck,[ValidateRange(0,1024)][int]$TravelMetres=0,
 [Parameter(Mandatory)][string]$TargetStart,[Parameter(Mandatory)][long]$Expires,[switch]$RawLayers,
 [Parameter(Mandatory)][string]$JavaHome,[ValidateSet('','create','resume','walking','walking-resume','blocks','blocks-resume','blocks-survival','food','food-resume','food-drinks','food-drinks-resume','drops','drops-resume','drops-keys','crafting','crafting-resume','tnt','tnt-resume','furnace','furnace-resume','brewing','brewing-resume','chest','chest-resume','storage','storage-resume','enchanting','enchanting-resume','anvil','anvil-resume','anvil-fall','anvil-edges','anvil-wear','anvil-overflow','grindstone','grindstone-resume','grindstone-mounts','smithing','smithing-resume','respawn','respawn-resume','combat','combat-shield','terrain','terrain-resume','chat','chat-resume','flight','flight-resume','flight-fall','flight-fall-resume','elytra','elytra-save','elytra-resume','hands','world-blocks','world-blocks-resume','world-blocks-full','world-blocks-full-resume','shapes','shapes-resume','shapes-lights','shapes-lights-resume','depth','connected','connected-resume','redstone','redstone-resume','redstone-gates','redstone-gates-resume','redstone-access','redstone-access-resume','redstone-doors','redstone-doors-resume','shape-walking','shape-walking-ladder','player')][string]$FixturePhase='',
 [switch]$Connected,[switch]$Movement,[switch]$Blocks,[switch]$Explore,[switch]$Chat,[switch]$Flight,[switch]$Hands,[switch]$WorldBlocks,[switch]$Combat,[switch]$BowCheck,[switch]$ProjectileCheck,[switch]$CrossbowCheck,[switch]$CombatCheck,[switch]$IncomingCombatCheck,[ValidateSet('unarmed','sword','bow','crossbow')][string]$IncomingWeapon='unarmed',[string]$GroundPatchFile,[switch]$CourtyardCheck,[switch]$ThirdPersonWalkingCheck,[switch]$DropsCheck,[switch]$CraftingCheck,[switch]$FurnaceCheck,[switch]$StorageCheck,[switch]$EnchantingCheck,[switch]$AnvilCheck,[switch]$GrindstoneCheck,[switch]$SmithingCheck,[switch]$AnvilKeyboardCheck,[switch]$ElytraCheck,[switch]$TntCheck,[switch]$TntCombatCheck,[switch]$RespawnCheck)
$ErrorActionPreference='Stop'
if($CrossbowCheck){$ProjectileCheck=$true;if(-not $Connected){$BowCheck=$true}}
if($TntCombatCheck){$Combat=$true;$TntCheck=$true}
if($IncomingCombatCheck){$Combat=$true}
if($Combat -or $FixturePhase -in 'combat','combat-shield'){$Combat=$true;$WorldBlocks=$true};if($WorldBlocks){$Hands=$true};if($Hands){$Flight=$true};if($Flight){$Chat=$true}
if($Explore -or $Chat){$Blocks=$true};if($Blocks){$Movement=$true}
$root=Split-Path -Parent $PSScriptRoot
$env:JAVA_HOME=$JavaHome
$env:GRADLE_USER_HOME=Join-Path $root 'minecraft/.gradle-user-home'
$arguments=@('-p',(Join-Path $root 'minecraft'),'--offline','runClient','--console=plain',
 '-PminecomeGameplay',"-PminecomeGameplayInstance=$InstanceDirectory",
 "-PminecomeHudStreamDirectory=$(Join-Path $EvidenceDirectory 'capture')",
 "-PminecomeHudStreamRun=$Run","-PminecomeHudStreamTargetPid=$TargetPid",
 "-PminecomeHudStreamTargetStart=$TargetStart","-PminecomeHudStreamExpiresUtcMs=$Expires")
if(-not $Connected){$arguments+='-PminecomeGameplayStandalone'}
# Interactive standalone launches need the Minecraft window. Scripted fixtures
# and attached guests have their own stop channel and don't need desktop focus.
if($Connected -or $FixturePhase){$arguments+='-PminecomeGameplayHiddenStart'}
if($MemoryBridge){
 if(!$Connected -or !$WorldBlocks -or $FixturePhase){throw 'The memory bridge requires a connected world.'}
 $arguments+='-PminecomeGameplayExchange'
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
    $scriptedCount=[int][bool]$ElytraCheck+[int]($TravelMetres -gt 0)+[int][bool]$SavedTripCheck+[int][bool]$CourtyardCheck
    if(!$Connected -or !$Explore -or !$WorldBlocks -or $Combat -or $FixturePhase -or
       $scriptedCount -ne 1){throw 'Select one dedicated scripted check.'}
    if($SavedTripCheck){$arguments+='-PminecomeGameplaySavedTrip'}
    $arguments+=@('-PminecomeGameplayScriptedWorld',"-PminecomeGameplayTravelMetres=$TravelMetres")
}
if($GameplaySounds -and $Connected -and $WorldBlocks -and -not $FixturePhase -and
   -not ($PSBoundParameters.Keys | Where-Object {$_ -like '*Check' -and $PSBoundParameters[$_]})){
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
if($BowCheck){if($Connected -or -not $Combat -or $FixturePhase -cne 'combat'){throw 'BowCheck requires isolated standalone combat.'};$arguments+='-PminecomeGameplayBowFixture'}
if($CrossbowCheck){$arguments+=if($Connected){'-PminecomeGameplayCrossbowCheck'}else{'-PminecomeGameplayCrossbowFixture'}}
if($ProjectileCheck){if($Connected){if(-not $CombatCheck){throw 'Connected ProjectileCheck requires CombatCheck.'};$arguments+='-PminecomeGameplayProjectileCheck'}else{if(-not $BowCheck){throw 'Standalone ProjectileCheck requires BowCheck.'};$arguments+='-PminecomeGameplayProjectileFixture'}}
if($CombatCheck){if(-not $Connected -or -not $Combat -or $FixturePhase -or $ThirdPersonWalkingCheck -or $DropsCheck -or $CraftingCheck -or $FurnaceCheck -or $RespawnCheck){throw 'Native combat check requires connected Combat without another fixture.'};$arguments+='-PminecomeGameplayCombatCheck'}
if($RespawnCheck){if(-not $Connected -or -not $WorldBlocks -or $FixturePhase -or $ThirdPersonWalkingCheck -or $DropsCheck -or $CraftingCheck -or $FurnaceCheck){throw "Native respawn check requires connected WorldBlocks without another fixture."};$arguments+="-PminecomeGameplayRespawnCheck"}
if($TntCombatCheck){$arguments+='-PminecomeGameplayTntCombatCheck'}
if($TntCheck){if(-not $Connected -or -not $WorldBlocks -or $FixturePhase -or $ThirdPersonWalkingCheck -or $DropsCheck -or $CraftingCheck -or $FurnaceCheck -or $RespawnCheck -or $CombatCheck){throw 'Native TNT check requires connected WorldBlocks without another fixture.'};$arguments+='-PminecomeGameplayTntCheck'}
if($FurnaceCheck){if(-not $Connected -or -not $WorldBlocks -or $FixturePhase -or $ThirdPersonWalkingCheck -or $DropsCheck -or $CraftingCheck){throw "Native furnace check requires connected WorldBlocks without another fixture."};$arguments+="-PminecomeGameplayFurnaceCheck"}
if($ElytraCheck){if(-not $Connected -or -not $WorldBlocks -or $FixturePhase -or $ThirdPersonWalkingCheck -or $DropsCheck -or $CraftingCheck -or $FurnaceCheck -or $StorageCheck -or $TntCheck -or $RespawnCheck -or $CombatCheck -or $IncomingCombatCheck){throw "Native Elytra check requires connected WorldBlocks without another fixture."};$arguments+="-PminecomeGameplayElytraCheck"}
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
try{& (Join-Path $root 'minecraft/gradlew.bat') @arguments; $code=$LASTEXITCODE}
finally{[ordered]@{run=$Run;exit_code=$code;ended_utc=[DateTime]::UtcNow.ToString('o')}|
 ConvertTo-Json|Set-Content -LiteralPath (Join-Path $EvidenceDirectory 'client-exit.json') -Encoding utf8NoBOM}
exit $code
