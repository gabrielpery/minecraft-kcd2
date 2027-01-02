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
function Test-CombatOutfit{
 $p=$valid|ConvertTo-Json -Depth 8 -Compress|ConvertFrom-Json -Depth 8
 $p|Add-Member -NotePropertyName outfit -NotePropertyValue 7654
 $primary=$p.hit
 foreach($h in $primary,$null){
    $p.hit=$h
    $raw=$p|ConvertTo-Json -Depth 8 -Compress
    Require ((ConvertFrom-GameplayCombatSnapshot $raw $id $now).outfit -eq 7654) 'Equipment packet lost.'
    foreach($v in 'true','null','"1234"','7207','6008','1771','0','8000','-1','3221.0000000000000001','6.0','7666,"outfit":6666'){
        $bad=$raw.Replace('"outfit":7654','"outfit":'+$v)
        Refuses {ConvertFrom-GameplayCombatSnapshot $bad $id $now}
    }
 }
 $s=New-GameplayCombatState $id $dir ($now+10000)
 $s.OutfitEnabled=$true;$s.BeginSent=$true;$s.Begin=$true
 Write-Snapshot $p
 Require ((Get-GameplayCombatCommands $s $now) -ceq "MineCome.GameplayCombatSample('$($id.Run)',1,7654)") 'Missing outfit on idle actor poll.'
 $p.PSObject.Properties.Remove('outfit');Write-Snapshot $p
 Refuses {Get-GameplayCombatCommands $s ($now+1)}
 $p.seq=2;Write-Snapshot $p
 Require ((Get-GameplayCombatCommands $s ($now+103)) -ceq "MineCome.GameplayCombatSample('$($id.Run)',2,0)") 'Armour removal did not reach the native actor.'
}
function Test-CombatCreativePolicy{
 $p=$valid|ConvertTo-Json -Depth 8 -Compress|ConvertFrom-Json -Depth 8
 $p|Add-Member -NotePropertyName creative -NotePropertyValue $true
 $primary=$p.hit
 foreach($h in $primary,$null){
    $p.hit=$h
    $raw=$p|ConvertTo-Json -Depth 8 -Compress
    Require ((ConvertFrom-GameplayCombatSnapshot $raw $id $now).creative -is [bool]) 'Valid mode was lost.'
    foreach($sub in '"Creative":true','"creative":"true"','"creative":false','"creative":null','"creative":1','"creative":true,"creativ\u0065":true'){
        $bad=$raw.Replace('"creative":true',$sub)
        Refuses {ConvertFrom-GameplayCombatSnapshot $bad $id $now}
    }
 }
 $s=New-GameplayCombatState $id $dir ($now+10000)
 Require ((Get-GameplayCombatCommands $s $now).EndsWith(',32,8)')) 'Retaliation no longer enabled by default.'
 $s.Begin=$true;Write-Snapshot $p
 Require (!(Get-GameplayCombatCommands $s $now) -and $s.GuestCreative -and $null -eq $s.SentCreative) 'Default changed native policy.'
 $s=New-GameplayCombatState $id $dir ($now+10000)
 $s.NoCreativeRetaliation=$true
 Require ((Get-GameplayCombatCommands $s $now).EndsWith(',32,8,true)')) 'Opt-out not set on begin.'
 $s.Begin=$true;$s.SampleTimes[1L]=$now
 $prefix="MineCome.GameplayCombatMode('$($id.Run)',"
 Require ((Get-GameplayCombatUrgentCommands $s $now) -ceq ($prefix+'1,true)')) 'First projectile poll missed Creative.'
 Require (!(Get-GameplayCombatCommands $s $now)) 'Repeated mode change on a duplicate.'
 $p.PSObject.Properties.Remove('creative');Write-Snapshot $p
 Refuses {Get-GameplayCombatCommands $s $now}
 $p.seq=2;$p.hit=$primary;$primary.weapon='minecraft:air';Write-Snapshot $p
 $command=Get-GameplayCombatCommands $s $now
 Require ($command.StartsWith($prefix+'2,false);MineCome.GameplayCombatHit(') -and $command.EndsWith(",'punch')")) 'A punch on switching to Survival used stale policy or weapon.'
 $p.seq=3;$p|Add-Member -NotePropertyName creative -NotePropertyValue $true;Write-Snapshot $p
 Require ((Get-GameplayCombatCommands $s $now) -ceq ($prefix+'3,true)')) 'Changing mode replayed an outstanding hit.'
}
function Test-CombatBurn{
 $packet=$valid|ConvertTo-Json -Depth 8 -Compress|ConvertFrom-Json -Depth 8
 $packet|Add-Member -NotePropertyName burn -NotePropertyValue $null
 Write-Snapshot $packet;Refuses {Read-GameplayCombatSnapshot $file $id $now}
 $arrow='a'+'0123456789abcdef'*2
 $sword=[pscustomobject]@{token=1;source='s10000000';remaining=140;damage_mc=1.;damage_fraction=.05}
 $flame=[pscustomobject]@{token=10000000;source=$arrow;remaining=80;damage_mc=.625;damage_fraction=.03125}
 $burn=[pscustomobject]@{seq=1;source_seq=1;rows=@($sword,$flame)};$packet.burn=$burn
 $raw=$packet|ConvertTo-Json -Depth 8 -Compress
 foreach($wrong in @($raw.Replace('"remaining":140','"remaining":140,"rema\u0069ning":140'),
    $raw.Replace('"source_seq":1','"source_seq":1,"extra":1'),$raw.Replace('"source":"s10000000",',''),
    $raw.Replace('"source":"s10000000"','"source":["s10000000"]'),$raw.Replace($id.Run,$id.Run+'\u0000'))){
    Require (!$wrong.Equals($raw)) 'Burn substitution failed.'
    Refuses {ConvertFrom-GameplayCombatSnapshot $wrong $id $now}
 }
 foreach($obj in $burn,$sword,$flame){
    $limits=if($obj -eq $burn){@{seq=@(0,'1',1.5,10000001);source_seq=@($false,'1',0,10000001);
       rows=@($null,$sword,@(),@($sword,$sword),(@($sword)*9))}}
    elseif($obj -eq $sword){@{token=@(0,10000001,'1',1.1);source=@('s','s0','s01','s10000001','S1',"s1`n","s1'","s1;",1,$true);
       remaining=@(0,19,21,160,20.1,'20');damage_mc=@(0,-1,'1',1.00000001,.5);damage_fraction=@(0,.04,.050000001,'0.05')}}
    else{@{source=@($arrow.ToUpperInvariant(),$arrow.Substring(0,32),($arrow+'0'),('a'+('g'*32)));remaining=@(100,140)}}
    foreach($key in $limits.Keys){
       $old=$obj.$key
       foreach($wrong in $limits[$key]){$obj.$key=$wrong;Write-Snapshot $packet;Refuses {Read-GameplayCombatSnapshot $file $id $now}}
       $obj.$key=$old
    }
 }
 $rows=@($sword,$flame)+@(2..7|ForEach-Object {[pscustomobject]@{token=$_;source='s1';remaining=20;damage_mc=.25;damage_fraction=.0125}})
 $burn.rows=$rows;Write-Snapshot $packet
 $s=New-GameplayCombatState $id $dir ($now+10000)
 $s.BeginSent=$true;$s.Begin=[pscustomobject]@{result='ready'};$s.LastSendUtcMs=$now;$s.SampleTimes[1L]=$now
 # A camera wait can observe the packet first. It must pin the request,
 # without dispatching a setter or consuming its deadline.
 $seen=Read-GameplayCombatGuest $s $now
 Require ($seen.burn.rows.Count -eq 8 -and !$s.PendingBurn -and !$s.GuestIdle) 'Urgent poll dispatched or cached a burn as idle.'
 $packet.seq=2;$sword.remaining=120;Write-Snapshot $packet;Refuses {Get-GameplayCombatCommands $s $now}
 $sword.remaining=140;Write-Snapshot $packet
 $expected="MineCome.GameplayCombatBurn('$($id.Run)',1,1,'1:s10000000:140:0.05;10000000:$($arrow):80:0.03125;2:s1:20:0.0125;3:s1:20:0.0125;4:s1:20:0.0125;5:s1:20:0.0125;6:s1:20:0.0125;7:s1:20:0.0125')"
 $culture=[Globalization.CultureInfo]::CurrentCulture
 try{
    [Globalization.CultureInfo]::CurrentCulture=[Globalization.CultureInfo]::GetCultureInfo('de-DE')
    $separate='';$primary=Get-GameplayCombatCommands $s $now -SeparateBurn ([ref]$separate)
    Require ($separate.Equals($expected) -and $primary.Equals("MineCome.GameplayCombatHit('$($id.Run)',1,1,1,0.1,0,0,1.6,0,1.7,1.6)")) 'Burn packing changed order, numbers or melee.'
 }finally{[Globalization.CultureInfo]::CurrentCulture=$culture}
 Require ((Get-GameplayCombatCommands $s ($now+1)) -ceq '') 'Outstanding damage repeated.'
 $packet.seq=3;$burn.seq=2;Write-Snapshot $packet;Refuses {Read-GameplayCombatGuest $s ($now+2)}
 $burn.seq=1;$burn.rows=$rows[7..0];Write-Snapshot $packet;Refuses {Read-GameplayCombatGuest $s ($now+2)}
 $burn.rows=$rows;Write-Snapshot $packet
 Require ((Get-GameplayCombatCommands $s ($now+3)) -ceq '' -and $s.PendingBurnSinceUtcMs -eq $now) 'Heartbeat retried or renewed a pending burn.'
 $outcomes=foreach($item in $rows){[pscustomobject]@{token=$item.token;source=$item.source;remaining=$item.remaining;result='invalid_source';before=$null;after=$null}}
 $outcomes[0].result='damaged';$outcomes[0].before=100.;$outcomes[0].after=95.
 $outcomes[1].result='no_damage';$outcomes[1].before=95.;$outcomes[1].after=95.
 $outcomes[2].result='damage_unconfirmed';$outcomes[2].before=80.
 $outcomes[3].result='target_changed';$outcomes[4].result='stale_target'
 $receipt=[pscustomobject]@{schema=1;run=$id.Run;event='burn';result='applied';active=$true;seq=1;hit_ack=0;rows=$outcomes;
     timers_cancelled=$false;lock_policy_active=$true;lock_policy_restored=$false}
 foreach($wrong in @($null,$outcomes[0],$outcomes[0..6],$outcomes[7..0],($outcomes[0..6]+@($outcomes[0])))){
    $copy=$receipt.PSObject.Copy();$copy.rows=$wrong;Refuses {Accept-GameplayCombatReceipt $s $copy ($now+4)}
 }
 foreach($keys in @(@{seq='1'},@{seq=2},@{hit_ack=1},@{active=1},@{lock_policy_active=1},@{result='invalid_source'},@{run=('b'*32)})){
    $copy=$receipt.PSObject.Copy();foreach($key in $keys.Keys){$copy.$key=$keys[$key]}
    Refuses {Accept-GameplayCombatReceipt $s $copy ($now+4)}
 }
 foreach($keys in @(@{source='s2'},@{token='7'},@{remaining='20'},@{remaining=40},@{result='occluded'},@{before=0},@{after=0},
    @{result='damage_unconfirmed';before=1000001},@{result='no_damage';before=2;after=1},@{result='damaged';before=3;after=3})){
    $copy=$outcomes[7].PSObject.Copy();foreach($key in $keys.Keys){$copy.$key=$keys[$key]}
    $receipt.rows=$outcomes[0..6]+@($copy);Refuses {Accept-GameplayCombatReceipt $s $receipt ($now+4)}
 }
 $receipt.rows=$outcomes
 Require ($s.PendingBurn -and !$s.BurnAck -and !$s.BurnHitCount -and !$s.RecentBurns.Count -and $s.PendingHit -and !$s.HitAck -and
    (Get-GameplayCombatCommands $s ($now+5)) -ceq '') 'Malformed burn receipt partially committed or repeated a setter.'
 Accept-GameplayCombatReceipt $s $receipt ($now+6)
 Require ($s.BurnAck -eq 1 -and $s.PendingHit -and !$s.HitAck) 'Burn consumed independent melee.'
 Accept-GameplayCombatReceipt $s ([pscustomobject]@{schema=1;run=$id.Run;event='hit';result='damaged';active=$true;seq=1;hit_ack=1;before=95.;after=85.}) ($now+7)
 Accept-GameplayCombatReceipt $s $receipt ($now+8)
 $outcomes[0].after=94.;Refuses {Accept-GameplayCombatReceipt $s $receipt ($now+9)}
 $summary=Get-GameplayCombatHostState $s
 Require ($summary.Hits -eq 1 -and $summary.Damaged -eq 1 -and $summary.HitAck -eq 1 -and $summary.LastHit.after -eq 85. -and
    $summary.BurnCount -eq 1 -and $summary.BurnHitCount -eq 8 -and $summary.BurnDamageCount -eq 1 -and $summary.BurnRejectedCount -eq 6 -and
    !$summary.BurnPending -and $summary.RecentBurns.Count -eq 1 -and $summary.RecentBurns[0].rows[0].after -eq 95.) 'Burn receipt replay changed evidence or primary totals.'
 $packet.seq=4;$packet.hit=$null;$sword.remaining=120;Write-Snapshot $packet;Refuses {Get-GameplayCombatCommands $s ($now+10)}
 $sword.remaining=140;Write-Snapshot $packet
 Require ((Get-GameplayCombatCommands $s ($now+10)) -ceq '' -and !$s.GuestIdle) 'Already acknowledged burn was repeated or treated as idle.'
 $burn.seq=3;Write-Snapshot $packet;Refuses {Get-GameplayCombatCommands $s ($now+11)}
 $burn.seq=2;$burn.rows=@($flame);$packet.seq=5;Write-Snapshot $packet
 Require ((Get-GameplayCombatCommands $s ($now+301)) -notlike '*CombatBurn*' -and $s.BurnAck -eq 2 -and $s.BurnStaleCount -eq 1 -and !$s.PendingBurn) 'Stale fire sent native damage.'
 Accept-GameplayCombatReceipt $s ([pscustomobject]@{schema=1;run=$id.Run;event='sample';result='sampled';active=$true;seq=1;actors=@();hit_ack=1}) ($now+302)
 $published=Get-Content -LiteralPath $s.HostFile -Raw|ConvertFrom-Json
 Require ($published.burn_ack -eq 2 -and $published.hit_ack -eq 1) 'Sample lost independent acknowledgements.'
 $receipt.hit_ack=1;$receipt.rows=@($outcomes[1])
 foreach($i in 3..35){
    $packet.seq++;$burn.seq=$i;Write-Snapshot $packet
    Require ((Get-GameplayCombatCommands $s ($now+303+$i)).Equals("MineCome.GameplayCombatBurn('$($id.Run)',$i,1,'10000000:$($arrow):80:0.03125')")) 'One-row burn command differs.'
    $receipt.seq=$i;Accept-GameplayCombatReceipt $s $receipt ($now+304+$i)
 }
 $summary=Get-GameplayCombatHostState $s
 Require ($summary.BurnCount -eq 34 -and $summary.RecentBurns.Count -eq 32 -and $summary.RecentBurns[0].seq -eq 4 -and
    $summary.RecentBurns[-1].seq -eq 35 -and $summary.BurnStaleCount -eq 1) 'Native burn receipt history not bounded or ordered.'
 $packet.seq++;$burn.seq=36;Write-Snapshot $packet
 $null=Get-GameplayCombatCommands $s ($now+350)
 $packet.seq++;$packet.PSObject.Properties.Remove('burn');Write-Snapshot $packet
 Require ((Get-GameplayCombatCommands $s ($now+351)) -ceq '' -and $s.PendingBurn -and $s.GuestIdle) 'Missing burn field released a setter or disabled the idle cache.'
 Refuses {Get-GameplayCombatCommands $s ($now+1851)}
 $receipt.seq=36;Refuses {Accept-GameplayCombatReceipt $s $receipt ($now+1851)}
 Require ($s.BurnAck -eq 35 -and $s.PendingBurn -and $s.PendingBurnSinceUtcMs -eq $now+350) 'Ambiguous burn retired or deadline changed.'
}
function Test-SwordSweep{
 $packet=$valid|ConvertTo-Json -Depth 8 -Compress|ConvertFrom-Json -Depth 8
 $h=$packet.hit
 $feet=[pscustomobject]@{x=.125;y=-.25;z=-.0625}
 $one=[pscustomobject]@{token=2;damage_mc=2.5;damage_fraction=.125}
 $h|Add-Member -NotePropertyName sweep_feet -NotePropertyValue $feet
 Write-Snapshot $packet;Refuses {Read-GameplayCombatSnapshot $file $id $now}
 $h|Add-Member -NotePropertyName sweep -NotePropertyValue @($one)
 foreach($material in 'wooden','stone','iron','golden','diamond','netherite'){
    $h.weapon="minecraft:$($material)_sword";Write-Snapshot $packet
    Require ((Read-GameplayCombatSnapshot $file $id $now).hit.sweep.Count -eq 1) 'Valid sword sweep rejected.'
 }
 foreach($bad in 'minecraft:iron_axe','minecraft:trident','custom:iron_sword','minecraft:Iron_sword',"minecraft:iron_sword$([char]10)","minecraft:iron_$([char]0)sword"){
    $h.weapon=$bad;Write-Snapshot $packet;Refuses {Read-GameplayCombatSnapshot $file $id $now}
 }
 $h.weapon='minecraft:iron_sword'
 $h|Add-Member -NotePropertyName riptide -NotePropertyValue $true
 foreach($weapon in 'minecraft:trident','minecraft:iron_sword'){
    $h.weapon=$weapon;Write-Snapshot $packet;Refuses {Read-GameplayCombatSnapshot $file $id $now}
 }
 $h.PSObject.Properties.Remove('riptide')
 $raw=$packet|ConvertTo-Json -Depth 8 -Compress
 foreach($bad in @($raw.Replace('"sweep":','"Sweep":'),$raw.Replace('"sweep":','"swe\u0065p":[],"sweep":'),
     $raw.Replace('"token":2','"token":2,"token":2'),$raw.Replace('"x":0.125','"x":1e999'))){
    Require (!$bad.Equals($raw)) 'Sweep substitution failed.'
    Refuses {ConvertFrom-GameplayCombatSnapshot $bad $id $now}
 }
 $h.PSObject.Properties.Remove('sweep_feet');Write-Snapshot $packet;Refuses {Read-GameplayCombatSnapshot $file $id $now}
 $h|Add-Member -NotePropertyName sweep_feet -NotePropertyValue $feet
 foreach($bad in @($null,@{x=0;y=0},@{x=0;y=0;z=0;q=0},@{x='0';y=0;z=0},@{x=0;y=$false;z=0},
        @{x=.25;y=.25;z=0},@{x=0;y=0;z=1.901},@{x=0;y=0;z=-1.001},@{x=0;y=0;z=10000000})){
    $h.sweep_feet=$bad;Write-Snapshot $packet;Refuses {Read-GameplayCombatSnapshot $file $id $now}
 }
 $h.sweep_feet=$feet
 $targets=@($one)+@(foreach($token in 3,4,5,6,7,10000000){[pscustomobject]@{token=$token;damage_mc=1000.;damage_fraction=50.}})
 foreach($bad in @($null,$one,@(),@($one,$one),($targets+@([pscustomobject]@{token=8;damage_mc=1.;damage_fraction=.05})),
       @(@{token=2;damage_fraction=.125}),@(@{token=2;damage_mc=2.5;damage_fraction=.125;extra=1}))){
    $h.sweep=$bad;Write-Snapshot $packet;Refuses {Read-GameplayCombatSnapshot $file $id $now}
 }
 $h.sweep=@($one)
 foreach($key in 'token','damage_mc','damage_fraction'){
    $saved=$one.$key
    foreach($bad in $null,$true,0,-1,1,2.125,10000001,[string]$saved){
        $one.$key=$bad;Write-Snapshot $packet;Refuses {Read-GameplayCombatSnapshot $file $id $now}
    }
    $one.$key=$saved
 }
 $h.sweep=$targets;Write-Snapshot $packet
 $s=New-GameplayCombatState $id $dir ($now+10000)
 $s.BeginSent=$true;$s.Begin=[pscustomobject]@{result='ready'};$s.LastSendUtcMs=$now;$s.SampleTimes[1L]=$now
 $expected="MineCome.GameplayCombatHit('$($id.Run)',1,1,1,0.1,0,0,1.6,0,1.7,1.6,nil,0.125,-0.25,-0.0625,'2:0.125;3:50;4:50;5:50;6:50;7:50;10000000:50')"
 $culture=[Globalization.CultureInfo]::CurrentCulture
 try{
    [Globalization.CultureInfo]::CurrentCulture=[Globalization.CultureInfo]::GetCultureInfo('de-DE')
    Require ((Get-GameplayCombatCommands $s $now).Equals($expected)) 'Sweep command changed order, decimal format or optional arguments.'
 }finally{[Globalization.CultureInfo]::CurrentCulture=$culture}
 Require ((Get-GameplayCombatCommands $s ($now+1)) -ceq '') 'Pending sweep replayed.'
 $one.token=8;Write-Snapshot $packet;Refuses {Get-GameplayCombatCommands $s ($now+2)}
 $packet.seq=2;Write-Snapshot $packet;Refuses {Read-GameplayCombatGuest $s ($now+3)}
 Require ($s.GuestSequence -eq 1 -and $s.PendingHit.sweep[0].token -eq 2 -and $s.PendingSinceUtcMs -eq $now) 'Changed sweep replaced pending state.'
 $one.token=2;Write-Snapshot $packet
 Require ((Get-GameplayCombatCommands $s ($now+4)) -ceq '') 'New guest snapshot retried a pending sweep.'
 $rows=@(foreach($target in $targets){[pscustomobject]@{token=$target.token;result='occluded';before=$null;after=$null}})
 $rows[0].result='damaged';$rows[0].before=20.;$rows[0].after=15.
 $rows[1].result='no_damage';$rows[1].before=20.;$rows[1].after=20.
 $rows[2].result='damage_unconfirmed';$rows[2].before=20.
 $rows[3].result='target_changed';$rows[4].result='stale_target';$rows[5].result='view_changed'
 $receipt=[pscustomobject]@{schema=1;run=$id.Run;event='hit';result='damaged';active=$true;seq=1;hit_ack=1;before=100.;after=90.;
     timers_cancelled=$false;lock_policy_active=$true;lock_policy_restored=$false;locked_before=$null;locked_after=$false;sweep=$rows}
 $missing=$receipt.PSObject.Copy();$missing.PSObject.Properties.Remove('sweep')
 Refuses {Accept-GameplayCombatReceipt $s $missing ($now+5)}
 foreach($bad in @($null,@(),$rows[0],$rows[0..5],$rows[6..0],($rows+@($rows[0])))){
    $copy=$receipt.PSObject.Copy();$copy.sweep=$bad;Refuses {Accept-GameplayCombatReceipt $s $copy ($now+5)}
 }
 foreach($bad in @(@{seq='1'},@{hit_ack=$true},@{active='true'},@{after=100.},@{extra=1},@{result='no_damage';after=100.},
                   @{result='damage_unconfirmed'},@{result='stale_target';before=$null;after=$null})){
    $copy=$receipt.PSObject.Copy();$copy|Add-Member -NotePropertyMembers $bad -Force
    Refuses {Accept-GameplayCombatReceipt $s $copy ($now+5)}
 }
 foreach($bad in @(@{token=2},@{token='10000000'},@{result='wrong'},@{result='occluded' + [char]0},@{result='damaged'},
                   @{before=0},@{after=0},@{extra=0},@{result='damage_unconfirmed';before='20'},@{result='damage_unconfirmed';after=1000001})){
    $copy=$rows[-1].PSObject.Copy();$copy|Add-Member -NotePropertyMembers $bad -Force
    $receipt.sweep=$rows[0..5]+@($copy);Refuses {Accept-GameplayCombatReceipt $s $receipt ($now+6)}
 }
 $receipt.sweep=$rows
 $rows[1].after=19.;Refuses {Accept-GameplayCombatReceipt $s $receipt ($now+6)};$rows[1].after=20.
 $rows[0].after=20.;Refuses {Accept-GameplayCombatReceipt $s $receipt ($now+6)};$rows[0].after=15.
 foreach($outcome in 'out_of_reach','occlusion_unknown'){
    $rows[-1].result=$outcome;Assert-GameplayMeleeReceipt $s $receipt
 }
 $rows[-1].result='occluded'
 Require (!$s.HitAck -and $s.PendingHit -and !$s.SweepHitCount -and !$s.HitCount -and !$s.LastHit -and
     (Get-GameplayCombatCommands $s ($now+7)) -ceq '') 'Partial or ambiguous sweep acknowledged or retried.'
 Accept-GameplayCombatReceipt $s $receipt ($now+8)
 Require ($s.SwordMask -eq 3) 'Only the primary and one confirmed secondary can ignite.'
 Require ($s.HitMask -eq 3) 'Hit feedback must skip every unconfirmed secondary.'
 Refuses {Accept-GameplayCombatReceipt $s $receipt ($now+9)}
 $rows[0].after=0.
 $summary=Get-GameplayCombatHostState $s
 Require ($summary.Hits -eq 1 -and $summary.Damaged -eq 1 -and !$summary.Rejected -and $summary.HitAck -eq 1 -and
     $summary.SweepHitCount -eq 7 -and $summary.SweepDamageCount -eq 1 -and $summary.SweepRejectedCount -eq 5 -and
     $summary.LastHit.sweep[0].after -eq 15. -and !$s.PendingHit -and (Get-GameplayCombatCommands $s ($now+10)) -ceq '') 'Sweep evidence or counters differ.'
 # A primary with no damage never carries a secondary outcome. Unrequested
 # rows must likewise fail on a plain hit, even if their health is plausible.
 $packet.seq=3;$h.seq=2;$h.sweep=@($one);Write-Snapshot $packet
 Require ((Get-GameplayCombatCommands $s ($now+11)).EndsWith("'2:0.125')")) 'Single bystander lost.'
 $missing.seq=2;$missing.hit_ack=2;$missing.result='no_damage';$missing.after=100.
 Accept-GameplayCombatReceipt $s $missing ($now+12)
 Require (!$s.SwordMask) 'An immune target cannot inherit an earlier ignition.'
 Require (!$s.HitMask) 'An immune target cannot inherit hit particles.'
 $packet.seq=4;$h.seq=3;$h.PSObject.Properties.Remove('sweep');$h.PSObject.Properties.Remove('sweep_feet');Write-Snapshot $packet
 Require ((Get-GameplayCombatCommands $s ($now+13)) -like '*CombatHit*') 'Plain hit after sweep missing.'
 $receipt.seq=3;$receipt.hit_ack=3;Refuses {Accept-GameplayCombatReceipt $s $receipt ($now+14)}
 $missing.seq=3;$missing.hit_ack=3;$missing.result='damage_unconfirmed';$missing.after=$null
 Accept-GameplayCombatReceipt $s $missing ($now+15)
 Require ($s.HitCount -eq 3 -and $s.RejectedCount -eq 1 -and $s.SweepHitCount -eq 7 -and
     (Get-GameplayCombatCommands $s ($now+16)) -ceq '') 'Unconfirmed damage retried or changed secondary counters.'
 $packet.seq=5;$h.seq=4;Write-Snapshot $packet
 $null=Get-GameplayCombatCommands $s ($now+17)
 $missing.seq=4;$missing.hit_ack=4;$missing.result='no_damage';$missing.after=100.005
 Accept-GameplayCombatReceipt $s $missing ($now+18)
 Require ($s.HitAck -eq 4 -and $s.DamageCount -eq 1 -and $s.RejectedCount -eq 1) 'Ordinary no-damage sampling tolerance changed.'
 $packet.seq=6;$h.seq=5;$h|Add-Member -NotePropertyName sweep_feet -NotePropertyValue $feet
 $h|Add-Member -NotePropertyName sweep -NotePropertyValue @($one);Write-Snapshot $packet
 $null=Get-GameplayCombatCommands $s ($now+19)
 $receipt.seq=5;$receipt.hit_ack=5;$receipt.sweep=@([pscustomobject]@{token=2;result='damage_unconfirmed';before=$null;after=$null})
 Accept-GameplayCombatReceipt $s $receipt ($now+20)
 Require ($s.LastHit.sweep -is [Array] -and $s.LastHit.sweep.Count -eq 1 -and $s.SweepHitCount -eq 8 -and
     $s.SweepRejectedCount -eq 6 -and $s.DamageCount -eq 2 -and (Get-GameplayCombatCommands $s ($now+21)) -ceq '') 'Ambiguous single target repeated or lost.'
 $packet.seq=7;$h.seq=6;$packet.utc_ms=$now+301;Write-Snapshot $packet
 Require ((Get-GameplayCombatCommands $s ($now+301)) -notlike '*CombatHit*' -and $s.HitAck -eq 6 -and
     $s.LastHit.result -ceq 'stale_source' -and $s.SweepHitCount -eq 8) 'Stale sweep created a secondary hit.'
}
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
 Test-CombatOutfit
 Test-CombatCreativePolicy
 Test-CombatBurn
 Test-SwordSweep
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
 Require (($idle|ConvertTo-Json -Depth 8 -Compress) -ceq $idleText) 'Idle fields or types changed.'
 Require ((ConvertFrom-GameplayCombatSnapshot $idleText $id ($now-50)).seq -eq 1 -and
  $null -eq (ConvertFrom-GameplayCombatSnapshot $idleText $id ($now+501))) 'Fresh idle skew or expiry changed.'
 foreach($bad in @(
  $idleText.Replace('"schema":1','"schema":true'),
  $idleText.Replace('"seq":1','"seq":1.00000000000000001'),
  $idleText.Replace('"seq":1','"seq":"1"'),
  $idleText.Replace('"hit":null','"hit":null,"h\u0069t":null'),
  $idleText.Replace('"hurt_ack":0','"hurt_ack":0,"other":0'),
  $idleText.Replace('"hurt_ack":0','"hurt_ack":-1'),
  $idleText.Replace('"hurt_ack":0','"hurt_ack":0.00000000000000000001'),
  $idleText.Replace('"hurt_ack":0','"hURT_ack":0'),
  $idleText.Replace('"hit":null','"hit":null,"burn":null'),
  $idleText.Replace('"target_pid":123','"target_pid":"123"'))){
    Require ($bad -cne $idleText) 'Expected an altered combat fixture.'
    Refuses {ConvertFrom-GameplayCombatSnapshot $bad $id $now}
 }
 Refuses {ConvertFrom-GameplayCombatSnapshot $idleText $id ($now-51)}
 [IO.File]::WriteAllText($file,' '*8193)
 Refuses {Read-GameplayCombatText $file}
 [IO.File]::WriteAllText($file,$idleText)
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
 Require (!$published.PSObject.Properties['burn_ack']) 'Pre-burn session changed legacy sample fields.'
 Require (!$published.PSObject.Properties['talk_token']) 'Prompt leaked into a session with no dialogue.'
 $hinted=New-GameplayCombatState $id $dir ($now+10000);$hinted.Sequence=2
 $sample=[ordered]@{schema=1;run=$id.Run;event='sample';result='sampled';active=$true;seq=1;actors=@($actor);hit_ack=0;talk_token=1;talk_key='ui_a'}
 Refuses {Accept-GameplayCombatReceipt $hinted ([pscustomobject]$sample) $now}
 $hinted.TalkEnabled=$true;$hinted.ActorNames=@{ui_a='Smith'}
 foreach($bad in 2,'1',1.1,$null){
    $sample.talk_token=$bad;Refuses {Accept-GameplayCombatReceipt $hinted ([pscustomobject]$sample) $now}
 }
 $sample.talk_token=1;$actor.alive=$false
 Refuses {Accept-GameplayCombatReceipt $hinted ([pscustomobject]$sample) $now};$actor.alive=$true
 foreach($bad in 'a"b','a b',('x'*129),5,$null){
    $sample.talk_key=$bad;Refuses {Accept-GameplayCombatReceipt $hinted ([pscustomobject]$sample) $now}
 }
 $sample.talk_key='ui_a'
 $native=[MineCome.Probes.GameplayCameraReply]::DecodeCombat(($sample|ConvertTo-Json -Depth 4 -Compress))
 Accept-GameplayCombatReceipt $hinted $native $now
 $hint=Get-Content -LiteralPath $hinted.HostFile -Raw|ConvertFrom-Json
 Require ($hint.talk_token -eq 1 -and $hint.talk_name -ceq 'Smith') 'Native talk prompt did not reach this actor.'
 $sample.seq=2;$sample.Remove('talk_token');$sample.Remove('talk_key')
 Accept-GameplayCombatReceipt $hinted ([pscustomobject]$sample) ($now+100)
 $hint=Get-Content -LiteralPath $hinted.HostFile -Raw|ConvertFrom-Json
 Require (!$hint.PSObject.Properties['talk_token'] -and !$hint.PSObject.Properties['talk_name'] -and $hinted.TalkSamples -eq 1) 'Stale prompt.'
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
 # Only the exact detached rotation may omit a slow, hit-free anchor.
 $reader.RotationDialogueHeartbeat=$true
 $gear=$reader.EpochRoot+'/000003/eventlog_outfit.json'
 [IO.File]::WriteAllText($gear,'[{"cause":{"name":"PlayerOutfitChanged"}}]')
 Accept-GameplayIncomingReceipt $timed ([pscustomobject]@{schema=1;run=$id.Run;event='closed_segment';sequence=4;native_clock_ms=1810.;closed_path=$reader.EpochRoot+'/000003/';next_path=$reader.EpochRoot+'/000004/'}) ($now+1103)
 Require (!$reader.RotationDialogueHeartbeat -and $reader.Closed.Peek().DialogueHeartbeat) 'Menu grant lost or leaked into the next rotation.'
 Require ((Get-GameplayIncomingCommands $timed ($now+1108)) -like '*IncomingRotate*') 'Slow menu blocked the following clean close.'
 Accept-GameplayIncomingReceipt $timed ([pscustomobject]@{schema=1;run=$id.Run;event='closed_segment';sequence=5;native_clock_ms=1920.;closed_path=$reader.EpochRoot+'/000004/';next_path=$reader.EpochRoot+'/000005/'}) ($now+1133)
 Update-GameplayIncomingEpochs $timed ($now+1154)
 $summary=Get-GameplayIncomingHostState $timed
 Require ($summary.OmittedDialogueAnchors -eq 1 -and $summary.SourceFiles.Count -eq 1 -and $summary.ClockAnchors[-1].NativeClockMs -eq 1920 -and
          $summary.ClockAnchors.NativeClockMs -notcontains 1810 -and !$summary.Events -and !$reader.Closed.Count) 'Menu transition lost file evidence or misdated damage.'
 [IO.File]::WriteAllText($gear,'[]')
 $null=Get-GameplayIncomingCommands $timed ($now+1360)
 Accept-GameplayIncomingReceipt $timed ([pscustomobject]@{schema=1;run=$id.Run;event='closed_segment';sequence=6;native_clock_ms=2200.;closed_path=$reader.EpochRoot+'/000005/';next_path=$reader.EpochRoot+'/000006/'}) ($now+1380)
 Refuses {Update-GameplayIncomingEpochs $timed ($now+1405)}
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
 $early.BurnAck=1
 Write-GameplayCombatSnapshot $early ($now+415)
 $base=Get-Content -LiteralPath $early.HostFile -Raw|ConvertFrom-Json
 $p=$incoming.Incoming.Pending[0];$duplicate=$p.PSObject.Copy();$duplicate.Actor=$p.Actor.PSObject.Copy()
 $early.Incoming.Pending.Add($duplicate);$early.Incoming.HurtSequence=1;$early.Incoming.UnpublishedHurt=$true
 Send-GameplayCombatPendingHurt $early ($now+440)
 Require ($early.Incoming.Appends -eq 0) 'Recreated actor qualified for fast delivery.'
 $early.Incoming.Pending[0]=$p;$early.HitAck=1
 Send-GameplayCombatPendingHurt $early ($now+440)
 Require ($early.Incoming.Appends -eq 0) 'Changed ACK qualified for fast delivery.'
 $early.HitAck=0;$early.BurnAck=2
 Send-GameplayCombatPendingHurt $early ($now+440)
 Require ($early.Incoming.Appends -eq 0 -and $early.Incoming.EmptyCombatPacket.burn_ack -eq 1) 'Hurt append changed or reused an obsolete burn ACK.'
 $early.BurnAck=1
 Require ((Get-GameplayCombatCommands $early ($now+441)) -ceq '' -and $early.Incoming.Appends -eq 1 -and !$early.Incoming.UnpublishedHurt) 'Fresh hurt waited for a new sample.'
 $append=Get-Content -LiteralPath $early.HostFile -Raw|ConvertFrom-Json
 Require ($append.hurt_append -and $append.hurts.Count -eq 1 -and $append.hurts[0].source_utc_ms -eq $now+350 -and $append.utc_ms -eq $base.utc_ms -and $append.seq -eq $base.seq -and
  $append.hit_ack -eq $base.hit_ack -and $append.burn_ack -eq $base.burn_ack -and ($append.actors|ConvertTo-Json -Compress) -ceq ($base.actors|ConvertTo-Json -Compress)) 'Hurt append changed actor sample, ACK or native source time.'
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
 # Tachov lost one identity line between complete actor pairs. Never
 # publish or refresh the orphan, including its target for the Talk prompt.
 $route.Incoming.Identity=$null
 $route.TalkEnabled=$true;$route.OutfitEnabled=$true
 $old=[IO.File]::ReadAllText($route.HostFile);$last=$route.LastSampleUtcMs
 $route.Sequence=321
 $who=[pscustomobject]@{schema=1;run=$id.Run;event='identity';seq=321;player_name='Dude';native_clock_ms=$clock+100;actors=@($proof)}
 $moved=$guest.PSObject.Copy();$moved.x+=2
 $gap=[pscustomobject]@{schema=1;run=$id.Run;event='sample';result='sampled';active=$true;seq=321;actors=@($moved);hit_ack=0;
     talk_token=321;talk_key='Traveller';outfit=[pscustomobject]@{code=5555;charisma=22;clothed=$true}}
 $bad=$gap.PSObject.Copy();$bad.talk_token=999
 Refuses {Accept-GameplayCombatReceipt $route $bad ($last+99)}
 Accept-GameplayCombatReceipt $route $gap ($last+100)
 Require ($route.PublishedSequence -eq 320 -and $route.LastSampleUtcMs -eq $last -and !$route.SampleTimes.ContainsKey(321L) -and
     $history[321].LastSample -eq 320 -and $history[321].Actor.x -eq $guest.x -and !$route.TalkToken -and !$route.TalkSamples -and
     $route.OutfitChanges -eq 1 -and $route.LastOutfit.code -eq 5555 -and [IO.File]::ReadAllText($route.HostFile) -ceq $old) 'An orphan leaked state or lost an outfit change.'
 Refuses {Accept-GameplayCombatReceipt $route $gap ($last+101)}
 Refuses {Accept-GameplayIncomingReceipt $route $who ($last+102)}
 $route.Sequence=323;$who.seq=322;$who.native_clock_ms+=100;$gap.seq=322
 $gap.PSObject.Properties.Remove('outfit')
 Accept-GameplayIncomingReceipt $route $who ($last+200)
 $conflict=$gap.PSObject.Copy();$conflict.seq=323
 Refuses {Accept-GameplayCombatReceipt $route $conflict ($last+200)}
 Accept-GameplayCombatReceipt $route $gap ($last+200)
 Require ($route.PublishedSequence -eq 322 -and $history[321].Actor.x -eq $moved.x -and $route.TalkToken -eq 321 -and
     $route.TalkSamples -eq 1 -and $route.Incoming.UnpairedSamples -eq 1 -and $route.Incoming.LastUnpairedSequence -eq 321 -and
     $route.OutfitChanges -eq 1 -and !$route.Incoming.Identity) 'Next complete actor pair did not recover.'
 # Consecutive losses still exhaust the outstanding sample budget.
 foreach($n in 323..326){
     $route.Sequence=$n;$gap.seq=$n
     Accept-GameplayCombatReceipt $route $gap ($last+300)
 }
 $route.BeginSent=$true;$route.Begin=$true;$route.Incoming.LastRotateUtcMs=$last+300
 $route.SnapshotFile=Join-Path $dir 'missing-guest.json'
 $expired=$false
 try{$null=Get-GameplayCombatCommands $route ($last+310)}catch{if($_.Exception.Message -cne 'Native combat samples expired.'){throw};$expired=$true}
 Require ($expired -and $route.LastSampleUtcMs -eq ($last+200)) 'Repeated missing identities renewed the combat lease.'
 'PASS combat host strict identity, independent fire ticks, numeric bounds, ordered sword sweeps, Riptide contacts, duplicates, stale/replayed attack, atomic publication and cleanup (no game/network)'
}finally{
 $resolved=[IO.Path]::GetFullPath($dir);$tempRoot=[IO.Path]::GetFullPath([IO.Path]::GetTempPath()).TrimEnd('\')+'\'
 if(-not $resolved.StartsWith($tempRoot,[StringComparison]::OrdinalIgnoreCase) -or [IO.Path]::GetFileName($resolved) -notlike 'minecome-combat-*'){throw 'Unexpected test cleanup directory.'}
 Remove-Item -LiteralPath $resolved -Recurse -Force
}
