# Early Survival materials, two wooden-pickaxe harvests and a direct obsidian pour.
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

$commands=@('/gamemode survival','/item replace entity @s hotbar.0 with minecraft:dirt 8',
 '/item replace entity @s hotbar.1 with minecraft:oak_stairs','/item replace entity @s hotbar.2 with minecraft:water_bucket',
 '/item replace entity @s hotbar.3 with minecraft:lava_bucket','/item replace entity @s hotbar.4 with minecraft:wooden_pickaxe')
Invoke-MineComeGameplayScenario -Phase generator -JavaHome $JavaHome -ReceiverPath $ReceiverPath -Commands $commands `
 -Stages generated,renewed,obsidian -Verify {
 param($Session,$Fixture,$Checks,$Blocks,$Folder)
 $names=@('start','rim','sealed','generated','renewed','drained','empty','obsidian')
 if(($Checks.PSObject.Properties.Name -join '|') -cne ($names -join '|') -or $Fixture.stage -cne 'obsidian' -or
    $Blocks.places -ne 9 -or $Blocks.ground_places -ne 9 -or $Blocks.survival_breaks -ne 2 -or $Blocks.breaks -ne 2 -or
    $Blocks.survival_preserved_ticks -lt 4 -or $Blocks.lava_flows -ne 2 -or $Blocks.water_pickups -ne 0 -or
    $Blocks.water_pours -ne 1 -or $Blocks.water_flows -ne 0 -or $Blocks.lava_pours -ne 2 -or $Blocks.lava_pickups -ne 1 -or
    $Blocks.fluid_solids -ne 3 -or $Blocks.owned_count -ne 10){throw 'Generator ownership or action counts differ.'}
 $prev=-1
 foreach($name in $names){
  $s=$Checks.$name
  $initial=$name -eq 'start'
  $hot=$name -in 'generated','renewed'
  $source=if($hot){'minecraft:lava[level=0]'}else{'minecraft:air'}
  $outlet=if($hot -or $name -eq 'drained'){'minecraft:cobblestone'}elseif($name -eq 'obsidian'){'minecraft:obsidian'}else{'minecraft:air'}
  $wet=if($name -eq 'rim'){'false'}else{'true'}
  $stair=if($initial){'minecraft:air'}else{"minecraft:oak_stairs[facing=north,half=bottom,shape=straight,waterlogged=$wet]"}
  $owned=if($initial){0}else{9+[int]$hot+[int]($outlet -ne 'minecraft:air')}
  $wear=if($name -in 'empty','obsidian'){2}elseif($name -in 'renewed','drained'){1}else{0}
  $lava=if($hot -or $name -eq 'obsidian'){0}else{1}
  $water=[int]($name -in 'start','rim')
  $loot=$s.cobblestone+$s.dropped_cobblestone
  if($s.tick -le $prev -or $s.health -ne 20 -or $s.source -cne $source -or $s.outlet -cne $outlet -or
     !$s.wooden_pickaxe -or $s.starter_slots -ne $initial -or $s.dirt -ne 8*[int]$initial -or
     $s.rim -ne 8-$s.dirt -or $s.oak_stairs -ne [int]$initial -or $s.stair -cne $stair -or
     $s.lava -ne $lava -or $s.water -ne $water -or $s.empty -ne 2-$water-$lava -or $s.tool_damage -ne $wear -or
     $s.mined -ne $wear -or $s.owned -ne $owned -or $loot -gt $wear -or ($name -eq 'empty' -and $loot -lt 1)){
   throw "Generator state differs at $name."
  }
  $prev=$s.tick
 }
 $expected=@('1,64,-1','1,64,0','1,64,1','2,64,-2','2,64,2','3,64,-1','3,64,0','3,64,1') |
   ForEach-Object {"$_=minecraft:dirt"}
 $expected+='2,64,1=minecraft:oak_stairs[facing=north,half=bottom,shape=straight,waterlogged=true]'
 $expected+='2,64,0=minecraft:obsidian'
 $actual=$Blocks.blocks|ForEach-Object {"$($_.x),$($_.y),$($_.z)=$($_.state)"}
 if((($expected|Sort-Object) -join '|') -cne (($actual|Sort-Object) -join '|')){
    throw 'Final dirt rim, waterlogged oak stair or obsidian outlet differs.'
 }
 Write-Output 'STARTER_GENERATOR_PASS dirt=8 oak_stairs=1 wooden_pickaxe_wear=2 regenerated=1 loot=true obsidian=1'
}
