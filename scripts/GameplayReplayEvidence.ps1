#Requires -Version 7.3
# Check the completed Play evidence only. The launcher independently checks live
# process identities, installed files and exclusive ownership of the next arm.
function Assert-MineComePlayRetirement {
    param([string]$Directory, [string]$Run, [int]$TargetPid, [string]$TargetStart)
    Set-StrictMode -Version Latest
    $ErrorActionPreference='Stop'
    . (Join-Path $PSScriptRoot 'HudRepeatSession.ps1')
    if (!$Directory -or $Run -cnotmatch '\A[0-9a-f]{32}\z' -or $TargetPid -lt 1 -or
        $TargetStart -cnotmatch '\A[1-9][0-9]{0,18}\z') { throw 'Invalid Play retirement identity.' }
    $root=$ExecutionContext.SessionState.Path.GetUnresolvedProviderPathFromPSPath($Directory)
    $utf8=[Text.UTF8Encoding]::new($false,$true)
    $options=[Text.Json.JsonDocumentOptions]::new()
    $options.MaxDepth=48
    if ($options.PSObject.Properties['AllowDuplicateProperties']) { $options.AllowDuplicateProperties=$false }
    function ConvertFrom-PlayRecord([string]$Text) {
        # ConvertFrom-Json alone accepts comments, duplicate keys and trailing commas.
        $doc=[Text.Json.JsonDocument]::Parse($Text,$options)
        try {
            if ($doc.RootElement.ValueKind -ne [Text.Json.JsonValueKind]::Object) { throw 'A Play object was expected.' }
            if (!$options.PSObject.Properties['AllowDuplicateProperties']) {
                $settings=[Newtonsoft.Json.Linq.JsonLoadSettings]::new()
                $settings.DuplicatePropertyNameHandling='Error'
                $null=[Newtonsoft.Json.Linq.JObject]::Parse($Text,$settings)
            }
            ConvertFrom-Json -InputObject $Text -AsHashtable -Depth 48
        } finally { $doc.Dispose() }
    }
    function Read-PlayRecord([string]$Name,[int]$Max=1048576) {
        ConvertFrom-PlayRecord $utf8.GetString((Read-HudRepeatBytes (Join-Path $root $Name) $Max))
    }
    function Assert-PlayFields($Record,[string]$Name,[hashtable]$Fields) {
        if ($Record -isnot [Collections.IDictionary]) { throw "Missing Play evidence for $Name." }
        foreach ($field in 'failure','Failure') {
            if ($Record.Contains($field) -and $null -ne $Record[$field]) { throw "Failed Play evidence for $Name." }
        }
        foreach ($key in $Fields.Keys) {
            # Keep null, false, zero and their string representations distinct.
            if (!$Record.Contains($key) -or ![object]::Equals($Record[$key],$Fields[$key])) {
                throw "Play retirement mismatch in $Name.$key."
            }
        }
    }
    function Assert-PlayCount($Value,[long]$Minimum=0) {
        if ($Value -isnot [long] -or $Value -lt $Minimum) { throw 'Invalid Play retirement counter.' }
    }
    $v=Read-PlayRecord 'verification.json' 65536
    Assert-PlayFields $v controller @{schema=1L;kind='minecome_gameplay_kcd_session_v1';run=$Run;result='passed'
        target_pid=[long]$TargetPid;target_start_filetime=$TargetStart;failure=$null;cleanup_failure=$null;normal_client_exit=$true
        memory_bridge=$true;minecraft_movement_connected=$true;movement_profile=$true;blocks_profile=$true;explore_profile=$true
        world_blocks_profile=$true;chat_profile=$true;flight_profile=$true;hands_profile=$true;hide_native_vitals=$true;hide_native_crosshair=$true
        scripted_world=$false;combat_fixture_run='';rocket_fixture_run='';recovery_stage='';travel_metres=0L;tnt_chain_size=0L
        offhand_elytra=$false;land_after_boost=$false}
    foreach ($key in $v.Keys) {
        # Sweep is a named diagnostic (plain/edge/fire), unlike the switches.
        # Real Play writes the empty string. Never admit a selected fixture.
        if ($key -ceq 'sweep_check') { Assert-PlayFields $v controller @{sweep_check=''}; continue }
        if ($key -ceq 'flame_harming') { Assert-PlayFields $v controller @{flame_harming=$false}; continue }
        if ($key -match '(_check|_fixture_started|_fixture_removed)$') { Assert-PlayFields $v controller @{$key=$false} }
    }
    if ($v.combat_profile -isnot [bool]) { throw 'Unconfirmed combat profile.' }
    Assert-PlayFields (Read-PlayRecord 'client-exit.json' 4096) client @{run=$Run;exit_code=0L}

    $s=Read-PlayRecord 'gameplay-session.json'
    $world=$s.world_id
    $stop=$s.stop_reason
    if ($world -isnot [string] -or ([guid]$world) -eq [guid]::Empty -or ([guid]$world).ToString('D') -cne $world -or
        $stop -isnot [string] -or $stop -cnotin 'host_closed','stop_requested','death_menu_exit' -or $s.Contains('fixture')) {
        throw 'Unconfirmed Play world or stop reason.'
    }
    $game=@{schema=1L;kind='minecome_gameplay_session_v1';run=$Run;world_id=$world;save='MineCome-Gameplay'
        standalone=$false;scripted_world=$false;world_blocks_enabled=$true;kcd_movement_connected=$true;input_connected=$true
        input_armed_seen=$true;controls_released=$true;normal_shutdown_requested=$true;stop_reason=$stop}
    Assert-PlayFields $s game $game
    Assert-PlayFields $s shutdown @{failure=$null;memory_bridge=$true;persistent_world=$true;blocks_enabled=$true;combat_enabled=$v.combat_profile
        producer_finished=$true;producer_failure=$null;input_cleanup_complete=$true;death_exit_confirmed=($stop -ceq 'death_menu_exit')}
    Assert-PlayFields $s.chat_input chat @{enabled=$true;held_edit_keys=0L}
    Assert-PlayFields (Read-PlayRecord 'gameplay-stopping.json' 4096) stopping @{schema=1L;kind='minecome_gameplay_stopping_v1';run=$Run;reason=$stop}
    Assert-PlayFields $s.window_cleanup window @{cleanup_succeeded=$true;window_identity_verified=$true;hidden_for_exit=$true}
    Assert-PlayFields $s.input input @{closed_ack_failure='none'}
    Assert-PlayCount $s.input.closed_ack_written_utc_ms 1
    Assert-PlayFields $s.capture capture @{pending_slots=0L}

    $stream=Read-PlayRecord 'capture/stream-result.json'
    Assert-PlayFields $stream stream @{schema=3L;session_kind='gameplay';run=$Run;target_pid=[long]$TargetPid;target_start_filetime=$TargetStart
        pid=$stream.producer_pid;frame_format=2L;save=$s.save;source_kind='minecraft_vanilla_ui_stream_v1';ui_input_protocol=6L
        ui_input_live_mouse=$true;ui_input_fixture=$false;ui_input_delay_fixture=$false;ui_input_pointer_fixture=$false
        ui_input_stone_fixture=$false;ui_input_stone_bridge=$false;ui_input_aimed_stone_bridge=$false;ui_input_stone_live=$false
        ui_input_background_trial=$false;ui_input_offscreen_presentation=$false;ui_input_offscreen_trial=$false;result='stopped'
        closed_published=$true;mapping_unmapped=$true;mapping_handle_closed=$true;mutex_handle_closed=$true}
    Assert-PlayFields $stream.lab_evidence producer $game
    Assert-PlayCount $stream.producer_pid 1
    Assert-PlayCount $stream.expires_utc_ms 1
    Assert-PlayCount $stream.published_frames 1
    if ($stream.pid -gt [int]::MaxValue -or $stream.pid -eq $TargetPid -or $stream.producer_start_filetime -isnot [string] -or
        $stream.producer_start_filetime -cnotmatch '\A[1-9][0-9]{0,18}\z' -or [long]$stream.producer_start_filetime -le [long]$TargetStart) {
        throw 'Invalid Play producer identity.'
    }
    $arm=[ordered]@{Schema=3;Run=$Run;TargetPid=$TargetPid;TargetStart=$TargetStart;ProducerPid=$stream.pid
        ProducerStart=$stream.producer_start_filetime;ExpiresUtcMs=$stream.expires_utc_ms}
    $actual=Read-HudRepeatBytes (Join-Path $root 'arm.ini') 4096
    $expected=[byte[]](ConvertTo-HudRepeatIni HudStream $arm)
    if (![Linq.Enumerable]::SequenceEqual[byte]($actual,$expected)) { throw 'Unexpected Play arm.' }

    # Host closure alone includes loss of eligibility. Pair it with a deliberate
    # F8 edge, or require the guest to have initiated its own normal shutdown.
    $cause=if ($stop -ceq 'host_closed') {'second_f8'} else {'worker_terminal'}
    $reason=if ($stop -ceq 'host_closed') {'ownership_closed'} else {'guest_closed'}
    $events=[ordered]@{}
    $native=$utf8.GetString((Read-HudRepeatBytes (Join-Path $root 'native-hud.log') 8388608))
    foreach ($line in $native -split '\r?\n') {
        if ($line -cnotmatch '\[MineComeHudInput\] (.*)$') { continue }
        $json=$Matches[1]
        if ($json -cnotmatch '"event"\s*:\s*"(arm|input_armed|input_closed|first_input_close|renderer|session_end|final_counters|input_final|rearm)"') { continue }
        $eventName=$Matches[1]
        $record=ConvertFrom-PlayRecord $json
        Assert-PlayFields $record native @{schema=1L;run=$Run;event=$eventName}
        if ($eventName -ceq 'rearm') {
            Assert-PlayFields $record rearm @{result='retiring'}
            continue
        }
        if ($events.Contains($eventName) -or $eventName -ceq 'renderer') { throw "Unexpected native Play event $eventName." }
        $events[$eventName]=$record
    }
    if (($events.Keys -join ',') -cne 'arm,input_armed,input_closed,first_input_close,session_end,final_counters,input_final') { throw 'Incomplete native Play sequence.' }
    Assert-PlayFields $events.arm arm @{result='accepted'}
    Assert-PlayFields $events.input_armed armed @{reason='';host_state=1L;guest_state=1L;events_sent=0L;events_acknowledged=0L;rejected_at_utc_ms=0L}
    # On an F8 shutdown Minecraft can still be processing the closing edge.
    Assert-PlayFields $events.input_closed closing @{reason=$reason;host_state=2L}
    Assert-PlayFields $events.first_input_close close @{cause=$cause}
    Assert-PlayFields $events.session_end terminal @{result='closed'}
    Assert-PlayCount $events.final_counters.uploaded 1
    Assert-PlayCount $events.final_counters.submitted 1
    foreach ($count in $s.input_events_applied,$s.focus_pauses,$s.focus_resumes) { Assert-PlayCount $count }
    $sent=$s.input_events_applied+$s.focus_pauses+$s.focus_resumes
    Assert-PlayFields $events.input_final final @{reason=$reason;host_state=2L;guest_state=2L;events_sent=$sent;events_acknowledged=$sent;rejected_at_utc_ms=0L}

    $m=$s.movement
    $released=@{schema=1L;run=$Run;world_id=$world;ready=$true;cleanup_complete=$true;controls_released=$true;failure=$null}
    Assert-PlayFields $m movement $released
    Assert-PlayCount $m.terrain_generation
    Assert-PlayFields $m movement @{kind='minecome_gameplay_movement_v1';fixture=$false;client_collision_released=$true;server_collision_released=$true
        travel_pending=$false;respawn_pending=$false;client_advance_pending=$false;terrain_transition=$false;terrain_failure=$null
        terrain_cells_valid=$true;terrain_client_generation=$m.terrain_generation;terrain_server_generation=$m.terrain_generation
        terrain_tiles=($m.terrain_generation+1L)}
    if ($m.terrain_digest -isnot [string] -or $m.terrain_digest -cnotmatch '\A[a-f0-9]{64}\z') { throw 'Invalid terrain digest.' }
    # A saved death may remain pending, but neither an unacknowledged death nor
    # an in-flight respawn can be reused.
    Assert-PlayCount $m.respawn_epoch
    if ($m.death_pending -isnot [bool] -or ($stop -ceq 'death_menu_exit' -and (!$m.death_pending -or $s.death_exit_release_seen -isnot [bool] -or !$s.death_exit_release_seen))) {
        throw 'Unconfirmed Play death exit.'
    }
    $arrived=$m.respawn_epoch-[long]$m.death_pending
    Assert-PlayCount $arrived
    Assert-PlayFields $m movement @{death_acknowledged=$m.respawn_epoch;respawn_acknowledged=$arrived}
    Assert-PlayFields $s.respawn respawn @{native_required=$true;pending=$m.death_pending;death_ack_epoch=$m.respawn_epoch
        respawn_ack_epoch=$arrived;client_arrived_epoch=$arrived;client_rebound_epoch=$arrived}
    if ($s.Contains('respawn_publication')) {
        Assert-PlayCount $arrived 1
        Assert-PlayFields $s.respawn_publication publication @{epoch=$arrived;pending=$false}
    }
    Assert-PlayFields $s.blocks blocks $released
    Assert-PlayCount $s.blocks.revision
    Assert-PlayFields $s.blocks blocks @{kind='minecome_gameplay_blocks_controller_v1';world_blocks=$true;pending=$false
        persisted_revision=$s.blocks.revision;equipment_press=$false}
    foreach ($action in 'food_use','shield_use','rocket_use') { Assert-PlayFields $s.blocks[$action] $action @{controls_released=$true} }
    Assert-PlayFields $s.blocks.tnt tnt @{active=0L;cleanup_complete=$true;failure=$null}
    Assert-PlayFields $s.blocks.ranged_use ranged @{active=$false;held=$false;cancel_pending=$false;crossbow_fire_pending=$false;experimental_fixture_only=$false}

    $hostProof=Read-PlayRecord 'host-movement.json' 8388608
    Assert-PlayFields $hostProof host @{Stopped=$true;Stage='stopped';Failure=$null;ResourcesClosed=$true;Blocks=$null}
    # Older clean runs have no dialogue record. A current run must prove
    # that all hands-off intervals ended before reusing the same native HUD.
    $hasDialogue=$hostProof.Contains('Dialogue') -and $null -ne $hostProof.Dialogue
    if ($v.Contains('dialogue_profile')) { Assert-PlayFields $v controller @{dialogue_profile=$hasDialogue} }
    if ($hasDialogue) {
        $d=$hostProof.Dialogue
        Assert-PlayFields $d dialogue @{EventsClosed=$true}
        foreach ($field in 'Requests','Accepted','Conversations','Closed','Resumed','Denied') {
            Assert-PlayCount $d[$field]
        }
        # Before the inventory shortcut every accepted request was Talk.
        # Both types must still have an actual close and a fresh-view resume.
        $menus=0L
        if($d.Contains('Inventories')){
            Assert-PlayCount $d.Inventories
            $menus=$d.Inventories
        }
        if (!$v.combat_profile -or $d.Requests -ne $d.Resumed -or $d.Requests -ne $d.Denied+$d.Closed -or
            $d.Accepted -ne ($d.Conversations+$menus) -or $d.Accepted -ne $d.Closed -or
            $d.Last -cnotin 'play','closed','denied') { throw 'Incomplete native conversation handoff.' }
    }
    Assert-PlayCount $hostProof.PoseCount 1
    Assert-PlayCount $hostProof.ViewCount 1
    Assert-PlayCount $hostProof.LastPoseSequence 1
    $terminal=@{schema=1L;run=$Run;event='terminal';active=$false;timers_cancelled=$true;result='explicit_stop'}
    Assert-PlayFields $hostProof.Begin begin @{schema=1L;run=$Run;event='begin';result='ready';active=$true;body_hidden=$true}
    $end=$hostProof.Terminal
    Assert-PlayFields $end movement $terminal
    Assert-PlayFields $end body @{pose_seq=$hostProof.LastPoseSequence;applied_seq=$hostProof.LastPoseSequence;control_state_changed=$false
        body_visible_baseline_owned=$true;body_hidden=$false;body_restore_dispatched=$true}
    if ($end.camera_override_changed -isnot [bool] -or $end.camera_restored -isnot [bool] -or
        ($end.camera_override_changed -and !$end.camera_restored)) { throw 'Unconfirmed camera restoration.' }
    Assert-PlayFields $hostProof.Terrain terrain @{Run=$Run;CleanupComplete=$true;Failure=$null;Pending=$false
        Generation=$m.terrain_generation;TileCount=$m.terrain_tiles;CoverageDigest=$m.terrain_digest}
    Assert-PlayFields $hostProof.Terrain.Terminal terrain $terminal
    $hud=$hostProof.Hud.Terminal
    Assert-PlayFields $hud hud @{schema=1L;run=$Run;event='terminal';active=$false;timers_cancelled=$true;result='requested_end';restored=$true}
    $clips='Stats,QAMWeapon,QAMFood,Cursor'
    if ($v.Contains('dialogue_profile') -and $v.dialogue_profile) { $clips+=',Hints' }
    if ($hud.clips -isnot [array] -or ($hud.clips.clip -join ',') -cne $clips) { throw 'Incomplete HUD restoration.' }
    foreach ($clip in $hud.clips) {
        if ($clip.original_visible -isnot [bool]) { throw 'Invalid original HUD state.' }
        Assert-PlayFields $clip hud @{current_visible=$clip.original_visible;restored=$true}
    }
    if (!$v.combat_profile) {
        if ($s.Contains('combat') -or $null -ne $hostProof.Combat) { throw 'Unexpected combat receipts.' }
        return
    }
    $combat=$hostProof.Combat
    Assert-PlayFields $s.combat combat @{enabled=$true;standalone=$false;ready=$false;pending=$false;cleanup_complete=$true;controls_released=$true
        incoming_pending=0L;incoming_arrow_adapters_active=0L;terrain_generation=$m.terrain_generation}
    Assert-PlayFields $combat combat @{Run=$Run;Failure=$null;CleanupComplete=$true;TemporaryClean=$true}
    Assert-PlayFields $combat.Terminal combat $terminal
    Assert-PlayFields $combat.Terminal combat @{lock_policy_active=$false;lock_policy_restored=$true}
    if ($v.Contains('outfit_profile')) {
        Assert-PlayFields $v controller @{outfit_profile=$true}
        Assert-PlayFields $combat combat @{OutfitEnabled=$true}
        if ($combat.OutfitChanges -isnot [long] -or $combat.OutfitChanges -lt 1 -or $combat.OutfitChanges -gt $combat.Samples) { throw 'Missing equipment receipt.' }
        Assert-PlayFields $combat.Terminal combat @{outfit_restored=$true;outfit_changes=$combat.OutfitChanges}
    }
    foreach ($kind in 'Projectiles','Blasts') {
        Assert-PlayFields $s.combat[$kind.ToLowerInvariant()] $kind @{pending=$false;cleanup_complete=$true}
        Assert-PlayFields $combat[$kind] $kind @{Pending=$false;CleanupComplete=$true;TemporaryClean=$true;Abandoned=0L}
    }
    Assert-PlayFields $combat.Incoming incoming @{Enabled=$true;Pending=0L;AppliedPending=0L;Failure=$null;CleanupComplete=$true}
    Assert-PlayFields $combat.Incoming.Terminal incoming @{schema=1L;run=$Run;event='terminal';reason='explicit_stop';restored=$true
        cvars_restored=$true;buff_restored=$true;death_protection_restored=$true;bleeding_protection_restored=$true;health_restored=$true}
}
