#Requires -Version 7.3
# Read completed interactive Play sessions in order. The existing timed and
# automatic launcher tests still require a full KCD2 restart between launches.
[CmdletBinding()]
param([Parameter(Mandatory)][ValidateCount(2,64)][string[]]$EvidenceDirectory)
$ErrorActionPreference='Stop';Set-StrictMode -Version Latest
. (Join-Path $PSScriptRoot 'PlayMineComeHelpers.ps1')
. (Join-Path $PSScriptRoot 'GameplayHudSessionGuard.ps1')

$previous=$null;$seen=[Collections.Generic.HashSet[string]]::new([StringComparer]::Ordinal)
foreach($path in $EvidenceDirectory){
    $directory=Resolve-MineComeGameplayPath $path -InRuntime
    if(![IO.File]::Exists((Join-Path $directory 'play-launch.json'))){
        throw "Missing successful Play launch record in $directory."
    }
    $v=ConvertFrom-HudRepeatJson (Read-HudRepeatBytes (Join-Path $directory 'verification.json') 65536)
    $s=ConvertFrom-HudRepeatJson (Read-HudRepeatBytes (Join-Path $directory 'gameplay-session.json'))
    $p=ConvertFrom-HudRepeatJson (Read-HudRepeatBytes (Join-Path $directory 'play-launch.json') 8192)
    $log=[Text.UTF8Encoding]::new($false,$true).GetString((Read-HudRepeatBytes (Join-Path $directory 'native-hud.log') 8MB))
    $run=$v.run
    if(!$seen.Add($run)){throw 'Repeated session.'}
    Assert-MineComePlayRetirement $directory $run $v.target_pid $v.target_start_filetime
    if(!$previous){
        $instance=$p.instance;$bundle=$p.bundle;$world=$s.world_id
        $context=[pscustomobject]@{ProjectRoot=$script:mcGameplayRoot;GamePid=$v.target_pid
            GameStartedUtc=[datetime]::FromFileTimeUtc([long]$v.target_start_filetime)}
    }
    $events=Get-MineComePlayTransitions $log
    if(!$events.Contains($run) -or $events[$run].Trace -cne 'AGCR'){throw 'Incomplete native retirement.'}
    $row=$events[$run]
    $proof=Get-MineComePlayHandoff $context $directory $row $instance $bundle
    $archive=Join-Path $directory 'hud-retirement'
    Assert-MineComePlayHandoffFile (Join-Path $archive 'verification.json') $proof.Verification
    Assert-MineComePlayHandoffFile (Join-Path $archive 'cleanup.ini') $proof.Cleanup
    Assert-MineComePlayHandoffFile (Join-Path $archive 'retired.ini') $proof.Retired
    $samples=@(foreach($match in [regex]::Matches($log,'\[MineComeHudInput\] (\{[^\r\n]*"event":"host_depth"[^\r\n]*\})\r?\n')){
        $frame=$match.Groups[1].Value|ConvertFrom-Json -Depth 14
        if($frame.run -ceq $run){$frame}
    })
    # The startup hint is intentionally hidden behind the death screen.
    # Require the actual client and native activation even when no hint drew.
    $deathMenu=$s.movement.joined_dead -and $s.movement.retained_death_position -and $s.movement.death_acknowledged -gt 0
    if(!$s.started_hidden -or !$s.owned_window_hidden -or !$s.input_connected -or !$s.input_armed_seen -or
        (!$deathMenu -and $s.startup_ready_frames -lt 1) -or $samples.Count -lt 2 -or
        $samples[0].composited -ge $samples[-1].composited -or $samples[0].reprojected -ge $samples[-1].reprojected){
        throw 'Expected at least two advancing native depth samples and automatic HUD activation per run.'
    }
    $m=$s.movement
    $ledger=@($s.blocks.blocks|Sort-Object x,y,z|ForEach-Object {"$($_.x),$($_.y),$($_.z):$($_.state)"}) -join '|'
    if($previous){
        if($row.Generation -ne $lastGeneration+1 -or $proof.Start -le $lastStart -or $s.world_id -cne $world -or
           $s.new_world -or $m.patch_run -cne $previous.movement.patch_run -or $m.patch_sha256 -cne $previous.movement.patch_sha256 -or
           $ledger -cne $lastLedger -or $s.blocks.revision -ne $previous.blocks.revision){throw 'Save, terrain, construction or generation mismatch.'}
        if($previous.movement.death_pending){
            if(!$m.joined_dead -or !$m.retained_death_position){throw 'The player did not resume the saved death.'}
            $checkpoint=$previous.movement.server_position
        }else{
            if(!$previous.movement.resume_checkpoint_present -or $m.first_attachment -or !$m.resume_position_restored -or $m.joined_dead){throw 'Living player checkpoint not restored.'}
            $checkpoint=$previous.movement.resume_checkpoint
        }
        foreach($axis in 'x','y','z'){
            $position=$m.initial_position.$axis;$saved=$checkpoint.$axis
            if($null -eq $position -or $null -eq $saved -or ![double]::IsFinite($position) -or ![double]::IsFinite($saved) -or
                [Math]::Abs($position-$saved) -gt .04){throw "Changed checkpoint on axis $axis."}
        }
    }
    $previous=$s;$lastGeneration=$row.Generation;$lastStart=$proof.Start;$lastLedger=$ledger
    Write-Output "PLAY_GENERATION_PASS generation=$lastGeneration target=$($v.target_pid) producer=$($proof.Producer) stop=$($s.stop_reason) applied=$($s.input_events_applied) depth=$($samples[-1].composited)"
}
Write-Output "PLAY_REOPEN_PASS sessions=$($seen.Count) world=$world same_kcd_process=true"
