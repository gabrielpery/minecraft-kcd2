# A fresh Survival world. Lava flows to the player through a channel over the captured floor.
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

function Assert-MineComeHeatSession($Fixture,$Checks,$Blocks){
 $names=@('dry','flow','contact','protected')
 if($Fixture.stage -cne 'protected' -or ($Checks.PSObject.Properties.Name -join '|') -cne ($names -join '|') -or
    $Blocks.places -ne 11 -or $Blocks.ground_places -ne 11 -or $Blocks.breaks -ne 0 -or
    $Blocks.lava_pours -ne 1 -or $Blocks.lava_flows -ne 4 -or $Blocks.lava_pickups -ne 0 -or
    $Blocks.fluid_solids -ne 0 -or $Blocks.water_flows -ne 0 -or $Blocks.owned_count -ne 16){
  throw 'Unexpected heat sequence, bucket uses or flow counts.'
 }
 # The four scheduled flows must remain at the level of the virtual floor.
 $walls='3,64,0','2,64,1','2,64,-1','1,64,1','1,64,-1','0,64,1','-1,64,1','-2,64,0','-2,64,-1','-1,64,-2','0,64,-2'
 $expected=@($walls|ForEach-Object{"$_=minecraft:stone"})
 $expected+=@('2,64,0=minecraft:lava[level=0]','1,64,0=minecraft:lava[level=2]','0,64,0=minecraft:lava[level=4]',
              '-1,64,0=minecraft:lava[level=6]','0,64,-1=minecraft:lava[level=6]')
 $actual=@($Blocks.blocks|ForEach-Object{"$($_.x),$($_.y),$($_.z)=$($_.state)"})
 if(($actual|Sort-Object) -join '|' -cne (($expected|Sort-Object) -join '|')){throw 'Lava levels, channel or floor differ.'}

 $previous=-1
 for($i=0;$i -lt $names.Count;$i++){
  $name=$names[$i];$s=$Checks.$name
  $poured=[int]($i -gt 0);$hit=$i -ge 2;$protected=$i -eq 3
  $mask=@(0,3,7,31)[$i]
  if($s.tick -le $previous -or $s.pours -ne $poured -or $s.damage -ne (20-$s.health)*10 -or
     $s.lava_mask -ne $mask -or $s.owned -ne @(11,13,14,16)[$i] -or
     ($hit -and ($s.damage -le 0 -or !$s.burning -or !$s.in_lava)) -or (!$hit -and $s.damage -ne 0)){
   throw "Server damage or channel mismatch at $name."
  }
  $previous=$s.tick
  foreach($scene in $s,$s.client){
   if($scene.walls -ne 11 -or $scene.stone -ne 0 -or $scene.slot -ne $poured -or
      $scene.full -ne 1-$poured -or $scene.empty -ne $poured -or [Math]::Abs($scene.feet_y-64) -gt .02 -or
      $scene.resistant -ne $protected -or $scene.health -le 0 -or $scene.health -gt 20){
    throw "Unexpected bucket, health, position or resistance at $name."
   }
   # The hit packet can be in flight when the server first reports damage.
   if(!$hit -and ($scene.in_lava -or $scene.burning -or $scene.health -ne 20 -or $scene.offset -gt .02)){
    throw "Heat reached the stationary player early at $name."
   }
   if($name -ne 'contact' -and $scene.lava_mask -ne $mask){throw "Missing scheduled flow at $name."}
  }
 }
 $first=$Checks.contact;$last=$Checks.protected
 if(!$first.lava_damage -or $first.health -gt 16 -or !$last.client_burn_seen -or !$last.client.in_lava -or
    $last.health -gt $first.health -or $last.health -ne $last.client.health -or
    $last.protected_ticks -lt 65 -or $last.tick-$first.tick -lt $last.protected_ticks){
  throw 'Expected real lava damage and matching health through another two protected flow intervals.'
 }
 foreach($image in $Fixture.images){
  $s=$Checks.($image.stage)
  if($image.metadata.screen_kind -cne 'none' -or $image.metadata.selected_slot -ne $s.slot -or
     !$image.depth_finite_unit_range -or $image.world_with_depth_pixels -lt 100){
   throw "Expected a rendered channel with world depth at $($image.stage)."
  }
 }
}

$commands=@('/gamemode survival','/weather clear','/gamerule naturalRegeneration false',
            '/item replace entity @s hotbar.0 with minecraft:stone 11','/item replace entity @s hotbar.1 with minecraft:lava_bucket',
            '/effect give @s minecraft:fire_resistance 60')
Invoke-MineComeGameplayScenario -Phase heat -JavaHome $JavaHome -ReceiverPath $ReceiverPath -Commands $commands `
 -Stages dry,protected -Verify {
 param($Session,$Fixture,$Checks,$Blocks,$Folder)
 Assert-MineComeHeatSession $Fixture $Checks $Blocks
}
