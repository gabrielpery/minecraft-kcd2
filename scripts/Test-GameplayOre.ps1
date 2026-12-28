# Actual Survival ore lighting, interrupted mining, survey messages and dust.
[CmdletBinding()]
param([string]$JavaHome='C:/Program Files/Java/jdk-24',[string]$ReceiverPath)
. (Join-Path $PSScriptRoot 'powershell7.ps1')
if($PSVersionTable.PSVersion.Major -lt 7){
 $code=Invoke-MineComePowerShell7 -ScriptPath $PSCommandPath -BoundParameters $PSBoundParameters
 if($code -ne 0){throw "Redstone ore check failed with exit code $code"}
 return
}
$ErrorActionPreference='Stop';Set-StrictMode -Version Latest
. (Join-Path $PSScriptRoot 'GameplayScenario.ps1')

$commands=@('/gamemode survival','/gamerule randomTickSpeed 0',
 '/item replace entity @s hotbar.0 with minecraft:redstone_ore 2',
 '/item replace entity @s hotbar.1 with minecraft:deepslate_redstone_ore 2',
 '/item replace entity @s hotbar.2 with minecraft:iron_pickaxe',
 '/minecome survey redstone','/minecome survey redstone')
Invoke-MineComeGameplayScenario -Phase ore -JavaHome $JavaHome -ReceiverPath $ReceiverPath -Commands $commands `
 -Stages unlit,deep_lit,lit,pair,harvested -Verify {
 param($session,$fixture,$checks,$blocks,$folder)
 $names=@('start','unlit','deep_lit','regular_unlit','lit','pair','regular','harvested')
 if(($checks.PSObject.Properties.Name -join '|') -cne ($names -join '|') -or $fixture.stage -cne 'harvested' -or
    $blocks.places -ne 4 -or $blocks.ground_places -ne 4 -or $blocks.breaks -ne 2 -or
    $blocks.survival_breaks -ne 2 -or $blocks.survival_preserved_ticks -lt 4 -or
    $blocks.partial_releases -ne 2 -or $blocks.final_strikes -ne 2 -or $blocks.cancellations -ne 2 -or
    $blocks.rejections -ne 2 -or $blocks.owned_count -ne 2){
  throw 'Expected exactly two interrupted and two completed Survival attacks.'
 }
 $air='minecraft:air';$off='minecraft:redstone_ore[lit=false]';$on='minecraft:redstone_ore[lit=true]'
 $deepOff='minecraft:deepslate_redstone_ore[lit=false]';$deepOn='minecraft:deepslate_redstone_ore[lit=true]'
 $prev=-1
 for($i=0;$i -lt $names.Count;$i++){
  $name=$names[$i];$s=$checks.$name
  $deep=if($i -eq 0){$air}elseif($i -eq 1){$deepOff}else{$deepOn}
  $ore=if($i -lt 3){$air}elseif($i -eq 3){$off}else{$on}
  $south=if($i -eq 5){$off}else{$air}
  $dark=if($i -in 5,6){$deepOff}else{$air}
  $regularLeft=if($i -lt 3){2}elseif($i -lt 5){1}else{0}
  $deepLeft=if($i -eq 0){2}elseif($i -lt 5){1}else{0}
  $wear=[int]($i -ge 6)+[int]($i -eq 7)
  if(!$s.survival -or $s.tick -le $prev -or $s.random_ticks -or
     $s.deep -cne $deep -or $s.ore -cne $ore -or $s.south -cne $south -or $s.dark -cne $dark -or
     $s.regular_left -ne $regularLeft -or $s.deep_left -ne $deepLeft -or
     $s.owned -ne 4-$regularLeft-$deepLeft-$wear -or $s.damage -ne $wear -or
     $s.mined -ne [int]($i -ge 6) -or $s.deep_mined -ne [int]($i -eq 7) -or
     $s.dust -ne $s.drops+$s.inventory -or $s.picked_up -ne $s.inventory -or
     $s.dust -lt 4*$wear -or $s.dust -gt 5*$wear){
   throw "Ore state, inventory, mining stats or dust differs at $name."
  }
  if($name -in 'deep_lit','lit' -and ($s.slot -ne 3 -or $s.result -cne 'cancelled_partial_break')){
   throw "The empty-hand strike did not stop after lighting the ore at $name."
  }
  $prev=$s.tick
 }
 if(($checks.harvested.dust-$checks.regular.dust) -notin 4,5){
  throw 'Deepslate ore did not yield its own redstone dust.'
 }
 $layout=$blocks.blocks|ForEach-Object {"$($_.x),$($_.y),$($_.z)=$($_.state)"}
 if((($layout|Sort-Object) -join '|') -cne "1,64,-1=$on|1,64,0=$deepOn"){
  throw 'The saved build lost a lit ore or retained a mined block.'
 }
 # The first survey has only deepslate to find. The second is a tie,
 # resolved by the ledger in X, Y, Z order so regular ore comes first.
 $messages=@(Get-Content -LiteralPath (Join-Path $folder 'client.log') |
  Where-Object {$_ -cmatch '\[CHAT\] (?:No redstone ore|Redstone ore [0-9])'} |
  ForEach-Object {($_ -split '\[CHAT\] ')[-1]})
 if($messages.Count -ne 2 -or
    $messages[0] -cne 'Redstone ore 1.7 m east at 1 64 0. Use an iron pickaxe or better.' -or
    $messages[1] -cne 'Redstone ore 1.7 m east at 1 64 -1. Use an iron pickaxe or better.'){
  throw "Redstone survey feedback differs: $messages"
 }
 foreach($image in $fixture.images){
  if($image.world_with_depth_pixels -lt 100 -or $image.world_with_depth_pixels -gt $image.world_pixels){
   throw "Ore pixels or depth differ at $($image.stage)."
  }
 }
 Write-Output "ORE_SURVIVAL_PASS interrupted=2 lit=2 surveyed=2 mined=2 dust=$($checks.harvested.dust)"
}
