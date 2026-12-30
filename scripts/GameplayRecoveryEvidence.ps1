# Three sessions in the same disposable Survival world. The first session
# intentionally stops with one acknowledged death and no replacement player.
. (Join-Path $PSScriptRoot 'GameplayRespawnEvidence.ps1')

# Recovery exercises /kill and save/reopen. Keep all entry points, including
# the lower-level guest and client scripts, away from either Play instance.
function Resolve-MineComeRecoveryInstance([string]$Path){
    if($Path -match '[. ]([\\/]|$)'){throw 'Ambiguous recovery path.'}
    . (Join-Path $PSScriptRoot 'HudGroundMovement.ps1')
    $project=Split-Path -Parent $PSScriptRoot
    $full=Resolve-HudMovementEvidencePath $Path $project
    $relative=[IO.Path]::GetRelativePath((Join-Path $project 'runtime/evidence'),$full)
    if($relative -cnotmatch '\Agameplay-recovery-[0-9]{8}-[0-9]{6}-[a-f0-9]{32}[\\/]instance\z'){
        throw 'Use Test-GameplayRecovery.ps1 with a dedicated recovery instance.'
    }
    $null=Resolve-HudMovementEvidencePath (Join-Path $full 'saves/MineCome-Gameplay') $project
    return $full
}

# Ties the first guest pose to the preceding shutdown. New coverage can
# be captured on a return walk, including after the initial nine tiles.
function Assert-MineComeRecoveryTerrain {
    param([Parameter(Mandatory)]$Session,[Parameter(Mandatory)]$Ready,$Previous,$Native)
    $s=$Session;$m=$s.movement
    if($Ready.run -cne $s.run -or $Ready.world_id -cne $s.world_id -or
        $Ready.patch_run -cne $m.patch_run -or $Ready.patch_sha256 -cne $m.patch_sha256 -or
        $Ready.terrain_tiles -ne ($Ready.terrain_generation+1) -or
        $Ready.terrain_digest -cnotmatch '^[0-9a-f]{64}$' -or $m.terrain_admissions -lt 0 -or
        $m.terrain_generation -ne ($Ready.terrain_generation+$m.terrain_admissions) -or
        (($m.terrain_admissions -eq 0) -ne ($Ready.terrain_digest -ceq $m.terrain_digest)) -or
        (!$Previous -and $Ready.terrain_generation -ne 0) -or
        ($Previous -and ($Ready.terrain_generation -ne $Previous.terrain_generation -or
            $Ready.terrain_digest -cne $Previous.terrain_digest))){
        throw 'Recovery did not resume and extend the preceding captured terrain.'
    }
    if($s.kcd_movement_connected -and (!$Native -or $Native.Run -cne $s.run -or $Native.Failure -or
        !$Native.InitialCaptureComplete -or $Native.Pending -or !$Native.CleanupComplete -or
        $Native.Generation -ne $m.terrain_generation -or $Native.Admissions -ne $m.terrain_admissions -or
        $Native.TileCount -ne $m.terrain_tiles -or $Native.CoverageDigest -cne $m.terrain_digest)){
        throw 'KCD2 captures disagree with the saved Minecraft terrain.'
    }
}

function Assert-MineComeRecoveryStage {
    param([Parameter(Mandatory)]$Session,[Parameter(Mandatory)][ValidateSet('leave','recover','verify')][string]$Stage,[switch]$Connected)
    $s=$Session;$f=$s.fixture;$m=$s.movement;$r=$s.respawn
    $leaving=$Stage -ceq 'leave';$returning=$Stage -ceq 'recover'
    $deaths=[int]($Stage -cne 'verify');$replacements=[int]$returning
    $mode=if($Connected){'respawn-native'}else{'respawn'}
    if($s.new_world -ne $leaving -or $s.failure -or !$s.controls_released -or !$s.normal_shutdown_requested -or
       !$s.producer_finished -or !$s.persistent_world -or $s.kcd_movement_connected -ne [bool]$Connected -or
       !$s.world_blocks_enabled -or !$s.combat_enabled -or $s.combat.terrain_generation -ne $m.terrain_generation -or !$s.combat.cleanup_complete -or $s.combat.pending -or
       $f.kind -cne 'minecome_gameplay_respawn_fixture_v1' -or $f.result -cne 'passed' -or $f.failure -or
       $f.world_id -cne $s.world_id -or $f.mode -cne $mode -or $f.recovery_stage -cne $Stage -or !$f.actual_minecraft -or
       $f.live_kcd_connected -ne [bool]$Connected -or $f.standalone_scripted -eq [bool]$Connected -or $f.native_input_verified -or
       $f.position_writes_used -or $f.direct_respawn_request_used -or $f.direct_world_inventory_entity_writes -or
       !$f.death_command_submitted -or !$f.construction_preserved_verified -or !$f.render_pixels_verified -or !$f.terrain_prefetch_verified -or
       $f.construction_placement_verified -ne $leaving -or $f.resume_verified -eq $leaving -or
       $f.death_verified -ne [bool]$deaths -or $f.respawn_verified -ne $returning -or $f.respawn_button_verified -ne $returning -or
       $f.walking_after_respawn_verified -ne $returning -or $f.client_player_replaced -ne $returning -or $f.server_player_replaced -ne $returning){
        throw "Survival recovery scope, save or player mismatch at $Stage."
    }
    if($r.native_required -ne [bool]$Connected -or $r.pending -ne $leaving -or ($r.PSObject.Properties['failure'] -and $r.failure) -or
       $m.failure -or !$m.cleanup_complete -or !$m.terrain_cells_valid -or !$m.controls_released -or $m.terrain_tiles -lt 9 -or
       (!$Connected -and $m.terrain_tiles -ne 9) -or $m.terrain_tiles -ne ($m.terrain_generation+1) -or
       $m.terrain_failure -or $m.terrain_transition -or $m.terrain_digest -cnotmatch '^[0-9a-f]{64}$' -or
       $m.terrain_client_generation -ne $m.terrain_generation -or $m.terrain_server_generation -ne $m.terrain_generation -or
       $f.terrain_generation -ne $m.terrain_generation -or $f.terrain_digest -cne $m.terrain_digest -or
       $m.death_pending -ne $leaving -or $m.respawn_pending -or $m.respawn_epoch -ne $deaths -or
       $m.joined_dead -ne $returning -or $m.retained_death_position -ne $returning -or
       $m.resume_position_restored -ne ($Stage -ceq 'verify') -or
       $r.death_ack_epoch -ne $deaths -or $m.death_acknowledged -ne $deaths -or $r.respawn_ack_epoch -ne $replacements -or
       $m.respawn_acknowledged -ne $replacements -or $r.client_rebound_epoch -ne $replacements -or $r.client_arrived_epoch -ne $replacements -or
       $s.blocks.failure -or $s.blocks.pending -or !$s.blocks.cleanup_complete -or $s.blocks.owned_count -ne 1 -or $s.blocks.places -ne [int]$leaving){
        throw "Unexpected movement, construction or respawn receipt at $Stage."
    }
    foreach($part in $m,$s.blocks,$s.combat){
        if($part.server_respawns -ne $replacements -or $part.client_respawns -ne $replacements){throw "Player replacement count differs at $Stage."}
    }
    if($Connected -and (!$f.native_camera_preserved -or $f.scripted_view_writes -ne 0 -or !$s.input_armed_seen)){
        throw "Connected recovery did not own the live camera and input at $Stage."
    }
    # The standalone pair covers both choices on the delayed quit prompt.
    # The connected pair covers the direct Respawn button and F8-style stop.
    $prompt=!$Connected -and ($leaving -or $returning)
    if($prompt -and (!$f.death_prompt_locked -or !$f.death_prompt_used -or $s.death_exit_confirmed -ne $leaving -or
        ($leaving -and $s.stop_reason -cne 'death_menu_exit'))){
        throw 'Death confirmation did not preserve vanilla delay and choice.'
    }
    if($returning -and ($f.pointer.mouse_click_calls -ne (1+[int]$prompt) -or $f.pointer.held_buttons -ne 1 -or
        $f.respawn_pointer.late_releases_consumed -ne 1 -or $f.respawn_pointer.pending_releases -ne 0 -or
        $f.respawn_pointer.held_buttons -ne 0 -or $f.respawn_pointer.wheel_calls -ne 0 -or
        $f.return_walk_pulses -lt 1 -or $m.held_ticks -lt 1 -or $s.waypoint_frames -lt 1)){
        throw 'Recovery needs the real Respawn button, a clean delayed mouse release, the guide and walking input.'
    }
    $command=if($returning){'/minecome death track'}else{'/minecome death'}
    if(!$leaving -and ($f.commands -join '|') -cne $command){throw "Unexpected command after rejoin at $Stage."}
    if(!$returning -and $s.waypoint_frames -ne 0){throw "A temporary guide survived a restart at $Stage."}
    if($deaths){
        if($f.dead_state.alive -or $f.dead_state.health -ne 0 -or $f.dead_state.deaths -ne 1){throw "Missing dead player at $Stage."}
        Assert-MineComeRespawnDiamonds -State $f.dead_state -DropId $f.drop_id -AtDeath
    }
    $state=$f.final_state
    if($state.mode -cne 'survival' -or $state.deaths -ne 1 -or $state.keep_inventory -or $state.block -cne 'minecraft:crafting_table' -or
       $state.alive -eq $leaving -or $state.health -ne $(if($leaving){0}else{20}) -or $f.recovered_stack -eq $leaving){
        throw "Unexpected Survival health, build or inventory at $Stage."
    }
    Assert-MineComeRespawnDiamonds -State $state -DropId $f.drop_id -AtDeath:$leaving
    if(!$leaving -and ($state.diamond_pickups -ne 3 -or $state.diamond_count -ne 3 -or @($state.drops).Count -ne 0)){
        throw "The three diamonds were lost or duplicated at $Stage."
    }
}
