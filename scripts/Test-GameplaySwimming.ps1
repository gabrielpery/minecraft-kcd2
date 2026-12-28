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

$commands=@('/gamemode survival','/weather clear','/gamerule randomTickSpeed 0',
 '/item replace entity @s hotbar.0 with minecraft:stone 4',
 '/item replace entity @s hotbar.1 with minecraft:stone_slab 2',
 '/item replace entity @s hotbar.2 with minecraft:water_bucket',
 '/item replace entity @s hotbar.3 with minecraft:water_bucket')
Invoke-MineComeGameplayScenario -Phase swimming -JavaHome $JavaHome -ReceiverPath $ReceiverPath -Commands $commands `
 -Stages waterfall,submerged,recovered -Verify {
 param($Session,$Fixture,$Checks,$Blocks,$Folder)
 if($Session.movement.boundary_pauses -ne 0 -or $Session.movement.boundary_filtered -ne 0){throw 'Swimming controls were filtered at the capture edge.'}
 if($Blocks.places -ne 6 -or $Blocks.breaks -ne 0 -or $Blocks.water_pours -ne 2 -or $Blocks.water_flows -lt 4 -or
    !$Checks.client_swam -or !$Checks.server_swam -or !$Checks.swim.swimming -or !$Checks.swim.submerged -or
    [Math]::Abs($Checks.swim.eye-.4) -gt .001 -or $Checks.vertical_rise -lt .33 -or
    $Checks.minimum_air -lt 80 -or $Checks.minimum_air -gt 260){throw 'Waterfall construction, swimming pose or air loss differs.'}
 $images=$Fixture.images
 if($images[0].bubble_pixels -ne 0 -or $images[2].bubble_pixels -ne 0 -or
    $images[1].bubble_pixels -lt 80 -or !$images[1].metadata.submerged_client -or
    $images[1].metadata.air_client -ge 280 -or $images[2].metadata.air_client -ne 300){
  throw 'Survival HUD did not show temporary oxygen loss.'
 }
 $last=0
 foreach($name in 'before','entered','underwater','raised','descended','outside','recovered'){
  $p=$Checks.$name
  if($p.tick -le $last -or $p.falls -ne 2 -or $p.wet_slabs -ne 2 -or $p.owned -lt 10){throw "Water changed at $name."}
  $last=$p.tick
  foreach($v in $p,$p.client){
   if($v.health -ne 20 -or $v.max_air -ne 300 -or $v.empty_buckets -ne 2 -or $v.water_buckets -ne 0 -or
      $v.stones -ne 0 -or $v.slabs -ne 0 -or $v.submerged -ne ($name -in 'entered','underwater','descended') -or
      ($name -eq 'recovered' -and $v.air -ne 300) -or ($name -eq 'underwater' -and $v.air -gt 265)){
    throw "Inventory, health or air differs at $name."
   }
  }
 }
 if($Checks.entered.x -lt 1 -or $Checks.outside.x -gt .62 -or $Checks.raised.y-$Checks.descended.y -lt .25 -or
   $Fixture.images[1].metadata.screen_kind -cne 'none'){throw 'Travel or HUD check differs.'}
}
