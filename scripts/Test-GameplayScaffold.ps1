# Real Survival ascent, horizontal extension, descent and a saved tower collapse.
[CmdletBinding()]
param([string]$JavaHome='C:/Program Files/Java/jdk-24',[string]$ReceiverPath)
. (Join-Path $PSScriptRoot 'powershell7.ps1')
if($PSVersionTable.PSVersion.Major -lt 7){
 $code=Invoke-MineComePowerShell7 -ScriptPath $PSCommandPath -BoundParameters $PSBoundParameters
 if($code -ne 0){throw "Scaffold check failed with exit code $code"}
 return
}
$ErrorActionPreference='Stop'
Set-StrictMode -Version Latest
. (Join-Path $PSScriptRoot 'GameplayScenario.ps1')

$setup=@('/gamemode survival','/item replace entity @s hotbar.0 with minecraft:scaffolding 4')
$edge='minecraft:scaffolding[bottom=true,distance=1,waterlogged=false]'
Invoke-MineComeGameplayScenario -Phase scaffold -JavaHome $JavaHome -ReceiverPath $ReceiverPath -Commands $setup `
 -Stages column,platform -ResumeStages @('restored') -Verify {
 param($s,$f,$checks,$b,$folder)
 if($b.places -ne 4 -or $b.ground_places -ne 1 -or $b.breaks -or $b.owned_count -ne 4 -or
    $checks.column.owned -ne 3 -or $checks.column.stock -ne 1 -or $checks.column.edge -cne 'minecraft:air' -or
    $checks.edge.owned -ne 4 -or $checks.edge.stock -or $checks.edge.edge -cne $edge -or
    $checks.platform.owned -ne 4 -or $checks.platform.edge -cne $edge -or
    $f.images[0].world_sha256 -ceq $f.images[1].world_sha256){throw 'Expected a three-high column and one east platform.'}
 $cells=@($b.blocks|ForEach-Object{"$($_.x),$($_.y),$($_.z)=$($_.state)"})
 foreach($y in 64,65,66){
  if($cells -cnotcontains "2,$y,0=minecraft:scaffolding[bottom=false,distance=0,waterlogged=false]"){
   throw "Unexpected scaffold support at height $y."
  }
 }
 if($cells -cnotcontains "3,66,0=$edge"){throw 'Incorrect unsupported edge.'}
 $last=0
 foreach($name in 'column','enter','climbed','top','edge','down','platform'){
  $point=$checks.$name
  if($point.tick -le $last){throw "Invalid scaffold timing at $name."}
  $last=$point.tick
 }
 if(!$checks.enter.climbing -or !$checks.climbed.climbing -or $checks.climbed.y -le 65.4 -or
    !$checks.top.ground -or [Math]::Abs($checks.top.y-67) -gt .01 -or
    !$checks.down.sneak -or !$checks.down.ground -or [Math]::Abs($checks.down.y-64) -gt .01 -or
    !$checks.platform.ground -or $checks.platform.sneak -or $checks.platform.x -gt .6 -or
    [Math]::Abs($checks.platform.y-64) -gt .01){throw 'Missing ascent, step onto the platform, descent or return.'}
} -Reopen {
 param($s,$f,$checks,$b,$folder,$first)
 $start=$checks.restored
 $end=$checks.collapsed
 if($start.owned -ne 4 -or $start.edge -cne $edge -or $start.stock -or $start.drops -or
    $start.mined -or $end.tick-$start.tick -lt 24 -or $end.mined -ne 1 -or $end.owned -or
    $end.drops+$end.picked -ne 4 -or $end.stock -ne $end.picked -or
    $b.places -or $b.breaks -ne 1 -or $b.survival_breaks -ne 1 -or $b.owned_count){
  throw 'Expected one base break to collapse the three supports and platform into four items.'
 }
}
