#Requires -Version 7.3
# Replay captured Play frames through the compiled world shader.
# The comparison uses a clear background, independent of KCD scenery depth.
[CmdletBinding()]
param([Parameter(Mandatory)][string]$EvidenceDirectory,[switch]$Pillars,[switch]$DuringSweep)
if($DuringSweep -and !$Pillars){throw 'Mid-turn comparison requires a pillar fixture.'}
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

# Check the seed and live block ledger independently against the same
# geometry. Only the controlled three-column fixture uses the second mode.
$x=($fixture.cells.x | Measure-Object -Minimum).Minimum
$y=($fixture.cells.y | Measure-Object -Minimum).Minimum
$z=$fixture.cells[0].z
$columns=if($Pillars){
    $y=66
    @(@(-2,-4),@(0,0),@(3,3))
}else{@(@($x,$z),@(($x+1),$z),@(($x+2),$z))}
$expected=foreach($column in $columns){foreach($h in $y,($y+1)){"$($column[0]),$h,$($column[1])"}}
foreach($cells in $fixture.cells,$blocks.blocks){
    $unique=[Collections.Generic.HashSet[string]]::new()
    foreach($cell in $cells){
        if($cell.x -isnot [long] -or $cell.y -isnot [long] -or $cell.z -isnot [long] -or
           $cell.state -cne 'minecraft:magenta_concrete' -or
           "$($cell.x),$($cell.y),$($cell.z)" -cnotin $expected -or !$unique.Add("$($cell.x),$($cell.y),$($cell.z)")){
            throw 'Unexpected cell in the magenta wall.'
        }
    }
    if($unique.Count -ne 6){throw 'Incomplete six-block turn fixture.'}
}
# X east, -Z north, Y=64 at the bound host height.
if($Pillars){
    $centre=@('--pillars')
    foreach($column in $columns){
        $centre+=@(($binding.host_x+$column[0]+.5),($binding.host_y-$column[1]-.5),($binding.host_z+$y+1-64))
    }
}else{$centre=@(($binding.host_x+$x+1.5),($binding.host_y-$z-.5),($binding.host_z+$y+1-64))}

# Validate the receipt identity here. The executable checks the full byte
# count, layout, camera basis and projected wall silhouette.
$sweep=Read-MineComeGameplayJson (Join-Path $dir 'sweep.json')
$first=$sweep[0]
$last=$sweep[-1]
$previousSequence=0L
$previousTime=0L
$frames=if($DuringSweep){'turn-before.bin','turn-pan-1.bin','turn-pan-2.bin','turn-pan-3.bin'}else{'turn-before.bin'}
$directions=[Collections.Generic.List[double]]::new()
foreach($name in $frames){
    $frame=Resolve-MineComeGameplayPath (Join-Path $dir $name) -InRuntime
    $header=[byte[]]::new(256)
    $file=[IO.File]::OpenRead($frame)
    try{$file.ReadExactly($header,0,$header.Length)}finally{$file.Dispose()}
    $capture=[BitConverter]::ToInt64($header,88)
    $age=$capture-[BitConverter]::ToInt64($header,128)
    $sequence=[BitConverter]::ToInt64($header,80)
    $before=$name -eq 'turn-before.bin'
    if([Text.Encoding]::ASCII.GetString($header,16,32) -cne $turn.run -or
       [BitConverter]::ToInt32($header,48) -ne $stream.producer_pid -or [BitConverter]::ToInt32($header,52) -ne $proof.target_pid -or
       [BitConverter]::ToInt64($header,56) -ne $stream.producer_start_filetime -or [BitConverter]::ToInt64($header,64) -ne $proof.target_start_filetime -or
       [BitConverter]::ToInt64($header,72) -ne $stream.expires_utc_ms -or $sequence -le $previousSequence -or
       $capture -le $previousTime -or ($before -and $capture -ge $first.observed_utc_ms) -or
       (!$before -and ($capture -lt $first.observed_utc_ms -or $capture -gt $last.observed_utc_ms)) -or $capture -ge $stream.expires_utc_ms -or $age -lt 0 -or $age -gt 250){
        throw "Stale or unrelated camera capture $name."
    }
    $previousSequence=$sequence
    $previousTime=$capture
    if(!$before){$directions.Add([BitConverter]::ToSingle($header,148))}
    $test=Join-Path $script:mcGameplayRoot 'build/native/Release/minecome_world_reprojection_tests.exe'
    $shader=Join-Path $script:mcGameplayRoot 'kcd2/hud/shaders/MineComeWorldHud.fx'
    $lines=& $test $shader $frame @centre
    $prefix=if($Pillars){'^PILLARS_REPLAY '}else{'^WALL_REPLAY '}
    $wall=@($lines -cmatch $prefix)
    if($LASTEXITCODE -ne 0 -or $wall.Count -ne 1){throw "Shader wall replay failed for $name. $lines"}
    if($DuringSweep){"$name $($wall[0])"}else{$wall[0]}
}
if($DuringSweep -and [Math]::Abs($directions[0]-$directions[1]) -lt .45){
    throw 'Guest camera did not reach both sides of the sweep.'
}
