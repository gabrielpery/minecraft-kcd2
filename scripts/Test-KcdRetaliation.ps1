#Requires -Version 7.3
# Disposable world only. Observe a hostile actor, or strike one initially neutral
# test NPC with the real melee adapter. Never inflict damage on the player directly.
# town_civilian needs nearby neutral authorities in a disposable town save.
# The natural crime, reputation and guard responses may persist until reload.
[CmdletBinding()]
param([Parameter(Mandatory)][int]$ExpectedPid,[switch]$FreeAim,
      [ValidateSet('crime_civilian','crime_guard','town_civilian')][string]$Provoke)
$ErrorActionPreference='Stop';Set-StrictMode -Version Latest
. (Join-Path $PSScriptRoot 'KcdToolsProbeHelpers.ps1')
$ctx=Get-MineComeProbeContext;if($ctx.GamePid -ne $ExpectedPid){throw 'Retaliation target PID differs.'}
Get-MineComeToolsConsoleBinding|Out-Null
$loaded=@();$modules=@()
$mode='hostile'
if($Provoke){
 . (Join-Path $PSScriptRoot 'HudWorldClicks.ps1')
 Initialize-MineComeHudWorldNative
 if(!(Test-MineComeHudWorldForeground $ctx)){throw 'Select the fresh test world before the provocation check.'}
 $mode=$Provoke.ToLowerInvariant();$FreeAim=$true
 $modules+=,@('gameplay-movement','movement_session.lua','GameplayMovementBegin')
 $modules+=,@('combat-native','combat_native_probe.lua','GameplayCombatFixtureStrike')
}
if($FreeAim){$modules+=,@('gameplay-combat','combat_session.lua','GameplayCombatBegin')}
$modules+=@(@('combat-fixture','combat_fixture.lua','GameplayCombatFixtureBegin'),@('combat-retaliation','combat_retaliation_probe.lua','GameplayRetaliationProbe'))
foreach($m in $modules){
 $loaded+=New-MineComeProbeRun $ctx $m[0] (Join-Path $ctx.ProjectRoot ('kcd2/gameplay/'+$m[1])) $m[2]
}
$probe=$loaded[-1];$run=$probe.Run;$offset=(Get-Item -LiteralPath $ctx.GameLog).Length;$log='';$outcome=@();$fixture=@();$combatSequence=0;$combatStarted=$false
try{
 if($FreeAim){$combatStarted=$true;Invoke-MineComeProbeConsole $ctx "#MineCome.GameplayCombatBegin('$run',20000,16,8)"|Out-Null}
 Invoke-MineComeProbeConsole $ctx "#MineCome.GameplayRetaliationProbe('$run','$mode')"|Out-Null
 $until=[DateTime]::UtcNow.AddSeconds(22)
 do{
  if($Provoke -and !(Test-MineComeHudWorldForeground $ctx)){throw 'Provocation check lost focus.'}
  if($FreeAim){$combatSequence++;Invoke-MineComeProbeConsole $ctx "#MineCome.GameplayCombatSample('$run',$combatSequence)"|Out-Null}
  Invoke-MineComeProbeConsole $ctx "#System.LogAlways('[MineComeRetaliationFlush] $run')"|Out-Null
  $log=Read-MineComeProbeLog $ctx $offset;$outcome=@(Get-MineComeProbeReceipts $log 'MineComeRetaliation' $run)
  if($outcome.Count){break};Start-Sleep -Milliseconds 100
 }while([DateTime]::UtcNow -lt $until)
}finally{
 # A late or missing result must never suppress another service's teardown.
 try{
  try{
   Invoke-MineComeProbeConsole $ctx "#MineCome.GameplayRetaliationEnd('$run')"|Out-Null
   $until=[DateTime]::UtcNow.AddSeconds(3)
   do{
    Invoke-MineComeProbeConsole $ctx "#System.LogAlways('[MineComeRetaliationFinal] $run')"|Out-Null
    $log=Read-MineComeProbeLog $ctx $offset;$outcome=@(Get-MineComeProbeReceipts $log 'MineComeRetaliation' $run)
    if($outcome.Count){break};Start-Sleep -Milliseconds 100
   }while([DateTime]::UtcNow -lt $until)
  }finally{
   try{
    if($Provoke){Invoke-MineComeProbeConsole $ctx "#MineCome.GameplayMovementEnd('$run')"|Out-Null}
   }finally{
    if($combatStarted){
     Invoke-MineComeProbeConsole $ctx "#MineCome.GameplayCombatEnd('$run')"|Out-Null
     $until=[DateTime]::UtcNow.AddSeconds(2)
     do{
      Invoke-MineComeProbeConsole $ctx "#System.LogAlways('[MineComeRetaliationCombatFinal] $run')"|Out-Null
      $log=Read-MineComeProbeLog $ctx $offset
      if(@(Get-MineComeProbeReceipts $log 'MineComeGameplayCombat' $run|Where-Object event -CEQ 'terminal').Count){break}
      Start-Sleep -Milliseconds 50
     }while([DateTime]::UtcNow -lt $until)
    }
   }
  }
 }finally{
  [IO.File]::WriteAllText((Join-Path $probe.Directory 'game.log'),$log)
 }
}
$fixture=@(Get-MineComeProbeReceipts $log 'MineComeCombatFixture' $run|Where-Object {$_.event -ceq 'terminal' -and $_.mode -ceq $mode -and $_.removed -eq $true -and $_.path_restored -eq $true})
$complete=$outcome.Count -eq 1 -and $outcome[0].completed -eq $true -and $outcome[0].fixture_removed -eq $true -and $outcome[0].buff_removed -eq $true -and $outcome[0].callback_restored -eq $true -and $outcome[0].timers_cancelled -eq $true -and $fixture.Count -gt 0
$combat=@(Get-MineComeProbeReceipts $log 'MineComeGameplayCombat' $run)
$policyActive=@($combat|Where-Object {$_.event -ceq 'begin' -and $_.result -ceq 'ready' -and $_.lock_policy_active -is [bool] -and $_.lock_policy_active}).Count -eq 1
$policyRestored=@($combat|Where-Object {$_.event -ceq 'terminal' -and $_.lock_policy_restored -eq $true -and $_.timers_cancelled -eq $true}).Count -gt 0
if($FreeAim -and (-not $policyActive -or -not $policyRestored)){$complete=$false}
$provoked=$false;$responded=$false;$guardReport=$false
if($Provoke -and $complete){
 $o=$outcome[0]
 $movement=@(Get-MineComeProbeReceipts $log 'MineComeGameplayMovement' $run|Where-Object event -CEQ 'terminal')
 $receipt=@($combat|Where-Object event -CEQ 'terminal')
 $provoked=$o.target_mode -ceq $mode -and $o.target_before -gt $o.target_after -and $o.target_after -gt 0 -and
  $o.lock_before -eq $false -and $o.lock_samples -eq $o.samples -and
  $receipt.Count -eq 1 -and $receipt[0].hit_ack -eq 1 -and $receipt[0].ai_events -eq 1 -and $receipt[0].ai_skips -eq 0 -and
  $movement.Count -eq 1 -and $movement[0].result -ceq 'explicit_stop' -and $movement[0].writes -eq 0 -and
  $movement[0].timers_cancelled -eq $true -and $movement[0].body_restore_dispatched -eq $true
 # An accepted message or an alert alone is insufficient evidence.
 $responded=$provoked -and ($o.response -cin 'Attack','Flee','Report','Arrest','Selfhelp','WarnPlayer','Mercy' -or
  $o.attack_observed -eq $true)
 if($mode -ceq 'town_civilian'){
  # Only a fresh guard-to-fixture link during actual reporting with the
  # same guard attacking/arresting is recorded as a joint observation.
  $guardReport=$provoked -and $responded -and $o.lock_seen -eq $false -and
   $o.neutral_guards -ge 1 -and $o.neutral_guards -le 8 -and
   $o.guard_link_seen -is [bool] -and $o.guard_link_seen -and
   $o.guard_reporting_seen -is [bool] -and $o.guard_reporting_seen -and
   $o.guard_action -cin 'Attack','Arrest' -and $o.guard_raw -gt 0 -and
   $null -ne $o.guard_distance -and $o.guard_distance -ge 0 -and $o.guard_distance -le 24 -and
   $o.strike_at -ge 1.5 -and $o.guard_at -gt $o.strike_at -and $o.guard_at -lt 10
 }
}
$freeAimVerified=!$Provoke -and $FreeAim -and $complete -and $outcome[0].lock_seen -eq $false -and $outcome[0].health_loss_observed -eq $true
[ordered]@{schema=1;kind='minecome_native_retaliation_observation_v1';completed=$complete;pid=$ctx.GamePid;run=$run;outcome=$outcome;fixture=$fixture;modules=$loaded;production_incoming_damage_verified=$false;free_aim_requested=[bool]$FreeAim;hostile_free_aim_verified=[bool]$freeAimVerified;target_mode=$mode;provocation_verified=$provoked;response_observed=$responded;guard_report_verified=$guardReport;combat=$combat}|
 ConvertTo-Json -Depth 12|Set-Content -LiteralPath (Join-Path $probe.Directory 'result.json') -Encoding utf8NoBOM
Write-Output "RETALIATION_EVIDENCE=$($probe.Directory)"
if(-not $complete){throw 'Retaliation observation/cleanup incomplete; inspect saved evidence. Protection is intentionally retained if the owned hostile removal is unconfirmed.'}
if($Provoke){
 if(!$provoked){throw 'A single verified hit with restored movement and one AI notice was not established.'}
 Write-Output "RETALIATION_RESPONSE actor=$mode context=$($o.response) alert=$($o.alert_seen) loss=$($o.health_loss) lock=$($o.lock_seen)"
 if(!$responded -or $o.lock_seen -ne $false){throw 'No unambiguous unlocked response recorded.'}
 if($mode -ceq 'town_civilian'){
  if(!$guardReport){throw 'No linked report and intervention by the same nearby authority were observed.'}
  Write-Output "GUARD_REPORT_OBSERVED guard=$($o.guard_name) action=$($o.guard_action) distance_m=$($o.guard_distance) elapsed_s=$($o.guard_at)"
 }
}
Write-Output "RETALIATION_OBSERVED attack=$($outcome[0].attack_observed) health_loss=$($outcome[0].health_loss) callbacks=$($outcome[0].callback_count) locked=$($outcome[0].lock_seen) (observation only; no incoming gameplay claim)"
