[CmdletBinding()]
param([string]$JavaHome='C:/Program Files/Java/jdk-24',[string]$ReceiverPath,[switch]$Oak)
. (Join-Path $PSScriptRoot 'powershell7.ps1')
if($PSVersionTable.PSVersion.Major -lt 7){
 $code=Invoke-MineComePowerShell7 -ScriptPath $PSCommandPath -BoundParameters $PSBoundParameters
 if($code -ne 0){throw "Gameplay check failed with exit code $code"}
 return
}
$ErrorActionPreference='Stop';Set-StrictMode -Version Latest
. (Join-Path $PSScriptRoot 'GameplayScenario.ps1')

$resumeCheck={
 param($Session,$Fixture,$Checks,$Blocks,$Folder,$First)
 if($Fixture.stage -cne 'closed' -or $Blocks.places -ne 0 -or $Blocks.breaks -ne 0 -or
    $Blocks.trees_grown -ne 0 -or $Blocks.tree_refusals -ne 0){throw 'Unexpected growth or harvesting after reload.'}
 $before=$First.fixture.checks.harvested
 foreach($key in 'owned','dropped_logs','player_logs','trunk','leaves','soil','base','bone_meal','axe_damage'){
  if($Checks.reloaded.$key -cne $before.$key){throw "Orchard reload differs at $key."}
 }
 if($Checks.reloaded.dropped_logs -ne 1 -or $Checks.pickup.dropped_logs -ne 0 -or $Checks.pickup.player_logs -ne 1 -or
    $Checks.recipe.inputs -ne 1 -or $Checks.recipe.cursor -ne 0 -or $Checks.recipe.crafted -ne 0 -or
    $Checks.crafted.crafted -ne 4 -or $Checks.closed.planks -ne 4 -or $Checks.closed.client.planks -ne 4 -or
    $Checks.closed.cursor -ne 0 -or $Checks.closed.inputs -ne 0 -or $Checks.closed.player_logs -ne 0 -or
    $Checks.closed.dropped_logs -ne 0 -or $Checks.closed.owned -ne $before.owned -or
    !$Fixture.images[0].depth_finite_unit_range -or $Fixture.images[0].world_with_depth_pixels -lt 100){
  throw 'Expected one saved drop to become four planks in the player grid.'
 }
}
$phaseName=if($Oak){'orchard-oak'}else{'orchard'}
$wood=if($Oak){'oak'}else{'birch'}
$height=if($Oak){4}else{5}
$commands=@('/gamemode survival','/weather clear','/gamerule randomTickSpeed 0',
 '/item replace entity @s hotbar.0 with minecraft:dirt',
 "/item replace entity @s hotbar.1 with minecraft:$($wood)_sapling",
 '/item replace entity @s hotbar.2 with minecraft:bone_meal 64',
 '/item replace entity @s hotbar.3 with minecraft:iron_axe')
if($Oak){$commands+=@('/time set noon','/gamerule randomTickSpeed 1536','/gamerule randomTickSpeed 0')}
Invoke-MineComeGameplayScenario -Phase $phaseName -JavaHome $JavaHome -ReceiverPath $ReceiverPath -Commands $commands `
 -Stages sapling,tree -ResumeStages reloaded -Reopen $resumeCheck -Verify {
 param($Session,$Fixture,$Checks,$Blocks,$Folder)
 $spent=$Checks.bone_meal_spent
 if($Fixture.stage -cne 'loot' -or $Blocks.places -ne 2 -or $Blocks.breaks -ne 1 -or
    $Blocks.survival_breaks -ne 1 -or $Blocks.fertilizations -ne $spent -or $Blocks.trees_grown -ne 1 -or
    (!$Oak -and ($Blocks.tree_refusals -ne 0 -or $spent -lt 2)) -or ($Oak -and $spent -ne 0) -or $spent -gt 64 -or $Checks.growth.Count -ne $spent){
  throw 'Growth or harvest action counters differ.'
 }
 $last=0
 $growthStage=if($Oak){'natural'}else{'budding'}
 foreach($name in 'supplied','dirt','sapling',$growthStage,'tree','harvested'){
  $p=$Checks.$name
  if($p.tick -le $last -or $p.mode -cne 'survival' -or $p.random_tick_speed -ne $(if($name -eq 'natural'){1536}else{0})){throw "Timeline differs in $name."}
  $last=$p.tick
  foreach($property in 'base','stage','dirt','soil','saplings','axes','axe_damage','player_logs','bone_meal','trunk','leaves','slot'){
   if($p.$property -cne $p.client.$property){throw "Client and server differ on $property during $name."}
  }
 }
 $tree=$Checks.tree;$after=$Checks.harvested
 if(!$Checks.dirt.soil -or $Checks.dirt.owned -ne 1 -or $Checks.sapling.owned -ne 2 -or
    $Checks.sapling.stage -ne 0 -or (!$Oak -and $Checks.budding.stage -ne 1) -or ($Oak -and $Checks.natural.base -cne 'oak_log') -or
    $tree.base -cne "$($wood)_log" -or $tree.trunk -lt $height -or $tree.trunk -gt $height+2 -or $tree.leaves -le 0 -or
    $tree.owned -ne 1+$tree.trunk+$tree.leaves -or $Blocks.tree_cells -ne $tree.owned-1 -or
    $after.trunk -ne $tree.trunk-1 -or $after.leaves -ne $tree.leaves -or $after.base -cne 'air' -or
    $after.axe_damage -ne 1 -or $after.dropped_logs+$after.player_logs -ne 1 -or $after.bone_meal -ne 64-$spent){
  throw 'Sapling, generated crown, tool wear or log drop differs.'
 }
 $uses=0
 foreach($entry in $Checks.growth){
  $uses++
  if($entry.meal_uses -ne $uses -or $entry.bone_meal -ne 64-$uses){throw 'An application of bone meal was lost.'}
 }
 foreach($image in $Fixture.images){
  if(!$image.depth_finite_unit_range -or $image.world_with_depth_pixels -lt 100 -or $image.metadata.screen_kind -cne 'none'){
   throw 'Missing visible growth or depth.'
  }
 }
}
