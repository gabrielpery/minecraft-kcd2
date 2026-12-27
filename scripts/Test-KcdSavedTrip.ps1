# Resume a disposable copy of a completed travel or boosted glide check.
[CmdletBinding(DefaultParameterSetName='Live')]
param(
 [Parameter(Mandatory,ParameterSetName='Live')][string]$SourceEvidenceDirectory,
 [Parameter(Mandatory,ParameterSetName='Live')][string]$BundleDirectory,
 [Parameter(ParameterSetName='Live')][string]$BackupDirectory,
 [Parameter(ParameterSetName='Live')][string]$JavaHome='C:/Program Files/Java/jdk-24',
 [Parameter(Mandatory,ParameterSetName='Verify')][string]$VerifyEvidenceDirectory
)
. (Join-Path $PSScriptRoot 'powershell7.ps1')
if($PSVersionTable.PSVersion.Major -lt 7){
    $code=Invoke-MineComePowerShell7 -ScriptPath $PSCommandPath -BoundParameters $PSBoundParameters
    if($code -ne 0){throw "Saved trip check failed: $code"}
    return
}
$ErrorActionPreference='Stop'
Set-StrictMode -Version Latest
. (Join-Path $PSScriptRoot 'GameplaySavedTrip.ps1')
if($PSCmdlet.ParameterSetName -eq 'Live'){
    $saved=$null
    & (Join-Path $PSScriptRoot 'Start-GameplaySession.ps1') -BundleDirectory $BundleDirectory -JavaHome $JavaHome `
        -WorldBlocks -Explore -ScriptedWorld -ResumeScriptedFrom $SourceEvidenceDirectory -ResumeBackupDirectory $BackupDirectory |ForEach-Object {
        if($_ -match '^GAMEPLAY_SESSION_SAVED evidence=(.+)$'){$saved=$Matches[1]}
        Write-Host $_
    }
    if(!$saved){throw 'Missing saved trip verification.'}
}else{
    $saved=Resolve-MineComeGameplayPath $VerifyEvidenceDirectory -InRuntime
}
function Read-TripRecord([string]$Name){
    Read-MineComeGameplayJson (Join-Path $saved $Name)
}
$v=Read-TripRecord 'verification.json'
$s=Read-TripRecord 'gameplay-session.json'
$request=Read-TripRecord 'saved-trip.json'
$ready=Read-TripRecord 'gameplay-movement-ready.json'
$proof=Read-TripRecord 'host-movement.json'
$f=$s.fixture
$m=$s.movement
$q=$request.checkpoint
$backup=$request.PSObject.Properties['backup'] -and $request.backup -eq $true
if($PSCmdlet.ParameterSetName -eq 'Live' -and $backup -ne [bool]$BackupDirectory){throw 'Unexpected trip source.'}
if($v.kind -cne 'minecome_gameplay_kcd_session_v1' -or $v.result -cne 'passed' -or !$v.normal_client_exit -or
   !$v.scripted_world -or !$v.saved_trip_check -or !$v.explore_profile -or !$v.world_blocks_profile -or
   $v.run -cnotmatch '^[a-f0-9]{32}$' -or $v.instance -ine (Join-Path $script:mcGameplayRoot ('runtime/gameplay/saved-trip-'+$v.run)) -or
   $request.kind -cne 'minecome_saved_trip_request_v1' -or $request.schema -ne 1 -or
   $request.source_run -cnotmatch '^[a-f0-9]{32}$' -or $request.source_run -ceq $v.run -or
   $v.run -cne $s.run -or $v.run -cne $request.run -or $v.run -cne $ready.run -or $s.world_id -cne $request.world_id -or
   $s.failure -or $s.new_world -or !$s.scripted_world -or !$s.owned_window_hidden -or !$s.controls_released -or
   !$s.producer_finished -or $s.producer_failure -or !$s.normal_shutdown_requested -or $s.input_events_applied -or
   $s.input_connected -or $s.input_armed_seen -or (Test-Path -LiteralPath (Join-Path $saved 'arm.ini'))){
    throw 'Reopen required the isolated scripted copy, original world ID and clean exit without desktop input.'
}
if($f.kind -cne 'minecome_saved_trip_check_v1' -or $f.result -cne 'passed' -or $f.run -cne $v.run -or $f.source_run -cne $request.source_run -or
   $f.world_id -cne $s.world_id -or $f.gliding -ne $q.gliding -or $q.falling -or $q.flying -or
   $f.restored_tiles -ne $request.tiles -or $f.restored_digest -cne $request.terrain_digest -or
   $f.restored_blocks -ne $request.blocks -or $s.blocks.owned_count -ne $request.blocks -or
   $s.blocks.places -or $s.blocks.breaks -or !$s.blocks.cleanup_complete -or $s.blocks.failure -or
   (!$backup -and $request.blocks -gt 0 -and $s.world_block_render_frames -le 0) -or $f.travel_m -lt .12 -or $f.camera_travel_m -lt .1){
    throw 'Saved trip identity, coverage, blocks or camera motion differs.'
}
if($f.PSObject.Properties['backup'] -and ($f.backup -isnot [bool] -or $f.backup -ne $backup)){
    throw 'Saved trip source does not match the submitted request.'
}
# New checks attest to the loaded client states. Historical scripted
# receipts predate this evidence and can still be read offline.
if($PSCmdlet.ParameterSetName -eq 'Live' -or $backup -or $f.PSObject.Properties['verified_loaded_blocks'] -or $f.PSObject.Properties['final_eye_error_m']){
    if($f.verified_loaded_blocks -ne $request.blocks){throw 'Restored terrain did not show every saved block.'}
    $tolerance=if($q.gliding){.08}else{.35}
    if($null -eq $f.final_eye_error_m -or ![double]::IsFinite($f.final_eye_error_m) -or
       $f.final_eye_error_m -lt 0 -or $f.final_eye_error_m -gt $tolerance){
        throw 'Saved trip camera did not settle on the resumed eye.'
    }
    if($q.gliding -and (!$ready.aerial_join_confirmed -or !$m.aerial_join_confirmed -or
       !$ready.glide_safety.installed -or $ready.glide_safety.joining -or !$ready.glide_safety.held -or
       $ready.glide_safety.accepted_steps -ne 0 -or !$m.glide_safety.released -or $m.glide_safety.joining -or
       $m.glide_safety.accepted_steps -lt 1 -or $m.glide_safety.boundary_holds)){
        throw 'Unconfirmed glide handoff or blocked flight on the isolated copy.'
    }
}
if($backup){
    if(!$f.backup -or $request.blocks -ne $request.block_records.Count){throw 'Saved Play source or block count differs.'}
    Assert-GameplayTripBlocks $s.blocks.blocks $request.block_records
}elseif($request.blocks -eq 1){
    if($request.lamp.state -cne 'minecraft:redstone_lamp[lit=false]'){throw 'Expected a dark lamp on the saved route.'}
    foreach($key in 'x','y','z','state'){
        if($s.blocks.blocks[0].$key -cne $request.lamp.$key){throw "Reopened lamp differs on $key."}
    }
}elseif($request.blocks -ne 0 -or $null -ne $request.lamp){throw 'Unexpected saved trip block record.'}
# Grounded first-person walking can use the original camera throughout.
# A gliding player requires an actual override and an acknowledged reset.
$terminal=$proof.Terminal
if($terminal.camera_override_changed -isnot [bool] -or $terminal.camera_restored -isnot [bool] -or
   $terminal.camera_override_changed -ne $terminal.camera_restored -or
   (!$terminal.camera_override_changed -and ($q.gliding -or $terminal.camera_reset_attempts -ne 0)) -or
   !$terminal.body_visible_baseline_owned -or $terminal.body_hidden -or !$terminal.body_restore_dispatched -or $terminal.control_state_changed){
    throw 'Native camera or body ownership did not return to baseline.'
}
if($ready.first_attachment -or !$ready.resume_position_restored -or $ready.world_id -cne $s.world_id -or
   $ready.patch_sha256 -cne $request.patch_sha256 -or $m.patch_sha256 -cne $request.patch_sha256 -or
   !$m.resume_position_restored -or !$m.resume_checkpoint_present -or $m.resume_checkpoint.gliding -ne $q.gliding -or
   !$m.cleanup_complete -or $m.failure -or $m.terrain_failure -or !$m.terrain_cells_valid -or $m.terrain_tiles -lt $request.tiles -or
   $proof.Failure -or !$proof.ResourcesClosed -or $proof.Terminal.run -cne $v.run -or $proof.Terminal.result -cne 'explicit_stop' -or
   !$proof.Terminal.timers_cancelled -or !$proof.Terrain.CleanupComplete -or
   $proof.Terrain.TileCount -ne $m.terrain_tiles -or $proof.Terrain.CoverageDigest -cne $m.terrain_digest){
    throw 'Reopened movement, native camera cleanup or terrain acknowledgement incomplete.'
}
foreach($axis in 'x','y','z'){
    if([math]::Abs([double]$q.$axis-$ready.initial_position.$axis) -gt .035){throw "Server resume mismatch on $axis."}
}
$dist=[math]::Sqrt([math]::Pow($m.server_position.x-$q.x,2)+[math]::Pow($m.server_position.z-$q.z,2))
if($dist -lt .1){throw 'Reopened motion did not reach the integrated server.'}
Write-Output "KCD_SAVED_TRIP_PASS gliding=$($q.gliding) tiles=$($request.tiles) moved=$dist evidence=$saved"
