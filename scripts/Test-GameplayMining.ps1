# Observe actual Survival damage stages, interruption and a final tool harvest.
[CmdletBinding()]
param([string]$JavaHome='C:/Program Files/Java/jdk-24',[string]$ReceiverPath)
. (Join-Path $PSScriptRoot 'powershell7.ps1')
if($PSVersionTable.PSVersion.Major -lt 7){
 $code=Invoke-MineComePowerShell7 -ScriptPath $PSCommandPath -BoundParameters $PSBoundParameters
 if($code -ne 0){throw "Mining check failed with exit code $code"}
 return
}
$ErrorActionPreference='Stop';Set-StrictMode -Version Latest
. (Join-Path $PSScriptRoot 'GameplayScenario.ps1')

$commands=@('/gamemode survival','/item replace entity @s hotbar.0 with minecraft:stone',
            '/item replace entity @s hotbar.1 with minecraft:iron_pickaxe',
            '/item replace entity @s hotbar.2 with minecraft:diamond_sword')
Invoke-MineComeGameplayScenario -Phase mining -JavaHome $JavaHome -ReceiverPath $ReceiverPath -Commands $commands -Stages intact,early,late,reset -Verify {
 param($session,$fixture,$checks,$blocks,$folder)
 if(!$session.new_world -or !$session.standalone -or !$session.controls_released -or $session.mining_render_frames -lt 2 -or
    $session.failure -or $session.producer_failure -or $fixture.stage -cne 'harvested' -or
    ($checks.PSObject.Properties.Name -join '|') -cne 'start|intact|reset|harvested' -or
    $blocks.places -ne 1 -or $blocks.ground_places -ne 1 -or $blocks.breaks -ne 1 -or
    $blocks.survival_breaks -ne 1 -or $blocks.survival_preserved_ticks -lt 30 -or
    $blocks.partial_releases -ne 1 -or $blocks.final_strikes -ne 1 -or $blocks.cancellations -ne 2 -or
    $blocks.rejections -ne 2 -or $blocks.air_swings -ne 2 -or $blocks.owned_count -ne 0 -or @($blocks.blocks).Count -ne 0){
  throw 'Expected one interrupted Survival strike, one completed strike and a cleared ledger.'
 }
 $prior=-1
 foreach($name in 'start','intact','reset','harvested'){
  $point=$checks.$name
  $present=$name -in 'intact','reset'
  $mined=[int]($name -ceq 'harvested')
  if(!$point.survival -or $point.tick -le $prior -or $point.slot -ne $mined -or
     $point.stock -ne [int]($name -ceq 'start') -or $point.empty_hand -ne $present -or
     $point.stone -ne $present -or $point.owned -ne [int]$present -or
     $point.damage -ne $mined -or $point.mined -ne $mined -or $point.picked_up -ne $point.inventory -or
     $point.inventory+$point.drops -ne $mined){
   throw "Stone, held item, durability, mining stat or cobblestone differs at $name."
  }
  $prior=$point.tick
 }
 if($checks.harvested.sword_presses -ne 3 -or $checks.harvested.sword_damage -ne 0){
  throw 'A quick, obstructed or displaced sword swing failed or wore the sword.'
 }
 if($checks.reset.result -cne 'cancelled_partial_break' -or $checks.intact.fist_ticks -ne 0 -or
    $checks.reset.fist_ticks -lt 65 -or $checks.reset.fist_ticks -ge 138 -or $checks.reset.server_holds -lt 40 -or
    $checks.harvested.fist_ticks -ne $checks.reset.fist_ticks){
  throw 'Expected the empty-hand strike to be released after real progress and before the final strike.'
 }
 $intact,$early,$late,$reset=$fixture.images
 foreach($image in $fixture.images){
  $meta=$image.metadata
  $pos=$meta.outline_position
  if($meta.screen_kind -cne 'none' -or $meta.selected_slot -ne 0 -or $meta.rendered_world_blocks -ne 1 -or
     !$meta.world_block_outline -or $pos.x -ne 2 -or $pos.y -ne 64 -or $pos.z -ne 0 -or
     $image.outline_samples -ne 772 -or $image.outline_covered -gt 50 -or $image.outline_gaps -gt 7 -or $image.longest_gap -gt 2 -or
     $image.face_pixels -ne $intact.face_pixels -or $image.compared_pixels -lt 1000 -or
     $image.compared_pixels -gt $image.face_pixels -or $image.compared_pixels -gt $image.world_pixels -or
     $image.changed_pixels -gt $image.compared_pixels -or $image.darkened_pixels -gt $image.changed_pixels){
   throw "Expected depth-qualified stone pixels without foreground interference at $($image.stage)."
  }
  foreach($field in 'origin','forward','up','vertical_fov'){
   if(($meta.world_camera.$field|ConvertTo-Json -Compress) -cne ($intact.metadata.world_camera.$field|ConvertTo-Json -Compress)){
    throw "Mining camera changed at $($image.stage)."
   }
  }
 }
 # Compare only visible face interiors in the unflattened world plane. A
 # hand crossing a crack must not be counted as new damage or a repair.
 if($intact.metadata.block_particles -ne 0 -or $reset.metadata.block_particles -ne 0 -or
       $intact.chip_pixels -ne 0 -or $reset.chip_pixels -ne 0 -or $intact.outline_covered -ne 0 -or $reset.outline_covered -ne 0 -or
       $early.metadata.block_particles -lt 1 -or $late.metadata.block_particles -lt 1 -or
       ($early.chip_pixels+$late.chip_pixels) -lt 1){
        throw "Missing or lingering foreground mining particles. Early $($early.chip_pixels), late $($late.chip_pixels), reset $($reset.chip_pixels)."
    }
    if($intact.metadata.mining_stage -ne -1 -or $reset.metadata.mining_stage -ne -1 -or
    $early.metadata.mining_stage -notin 1,2,3 -or $late.metadata.mining_stage -notin 6,7,8 -or
    $intact.changed_pixels -ne 0 -or $early.changed_pixels -lt 60 -or $early.darkened_pixels -lt 20 -or
    $late.early_pixels_visible -lt 20 -or $late.changed_pixels -lt $late.early_pixels_visible+60 -or
    $late.new_changed_pixels -lt 60 -or $late.darkened_pixels -lt 40 -or
    $reset.changed_pixels -gt $reset.compared_pixels*.005 -or $reset.changed_pixels -gt $early.changed_pixels*.1){
  throw "Staged mining pixels did not grow and clear. Early $($early.changed_pixels), late $($late.changed_pixels), reset $($reset.changed_pixels)."
 }
 Write-Output "MINING_CRACKS chips=$($early.chip_pixels)/$($late.chip_pixels) outline_gaps=$($intact.outline_gaps)/$($intact.outline_samples) early=$($early.metadata.mining_stage)/$($early.changed_pixels) late=$($late.metadata.mining_stage)/$($late.changed_pixels) reset=$($reset.changed_pixels) tool_damage=1 cobblestone=1"
}
