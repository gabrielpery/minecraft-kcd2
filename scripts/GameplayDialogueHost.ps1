#Requires -Version 7.3
# One worker, one run, one outstanding dialogue command. A key tap can ask
# for native interaction. Only the Lua actor and collision checks can start it.
# Display names stay local. Read the profile language from this launch, not
# the Windows locale or the voice pack. Inspected on KCD2Mod 1.5.5:
# Localization/<language>_xml.pak, text_ui_soul.xml (key, source, translation).
# Do this once before starting the hot worker. Missing labels still allow Talk.
function Read-GameplayDialogueNames([string]$GameRoot,[string]$GameLog){
    try{
        $log=[IO.File]::Open($GameLog,'Open','Read',([IO.FileShare]::ReadWrite -bor [IO.FileShare]::Delete))
        try{
            $chunk=[byte[]]::new([int][Math]::Min(1048576L,$log.Length))
            $log.ReadExactly($chunk,0,$chunk.Length)
        }finally{$log.Dispose()}
        $head=[Text.Encoding]::UTF8.GetString($chunk)
        if($head -cnotmatch "(?m)^\[Localization\] - language from profile: '([a-zA-Z]{2,24})'\r?$"){return}
        $pack=[IO.Path]::Combine($GameRoot,'Localization',$Matches[1]+'_xml.pak')
        if(![IO.File]::Exists($pack) -or [IO.FileInfo]::new($pack).Length -gt 32MB){return}
        $archive=[IO.Compression.ZipFile]::OpenRead($pack)
        try{
            $entry=$archive.GetEntry('text_ui_soul.xml')
            if(!$entry -or $entry.Length -gt 2MB){return}
            $settings=[Xml.XmlReaderSettings]::new()
            $settings.DtdProcessing=[Xml.DtdProcessing]::Prohibit;$settings.XmlResolver=$null
            $settings.MaxCharactersInDocument=2097152;$settings.CloseInput=$true
            $reader=[Xml.XmlReader]::Create($entry.Open(),$settings)
            try{$table=[Xml.Linq.XDocument]::Load($reader).Root}finally{$reader.Dispose()}
        }finally{$archive.Dispose()}
        if($table.Name.LocalName -cne 'Table'){return}
        $names=[Collections.Generic.Dictionary[string,string]]::new([StringComparer]::Ordinal)
        foreach($row in $table.Elements('Row')){
            $cells=@($row.Elements('Cell'))
            if($cells.Count -ne 3){continue}
            $key=$cells[0].Value;$label=$cells[2].Value.Trim()
            if($key -cmatch '\A[a-zA-Z0-9_-]{1,128}\z' -and $label.Length -ge 1 -and $label.Length -le 64 -and
                    $label -cnotmatch '[<>\p{Cc}\p{Cf}\p{Cs}\p{Zl}\p{Zp}\u00a7]'){
                $names[$key]=$label
            }
        }
        return $names
    }catch{return}
}

function New-GameplayDialogueState([string]$Run){
    if($Run -cnotmatch '\A[a-f0-9]{32}\z'){throw 'Invalid conversation owner.'}
    $state=@{Run=$Run;Phase='play';Token=0;BlockViews=$false;Waiting=$false;Entered=$false;ArmedAt=0.0;SentAt=0.0
        NextAt=0.0;Flushed=$false;ViewBaseline=0L;Closing=$false;ReadyBaseline=0L;ReadyAt=0.0
        Summary=[pscustomobject]@{Requests=0;Accepted=0;Conversations=0;Closed=0;Resumed=0;Denied=0;Reason='';Last='play';EventsClosed=$false;MaxHeartbeatMs=0;SlowHeartbeats=0}}
    try{
        foreach($name in 'ask','hold','ready','available'){
            $mode=if($name -ceq 'ask'){[Threading.EventResetMode]::AutoReset}else{[Threading.EventResetMode]::ManualReset}
            $created=$false
            $handle=[Threading.EventWaitHandle]::new($false,$mode,"Local\MineComeDialogue_$($Run)_$name",[ref]$created)
            if(!$created){$handle.Dispose();throw 'Conversation event already owned.'}
            $state[$name]=$handle
        }
        return $state
    }catch{
        foreach($name in 'ask','hold','ready','available'){if($state[$name]){$state[$name].Dispose()}}
        throw
    }
}
function Close-GameplayDialogueState($State){
    if(!$State -or $State.Summary.EventsClosed){return}
    $State.Closing=$true
    foreach($name in 'ask','hold','ready','available'){$State[$name].Dispose()}
    $State.Summary.EventsClosed=$true
}
function Complete-GameplayDialogueRequest($State,[string]$Outcome,[string]$Reason,[double]$At,[long]$Views){
    if($Outcome -ceq 'closed'){
        if(!$State.Entered){throw 'Unconfirmed native conversation exit.'}
        $State.Summary.Closed++
    }else{
        if($State.Entered){throw 'Native conversation lost its owner.'}
        $State.Summary.Denied++
    }
    $State.Summary.Reason=$Reason;$State.Summary.Last=$Outcome
    # Give the resumed guest a fresh camera before controls or layers return.
    $State.BlockViews=$false;$State.ViewBaseline=$Views;$State.Phase='view';$State.NextAt=$At+1200
}
# Entering a native shop loads several Flash movies on the game thread.
# Only a confirmed, detached conversation gets this transport budget. Lua
# already requires the same standing pose for the entire hold. Never repeat
# the command or give views, world edits or combat actions extra lifetime.
function Test-GameplayDialogueHeartbeat($State,[string]$Command){
    if(!$State.Entered -or !$State.BlockViews -or $State.Closing -or
       $State.Phase -cnotin 'active','restoring' -or !$State.Hold.WaitOne(0) -or !$State.Ready.WaitOne(0)){return $false}
    $calls=[regex]::Matches($Command,"MineCome\.Gameplay([A-Za-z0-9_]+)\('([a-f0-9]{32})'")
    if(!$calls.Count -or $calls.Count -ne [regex]::Count($Command,'MineCome\.Gameplay')){return $false}
    foreach($call in $calls){
        if($call.Groups[2].Value -cne $State.Run -or
           $call.Groups[1].Value -cnotin 'MovementPose','MovementCheck','CombatSample','DialoguePoll'){return $false}
        if($call.Groups[1].Value -ceq 'DialoguePoll' -and !$Command.Contains("MineCome.GameplayDialoguePoll('$($State.Run)',$($State.Token))")){return $false}
    }
    return $true
}
function Receive-GameplayDialogueReply($State,[string]$Text,[double]$At,[long]$Views){
    if($State.Closing){return}
    foreach($m in [regex]::Matches($Text,'(?m)^\[MineComeGameplayDialogue\] run=([0-9a-f]{32}) token=([0-9]{1,8}) state=([a-z]+) reason=([A-Za-z0-9_]{1,120})\r?$')){
        if($m.Groups[1].Value -cne $State.Run){continue}
        if(!$State.Waiting -or $m.Groups[2].Value -cne [string]$State.Token){throw 'Unexpected conversation response.'}
        $State.Waiting=$false
        $result=$m.Groups[3].Value;$why=$m.Groups[4].Value
        $State.Summary.Reason=$why;$State.Summary.Last=$result
        if($result -ceq 'failed'){throw "Native conversation stopped safely ($why)."}
        if($result -cin 'denied','closed'){
            Complete-GameplayDialogueRequest $State $result $why $At $Views
            continue
        }
        if($result -cnotin 'pending','active','restoring' -or ($State.Entered -and $result -ceq 'pending')){
            throw 'Invalid conversation transition.'
        }
        if($why -ceq 'requested'){$State.Summary.Accepted++}
        if($result -ceq 'active' -and !$State.Entered){$State.Entered=$true;$State.Summary.Conversations++}
        $State.Phase=$result
        $State.NextAt=$At+$(if($result -ceq 'active'){150}else{55})
    }
}
function Get-GameplayDialogueCommand($State,[double]$At,[long]$Views,[long]$Poses,[bool]$PendingView,$Pose){
    $run=$State.Run
    if($State.Phase -ceq 'play'){
        # Caller has consumed the one-shot event. A stale ready bit cannot
        # release input on a later request.
        if(!$State.Available.WaitOne(0) -or $State.Ready.WaitOne(0) -or !$Poses -or !$Views){return}
        if($State.Token -ge 10000000){throw 'Conversation token space exhausted.'}
        $State.Token++;$State.Summary.Requests++;$State.Entered=$false;$State.ArmedAt=$At
        $State.ReadyAt=0.0;$State.Phase='pause';$State.BlockViews=$true
        if(!$State.Hold.Set()){throw 'Cannot request native input ownership.'}
        return
    }
    if($State.Phase -ceq 'view'){
        if($Views -le $State.ViewBaseline){
            if($At -gt $State.NextAt){throw 'Missing fresh gameplay view after conversation.'}
            return
        }
        if(!$State.Hold.Reset()){throw 'Cannot release native input ownership.'}
        $State.Phase='resume';$State.NextAt=$At+1200
        return
    }
    if($State.Phase -ceq 'resume'){
        if($State.Ready.WaitOne(0)){
            if($At -gt $State.NextAt){throw 'Conversation handoff did not release.'}
            return
        }
        $null=$State.Ask.WaitOne(0)
        $State.Phase='play';$State.Summary.Resumed++
        return
    }
    if($State.Waiting){
        if($At-$State.SentAt -gt 1500){throw 'Native conversation acknowledgement expired.'}
        if(!$State.Flushed -and $At-$State.SentAt -ge 75){
            $State.Flushed=$true
            return "System.LogAlways('[MineComeDialogueFlush] $run')"
        }
        return
    }
    if($State.Phase -ceq 'pause'){
        if($At-$State.ArmedAt -gt 1500){
            Complete-GameplayDialogueRequest $State denied input_not_released $At $Views
            return
        }
        if($PendingView -or !$State.Ready.WaitOne(0) -or !$State.Available.WaitOne(0)){return}
        if(!$State.ReadyAt){$State.ReadyAt=$At;$State.ReadyBaseline=$Poses;return}
        if($Poses -le $State.ReadyBaseline -or !$Pose){return}
        if(!(Test-GameplayContinuousPose $Pose) -or $Pose.PSObject.Properties['flying'] -or
           $Pose.perspective_request -ne 0 -or [math]::Abs($Pose.eyeHeight-1.62) -ge .0001){
            Complete-GameplayDialogueRequest $State denied stance_unavailable $At $Views
            return
        }
        $operation='Request'
    }else{
        if($At -lt $State.NextAt){return}
        $operation='Poll'
    }
    $State.SentAt=$At;$State.Waiting=$true;$State.Flushed=$false
    "MineCome.GameplayDialogue$operation('$run',$($State.Token))"
}
