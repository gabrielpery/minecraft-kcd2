# Real Minecraft flight and gliding against simulated static contacts.
[CmdletBinding()]
param([string]$JavaHome='C:/Program Files/Java/jdk-24',[string]$ReceiverPath)
. (Join-Path $PSScriptRoot 'powershell7.ps1')
if($PSVersionTable.PSVersion.Major -lt 7){
 $code=Invoke-MineComePowerShell7 -ScriptPath $PSCommandPath -BoundParameters $PSBoundParameters
 if($code -ne 0){throw "Scenery check failed with exit code $code"}
 return
}
$ErrorActionPreference='Stop'
Set-StrictMode -Version Latest
. (Join-Path $PSScriptRoot 'GameplayScenario.ps1')
Invoke-MineComeGameplayScenario -JavaHome $JavaHome -ReceiverPath $ReceiverPath -Phase air-wall `
 -Stages flight,glide,clear -Commands @('/item replace entity @s armor.chest with minecraft:elytra','/gamemode survival') -Verify {
 param($s,$f,$checks,$b,$folder)
 $m=$s.movement
 if($m.scenery_samples -lt 5 -or $m.scenery_refusals -ne 0 -or $m.scenery_glide_samples -lt 2 -or
    $m.scenery_flight_steps -lt 3 -or $m.scenery_glide_steps -lt 2 -or $checks.altitude -lt 9 -or
    [math]::Abs($checks.creative_x-1.06) -gt .02 -or $checks.glide_from_x -lt .5 -or
    [math]::Abs($checks.elytra_x+1.16) -gt .02 -or $checks.impact_y -le 64 -or
    !$checks.landed -or $checks.clear_x -gt -1.85){
    throw 'Flight wall, glide contact, landing or profile transition differed.'
 }
}
