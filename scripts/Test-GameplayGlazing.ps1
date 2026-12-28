[CmdletBinding()]
param([string]$JavaHome='C:/Program Files/Java/jdk-24',[string]$ReceiverPath)
. (Join-Path $PSScriptRoot 'powershell7.ps1')
if($PSVersionTable.PSVersion.Major -lt 7){
 $code=Invoke-MineComePowerShell7 -ScriptPath $PSCommandPath -BoundParameters $PSBoundParameters
 if($code -ne 0){throw "Gameplay check failed with exit code $code"}
 return
}
$ErrorActionPreference='Stop';Set-StrictMode -Version Latest
. (Join-Path $PSScriptRoot 'GameplayScenario.ps1')

$commands=@('/gamemode survival','/weather clear','/item replace entity @s hotbar.0 with minecraft:white_concrete',
 '/item replace entity @s hotbar.1 with minecraft:red_stained_glass','/item replace entity @s hotbar.2 with minecraft:blue_stained_glass_pane 2')
Invoke-MineComeGameplayScenario -Phase glazing -JavaHome $JavaHome -ReceiverPath $ReceiverPath -Commands $commands -Stages backing,red,restored,blue -Verify {
 param($Session,$Fixture,$Checks,$Blocks,$Folder)
 if($Fixture.stage -cne 'blue' -or $Checks.glass_colors -ne 16 -or $Checks.pane_colors -ne 16 -or
    $Checks.dry_pane_states -ne 256 -or $Checks.wet_pane_states -ne 256 -or !$Checks.tinted_glass -or
    $Blocks.owned_count -ne 3 -or $Blocks.places -ne 4 -or $Blocks.breaks -ne 1 -or $Blocks.survival_breaks -ne 1){
  throw 'Glass registry, placement or Survival mining differs.'
 }
 $air='minecraft:air';$white='minecraft:white_concrete';$red='minecraft:red_stained_glass'
 $single='minecraft:blue_stained_glass_pane[east=false,north=false,south=false,waterlogged=false,west=false]'
 $front='minecraft:blue_stained_glass_pane[east=true,north=true,south=false,waterlogged=false,west=false]'
 $adjacent=$single.Replace('south=false','south=true')
 $timeline=[ordered]@{
  supplied=@(0,1,1,2,$air,$air,$air,0)
  backing=@(0,0,1,2,$white,$air,$air,1)
  red=@(1,0,0,2,$white,$red,$air,2)
  restored=@(1,0,0,2,$white,$air,$air,1)
  single=@(2,0,0,1,$white,$air,$single,2)
  blue=@(2,0,0,0,$white,$front,$adjacent,3)
 }
 $previous=-1
 foreach($name in $timeline.Keys){
  $at=$Checks.$name
  if($at.mode -cne 'survival' -or $at.tick -le $previous){throw "Game mode or order differs at $name."}
  $previous=$at.tick
  foreach($view in @($at,$at.client)){
   $actual=@($view.slot,$view.concrete,$view.glass,$view.panes,$view.backing,$view.front,$view.neighbor,$at.owned)
   if(($actual -join '|') -cne ($timeline[$name] -join '|')){throw "Inventory or block state differs at $name."}
  }
 }
 $pixels=@{backing='white_pixels';red='red_tint_pixels','red_alpha_pixels';restored='restored_pixels';blue='blue_alpha_pixels'}
 foreach($img in $Fixture.images){
  $stage=$img.stage
  if($img.metadata.rendered_world_blocks -ne $timeline[$stage][-1] -or $img.world_with_depth_pixels -lt 100 -or
     !$img.depth_finite_unit_range -or $img.roi_pixels -lt 100){throw "Block count or depth differs at $stage."}
  foreach($field in $pixels[$stage]){
   if(2*$img.$field -lt $img.roi_pixels){throw "Insufficient $field at $stage."}
  }
 }
}
