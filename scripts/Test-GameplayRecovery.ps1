# Automated survival recovery across three complete Java process lifetimes.
# Standalone runs all stages. The connected Play renderer owns one HUD per
# game process. Continue each time with the same evidence and a fresh world.
[CmdletBinding(DefaultParameterSetName='Guest')]
param(
    [Parameter(Mandatory,ParameterSetName='Live')][string]$BundleDirectory,
    [Parameter(ParameterSetName='Live')][string]$ContinueFrom,
    [Parameter(ParameterSetName='Guest')][string]$ReceiverPath,
    [Parameter(Mandatory,ParameterSetName='Verify')][string]$VerifyEvidenceDirectory,
    [string]$JavaHome='C:/Program Files/Java/jdk-24'
)
. (Join-Path $PSScriptRoot 'powershell7.ps1')
if($PSVersionTable.PSVersion.Major -lt 7){
    $code=Invoke-MineComePowerShell7 -ScriptPath $PSCommandPath -BoundParameters $PSBoundParameters
    if($code -ne 0){throw "Recovery check failed with exit code $code"}
    return
}
$ErrorActionPreference='Stop';Set-StrictMode -Version Latest
. (Join-Path $PSScriptRoot 'GameplayRecoveryEvidence.ps1')
. (Join-Path $PSScriptRoot 'HudGroundMovement.ps1')
$root=Split-Path -Parent $PSScriptRoot
$verifyOnly=$PSCmdlet.ParameterSetName -ceq 'Verify'
$connected=$PSCmdlet.ParameterSetName -ceq 'Live'
$kind='minecome_survival_recovery_v1'
$stages=@('leave','recover','verify')
$priorCount=0
if($verifyOnly -or $ContinueFrom){
    $folder=if($verifyOnly){$VerifyEvidenceDirectory}else{$ContinueFrom}
    $directory=Resolve-HudMovementEvidencePath (Resolve-Path -LiteralPath $folder).Path $root
    if((Split-Path $directory -Leaf) -cnotmatch '^gameplay-recovery-[0-9]{8}-[0-9]{6}-[a-f0-9]{32}$'){
        throw 'Expected an isolated recovery directory.'
    }
    $prior=Get-Content -LiteralPath (Join-Path $directory 'verification.json') -Raw|ConvertFrom-Json
    $priorCount=@($prior.launches).Count
    if($prior.kind -cne $kind -or $prior.connected -isnot [bool] -or $priorCount -notin 1,2,3 -or
       ($prior.launches.stage -join '|') -cne (($stages|Select-Object -First $priorCount) -join '|')){
        throw 'Missing or unordered recovery evidence.'
    }
    if($verifyOnly){
        if($prior.result -cne 'passed' -or $priorCount -ne 3){throw 'Expected a complete recovery receipt.'}
    }elseif(!$prior.connected -or $priorCount -eq 3 -or $prior.result -cnotin 'waiting_for_restart','failed'){
        throw 'Expected a connected recovery check awaiting a fresh test game.'
    }
    $connected=$prior.connected
}else{
    $run=[guid]::NewGuid().ToString('N')
    $directory=Join-Path $root ('runtime/evidence/gameplay-recovery-'+[DateTime]::UtcNow.ToString('yyyyMMdd-HHmmss')+'-'+$run)
    if(Test-Path -LiteralPath $directory){throw 'Recovery check requires a new disposable directory.'}
    [void][IO.Directory]::CreateDirectory($directory)
    if(!$connected){
        $patch=Join-Path $directory 'ground-patch.json'
        New-HudGroundMovementPatch $run -WideWalking|ConvertTo-Json -Depth 12 -Compress|Set-Content -LiteralPath $patch -Encoding utf8NoBOM
    }
}
$instance=Resolve-MineComeRecoveryInstance (Join-Path $directory 'instance')
$processes=[Collections.Generic.HashSet[string]]::new([StringComparer]::Ordinal)
$launches=[Collections.Generic.List[object]]::new()
$first=$null;$passed=$false;$failure=$null
$previousTerrain=$null
try{
    foreach($stage in $stages){
        $replay=$launches.Count -lt $priorCount
        if($replay){
            $record=$prior.launches[$launches.Count]
            $saved=Resolve-HudMovementEvidencePath $record.directory $root
        }else{
            $options=@{JavaHome=$JavaHome;InstanceDirectory=$instance;WorldBlocks=$true;Combat=$true;Explore=$true;RecoveryStage=$stage}
            if($connected){
                $saved=$null
                & (Join-Path $PSScriptRoot 'Start-GameplaySession.ps1') @options -RespawnCheck -HideNativeVitals -Scenery -BundleDirectory $BundleDirectory | ForEach-Object {
                    if($_ -is [string] -and $_.StartsWith('GAMEPLAY_SESSION_SAVED evidence=')){$saved=$_.Substring('GAMEPLAY_SESSION_SAVED evidence='.Length)}
                    Write-Host $_
                }
                if(!$saved){throw "No connected save at $stage."}
            }else{
                if($ReceiverPath){$options.ReceiverPath=$ReceiverPath}
                $saved=Join-Path $directory $stage
                & (Join-Path $PSScriptRoot 'Start-GameplayGuest.ps1') @options -EvidenceDirectory $saved -FixturePhase respawn -GroundPatchFile $patch | Out-Host
            }
        }
        $file=Join-Path $saved 'gameplay-session.json'
        $hash=(Get-FileHash -LiteralPath $file).Hash
        $s=Get-Content -LiteralPath $file -Raw|ConvertFrom-Json -Depth 40
        $v=Get-Content -LiteralPath (Join-Path $saved 'verification.json') -Raw|ConvertFrom-Json
        if($v.result -cne 'passed' -or !$v.normal_client_exit -or $v.run -cne $s.run -or $v.instance -ine $instance -or
           ($replay -and ($hash -cne $record.session_sha256 -or $record.run -cne $s.run)) -or
           ($launches.Count -and $s.run -cin $launches.run)){throw "Process/save identity or session hash differs at $stage."}
        Assert-MineComeRecoveryStage -Session $s -Stage $stage -Connected:$connected
        $f=$s.fixture;$m=$s.movement;$state=$f.final_state
        if(!$first){$first=$s}
        if($first.world_id -cne $s.world_id -or $first.fixture.drop_id -cne $f.drop_id -or
           $first.fixture.final_state.player_id -cne $state.player_id -or $first.movement.patch_sha256 -cne $m.patch_sha256 -or
           $first.movement.patch_run -cne $m.patch_run){
            throw "Different player, item entity or captured world at $stage."
        }
        foreach($axis in 'x','y','z'){
            if($state.last_death.$axis -ne [math]::Floor($first.fixture.death_position.$axis) -or
               $f.table.$axis -ne $first.fixture.table.$axis){throw "Changed death or construction coordinates at $stage."}
        }
        $images=switch($stage){'leave'{'dead'} 'recover'{'dead|respawned'} 'verify'{'resumed'}}
        if(($f.images.stage -join '|') -cne $images){throw "Missing HUD snapshots at $stage."}
        foreach($image in $f.images){
            $screen=if($image.stage -ceq 'dead'){'DeathScreen'}else{'none'}
            if($image.file -cne ('respawn-'+$image.stage+'.png') -or $image.metadata.world_id -cne $s.world_id -or
               $image.metadata.respawn_fixture_stage -cne $image.stage -or $image.metadata.screen_kind -cne $screen -or
               $image.metadata.frame_format -ne 2 -or $image.hud_pixels -lt 1000 -or
               (Get-FileHash -LiteralPath (Join-Path $saved $image.file)).Hash.ToLowerInvariant() -cne $image.sha256){
                throw "Recovery image or metadata differs at $stage."
            }
        }
        $death=$state.last_death
        $answer=if($stage -ceq 'leave'){'No death recorded.'}else{"Last death at $($death.x) $($death.y) $($death.z)."}
        $chat=@(Select-String -LiteralPath (Join-Path $saved 'client.log') -SimpleMatch -CaseSensitive -Pattern "[CHAT] $answer")
        # Pinned ChatHud.logChatMessage escapes a line break as the two
        # characters '\n'. Only archived runs may have the old inline hint.
        $hints=@($chat|Where-Object {$_.Line.EndsWith('\nUse /minecome death track for directions.') -or
                                     ($replay -and $_.Line.EndsWith('  /minecome death track'))})
        $routes=@($chat|Where-Object {$_.Line.EndsWith('\nTracking. Use /minecome untrack to stop.') -or
                                      ($replay -and $_.Line.EndsWith(' Tracking. Use /minecome untrack to stop.'))})
        if($chat.Count-$hints.Count -ne 1 -or $hints.Count -ne [int]($stage -ceq 'recover') -or $routes.Count -ne $hints.Count){
            throw "Expected one server chat answer '$answer' and a hint only on respawn at $stage."
        }
        $nativeTerrain=$null
        if($connected){
            # Require both sides of the input handoff. A visible death HUD
            # can still be waiting indefinitely for a world-only arming gate.
            $armed=0;$uploaded=0;$composited=0
            foreach($line in [IO.File]::ReadLines((Join-Path $saved 'native-hud.log'))){
                if($line -cnotmatch '\[MineComeHudInput\] (\{.*\})$' -or !$line.Contains($s.run)){continue}
                $record=$Matches[1]|ConvertFrom-Json
                if($record.run -cne $s.run){continue}
                switch -CaseSensitive ($record.event){
                    'input_armed' {if($record.host_state -eq 1 -and $record.guest_state -eq 1){$armed++}}
                    'final_counters' {$uploaded=$record.uploaded}
                    'host_depth' {$composited=[Math]::Max([long]$composited,[long]$record.composited)}
                }
            }
            if($armed -ne 1 -or $uploaded -lt 1 -or $composited -lt 1){
                throw "Missing native input or rendering at $Stage (armed=$armed, uploaded=$uploaded, composited=$composited)."
            }
            $hostProof=Get-Content -LiteralPath (Join-Path $saved 'host-movement.json') -Raw|ConvertFrom-Json -Depth 40
            $nativeTerrain=$hostProof.Terrain
            $terminal=$hostProof.Terminal
            if($v.kind -cne 'minecome_gameplay_kcd_session_v1' -or !$v.respawn_check -or $v.recovery_stage -cne $stage -or
               !$processes.Add("$($v.target_pid)/$($v.target_start_filetime)") -or
               $terminal.run -cne $s.run -or $terminal.result -cne 'explicit_stop' -or $terminal.applied_seq -lt 1 -or
               $hostProof.Failure -or !$hostProof.ResourcesClosed -or !$terminal.body_restore_dispatched -or
               $terminal.body_hidden -or ($terminal.camera_override_changed -and !$terminal.camera_restored)){
                throw "Native recovery did not close the same KCD2 world cleanly at $stage."
            }
            if($stage -cne 'verify'){
                $ack=Get-Content -LiteralPath (Join-Path $saved 'respawn-ack.json') -Raw|ConvertFrom-Json
                $expected=if($stage -ceq 'recover'){'respawn'}else{'dead'}
                if($ack.run -cne $s.run -or $ack.world_id -cne $s.world_id -or $ack.respawn_epoch -ne 1 -or
                   $ack.target_pid -ne $v.target_pid -or $ack.target_start_filetime -cne $v.target_start_filetime -or
                   $ack.patch_run -cne $m.patch_run -or $ack.patch_sha256 -cne $m.patch_sha256 -or $ack.lifecycle -cne $expected){
                    throw "Native death transition did not match this process and save at $stage."
                }
            }
        }elseif($v.kind -cne 'minecome_gameplay_guest_session_v1' -or $v.kcd_connected -or
                (Get-FileHash -LiteralPath (Join-Path $directory 'ground-patch.json')).Hash.ToLowerInvariant() -cne $m.patch_sha256){
            throw 'Standalone world or terrain proof differs.'
        }
        $ready=Get-Content -LiteralPath (Join-Path $saved 'gameplay-movement-ready.json') -Raw|ConvertFrom-Json -Depth 40
        Assert-MineComeRecoveryTerrain -Session $s -Ready $ready -Previous $previousTerrain -Native $nativeTerrain
        $previousTerrain=$m
        $launches.Add([ordered]@{stage=$stage;directory=$saved;run=$s.run;session_sha256=$hash;world_id=$s.world_id;drop_id=$f.drop_id;inventory=$state.diamond_count;pickups=$state.diamond_pickups})
        Write-Host "RECOVERY_STAGE_PASS $stage world=$($s.world_id) pickups=$($state.diamond_pickups)"
        if($connected -and !$replay){break}
    }
    $passed=$true
}catch{$failure=$_.Exception.Message;throw}
finally{
    $needsRestart=$passed -and $launches.Count -lt 3
    if(!$verifyOnly -and (!$ContinueFrom -or $launches.Count -gt $priorCount)){
        [ordered]@{schema=1;kind=$kind;result=$(if($needsRestart){'waiting_for_restart'}elseif($passed){'passed'}else{'failed'});failure=$failure;connected=$connected;
          scripted_input=$true;physical_input_verified=$false;launches=$launches.ToArray()}|
          ConvertTo-Json -Depth 10|Set-Content -LiteralPath (Join-Path $directory 'verification.json') -Encoding utf8NoBOM
    }
}
if($needsRestart){Write-Output "GAMEPLAY_RECOVERY_RESTART_REQUIRED ContinueFrom=$directory"}
else{Write-Output "GAMEPLAY_RECOVERY_PASS connected=$connected evidence=$directory"}
