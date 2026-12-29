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

$commands=@('/gamemode survival','/clear @s',
 '/item replace entity @s hotbar.1 with minecraft:crossbow[charged_projectiles=[{id:"minecraft:firework_rocket",count:1,components:{fireworks:{flight_duration:1,explosions:[{shape:"small_ball",colors:[I;16724016],has_trail:true}]}}}]]','/kill @s')
Invoke-MineComeGameplayScenario -Phase rocket-life -JavaHome $JavaHome -ReceiverPath $ReceiverPath -Commands $commands `
 -Stages flight,returned -Verify {
 param($Session,$Fixture,$Checks,$Blocks,$Folder)
 $proof=$Checks.peer;$combat=$Session.combat;$blast=$combat.blasts
 if(!$Session.new_world -or !$Session.standalone -or !$Session.controls_released -or !$Session.producer_finished -or
    !$combat.standalone -or !$combat.cleanup_complete -or !$blast.enabled -or !$blast.cleanup_complete -or
    $Session.respawn.client_rebound_epoch -ne 1 -or $Session.respawn.client_arrived_epoch -ne 1 -or $Session.respawn.pending -or
    $combat.projectiles.rockets -ne 1 -or $combat.projectiles.removed_on_stop -or $combat.projectiles.rejected -or
    $Blocks.ranged_use.same_tick_uses -ne 1 -or $Blocks.ranged_use.identity_reuses -lt 2 -or
    $Blocks.ranged_use.crossbow_fires -ne 1 -or $Blocks.ranged_use.rejected -or
    $combat.server_respawns -ne 1 -or $combat.client_respawns -ne 1 -or
    $Fixture.stage -cne 'reborn' -or !$Checks.died_in_flight -or !$Checks.waiting_at_respawn -or $Checks.remaining -ne 0 -or $Checks.uses -ne 1 -or
    $Checks.health -le 0 -or !$proof.synthetic_host -or $proof.launches -ne 1 -or $proof.traces -ne 2 -or
    $proof.prepares -ne 1 -or $proof.commits -ne 1 -or @($proof.hits).Count -or
    $blast.prepared -ne 1 -or $blast.committed -ne 1 -or $blast.rocket_bursts -ne 1 -or $blast.local_rocket_bursts -or
    $blast.pending -or $blast.rejected -or $blast.native_damage -or $blast.damage_mc -or @($blast.receipts).Count -or
    @($blast.explosions).Count -ne 1 -or !$blast.explosions[0].previous_life -or $blast.explosions[0].targets -ne 0){
    throw 'Crossbow burst, actor isolation or respawn cleanup differed.'
 }
}
