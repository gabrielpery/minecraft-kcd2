# Shared verification for disposable connected gameplay scenarios.
function Assert-MineComeConnectedScenario {
 param([Parameter(Mandatory)]$Session,[Parameter(Mandatory)]$Verification,[Parameter(Mandatory)]$Movement,
       [Parameter(Mandatory)][ValidateSet('trading','ride')][string]$Name,
       [Parameter(Mandatory)][string]$Expected)
 $v=$Verification;$s=$Session;$m=$Movement;$t=$m.Terminal;$f=$s.fixture
 $flag=$Name+'_check'
 if($s.run -cnotmatch '\A[0-9a-f]{32}\z' -or
    [IO.Path]::GetFileName($v.instance) -cne ($Name+'-'+$s.run)){
  throw 'Connected scenario does not own this game instance.'
 }
 if($v.kind -cne 'minecome_gameplay_kcd_session_v1' -or !$v.$flag -or $v.scripted_world -or
    !$v.hide_native_vitals -or !$v.explore_profile -or !$v.world_blocks_profile -or $v.run -cne $s.run -or
    $t.run -cne $s.run -or $v.result -cne 'passed' -or !$v.normal_client_exit -or
    $s.failure -or $s.standalone -or $s.producer_failure -or !$s.producer_finished -or !$s.normal_shutdown_requested -or
    $s.stop_reason -cne 'scenario_fixture_complete' -or !$s.controls_released -or !$s.input_connected -or
    !$s.input_armed_seen -or !$s.input_cleanup_complete -or !$s.movement.cleanup_complete -or !$s.blocks.cleanup_complete -or
    $m.Failure -or !$m.ResourcesClosed -or $t.result -cne 'explicit_stop' -or !$t.timers_cancelled -or
    ($t.camera_override_changed -and !$t.camera_restored) -or $t.body_hidden -or !$t.body_restore_dispatched -or
    $m.ViewCount -lt 5 -or $t.applied_seq -le 0){
  throw 'Connected scenario camera, session identity or cleanup differs.'
 }
 if($m.Hud.Begin.run -cne $s.run -or $m.Hud.Terminal.run -cne $s.run -or !$m.Hud.Terminal.restored -or
    !$m.Hud.Terminal.timers_cancelled){throw 'Native HUD lease or restoration differs.'}
 $ownedClips=@('Stats','QAMWeapon','QAMFood')
 # Logs from before crosshair support have no flag or Cursor entries.
 $cursor=$m.Hud.Begin.clips.clip -ccontains 'Cursor' -or $m.Hud.Terminal.clips.clip -ccontains 'Cursor'
 if($v.PSObject.Properties['hide_native_crosshair'] -and
    ($v.hide_native_crosshair -isnot [bool] -or $v.hide_native_crosshair -ne $cursor)){
  throw 'The crosshair setting and native HUD records disagree.'
 }
 if($cursor){$ownedClips+='Cursor'}
 foreach($clip in $ownedClips){
  $before=@($m.Hud.Begin.clips | Where-Object clip -CEQ $clip)
  $after=@($m.Hud.Terminal.clips | Where-Object clip -CEQ $clip)
  if($before.Count -ne 1 -or $after.Count -ne 1 -or !$before[0].hidden -or $before[0].current_visible -or
     !$after[0].restored -or $after[0].current_visible -ne $before[0].original_visible){
   throw "Native HUD visibility differs for $clip."
  }
 }
 if(!$s.new_world -or $f.failure -or $f.kind -cne 'minecome_gameplay_scenario_v1' -or $f.mode -cne "$Name-native" -or
    $f.result -cne 'passed' -or $f.world_id -cne $s.world_id -or !$f.actual_minecraft -or $f.standalone_scripted -or
    !$f.scripted_guest_input -or $f.fixture_camera_writes_used -or $f.direct_command_api_used -or
    $f.position_writes_used -or $f.direct_world_inventory_entity_writes -or $f.fixture_entities_spawned -ne 0 -or
    $f.submitted_commands[0] -cne '/gamemode survival' -or ($f.images.stage -join ',') -cne $expected){
  throw 'Expected a fresh connected Survival scenario with scripted guest input.'
 }
}
