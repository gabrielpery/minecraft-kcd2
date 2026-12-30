#Requires -Version 7.3
# Play keeps only the KCD2 world and its renderer. Every new Minecraft client
# needs a different process, run, mapping, activation file and input channel.
. (Join-Path $PSScriptRoot 'HudRepeatSession.ps1')
. (Join-Path $PSScriptRoot 'GameplayReplayEvidence.ps1')

# Only accept the lifecycle emitted by this Play build. Collect receipts in
# log order so a later failure cannot be hidden by an earlier successful run.
function Get-MineComePlayTransitions([string]$Text) {
    $runs=[ordered]@{}
    foreach($match in [regex]::Matches($Text,'\[MineComeHudInput\] (\{[^\r\n]*\})\r?\n')){
        $json=$match.Groups[1].Value
        if($json.Length -gt 4096 -or $json -cnotmatch '"event"\s*:\s*"(arm|play_generation|renderer|session_end|rearm)"'){continue}
        try{$r=$json|ConvertFrom-Json -AsHashtable -Depth 5 -ErrorAction Stop}catch{continue}
        if($r -isnot [Collections.IDictionary] -or $r['schema'] -ne 1 -or $r['run'] -isnot [string] -or
            $r['run'] -cnotmatch '\A[a-f0-9]{32}\z' -or $r['event'] -isnot [string]){continue}
        $id=$r['run']
        if(!$runs.Contains($id)){
            $runs[$id]=[pscustomobject]@{Run=$id;Trace='';Consumed=$false;Generation=0;Target='';Invalid=$false}
        }
        $row=$runs[$id];$result=$r['result']
        switch -CaseSensitive ($r['event']) {
            'arm' {
                if($result -ceq 'accepted'){$row.Consumed=$true;$row.Trace+='A'}else{$row.Invalid=$true}
            }
            'play_generation' {
                if($result -is [string] -and $result -cmatch '\A([1-9][0-9]?)\.([1-9][0-9]{0,9}\.[1-9][0-9]{0,18})\z' -and !$row.Generation){
                    $row.Generation=[int]$Matches[1];$row.Target=$Matches[2];$row.Trace+='G'
                }else{$row.Invalid=$true}
            }
            'session_end' {
                $row.Consumed=$true
                if($result -ceq 'closed'){$row.Trace+='C'}else{$row.Invalid=$true}
            }
            'rearm' {
                if($result -ceq 'retiring'){$row.Trace+='R'}
                elseif($result -ceq 'idle'){$row.Trace+='I'}
                else{$row.Invalid=$true}
            }
            default {$row.Invalid=$true}
        }
        if($row.Trace.Length -gt 5){$row.Invalid=$true;$row.Trace=''}
    }
    return $runs
}
function Get-MineComePlayHandoff($Context,[string]$Directory,$Row,[string]$Instance,[string]$Bundle) {
    $run=$Row.Run
    $start=$Context.GameStartedUtc.ToFileTimeUtc().ToString()
    if($Row.Invalid -or !$Row.Consumed -or $Row.Generation -lt 1 -or $Row.Generation -gt 64 -or
       $Row.Target -cne "$($Context.GamePid).$start" -or $run -cnotmatch '\A[a-f0-9]{32}\z'){
        throw 'The native Play generation is missing or belongs to a different KCD2 process.'
    }
    $expected=Join-Path $Context.ProjectRoot 'runtime/evidence'
    if([IO.Path]::GetDirectoryName($Directory) -ine $expected -or [IO.Path]::GetFileName($Directory) -cnotmatch "\Agameplay-kcd-[0-9]{8}-[0-9]{6}-$run\z"){
        throw 'Play save evidence is outside this session.'
    }
    $bytes=Read-HudRepeatBytes (Join-Path $Directory 'verification.json') 65536
    $v=ConvertFrom-HudRepeatJson $bytes
    $play=ConvertFrom-HudRepeatJson (Read-HudRepeatBytes (Join-Path $Directory 'play-launch.json') 8192)
    $level=ConvertFrom-HudRepeatJson (Read-HudRepeatBytes (Join-Path $Instance 'minecome-play-world.json') 4096)
    if(!(Test-MineComePlaySavedProcess $v $play $Context $run $Instance) -or $v.smoke_seconds -ne 0 -or
       $play.activation -cnotin 'sequential','parallel' -or $play.bundle -ine $Bundle -or
       $level.kind -cne 'minecome_play_world_v1' -or $level.schema -ne 1 -or $level.level -cne $play.level){
        throw 'The previous launch does not match this Play world and HUD.'
    }
    $saved=ConvertFrom-HudRepeatJson (Read-HudRepeatBytes (Join-Path $Instance 'saves/MineCome-Gameplay/minecome-world.json') 4096)
    $guest=ConvertFrom-HudRepeatJson (Read-HudRepeatBytes (Join-Path $Directory 'gameplay-session.json'))
    if($saved.kind -cne 'minecome_gameplay_world_v1' -or $saved.schema -ne 1 -or $saved.save -cne 'MineCome-Gameplay' -or
       $saved.world_id -cnotmatch '\A[a-f0-9]{8}-(?:[a-f0-9]{4}-){3}[a-f0-9]{12}\z' -or
       $guest.run -cne $run -or $guest.world_id -cne $saved.world_id){throw 'Play world identity changed after saving.'}
    $armBytes=Read-HudRepeatBytes (Join-Path $Directory 'arm.ini') 4096
    $arm=[Text.Encoding]::ASCII.GetString($armBytes)
    if($arm -cnotmatch "\A\[HudStream\]\nSchema=3\nRun=$run\nTargetPid=$($Context.GamePid)\nTargetStart=$start\nProducerPid=([1-9][0-9]{0,9})\nProducerStart=([1-9][0-9]{0,18})\nExpiresUtcMs=[1-9][0-9]{0,18}\n\z"){
        throw 'Play arm identity differs from the native generation.'
    }
    $producer=[int]$Matches[1];$producerStart=[long]$Matches[2]
    if($producer -eq $Context.GamePid -or $producerStart -le [long]$start){throw 'Invalid Play producer.'}
    $fields=[ordered]@{Schema=1;RunId=$run;ArmSha256=(Get-HudRepeatHash $armBytes);TargetPid=$Context.GamePid;TargetStartFileTime=$start;
        ProducerPid=$producer;ProducerStartFileTime=$producerStart;VerificationSha256=(Get-HudRepeatHash $bytes)}
    $cleanup=[ordered]@{}+$fields+[ordered]@{Verified=1;AimedCleanup=1;MovementRestored=1;GuestCleanup=1}
    $state=if($Row.Generation -lt 64){'idle'}else{'exhausted'}
    $ack=[ordered]@{}+$fields+[ordered]@{Generation=$Row.Generation;State=$state}
    return [pscustomobject]@{Verification=$bytes;Producer=$producer;Start=$producerStart;State=$state;
        Cleanup=[byte[]](ConvertTo-HudRepeatIni MineComeRearmCleanup $cleanup)
        Retired=[byte[]](ConvertTo-HudRepeatIni MineComeRearmRetired $ack)}
}
function Assert-MineComePlayHandoffFile([string]$Path,[byte[]]$Expected){
    if(![Linq.Enumerable]::SequenceEqual[byte]((Read-HudRepeatBytes $Path $Expected.Length),$Expected)){
        throw "Play retirement differs from the verified session at $Path."
    }
}
# Called once by the Play launcher, with its mutex still held. A failed or
# interrupted handoff never converts an otherwise valid save into a failure.
function Complete-MineComePlayHandoff($Context,[string]$Directory,[string]$Run,[string]$Instance,[string]$Bundle) {
    $events=Get-MineComePlayTransitions ([Text.UTF8Encoding]::new($false,$true).GetString((Read-HudRepeatBytes (Join-Path $Directory 'native-hud.log') 8MB)))
    if(!$events.Contains($Run) -or $events[$Run].Trace -cne 'AGCR'){throw 'The HUD did not confirm a normal Play stop.'}
    $row=$events[$Run]
    $targetStart=$Context.GameStartedUtc.ToFileTimeUtc().ToString()
    Assert-MineComePlayRetirement -Directory $Directory -Run $Run -TargetPid $Context.GamePid -TargetStart $targetStart
    $proof=Get-MineComePlayHandoff $Context $Directory $row $Instance $Bundle
    if(!(Test-MineComePlayProcessGone $proof.Producer $proof.Start)){throw 'The previous Minecraft producer is still running.'}
    $installation=Get-MineComeGameplayInstallation -BundleDirectory $Bundle -RequireUnarmed -Chat
    if($installation.ToolsExe -ine $Context.GamePath){throw 'The installed HUD belongs to another game.'}
    Assert-MineComeProbeContext $Context
    $config=Join-Path $installation.ToolsBin $installation.Profile.arm_config_relative_path
    $prefix=$config+'.'+$Run+'.'
    $archive=Join-Path $Directory 'hud-retirement'
    $null=Assert-HudRepeatPath $archive
    if(Test-Path -LiteralPath $archive){throw 'Play retirement archive already exists.'}
    $files=[ordered]@{'verification.json'=$proof.Verification;'cleanup.ini'=$proof.Cleanup;'retired.ini'=$proof.Retired}
    foreach($name in @($files.Keys)+@('retired.ini.tmp')){
        if(Test-Path -LiteralPath ($prefix+$name)){throw 'Existing Play retirement file preserved.'}
    }
    # Publish the digest target first. Creation of cleanup.ini is the signal.
    Write-HudRepeatNewFile ($prefix+'verification.json') $proof.Verification
    Write-HudRepeatNewFile ($prefix+'cleanup.ini') $proof.Cleanup
    $until=[Environment]::TickCount64+5000
    while(![IO.File]::Exists($prefix+'retired.ini')){
        if([Environment]::TickCount64 -ge $until -or (Test-MineComePlayProcessGone $Context.GamePid ([long]$targetStart))){
            throw 'The KCD2 renderer did not confirm the final control and frame release.'
        }
        Start-Sleep -Milliseconds 25
    }
    Assert-MineComeProbeContext $Context
    foreach($name in $files.Keys){Assert-MineComePlayHandoffFile ($prefix+$name) $files[$name]}
    [void][IO.Directory]::CreateDirectory($archive)
    # Archive the acknowledgement last. Never replace an existing file or
    # consume evidence from another generation, even if a shutdown raced us.
    foreach($name in $files.Keys){
        Assert-MineComePlayHandoffFile ($prefix+$name) $files[$name]
        [IO.File]::Move(($prefix+$name),(Join-Path $archive $name),$false)
    }
    return $proof.State -ceq 'idle'
}
