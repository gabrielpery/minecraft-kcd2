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
$n=New-GameplayDialogueState ([guid]::NewGuid().ToString('N'))
try{
    $null=$n.Available.Set()
    $null=$n.Inventory.Set()
    Require ($n.Inventory.WaitOne(0) -and !$n.Inventory.WaitOne(0) -and !$n.Ask.WaitOne(0)) 'Inventory cross-triggered Talk.'
    Require (!(Get-GameplayDialogueCommand $n 40 1 1 $false $ground $true) -and $n.Hold.WaitOne(0)) 'Inventory did not detach.'
    $null=$n.Ready.Set()
    Require (!(Get-GameplayDialogueCommand $n 45 1 1 $false $ground)) 'Menu opened without fresh pose.'
    $beat="MineCome.GameplayMovementCheck('$($n.Run)',MineCome.GameplayMovementPose('$($n.Run)',2,50,1,1,1))"
    Require (!(Test-GameplayDialogueHeartbeat $n $beat)) 'Unsent menu gained a loading budget.'
    $open=Get-GameplayDialogueCommand $n 90 1 2 $false $ground
    Require ($open -ceq "MineCome.GameplayDialogueInventory('$($n.Run)',1)") 'Wrong native menu command.'
    Require ((Test-GameplayDialogueHeartbeat $n $beat) -and !(Test-GameplayDialogueHeartbeat $n "$beat;$open")) 'Menu budget crossed the request boundary.'
    $null=$n.Ready.Reset()
    Require (!(Test-GameplayDialogueHeartbeat $n $beat)) 'Pending menu survived a lost grant.'
    $null=$n.Ready.Set()
    $prefix="[MineComeGameplayDialogue] run=$($n.Run) token=1 state="
    Receive-GameplayDialogueReply $n ($prefix+'pending reason=requested') 105 1
    Require ((Test-GameplayDialogueHeartbeat $n $beat) -and !(Test-GameplayDialogueHeartbeat $n "$beat;MineCome.GameplayCombatHit('$($n.Run)',4)")) 'Menu load granted a combat action.'
    $poll=Get-GameplayDialogueCommand $n 180 1 3 $false $ground
    Require ($poll -ceq "MineCome.GameplayDialoguePoll('$($n.Run)',1)") 'Native menu requested a portrait.'
    $r=$n.Run
    $batch="MineCome.GameplayTerrainHeartbeat('$r');MineCome.GameplayCombatIncomingRotate('$r',21);MineCome.GameplayCombatSample('$r',49,5555);$beat;$poll"
    Require (Test-GameplayDialogueHeartbeat $n $batch) 'Loading stopped on terrain and incoming status.'
    Require (Test-GameplayDialogueHeartbeat $n "MineCome.GameplayBlocksHeartbeat('$r');$beat") 'Block lease lost behind native menu.'
    foreach($bad in @($batch.Replace('TerrainHeartbeat','TerrainCapture'),$batch.Replace('Heartbeat','Apply'),
        $batch.Replace('Rotate','Applied'),$batch.Replace(',21)',',0)'),$batch.Replace(',21)',',21,1)'),
        $batch.Replace('TerrainHeartbeat(', "TerrainHeartbeat(1,"),$batch.Replace($r,('1'*32)))){
        Require (!(Test-GameplayDialogueHeartbeat $n $bad)) 'Menu load granted an unrelated operation.'
    }
    $fader="Readiness observer 'UICharacterFader' with category bitmask '129' started async waiting"
    Receive-GameplayDialogueReply $n "wrong $fader" 181 1
    Require (!$n.MenuLoading) 'Loose match held a native menu.'
    Receive-GameplayDialogueReply $n $fader 183 1
    Receive-GameplayDialogueReply $n ($prefix+'pending reason=awaiting_menu') 185 1
    $wait=Get-GameplayDialogueCommand $n 265 1 3 $false $ground
    Require ($n.Summary.MenuLoads -eq 1 -and $wait -ceq "MineCome.GameplayDialoguePoll('$r',1,nil,true)" -and
        (Test-GameplayDialogueHeartbeat $n $wait) -and !(Test-GameplayDialogueHeartbeat $n $poll)) 'Cold load lost owner or confirmed menu early.'
    Receive-GameplayDialogueReply $n ($prefix+'active reason=native_menu') 280 1
    Require ($n.Summary.Inventories -eq 1 -and !$n.Summary.Conversations -and $n.BlockViews) 'Menu mistaken for an NPC.'
    $null=Get-GameplayDialogueCommand $n 7000 1 4 $false $ground
    Receive-GameplayDialogueReply $n ($prefix+'closed reason=movement_restored') 7001 1
    $null=$n.Inventory.Set();$null=$n.Ask.Set()
    $null=Get-GameplayDialogueCommand $n 7050 2 5 $false $ground
    $null=$n.Ready.Reset();$null=Get-GameplayDialogueCommand $n 7100 2 5 $false $ground
    Require (!$n.NativeMenu -and $n.Phase -ceq 'play' -and !$n.Inventory.WaitOne(0) -and !$n.Ask.WaitOne(0)) 'Native requests leaked.'
}finally{Close-GameplayDialogueState $n}
# Exercise the optional mapping with the same open order as a live guest.
$portraitRun=[guid]::NewGuid().ToString('N')
$p=New-GameplayDialogueState $portraitRun
$mapping=$view=$null
try{
    $mapping=[IO.MemoryMappedFiles.MemoryMappedFile]::OpenExisting("Local\MineComePortraitV1_$portraitRun")
    $view=$mapping.CreateViewAccessor(0,128)
    Require ($view.ReadInt32(0) -eq 0x31504344 -and !$p.Portrait.Available) 'Portrait identity or capability.'
    $bytes=[byte[]]::new(16);$null=$view.ReadArray(112,$bytes,0,16)
    Require ([Convert]::ToHexString($bytes).ToLowerInvariant() -ceq $portraitRun) 'Wrong portrait owner.'
    $view.Write(104,[int]1)
    $p.Phase='active';$p.Token=3;$p.Entered=$true;$p.BlockViews=$true
    $null=$p.Hold.Set();$null=$p.Ready.Set()
    $poll=Get-GameplayDialogueCommand $p 200 1 1 $false $null
    Require ($poll -ceq "MineCome.GameplayDialoguePoll('$portraitRun',3,0)" -and (Test-GameplayDialogueHeartbeat $p $poll)) 'Invalid portrait request.'
    $line="[MineComeGameplayDialogue] run=$portraitRun token=3 state=active reason=in_dialogue"
    $body='-1.076 -0.324 0.134 -0.989 -0.106 0.107 0.106 0.009 0.994 0.609695 0.898 0.439 0 0.86 0.48 -0.17'
    Receive-GameplayDialogueReply $p "$line portrait=7 0 $body" 205 1
    Require ($p.NextAt -eq 226 -and !(Get-GameplayDialogueCommand $p 225 1 1 $false $null)) 'Portrait cadence allowed an early poll.'
    Require ($view.ReadInt32(4) -eq 2 -and $view.ReadInt32(8) -eq 7 -and !$p.Portrait.Displayed -and
        [Math]::Abs($view.ReadSingle(60)-.609695) -lt .00001) 'Missing or invalid committed pose.'
    $view.Write(12,[int]6)
    Require (!$p.Portrait.Displayed) 'Stale portrait proof.'
    $view.Write(12,[int]7)
    $next=Get-GameplayDialogueCommand $p 236 1 1 $false $null
    Require ($next -ceq "MineCome.GameplayDialoguePoll('$portraitRun',3,7)" -and (Test-GameplayDialogueHeartbeat $p $next)) 'Actor presentation not acknowledged.'
    Receive-GameplayDialogueReply $p "$line portrait=7 1 $body" 273 1
    Require ($p.Summary.PortraitAcknowledged -eq 1 -and $p.Summary.PortraitSamples -eq 2) 'Wrong portrait receipts.'
    Require ($p.NextAt -eq 273) 'Delayed reply added a second full interval.'
    $null=Get-GameplayDialogueCommand $p 280 1 1 $false $null
    Receive-GameplayDialogueReply $p ($line.Replace('in_dialogue','native_menu')) 282 1
    Require (!$view.ReadInt32(8) -and !$p.Portrait.Displayed) 'Portrait remained behind shop.'
    $utc=[DateTimeOffset]::UtcNow.ToUnixTimeMilliseconds()
    Require (!$p.Portrait.Publish("7 0 $body",$utc,0) -and !$p.Portrait.Publish("8 0 $body",($utc-1000),0) -and
        !$p.Portrait.Publish("8 1 $body",$utc,7) -and !$p.Portrait.Publish(("8 0 "+$body.Replace('0.134','NaN')),$utc,0)) 'Stale or invalid portrait accepted.'
}finally{
    Close-GameplayDialogueState $p
    if($view){$view.Dispose()}
    if($mapping){$mapping.Dispose()}
}
Write-Output 'GAMEPLAY_DIALOGUE_HOST_PASS identity, receipts, focus, fresh views, flight, cancellation and same-process reuse (simulated)'
