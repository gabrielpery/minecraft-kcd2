# Exercise the real Survival offer buttons in the connected KCD2 compositor.
[CmdletBinding(DefaultParameterSetName='Live')]
param(
 [Parameter(Mandatory,ParameterSetName='Live')][string]$BundleDirectory,
 [Parameter(Mandatory,ParameterSetName='Live')][int]$ExpectedGamePid,
 [Parameter(ParameterSetName='Live')][switch]$NativeControls,
 [Parameter(ParameterSetName='Live')][string]$JavaHome='C:/Program Files/Java/jdk-24',
 [Parameter(Mandatory,ParameterSetName='Verify')][string]$VerifyEvidenceDirectory
)
. (Join-Path $PSScriptRoot 'powershell7.ps1')
if($PSVersionTable.PSVersion.Major -lt 7){
 $code=Invoke-MineComePowerShell7 -ScriptPath $PSCommandPath -BoundParameters $PSBoundParameters
 if($code -ne 0){throw "Trading check failed with exit code $code"}
 return
}
$ErrorActionPreference='Stop'
Set-StrictMode -Version Latest
. (Join-Path $PSScriptRoot 'GameplayHudProfile.ps1')
. (Join-Path $PSScriptRoot 'GameplayScreenComposition.ps1')
if($PSCmdlet.ParameterSetName -ceq 'Live'){
 . (Join-Path $PSScriptRoot 'KcdToolsProbeHelpers.ps1')
 $probe=Get-MineComeProbeContext
 if($probe.GamePid -ne $ExpectedGamePid){throw 'Different KCD2 tools process.'}
 $saved=$null
 $options=@{BundleDirectory=$BundleDirectory;JavaHome=$JavaHome;WorldBlocks=$true;Explore=$true
            InitialTerrainRadius=1;HideNativeVitals=$true;TradingCheck=$true}
 & (Join-Path $PSScriptRoot 'Start-GameplaySession.ps1') @options | ForEach-Object {
  if($_ -cmatch '^GAMEPLAY_READY run=([a-f0-9]{32}) stop_file=(.+)$'){
   $run=$Matches[1]
   $directory=Resolve-MineComeGameplayPath (Split-Path -Parent $Matches[2]) -InRuntime
   Assert-MineComeProbeContext $probe
   if($NativeControls){
    [IO.File]::WriteAllText((Join-Path $directory 'trading-controls.request'),$run)
    Write-Host 'Click a merchant offer in KCD2. Once the purchase reaches your hotbar, press E to close.'
   }
   # KCD2 Modding Tools 1.5.5 script_bind_2025_01_14, C_ScriptBind_Actor__PlayerSetViewAngles
   # and Scripts/GameRules/SinglePlayer.lua. Face the stall at (2.5, 1.5).
   Invoke-MineComeProbeConsole $probe '#player.actor:PlayerSetViewAngles({x=math.rad(-12),y=0,z=math.rad(-121)})' | Out-Null
  }
  if($_ -cmatch '^GAMEPLAY_SESSION_SAVED evidence=(.+)$'){$saved=$Matches[1]}
  Write-Host $_
 }
 if(!$saved){throw 'Trading check did not save.'}
}else{
 $saved=Resolve-MineComeGameplayPath $VerifyEvidenceDirectory -InRuntime
}
$s=Read-MineComeGameplayJson (Join-Path $saved 'gameplay-session.json')
$v=Read-MineComeGameplayJson (Join-Path $saved 'verification.json')
$m=Read-MineComeGameplayJson (Join-Path $saved 'host-movement.json')
$t=$m.Terminal
$f=$s.fixture
$c=$f.checks
if($c.PSObject.Properties['native_controls'] -and $c.native_controls -isnot [bool]){throw 'Invalid trading input mode.'}
$nativeMode=$c.PSObject.Properties['native_controls'] -and $c.native_controls
if([IO.File]::Exists((Join-Path $saved 'trading-controls.request')) -ne $nativeMode){throw 'Trading controls request and result disagree.'}
if($PSCmdlet.ParameterSetName -eq 'Live' -and [bool]$NativeControls -ne $nativeMode){throw 'Trading input mode differs.'}
$expected='stall,offers,paid'
if($nativeMode){
 $expected='stall,offers,sold,paid'
 if([IO.File]::ReadAllText((Join-Path $saved 'trading-controls.request')) -cne $s.run -or
    $s.input_events_applied -lt 3 -or $c.native_offer -notin 0,1 -or !$c.native_exit -or
    $f.images[2].metadata.screen_kind -cne 'MerchantScreen'){throw 'Host offer selection or E was not confirmed.'}
}
if($v.kind -cne 'minecome_gameplay_kcd_session_v1' -or !$v.trading_check -or $v.scripted_world -or
   !$v.hide_native_vitals -or !$v.explore_profile -or !$v.world_blocks_profile -or $v.run -cne $s.run -or
   $t.run -cne $s.run -or $v.result -cne 'passed' -or !$v.normal_client_exit -or
   $s.failure -or $s.standalone -or $s.producer_failure -or !$s.producer_finished -or !$s.normal_shutdown_requested -or
   $s.stop_reason -cne 'scenario_fixture_complete' -or !$s.controls_released -or !$s.input_connected -or
   !$s.input_armed_seen -or !$s.input_cleanup_complete -or !$s.movement.cleanup_complete -or !$s.blocks.cleanup_complete -or
   $m.Failure -or !$m.ResourcesClosed -or $t.result -cne 'explicit_stop' -or !$t.timers_cancelled -or
   ($t.camera_override_changed -and !$t.camera_restored) -or $t.body_hidden -or !$t.body_restore_dispatched -or
   $m.ViewCount -lt 5 -or $t.applied_seq -le 0){
 throw 'Trading camera, session identity or cleanup differs.'
}
if($m.Hud.Begin.run -cne $s.run -or $m.Hud.Terminal.run -cne $s.run -or !$m.Hud.Terminal.restored -or
   !$m.Hud.Terminal.timers_cancelled){throw 'Native HUD lease or restoration differs.'}
$ownedClips=@('Stats','QAMWeapon','QAMFood')
if($native.PSObject.Properties['hide_native_crosshair'] -and $native.hide_native_crosshair){$ownedClips+='Cursor'}
foreach($clip in $ownedClips){
 $before=@($m.Hud.Begin.clips | Where-Object clip -CEQ $clip)
 $after=@($m.Hud.Terminal.clips | Where-Object clip -CEQ $clip)
 if($before.Count -ne 1 -or $after.Count -ne 1 -or !$before[0].hidden -or $before[0].current_visible -or
    !$after[0].restored -or $after[0].current_visible -ne $before[0].original_visible){
  throw "Native HUD visibility differs for $clip."
 }
}
if(!$s.new_world -or $f.failure -or $f.kind -cne 'minecome_gameplay_scenario_v1' -or $f.mode -cne 'trading-native' -or
   $f.result -cne 'passed' -or $f.world_id -cne $s.world_id -or !$f.actual_minecraft -or $f.standalone_scripted -or
   !$f.scripted_guest_input -or $f.fixture_camera_writes_used -or $f.direct_command_api_used -or
   $f.position_writes_used -or $f.direct_world_inventory_entity_writes -or $f.fixture_entities_spawned -ne 0 -or
   $f.submitted_commands[0] -cne '/gamemode survival' -or ($f.images.stage -join ',') -cne $expected){
 throw 'Expected a fresh connected Survival stall with unmodified merchant data.'
}
foreach($image in $f.images){
 $stage=$image.stage
 $meta=$image.metadata
 $drawn=@($meta.world_mob_details|Where-Object {$_.id -ceq $c.id -and $_.type -ceq 'minecraft:villager' -and $_.health -gt 0})
 if($image.file -cne "trading-native-$stage.png" -or $image.world_file -cne "trading-native-$stage-world.png" -or
    $meta.world_id -cne $f.world_id -or $meta.scenario_fixture_stage -cne $stage -or $meta.frame_format -ne 2 -or
    !$meta.world_block_pixels -or $meta.world_mobs -ne 1 -or $drawn.Count -ne 1 -or $image.hud_pixels -lt 1000 -or
    (Get-FileHash -LiteralPath (Join-Path $saved $image.file)).Hash.ToLowerInvariant() -cne $image.sha256 -or
    (Get-FileHash -LiteralPath (Join-Path $saved $image.world_file)).Hash.ToLowerInvariant() -cne $image.world_sha256){
  throw "Trading world or HUD image differs in $stage."
 }
}
if($f.images[0].metadata.screen -ne 0 -or $f.images[1].metadata.screen_kind -cne 'MerchantScreen' -or
   $f.images[-1].metadata.screen -ne 0 -or $s.blocks.egg_uses -ne 1 -or $s.blocks.mob_interactions -ne 1 -or
   $s.blocks.mob_refusals -or !$c.fletcher -or !$c.id -or $c.offers -ne 2 -or $c.uses -ne 0 -or
   !$c.funded -or $c.item -cnotin 'arrow','flint','emerald' -or $c.quantity -lt 1 -or $c.sales -ne 1 -or
   $c.experience -lt 1 -or !$c.returned_change -or $c.cancelled -or $c.screen_end_utc_ms-$c.screen_start_utc_ms -lt 11000 -or
   $c.walk_after_close_m -lt .15 -or $c.host_after_close_m -lt .15 -or $c.camera_delta_error_m -gt .10){
 throw 'Merchant payment, inventory refund, offer, camera follow or post-trade walking differs.'
}
$screen=Measure-GameplayScreenComposition -NativeLog (Join-Path $saved 'native-hud.log') -Run $s.run -Start $c.screen_start_utc_ms -End $c.screen_end_utc_ms
[ordered]@{schema=1;kind='minecome_native_trading_verification_v1';result='passed';run=$s.run;world_id=$s.world_id
 actual_minecraft=$true;scripted_guest_input=$true;scripted_aim=$true;physical_native_keys_verified=$false
 native_offer_and_exit=$nativeMode;input_events_applied=$s.input_events_applied;native_hud_restored=$true
 physical_mouse_verified=$false;villager=$c.id;item=$c.item;quantity=$c.quantity;sales=$c.sales
 returned_change=$c.returned_change;walk_after_close_m=$c.walk_after_close_m;camera_delta_error_m=$c.camera_delta_error_m
 composited=$screen.composited;reprojected=$screen.reprojected;normal_client_exit=$v.normal_client_exit} |
 ConvertTo-Json -Depth 5 | Set-Content -LiteralPath (Join-Path $saved 'native-trading-verification.json') -Encoding utf8NoBOM
Write-Output "NATIVE_TRADING_PASS item=$($c.item) count=$($c.quantity) composited=$($screen.composited) evidence=$saved"
