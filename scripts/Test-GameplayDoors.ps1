# Two isolated Minecraft launches. Uses the shared redstone verifier,
# including the PowerShell 7 handoff and the command-free second launch.
[CmdletBinding(DefaultParameterSetName='Launch')]
param([Parameter(ParameterSetName='Launch')][string]$JavaHome='C:/Program Files/Java/jdk-24',
      [Parameter(ParameterSetName='Launch')][string]$ReceiverPath,
      [Parameter(ParameterSetName='Verify',Mandatory)][string]$VerifyEvidenceDirectory)
$ErrorActionPreference='Stop'
& (Join-Path $PSScriptRoot 'Test-GameplayRedstone.ps1') -Doors @PSBoundParameters
