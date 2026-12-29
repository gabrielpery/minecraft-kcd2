# Dry fall, neighbour hydration, a dry control, direct and falling placement in water.
[CmdletBinding()]
param([string]$JavaHome='C:/Program Files/Java/jdk-24',[string]$ReceiverPath)
. (Join-Path $PSScriptRoot 'powershell7.ps1')
if($PSVersionTable.PSVersion.Major -lt 7){
 $code=Invoke-MineComePowerShell7 -ScriptPath $PSCommandPath -BoundParameters $PSBoundParameters
 if($code -ne 0){throw "Powder check failed with exit code $code"}
 return
}
$ErrorActionPreference='Stop'
Set-StrictMode -Version Latest
. (Join-Path $PSScriptRoot 'GameplayScenario.ps1')

$setup=@('/gamemode survival',
 '/item replace entity @s hotbar.0 with minecraft:stone 3',
 '/item replace entity @s hotbar.1 with minecraft:dirt',
 '/item replace entity @s hotbar.2 with minecraft:cyan_concrete_powder',
 '/item replace entity @s hotbar.3 with minecraft:red_concrete_powder',
 '/item replace entity @s hotbar.4 with minecraft:water_bucket',
 '/item replace entity @s hotbar.5 with minecraft:magenta_concrete_powder')
$refill=@('/item replace entity @s hotbar.4 with minecraft:water_bucket',
 '/item replace entity @s hotbar.6 with minecraft:iron_pickaxe',
 '/item replace entity @s hotbar.7 with minecraft:stone',
 '/item replace entity @s hotbar.8 with minecraft:lime_concrete_powder')
function Assert-PowderPool($B,$Point,[bool]$Water){
 $center=if($Water){'minecraft:water[level=0]'}else{'minecraft:lime_concrete'}
 $count=if($Water){6}else{7}
 if($B.owned_count -ne $count -or $B.blocks.Count -ne $count -or $Point.owned -ne $count -or $Point.falling -or
    $Point.cells.'2, 64, 0' -cne $center -or $Point.cells.'2, 64, 1' -cne 'minecraft:cyan_concrete' -or
    $Point.cells.'2, 65, -1' -cne 'minecraft:red_concrete_powder' -or $Point.source -ne $Water -or
    $Point.bucket -ne 1 -or $Point.magenta -ne [int]$Water -or $B.water_pickups -or $B.granular_resumed_falls){
  throw 'Unexpected colour, water, powder, inventory or falling entity.'
 }
 foreach($cell in $B.blocks){
  $key="$($cell.x), $($cell.y), $($cell.z)"
  if($Point.cells.$key -cne $cell.state){throw "Powder ledger differs at $key."}
 }
}
Invoke-MineComeGameplayScenario -Phase powder -JavaHome $JavaHome -ReceiverPath $ReceiverPath -Commands $setup `
 -Stages raised,landed,wet -ResumeStages reloaded,filled,refilled,plunged -ResumeCommands $refill -Verify {
 param($s,$f,$checks,$b,$folder)
 $a=$checks.raised
 $z=$checks.landed
 Assert-PowderPool $b $checks.wet $true
 if($b.places -ne 6 -or $b.powder_hardened -ne 1 -or $b.ground_places -ne 4 -or $b.water_pours -ne 1 -or
    $b.breaks -ne 1 -or $b.survival_breaks -ne 1 -or $b.granular_falls -ne 1 -or $b.granular_landings -ne 1 -or
    $a.owned -ne 3 -or $a.mined -or $a.cells.'2, 64, 1' -cne 'minecraft:dirt' -or
    $a.cells.'2, 65, 1' -cne 'minecraft:cyan_concrete_powder' -or $a.source -or $a.falling -or
    $z.owned -ne 2 -or $z.mined -ne 1 -or $z.cells.'2, 64, 1' -cne 'minecraft:cyan_concrete_powder' -or
    $z.source -or $z.falling -or $z.tick -le $a.tick -or $checks.wet.tick-$z.tick -lt 20 -or
    $f.images[0].world_sha256 -ceq $f.images[1].world_sha256){
  throw 'Expected a dry cyan landing before the enclosed bucket pour.'
 }
} -Reopen {
 param($s,$f,$checks,$b,$folder,$first)
 Assert-PowderPool $first.blocks $checks.reloaded $true
 Assert-PowderPool $b $checks.plunged $false
 if($b.places -ne 3 -or $b.powder_hardened -ne 2 -or $b.ground_places -or $b.water_pours -ne 1 -or
    $b.breaks -ne 1 -or $b.survival_breaks -ne 1 -or $b.granular_falls -ne 1 -or $b.granular_landings -ne 1 -or
    $checks.filled.tick-$checks.reloaded.tick -lt 20 -or $checks.filled.cells.'2, 64, 0' -cne 'minecraft:magenta_concrete' -or
    $checks.filled.source -or $checks.filled.magenta -or $checks.filled.owned -ne 6 -or
    $checks.refilled.cells.'2, 64, 0' -cne 'minecraft:water[level=0]' -or !$checks.refilled.source -or
    $checks.refilled.lime -ne 1 -or $checks.plunged.lime -or $checks.plunged.tick-$checks.refilled.tick -lt 20 -or
    $f.images[0].world_sha256 -ceq $f.images[1].world_sha256 -or $f.images[2].world_sha256 -ceq $f.images[3].world_sha256){
  throw 'Expected magenta hardening in saved water, mining, and one lime landing in a refilled pool.'
 }
}
