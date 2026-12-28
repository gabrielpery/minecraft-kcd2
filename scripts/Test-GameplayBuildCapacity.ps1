#Requires -Version 7.3
# Real client/server interactions in a disposable copy of Test-GameplayWorldBlocks.
[CmdletBinding()]
param([Parameter(Mandatory)][string]$SourceEvidenceDirectory,
      [string]$JavaHome='C:/Program Files/Java/jdk-24',[string]$ReceiverPath,[switch]$ShaderReplay,[switch]$Explore)
$ErrorActionPreference='Stop'
Set-StrictMode -Version Latest
. (Join-Path $PSScriptRoot 'GameplaySavedTrip.ps1')
$source=Resolve-MineComeGameplayPath $SourceEvidenceDirectory -InRuntime
$v=Read-MineComeGameplayJson (Join-Path $source 'verification.json')
if($v.kind -cne 'minecome_gameplay_world_blocks_verification_v1' -or $v.result -cne 'passed' -or
   !$v.actual_minecraft -or $v.kcd_connected -or $v.instance -ine (Join-Path $source 'instance') -or
   ($v.launches.phase -join ',') -cne 'world-blocks,world-blocks-resume' -or $v.launches[1].session.blocks.owned_count -ne 0){
    throw 'Expected a completed, cleared standalone WorldBlocks test.'
}
$limit=if($Explore){4096}else{256}
$enclosed=if($Explore){6*6*58}else{0}
if($ShaderReplay -and $Explore){throw 'The shader replay has a fixed 256-cell layout.'}
if($ShaderReplay){
    $test=Join-Path $script:mcGameplayRoot 'build/native/Release/minecome_world_reprojection_tests.exe'
    $shader=Join-Path $script:mcGameplayRoot 'kcd2/hud/shaders/MineComeWorldHud.fx'
    if(!(Test-Path -LiteralPath $test -PathType Leaf)){throw 'Build the Release minecome_world_reprojection_tests target first.'}
}
$run=[guid]::NewGuid().ToString('N')
$directory=Join-Path $script:mcGameplayRoot ('runtime/evidence/build-capacity-'+$run)
$instance=Join-Path $directory 'instance'
$copy=& (Join-Path $PSScriptRoot 'Prepare-NativeDepthFixture.ps1') -SourceInstance $v.instance -DestinationInstance $instance -Capacity -ExploreCapacity:$Explore
$layout=Read-MineComeGameplayJson $copy.FixtureReceipt
if(!$layout.capacity_fixture -or $layout.explore_capacity -ne [bool]$Explore -or $layout.cells.Count -ne ($limit-1) -or $layout.patch_sha256 -cne $v.patch_sha256){throw 'Invalid initial build.'}
$save=Join-Path $instance 'saves/MineCome-Gameplay'
$patch=Join-Path $save 'minecome-terrain/ground-patch.json'
$revision=0L
foreach($phase in 'world-blocks-full','world-blocks-full-resume'){
    $resume=$phase.EndsWith('-resume')
    $d=Join-Path $directory $phase
    if((Get-MineComeGameplayHash $patch) -cne $layout.patch_sha256){throw 'Terrain changed between capacity runs.'}
    $options=@{JavaHome=$JavaHome;InstanceDirectory=$instance;EvidenceDirectory=$d;FixturePhase=$phase;WorldBlocks=$true;Explore=[bool]$Explore;GroundPatchFile=$patch}
    if($ShaderReplay){$options.CapacityFrames=$true}
    if($ReceiverPath){$options.ReceiverPath=$ReceiverPath}
    $job=@(& (Join-Path $PSScriptRoot 'Start-GameplayGuest.ps1') @options | ForEach-Object {
        if($_ -isnot [string] -and $_.PSObject.Properties['VerificationFile']){$_}else{Write-Host $_}
    })
    if($job.Count -ne 1){throw "Missing $phase result."}
    $proof=Read-MineComeGameplayJson $job[0].VerificationFile
    $s=Read-MineComeGameplayJson (Join-Path $d 'gameplay-session.json')
    $b=$s.blocks
    $f=$s.fixture
    $snapshot=Read-MineComeGameplayJson (Join-Path $d 'gameplay-blocks.json')
    $ledger=Read-MineComeGameplayJson (Join-Path $save 'minecome-blocks.json')
    if($proof.result -cne 'passed' -or !$proof.normal_client_exit -or $s.run -cne $proof.run -or !$s.standalone -or
       $s.input_connected -or $s.input_armed_seen -or $s.new_world -or $s.world_id -cne $layout.world_id -or
       !$s.movement.resume_position_restored -or $b.block_limit -ne $limit -or $b.owned_count -ne $limit -or
       $b.places -ne 1 -or $b.breaks -ne [int]$resume -or $b.rejections -ne [int](!$resume) -or
       (!$resume -and $b.last_result -cne 'block_capacity') -or $s.side_block_draws -le 0 -or
       $f.mode -cne $phase -or $f.result -cne 'passed' -or $f.seeded -ne ($limit-1) -or $f.enclosed -ne $enclosed -or $f.turn_frames -lt 30 -or
       $f.full_frames -ne $f.turn_frames -or $f.resume_verified -ne $resume -or $f.native_input_verified -or
       $f.direct_command_api_used -or $snapshot.run -cne $s.run -or $snapshot.world_id -cne $s.world_id -or
       $ledger.world_id -cne $s.world_id -or $b.revision -le $revision -or $b.revision -ne $snapshot.revision -or
       $b.revision -ne $ledger.revision){throw "Incomplete capacity or persistence proof for $phase."}
    $streamPath=Join-Path $d 'capture/stream-result.json'
    $publication=Read-MineComeGameplayJson $streamPath
    $stream=$publication.lab_evidence
    if((Get-Item -LiteralPath $streamPath).Length -gt 65536 -or !$stream.summary_only -or
       $stream.session_file -cne 'gameplay-session.json' -or $stream.run -cne $s.run -or
       $stream.world_id -cne $s.world_id -or $stream.blocks.revision -ne $b.revision -or
       $stream.blocks.block_limit -ne $b.block_limit -or $stream.blocks.owned_count -ne $b.owned_count -or
       $stream.blocks.PSObject.Properties['blocks']){throw "Incomplete or unbounded stream summary for $phase."}
    # The layout always spans four chunks, including the upper tower.
    # Each frame still validates every loaded cell before submitting models.
    if($b.render_state_reads -lt ([long]$limit*$f.turn_frames) -or $b.render_state_reads -gt $b.render_owned_samples -or
       $b.render_chunk_probes -lt (4L*$f.turn_frames) -or 4L*$b.render_owned_samples -lt ($limit-1L)*$b.render_chunk_probes -or
       4L*$b.render_owned_samples -gt [long]$limit*$b.render_chunk_probes){
        throw "Unexpected render chunk or cell work in $phase."
    }
    $received=Read-MineComeGameplayJson (Join-Path $d 'receiver.json')
    if($s.capture.render_paced_fps_limit -ne 60 -or $s.capture.pending_slots -or
       $s.capture.direct_world_reads -lt 30 -or $publication.raw_layer_frames -lt 30 -or
       $publication.raw_layer_frames -gt $f.turn_frames -or $publication.raw_layer_frames -gt $publication.published_frames -or
       $publication.mapped_frames -gt $publication.raw_layer_frames -or $received.run -cne $s.run -or
       $received.layered_frames -lt 30 -or !$received.closed_seen -or $received.kcd_compositing_verified){
        throw "Missing paced layer delivery in $phase."
    }
    $revision=$b.revision
    $item=if($resume){'minecraft:redstone_block'}else{'minecraft:dirt'}
    if(($f.submitted_commands -join '|') -cne "/item replace entity @s hotbar.0 with $item"){throw 'Unexpected test setup command.'}
    $expected=@($layout.cells)+@([pscustomobject]@{x=2;y=64;z=0;state=$item})
    Assert-GameplayTripBlocks $ledger.blocks $expected
    Assert-GameplayTripBlocks $snapshot.blocks $expected
    Assert-GameplayTripBlocks $b.blocks $expected
    "BUILD_CAPACITY_PHASE phase=$phase blocks=$($b.owned_count) revision=$revision turn_frames=$($f.turn_frames) enclosed=$($f.enclosed) raw=$($publication.raw_layer_frames) mapped=$($publication.mapped_frames) p95_ms=$($publication.capture_to_publish_p95_ms) side_draws=$($s.side_block_draws) chunk_probes=$($b.render_chunk_probes) owned_samples=$($b.render_owned_samples)"
}
$original=Join-Path $v.instance 'saves/MineCome-Gameplay'
foreach($record in $layout.source_files){
    if((Get-MineComeGameplayHash (Join-Path $original $record.path)) -cne $record.sha256){throw 'Original fixture changed.'}
}
if($ShaderReplay){
    $binding=Read-MineComeGameplayJson (Join-Path $save 'minecome-terrain/binding.json')
    $centre=@($binding.host_x,$binding.host_y,$binding.host_z)
    foreach($phase in 'world-blocks-full','world-blocks-full-resume'){
        foreach($index in 0..3){
            $frame=Join-Path $directory "$phase/turn-capacity-$index.bin"
            $lines=& $test $shader $frame --capacity @centre
            $code=$LASTEXITCODE
            $lines|Set-Content -LiteralPath "$frame.log" -Encoding utf8NoBOM
            $proof=@($lines|Where-Object {$_ -clike 'CAPACITY_REPLAY views=12 *'})
            if($code -ne 0 -or $proof.Count -ne 1){throw "Missing shader verification for $phase frame $index."}
            "BUILD_CAPACITY_SHADER phase=$phase frame=$index $proof"
        }
    }
}
"GAMEPLAY_BUILD_CAPACITY_PASS evidence=$directory"
