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

$commands=@('/gamemode survival','/item replace entity @s hotbar.0 with minecraft:stone 7',
  '/item replace entity @s hotbar.1 with minecraft:lava_bucket','/item replace entity @s hotbar.2 with minecraft:lava_bucket',
  '/item replace entity @s hotbar.3 with minecraft:water_bucket','/item replace entity @s hotbar.4 with minecraft:stone_stairs',
  '/item replace entity @s hotbar.5 with minecraft:diamond_pickaxe')
Invoke-MineComeGameplayScenario -Phase cooling -JavaHome $JavaHome -ReceiverPath $ReceiverPath -Commands $commands `
 -Stages hardened,recovered -Verify {
 param($Session,$Fixture,$Checks,$Blocks,$Folder)
 $names='built','lava','hardened','drained','mining','water','suspended','stone','recovered'
 if($Fixture.stage -cne 'recovered' -or ($Checks.PSObject.Properties.Name -join '|') -cne ($names -join '|') -or
    $Blocks.places -ne 8 -or $Blocks.water_pours -ne 2 -or $Blocks.lava_pours -ne 2 -or $Blocks.lava_pickups -ne 1 -or
    $Blocks.water_pickups -ne 1 -or $Blocks.fluid_solids -ne 2 -or $Blocks.breaks -ne 1 -or $Blocks.survival_breaks -ne 1 -or
    $Blocks.lava_flows -ne 0 -or $Blocks.water_flows -ne 0 -or $Blocks.owned_count -ne 9){throw 'Fluid reaction accounting differs.'}
 $air='minecraft:air';$obsidian='minecraft:obsidian';$stone='minecraft:stone'
 $hot='minecraft:lava[level=0]';$cold='minecraft:water[level=0]'
 $pool=$air,$hot,$obsidian,$obsidian,$air,$cold,$cold,$stone,$stone
 $last=-1
 for($i=0;$i -lt $names.Count;$i++){
  $name=$names[$i];$s=$Checks.$name
  $wet=if($i -eq 2){'true'}else{'false'}
  $above=if($i -in 6,7){$hot}else{$air}
  $lava=@(2,1,1,1,1,1,0,0,1)[$i];$water=@(1,1,0,1,1,0,0,0,0)[$i]
  if($last -ge $s.tick -or $s.health -ne 20 -or $s.pool -cne $pool[$i] -or $s.upper -cne $above -or
     $s.side -cne "minecraft:stone_stairs[facing=north,half=bottom,shape=straight,waterlogged=$wet]" -or
     $s.owned -ne 8+[int]($pool[$i] -ne $air)+[int]($above -eq $hot) -or
     $s.mined -ne [int]($i -ge 4) -or $s.wear -ne $s.mined -or
     $s.lava -ne $lava -or $s.water -ne $water -or $s.empty -ne 3-$lava-$water){throw "Unexpected cooling state at $name."}
  $last=$s.tick
 }
}
