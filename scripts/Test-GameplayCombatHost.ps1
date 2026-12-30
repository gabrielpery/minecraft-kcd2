#Requires -Version 7.3
$ErrorActionPreference='Stop';Set-StrictMode -Version Latest
. (Join-Path $PSScriptRoot 'GameplayCombatHost.ps1')
$dir=Join-Path ([IO.Path]::GetTempPath()) ('minecome-combat-'+[guid]::NewGuid().ToString('N'));[void][IO.Directory]::CreateDirectory($dir)
$id=[pscustomobject]@{Run='a'*32;WorldId='11111111-1111-4111-8111-111111111111';Pid=123;Start='133456789012345678';PatchRun='b'*32;PatchHash='c'*64}
$now=[DateTimeOffset]::UtcNow.ToUnixTimeMilliseconds();$file=Join-Path $dir 'combat.json'
function Require([bool]$c,[string]$m){if(-not $c){throw $m}}
function Refuses([scriptblock]$action){$bad=$false;try{& $action|Out-Null}catch{$bad=$true};Require $bad 'Invalid combat payload accepted.'}
$hit=[ordered]@{seq=1;token=1;damage_mc=2.;damage_fraction=.1;weapon='minecraft:iron_sword';source_seq=1;origin=@{x=0.;y=0.;z=1.6};target=@{x=0.;y=1.7;z=1.6}}
$valid=[ordered]@{schema=1;kind='minecome_gameplay_combat_guest_v1';run=$id.Run;world_id=$id.WorldId;target_pid=$id.Pid;target_start_filetime=$id.Start;patch_run=$id.PatchRun;patch_sha256=$id.PatchHash;seq=1;utc_ms=$now;hurt_ack=0;hit=$hit}
function Write-Snapshot($v){[IO.File]::WriteAllText($file,($v|ConvertTo-Json -Depth 8 -Compress))}
function Test-RiptideContact{
 $packet=$valid|ConvertTo-Json -Depth 8 -Compress|ConvertFrom-Json -Depth 8
 $spin=$packet.hit;$spin.weapon='minecraft:trident';$spin|Add-Member -NotePropertyName riptide -NotePropertyValue $true
 $spin.origin=[pscustomobject]@{x=0.;y=2040.;z=56.};$spin.target=$spin.origin.PSObject.Copy()
 foreach($delta in 0.,4.01){
    $spin.target.x=$delta;Write-Snapshot $packet
    Require ((Read-GameplayCombatSnapshot $file $id $now).hit.riptide -is [bool]) 'Valid Riptide step rejected.'
 }
 $spin.target.x=4.01001;Write-Snapshot $packet;Refuses {Read-GameplayCombatSnapshot $file $id $now}
 $spin.target.x=3.;$spin.target.y=2042.;$spin.target.z=58.;Write-Snapshot $packet;Refuses {Read-GameplayCombatSnapshot $file $id $now}
 $spin.target.z=57.25
 foreach($bad in @($false,'true',1,$null,@($true),@{value=$true})){
    $spin.riptide=$bad;Write-Snapshot $packet;Refuses {Read-GameplayCombatSnapshot $file $id $now}
 }
 $spin.riptide=$true
 foreach($bad in 'minecraft:iron_sword','minecraft:Trident','custom:trident',"minecraft:trident$([char]10)","minecraft:tri$([char]0)dent"){
    $spin.weapon=$bad;Write-Snapshot $packet;Refuses {Read-GameplayCombatSnapshot $file $id $now}
 }
 $spin.weapon='minecraft:trident';$spin.damage_fraction=.2;Write-Snapshot $packet
 Refuses {Read-GameplayCombatSnapshot $file $id $now};$spin.damage_fraction=.1
 $raw=$packet|ConvertTo-Json -Depth 8 -Compress
 foreach($bad in @($raw.Replace('"riptide":','"Riptide":'),$raw.Replace('"riptide":','"riptide\u0000":'),
     $raw.Replace('"riptide":','"riptide":true,"ript\u0069de":'),$raw.Replace('"riptide":','"extra":true,"riptide":'),('['+$raw+']'))){
    [IO.File]::WriteAllText($file,$bad);Refuses {Read-GameplayCombatSnapshot $file $id $now}
 }
 $s=New-GameplayCombatState $id $dir ($now+10000)
 $s.BeginSent=$true;$s.Begin=[pscustomobject]@{result='ready'};$s.LastSendUtcMs=$now;$s.SampleTimes[1L]=$now
 Write-Snapshot $packet
 $contact="MineCome.GameplayCombatHit('$($id.Run)',1,1,1,0.1,0,2040,56,3,2042,57.25,true)"
 Require ((Get-GameplayCombatCommands $s $now).Equals($contact)) 'Riptide feet positions or final argument shifted.'
 Require ((Get-GameplayCombatCommands $s ($now+1)) -ceq '') 'Riptide hit replayed while pending.'
 $spin.PSObject.Properties.Remove('riptide');Write-Snapshot $packet
 Refuses {Get-GameplayCombatCommands $s ($now+2)}
 $packet.seq=2;Write-Snapshot $packet;Refuses {Get-GameplayCombatCommands $s ($now+3)}
 Accept-GameplayCombatReceipt $s ([pscustomobject]@{schema=1;run=$id.Run;event='hit';result='damaged';active=$true;seq=1;hit_ack=1;before=100.;after=90.}) ($now+4)
 $packet.seq=3;$spin|Add-Member -NotePropertyName riptide -NotePropertyValue $true;Write-Snapshot $packet
 Require ((Get-GameplayCombatCommands $s ($now+5)) -ceq '' -and $s.DamageCount -eq 1) 'Acknowledged spin was retried.'
 $packet.seq=4;$spin.seq=2;$packet.utc_ms=$now+301;Write-Snapshot $packet
 Require ((Get-GameplayCombatCommands $s ($now+301)) -notlike '*Hit*' -and $s.LastHit.result -ceq 'stale_source') 'Stale Riptide source applied damage.'
}
try{
 Test-RiptideContact
 Assert-GameplayCombatKeys ([pscustomobject]@{b=1;a=2}) @('a','b')
 foreach($fields in @(@{a=1},@{a=1;b=2;c=3},@{A=1;b=2},@{'a,b'=1})){
     Refuses {Assert-GameplayCombatKeys ([pscustomobject]$fields) @('a','b')}
 }
 Write-Snapshot $valid;$s=Read-GameplayCombatSnapshot $file $id $now;Require ($s.hit.damage_fraction -eq .1) 'Damage fraction changed.'
 Require ($null -eq (Read-GameplayCombatSnapshot $file $id ($now+501))) 'Stale guest renewed.'
 foreach($field in @('schema','target_pid','seq','utc_ms','hurt_ack')){$old=$valid[$field];$valid[$field]=[string]$old;Write-Snapshot $valid;Refuses {Read-GameplayCombatSnapshot $file $id $now};$valid[$field]=$old}
 $hit.damage_fraction=.2;Write-Snapshot $valid;Refuses {Read-GameplayCombatSnapshot $file $id $now};$hit.damage_fraction=.1
 foreach($token in @(257,10000000)){$hit.token=$token;Write-Snapshot $valid;Require ((Read-GameplayCombatSnapshot $file $id $now).hit.token -eq $token) 'Actor generation changed.'}
 $hit.token=10000001;Write-Snapshot $valid;Refuses {Read-GameplayCombatSnapshot $file $id $now};$hit.token=1
 $raw=($valid|ConvertTo-Json -Depth 8 -Compress).Replace('"token":1','"token":1,"token":2');[IO.File]::WriteAllText($file,$raw);Refuses {Read-GameplayCombatSnapshot $file $id $now}
 # Exact accepted idle bytes may skip parsing, without freezing admission
 # checks, exposing mutable cached state, or replaying pre-attack snapshots.
 $quiet=New-GameplayCombatState $id $dir ($now+10000)
 $valid.hit=$null;Write-Snapshot $valid;$idleText=[IO.File]::ReadAllText($file)
 $idle=Read-GameplayCombatGuest $quiet $now
 Require ($quiet.GuestIdle.Json -ceq $idleText -and $idle.seq -eq 1) 'Missing initial idle snapshot.'
 $idle.seq=99
 $repeat=Read-GameplayCombatGuest $quiet ($now+500)
 Require ($repeat.seq -eq 1 -and $repeat.utc_ms -eq $now) 'Cached poll changed sequence or UTC.'
 Refuses {Read-GameplayCombatGuest $quiet ($now-51)}
 Require ($null -eq (Read-GameplayCombatGuest $quiet ($now+501)) -and $quiet.LastGuestUtcMs -eq $now+500) 'Cached stale snapshot renewed.'
 $quiet.Identity=$id.PSObject.Copy();$quiet.Identity.Pid++
 Refuses {Read-GameplayCombatGuest $quiet $now};$quiet.Identity=$id
 [IO.File]::Delete($file);Require ($null -eq (Read-GameplayCombatGuest $quiet $now)) 'Missing file reused old guest.'
 foreach($bad in @($idleText.Replace('"hurt_ack":0','"hurt_ack":0,"hurt_ack":0'),$idleText.Replace('"hurt_ack":0','"hurt_ack":1'),$idleText.Replace('"hit":null','"hit":{}'),$idleText.Replace($id.Run,'d'*32))){
    [IO.File]::WriteAllText($file,$bad);Refuses {Read-GameplayCombatGuest $quiet $now}
 }
 [IO.File]::WriteAllBytes($file,[byte[]]@(0xc3,0x28));Refuses {Read-GameplayCombatGuest $quiet $now}
 $valid.seq=2;$valid.hurt_ack=1;Write-Snapshot $valid
 Refuses {Read-GameplayCombatGuest $quiet $now}
 Require ($quiet.GuestIdle.Json -ceq $idleText -and $quiet.GuestSequence -eq 1) 'Rejected packet replaced the last accepted guest.'
 $quiet.Incoming.HurtSequence=1;$updated=Read-GameplayCombatGuest $quiet $now
 Require ($updated.hurt_ack -eq 1 -and $quiet.Incoming.HurtAck -eq 1) 'New cumulative ACK missed.'
 $quiet.Incoming.HurtSequence=2;Accept-GameplayIncomingAck $quiet 2
 Refuses {Read-GameplayCombatGuest $quiet $now}
 $valid.seq=3;$valid.hurt_ack=2;$valid.hit=$hit;Write-Snapshot $valid
 Require ((Read-GameplayCombatGuest $quiet $now).hit.token -eq 1 -and !$quiet.GuestIdle) 'Idle cache concealed a new hit.'
 [IO.File]::WriteAllText($file,$idleText);Refuses {Read-GameplayCombatGuest $quiet $now}
 $valid.seq=1;$valid.hurt_ack=0
 $state=New-GameplayCombatState $id $dir ($now+10000)
 Require ((Get-GameplayCombatCommands $state $now) -cmatch '^MineCome\.GameplayCombatBegin\(''[0-9a-f]{32}'',10000,32,8\)$') 'Combat discovery must cover retreating ranged NPCs while retaining the eight-actor bound.'
 foreach($policy in @($false,'True')){Refuses {Accept-GameplayCombatReceipt $state ([pscustomobject]@{schema=1;run=$id.Run;event='begin';result='ready';active=$true;lock_policy_active=$policy}) $now}}
 Accept-GameplayCombatReceipt $state ([pscustomobject]@{schema=1;run=$id.Run;event='begin';result='ready';active=$true;lock_policy_active=$true}) $now
 [IO.File]::Delete($file)
 Require ((Get-GameplayCombatCommands $state ($now+100)) -like '*Sample*') 'Sample missing.'
 $actor=[pscustomobject]@{token=1;x=0.;y=2.;z=0.;width=.6;height=1.8;health=100.;max_health=100.;alive=$true}
 Accept-GameplayCombatReceipt $state ([pscustomobject]@{schema=1;run=$id.Run;event='sample';result='sampled';active=$true;seq=1;actors=@($actor);hit_ack=0}) ($now+100)
 $published=Get-Content -LiteralPath $state.HostFile -Raw|ConvertFrom-Json;Require ($published.actors.Count -eq 1 -and $published.hurts.Count -eq 0) 'Native snapshot/unsupported hurt differs.'
 $valid.utc_ms=$now+101;Write-Snapshot $valid
 Require ((Get-GameplayCombatCommands $state ($now+101)).Equals("MineCome.GameplayCombatHit('$($id.Run)',1,1,1,0.1,0,0,1.6,0,1.7,1.6)")) 'Legacy melee command changed.'
 Require ((Get-GameplayCombatCommands $state ($now+102)) -eq '') 'Pending attack repeated.'
 Accept-GameplayCombatReceipt $state ([pscustomobject]@{schema=1;run=$id.Run;event='hit';result='damaged';active=$true;seq=1;hit_ack=1;before=100.;after=90.}) ($now+110)
 Require ($state.DamageCount -eq 1 -and $state.HitAck -eq 1) 'Native damage unacknowledged.'
 Require ((Get-GameplayCombatCommands $state ($now+111)) -eq '') 'Acknowledged attack repeated.'
 $hit.seq=2;$valid.seq=2;$valid.utc_ms=$now+450;Write-Snapshot $valid
 $command=Get-GameplayCombatCommands $state ($now+450);Require ($command -notlike '*Hit*' -and $state.HitAck -eq 2) 'Stale source attacked.'
 $valid.seq=1;Write-Snapshot $valid;Refuses {Get-GameplayCombatCommands $state ($now+451)}
 Require ((Get-GameplayCombatStopCommand $state) -like '*End*') 'Missing stop.'
 Accept-GameplayCombatReceipt $state ([pscustomobject]@{schema=1;run=$id.Run;event='terminal';result='explicit_stop';timers_cancelled=$true;lock_policy_restored=$true}) ($now+460)
 Require ((Get-GameplayCombatHostState $state).CleanupComplete) 'Combat cleanup failed.'
 foreach($restored in @($false,'True')){
  $badState=New-GameplayCombatState $id $dir ($now+10000);$badState.BeginSent=$true;$badState.Stopping=$true
  Accept-GameplayCombatReceipt $badState ([pscustomobject]@{schema=1;run=$id.Run;event='terminal';result='explicit_stop';timers_cancelled=$true;lock_policy_restored=$restored}) ($now+461)
  Require (-not (Get-GameplayCombatHostState $badState).CleanupComplete -and [bool]$badState.Failure) 'Unrestored or malformed lock cleanup accepted.'
 }
 # Exercise a real Windows sharing conflict. The bounded failed attempt leaves
 # both old destination and original new bytes intact; retry only replaces bytes.
 $source=Join-Path $dir 'share.tmp';$destination=Join-Path $dir 'share.json'
 [IO.File]::WriteAllText($source,'new');[IO.File]::WriteAllText($destination,'old')
 $held=[IO.FileStream]::new($destination,[IO.FileMode]::Open,[IO.FileAccess]::Read,[IO.FileShare]::Read)
 try{Refuses {Publish-GameplayCombatFile $source $destination 10};Require ([IO.File]::ReadAllText($source) -ceq 'new') 'Failed replacement consumed original bytes.'}finally{$held.Dispose()}
 Publish-GameplayCombatFile $source $destination
 Require ([IO.File]::ReadAllText($destination) -ceq 'new' -and -not [IO.File]::Exists($source)) 'Replacement retry failed.'
 [IO.File]::WriteAllText($state.HostFile+'.tmp','pending');$state.TemporaryClean=$false;Get-GameplayCombatStopCommand $state|Out-Null
 Require ($state.TemporaryClean -and -not [IO.File]::Exists($state.HostFile+'.tmp')) 'Stop left temporary publication.'
 # Native incoming integration: exact name generation -> GUID pin -> immutable
 # hurt, retained attacker after disappearance, and cumulative Minecraft ACK.
 [IO.File]::Delete($file)
 # Only real observed native losses can pull a read forward. Hints never
 # produce hits, do not reset an outstanding close and expire if delayed.
 $timed=New-GameplayCombatState $id $dir ($now+10000);$reader=$timed.Incoming
 $reader.Enabled=$true;$reader.BeginSentUtcMs=$now;$reader.EpochRoot=($dir+'/hint-epochs').Replace('\','/')
 [void][IO.Directory]::CreateDirectory($reader.EpochRoot+'/000000')
 $begin=[pscustomobject]@{schema=1;run=$id.Run;event='begin';player_name='Dude';native_clock_ms=1000.;native_maximum=100.;path=$reader.EpochRoot+'/000000/'}
 $hint=[pscustomobject]@{schema=1;run=$id.Run;event='injury_hint';sequence=1;native_clock_ms=1040.}
 Refuses {Accept-GameplayIncomingReceipt $timed $hint ($now+5)}
 Accept-GameplayIncomingReceipt $timed $begin ($now+10)
 $bad=$hint.PSObject.Copy();$bad|Add-Member -NotePropertyName damage -NotePropertyValue 5
 Refuses {Accept-GameplayIncomingReceipt $timed $bad ($now+50)}
 foreach($invalid in @(0,'1',-1,1.1,$true,10000001)){
  $bad=$hint.PSObject.Copy();$bad.sequence=$invalid;Refuses {Accept-GameplayIncomingReceipt $timed $bad ($now+50)}
 }
 Require ((Get-GameplayIncomingCommands $timed ($now+65)) -ceq '') 'Unexpected idle fast polling.'
 Accept-GameplayIncomingReceipt $timed $hint ($now+66)
 Require ((Get-GameplayIncomingCommands $timed ($now+69)) -ceq '') 'Injury bypassed close spacing.'
 Require ((Get-GameplayIncomingCommands $timed ($now+70)) -like '*IncomingRotate*') 'Injury failed to expedite the first close.'
 Accept-GameplayIncomingReceipt $timed $hint ($now+71)
 $bad=$hint.PSObject.Copy();$bad.native_clock_ms++;Refuses {Accept-GameplayIncomingReceipt $timed $bad ($now+72)}
 Require ($reader.HintReads -eq 1 -and $reader.HintUtcMs -eq $now+66 -and (Get-GameplayIncomingCommands $timed ($now+134)) -ceq '') 'Repeated hint renewed a read or overlapped a close.'
 Accept-GameplayIncomingReceipt $timed ([pscustomobject]@{schema=1;run=$id.Run;event='closed_segment';sequence=1;native_clock_ms=1080.;closed_path=$reader.EpochRoot+'/000000/';next_path=$reader.EpochRoot+'/000001/'}) ($now+135)
 Require ((Get-GameplayIncomingCommands $timed ($now+164)) -like '*IncomingRotate*') 'Buffered record follow-up close missing.'
 Accept-GameplayIncomingReceipt $timed ([pscustomobject]@{schema=1;run=$id.Run;event='closed_segment';sequence=2;native_clock_ms=1165.;closed_path=$reader.EpochRoot+'/000001/';next_path=$reader.EpochRoot+'/000002/'}) ($now+170)
 Require ((Get-GameplayIncomingCommands $timed ($now+413)) -ceq '' -and $reader.HurtSequence -eq 0 -and $reader.Pending.Count -eq 0 -and $reader.HintRotations -eq 2) 'A hint manufactured damage or continued fast polling.'
 Require ((Get-GameplayIncomingCommands $timed ($now+414)) -like '*IncomingRotate*') 'Normal polling failed to resume.'
 $hint.sequence=3;$hint.native_clock_ms=1450.
 Accept-GameplayIncomingReceipt $timed $hint ($now+455)
 Accept-GameplayIncomingReceipt $timed ([pscustomobject]@{schema=1;run=$id.Run;event='closed_segment';sequence=3;native_clock_ms=1451.;closed_path=$reader.EpochRoot+'/000002/';next_path=$reader.EpochRoot+'/000003/'}) ($now+460)
 $null=Get-GameplayIncomingCommands $timed ($now+806)
 Require ($reader.HintReads -eq 0 -and $reader.HintRotations -eq 2) 'Expired hint accelerated a later unrelated read.'
 $incoming=New-GameplayCombatState $id $dir ($now+10000);$incoming.BeginSent=$true;$incoming.Begin=[pscustomobject]@{result='ready'}
 $incoming.Incoming.Enabled=$true;$incoming.Incoming.EpochRoot=($dir+'/incoming-epochs').Replace('\','/')
 [void][IO.Directory]::CreateDirectory($incoming.Incoming.EpochRoot+'/000000')
 Require ((Get-GameplayCombatCommands $incoming $now) -like '*IncomingBegin*') 'Incoming native begin missing.'
 Accept-GameplayIncomingReceipt $incoming ([pscustomobject]@{schema=1;run=$id.Run;event='begin';player_name='Dude';native_clock_ms=1000.;native_maximum=100.;path=$incoming.Incoming.EpochRoot+'/000000/'}) ($now+10)
 # First combat Sample was dispatched alongside incoming Begin.
 Accept-GameplayIncomingReceipt $incoming ([pscustomobject]@{schema=1;run=$id.Run;event='identity';seq=1;player_name='Dude';native_clock_ms=1100.;actors=@([pscustomobject]@{token=1;name='Enemy';first_seen_ms=1100.})}) ($now+100)
 Accept-GameplayCombatReceipt $incoming ([pscustomobject]@{schema=1;run=$id.Run;event='sample';result='sampled';active=$true;seq=1;actors=@($actor);hit_ack=0}) ($now+100)
 $event=[ordered]@{t='2026-11-09T13:26:11';gt=1350;pt=.1;cause=@{name='CombatHit';attacker=@{guid='22222222-2222-4222-8222-222222222222';name='Enemy'};victim=@{guid='11111111-1111-4111-8111-111111111111';name='Dude'};attackType=6;damageType=4};effects=@(
  @{name='SoulState';soul=@{guid='11111111-1111-4111-8111-111111111111'};selector='health';oldState=100.;newState=96.;value=-4.},
  @{name='HealthValue';soul=@{guid='11111111-1111-4111-8111-111111111111'};opponent=@{guid='22222222-2222-4222-8222-222222222222'};value=-4.;deathReason='DR_Combat'})}
 [IO.File]::WriteAllText($incoming.Incoming.EpochRoot+'/000000/eventlog_test.json',(ConvertTo-Json -InputObject @($event) -Depth 10 -Compress))
 Require ((Get-GameplayIncomingCommands $incoming ($now+400)) -like '*IncomingRotate*') 'Incoming native rotate missing.'
 Accept-GameplayIncomingReceipt $incoming ([pscustomobject]@{schema=1;run=$id.Run;event='closed_segment';sequence=1;native_clock_ms=1400.;closed_path=$incoming.Incoming.EpochRoot+'/000000/';next_path=$incoming.Incoming.EpochRoot+'/000001/'}) ($now+410)
 Update-GameplayIncomingEpochs $incoming ($now+440)
 Require ($incoming.Incoming.HurtSequence -eq 1 -and $incoming.Incoming.Pending[0].Hurt.damage -eq .8 -and $incoming.Incoming.Pending[0].Hurt.source_utc_ms -eq $now+350) 'Native damage fraction/source timestamp changed.'
 Require ($incoming.Incoming.PlayerGuid -ceq '11111111-1111-4111-8111-111111111111' -and $incoming.Incoming.Identities[1].Guid -ceq '22222222-2222-4222-8222-222222222222') 'Native exact-name GUID pin missing.'
 Accept-GameplayIncomingReceipt $incoming ([pscustomobject]@{schema=1;run=$id.Run;event='injury_hint';sequence=1;native_clock_ms=1390.}) ($now+441)
 Require ($incoming.Incoming.HintReads -eq 0 -and $incoming.Incoming.HintReceipts.Count -eq 1) 'A delayed hint accelerated polling after the hit was already logged.'
 # The same queue entry can arrive between two still-fresh samples.
 # Test publication with unchanged clocks and exact actor references.
 $early=New-GameplayCombatState $id $dir ($now+10000)
 $early.BeginSent=$true;$early.Begin=$incoming.Begin;$early.Sequence=1;$early.PublishedSequence=1
 $early.LastSendUtcMs=$now+400;$early.LastSampleUtcMs=$now+415;$early.Actors=$incoming.Actors
 $early.Incoming.Enabled=$true;$early.Incoming.Begin=$incoming.Incoming.Begin;$early.Incoming.LastRotateUtcMs=$now+402
 Write-GameplayCombatSnapshot $early ($now+415)
 $base=Get-Content -LiteralPath $early.HostFile -Raw|ConvertFrom-Json
 $p=$incoming.Incoming.Pending[0];$duplicate=$p.PSObject.Copy();$duplicate.Actor=$p.Actor.PSObject.Copy()
 $early.Incoming.Pending.Add($duplicate);$early.Incoming.HurtSequence=1;$early.Incoming.UnpublishedHurt=$true
 Send-GameplayCombatPendingHurt $early ($now+440)
 Require ($early.Incoming.Appends -eq 0) 'Recreated actor qualified for fast delivery.'
 $early.Incoming.Pending[0]=$p;$early.HitAck=1
 Send-GameplayCombatPendingHurt $early ($now+440)
 Require ($early.Incoming.Appends -eq 0) 'Changed ACK qualified for fast delivery.'
 $early.HitAck=0
 Require ((Get-GameplayCombatCommands $early ($now+441)) -ceq '' -and $early.Incoming.Appends -eq 1 -and !$early.Incoming.UnpublishedHurt) 'Fresh hurt waited for a new sample.'
 $append=Get-Content -LiteralPath $early.HostFile -Raw|ConvertFrom-Json
 Require ($append.hurt_append -and $append.hurts.Count -eq 1 -and $append.hurts[0].source_utc_ms -eq $now+350 -and $append.utc_ms -eq $base.utc_ms -and $append.seq -eq $base.seq -and
  $append.hit_ack -eq $base.hit_ack -and ($append.actors|ConvertTo-Json -Compress) -ceq ($base.actors|ConvertTo-Json -Compress)) 'Hurt append changed actor sample, ACK or native source time.'
 Require (!$early.Incoming.EmptyCombatPacket -and $early.Incoming.DeliveryReceipts.Count -eq 1 -and (Get-GameplayCombatCommands $early ($now+442)) -ceq '') 'Repeated fast delivery on one actor sample.'
 Require ($incoming.Incoming.Appends -eq 0 -and $incoming.Incoming.UnpublishedHurt) 'Fixture state leaked across sessions.'
 # A recently published actor sample must not make an admitted hurt wait
 # for another 100 ms cycle. Coalesce into a request already in flight.
 $incoming.LastSendUtcMs=$now+420
 Require ($incoming.Incoming.UnpublishedHurt -and (Get-GameplayCombatCommands $incoming ($now+441)) -like '*GameplayCombatSample*' -and $incoming.Incoming.ImmediateSamples -eq 1) 'First pending hurt did not expedite publication.'
 Require ((Get-GameplayCombatCommands $incoming ($now+500)) -notlike '*GameplayCombatSample*' -and $incoming.Sequence -eq 2) 'Pending hurt duplicated an in-flight sample.'
 Accept-GameplayIncomingReceipt $incoming ([pscustomobject]@{schema=1;run=$id.Run;event='identity';seq=2;player_name='Dude';native_clock_ms=1500.;actors=@()}) ($now+510)
 Accept-GameplayCombatReceipt $incoming ([pscustomobject]@{schema=1;run=$id.Run;event='sample';result='sampled';active=$true;seq=2;actors=@();hit_ack=0}) ($now+510)
 Require (!$incoming.Incoming.UnpublishedHurt -and (Get-GameplayCombatCommands $incoming ($now+511)) -notlike '*GameplayCombatSample*') 'Published hurt kept expedited polling active.'
 $packet=Get-Content -LiteralPath $incoming.HostFile -Raw|ConvertFrom-Json
 Require ($packet.hurts.Count -eq 1 -and $packet.hurts[0].kind -ceq 'melee' -and $packet.actors.Count -eq 1 -and $packet.actors[0].token -eq 1) 'Pending hurt lost its original kind or captured attacker.'
 Refuses {Accept-GameplayIncomingAck $incoming 2}
 Accept-GameplayIncomingAck $incoming 1
 Require ($incoming.Incoming.Pending.Count -eq 0 -and $incoming.Incoming.HurtAck -eq 1) 'Incoming hurt was not retired by original ACK.'
 Refuses {Accept-GameplayIncomingAck $incoming 0}
 $notification=Get-GameplayIncomingAppliedCommand $incoming ($now+520)
 Require ($notification -ceq "MineCome.GameplayCombatIncomingApplied('$($id.Run)',1)") 'Consumed hurt ACK was not sent to native.'
 Require ((Get-GameplayIncomingAppliedCommand $incoming ($now+550)) -ceq '') 'Pending applied notification retried too frequently.'
 Require ((Get-GameplayIncomingAppliedCommand $incoming ($now+600)) -ceq $notification -and $incoming.Incoming.AppliedPendingSinceUtcMs -eq $now+520) 'Retry changed or renewed the original applied notification.'
 $applied=[pscustomobject]@{schema=1;run=$id.Run;event='applied';ack=1;native_clock_ms=1600.}
 Accept-GameplayIncomingReceipt $incoming $applied ($now+610)
 Accept-GameplayIncomingReceipt $incoming $applied ($now+615)
 Require ($incoming.Incoming.AppliedAck -eq 1 -and $incoming.Incoming.AppliedReceipts.Count -eq 1 -and (Get-GameplayIncomingAppliedCommand $incoming ($now+620)) -ceq '') 'Repeated applied ACK reopened its native reaction window.'
 $applied.native_clock_ms=1601.;Refuses {Accept-GameplayIncomingReceipt $incoming $applied ($now+621)};$applied.native_clock_ms=1600.
 $incoming.Incoming.HurtSequence=3;Accept-GameplayIncomingAck $incoming 3
 Require ((Get-GameplayIncomingAppliedCommand $incoming ($now+650)) -like '*Applied*3)') 'Coalesced consumed ACK was lost.'
 Refuses {Get-GameplayIncomingAppliedCommand $incoming ($now+1651)}
 Accept-GameplayIncomingReceipt $incoming ([pscustomobject]@{schema=1;run=$id.Run;event='applied';ack=3;native_clock_ms=1650.}) ($now+660)
 # The camera-ACK wait may forward only a fresh owned guest ACK, without
 # advancing combat sample cadence or dispatching its pending melee request.
 $incoming.Incoming.HurtSequence=4;$valid.seq=1;$valid.utc_ms=$now+680;$valid.hurt_ack=4;$valid.hit=$null;Write-Snapshot $valid
 $previousSequence=$incoming.Sequence
 Require ((Get-GameplayCombatUrgentCommands $incoming ($now+690)) -like '*Applied*4)' -and $incoming.Sequence -eq $previousSequence -and -not $incoming.PendingHit) 'Urgent applied ACK changed normal combat cadence.'
 Accept-GameplayIncomingReceipt $incoming ([pscustomobject]@{schema=1;run=$id.Run;event='applied';ack=4;native_clock_ms=1690.}) ($now+700)
 # Idle camera polling must notice each stream's first file immediately, and
 # must enforce a pending ACK deadline even if the request file vanishes.
 $urgent=New-GameplayCombatState $id $dir ($now+10000);$urgent.BeginSent=$true;$urgent.Begin=$incoming.Begin
 Require ((Get-GameplayCombatUrgentCommands $urgent ($now+701)) -ceq '') 'Idle camera poll emitted a command.'
 [IO.File]::WriteAllText($urgent.Projectiles.SnapshotFile,'{}')
 Refuses {Get-GameplayCombatUrgentCommands $urgent ($now+702)}
 [IO.File]::Delete($urgent.Projectiles.SnapshotFile)
 $blast=[ordered]@{schema=1;kind='minecome_gameplay_blasts_guest_v1';run=$id.Run;world_id=$id.WorldId;target_pid=$id.Pid;target_start_filetime=$id.Start;patch_run=$id.PatchRun;patch_sha256=$id.PatchHash;seq=1;utc_ms=$now+703;
     request=@{operation='prepare';explosion='d'*32;owner='e'*32;prepare_seq=0;center=@{x=0.;y=100.;z=.5};power=4.;targets=@()}}
 [IO.File]::WriteAllText($urgent.Blasts.SnapshotFile,($blast|ConvertTo-Json -Depth 8 -Compress))
 Require ((Get-GameplayCombatUrgentCommands $urgent ($now+703)) -like '*GameplayBlastPrepare*') 'First blast missed during idle camera polling.'
 [IO.File]::Delete($urgent.Blasts.SnapshotFile)
 Require ((Get-GameplayCombatUrgentCommands $urgent ($now+2203)) -ceq '') 'Pending blast retried or expired early.'
 Refuses {Get-GameplayCombatUrgentCommands $urgent ($now+2204)}
 $incoming.Stopping=$true
 Accept-GameplayIncomingReceipt $incoming ([pscustomobject]@{schema=1;run=$id.Run;event='terminal';cvars_restored=$true;buff_restored=$true;health_restored=$true}) ($now+550)
 Require ((Get-GameplayIncomingHostState $incoming).CleanupComplete) 'Incoming native restoration not acknowledged.'
 # Repeatedly replace one nearby native generation. Keep the other actor's
 # GUID pinned even when a sample cannot prove its name uniquely.
 $route=New-GameplayCombatState $id $dir ($now+60000)
 $route.Incoming.Enabled=$true;$route.Incoming.Begin=$incoming.Incoming.Begin
 $route.Incoming.Identities[1]=$incoming.Incoming.Identities[1]
 for($seq=1;$seq -le 320;$seq++){
     $route.Sequence=$seq;$clock=1000+100*$seq;$guest=$actor.PSObject.Copy();$guest.token=$seq+1
     $proof=[pscustomobject]@{token=$guest.token;name='Traveller';first_seen_ms=$clock}
     Accept-GameplayIncomingReceipt $route ([pscustomobject]@{schema=1;run=$id.Run;event='identity';seq=$seq;player_name='Dude';native_clock_ms=$clock;actors=@($proof)}) ($now+$clock)
     Accept-GameplayCombatReceipt $route ([pscustomobject]@{schema=1;run=$id.Run;event='sample';result='sampled';active=$true;seq=$seq;actors=@($actor,$guest);hit_ack=0}) ($now+$clock)
 }
 $history=$route.Incoming.Identities
 Require ($history.Count -le 130 -and !$history[2] -and $history[321] -and $history[1].Guid -ceq '22222222-2222-4222-8222-222222222222') 'Incoming history grew unbounded, dropped a current attacker or lost its GUID.'
 $route.Incoming.Identity=[pscustomobject]@{seq=321;actors=@([pscustomobject]@{token=321;name='Impostor';first_seen_ms=$clock})}
 Refuses {Bind-GameplayIncomingActors $route ([pscustomobject]@{seq=321})}
 'PASS combat host strict identity, numeric bounds, Riptide contacts, duplicates, stale/replayed attack, atomic publication and cleanup (no game/network)'
}finally{
 $resolved=[IO.Path]::GetFullPath($dir);$tempRoot=[IO.Path]::GetFullPath([IO.Path]::GetTempPath()).TrimEnd('\')+'\'
 if(-not $resolved.StartsWith($tempRoot,[StringComparison]::OrdinalIgnoreCase) -or [IO.Path]::GetFileName($resolved) -notlike 'minecome-combat-*'){throw 'Unexpected test cleanup directory.'}
 Remove-Item -LiteralPath $resolved -Recurse -Force
}
