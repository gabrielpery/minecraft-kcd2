# Twenty short-range Creative throws, all stopped by the real target block.
[CmdletBinding()]
param([string]$JavaHome='C:/Program Files/Java/jdk-24',[string]$ReceiverPath)
. (Join-Path $PSScriptRoot 'powershell7.ps1')
if($PSVersionTable.PSVersion.Major -lt 7){
 $code=Invoke-MineComePowerShell7 -ScriptPath $PSCommandPath -BoundParameters $PSBoundParameters
 if($code -ne 0){throw "Range check failed with exit code $code"}
 return
}
$ErrorActionPreference='Stop'
Set-StrictMode -Version Latest
. (Join-Path $PSScriptRoot 'GameplayScenario.ps1')

$commands=@('/item replace entity @s hotbar.0 with minecraft:target',
 '/item replace entity @s hotbar.1 with minecraft:snowball')
Invoke-MineComeGameplayScenario -Phase range -JavaHome $JavaHome -ReceiverPath $ReceiverPath -Commands $commands `
 -Stages ready,reset -Verify {
 param($s,$f,$checks,$b,$folder)
 $p=$s.combat.projectiles
 if(!$s.combat_enabled -or !$p.enabled -or !$p.cleanup_complete -or $p.pending -or $p.rejected -or
    $p.invalid_launches -or $p.snowballs -ne 20 -or $p.traces -lt 20 -or $p.clear_segments -ne $p.traces -or
    $p.impacts -or $p.native_damage -or $p.actor_hits -or $p.throw_native_contacts -or $p.removed_on_stop -or
    $b.places -ne 1 -or $b.ground_places -ne 1 -or $b.breaks -or $b.throw_uses -ne 20 -or $b.throw_refusals -or
    $b.owned_count -ne 1 -or $b.blocks[0].state -cne 'minecraft:target[power=0]'){
  throw 'Expected twenty individual snowballs, clear host segments and one unpowered target.'
 }
 $start=$checks.ready
 $burst=$checks.burst
 $end=$checks.reset
 $ticks=$burst.tick-$start.tick
 if($start.sent -or $start.uses -or $start.hits -or $start.power -or $start.active -or $start.client_active -or
    $ticks -lt 57 -or $ticks -ge 200 -or $burst.ms -le 0 -or $burst.ms -ge 10000 -or
    $burst.hits -ne 20 -or $burst.uses -ne 20 -or $burst.sent -ne 20 -or
    $burst.peak_power -lt 1 -or $burst.peak_power -gt 15 -or
    $end.tick-$burst.tick -lt 16 -or $end.hits -ne 20 -or $end.uses -ne 20 -or
    $end.active -or $end.client_active -or $end.power -or $f.images[1].metadata.projectile_render_count){
  throw "Expected twenty target hits before expiry and a stable reset. Observed $($burst.hits) hits in $ticks ticks / $($burst.ms) ms."
 }
 Write-Output "RANGE_HITS hits=$($end.hits) ticks=$ticks ms=$($burst.ms) segments=$($p.traces) peak_power=$($burst.peak_power)"
}
