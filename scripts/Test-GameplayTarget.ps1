# Two vanilla snowball hits. Only the second is connected to live TNT.
[CmdletBinding()]
param([string]$JavaHome='C:/Program Files/Java/jdk-24',[string]$ReceiverPath)
. (Join-Path $PSScriptRoot 'powershell7.ps1')
if($PSVersionTable.PSVersion.Major -lt 7){
 $code=Invoke-MineComePowerShell7 -ScriptPath $PSCommandPath -BoundParameters $PSBoundParameters
 if($code -ne 0){throw "Target check failed with exit code $code"}
 return
}
$ErrorActionPreference='Stop'
Set-StrictMode -Version Latest
. (Join-Path $PSScriptRoot 'GameplayScenario.ps1')

$commands=@('/item replace entity @s hotbar.0 with minecraft:target',
 '/item replace entity @s hotbar.1 with minecraft:redstone_lamp',
 '/item replace entity @s hotbar.2 with minecraft:snowball 2',
 '/item replace entity @s hotbar.3 with minecraft:tnt 2',
 '/attribute @s minecraft:generic.explosion_knockback_resistance base set 1',
 '/attribute @s minecraft:generic.explosion_knockback_resistance base set 0')
Invoke-MineComeGameplayScenario -Phase target -JavaHome $JavaHome -ReceiverPath $ReceiverPath -Commands $commands `
 -Stages ready,reset,armed,primed -Verify {
 param($s,$f,$checks,$b,$folder)
 $p=$s.combat.projectiles
 if(!$s.combat_enabled -or !$p.enabled -or !$p.cleanup_complete -or $p.pending -or $p.rejected -or
    $p.invalid_launches -or $p.snowballs -ne 2 -or $p.traces -lt 2 -or $p.clear_segments -ne $p.traces -or
    $p.impacts -or $p.native_damage -or $p.actor_hits -or $p.removed_on_stop -or
    $b.places -ne 4 -or $b.ground_places -ne 3 -or $b.breaks -or $b.throw_uses -ne 2 -or $b.throw_refusals){
  throw 'Expected four player placements and two Minecraft snowballs with clear host traces.'
 }
 $previous=0
 foreach($name in 'ready','pulse','reset','armed','primed','blast','finish'){
  $a=$checks.$name
  $hits=switch($name){ready{0} pulse{1} reset{1} armed{1} default{2}}
  $mask=switch($name){armed{15} blast{$a.mask -band 3} finish{$a.mask -band 3} default{3}}
  if($a.tick -le $previous -or $a.mask -ne $mask -or $a.used -ne $hits -or $a.hits -ne $hits -or
     $a.resistance -ne [int]($name -ne 'finish') -or $a.fuses -ne (2*[int]($name -eq 'primed')) -or
     $a.lit -ne ($name -eq 'pulse') -or $a.power -lt 0 -or $a.power -gt 15 -or ($a.power -gt 0) -ne $a.lit){
   throw "Expected the target and lamp to pulse, settle and then ignite both charges. Mismatch at $name."
  }
  $previous=$a.tick
 }
 $primed=$f.images[3].metadata
 $t=$b.tnt
 if($checks.reset.tick-$checks.pulse.tick -lt 14 -or $checks.finish.tick-$checks.blast.tick -lt 26 -or
    $checks.blast.tick-$checks.armed.tick -lt 75 -or $primed.tnt_render_count -ne 2 -or
    $primed.tnt[0].id -ceq $primed.tnt[1].id -or $primed.tnt[0].fuse -le 0 -or $primed.tnt[1].fuse -le 0 -or
    $b.tnt_ignitions -or $b.powered_tnt_placements -or $t.primed -ne 2 -or $t.powered_primed -ne 2 -or
    $t.chain_primed -or $t.explosions -ne 2 -or $t.active -or $t.paused_fuses -or $t.frozen_on_stop -or $t.failure -or
    @($b.blocks|Where-Object {$_.state -clike 'minecraft:tnt*'}).Count){
  throw 'Expected two distinct powered fuses to render, explode and remain absent after cleanup.'
 }
 Write-Output "TARGET_HITS hits=$($checks.finish.hits) power=$($checks.pulse.power) explosions=$($t.explosions)"
}
