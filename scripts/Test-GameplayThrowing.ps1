# Isolated Survival launches with a simulated host and the actual Minecraft client.
[CmdletBinding()]
param([string]$JavaHome='C:/Program Files/Java/jdk-24',[string]$ReceiverPath)
. (Join-Path $PSScriptRoot 'powershell7.ps1')
if($PSVersionTable.PSVersion.Major -lt 7){
 $code=Invoke-MineComePowerShell7 -ScriptPath $PSCommandPath -BoundParameters $PSBoundParameters
 if($code -ne 0){throw "Thrown item check failed with exit code $code"}
 return
}
$ErrorActionPreference='Stop';Set-StrictMode -Version Latest
. (Join-Path $PSScriptRoot 'GameplayScenario.ps1')

$commands=@('/gamemode survival','/gamerule naturalRegeneration false','/gamerule doMobSpawning false',
    '/item replace entity @s hotbar.0 with minecraft:snowball 2','/item replace entity @s hotbar.1 with minecraft:egg 2',
    '/item replace entity @s hotbar.2 with minecraft:splash_potion[potion_contents={potion:"minecraft:healing"}]',
    '/item replace entity @s hotbar.3 with minecraft:experience_bottle 2','/damage @s 8 minecraft:generic')
Invoke-MineComeGameplayScenario -Phase throwing -JavaHome $JavaHome -ReceiverPath $ReceiverPath -Commands $commands `
    -Stages @('flight','healed','collected') -Verify {
    param($s,$f,$checks,$b,$folder)
    $start=$checks.ready;$launch=$checks.launch;$end=$checks.collected
    if($start.health -ne 20 -or $start.xp -ne 0 -or $start.snowballs -ne 2 -or $start.eggs -ne 2 -or
       $start.potions -ne 1 -or $start.bottles -ne 2 -or $launch.client_vx -le 0 -or $launch.x -le $start.x -or
       $checks.snowball.snowball_used -ne 1 -or $checks.egg.egg_used -ne 1 -or
       $checks.hurt.health -ne 12 -or $checks.healed.health -ne 16 -or $checks.healed.potion_used -ne 1 -or
       $end.health -ne 16 -or $end.xp -lt 3 -or $end.xp -gt 11 -or $end.in_flight -or $end.orbs -or
       $end.snowballs -ne 1 -or $end.eggs -ne 1 -or $end.potions -or $end.bottles -ne 1 -or $end.bottle_used -ne 1){
        throw 'Walking launch, item consumption, splash healing or picked-up XP differs.'
    }
    $p=$s.combat.projectiles
    if($b.throw_uses -ne 4 -or $b.throw_refusals -or $b.pearl_uses -or $b.pearl_refusals -or
       !$p.enabled -or !$p.cleanup_complete -or $p.pending -or $p.rejected -or $p.invalid_launches -or
       $p.snowballs -ne 1 -or $p.eggs -ne 1 -or $p.splashes -ne 1 -or $p.experience_bottles -ne 1 -or
       $p.moving_launches -lt 1 -or $p.traces -lt 4 -or $p.clear_segments -ne $p.traces -or $p.impacts -or
       $p.native_damage -or $p.actor_hits -or $p.throw_native_contacts -or $p.removed_on_stop){
        throw 'Incorrect segment, launch velocity, native damage or projectile cleanup.'
    }
    $frame=$f.images[0]
    if($frame.metadata.projectile_render_count -ne 1 -or $frame.metadata.projectiles[0].type -cne 'minecraft:snowball' -or
       $frame.metadata.projectiles[0].owner -cne $f.player_id -or $frame.world_pixels -lt 1 -or
       $frame.world_depth_pixels -lt 1 -or $frame.world_depth_pixels -gt .08*$frame.width*$frame.height){
        throw 'Expected an in-flight snowball with colour and depth outside the near-camera region.'
    }
    Write-Output "THROWING_PASS throws=4 traces=$($p.traces) moving=$($p.moving_launches) health=$($end.health) xp=$($end.xp) pixels=$($frame.world_depth_pixels)"
}
