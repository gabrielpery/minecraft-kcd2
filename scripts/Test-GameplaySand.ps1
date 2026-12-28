[CmdletBinding()]
param([string]$JavaHome='C:/Program Files/Java/jdk-24',[string]$ReceiverPath)
. (Join-Path $PSScriptRoot 'powershell7.ps1')
if($PSVersionTable.PSVersion.Major -lt 7){
 $code=Invoke-MineComePowerShell7 -ScriptPath $PSCommandPath -BoundParameters $PSBoundParameters
 if($code -ne 0){throw "Sand check failed with exit code $code"}
 return
}
$ErrorActionPreference='Stop'
Set-StrictMode -Version Latest
. (Join-Path $PSScriptRoot 'GameplayScenario.ps1')

# Centre, north, south, then the cells above the two supports.
function Assert-SandPlot($Sample,[string]$Layout,[int]$Falls){
 $names=@{A='air';R='red_sand';S='sand';D='dirt';G='gravel'}
 $cells=foreach($letter in $Layout.ToCharArray()){"minecraft:$($names[[string]$letter])"}
 if(!$Sample.survival -or $Sample.flying -ne 0 -or $Sample.granular_falls -ne $Falls -or
    $Sample.granular_landings -ne $Falls -or $Sample.granular_resumed_falls -ne 0 -or
    $Sample.owned -ne $Layout.Replace('A','').Length -or ($Sample.cells -join '|') -cne ($cells -join '|')){
  throw "Unexpected sand, gravel or support state at tick $($Sample.tick)."
 }
}

$resumeCheck={
 param($Session,$Fixture,$Checks,$Blocks,$Folder,$First)
 Assert-SandPlot $Checks.restored RSGAA 0
 Assert-SandPlot $Checks.reloaded RSGAA 0
 if($Fixture.stage -cne 'reloaded' -or $Checks.reloaded.tick-$Checks.restored.tick -lt 20 -or
    ($Checks.reloaded.cells -join '|') -cne ($First.fixture.checks.settled.cells -join '|') -or
    $Blocks.owned_count -ne 3 -or $Blocks.places -ne 0 -or $Blocks.breaks -ne 0 -or
    $Blocks.granular_falls -ne 0 -or $Blocks.granular_landings -ne 0 -or
    $Blocks.granular_resumed_falls -ne 0 -or $Blocks.granular_rendered_frames -ne 0 -or
    $Fixture.images[0].metadata.rendered_world_blocks -ne 3){
  throw 'Settled sand or gravel moved, disappeared or resumed falling after reload.'
 }
}
$commands=@('/gamemode survival',
 '/item replace entity @s hotbar.0 with minecraft:red_sand',
 '/item replace entity @s hotbar.1 with minecraft:dirt 2',
 '/item replace entity @s hotbar.2 with minecraft:sand',
 '/item replace entity @s hotbar.3 with minecraft:gravel')
Invoke-MineComeGameplayScenario -Phase sand -JavaHome $JavaHome -ReceiverPath $ReceiverPath -Commands $commands `
 -Stages supported,settled -ResumeStages reloaded -Reopen $resumeCheck -Verify {
 param($Session,$Fixture,$Checks,$Blocks,$Folder)
 if($Fixture.stage -cne 'settled' -or $Blocks.places -ne 5 -or $Blocks.ground_places -ne 3 -or
    $Blocks.breaks -ne 2 -or $Blocks.survival_breaks -ne 2 -or $Blocks.owned_count -ne 3 -or
    $Blocks.granular_falls -ne 2 -or $Blocks.granular_landings -ne 2 -or $Blocks.granular_resumed_falls -ne 0 -or
    $Checks.direct.granular_ground_checks -lt 1 -or $Blocks.granular_rendered_frames -lt 1){
  throw 'Expected one stable ground placement and two rendered falls onto captured terrain.'
 }
 $last=0
 foreach($row in @(
   @('supplied','AAAAA','1,2,1,1'),@('direct','RAAAA','0,2,1,1'),
   @('north','RDAAA','0,1,1,1'),@('south','RDDAA','0,0,1,1'),
   @('sand','RDDSA','0,0,0,1'),@('supported','RDDSG','0,0,0,0')
  )){
  $name,$layout,$stock=$row
  $sample=$Checks.$name
  Assert-SandPlot $sample $layout 0
  if($sample.tick -le $last -or $sample.mined_dirt -ne 0 -or ($sample.stock -join ',') -cne $stock){
   throw "Unexpected materials or placement order in $name."
  }
  $last=$sample.tick
 }
 Assert-SandPlot $Checks.first RSDAG 1
 Assert-SandPlot $Checks.settled RSGAA 2
 if($Checks.first.tick -le $last -or $Checks.settled.tick-$Checks.first.tick -lt 20 -or
    !$Checks.first.empty_hand -or $Checks.first.slot -ne 8 -or $Checks.first.mined_dirt -ne 1 -or
    $Checks.settled.mined_dirt -ne 2 -or $Fixture.images[0].metadata.rendered_world_blocks -ne 5 -or
    $Fixture.images[1].metadata.rendered_world_blocks -ne 3 -or
    $Fixture.images[0].world_sha256 -ceq $Fixture.images[1].world_sha256){
  throw 'Expected a distinct landing after each dirt support was mined.'
 }
}
