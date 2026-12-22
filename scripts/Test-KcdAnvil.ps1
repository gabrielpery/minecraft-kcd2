# Scripted Minecraft inputs with an actual KCD2 camera, compositor and fresh save.
[CmdletBinding(DefaultParameterSetName='Live')]
param([Parameter(Mandatory,ParameterSetName='Live')][string]$BundleDirectory,
      [Parameter(ParameterSetName='Live')][string]$JavaHome='C:/Program Files/Java/jdk-24',
      [switch]$AnvilKeyboardCheck,
      [Parameter(Mandatory,ParameterSetName='Verify')][string]$VerifyEvidenceDirectory)
. (Join-Path $PSScriptRoot 'powershell7.ps1')
if($PSVersionTable.PSVersion.Major -lt 7){
 $code=Invoke-MineComePowerShell7 -ScriptPath $PSCommandPath -BoundParameters $PSBoundParameters
 if($code -ne 0){throw "Connected anvil check failed with exit code $code"};return
}
$ErrorActionPreference='Stop';Set-StrictMode -Version Latest
. (Join-Path $PSScriptRoot 'GameplayAnvilChecks.ps1')
. (Join-Path $PSScriptRoot 'GameplayScreenComposition.ps1')
if($PSCmdlet.ParameterSetName -ceq 'Verify'){
 $saved=(Resolve-Path -LiteralPath $VerifyEvidenceDirectory).Path
}else{
 $instance=Join-Path (Split-Path -Parent $PSScriptRoot) ('runtime/gameplay/anvil-native-'+[guid]::NewGuid().ToString('N'))
 $saved=$null
 & (Join-Path $PSScriptRoot 'Start-GameplaySession.ps1') -BundleDirectory $BundleDirectory -InstanceDirectory $instance -JavaHome $JavaHome -WorldBlocks -AnvilCheck -AnvilKeyboardCheck:$AnvilKeyboardCheck | ForEach-Object {
  if($_ -is [string] -and $_.StartsWith('GAMEPLAY_SESSION_SAVED evidence=')){$saved=$_.Substring('GAMEPLAY_SESSION_SAVED evidence='.Length)}
  Write-Host $_
 }
 if(-not $saved){throw 'No saved native anvil session.'}
}
$s=Get-Content -LiteralPath (Join-Path $saved 'gameplay-session.json') -Raw|ConvertFrom-Json -Depth 30
$movement=Get-Content -LiteralPath (Join-Path $saved 'host-movement.json') -Raw|ConvertFrom-Json -Depth 30
$native=Get-Content -LiteralPath (Join-Path $saved 'verification.json') -Raw|ConvertFrom-Json
Assert-GameplayAnvil -Session $s -Phase 'anvil-native' -Directory $saved
$t=$movement.Terminal
if($native.kind -cne 'minecome_gameplay_kcd_session_v1' -or -not $native.anvil_check -or
   $native.run -cne $s.run -or $t.run -cne $s.run -or $native.result -cne 'passed' -or
   -not $native.normal_client_exit -or $movement.Failure -or -not $movement.ResourcesClosed -or
   $t.result -cne 'explicit_stop' -or ($t.camera_override_changed -and -not $t.camera_restored) -or
   $t.body_hidden -or -not $t.body_restore_dispatched -or $movement.ViewCount -lt 5 -or $t.applied_seq -le 0){
 throw 'Native anvil camera, identity or cleanup verification failed.'
}
$f=$s.fixture
$keyRun=$native.PSObject.Properties['anvil_keyboard_check'] -and $native.anvil_keyboard_check
if(($AnvilKeyboardCheck -and -not $keyRun) -or
   ($keyRun -and (-not $f.keyboard_check -or $f.native_name_edits -ne 5 -or $s.input_events_applied -lt 5)) -or
   (-not $keyRun -and $f.PSObject.Properties['keyboard_check'] -and $f.keyboard_check)){
 throw 'Missing native E, Backspace, 2, Backspace and Enter through the KCD2 input reader.'
}
$start=[long]$f.native_anvil_started_utc_ms
$end=[long]$f.native_anvil_completed_utc_ms
if($end-$start -lt 11000){throw 'Anvil screen observation was too short.'}
$log=Join-Path $saved 'native-hud.log'
$screen=Measure-GameplayScreenComposition -NativeLog $log -Run $s.run -Start $start -End $end
[ordered]@{schema=1;kind='minecome_native_anvil_verification_v1';result='passed';run=$s.run;world_id=$s.world_id
 actual_minecraft=$true;scripted_guest_input=$true;scripted_aim=$true;physical_native_keys_verified=$false
 native_name_keyboard_verified=[bool]$keyRun
 native_screen=$screen;native_log_sha256=(Get-FileHash -LiteralPath $log).Hash.ToLowerInvariant()
 repair_cost=$f.repair_cost;combination_cost=$f.combination_cost;final_state=$f.final_state;normal_client_exit=$native.normal_client_exit
 camera_restore_needed=$t.camera_override_changed;camera_restored=$t.camera_restored;body_restored=$t.body_restore_dispatched}|
 ConvertTo-Json -Depth 8|Set-Content -LiteralPath (Join-Path $saved 'native-anvil-verification.json') -Encoding utf8NoBOM
Write-Output "NATIVE_ANVIL_PASS evidence=$saved"
