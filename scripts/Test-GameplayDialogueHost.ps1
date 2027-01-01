#Requires -Version 7.3
$ErrorActionPreference='Stop';Set-StrictMode -Version Latest
. (Join-Path $PSScriptRoot 'GameplayMovementHost.ps1')
function Require([bool]$Ok,[string]$Why){if(!$Ok){throw $Why}}
function Refuses([scriptblock]$Action){try{& $Action|Out-Null}catch{return};throw 'Unsafe dialogue transition accepted.'}
function Test-DialogueNames {
    $root=[IO.Directory]::CreateTempSubdirectory('minecome-talk-names-').FullName
    $log=Join-Path $root 'kcd.log'
    $pack=Join-Path $root 'Localization/demo_xml.pak'
    try{
        [void][IO.Directory]::CreateDirectory((Join-Path $root 'Localization'))
        $xml='<Table><Row><Cell>person-1</Cell><Cell>Test</Cell><Cell>Kovář</Cell></Row>' +
             '<Row><Cell>bad</Cell><Cell>ign</Cell><Cell>&#167;c</Cell></Row>' +
             '<Row><Cell>multi</Cell><Cell>ign</Cell><Cell>a&#10;b</Cell></Row></Table>'
        foreach($body in $xml,('<!DOCTYPE Table [<!ENTITY a "bad">]>'+$xml)){
            $zip=[IO.Compression.ZipFile]::Open($pack,'Create')
            try{
                $writer=[IO.StreamWriter]::new($zip.CreateEntry('text_ui_soul.xml').Open())
                try{$writer.Write($body)}finally{$writer.Dispose()}
            }finally{$zip.Dispose()}
            [IO.File]::WriteAllText($log,"[Localization] - language from profile: 'demo'")
            $names=Read-GameplayDialogueNames $root $log
            if($body -ceq $xml){
                Require ($names.Count -eq 1 -and $names['person-1'] -ceq 'Kovář' -and !$names.ContainsKey('Person-1')) 'Unsafe localization lookup.'
            }else{Require ($null -eq $names) 'Accepted document type.'}
            [IO.File]::Delete($pack)
        }
        Require ($null -eq (Read-GameplayDialogueNames $root $log)) 'Missing language pack did not fall back.'
    }finally{
        if([IO.Path]::GetFileName($root).StartsWith('minecome-talk-names-') -and
           [IO.Path]::GetDirectoryName($root) -eq [IO.Path]::TrimEndingDirectorySeparator([IO.Path]::GetTempPath())){
            Remove-Item -LiteralPath $root -Recurse -Force
        }
    }
}
Test-DialogueNames
$run=[guid]::NewGuid().ToString('N')
$s=New-GameplayDialogueState $run
$ground=[pscustomobject]@{perspective_request=0;eyeHeight=1.62;gliding=$false}
function Tick([double]$at,[long]$views=10,[long]$poses=15,[bool]$pending=$false,$pose=$ground){
    Get-GameplayDialogueCommand $s $at $views $poses $pending $pose
}
function Reply([string]$result,[string]$reason,[double]$at,[string]$owner=$run,[int]$serial=$s.Token){
    $text="[MineComeGameplayDialogue] run=$owner token=$serial state=$result reason=$reason"
    Receive-GameplayDialogueReply $s $text $at 10
}
try{
    Refuses {New-GameplayDialogueState ($run+"x")}
    Refuses {New-GameplayDialogueState $run}
    $null=Tick 1
    Require (!$s.BlockViews -and !$s.Hold.WaitOne(0)) 'Unavailable native peer paused gameplay.'
    $null=$s.Available.Set();$null=$s.Ready.Set();$null=Tick 2
    Require (!$s.Token) 'A stale grant authorized dialogue.'
    $null=$s.Ready.Reset();$null=Tick 3
    Require ($s.BlockViews -and $s.Hold.WaitOne(0)) 'Did not pause views.'
    Require (!(Tick 50)) 'Request sent without input ACK.'
    $null=$s.Ready.Set()
    Require (!(Tick 55 10 15 $true) -and !(Tick 65) -and !(Tick 75)) 'Pending view or missing fresh pose accepted.'
    Require ((Tick 100 10 16) -ceq "MineCome.GameplayDialogueRequest('$run',1)") 'Request differs.'
    Require (!(Tick 130) -and (Tick 200) -like '*DialogueFlush*' -and !(Tick 300)) 'An unconfirmed conversation replayed.'
    Reply pending requested 310 ('b'*32)
    Require $s.Waiting 'Foreign response consumed.'
    Refuses {Reply pending requested 310 $run 2}
    Reply pending requested 310
    Refuses {Reply pending requested 312}
    Require (!(Tick 325) -and (Tick 382) -ceq "MineCome.GameplayDialoguePoll('$run',1)") 'Native polling cadence.'
    Reply active in_dialogue 390
    Require ($s.BlockViews -and $s.Summary.Conversations -eq 1) 'Native entry unconfirmed.'
    $probe="#MineCome.GameplayMovementCheck('$run',MineCome.GameplayMovementPose('$run',18,1234,10,0,0));MineCome.GameplayDialoguePoll('$run',1)"
    Require (Test-GameplayDialogueHeartbeat $s $probe) 'Detached stationary pose rejected.'
    Require (Test-GameplayDialogueHeartbeat $s "local ok,why=MineCome.GameplayCombatSample('$run',14)") 'Detached status rejected.'
    foreach($bad in @($probe.Replace($run,('b'*32)),$probe.Replace("Poll('$run',1)","Poll('$run',2)"),
        "$probe;MineCome.GameplayCombatHit('$run',3)","$probe;MineCome.GameplayMovementSample('$run',9)",
        "MineCome.GameplayDialogueRequest('$run',1)","MineCome.GameplayCombatSample('wrong',1)","")){
        Require (!(Test-GameplayDialogueHeartbeat $s $bad)) 'Granted a menu delay to a mutation, sample or stale token.'
    }
    $null=$s.Ready.Reset()
    Require (!(Test-GameplayDialogueHeartbeat $s $probe)) 'Missing detached ACK ignored.'
    $null=$s.Ready.Set()
    $null=Tick 91000;Reply restoring awaiting_exit 91010
    $null=Tick 91070;Reply active in_dialogue 91071
    Require ($s.BlockViews -and $s.Summary.Conversations -eq 1) 'Line transition released ownership.'
    $null=Tick 91251;Reply restoring dialogue_settling 91253
    $null=Tick 91311;Reply closed movement_restored 91321
    $null=Tick 91345
    Require (!$s.BlockViews -and $s.Hold.WaitOne(0)) 'Restored guest without a fresh view.'
    Require (!(Test-GameplayDialogueHeartbeat $s $probe)) 'Menu budget persisted after exit.'
    $null=Tick 91372 11
    Require (!$s.Hold.WaitOne(0) -and $s.Phase -ceq 'resume') 'Lost the neutral resume gate.'
    $null=$s.Ready.Reset();$null=Tick 91400
    Require ($s.Phase -ceq 'play' -and $s.Summary.Resumed -eq 1 -and $s.Summary.Closed -eq 1) 'Lost a completed handoff.'
    $null=Tick 91500;$null=$s.Ready.Set();$null=Tick 91530
    $hover=$ground.PSObject.Copy();$hover|Add-Member -NotePropertyName flying -NotePropertyValue $true
    Require (!(Tick 91600 10 16 $false $hover) -and $s.Summary.Denied -eq 1) 'Allowed Creative flight.'
    $null=Tick 91650 11;$null=$s.Ready.Reset();$null=Tick 91655
    $null=Tick 91700;$null=$s.Ready.Set();$null=Tick 91760
    Require ((Tick 91830 10 16) -ceq "MineCome.GameplayDialogueRequest('$run',3)") 'Second request token recycled.'
    Reply denied no_target 91835
    Require (!$s.BlockViews -and $s.Summary.Denied -eq 2) 'Miss left the native camera held.'
    $null=Tick 91870 11;$null=$s.Ready.Reset();$null=Tick 91900
    $null=Tick 92000;$null=Tick 93600
    Require (!$s.BlockViews -and $s.Summary.Reason -ceq 'input_not_released') 'Input timeout did not resume.'
    $null=Tick 93650 11;$null=Tick 93670
    $null=Tick 93700;$null=$s.Ready.Set();$null=Tick 93710;$null=Tick 93800 10 16
    Refuses {Tick 95500}
    Refuses {Reply closed movement_restored 95500}
}finally{Close-GameplayDialogueState $s;Close-GameplayDialogueState $s}
Require $s.Summary.EventsClosed 'Dialogue handles left open.'
$other=New-GameplayDialogueState $run
Close-GameplayDialogueState $other
Write-Output 'GAMEPLAY_DIALOGUE_HOST_PASS identity, receipts, focus, fresh views, flight, cancellation and same-process reuse (simulated)'
