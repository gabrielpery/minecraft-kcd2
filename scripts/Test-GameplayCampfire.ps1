# Two ordinary Survival launches. Cooking and scattering run on the integrated server.
[CmdletBinding()]
param([string]$JavaHome='C:/Program Files/Java/jdk-24',[string]$ReceiverPath,[switch]$Water)
. (Join-Path $PSScriptRoot 'powershell7.ps1')
if($PSVersionTable.PSVersion.Major -lt 7){
 $code=Invoke-MineComePowerShell7 -ScriptPath $PSCommandPath -BoundParameters $PSBoundParameters
 if($code -ne 0){throw "Campfire check failed with exit code $code"}
 return
}
$ErrorActionPreference='Stop'
Set-StrictMode -Version Latest
. (Join-Path $PSScriptRoot 'GameplayScenario.ps1')

if($Water){
 $setup=@('/gamemode survival',
  '/item replace entity @s hotbar.0 with minecraft:hay_block',
  '/item replace entity @s hotbar.1 with minecraft:soul_campfire',
  '/item replace entity @s hotbar.2 with minecraft:cod',
  '/item replace entity @s hotbar.3 with minecraft:water_bucket',
  '/item replace entity @s hotbar.4 with minecraft:fire_charge')
 Invoke-MineComeGameplayScenario -Phase signal-fire -JavaHome $JavaHome -ReceiverPath $ReceiverPath -Commands $setup `
  -Stages signal,wet,dry,relit -Verify {
   param($s,$f,$checks,$b,$folder)
   if($b.places -ne 2 -or $b.ground_places -ne 1 -or $b.water_pours -ne 1 -or $b.water_pickups -ne 1 -or
      $b.campfire_meals -ne 1 -or $b.campfires_lit -ne 1 -or $b.tnt_ignitions -or $checks.signal.cod -or
      $checks.wet.cod -ne 1 -or $checks.wet.water_bucket -or !$checks.dry.water_bucket -or $checks.dry.cod -ne 1 -or
      $checks.relit.cod -ne 1 -or $checks.relit.charges -or $checks.signal.state -cne $checks.relit.state -or
      $checks.wet.state -cne 'minecraft:soul_campfire[facing=east,lit=false,signal_fire=true,waterlogged=true]' -or
      $checks.dry.state -cne $checks.wet.state.Replace('waterlogged=true','waterlogged=false') -or
      $checks.relit.state -cne $checks.dry.state.Replace('lit=false','lit=true')){
    throw 'The signal fire, cooking inventory, bucket or fire charge did not match.'
   }
  }
 return
}
$setup=@('/gamemode survival',
 '/item replace entity @s hotbar.0 with minecraft:campfire',
 '/item replace entity @s hotbar.1 with minecraft:iron_shovel',
 '/item replace entity @s hotbar.2 with minecraft:flint_and_steel',
 '/item replace entity @s hotbar.3 with minecraft:beef 4')
function Assert-CampfireState($Point,[string]$Light,[int]$Shovel,[int]$Flint,[int]$Raw,[int]$Cooking){
 if($Point.block -cne "minecraft:campfire[facing=east,lit=$Light,signal_fire=false,waterlogged=false]" -or
    $Point.shovel -ne $Shovel -or $Point.flint -ne $Flint -or $Point.raw -ne $Raw -or
    $Point.cooking -ne $Cooking -or $Point.steak -ne $Point.picked -or
    $Point.drops+$Point.steak+$Point.raw+$Point.cooking -ne 4){
  throw "Unexpected campfire, tool wear or portions at tick $($Point.tick)."
 }
}
function Assert-CampfireLedger($B,$Last,[int]$Places){
 if($B.places -ne $Places -or $B.ground_places -ne $Places -or $B.breaks -or $B.tnt_ignitions -or
    $B.campfire_meals -ne 4*$Places -or $B.campfires_lit -ne $Places -or $B.campfires_out -ne 1 -or
    $B.owned_count -ne 1 -or $B.blocks.Count -ne 1 -or $B.blocks[0].state -cne $Last.block -or
    $B.blocks[0].x -ne 2 -or $B.blocks[0].y -ne 64 -or $B.blocks[0].z -ne 0){
  throw 'Expected one persistent campfire and no other edits.'
 }
}
Invoke-MineComeGameplayScenario -Phase campfire -JavaHome $JavaHome -ReceiverPath $ReceiverPath -Commands $setup `
 -Stages cold,cooking -ResumeStages reloaded,cooked -Verify {
 param($s,$f,$checks,$b,$folder)
 Assert-CampfireLedger $b $checks.cooking 1
 Assert-CampfireState $checks.placed true 0 0 4 0
 Assert-CampfireState $checks.cold false 1 0 4 0
 Assert-CampfireState $checks.relit true 1 1 4 0
 if($checks.placed.tick -ge $checks.cold.tick -or $checks.cold.tick -ge $checks.relit.tick -or
    $f.images[0].world_sha256 -ceq $f.images[1].world_sha256){throw 'Missing visible extinguish or relight transition.'}
 $n=0
 $previous=$checks.relit.tick
 foreach($point in $checks.one,$checks.two,$checks.three,$checks.cooking){
  $n++
  Assert-CampfireState $point true 1 1 (4-$n) $n
  if($point.tick -le $previous -or $point.uses -ne $n){throw 'Expected four separate campfire interactions.'}
  $previous=$point.tick
 }
} -Reopen {
 param($s,$f,$checks,$b,$folder,$first)
 Assert-CampfireLedger $b $checks.picked 0
 foreach($point in $checks.reloaded,$checks.simmer,$checks.roast){
  Assert-CampfireState $point true 1 1 0 4
 }
 Assert-CampfireState $checks.cooked true 1 1 0 0
 Assert-CampfireState $checks.picked false 2 1 0 0
 if($first.fixture.checks.cooking.block -cne $checks.reloaded.block -or
    $checks.simmer.tick-$checks.reloaded.tick -lt 190 -or $checks.roast.tick-$checks.simmer.tick -lt 190 -or
    $checks.cooked.tick -le $checks.roast.tick -or $checks.picked.tick -le $checks.cooked.tick -or
    $checks.cooked.drops -lt 1 -or $f.images[1].metadata.dropped_item_render_count -lt 1 -or
    $checks.picked.steak -ne 4 -or $checks.picked.drops -ne 0 -or $s.movement.server_walk -le 0){
  throw 'Expected the saved food to finish cooking, scatter, render and enter the inventory by walking.'
 }
}
