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

# A disposable Survival world. Reopening waits for the full vanilla 3-5
# minute conversion while the independent Minecraft window stays hidden.
$commands=@('/gamemode survival',
 '/difficulty normal',
 '/gamerule doDaylightCycle false',
 '/time set midnight',
 '/weather clear',
 '/gamerule doMobSpawning false',
 '/clear @s',
 '/item replace entity @s hotbar.0 with minecraft:stone 5',
 '/item replace entity @s hotbar.1 with minecraft:fletching_table',
 '/item replace entity @s hotbar.2 with minecraft:zombie_villager_spawn_egg',
 '/item replace entity @s hotbar.3 with minecraft:oak_fence',
 '/item replace entity @s hotbar.4 with minecraft:golden_apple',
 '/item replace entity @s hotbar.5 with minecraft:splash_potion[potion_contents={potion:"minecraft:weakness"}]')
Invoke-MineComeGameplayScenario -Phase curing -JavaHome $JavaHome -ReceiverPath $ReceiverPath -Commands $commands `
 -Stages weak,converting -ResumeStages resumed,cured -Verify {
 param($Session,$Fixture,$Checks,$Blocks,$Folder)
 $p=$Session.combat.projectiles
 if($Blocks.egg_uses -ne 1 -or $Blocks.mob_interactions -ne 2 -or $Blocks.mob_refusals -or
    $Blocks.throw_uses -ne 1 -or $Blocks.throw_refusals -or !$p.enabled -or !$p.cleanup_complete -or
    $p.pending -or $p.rejected -or $p.invalid_launches -or $p.splashes -ne 1 -or $p.traces -lt 1 -or
    $p.clear_segments -ne $p.traces -or $p.native_damage -or $p.actor_hits -or $p.removed_on_stop -or
    !$Checks.zombie -or !$Checks.kept_apple -or !$Checks.weak -or !$Checks.converting){
    throw 'Villager, early apple, Weakness splash or conversion differs.'
 }
 Write-Output 'CURING_STARTED save=true waiting_for_vanilla_timer=true'
} -Reopen {
 param($Session,$Fixture,$Checks,$Blocks,$Folder,$First)
 if($Blocks.egg_uses -or $Blocks.mob_interactions -or $Blocks.mob_refusals -or $Blocks.throw_uses -or
    !$Checks.resumed -or $Checks.zombie -cne $First.fixture.checks.zombie -or !$Checks.cured -or
    !$Checks.nausea -or $Checks.ticks -lt 3400 -or $Checks.ticks -gt 6050){
    throw 'Resumed zombie, timer or cured villager differs.'
 }
 Write-Output "CURING_FINISHED ticks_after_resume=$($Checks.ticks) villager=true"
}
