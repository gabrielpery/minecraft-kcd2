[CmdletBinding()]
param([string]$JavaHome='C:/Program Files/Java/jdk-24',[string]$ReceiverPath)
. (Join-Path $PSScriptRoot 'powershell7.ps1')
if($PSVersionTable.PSVersion.Major -lt 7){
 $code=Invoke-MineComePowerShell7 -ScriptPath $PSCommandPath -BoundParameters $PSBoundParameters
 if($code -ne 0){throw "Encounter check failed with exit code $code"}
 return
}
$ErrorActionPreference='Stop'
Set-StrictMode -Version Latest
. (Join-Path $PSScriptRoot 'GameplayScenario.ps1')

function Assert-MineComeEncounterTerrain($Session,[bool]$Fresh){
 $m=$Session.movement
 if($Session.new_world -ne $Fresh -or $Session.survival_start -ne $Fresh -or
    $m.terrain_tiles -ne 5 -or $m.terrain_generation -ne 4 -or $m.terrain_admissions -ne 4*[int]$Fresh -or
    $m.terrain_server_generation -ne 4 -or $m.terrain_client_generation -ne 4 -or $m.terrain_failure -or
    $m.terrain_transition -or $Session.blocks.places -or $Session.blocks.breaks -or $Session.blocks.egg_uses){
  throw 'Unexpected terrain, game mode, building or spawn egg use.'
 }
}
$commands=@('/gamerule doDaylightCycle false','/time set noon','/minecome encounters on','/time set midnight','/time set noon')
Invoke-MineComeGameplayScenario -Phase encounters -JavaHome $JavaHome -ReceiverPath $ReceiverPath `
 -Commands $commands -Stages @('night') -ResumeStages @('disabled') `
 -ResumeCommands @('/minecome encounters off','/time set midnight') -Verify {
 param($s,$f,$checks,$b,$folder)
 Assert-MineComeEncounterTerrain $s $true
 $on=$checks.enabled
 $day=$checks.quiet
 $night=$checks.night
 if($checks.start.encounters_enabled -or $checks.start.hostiles_spawned -or !$on.encounters_enabled -or
    !$day.survival -or $day.cycle -or $on.time -ne 6000 -or $day.time -ne 6000 -or !$day.encounters_enabled -or
    $day.tick-$on.tick -lt 45 -or $day.encounter_checks-$on.encounter_checks -lt 2 -or
    $day.hostiles_spawned -or $day.server_id -or $day.client_id){throw 'Expected at least two quiet noon checks after opt-in.'}
 if(!$night.survival -or $night.time -ne 18000 -or $night.cycle -or !$night.encounters_enabled -or
    $night.tick -le $day.tick -or $night.encounter_checks -le $day.encounter_checks -or
    $night.hostiles_spawned -ne 1 -or $b.hostiles_spawned -ne 1 -or !$b.encounters_enabled -or
    $night.server_id -cne $night.client_id -or $night.server_id -cne $b.last_hostile_id -or
    $night.type -cne $b.last_hostile_type -or $night.type -cnotin 'minecraft:creeper','minecraft:skeleton','minecraft:spider','minecraft:zombie','minecraft:zombie_villager' -or
    $b.last_hostile_x -lt 24 -or $b.last_hostile_x -ge 33 -or [Math]::Abs($b.last_hostile_y-64) -gt .05 -or
    [Math]::Abs($b.last_hostile_z) -ge 4 -or $checks.saved.time -ne 6000 -or !$checks.saved.encounters_enabled){
  throw 'Expected one attributed nighttime hostile on the admitted eastern terrain.'
 }
 $meta=$f.images[0].metadata
 $drawn=@($meta.world_mob_details|Where-Object {$_.id -ceq $night.server_id -and $_.type -ceq $night.type -and $_.health -gt 0})
 if($meta.world_mobs -lt 1 -or $drawn.Count -ne 1){throw 'The renderer did not submit the confirmed living hostile.'}
} -Reopen {
 param($s,$f,$checks,$b,$folder,$first)
 Assert-MineComeEncounterTerrain $s $false
 $loaded=$checks.reloaded
 $off=$checks.off
 $end=$checks.disabled
 if(!$loaded.encounters_enabled -or $loaded.cycle -or $loaded.time -ne 6000 -or
    $s.movement.terrain_digest -cne $first.movement.terrain_digest -or
    $off.encounters_enabled -or $end.encounters_enabled -or $b.encounters_enabled -or
    $end.time -ne 18000 -or $end.cycle -or !$end.survival -or $end.tick-$off.tick -lt 45 -or
    $end.encounter_checks -ne $off.encounter_checks -or $b.encounter_checks -ne $off.encounter_checks -or $b.hostiles_spawned){
  throw 'Encounter preference did not persist or checks continued at midnight after opt-out.'
 }
 # A surviving actor may remain. Turning off future encounters must not create another.
 foreach($sample in $loaded,$off,$end){
  foreach($id in $sample.server_id,$sample.client_id){
   if($id -and $id -cne $first.fixture.checks.night.server_id){throw 'Unexpected new hostile on reopen.'}
  }
 }
}
