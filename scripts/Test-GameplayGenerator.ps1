# A waterlogged stair, an actual renewable generator and a direct obsidian pour.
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

$commands=@('/gamemode survival','/item replace entity @s hotbar.0 with minecraft:stone 8',
 '/item replace entity @s hotbar.1 with minecraft:stone_stairs','/item replace entity @s hotbar.2 with minecraft:water_bucket',
 '/item replace entity @s hotbar.3 with minecraft:lava_bucket','/item replace entity @s hotbar.4 with minecraft:iron_pickaxe')
Invoke-MineComeGameplayScenario -Phase generator -JavaHome $JavaHome -ReceiverPath $ReceiverPath -Commands $commands `
 -Stages generated,renewed,obsidian -Verify {
 param($Session,$Fixture,$Checks,$Blocks,$Folder)
 $names=@('rim','sealed','generated','renewed','drained','empty','obsidian')
 if(($Checks.PSObject.Properties.Name -join '|') -cne ($names -join '|') -or $Fixture.stage -cne 'obsidian' -or
    $Blocks.places -ne 9 -or $Blocks.survival_breaks -ne 2 -or $Blocks.breaks -ne 2 -or $Blocks.lava_flows -ne 2 -or
    $Blocks.water_pours -ne 1 -or $Blocks.water_flows -ne 0 -or $Blocks.lava_pours -ne 2 -or $Blocks.lava_pickups -ne 1 -or
    $Blocks.fluid_solids -ne 3 -or $Blocks.owned_count -ne 10){throw 'Generator ownership or action counts differ.'}
 $prev=-1
 foreach($name in $names){
  $s=$Checks.$name
  $hot=$name -in 'generated','renewed'
  $source=if($hot){'minecraft:lava[level=0]'}else{'minecraft:air'}
  $outlet=if($hot -or $name -eq 'drained'){'minecraft:cobblestone'}elseif($name -eq 'obsidian'){'minecraft:obsidian'}else{'minecraft:air'}
  $wet=if($name -eq 'rim'){'false'}else{'true'}
  $wear=if($name -in 'empty','obsidian'){2}elseif($name -in 'renewed','drained'){1}else{0}
  $lava=if($hot -or $name -eq 'obsidian'){0}else{1}
  $water=[int]($name -eq 'rim')
  if($s.tick -le $prev -or $s.health -ne 20 -or $s.rim -ne 8 -or $s.source -cne $source -or $s.outlet -cne $outlet -or
     $s.stair -cne "minecraft:stone_stairs[facing=north,half=bottom,shape=straight,waterlogged=$wet]" -or
     $s.lava -ne $lava -or $s.water -ne $water -or $s.empty -ne 2-$water-$lava -or $s.tool_damage -ne $wear -or
     $s.mined -ne $wear -or $s.owned -ne (9+[int]$hot+[int]($outlet -ne 'minecraft:air'))){
   throw "Generator state differs at $name."
  }
  $prev=$s.tick
 }
 $out=@($Blocks.blocks | Where-Object {$_.x -eq 2 -and $_.y -eq 64 -and $_.z -eq 0})
 if($out.Count -ne 1 -or $out[0].state -cne 'minecraft:obsidian'){throw 'Final obsidian did not persist at the outlet.'}
}
