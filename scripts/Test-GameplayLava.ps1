# Verify the normal Survival bucket interaction, save/reload and depth-backed lava surface.
[CmdletBinding()]
param([string]$JavaHome='C:/Program Files/Java/jdk-24',[string]$ReceiverPath)
. (Join-Path $PSScriptRoot 'powershell7.ps1')
if($PSVersionTable.PSVersion.Major -lt 7){
 $code=Invoke-MineComePowerShell7 -ScriptPath $PSCommandPath -BoundParameters $PSBoundParameters
 if($code -ne 0){throw "Lava check failed with exit code $code"}
 return
}
$ErrorActionPreference='Stop';Set-StrictMode -Version Latest
. (Join-Path $PSScriptRoot 'GameplayScenario.ps1')

function Assert-MineComeLavaSession($Fixture,$Checks,$Blocks,[switch]$Reopened){
 $names=if($Reopened){'reloaded','collected'}else{'supplied','far','south','north','dry','filled'}
 $initial=[int](!$Reopened)
 if($Fixture.stage -cne $names[-1] -or ($Checks.PSObject.Properties.Name -join '|') -cne ($names -join '|') -or
    $Blocks.places -ne 4*$initial -or $Blocks.ground_places -ne 4*$initial -or $Blocks.breaks -ne 0 -or
    $Blocks.water_pours -ne 0 -or $Blocks.water_pickups -ne 0 -or
    $Blocks.lava_pours -ne $initial -or $Blocks.lava_pickups -ne 1-$initial){
  throw 'Unexpected lava basin sequence or action counts.'
 }
 $layout=@($Blocks.blocks|ForEach-Object{"$($_.x),$($_.y),$($_.z)=$($_.state)"})
 $expected=@('3,64,0=minecraft:stone','2,64,1=minecraft:stone','2,64,-1=minecraft:stone','1,64,0=minecraft:stone')
 $source='minecraft:lava[level=0]'
 if(!$Reopened){$expected+="2,64,0=$source"}
 if($Blocks.owned_count -ne $expected.Count -or
    (($layout|Sort-Object) -join '|') -cne (($expected|Sort-Object) -join '|')){
  throw 'Saved lava basin coordinates or states differ.'
 }
 $previous=-1
 for($i=0;$i -lt $names.Count;$i++){
  $name=$names[$i];$s=$Checks.$name
  $built=if($Reopened){4}else{[Math]::Min($i,4)}
  $filled=$name -in 'filled','reloaded'
  $bucketUsed=$filled -or $name -eq 'collected'
  $center=if($filled){$source}else{'minecraft:air'}
  if($s.tick -le $previous -or $s.mode -cne 'survival' -or $s.damage_taken -ne 0 -or
     $s.owned -ne $built+[int]$filled -or $s.vanilla_pours -ne [int]$bucketUsed -or
     $s.vanilla_pickups -ne [int]($name -eq 'collected') -or ($bucketUsed -and $s.stable_ticks -lt 35)){
   throw "Unexpected server state at $name."
  }
  $previous=$s.tick
  foreach($scene in $s,$s.client){
   if($scene.center -cne $center -or $scene.still -ne $filled -or $scene.health -ne 20 -or $scene.burning -or
      $scene.walls.Count -ne 4 -or !$scene.items_in_slots -or $scene.slot -ne [int]$bucketUsed -or
      $scene.stones -ne 4-$built -or $scene.lava_buckets -ne [int](!$filled) -or $scene.empty_buckets -ne [int]$filled){
    throw "Fluid, bucket, health or hotbar differs at $name."
   }
   for($w=0;$w -lt 4;$w++){
    $wall=if($w -lt $built){'minecraft:stone'}else{'minecraft:air'}
    if($scene.walls[$w] -cne $wall){throw "Basin wall $w differs at $name."}
   }
  }
 }
 $orange=@{}
 foreach($image in $Fixture.images){
  $name=$image.stage;$meta=$image.metadata
  if($meta.screen_kind -cne 'none' -or $meta.screen -ne 0 -or $meta.selected_slot -ne $Checks.$name.slot -or
     $meta.rendered_world_blocks -ne $Checks.$name.owned -or !$image.depth_finite_unit_range -or
     $image.world_with_depth_pixels -lt 100 -or $image.world_with_depth_pixels -gt $image.world_pixels -or
     $image.basin_orange_pixels -lt 0 -or $image.basin_orange_pixels -gt $image.world_with_depth_pixels){
   throw "Unexpected lava image metadata or surface depth at $name."
  }
  $orange[$name]=$image.basin_orange_pixels
 }
 $difference=if($Reopened){$orange.reloaded-$orange.collected}else{$orange.filled-$orange.dry}
 if($difference -lt 64){throw 'No distinct lava surface appeared or disappeared in the basin.'}
}

$reopen={
 param($Session,$Fixture,$Checks,$Blocks,$Folder,$First)
 Assert-MineComeLavaSession $Fixture $Checks $Blocks -Reopened
 if($Blocks.revision -le $First.blocks.revision){throw 'Scoop did not update the saved build.'}
}
$commands=@('/gamemode survival','/item replace entity @s hotbar.0 with minecraft:stone 4',
            '/item replace entity @s hotbar.1 with minecraft:lava_bucket')
Invoke-MineComeGameplayScenario -Phase lava -JavaHome $JavaHome -ReceiverPath $ReceiverPath -Commands $commands `
 -Stages dry,filled -ResumeStages reloaded,collected -Reopen $reopen -Verify {
 param($Session,$Fixture,$Checks,$Blocks,$Folder)
 Assert-MineComeLavaSession $Fixture $Checks $Blocks
}
