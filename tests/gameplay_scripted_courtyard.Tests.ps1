#Requires -Version 7.3
# Exercise only the verifier. These records exist in memory and are never
# persisted, published, or used as measurements of either game.
$ErrorActionPreference='Stop'
Set-StrictMode -Version Latest
$script:mcGameplayRoot=Split-Path -Parent $PSScriptRoot
. (Join-Path $script:mcGameplayRoot 'scripts/GameplayCourtyard.ps1')
$script:records=@{}
function Resolve-MineComeGameplayPath([string]$Path,[switch]$InRuntime){[IO.Path]::GetFullPath($Path)}
function Read-MineComeGameplayJson([string]$Path){
    $key=Split-Path -Leaf $Path
    if(!$script:records.ContainsKey($key)){throw "Unexpected record $key"}
    return $script:records[$key]
}
$run=[guid]::NewGuid().ToString('N')
$directory=Join-Path $script:mcGameplayRoot "runtime/evidence/verifier-test-$run"
$instance=Join-Path $script:mcGameplayRoot "runtime/gameplay/turn-courtyard-scripted-$run"
$cells=@(Get-GameplayCourtyard | ForEach-Object {
    [pscustomobject]@{x=[long]$_.x;y=[long]$_.y;z=[long]$_.z;state=$_.state}
})
$world=[guid]::NewGuid().ToString()
$script:records['native-depth-fixture.json']=@{
    source_instance=Join-Path $script:mcGameplayRoot 'runtime/gameplay/source-fixture'
    kind='minecome_native_depth_fixture_preparation_v1';fixture_only=$true;destination_instance=$instance
    run=$run;result='prepared_not_run';cells=$cells;world_id=$world;patch_run=$run;patch_sha256='a'*64
}
$script:records['minecome-blocks.json']=@{kind='minecome_gameplay_block_ledger_v1';world_id=$world
    patch_run=$run;patch_sha256='a'*64;blocks=$cells}
$script:records['verification.json']=@{run=$run;kind='minecome_gameplay_kcd_session_v1';result='passed'
    normal_client_exit=$true;scripted_world=$true;courtyard_check=$true;world_blocks_profile=$true
    explore_profile=$true;combat_profile=$false;smoke_seconds=36;instance=$instance;target_pid=123;target_start_filetime=456L}
$script:records['gameplay-session.json']=@{run=$run;kind='minecome_gameplay_session_v1';world_id=$world
    standalone=$false;scripted_world=$true;failure=$null;new_world=$false;normal_shutdown_requested=$true
    controls_released=$true;producer_finished=$true;producer_failure=$null;owned_window_hidden=$true
    input_connected=$false;input_events_applied=0;input_armed_seen=$false
    movement=@{cleanup_complete=$true;resume_position_restored=$true};blocks=@{cleanup_complete=$true}
    world_block_render_frames=2040;capture=@{pending_slots=0;enqueued=2101;completed=2100
        direct_world_discarded=0;gpu_depth_packs=2101;direct_world_reads=2101}}
$script:records['host-movement.json']=@{Terminal=@{run=$run;result='explicit_stop'};ResourcesClosed=$true
    Failure=$null;LastView=@{run=$run;seq=1200L}
    ViewTiming=@{Run=@{request_to_view_ms=@{count=500;invalid=0;p50=10;p95=23}}}}
$script:records['stream-result.json']=@{run=$run;result='stopped';target_pid=123;target_start_filetime=456L
    publication_timing=@{published_frames=2100;publication_span_ms=35000;published_fps=60.0}}
$script:records['courtyard-pan.json']=Measure-CourtyardPanMarkers $run (@(foreach($i in 3,8,13,18){
    "[MineComePan] $run $i $($i*80) $i.000000000"
}) -join "`n")
$script:records['sweep.json']=@(foreach($i in 1..780){
    $t=$i/40.
    $angle=.7+.6*[Math]::Sin(6.28*$t*(.55+.018*$t))
    $tilt=.2*[Math]::Sin(5*$t)
    [pscustomobject]@{run=$run;t=$t;seq=$i;x=-[Math]::Sin($angle)*[Math]::Cos($tilt);z=[Math]::Sin($tilt)
        age=5;observed_utc_ms=1005+$i*25;eye=@{x=$t*.5;y=0}}
})
$proof=Read-ScriptedCourtyardStream $directory -RequireGpuDepth
if($proof.run -cne $run -or $proof.native_composition -or $proof.pan_fps -ne 80 -or $proof.guest_fps -ne 60){
    throw 'Verifier misreported the scope of the test.'
}
$turns=Measure-GameplayMovingTurns $script:records['sweep.json'] @{started_utc_ms=1000;ended_utc_ms=20500}
if($turns.fast -lt 5){throw 'Missing independent moving turns.'}
$script:checks=2
function Assert-Refused($Entry,$Field,$Wrong,[string]$Reason){
    $previous=$Entry.$Field
    try{
        $Entry.$Field=$Wrong
        try{$null=Read-ScriptedCourtyardStream $directory -RequireGpuDepth}
        catch{if(!$_.Exception.Message.StartsWith($Reason)){throw};$script:checks++;return}
        throw "Verifier accepted changed $Field"
    }finally{$Entry.$Field=$previous}
}
$session=$script:records['gameplay-session.json']
Assert-Refused $session input_armed_seen $true 'Missing isolated'
Assert-Refused $session input_events_applied 1 'Missing isolated'
Assert-Refused $session.movement resume_position_restored $false 'Missing isolated'
Assert-Refused $session.capture pending_slots 1 'Incomplete camera'
Assert-Refused $session.capture gpu_depth_packs 0 'Incomplete camera'
Assert-Refused $script:records['stream-result.json'] target_pid 124 'Missing isolated'
Assert-Refused $script:records['native-depth-fixture.json'] source_instance $instance 'Prepare a separate'
Assert-Refused $script:records['minecome-blocks.json'] world_id 'other' 'Courtyard save identity'
Assert-Refused $script:records['sweep.json'][10] seq 1 'Invalid scripted sweep'
Assert-Refused $script:records['sweep.json'][25] age 251 'Invalid scripted sweep'
Assert-Refused $script:records['sweep.json'][16] run ('0'*32) 'Invalid scripted sweep'
Assert-Refused $cells[10] state 'minecraft:air' 'Unexpected courtyard'
"GAMEPLAY_SCRIPTED_COURTYARD_TEST_PASS checks=$script:checks"
