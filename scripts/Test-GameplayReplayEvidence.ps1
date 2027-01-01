#Requires -Version 7.3
# No game, user world, real receipt directory or installed add-on is needed.
Set-StrictMode -Version Latest
$ErrorActionPreference='Stop'
. (Join-Path $PSScriptRoot 'GameplayReplayEvidence.ps1')
$run='ab'*16
$world='bdcfddd1-60ef-4fe3-94ed-47f10344b53e'
$target=@{target_pid=1240;target_start_filetime='134431049255997942'}
$controller=$target+@{schema=1;kind='minecome_gameplay_kcd_session_v1';run=$run;result='passed';failure=$null;cleanup_failure=$null
    normal_client_exit=$true;memory_bridge=$true;minecraft_movement_connected=$true;movement_profile=$true;blocks_profile=$true
    explore_profile=$true;world_blocks_profile=$true;chat_profile=$true;flight_profile=$true;hands_profile=$true
    hide_native_vitals=$true;hide_native_crosshair=$true;scripted_world=$false;combat_fixture_run='';rocket_fixture_run=''
    recovery_stage='';travel_metres=0;tnt_chain_size=0;offhand_elytra=$false;land_after_boost=$false;combat_profile=$true;combat_check=$false}
$terminal=@{schema=1;run=$run;event='terminal';active=$false;timers_cancelled=$true;result='explicit_stop'}
$hud=$terminal.Clone()
$hud.result='requested_end';$hud.restored=$true
$hud.clips=@(foreach ($name in 'Stats','QAMWeapon','QAMFood','Cursor') {
    @{clip=$name;original_visible=($name -ne 'Cursor');current_visible=($name -ne 'Cursor');restored=$true}
})
$released=@{schema=1;run=$run;world_id=$world;ready=$true;cleanup_complete=$true;controls_released=$true;failure=$null}
$summary=@{schema=1;kind='minecome_gameplay_session_v1';run=$run;world_id=$world;save='MineCome-Gameplay';standalone=$false
    scripted_world=$false;world_blocks_enabled=$true;kcd_movement_connected=$true;input_connected=$true;input_armed_seen=$true
    controls_released=$true;normal_shutdown_requested=$true;stop_reason='stop_requested'}
$guest=$summary+@{failure=$null;memory_bridge=$true;persistent_world=$true;blocks_enabled=$true;combat_enabled=$true
    producer_finished=$true;producer_failure=$null;input_cleanup_complete=$true;death_exit_confirmed=$false
    window_cleanup=@{cleanup_succeeded=$true;window_identity_verified=$true;hidden_for_exit=$true}
    input=@{closed_ack_failure='none';closed_ack_written_utc_ms=1798631554956};capture=@{pending_slots=0}
    input_events_applied=3;focus_pauses=1;focus_resumes=1;chat_input=@{enabled=$true;held_edit_keys=0}
    movement=$released+@{kind='minecome_gameplay_movement_v1';fixture=$false;client_collision_released=$true;server_collision_released=$true
        travel_pending=$false;respawn_pending=$false;client_advance_pending=$false;terrain_transition=$false;terrain_failure=$null
        terrain_cells_valid=$true;terrain_generation=2;terrain_client_generation=2;terrain_server_generation=2;terrain_tiles=3
        terrain_digest='a'*64;respawn_epoch=0;death_pending=$false;death_acknowledged=0;respawn_acknowledged=0}
    respawn=@{native_required=$true;pending=$false;death_ack_epoch=0;respawn_ack_epoch=0;client_arrived_epoch=0;client_rebound_epoch=0}
    blocks=$released+@{kind='minecome_gameplay_blocks_controller_v1';world_blocks=$true;pending=$false;revision=12;persisted_revision=12
        tnt=@{active=0;cleanup_complete=$true;failure=$null};equipment_press=$false
        food_use=@{controls_released=$true};shield_use=@{controls_released=$true};rocket_use=@{controls_released=$true}
        ranged_use=@{active=$false;held=$false;cancel_pending=$false;crossbow_fire_pending=$false;experimental_fixture_only=$false}}
    combat=@{enabled=$true;standalone=$false;ready=$false;pending=$false;cleanup_complete=$true;controls_released=$true;incoming_pending=0
        incoming_arrow_adapters_active=0;terrain_generation=2;projectiles=@{pending=$false;cleanup_complete=$true};blasts=@{pending=$false;cleanup_complete=$true}}}
$shots=@{Pending=$false;CleanupComplete=$true;TemporaryClean=$true;Abandoned=0}
$nativeHost=@{Stopped=$true;Stage='stopped';Failure=$null;ResourcesClosed=$true;Blocks=$null;PoseCount=7;ViewCount=3;LastPoseSequence=8
    Begin=@{schema=1;run=$run;event='begin';result='ready';active=$true;body_hidden=$true}
    Terminal=$terminal+@{pose_seq=8;applied_seq=8;control_state_changed=$false;body_visible_baseline_owned=$true;body_hidden=$false
        body_restore_dispatched=$true;camera_override_changed=$false;camera_restored=$false}
    Terrain=@{Run=$run;CleanupComplete=$true;Failure=$null;Pending=$false;Generation=2;TileCount=3;CoverageDigest='a'*64;Terminal=$terminal}
    Hud=@{Terminal=$hud}
    Combat=@{Run=$run;Failure=$null;CleanupComplete=$true;TemporaryClean=$true
        Terminal=$terminal+@{lock_policy_active=$false;lock_policy_restored=$true};Projectiles=$shots;Blasts=$shots
        Incoming=@{Enabled=$true;Pending=0;AppliedPending=0;Failure=$null;CleanupComplete=$true
            Terminal=@{schema=1;run=$run;event='terminal';reason='explicit_stop';restored=$true;cvars_restored=$true;buff_restored=$true
                death_protection_restored=$true;bleeding_protection_restored=$true;health_restored=$true}}}}
$producer=$target+@{schema=3;session_kind='gameplay';run=$run;pid=555;producer_pid=555;producer_start_filetime='134431050521563006'
    expires_utc_ms=1798717838696;frame_format=2;save='MineCome-Gameplay';source_kind='minecraft_vanilla_ui_stream_v1';ui_input_protocol=6
    ui_input_live_mouse=$true;ui_input_fixture=$false;ui_input_delay_fixture=$false;ui_input_pointer_fixture=$false
    ui_input_stone_fixture=$false;ui_input_stone_bridge=$false;ui_input_aimed_stone_bridge=$false;ui_input_stone_live=$false
    ui_input_background_trial=$false;ui_input_offscreen_presentation=$false;ui_input_offscreen_trial=$false;result='stopped'
    closed_published=$true;mapping_unmapped=$true;mapping_handle_closed=$true;mutex_handle_closed=$true;published_frames=15;lab_evidence=$summary}
$arm=@('[HudStream]','Schema=3',"Run=$run",'TargetPid=1240','TargetStart=134431049255997942','ProducerPid=555'
    'ProducerStart=134431050521563006','ExpiresUtcMs=1798717838696','') -join [char]10
$fixture=@{controller=$controller;producer=$producer;guest=$guest;nativeHost=$nativeHost;arm=$arm
    exit=@{run=$run;exit_code=0};stopping=@{schema=1;kind='minecome_gameplay_stopping_v1';run=$run;reason='stop_requested'}
    rows=@(@{event='arm';result='accepted'}
        @{event='input_armed';reason='';host_state=1;guest_state=1;events_sent=0;events_acknowledged=0;rejected_at_utc_ms=0}
        @{event='input_closed';reason='guest_closed';host_state=2;guest_state=2}
        @{event='first_input_close';cause='worker_terminal'}
        @{event='session_end';result='closed'}
        @{event='final_counters';uploaded=10;submitted=11}
        @{event='input_final';reason='guest_closed';host_state=2;guest_state=2;events_sent=5;events_acknowledged=5;rejected_at_utc_ms=0})}
foreach ($row in $fixture.rows) { $row.run=$run;$row.schema=1 }
$template=$fixture | ConvertTo-Json -Depth 14 -Compress
$files=@{controller='verification.json';producer='capture/stream-result.json';guest='gameplay-session.json';nativeHost='host-movement.json'
    exit='client-exit.json';stopping='gameplay-stopping.json'}
function Set-ExitReason($Proof,[string]$Reason) {
    $Proof.guest.stop_reason=$Proof.producer.lab_evidence.stop_reason=$Proof.stopping.reason=$Reason
}
function Test-RetirementCase([string]$Name,[scriptblock]$Mutate,[switch]$Accept) {
    $p=$template | ConvertFrom-Json -AsHashtable
    & $Mutate $p
    foreach ($key in $files.Keys) {
        $text=$p[$key] | ConvertTo-Json -Depth 14 -Compress
        if ($key -eq 'controller' -and $p.Contains('duplicate')) { $text='{"result":"failed",'+$text.Substring(1) }
        [IO.File]::WriteAllText((Join-Path $root $files[$key]),$text)
    }
    $log=foreach ($row in $p.rows) { 'INFO | [MineComeHudInput] '+($row | ConvertTo-Json -Compress) }
    [IO.File]::WriteAllText((Join-Path $root 'native-hud.log'),($log -join [char]10))
    [IO.File]::WriteAllText((Join-Path $root 'arm.ini'),$p.arm)
    $failure=$null
    try {
        $out=@(Assert-MineComePlayRetirement -Directory $root -Run $run -TargetPid $target.target_pid -TargetStart $target.target_start_filetime)
    } catch { $failure=$_.Exception.Message }
    if ($Accept -and $failure) { throw "$Name was rejected. $failure" }
    if (!$Accept -and !$failure) { throw "$Name was accepted." }
    if (!$failure -and $out.Count) { throw "$Name unexpectedly produced output." }
    $script:checked++
}
$checked=0
$root=[IO.Directory]::CreateTempSubdirectory('minecome-replay-').FullName
try {
    $null=[IO.Directory]::CreateDirectory((Join-Path $root 'capture'))
    Test-RetirementCase productionRecord {
        param($p)
        $p.controller.sweep_check='';$p.controller.flame_harming=$false;$p.controller.dialogue_profile=$true
        $p.nativeHost.Hud.Terminal.clips+=@{clip='Hints';original_visible=$true;current_visible=$true;restored=$true}
        $p.controller.outfit_profile=$true
        $p.nativeHost.Combat.OutfitEnabled=$true;$p.nativeHost.Combat.OutfitChanges=2;$p.nativeHost.Combat.Samples=7
        $p.nativeHost.Combat.Terminal.outfit_restored=$true;$p.nativeHost.Combat.Terminal.outfit_changes=2
        $p.nativeHost.Dialogue=@{EventsClosed=$true;Requests=2;Accepted=1;Conversations=1;Closed=1;Resumed=2;Denied=1;Last='closed'}
    } -Accept
    $inventoryProof={
        param($p)
        $p.controller.dialogue_profile=$true
        $p.nativeHost.Hud.Terminal.clips+=@{clip='Hints';original_visible=$true;current_visible=$true;restored=$true}
        $p.nativeHost.Dialogue=@{EventsClosed=$true;Requests=2;Accepted=1;Conversations=0;Inventories=1;Closed=1;Resumed=2;Denied=1;Last='denied'}
    }
    Test-RetirementCase nativeInventory $inventoryProof -Accept
    Test-RetirementCase combinedMenuAndTalk {
        param($p)
        & $inventoryProof $p
        $p.nativeHost.Dialogue=@{EventsClosed=$true;Requests=3;Accepted=2;Conversations=1;Inventories=1;Closed=2;Resumed=3;Denied=1;Last='closed'}
    } -Accept
    foreach ($count in -1,0,2,'1',$null) {
        Test-RetirementCase malformedInventory {param($p) & $inventoryProof $p; $p.nativeHost.Dialogue.Inventories=$count}
    }
    Test-RetirementCase unfinishedInventory {param($p) & $inventoryProof $p; $p.nativeHost.Dialogue.Resumed=1}
    foreach ($value in 'edge','fire','plain',$false,$null,'0') {
        Test-RetirementCase sweepProfile {param($p) $p.controller.sweep_check=$value}
    }
    Test-RetirementCase harmingAmmo {param($p) $p.controller.flame_harming=$true}
    Test-RetirementCase outfitNotRestored {
        param($p)
        $p.controller.outfit_profile=$true
        $p.nativeHost.Combat.OutfitEnabled=$true;$p.nativeHost.Combat.OutfitChanges=2;$p.nativeHost.Combat.Samples=7
        $p.nativeHost.Combat.Terminal.outfit_restored=$false;$p.nativeHost.Combat.Terminal.outfit_changes=2
    }
    Test-RetirementCase hintsMissing {
        param($p)
        $p.controller.dialogue_profile=$true
        $p.nativeHost.Dialogue=@{EventsClosed=$true;Requests=2;Accepted=1;Conversations=1;Closed=1;Resumed=2;Denied=1;Last='closed'}
    }
    Test-RetirementCase dialogueMissing {param($p) $p.controller.dialogue_profile=$true}
    Test-RetirementCase dialogueStillHeld {
        param($p)
        $p.nativeHost.Dialogue=@{EventsClosed=$true;Requests=1;Accepted=1;Conversations=1;Closed=0;Resumed=0;Denied=0;Last='active'}
    }
    Test-RetirementCase dialogueEventsOpen {
        param($p)
        $p.nativeHost.Dialogue=@{EventsClosed=$false;Requests=1;Accepted=1;Conversations=1;Closed=1;Resumed=1;Denied=0;Last='closed'}
    }
    Test-RetirementCase stopWithFocusChanges {} -Accept
    Test-RetirementCase ordinaryF8 {
        param($p)
        Set-ExitReason $p host_closed
        $p.rows[2].guest_state=1;$p.rows[2].reason=$p.rows[6].reason='ownership_closed';$p.rows[3].cause='second_f8'
        $p.rows+=@{schema=1;event='rearm';run=$run;result='retiring'}
        $p.nativeHost.Terminal.camera_override_changed=$p.nativeHost.Terminal.camera_restored=$true
    } -Accept
    Test-RetirementCase savedDeath {
        param($p)
        Set-ExitReason $p death_menu_exit
        $p.guest.death_exit_confirmed=$p.guest.death_exit_release_seen=$p.guest.movement.death_pending=$p.guest.respawn.pending=$true
        $p.guest.movement.respawn_epoch=$p.guest.movement.death_acknowledged=$p.guest.respawn.death_ack_epoch=1
    } -Accept
    Test-RetirementCase withoutCombat {
        param($p)
        $p.controller.combat_profile=$p.guest.combat_enabled=$false
        $p.guest.Remove('combat');$p.nativeHost.Combat=$null
    } -Accept
    Test-RetirementCase failed {param($p) $p.controller.result='failed'}
    Test-RetirementCase duplicate {param($p) $p.duplicate=$true}
    Test-RetirementCase normalExitMissing {param($p) $p.controller.Remove('normal_client_exit')}
    Test-RetirementCase wrongType {param($p) $p.controller.normal_client_exit='true'}
    Test-RetirementCase badExit {param($p) $p.exit.exit_code=1}
    Test-RetirementCase scripted {param($p) $p.controller.scripted_world=$true}
    Test-RetirementCase fixture {param($p) $p.controller.combat_check=$true}
    Test-RetirementCase pointerFixture {param($p) $p.producer.ui_input_pointer_fixture=$true}
    Test-RetirementCase guestFixture {param($p) $p.guest.fixture=@{}}
    Test-RetirementCase movementFixture {param($p) $p.guest.movement.fixture=$true}
    Test-RetirementCase differentProcess {param($p) $p.controller.target_start_filetime='134431049255997943'}
    Test-RetirementCase differentProducer {param($p) $p.producer.producer_start_filetime='134431050521563007'}
    Test-RetirementCase wrongArm {param($p) $p.arm=$p.arm.Replace('Schema=3','Schema=2')}
    Test-RetirementCase oversizedArm {param($p) $p.arm+='x'*4096}
    Test-RetirementCase wrongWorld {param($p) $p.guest.blocks.world_id=[guid]::NewGuid().ToString('D')}
    Test-RetirementCase differentRun {param($p) $p.rows[1].run='cd'*16}
    Test-RetirementCase wrongStop {param($p) $p.stopping.reason='host_closed'}
    Test-RetirementCase lostEligibility {
        param($p)
        Set-ExitReason $p host_closed
        $p.rows[2].reason=$p.rows[6].reason='ownership_closed';$p.rows[3].cause='eligibility_lost'
    }
    Test-RetirementCase missingArm {param($p) $p.rows=$p.rows[0,2,3,4,5,6]}
    Test-RetirementCase repeatClose {param($p) $p.rows+=$p.rows[2]}
    Test-RetirementCase rendererFailure {param($p) $p.rows+=@{schema=1;event='renderer';result='failure_1';run=$run}}
    Test-RetirementCase uncleanNative {param($p) $p.rows+=@{schema=1;event='rearm';run=$run;result='unclean_native_close'}}
    Test-RetirementCase terminalError {param($p) $p.rows[4].result='timeout'}
    Test-RetirementCase guestOpen {param($p) $p.rows[6].guest_state=1}
    Test-RetirementCase unequalAck {param($p) $p.rows[6].events_acknowledged=4}
    Test-RetirementCase badAppliedCount {param($p) $p.guest.input_events_applied=2}
    Test-RetirementCase failedAck {param($p) $p.guest.input.closed_ack_failure='timeout'}
    Test-RetirementCase producerNotClosed {param($p) $p.producer.mapping_unmapped=$false}
    Test-RetirementCase bodyHidden {param($p) $p.nativeHost.Terminal.body_hidden=$true}
    Test-RetirementCase changedCamera {param($p) $p.nativeHost.Terminal.camera_override_changed=$true}
    Test-RetirementCase missingHudClip {param($p) $p.nativeHost.Hud.Terminal.clips=$p.nativeHost.Hud.Terminal.clips[0..2]}
    Test-RetirementCase terrainMismatch {param($p) $p.nativeHost.Terrain.Generation=1}
    Test-RetirementCase pendingRespawn {param($p) $p.guest.movement.respawn_pending=$true}
    function Set-Replacement($p){
        $p.guest.movement.respawn_epoch=$p.guest.movement.death_acknowledged=$p.guest.movement.respawn_acknowledged=1
        $p.guest.respawn.death_ack_epoch=$p.guest.respawn.respawn_ack_epoch=1
        $p.guest.respawn.client_arrived_epoch=$p.guest.respawn.client_rebound_epoch=1
        $p.guest.respawn_publication=@{epoch=1;pending=$false}
    }
    Test-RetirementCase publishedPlayer {param($p) Set-Replacement $p} -Accept
    Test-RetirementCase unpublishedPlayer {param($p) Set-Replacement $p;$p.guest.respawn_publication.pending=$true}
    Test-RetirementCase mismatchedPlayerFrame {param($p) Set-Replacement $p;$p.guest.respawn_publication.epoch=2}
    Test-RetirementCase deathUnacknowledged {param($p) $p.guest.movement.respawn_epoch=1}
    Test-RetirementCase pendingWorld {param($p) $p.guest.blocks.pending=$true}
    Test-RetirementCase heldEditKey {param($p) $p.guest.chat_input.held_edit_keys=1}
    Test-RetirementCase heldRocket {param($p) $p.guest.blocks.rocket_use.controls_released=$false}
    Test-RetirementCase staleWorld {param($p) $p.guest.blocks.persisted_revision=11}
    Test-RetirementCase combatFailure {param($p) $p.guest.combat.failure='failure'}
    Test-RetirementCase missingCombat {param($p) $p.nativeHost.Combat=$null}
    Test-RetirementCase pendingShot {param($p) $p.guest.combat.projectiles.pending=$true}
    Test-RetirementCase pendingIncoming {param($p) $p.nativeHost.Combat.Incoming.AppliedPending=1}
    Test-RetirementCase failedRestore {param($p) $p.nativeHost.Combat.Incoming.Terminal.health_restored=$false}
    Write-Output "GAMEPLAY_REPLAY_EVIDENCE_PASS cases=$checked"
} finally {
    # Only the known test files in this process's fresh directory are removed.
    foreach ($name in @($files.Values)+@('arm.ini','native-hud.log')) { [IO.File]::Delete((Join-Path $root $name)) }
    [IO.Directory]::Delete((Join-Path $root 'capture'))
    [IO.Directory]::Delete($root)
}
