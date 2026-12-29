# A Survival grass plot, a fern and a sunflower. Let vanilla choose the wild plants.
[CmdletBinding()]
param([string]$JavaHome='C:/Program Files/Java/jdk-24',[string]$ReceiverPath)
. (Join-Path $PSScriptRoot 'powershell7.ps1')
if($PSVersionTable.PSVersion.Major -lt 7){
 $code=Invoke-MineComePowerShell7 -ScriptPath $PSCommandPath -BoundParameters $PSBoundParameters
 if($code -ne 0){throw "Meadow check failed with exit code $code"}
 return
}
$ErrorActionPreference='Stop'
Set-StrictMode -Version Latest
. (Join-Path $PSScriptRoot 'GameplayScenario.ps1')

$setup=@('/gamemode survival','/gamerule randomTickSpeed 0',
 '/item replace entity @s hotbar.0 with minecraft:grass_block 3',
 '/item replace entity @s hotbar.1 with minecraft:dirt 2',
 '/item replace entity @s hotbar.2 with minecraft:sunflower',
 '/item replace entity @s hotbar.3 with minecraft:fern',
 '/item replace entity @s hotbar.4 with minecraft:bone_meal 3')
function Assert-MeadowCells($B,$Point){
 if($B.owned_count -ne $Point.owned -or $B.blocks.Count -ne $Point.owned){throw 'Unexpected saved meadow size.'}
 foreach($cell in $B.blocks){
  $key="$($cell.x), $($cell.y), $($cell.z)"
  if($Point.cells.$key -cne $cell.state){throw "Saved meadow mismatch at $key."}
 }
}
Invoke-MineComeGameplayScenario -Phase meadow -JavaHome $JavaHome -ReceiverPath $ReceiverPath -Commands $setup `
 -Stages planted,grass,fern,bloom -ResumeStages reloaded,cut -Verify {
 param($s,$f,$checks,$b,$folder)
 $g=$checks.grass
 $last=$checks.bloom
 Assert-MeadowCells $b $last
 if($f.images[3].petal_pixels -lt 100 -or $b.places -ne 7 -or $b.ground_places -ne 5 -or $b.breaks -or $b.fertilizations -ne 3 -or
    $checks.planted.owned -ne 8 -or $g.roots -lt 1 -or $g.roots -gt 3 -or $b.plants_grown -ne $g.roots -or
    $g.owned -lt 8+$g.roots -or $g.owned -gt 8+2*$g.roots -or $b.plants_doubled -lt 1 -or
    $checks.fern.owned -ne $g.owned+1 -or $last.owned -ne $checks.fern.owned -or
    $g.cells.'0, 65, -3' -cne 'minecraft:fern' -or $last.cells.'0, 65, -3' -cne 'minecraft:large_fern[half=lower]' -or
    $last.cells.'0, 66, -3' -cne 'minecraft:large_fern[half=upper]' -or
    $last.cells.'-3, 65, 0' -cne 'minecraft:sunflower[half=lower]' -or $last.cells.'-3, 66, 0' -cne 'minecraft:sunflower[half=upper]' -or
    $f.images[0].world_sha256 -ceq $f.images[1].world_sha256){throw 'Unexpected natural growth or paired plants.'}
 $i=0
 $tick=0
 foreach($point in $checks.planted,$g,$checks.fern,$last){
  if($point.tick -le $tick -or $point.uses -ne $i -or $point.meal -ne 3-$i -or
     $point.flowers+$point.drops -ne [int]($i -eq 3)){throw "Unexpected bone meal cost or duplicate at step $i."}
  $tick=$point.tick
  $i++
 }
} -Reopen {
 param($s,$f,$checks,$b,$folder,$first)
 $before=$first.fixture.checks.bloom
 $loaded=$checks.reloaded
 $cut=$checks.cut
 Assert-MeadowCells $b $cut
 if($f.images[0].petal_pixels -lt 100 -or $f.images[1].petal_pixels -gt 0 -or
     $b.places -or $b.fertilizations -or $b.plants_grown -or $b.plants_doubled -or
    $b.breaks -ne 1 -or $b.survival_breaks -ne 1 -or $loaded.owned -ne $before.owned -or
    $cut.owned -ne $loaded.owned-2 -or $cut.tick-$loaded.tick -lt 32 -or
    $loaded.flowers+$loaded.drops -ne 1 -or $cut.flowers+$cut.drops -ne 2 -or
    $f.images[0].world_sha256 -ceq $f.images[1].world_sha256){throw 'Expected two halves removed by one upper-half break.'}
 foreach($cell in $before.cells.PSObject.Properties){
  $key=$cell.Name
  if($loaded.cells.$key -cne $cell.Value){throw "Reload changed meadow at $key."}
  if($key -cin '-3, 65, 0','-3, 66, 0'){
   if($cut.cells.PSObject.Properties[$key]){throw "Leftover sunflower at $key."}
  }elseif($cut.cells.$key -cne $cell.Value){throw "Harvest changed other plants at $key."}
 }
}
