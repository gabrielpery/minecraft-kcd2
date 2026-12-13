#Requires -Version 7.3
# Replay a single pre-turn Play frame through the compiled world shader.
# The comparison uses a clear background, independent of KCD scenery depth.
[CmdletBinding()]
param([Parameter(Mandatory)][string]$EvidenceDirectory)
$ErrorActionPreference='Stop'
Set-StrictMode -Version Latest
. (Join-Path $PSScriptRoot 'GameplayHudProfile.ps1')
$dir=Resolve-MineComeGameplayPath $EvidenceDirectory -InRuntime
$turn=& (Join-Path $PSScriptRoot 'Test-GameplayCameraTurnEvidence.ps1') -EvidenceDirectory $dir
$proof=Read-MineComeGameplayJson (Join-Path $dir 'verification.json')
$stream=Read-MineComeGameplayJson (Join-Path $dir 'capture/stream-result.json')
$blocks=Read-MineComeGameplayJson (Join-Path $dir 'gameplay-blocks.json')
$instance=Resolve-MineComeGameplayPath $proof.instance -InRuntime
$fixture=Read-MineComeGameplayJson (Join-Path $instance 'native-depth-fixture.json')
$binding=Read-MineComeGameplayJson (Join-Path $instance 'saves/MineCome-Gameplay/minecome-terrain/binding.json')
if(!$turn.sweep_run_tagged -or $turn.surround_frames -le 0 -or $blocks.run -cne $turn.run -or
   $stream.target_start_filetime -ne $proof.target_start_filetime -or $blocks.target_pid -ne $proof.target_pid -or
   $blocks.target_start_filetime -ne $proof.target_start_filetime -or $blocks.kind -cne 'minecome_gameplay_blocks_v1' -or
   $fixture.kind -cne 'minecome_native_depth_fixture_preparation_v1' -or !$fixture.fixture_only -or
   $instance -ne $fixture.destination_instance -or $instance -eq $fixture.source_instance -or
   $binding.kind -cne 'minecome_gameplay_terrain_v1'){throw 'Missing matching Play turn and separate wall fixture.'}
foreach($receipt in $binding,$blocks){
    if($receipt.world_id -cne $fixture.world_id -or $receipt.patch_run -cne $fixture.patch_run -or
       $receipt.patch_sha256 -cne $fixture.patch_sha256){throw 'Wall world or terrain patch differs.'}
}

# The GPU reference is a solid 3 x 2 x 1 wall. Verify both the seed and
# actual Minecraft blocks against the same six cells, rejecting duplicates.
$x=($fixture.cells.x | Measure-Object -Minimum).Minimum
$y=($fixture.cells.y | Measure-Object -Minimum).Minimum
$z=$fixture.cells[0].z
foreach($cells in $fixture.cells,$blocks.blocks){
    $unique=[Collections.Generic.HashSet[string]]::new()
    foreach($cell in $cells){
        if($cell.x -isnot [long] -or $cell.y -isnot [long] -or $cell.z -isnot [long] -or
           $cell.state -cne 'minecraft:magenta_concrete' -or $cell.x -notin @($x,($x+1),($x+2)) -or
           $cell.y -notin @($y,($y+1)) -or $cell.z -ne $z -or !$unique.Add("$($cell.x),$($cell.y),$($cell.z)")){
            throw 'Unexpected cell in the magenta wall.'
        }
    }
    if($unique.Count -ne 6){throw 'Incomplete 3 x 2 wall.'}
}
# X east, -Z north, Y=64 at the bound host height.
$centre=@(($binding.host_x+$x+1.5),($binding.host_y-$z-.5),($binding.host_z+$y+1-64))

# Validate the receipt identity here. The executable checks the full byte
# count, layout, camera basis and projected wall silhouette.
$frame=Resolve-MineComeGameplayPath (Join-Path $dir 'turn-before.bin') -InRuntime
$header=[byte[]]::new(256)
$file=[IO.File]::OpenRead($frame)
try{$file.ReadExactly($header,0,$header.Length)}finally{$file.Dispose()}
$capture=[BitConverter]::ToInt64($header,88)
$age=$capture-[BitConverter]::ToInt64($header,128)
$first=(Read-MineComeGameplayJson (Join-Path $dir 'sweep.json'))[0]
if([Text.Encoding]::ASCII.GetString($header,16,32) -cne $turn.run -or
   [BitConverter]::ToInt32($header,48) -ne $stream.producer_pid -or [BitConverter]::ToInt32($header,52) -ne $proof.target_pid -or
   [BitConverter]::ToInt64($header,56) -ne $stream.producer_start_filetime -or [BitConverter]::ToInt64($header,64) -ne $proof.target_start_filetime -or
   [BitConverter]::ToInt64($header,72) -ne $stream.expires_utc_ms -or [BitConverter]::ToInt64($header,80) -le 0 -or
   $capture -ge $first.observed_utc_ms -or $capture -ge $stream.expires_utc_ms -or $age -lt 0 -or $age -gt 250){
    throw 'Stale or unrelated pre-turn frame.'
}
$test=Join-Path $script:mcGameplayRoot 'build/native/Release/minecome_world_reprojection_tests.exe'
$shader=Join-Path $script:mcGameplayRoot 'kcd2/hud/shaders/MineComeWorldHud.fx'
$lines=& $test $shader $frame @centre
$wall=@($lines -cmatch '^WALL_REPLAY ')
if($LASTEXITCODE -ne 0 -or $wall.Count -ne 1){throw "Shader wall replay failed. $lines"}
$wall[0]
