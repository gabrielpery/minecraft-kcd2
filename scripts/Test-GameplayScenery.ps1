# Real Minecraft controller and movement, deterministic static-physics samples.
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
Invoke-MineComeGameplayScenario -JavaHome $JavaHome -ReceiverPath $ReceiverPath -Phase scenery -Stages wall,free -Commands @() -Verify {
 param($s,$f,$checks,$b,$folder)
 $m=$s.movement
 if($m.terrain_tiles -ne 1 -or $m.terrain_generation -ne 0){throw 'Expected an exploration surface.'}
 foreach($stage in 'wall','slide','lower','upper'){
  $v=$checks.$stage
  if([Math]::Abs($v.client_x-1.06) -gt .015 -or [Math]::Abs($v.server_x-1.06) -gt .015 -or $v.contacts -lt 2){
   throw "Incorrect contact during $stage."
  }
 }
 if($m.scenery_refusals -ne 0 -or $m.scenery_samples -lt 6 -or
    [Math]::Abs($checks.slide.server_z) -lt .65 -or $checks.back.server_x -gt .55 -or $checks.back_again.server_x -gt .55 -or
    $checks.clear.server_x -lt 1.8 -or $checks.timeout.server_x -lt 1.8 -or $checks.timeout_ms -lt 1200 -or
    $checks.timeout.samples -gt $checks.lower.samples+1){throw 'Scenery separation, lateral movement or expiry failed.'}
}
