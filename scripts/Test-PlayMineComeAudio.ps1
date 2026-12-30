#Requires -Version 7.3
$ErrorActionPreference='Stop'
Set-StrictMode -Version Latest
. (Join-Path $PSScriptRoot 'PlayMineComeAudio.ps1')
function Require([bool]$Value,[string]$Detail){if(!$Value){throw $Detail}}
function MessageFor([bool]$Muted,[double]$Volume,[string]$Name=''){
 Get-MineComePlayAudioMessage ([pscustomobject]@{Muted=$Muted;Volume=$Volume;Device=$Name})
}

Require ($null -eq (Get-MineComePlayAudioMessage $null)) 'No device should not report a mute.'
Require ($null -eq (MessageFor $false 0.00001)) 'A low but nonzero volume should not report a mute.'
Require ($null -eq (MessageFor $false 1)) 'A working mixer session produced a warning.'
foreach($invalid in @(-.1,1.1,[double]::NaN,[double]::PositiveInfinity)){
 Require ($null -eq (MessageFor $true $invalid)) 'Invalid volume must be ignored.'
}
$both=MessageFor $true 0 'Speakers (USB)'
Require ($both.Contains('Speakers (USB)') -and $both.Contains('unmute it and raise its volume')) 'Muted at zero requires both steps.'
$quiet=MessageFor $false 0
Require ($quiet.Contains('raise its volume') -and !$quiet.Contains('unmute')) 'Unmuted at zero requires only raising volume.'
$muted=MessageFor $true .7
Require ($muted.Contains('unmute it') -and !$muted.Contains('raise')) 'Mute at a nonzero level should keep the user volume.'
$name='ABC'+[char]27+'[31m'+[char]10+'Line'+[char]0x202e+'tail'
Require ((MessageFor $true 0 $name) -notmatch '[\p{C}\p{Zl}\p{Zp}]') 'Device names must not inject terminal controls.'
Require (!(MessageFor $true 0 ('X'*129)).Contains('XXX')) 'Oversized device name.'
$pending=[Threading.Tasks.TaskCompletionSource[object]]::new()
Show-MineComePlayAudioWarning $pending.Task
Require (!$pending.Task.IsCompleted) 'Do not wait for a device or resolve a pending task.'
$pending.SetCanceled()
Show-MineComePlayAudioWarning $pending.Task
if($IsWindows){
 Initialize-MineComePlayAudio
 Initialize-MineComePlayAudio
 Require ($null -ne ('MineCome.Probes.PlayAudio' -as [type])) 'The optional Windows mixer reader failed to compile.'
 # Test against this PowerShell process. A matching process ID cannot make
 # it the target Java client, even when given the right start timestamp.
 $stamp=(Get-Process -Id $PID).StartTime.ToUniversalTime().ToFileTimeUtc()
 $check=Start-MineComePlayAudio $PID $stamp $PSScriptRoot
 Require ($null -ne $check -and $check.Wait(2000) -and $null -eq $check.Result) 'Accepted a non-Java process.'
 $wrong=Start-MineComePlayAudio $PID ($stamp-1) $PSScriptRoot
 Require ($null -ne $wrong -and $wrong.Wait(2000) -and $null -eq $wrong.Result) 'Accepted a different process generation.'
}
'PLAY_AUDIO_ADVISORY_PASS'
