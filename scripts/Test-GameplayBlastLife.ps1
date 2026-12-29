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

$commands=@('/gamemode survival',
 '/clear @s',
 '/item replace entity @s hotbar.0 with minecraft:tnt 2',
 '/item replace entity @s hotbar.1 with minecraft:flint_and_steel')
Invoke-MineComeGameplayScenario -Phase chain-life -JavaHome $JavaHome -ReceiverPath $ReceiverPath -Commands $commands `
 -ChainHost -Stages armed,returned -Verify {
 param($Session,$Fixture,$Checks,$Blocks,$Folder)
 $proof=$Checks.returned.host;$t=$Checks.returned.tnt;$blast=$Session.combat.blasts
 if(!$Session.new_world -or !$Session.standalone -or !$Session.controls_released -or !$Session.producer_finished -or
    !$Session.combat.standalone -or !$Session.combat.cleanup_complete -or !$blast.enabled -or !$blast.cleanup_complete -or
    $Session.respawn.client_rebound_epoch -ne 1 -or $Session.respawn.client_arrived_epoch -ne 1 -or $Session.respawn.pending -or
    $Session.combat.server_respawns -ne 1 -or $Session.combat.client_respawns -ne 1 -or
    $Fixture.stage -cne 'clear' -or $Checks.lit.server_active -ne 2 -or $Checks.lit.client_active -ne 2 -or
    $Checks.death.health -gt 0 -or $Checks.death.host.prepared -ne 1 -or !$Checks.death.host.pending -or
    $Checks.death.server_active -ne 1 -or $Checks.death.client_active -gt 1 -or $Checks.returned.health -le 0 -or
    $Checks.returned.server_active -ne 0 -or $Checks.returned.client_active -ne 0 -or !$proof.crossed_respawn -or
    $proof.actors -ne 1 -or $proof.prepared -ne 2 -or $proof.committed -ne 2 -or $proof.replies -ne 4 -or $proof.pending -or $proof.max_request_age_ms -gt 500 -or
    $t.active -ne 0 -or $t.paused_fuses -ne 0 -or $t.primed -ne 2 -or $t.explosions -ne 2 -or
    $blast.explosions[0].previous_life -or !$blast.explosions[1].previous_life -or $blast.explosions[1].targets -ne 0 -or
    $t.frozen_on_stop -ne 0 -or $blast.prepared -ne 2 -or $blast.committed -ne 2 -or $blast.pending -or $blast.rejected -or $blast.native_damage -or $blast.damage_mc -or @($blast.receipts).Count -ne 0 -or
    ($blast.explosions.prepare_seq -join ',') -cne '1,3' -or
    (($blast.explosions.explosion|Sort-Object -Unique) -join ',') -cne ($Checks.ignited -join ',')){
  throw 'Both real Survival charges must detonate exactly once across the replacement.'
 }
 Write-Output "BLAST_LIFE_PASS committed=$($blast.committed) active=$($t.active) paused=$($t.paused_fuses) age_ms=$($proof.max_request_age_ms)"
}
