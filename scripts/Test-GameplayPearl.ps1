# Isolated Survival pearl flight, a refused boundary and command-free reload.
[CmdletBinding()]
param([string]$JavaHome='C:/Program Files/Java/jdk-24',[string]$ReceiverPath)
. (Join-Path $PSScriptRoot 'powershell7.ps1')
if($PSVersionTable.PSVersion.Major -lt 7){
 $code=Invoke-MineComePowerShell7 -ScriptPath $PSCommandPath -BoundParameters $PSBoundParameters
 if($code -ne 0){throw "Ender pearl check failed with exit code $code"}
 return
}
$ErrorActionPreference='Stop';Set-StrictMode -Version Latest
. (Join-Path $PSScriptRoot 'GameplayScenario.ps1')

$commands=@('/gamemode survival','/gamerule naturalRegeneration false','/gamerule doMobSpawning false','/item replace entity @s hotbar.0 with minecraft:stone',
 '/item replace entity @s hotbar.1 with minecraft:ender_pearl 5','/minecome back')
Invoke-MineComeGameplayScenario -Phase pearl -JavaHome $JavaHome -ReceiverPath $ReceiverPath -Commands $commands `
 -Stages @('placed','landed','flight','top') -ResumeStages @('saved','near','respawned') -Verify {
 param($s,$f,$checks,$b,$folder)
 $m=$s.movement;$a=$checks.landed;$outside=$checks.outside;$top=$checks.top
 if($b.pearl_uses -ne 3 -or $b.pearl_refusals -ne 1 -or $m.pearl_travels -ne 2 -or $m.pearl_refusals -ne 1 -or
    $m.pearl_deaths -ne 0 -or $m.command_travels -ne 1 -or $a.health -ne 15 -or $a.pearls -ne 4 -or $a.used -ne 1 -or
    $outside.denied -ne 1 -or $outside.health -ne 15 -or $outside.pearls -ne 3 -or $outside.in_flight -ne 0 -or
    $top.used -ne 3 -or $top.health -ne 10 -or $top.pearls -ne 2 -or $top.in_flight -ne 0 -or [Math]::Abs($top.y-65) -gt .01){
  throw 'Pearl use, cooldown, boundary, damage or travel differs.'
 }
 $p=$s.combat.projectiles
 if(!$s.combat_enabled -or !$p.cleanup_complete -or $p.pending -or $p.pearls -ne 3 -or $p.traces -lt 5 -or
    $p.traces -ne $p.clear_segments -or $p.impacts -or $p.rejected -or $p.pearl_native_contacts){
  throw 'Synthetic trace check did not follow all three throws.'
 }
 $frame=$f.images[2]
 if($frame.metadata.projectile_render_count -ne 1 -or $frame.metadata.projectiles[0].type -cne 'minecraft:ender_pearl' -or
    $frame.metadata.projectiles[0].owner -cne $f.player_id -or $frame.world_pixels -lt 1 -or $frame.world_depth_pixels -lt 1 -or
           $frame.world_depth_pixels -gt .08*$frame.width*$frame.height){
  throw 'Expected a player-owned pearl with colour and depth outside the near-camera region.'
 }
 Write-Output 'PEARL_SURVIVAL_PASS throws=3 cooldown=1 ground=1 blocked=1 raised=1 health=10'
} -Reopen {
 param($s,$f,$checks,$b,$folder,$first)
 $original=$first.fixture.checks.top;$after=$checks.start
 foreach($key in 'x','y','z','pearls','health'){
  if([Math]::Abs([double]$original.$key-[double]$after.$key) -gt .01){throw "Pearl resume changed $key."}
 }
 $p=$s.combat.projectiles
 if($after.in_flight -ne 0 -or $after.arrivals -or $after.pearls -ne 2 -or $b.pearl_uses -ne 2 -or
    $s.movement.pearl_travels -ne 1 -or $s.movement.pearl_deaths -ne 1 -or $s.movement.pearl_refusals -or
    $checks.near.health -ne 5 -or $checks.died.health -gt 0 -or $checks.respawned.health -ne 20 -or
    $checks.respawned.pearls -ne 0 -or $p.pearls -ne 2 -or $p.pearl_native_contacts -ne 1 -or
    $p.impacts -or $p.pending -or $p.rejected -or !$p.cleanup_complete){throw 'Reopened pearl, wall, death or respawn differs.'}
 Write-Output 'PEARL_REOPEN_PASS pose=true synthetic_wall=1 lethal=1 respawned=true'
}
