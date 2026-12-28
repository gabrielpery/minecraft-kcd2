[CmdletBinding()]
param([string]$JavaHome='C:/Program Files/Java/jdk-24',[string]$ReceiverPath)
. (Join-Path $PSScriptRoot 'powershell7.ps1')
if($PSVersionTable.PSVersion.Major -lt 7){
 $code=Invoke-MineComePowerShell7 -ScriptPath $PSCommandPath -BoundParameters $PSBoundParameters
 if($code -ne 0){throw "Cane check failed with exit code $code"}
 return
}
$ErrorActionPreference='Stop'
Set-StrictMode -Version Latest
. (Join-Path $PSScriptRoot 'GameplayScenario.ps1')

function Assert-CanePlot($Sample,[int]$Owned,[bool]$Wet,[int]$Calls,[int]$Mined){
 $bed=@('minecraft:dirt','minecraft:stone',"minecraft:stone_slab[type=bottom,waterlogged=$($Wet.ToString().ToLowerInvariant())]",
        'minecraft:stone','minecraft:stone','minecraft:sugar_cane[age=0]','minecraft:sugar_cane[age=0]','minecraft:sugar_cane[age=0]')
 if(!$Sample.survival -or $Sample.random_tick_speed -ne 0 -or $Sample.random_calls -ne $Calls -or
    $Sample.wet -ne $Wet -or $Sample.owned -ne $Owned -or $Sample.cells.Count -ne 8 -or
    $Sample.mined -ne $Mined -or $Sample.drops+$Sample.picked_up -ne $Mined){
  throw "Cane growth, water or loot differs at tick $($Sample.tick)."
 }
 for($i=0;$i -lt 8;$i++){
  $expected=if($i -lt $Owned){$bed[$i]}else{'minecraft:air'}
  if($Sample.cells[$i] -cne $expected){throw "Unexpected bed cell $i at tick $($Sample.tick)."}
 }
}

function Assert-CaneImages($Images,[int]$Change){
 if($Images.Count -ne 2 -or $Images[0].metadata.screen_kind -cne 'none' -or $Images[1].metadata.screen_kind -cne 'none' -or
    $Images[1].metadata.rendered_world_blocks-$Images[0].metadata.rendered_world_blocks -ne $Change -or
    $Images[1].world_sha256 -ceq $Images[0].world_sha256){throw 'Cane model count or visible frame did not change as expected.'}
}

$resumeCheck={
 param($Session,$Fixture,$Checks,$Blocks,$Folder,$First)
 if($Fixture.stage -cne 'harvested' -or $Blocks.places -ne 0 -or $Blocks.water_pours -ne 0 -or
    $Blocks.water_pickups -ne 0 -or $Blocks.breaks -ne 2 -or $Blocks.survival_breaks -ne 2 -or
    $Blocks.cane_grown -ne 0 -or $Blocks.cane_refusals -ne 0 -or $Blocks.owned_count -ne 6){
  throw 'Expected two Survival breaks and the original planted root after reload.'
 }
 $before=$First.fixture.checks.grown
 foreach($key in 'cells','stock'){
  if(($Checks.reloaded.$key -join '|') -cne ($before.$key -join '|')){throw "Cane checkpoint differs at $key."}
 }
 Assert-CanePlot $Checks.reloaded 8 $true 0 0
 Assert-CanePlot $Checks.rested 8 $true 0 0
 Assert-CanePlot $Checks.trimmed 7 $true 0 1
 Assert-CanePlot $Checks.harvested 6 $true 0 2
 if($Checks.rested.tick-$Checks.reloaded.tick -lt 25 -or $Checks.trimmed.tick-$Checks.rested.tick -lt 7 -or
    $Checks.harvested.tick-$Checks.trimmed.tick -lt 20 -or $Checks.trimmed.drops -lt 1){
  throw 'Missing stable reload, first drop or retained root.'
 }
 foreach($sample in $Checks.rested,$Checks.trimmed,$Checks.harvested){
  if(!$sample.empty_hand -or $sample.slot -ne 8 -or ($sample.stock -join ',') -cne "0,0,0,0,$($sample.picked_up),1"){
   throw 'The hand, drops or remaining bucket changed unexpectedly.'
  }
 }
 Assert-CaneImages $Fixture.images -2
}
$commands=@('/gamemode survival','/gamerule randomTickSpeed 0',
 '/item replace entity @s hotbar.0 with minecraft:dirt',
 '/item replace entity @s hotbar.1 with minecraft:stone 3',
 '/item replace entity @s hotbar.2 with minecraft:stone_slab',
 '/item replace entity @s hotbar.3 with minecraft:water_bucket',
 '/item replace entity @s hotbar.4 with minecraft:sugar_cane')
Invoke-MineComeGameplayScenario -Phase cane -JavaHome $JavaHome -ReceiverPath $ReceiverPath -Commands $commands `
 -Stages planted,grown -ResumeStages reloaded,harvested -Reopen $resumeCheck -Verify {
 param($Session,$Fixture,$Checks,$Blocks,$Folder)
 if($Fixture.stage -cne 'grown' -or $Blocks.places -ne 6 -or $Blocks.ground_places -ne 5 -or
    $Blocks.water_pours -ne 1 -or $Blocks.water_pickups -ne 0 -or $Blocks.breaks -ne 0 -or
    $Blocks.cane_grown -ne 2 -or $Blocks.cane_refusals -ne 0 -or $Blocks.owned_count -ne 8){
  throw 'Expected one waterlogged slab, one planted cane and two naturally produced segments.'
 }
 # Check inventory in dirt, stone, slab, water bucket, cane, empty bucket order.
 $timeline=@(
  @('supplied',0,$false,0,'1,3,1,1,1,0'),@('soil',1,$false,0,'0,3,1,1,1,0'),
  @('south',2,$false,0,'0,2,1,1,1,0'),@('slab',3,$false,0,'0,2,0,1,1,0'),
  @('north',4,$false,0,'0,1,0,1,1,0'),@('rim',5,$false,0,'0,0,0,1,1,0'),
  @('wet',5,$true,0,'0,0,0,0,1,1'),@('planted',6,$true,0,'0,0,0,0,0,1'),
  @('second',7,$true,16,'0,0,0,0,0,1'),@('grown',8,$true,32,'0,0,0,0,0,1')
 )
 $last=0
 foreach($row in $timeline){
  $name,$owned,$wet,$calls,$stock=$row
  $sample=$Checks.$name
  Assert-CanePlot $sample $owned $wet $calls 0
  if($sample.tick -le $last -or ($sample.stock -join ',') -cne $stock){throw "Cane timeline or materials differ at $name."}
  $last=$sample.tick
 }
 Assert-CaneImages $Fixture.images 2
}
