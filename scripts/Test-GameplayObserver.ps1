# Vanilla observer pulses across a Survival save. No KCD2 or external controls.
[CmdletBinding()]
param([string]$JavaHome='C:/Program Files/Java/jdk-24',[string]$ReceiverPath)
. (Join-Path $PSScriptRoot 'powershell7.ps1')
if($PSVersionTable.PSVersion.Major -lt 7){
 $code=Invoke-MineComePowerShell7 -ScriptPath $PSCommandPath -BoundParameters $PSBoundParameters
 if($code -ne 0){throw "Observer check failed with exit code $code"}
 return
}
$ErrorActionPreference='Stop';Set-StrictMode -Version Latest
. (Join-Path $PSScriptRoot 'GameplayScenario.ps1')

function Assert-MineComeCircuitRound($Fixture,$Proof,$Blocks,[int]$Base){
 if($Blocks.dropper_opens -ne 1 -or $Blocks.barrel_opens -ne 2 -or
    !$Proof.rising.watched_open -or $Proof.falling.watched_open -or
    !$Proof.received.output_open -or $Proof.quiet.output_open -or
    $Proof.rising.sync -le 0 -or $Proof.falling.sync -ne 0 -or $Proof.received.sync -le 0 -or $Proof.quiet.sync -ne 0){
  throw 'Expected a dropper, watched barrel and independent output barrel.'
 }
 foreach($step in 'armed','rising','falling','received','quiet'){
  $n=switch($step){'armed'{0} 'rising'{1} default{2}}
  $at=$Proof.$step
  if($at.output -ne $Base+$n -or $at.dropper -ne 6-$Base-$n -or $at.pulses -ne $n -or $at.triggers -ne $n){
   throw "Transfer or edge mismatch at $step in round starting with $Base items."
  }
 }
 foreach($frame in $Fixture.images){
  $menu=switch($frame.stage){
   {$_ -in 'loaded','inspect'}{'Generic3x3ContainerScreen';break}
   {$_ -in 'rising','received'}{'GenericContainerScreen';break}
   default{'none'}
  }
  if($frame.world_pixels -lt 1000 -or $frame.metadata.rendered_world_blocks -ne 4 -or $frame.metadata.screen_kind -cne $menu){
   throw "Circuit world or menu differs at $($frame.stage)."
  }
 }
}
$commands=@('/gamemode survival','/item replace entity @s hotbar.0 with minecraft:barrel 2',
 '/item replace entity @s hotbar.1 with minecraft:dropper','/item replace entity @s hotbar.2 with minecraft:observer',
 '/item replace entity @s hotbar.3 with minecraft:diamond 6')
Invoke-MineComeGameplayScenario -Phase observer -JavaHome $JavaHome -ReceiverPath $ReceiverPath -Commands $commands `
 -Stages @('joined','loaded','rising','falling','received') -ResumeStages @('restored','inspect','rising','falling','received') -Verify {
 param($s,$f,$checks,$b,$folder)
 if($checks.joined.dropper -ne 0 -or $checks.loaded.dropper -ne 6){throw 'Failed to load the empty dropper.'}
 Assert-MineComeCircuitRound $f $checks $b 0
 Write-Output 'OBSERVER_SURVIVAL_PASS pulses=2 dropper=4 barrel=2'
} -Reopen {
 param($s,$f,$checks,$b,$folder,$first)
 if($checks.start.dropper -ne 4 -or $checks.start.output -ne 2 -or $checks.inspect.sync -le 0){throw 'Dropper inventory changed across saves.'}
 Assert-MineComeCircuitRound $f $checks $b 2
 Write-Output 'OBSERVER_RECOVERY_PASS pulses=2 dropper=2 barrel=4'
}
