#Requires -Version 7.3
# Only the interactive launcher may reuse its own completed generations.
# Old logs, reused PIDs and written arms alone never establish acceptance.
. (Join-Path $PSScriptRoot 'PlayMineComeRearm.ps1')
function Read-GameplayHudSessionEvidence([string]$Path,[long]$Maximum){
    if(-not [IO.File]::Exists($Path)){return $null}
    if((Get-Item -LiteralPath $Path).Attributes -band [IO.FileAttributes]::ReparsePoint){return $null}
    $file=[IO.FileStream]::new($Path,[IO.FileMode]::Open,[IO.FileAccess]::Read,([IO.FileShare]::ReadWrite -bor [IO.FileShare]::Delete))
    try{
        if($file.Length -lt 1 -or $file.Length -gt $Maximum){throw 'Gameplay HUD session evidence exceeds its read bound.'}
        $reader=[IO.StreamReader]::new($file,[Text.UTF8Encoding]::new($false,$true),$false)
        try{return $reader.ReadToEnd()}finally{$reader.Dispose()}
    }finally{$file.Dispose()}
}
# Keep the first actionable guest error in the terminal even after the
# client has saved normally. A malformed or unrelated report is no proof.
function Get-GameplayClientError([string]$Directory,[string]$Run,[string]$Fallback){
    try{
        $json=Read-GameplayHudSessionEvidence (Join-Path $Directory 'gameplay-session.json') 1MB
        if(!$json -or $Run -cnotmatch '^[0-9a-f]{32}$'){return $Fallback}
        $report=$json|ConvertFrom-Json -Depth 48 -ErrorAction Stop
        if($report.schema -ne 1 -or $report.kind -cne 'minecome_gameplay_session_v1' -or $report.run -cne $Run){return $Fallback}
        foreach($field in 'failure','producer_failure'){
            $prop=$report.PSObject.Properties[$field]
            if(!$prop -or $prop.Value -isnot [string]){continue}
            $reason=($prop.Value -replace '[\p{Cc}\p{Cf}]',' ').Trim()
            if($reason){return "$Fallback $($reason.Substring(0,[Math]::Min(400,$reason.Length)))"}
        }
    }catch{}
    return $Fallback
}
function Get-GameplayHudConsumedRun($Context,[string]$ToolsBin,[string]$PlayInstance,[string]$PlayBundle){
    $log=Read-GameplayHudSessionEvidence (Join-Path $ToolsBin 'ReShade.log') 64MB
    if(-not $log){return $null}
    $runs=Get-MineComePlayTransitions $log
    $evidence=Join-Path $Context.ProjectRoot 'runtime/evidence'
    $start=$Context.GameStartedUtc.ToFileTimeUtc().ToString()
    $target="$($Context.GamePid).$start"
    $reusable=[bool]($PlayInstance -and $PlayBundle)
    $ordinal=0;$latest=$null;$lastProducer=0L
    foreach($row in $runs.Values){
        $run=$row.Run
        if(!$row.Consumed -and $row.Target -cne $target){continue}
        $saved=$null
        if([IO.Directory]::Exists($evidence)){
            foreach($directory in [IO.Directory]::EnumerateDirectories($evidence,"gameplay-kcd-*-$run",[IO.SearchOption]::TopDirectoryOnly)){
                if((Get-Item -LiteralPath $directory).Attributes -band [IO.FileAttributes]::ReparsePoint){continue}
                $arm=Read-GameplayHudSessionEvidence (Join-Path $directory 'arm.ini') 4096
                if(-not $arm){continue}
                $values=[Collections.Generic.Dictionary[string,string]]::new([StringComparer]::Ordinal);$valid=$true;$header=$false
                foreach($line in ($arm -split '\r?\n')){
                    if($line -ceq ''){continue}
                    if($line -ceq '[HudStream]' -and -not $header){$header=$true;continue}
                    if($line -cnotmatch '^(Schema|Run|TargetPid|TargetStart|ProducerPid|ProducerStart|ExpiresUtcMs)=([^\r\n]+)$' -or -not $values.TryAdd($Matches[1],$Matches[2])){$valid=$false;break}
                }
                if($valid -and $header -and $values.Count -eq 7 -and $values['Schema'] -ceq '3' -and $values['Run'] -ceq $run -and
                   $values['TargetPid'] -ceq ([string]$Context.GamePid) -and $values['TargetStart'] -ceq $start){
                    if($saved){throw 'Ambiguous Play session evidence. Close this KCD2 process normally.'}
                    $saved=$directory
                }
            }
        }
        # An authenticated current-process generation without its matching
        # arm is not grounds to quit the game or to start another producer.
        if(!$saved){
            if($row.Target -ceq $target){throw 'Missing Play arm evidence. Close this KCD2 process normally.'}
            continue
        }
        $latest=$run;$ordinal++
        if(!$reusable -or $row.Trace -cne 'AGCRI' -or $row.Generation -ne $ordinal -or $ordinal -ge 64){
            $reusable=$false;continue
        }
        try{
            $proof=Get-MineComePlayHandoff $Context $saved $row $PlayInstance $PlayBundle
            if($proof.Start -le $lastProducer){throw 'Out-of-order Minecraft process.'}
            $lastProducer=$proof.Start
            $archive=Join-Path $saved 'hud-retirement'
            Assert-MineComePlayHandoffFile (Join-Path $archive 'verification.json') $proof.Verification
            Assert-MineComePlayHandoffFile (Join-Path $archive 'cleanup.ini') $proof.Cleanup
            Assert-MineComePlayHandoffFile (Join-Path $archive 'retired.ini') $proof.Retired
        }catch{$reusable=$false}
    }
    # Use only the last matching run for the normal saved-game restart.
    # An older clean session cannot authorize closing a newer active one.
    if(!$reusable){return $latest}
    return $null
}
function Assert-GameplayCourtyardDuration([int]$Seconds){
    if($Seconds -lt 54 -or $Seconds -gt 214 -or ($Seconds-54)%20 -ne 0){
        throw 'Courtyard walking requires -SmokeSeconds 54 plus zero to eight 20-second rate comparisons.'
    }
}
function Assert-GameplayHudSessionUnused($Context,[string]$ToolsBin,[string]$PlayInstance,[string]$PlayBundle){
    $consumed=Get-GameplayHudConsumedRun $Context $ToolsBin $PlayInstance $PlayBundle
    if($consumed){throw "KCD2 process $($Context.GamePid) already consumed its gameplay HUD session ($consumed). Close and restart KCD2 normally before starting another gameplay session."}
}
