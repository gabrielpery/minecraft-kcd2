#Requires -Version 7.3
# Read-only replay of one Talk and one native inventory visit in the same Play run.
# A menu receipt cannot tell which tab was selected or which quest was visible.
[CmdletBinding()]
param([Parameter(Mandatory)][string]$EvidenceDirectory)

Set-StrictMode -Version Latest
$ErrorActionPreference='Stop'
. (Join-Path $PSScriptRoot 'GameplayHudProfile.ps1')
. (Join-Path $PSScriptRoot 'GameplayReplayEvidence.ps1')
. (Join-Path $PSScriptRoot 'HudRepeatSession.ps1')

$path=$ExecutionContext.SessionState.Path.GetUnresolvedProviderPathFromPSPath($EvidenceDirectory)
$directory=Resolve-MineComeGameplayPath $path -InRuntime
$session=Read-MineComeGameplayJson (Join-Path $directory 'verification.json')
# Check the run and target identity, HUD restoration, session cleanup, all handoff
# counts and fresh-view resumes before using any of the more specific counters.
Assert-MineComePlayRetirement -Directory $directory -Run $session.run `
    -TargetPid $session.target_pid -TargetStart $session.target_start_filetime

$guest=Read-MineComeGameplayJson (Join-Path $directory 'gameplay-session.json')
$bytes=Read-HudRepeatBytes (Join-Path $directory 'host-movement.json') 8388608
$movement=ConvertFrom-HudRepeatJson $bytes
$dialogue=$movement.Dialogue
if (!$dialogue -or !$dialogue.PSObject.Properties['Inventories']) {
    throw 'This session has no native inventory evidence.'
}
if ($guest.run -cne $session.run -or $movement.Terminal.run -cne $session.run -or
    $dialogue.Conversations -ne 1 -or $dialogue.Inventories -ne 1 -or
    $dialogue.Denied -ne 0 -or $dialogue.Resumed -ne 2 -or $dialogue.Reason -cne 'movement_restored') {
    throw 'Expected one conversation, one inventory visit and two clean returns to Play.'
}
$frames=$guest.dialogue_portrait_frames
$shots=$guest.dialogue_portrait_shots
$samples=$dialogue.PortraitSamples
$drawn=$dialogue.PortraitAcknowledged
foreach ($count in $frames,$shots,$samples,$drawn) {
    if ($count -isnot [long] -or $count -lt 1) { throw 'Expected positive portrait counters.' }
}
if ($shots -gt $frames -or $drawn -gt $samples) { throw 'Inconsistent portrait counters.' }

"PLAY_DIALOGUE_PASS run=$($session.run) conversations=1 inventories=1 resumes=2 rendered_shots=$shots rendered_frames=$frames acknowledged_samples=$drawn/$samples"
