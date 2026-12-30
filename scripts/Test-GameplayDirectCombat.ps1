#Requires -Version 7.3
# Two independent simulated KCD2 reply streams, real file codecs and host.
[CmdletBinding()]
param([ValidateRange(2,1024)][int]$Count=96)
$ErrorActionPreference='Stop';Set-StrictMode -Version Latest
. (Join-Path $PSScriptRoot 'GameplayMovementHost.ps1')
$id=[pscustomobject]@{Run='a'*32;WorldId='11111111-1111-4111-8111-111111111111';Pid=123;Start='133456789012345678';PatchRun='b'*32;PatchHash='c'*64}
$dir=[IO.Directory]::CreateTempSubdirectory('minecome-direct-combat-')
function Assert-CombatReply([bool]$Ok,[string]$Why){if(!$Ok){throw $Why}}
function Write-CombatSample([string]$File,[string]$Data){
    [IO.File]::WriteAllText($File,'<Data sample="'+[Security.SecurityElement]::Escape($Data)+'" />')
}
function Write-CombatRequest($Stream,[string]$Kind,[int]$Sequence,$Request){
    $now=[DateTimeOffset]::UtcNow.ToUnixTimeMilliseconds()
    $document=[ordered]@{schema=1;kind="minecome_gameplay_${Kind}_guest_v1";run=$id.Run;world_id=$id.WorldId;target_pid=$id.Pid;target_start_filetime=$id.Start;patch_run=$id.PatchRun;patch_sha256=$id.PatchHash;seq=$Sequence;utc_ms=$now;request=$Request}
    [IO.File]::WriteAllText($Stream.SnapshotFile,($document|ConvertTo-Json -Depth 8 -Compress))
    $command=if($Kind -ceq 'projectiles'){Get-GameplayProjectileCommands $Stream $now}else{Get-GameplayBlastCommands $Stream $now}
    Assert-CombatReply ([bool]$command -and $Stream.Pending.seq -eq $Sequence) "Dispatch $Kind $Sequence failed"
}
try{
    $arrows=New-GameplayProjectilesState $id $dir.FullName
    $tnt=New-GameplayBlastsState $id $dir.FullName
    $owner=[pscustomobject]@{Identity=$id;Projectiles=$arrows;Blasts=$tnt}
    $shotFile=Join-Path $dir.FullName 'projectile-reply.xml'
    $blastFile=Join-Path $dir.FullName 'blast-reply.xml'
    $cost=[Collections.Generic.List[double]]::new()
    for($i=1;$i -le $Count+1;$i++){
        $request=@{operation='trace';projectile='d'*32;segment=$i;from=@{x=0.;y=1.5*$i;z=2.};to=@{x=0.;y=1.5*($i+1);z=2.};actor_token=0;damage_mc=0.;damage_fraction=0.}
        $explosion=@{operation='prepare';explosion=$i.ToString('x32');owner='e'*32;prepare_seq=0;center=@{x=0.;y=100.;z=.5};power=4.;targets=@()}
        $result=[ordered]@{schema=1;run=$id.Run;event='projectile_trace';active=$true;seq=$i;projectile=$request.projectile;segment=$i;result='clear';reason='';actor_token=0;contact=$request.to;normal=@{x=0.;y=0.;z=0.};actor=$null;before=$null;after=$null}
        $blast=[ordered]@{schema=1;run=$id.Run;event='blast_prepare';active=$true;seq=$i;explosion=$explosion.explosion;owner=$explosion.owner;prepare_seq=$i;center=$explosion.center;power=4.;result='empty';reason='';actors=@();outcomes=@()}
        Write-CombatRequest $arrows projectiles $i $request
        Write-CombatRequest $tnt blasts $i $explosion
        $raw=$result|ConvertTo-Json -Depth 6 -Compress
        $rawBlast=$blast|ConvertTo-Json -Depth 6 -Compress
        if($i -eq 1){
            foreach($unfinished in @('','<Data sample="','<Data sample="{}"','<!DOCTYPE Data><Data sample="{}"/>')){
                [IO.File]::WriteAllText($shotFile,$unfinished)
                Receive-GameplayDirectCombatReply $arrows $shotFile $true
                Assert-CombatReply ($arrows.Pending.seq -eq 1 -and !$arrows.DirectReplies) 'Incomplete XML consumed a request'
            }
            # A delayed log copy and the direct reply share this decoder.
            # Duplicate nested names and fractions that round to valid
            # sequence/token doubles must fail before any capture or grant.
            foreach($broken in @(
                '{"replies":[{"contact":{"x":1,"\u0078":2}}]}',
                '{"outcomes":[{"actor_token":1,"actor_token":2}]}',
                '{"event":"burn","actors":[{"token":1.000000000000000001}]}',
                '{"seq":1.000000000000000001}', '{"seq":1e-400}',
                '{"contact":{"X":1}}', '{"normal":{"x":1e1000}}', '[]'
            )){
                $refused=$false
                try{$null=[MineCome.Probes.GameplayCameraReply]::DecodeCombat($broken)}catch{$refused=$true}
                Assert-CombatReply $refused 'Malformed combat packet accepted before routing'
            }
            $nested=[MineCome.Probes.GameplayCameraReply]::DecodeCombat('{"s\u0065q":1e0,"contacts":[{"actor":{"token":1.0,"alive":true}}],"outcomes":[],"before":null}')
            Assert-CombatReply ($nested.seq -eq 1 -and $nested.contacts -is [array] -and $nested.contacts.Count -eq 1 -and
                $nested.contacts[0].actor.token -eq 1 -and $nested.contacts[0].actor.alive -is [bool] -and
                $nested.outcomes -is [array] -and !$nested.outcomes.Count -and $null -eq $nested.before) 'Nested combat type or shape lost'
            foreach($invalid in @($raw.Replace($id.Run,'b'*32),$raw.Replace('"seq":1','"seq":2'),
              $raw.Replace('"seq":1','"seq":0,"seq":1'),$raw.Replace('"contact":{','"contact":{"x":11,'),
              $raw.Replace('"seq":1','"seq":1.000000000000000001'),$raw.Replace('"actor_token":0','"actor_token":1e-400'),
              $raw.Replace('"segment":1','"segment":2'),$rawBlast,'[]',('x'*4097))){
                Write-CombatSample $shotFile $invalid
                $refused=$false
                try{Receive-GameplayDirectCombatReply $arrows $shotFile $true}catch{$refused=$true}
                Assert-CombatReply ($refused -and $arrows.Pending.seq -eq 1 -and !$arrows.DirectReplies) 'Altered acknowledgement accepted'
            }
        }else{
            Receive-GameplayDirectCombatReply $arrows $shotFile $true
            Receive-GameplayDirectCombatReply $tnt $blastFile $false
            Assert-CombatReply ($arrows.Pending.seq -eq $i -and $tnt.Pending.seq -eq $i) 'Previous result consumed a new request'
        }
        if($i -gt $Count){
            # A write that reported failure can still leave a complete file.
            # Its logged copy must never consume the following request.
            $now=[DateTimeOffset]::UtcNow.ToUnixTimeMilliseconds()
            Accept-GameplayCombatReceipt $owner ([MineCome.Probes.GameplayCameraReply]::DecodeCombat($arrows.LastDirectText)) $now
            Assert-CombatReply ($arrows.Pending.seq -eq $i) 'Late duplicate displaced the current operation'
            Write-CombatSample $shotFile $raw
            Receive-GameplayDirectCombatReply $arrows $shotFile $true
            Assert-CombatReply ($arrows.Pending.seq -eq $i) 'Failed channel rearmed itself'
            Accept-GameplayCombatReceipt $owner ([MineCome.Probes.GameplayCameraReply]::DecodeCombat($raw)) $now
        }else{
            Write-CombatSample $shotFile $raw
            $at=[Diagnostics.Stopwatch]::GetTimestamp()
            Receive-GameplayDirectCombatReply $arrows $shotFile $true
            $cost.Add([Diagnostics.Stopwatch]::GetElapsedTime($at).TotalMilliseconds)
        }
        Write-CombatSample $blastFile $rawBlast
        Receive-GameplayDirectCombatReply $tnt $blastFile $false
        Assert-CombatReply (!$arrows.Pending -and !$tnt.Pending -and $arrows.LastReply.seq -eq $i -and $tnt.LastReply.seq -eq $i) 'Cross-stream result lost'
        Assert-CombatReply ($arrows.Traces -eq $i -and $tnt.EmptyCompleted -eq $i -and !$tnt.Grants.Count) 'Grant or count changed'
    }
    $late=$Count+2
    $explosion.explosion=$late.ToString('x32')
    $blast.seq=$late;$blast.prepare_seq=$late;$blast.explosion=$explosion.explosion
    Write-CombatRequest $tnt blasts $late $explosion
    $before=[IO.File]::ReadAllText($tnt.HostFile)
    Stop-GameplayProjectilesHost $arrows
    Stop-GameplayBlastsHost $tnt
    Write-CombatSample $blastFile ($blast|ConvertTo-Json -Depth 6 -Compress)
    Receive-GameplayDirectCombatReply $tnt $blastFile $false
    Assert-CombatReply ($tnt.AbandonedReceipt.seq -eq $late -and $tnt.LastReply.seq -eq $Count+1 -and
        [IO.File]::ReadAllText($tnt.HostFile) -ceq $before) 'Late response reached the stopped guest'
    $a=Get-GameplayProjectilesHostState $arrows
    $b=Get-GameplayBlastsHostState $tnt
    Assert-CombatReply ($a.CleanupComplete -and $b.CleanupComplete -and $a.DirectReplies -eq $Count -and $b.DirectReplies -eq $Count+1 -and !$b.LogReplies) 'Wrong final counters or cleanup'
    $cost.Sort()
    Write-Output ('DIRECT_COMBAT_PASS shots={0} blasts={1} publish_p50_ms={2:N3} publish_p95_ms={3:N3} (simulated XML)' -f $a.DirectReplies,$b.DirectReplies,$cost[[int][Math]::Floor($Count*.5)],$cost[[int][Math]::Floor($Count*.95)])
}finally{
    foreach($name in 'projectiles.json','blasts.json','host-projectiles.json','host-blasts.json','host-projectiles.json.tmp','host-blasts.json.tmp','projectile-reply.xml','blast-reply.xml'){
        [IO.File]::Delete((Join-Path $dir.FullName $name))
    }
    $dir.Delete()
}
