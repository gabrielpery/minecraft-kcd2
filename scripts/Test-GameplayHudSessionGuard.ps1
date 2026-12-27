#Requires -Version 7.3
# Standalone process/log-identity fixture. No running processes or network calls.
$ErrorActionPreference='Stop';Set-StrictMode -Version Latest
. (Join-Path $PSScriptRoot 'GameplayHudSessionGuard.ps1')
$root=Join-Path ([IO.Path]::GetTempPath()) ('minecome-hud-session-'+[guid]::NewGuid().ToString('N'))
$run='a'*32;$bin=Join-Path $root 'bin';$directory=Join-Path $root "runtime/evidence/gameplay-kcd-20261108-000000-$run"
[void][IO.Directory]::CreateDirectory($directory);[void][IO.Directory]::CreateDirectory($bin)
$context=[pscustomobject]@{ProjectRoot=$root;GamePid=123;GameStartedUtc=[DateTime]::Parse('2026-11-08T19:00:00Z').ToUniversalTime()}
$start=$context.GameStartedUtc.ToFileTimeUtc().ToString();$armPath=Join-Path $directory 'arm.ini';$logPath=Join-Path $bin 'ReShade.log'
$arm="[HudStream]`nSchema=3`nRun=$run`nTargetPid=123`nTargetStart=$start`nProducerPid=456`nProducerStart=134000000000000000`nExpiresUtcMs=1794253857512`n"
function Require([bool]$Value,[string]$Why){if(-not $Value){throw $Why}}
function Log([string]$Event,[string]$Result='accepted'){
    [IO.File]::WriteAllText($logPath,('19:00:00:000 [1] | INFO | [MineComeHudInput] '+(@{schema=1;event=$Event;result=$Result;run=$run}|ConvertTo-Json -Compress)+"`r`n"))
}
try{
    foreach($seconds in 54,74,94,114,134,154,174,194,214){Assert-GameplayCourtyardDuration $seconds}
    foreach($seconds in 0,1,34,53,55,60,73,75,213,215,234,300){
        $threw=$false
        try{Assert-GameplayCourtyardDuration $seconds}catch{$threw=$_.Exception.Message -like '*-SmokeSeconds 54*'}
        Require $threw "Unexpected courtyard duration accepted ($seconds)."
    }
    Require ($null -eq (Get-GameplayHudConsumedRun $context $bin)) 'Fresh process without log was rejected.'
    [IO.File]::WriteAllText($armPath,$arm)
    Require ($null -eq (Get-GameplayHudConsumedRun $context $bin)) 'Written unconsumed arm was treated as native acceptance.'
    Log 'arm' 'invalid_config';Require ($null -eq (Get-GameplayHudConsumedRun $context $bin)) 'Rejected native arm counted as consumed.'
    Log 'arm';Require ((Get-GameplayHudConsumedRun $context $bin) -ceq $run) 'Accepted matching arm was missed.'
    $threw=$false;try{Assert-GameplayHudSessionUnused $context $bin}catch{$threw=$_.Exception.Message -like '*Close and restart KCD2*'}
    Require $threw 'Consumed session did not explain the exact restart fix.'
    Log 'session_end' 'producer_identity';Require ((Get-GameplayHudConsumedRun $context $bin) -ceq $run) 'Terminal failure before arm acceptance was missed.'
    foreach($changed in @($arm.Replace('TargetPid=123','TargetPid=124'),$arm.Replace("TargetStart=$start",'TargetStart=134000000000000001'),$arm.Replace('Schema=3','Schema=1'),($arm+"TargetPid=123`n"),$arm.Replace("Run=$run",('Run='+('b'*32))))){
        [IO.File]::WriteAllText($armPath,$changed);Require ($null -eq (Get-GameplayHudConsumedRun $context $bin)) 'Old process, wrong schema, mismatched run or duplicate identity was accepted.'
    }
    [IO.File]::WriteAllText($armPath,$arm);$context.GameStartedUtc=$context.GameStartedUtc.AddMinutes(1)
    Require ($null -eq (Get-GameplayHudConsumedRun $context $bin)) 'Reused PID with a new start was rejected.'
    [IO.File]::WriteAllText($logPath,'[MineComeHudInput] {not valid JSON}'+"`n")
    Require ($null -eq (Get-GameplayHudConsumedRun $context $bin)) 'Malformed receipt was treated as native acceptance.'
    $report=Join-Path $directory 'gameplay-session.json'
    $notice=[ordered]@{schema=1;kind='minecome_gameplay_session_v1';run=$run;failure="Glide`r`n`eerror";producer_failure=$null}
    [IO.File]::WriteAllText($report,($notice|ConvertTo-Json -Compress))
    Require ((Get-GameplayClientError $directory $run 'Error.') -ceq 'Error. Glide   error') 'Guest reason was lost or unsanitized.'
    Require ((Get-GameplayClientError $directory ('b'*32) 'Error.') -ceq 'Error.') 'Unrelated guest supplied an error.'
    $notice.failure=$null;$notice.producer_failure='x'*1000
    [IO.File]::WriteAllText($report,($notice|ConvertTo-Json -Compress))
    Require ((Get-GameplayClientError $directory $run 'Error.').Length -eq 407) 'Producer reason was lost or unbounded.'
    [IO.File]::WriteAllText($report,'{')
    Require ((Get-GameplayClientError $directory $run 'Error.') -ceq 'Error.') 'Unreadable report hid the original error.'
    Write-Output 'PASS gameplay HUD session guard (16 identity/readiness and error cases, 21 duration cases, no game/network)'
}finally{
    [IO.File]::Delete($armPath);[IO.File]::Delete($logPath);[IO.File]::Delete((Join-Path $directory 'gameplay-session.json'))
    [IO.Directory]::Delete($directory);[IO.Directory]::Delete((Join-Path $root 'runtime/evidence'));[IO.Directory]::Delete((Join-Path $root 'runtime'));[IO.Directory]::Delete($bin);[IO.Directory]::Delete($root)
}
