#Requires -Version 7.3
$ErrorActionPreference='Stop';Set-StrictMode -Version Latest
. (Join-Path $PSScriptRoot 'GameplayCombatHost.ps1')
$dir=Join-Path ([IO.Path]::GetTempPath()) ('minecome-projectiles-'+[guid]::NewGuid().ToString('N'));[void][IO.Directory]::CreateDirectory($dir)
$id=[pscustomobject]@{Run='a'*32;WorldId='11111111-1111-4111-8111-111111111111';Pid=123;Start='133456789012345678';PatchRun='b'*32;PatchHash='c'*64}
$now=[DateTimeOffset]::UtcNow.ToUnixTimeMilliseconds();$file=Join-Path $dir 'projectiles.json';$checks=0
function Require([bool]$condition,[string]$message){$script:checks++;if(-not $condition){throw $message}}
function Refuses([scriptblock]$action){$failed=$false;try{& $action|Out-Null}catch{$failed=$true};Require $failed 'Invalid projectile payload accepted.'}
$request=[ordered]@{operation='trace';projectile='d'*32;segment=1;from=@{x=120.;y=2040.;z=57.6};to=@{x=120.;y=2043.;z=57.6};actor_token=0;damage_mc=0.;damage_fraction=0.}
$document=[ordered]@{schema=1;kind='minecome_gameplay_projectiles_guest_v1';run=$id.Run;world_id=$id.WorldId;target_pid=$id.Pid;target_start_filetime=$id.Start;patch_run=$id.PatchRun;patch_sha256=$id.PatchHash;seq=1;utc_ms=$now;request=$request}
function Write-Request{[IO.File]::WriteAllText($file,($document|ConvertTo-Json -Depth 8 -Compress))}
function Receipt([string]$Result='clear'){
    [pscustomobject]@{schema=1;run=$id.Run;event=('projectile_'+$request.operation);active=$true;seq=$document.seq;projectile=$request.projectile;segment=$request.segment;result=$Result;reason='';actor_token=0;contact=[pscustomobject]@{x=120.;y=2043.;z=57.6};normal=[pscustomobject]@{x=0.;y=0.;z=0.};actor=$null;before=$null;after=$null}
}
function New-ActorContact{
    $a=Receipt 'actor';$a.actor_token=1;$a.contact.y=$request.to.y-1.;$a.normal.y=-1.
    $a.actor=[pscustomobject]@{token=1;x=120.;y=$a.contact.y;z=56.;width=.6;height=1.8;health=100.;max_health=100.;alive=$true}
    return $a
}
function Test-GameplayProjectileRetirement{
    $s=New-GameplayProjectilesState $id $dir
    $r=[ordered]@{operation='trace';projectile='1'*32;segment=1;from=@{x=120.;y=2040.;z=57.6};to=@{x=120.;y=2043.;z=57.6};actor_token=0;damage_mc=0.;damage_fraction=0.}
    $request=$r
    $document=[ordered]@{schema=1;kind='minecome_gameplay_projectiles_guest_v1';run=$id.Run;world_id=$id.WorldId;target_pid=$id.Pid;target_start_filetime=$id.Start;patch_run=$id.PatchRun;patch_sha256=$id.PatchHash;seq=1;utc_ms=$now;request=$request}
    $first=$r.projectile
    Write-Request;$null=Get-GameplayProjectileCommands $s $now
    Accept-GameplayProjectileReceipt $s (New-ActorContact) ($now+1)
    $document.seq=2;$document.utc_ms=$now+2;$r.projectile='2'*32
    foreach($bad in @(@{v=$null},@{v=@()},@{v=$first},@{v=@($first,$first)},@{v=@($first,('7'*32))},@{v=@($first+"`n")},@{v=@($r.projectile)},@{v=@(1..17|ForEach-Object {$_.ToString('x32')})})){
        $r.retired=$bad.v;Write-Request;Refuses {Get-GameplayProjectileCommands $s ($now+2)}
    }
    Require ($s.TraceGrants.ContainsKey($first) -and $s.Trajectories[$first].Open -and $s.LastSequence -eq 1) 'A bad list released a valid contact.'
    $r.retired=@($first);Write-Request
    $command=Get-GameplayProjectileCommands $s ($now+2)
    Require ($command.EndsWith(",nil,nil,nil,nil,'$first')") -and !$s.TraceGrants.ContainsKey($first) -and
        !$s.Trajectories[$first].Open) 'Unprofiled launch failed to release an intercepted weapon grant.'
    Require ((Get-GameplayProjectileCommands $s ($now+3)) -ceq '') 'Retirement resent.'
    Accept-GameplayProjectileReceipt $s (Receipt) ($now+4)
    $document.seq=3;$document.utc_ms=$now+5;$second=$r.projectile;$r.projectile=$first
    $r.Remove('retired');$r.operation='impact';$r.actor_token=1;$r.damage_mc=7.;$r.damage_fraction=.35
    Write-Request;Refuses {Get-GameplayProjectileCommands $s ($now+5)}
    $r.operation='trace';$r.actor_token=0;$r.damage_mc=0.;$r.damage_fraction=0.
    $r.projectile='3'*32;$r.profile='throw';$r.retired=@($second)
    Write-Request
    Require ((Get-GameplayProjectileCommands $s ($now+5)).EndsWith(",'throw',nil,nil,nil,'$second')")) 'Profile launch retired the wrong segment.'
    Accept-GameplayProjectileReceipt $s (Receipt) ($now+6)
    $document.seq=4;$document.utc_ms=$now+7
    $third=$r.projectile;$r.projectile='4'*32;$r.retired=@($third);$r.motion=@{x=.1;y=0.;z=0.}
    Write-Request
    Require ((Get-GameplayProjectileCommands $s ($now+7)).EndsWith(",'throw',0.1,0,0,'$third')")) 'Moving launch lost its retirement list.'
    Accept-GameplayProjectileReceipt $s (Receipt) ($now+8)
    $r.Remove('motion');$r.segment=2;$document.seq=5;$document.utc_ms=$now+9
    Write-Request;Refuses {Get-GameplayProjectileCommands $s ($now+9)}
    $r.Remove('retired');$r.projectile=$third
    Write-Request;Refuses {Get-GameplayProjectileCommands $s ($now+9)}
    Stop-GameplayProjectilesHost $s
}
function Refuse-RequestFile{Write-Request;Refuses {Read-GameplayProjectileRequest $file $id $now}}
function Test-TraceInput{
    $r=$document.request
    foreach($bad in @('','Throw','throw ','arrow','ender_pearl','throw,0,0,0',"throw');","th$([char]0)row","po$([char]173)tion","experience$([char]10)",$true,2,$null,@('throw'),@{profile='throw'})){
        $r.profile=$bad;Refuse-RequestFile
    }
    $r.profile='throw'
    foreach($bad in @('Trace','impact',"trace$([char]10)","tra$([char]0)ce",$true,@('trace'))){
        $r.operation=$bad;Refuse-RequestFile
    }
    $r.operation='trace';$r.actor_token=1;Refuse-RequestFile;$r.actor_token=0
    $r.projectile=('d'*32)+[char]10;Refuse-RequestFile;$r.projectile='d'*32
    $r.damage_mc=1.;$r.damage_fraction=.05;Refuse-RequestFile
    $r.operation='impact';$r.actor_token=1;Refuse-RequestFile
    $r.motion=@{x=0.;y=0.;z=0.};Refuse-RequestFile
    $r.Remove('profile');Refuse-RequestFile
    $r.operation='trace';$r.actor_token=0;$r.damage_mc=0.;$r.damage_fraction=0.;Refuse-RequestFile
    $r.profile='throw';$r.segment=2;Refuse-RequestFile;$r.segment=1
    foreach($bad in @($null,$false,1,'0,0,0',@{x=0.;y=0.},@{x=0.;y=0.;z=0.;foo=1},@{X=0.;y=0.;z=0.},
        @{x='0';y=0.;z=0.},@{x=0.;y=$false;z=0.},@{x=0.;y=0.;z=[double]::NaN},@{x=0.;y=[double]::PositiveInfinity;z=0.},
        @{x=.400000002;y=0.;z=0.},@{x=.3;y=-.3;z=0.},@{x=0.;y=0.;z=.650001},@{x=0.;y=0.;z=-.650001})){
        $r.motion=$bad;Refuse-RequestFile
    }
    $r.motion=@{x=.400000001;y=0.;z=-.65};Write-Request
    $parsed=Read-GameplayProjectileRequest $file $id $now
    Require ($parsed.request.motion.x -eq .400000001 -and $parsed.request.motion.z -eq -.65) 'Launch motion tolerance or signed Z was lost.'
    $json=$document|ConvertTo-Json -Depth 8 -Compress
    foreach($bad in @($json.Replace('"profile":','"Profile":'),$json.Replace('"profile":','"profile\u0000":'),
        $json.Replace('"profile":','"profile,motion":'),$json.Replace('"profile":','"profile":"throw","profile":'),
        $json.Replace('"motion":','"Motion":'),$json.Replace('"motion":','"motion":{},"motion":'),
        $json.Replace('"x":0.400000001','"x":0,"x":0.400000001'),('['+$json+']'))){
        Require (!$bad.Equals($json)) 'Profile fixture substitution did not take effect.'
        [IO.File]::WriteAllText($file,$bad);Refuses {Read-GameplayProjectileRequest $file $id $now}
    }
    $r.Remove('motion');$r.Remove('profile')
    $document.profile='throw';Refuse-RequestFile;$document.Remove('profile')
    foreach($key in 'run','world_id','target_start_filetime','patch_run','patch_sha256','kind'){
        $value=$document[$key];$document[$key]=$true;Refuse-RequestFile
        $document[$key]=$value+[char]0;Refuse-RequestFile;$document[$key]=$value
    }
}
function Test-GlideLaunch {
    $request=[ordered]@{operation='trace';projectile='d'*32;segment=1;from=@{x=120.;y=2040.;z=57.6};to=@{x=120.;y=2044.5;z=57.6};actor_token=0;damage_mc=0.;damage_fraction=0.}
    $document=([hashtable]$document).Clone()
    $document.request=$request
    $s=New-GameplayProjectilesState $id $dir
    Refuse-RequestFile
    $request.profile='glide';Refuse-RequestFile
    foreach($bad in 1.3,4.01,-1.5){
        $request.motion=@{x=0.;y=$bad;z=0.};Refuse-RequestFile
    }
    $request.motion=@{x=0.;y=1.5;z=0.};$request.segment=2;Refuse-RequestFile
    $request.segment=1;Write-Request
    $combat=[pscustomobject]@{Failure=$null;Stopping=$false;Begin=$true;ExpiresUtcMs=$now+5000;Projectiles=$s;
        Blasts=[pscustomobject]@{LastSequence=0L;SnapshotFile=(Join-Path $dir 'unused-blast.json')}}
    $cmd=''
    $before=Get-GameplayCombatUrgentCommands $combat $now -SkipIncoming -SeparateGlide ([ref]$cmd)
    Require (!$before -and $s.Pending.seq -eq 1) 'A glide launch must be dispatched exactly once following its paired pose.'
    Require ($cmd.EndsWith("2044.5,57.6,'glide',0,1.5,0)")) 'Full boosted displacement and launch motion required.'
    $a=New-ActorContact
    Accept-GameplayProjectileReceipt $s $a ($now+3)
    Require ($s.TraceGrants.Count -eq 1) 'Gliding weapon cannot use its actor grant.'
    $document.seq=2;$document.utc_ms=$now+4
    $request.operation='impact';$request.actor_token=1;$request.damage_mc=5.;$request.damage_fraction=.25
    Refuse-RequestFile
    $request.Remove('motion');Write-Request
    $after=''
    $cmd=Get-GameplayCombatUrgentCommands $combat ($now+4) -SkipIncoming -SeparateGlide ([ref]$after)
    Require (!$after) 'A contact receipt must not wait for movement.'
    Require ($cmd.EndsWith(",1,1,0.25,'glide')")) 'Gliding actor impact lost its grant or damage.'
    $a.seq=2;$a.event='projectile_impact';$a.result='damaged';$a.before=100.;$a.after=75.;$a.actor.health=75.
    Accept-GameplayProjectileReceipt $s $a ($now+7)
    Require ($s.Impacts -eq 1 -and !$s.TraceGrants.Count) 'Glide impact was not consumed.'
    Stop-GameplayProjectilesHost $s
}
function Test-TraceProfile([string]$Name){
    $r=$document.request;$r.profile=$Name
    $r.from.y=2040.;$r.to.y=2043.;$r.segment=1;$document.seq=1;$document.utc_ms=$now
    $simple=New-GameplayProjectilesState $id $dir
    Write-Request
    $bare="MineCome.GameplayProjectileTrace('$($id.Run)',1,'$($r.projectile)',1,120,2040,57.6,120,2043,57.6,'$Name')"
    Require ((Get-GameplayProjectileCommands $simple $now).Equals($bare)) 'Profile-only launch lost its final argument.'
    $scenery=Receipt 'scenery';$scenery.normal.y=-1.
    Accept-GameplayProjectileReceipt $simple $scenery ($now+5)
    Require ($simple.Scenery -eq 1 -and !$simple.TraceGrants.Count) 'Profiled scenery created an actor grant.'
    Stop-GameplayProjectilesHost $simple

    $s=New-GameplayProjectilesState $id $dir
    $r.motion=@{x=.24;y=-.32;z=.65};Write-Request
    $culture=[Globalization.CultureInfo]::CurrentCulture
    try{
        [Globalization.CultureInfo]::CurrentCulture=[Globalization.CultureInfo]::GetCultureInfo('fr-FR')
        $command=Get-GameplayProjectileCommands $s $now
    }finally{[Globalization.CultureInfo]::CurrentCulture=$culture}
    Require ($command.Equals($bare.TrimEnd(')')+',0.24,-0.32,0.65)')) 'Launch motion was rounded, reordered or localized.'
    Require ((Get-GameplayProjectileCommands $s $now) -ceq '') 'Moving launch replayed.'
    $r.motion.x=.2;Write-Request;Refuses {Get-GameplayProjectileCommands $s $now}
    $r.motion.x=.24;$r.profile=if($Name -ceq 'throw'){'potion'}else{'throw'}
    Write-Request;Refuses {Get-GameplayProjectileCommands $s $now}
    $r.profile=$Name;Write-Request
    Accept-GameplayProjectileReceipt $s (Receipt 'clear') ($now+5)
    Require (!$s.TraceGrants.Count -and $s.Traces -eq 1) 'Clear trace granted damage.'

    $document.seq=2;$document.utc_ms=$now+10;$r.Remove('motion')
    $r.from.y=2043.;$r.to.y=2046.
    foreach($seg in 1,3){$r.segment=$seg;Write-Request;Refuses {Get-GameplayProjectileCommands $s ($now+10)}}
    $r.segment=2;$r.Remove('profile');Write-Request;Refuses {Get-GameplayProjectileCommands $s ($now+10)}
    $r.profile=if($Name -ceq 'throw'){'experience'}else{'throw'}
    Write-Request;Refuses {Get-GameplayProjectileCommands $s ($now+10)}
    $r.profile=$Name;Write-Request
    $next=Get-GameplayProjectileCommands $s ($now+10)
    Require ($next.Equals("MineCome.GameplayProjectileTrace('$($id.Run)',2,'$($r.projectile)',2,120,2043,57.6,120,2046,57.6,'$Name')")) 'Continuation lost the profile or reused motion.'
    $contact=New-ActorContact
    foreach($key in 'schema','event','projectile','result','run'){
        $bad=$contact.PSObject.Copy();$bad.$key=$true;Refuses {Accept-GameplayProjectileReceipt $s $bad ($now+15)}
        $bad.$key=([string]$contact.$key)+[char]0;Refuses {Accept-GameplayProjectileReceipt $s $bad ($now+15)}
    }
    foreach($key in 'profile','motion','targets','contacts','outcomes'){
        $bad=$contact.PSObject.Copy();$bad|Add-Member -NotePropertyName $key -NotePropertyValue $Name
        Refuses {Accept-GameplayProjectileReceipt $s $bad ($now+15)}
    }
    $bad=$contact.PSObject.Copy();$bad.result='damaged';$bad.before=100.;$bad.after=99.
    Refuses {Accept-GameplayProjectileReceipt $s $bad ($now+15)}
    $bad.result='rejected';$bad.reason='damage_unconfirmed';Refuses {Accept-GameplayProjectileReceipt $s $bad ($now+15)}
    $bad=$contact.PSObject.Copy();$bad.actor_token=2;Refuses {Accept-GameplayProjectileReceipt $s $bad ($now+15)}
    Accept-GameplayProjectileReceipt $s $contact ($now+15)
    Accept-GameplayProjectileReceipt $s $contact ($now+16)
    $proof=Get-Content -LiteralPath $s.HostFile -Raw|ConvertFrom-Json -Depth 8
    Require ($proof.utc_ms -eq $now+15 -and $proof.reply.actor.token -eq 1 -and $proof.reply.result -ceq 'actor' -and
        !$proof.reply.PSObject.Properties['profile'] -and !$proof.reply.PSObject.Properties['motion'] -and
        !$s.TraceGrants.Count -and $s.Actors -eq 1 -and $s.Traces -eq 2 -and !$s.Damaged) 'Contact did not preserve the read-only actor and reply contract.'
    Require ((Get-GameplayProjectileCommands $s ($now+16)) -ceq '') 'Acknowledged profile replayed.'
    $document.seq=3;$document.utc_ms=$now+20;$r.Remove('profile')
    $r.operation='impact';$r.actor_token=1;$r.damage_mc=7.;$r.damage_fraction=.35
    Write-Request;Refuses {Get-GameplayProjectileCommands $s ($now+20)}
    $r.operation='trace';$r.actor_token=0;$r.damage_mc=0.;$r.damage_fraction=0.
    $r.segment=3;Write-Request;Refuses {Get-GameplayProjectileCommands $s ($now+20)}
    $r.profile=$Name;Write-Request;Refuses {Get-GameplayProjectileCommands $s ($now+20)}
    $r.segment=1;Write-Request;Refuses {Get-GameplayProjectileCommands $s ($now+20)}
    $r.Remove('profile')
    Require ($s.Requests -eq 2 -and !$s.Pending -and !$s.Impacts) 'Rejected continuation consumed a sequence.'
    Stop-GameplayProjectilesHost $s
    Require (!$s.Trajectories.Count -and !$s.TraceGrants.Count) 'Trajectory state survived shutdown.'
}
function Test-RefusedThrow{
    $s=New-GameplayProjectilesState $id $dir
    $document.seq=1;$document.utc_ms=$now
    $r=$document.request;$r.profile='potion';$r.segment=1;$r.from.y=2040.;$r.to.y=2043.;Write-Request
    $null=Get-GameplayProjectileCommands $s $now
    $denied=Receipt 'rejected';$denied.reason='launch_changed';$denied.actor_token=1
    Refuses {Accept-GameplayProjectileReceipt $s $denied ($now+3)}
    $denied.actor_token=0;Accept-GameplayProjectileReceipt $s $denied ($now+3)
    Require ($s.Rejected -eq 1 -and !$s.TraceGrants.Count -and $s.LastReply.reply.reason -ceq 'launch_changed') 'Native refusal was dropped or granted contact.'
    $document.seq=2;$document.utc_ms=$now+5
    Write-Request;Refuses {Get-GameplayProjectileCommands $s ($now+5)}
    $r.Remove('profile');Write-Request;Refuses {Get-GameplayProjectileCommands $s ($now+5)}
    Stop-GameplayProjectilesHost $s
}
function New-PiercingTrace([int[]]$Tokens,[string]$Result='clear'){
    $reply=Receipt $Result
    $reply.contact.y=$request.to.y
    if($Result -ceq 'scenery'){$reply.contact.y-=.25;$reply.normal.y=-1.}
    $entries=@();$y=$request.from.y
    foreach($token in $Tokens){
        $y+=.4;$hit=New-ActorContact
        $hit.actor.token=$token;$hit.actor.y=$y;$hit.contact.y=$y
        $entries+=[pscustomobject]@{actor=$hit.actor;contact=$hit.contact}
    }
    $reply|Add-Member -NotePropertyName contacts -NotePropertyValue $entries
    return $reply
}
function New-PiercingTarget([int]$Token){
    [pscustomobject]@{actor_token=$Token;damage_mc=5.;damage_fraction=.25}
}
function New-PiercingOutcome([int]$Token){
    [pscustomobject]@{actor_token=$Token;result='damaged';reason='';before=100.;after=75.}
}
function New-ProfiledProjectileDocument([string]$Name){
    $doc=[ordered]@{}
    foreach($key in $script:document.Keys){$doc[$key]=$script:document[$key]}
    $doc.seq=1;$doc.utc_ms=$now
    $doc.request=[ordered]@{operation='trace';profile=$Name;projectile='5'*32;segment=1;from=@{x=120.;y=2040.;z=57.6};to=@{x=120.;y=2043.;z=57.6};actor_token=0;damage_mc=0.;damage_fraction=0.}
    return $doc
}
function Test-RocketTrace{
    $s=New-GameplayProjectilesState $id $dir
    $document=New-ProfiledProjectileDocument 'rocket';$request=$document.request;$rocket=$request.projectile
    foreach($step in 1.4499,1.7501,3.){$request.to.y=2040.+$step;Refuse-RequestFile}
    foreach($step in 1.45,1.75){
        $request.to.y=2040.+$step;Write-Request
        Require ((Read-GameplayProjectileRequest $file $id $now).request.profile -ceq 'rocket') 'Valid rocket step rejected.'
    }
    $request.to.y=2041.6
    foreach($bad in 'Rocket','rocket1',"rocket$([char]10)","roc$([char]0)ket",'rocket '){$request.profile=$bad;Refuse-RequestFile}
    $request.profile='rocket';$request.motion=@{x=0.;y=0.;z=0.};Refuse-RequestFile;$request.Remove('motion')
    $request.firework_stars=1;Refuse-RequestFile;$request.Remove('firework_stars')
    $request.targets=@();Refuse-RequestFile;$request.Remove('targets')
    Write-Request
    Require ((Get-GameplayProjectileCommands $s $now).Equals("MineCome.GameplayProjectileTrace('$($id.Run)',1,'$rocket',1,120,2040,57.6,120,2041.6,57.6,'rocket')")) 'Rocket launch command differs.'
    $clear=Receipt;$clear.contact.y=$request.to.y;Accept-GameplayProjectileReceipt $s $clear ($now+1)
    $document.seq=2;$request.segment=2;$request.from.y=2041.6;$request.to.y=2043.2
    foreach($other in 'throw','pierce1'){$request.profile=$other;Write-Request;Refuses {Get-GameplayProjectileCommands $s ($now+2)}}
    $request.Remove('profile');Write-Request;Refuses {Get-GameplayProjectileCommands $s ($now+2)}
    $request.profile='rocket';Write-Request
    Require ((Get-GameplayProjectileCommands $s ($now+2)).EndsWith(",2,120,2041.6,57.6,120,2043.2,57.6,'rocket')")) 'Rocket continuation lost its profile.'
    Require ((Get-GameplayProjectileCommands $s ($now+3)) -ceq '' -and [Math]::Abs($s.Trajectories[$rocket].Distance-3.2) -lt 1e-8) 'Rocket duplicate spent distance twice.'
    $actor=New-ActorContact;Accept-GameplayProjectileReceipt $s $actor ($now+4)
    Require (!$s.TraceGrants.Count -and !$s.Trajectories[$rocket].Open -and $s.LastReply.reply.result -ceq 'actor') 'Rocket actor granted direct damage.'
    $document.seq=3;$request.operation='impact';$request.actor_token=1;$request.damage_mc=5.;$request.damage_fraction=.25
    Refuse-RequestFile;$request.Remove('profile');Write-Request;Refuses {Get-GameplayProjectileCommands $s ($now+5)}
    $request.operation='trace';$request.actor_token=0;$request.damage_mc=0.;$request.damage_fraction=0.;$request.segment=1
    $request.profile='rocket';Write-Request;Refuses {Get-GameplayProjectileCommands $s ($now+5)}
    $request.projectile='6'*32;Write-Request;$null=Get-GameplayProjectileCommands $s ($now+5)
    $clear=Receipt;$clear.contact.y=$request.to.y;Accept-GameplayProjectileReceipt $s $clear ($now+6)
    $track=$s.Trajectories[$request.projectile];$track.Distance=94.4 # final full step at the flight distance limit
    $document.seq=4;$request.segment=2;$request.from.y=2043.2;$request.to.y=2044.8;Write-Request
    $null=Get-GameplayProjectileCommands $s ($now+7)
    $clear=Receipt;$clear.contact.y=$request.to.y;Accept-GameplayProjectileReceipt $s $clear ($now+8)
    $document.seq=5;$request.segment=3;$request.from.y=2044.8;$request.to.y=2046.4;Write-Request
    Refuses {Get-GameplayProjectileCommands $s ($now+9)}
    Require ($track.Open -and $track.Next -eq 3 -and $s.Requests -eq 4) 'Invalid rocket continuation consumed the last valid segment.'
    Stop-GameplayProjectilesHost $s
}
function Test-PiercingGrant{
    $s=New-GameplayProjectilesState $id $dir
    $document=New-ProfiledProjectileDocument 'pierce1';$request=$document.request;$bolt=$request.projectile
    foreach($bad in 'pierce0','pierce5','pierce01','Pierce1','pierce1 ',"pierce1$([char]10)","pierce$([char]0)1","pierce1');"){
        $request.profile=$bad;Refuse-RequestFile
    }
    $request.profile='pierce1';$request.motion=@{x=0;y=0;z=0};Refuse-RequestFile;$request.Remove('motion')
    $request.targets=@();Refuse-RequestFile;$request.Remove('targets')
    Write-Request
    Require ((Get-GameplayProjectileCommands $s $now).Equals("MineCome.GameplayProjectileTrace('$($id.Run)',1,'$bolt',1,120,2040,57.6,120,2043,57.6,'pierce1')")) 'Piercing launch command differs.'
    foreach($bad in @((Receipt),(New-ActorContact),(New-PiercingTrace (1..4)),(New-PiercingTrace @(1,1)))){
        Refuses {Accept-GameplayProjectileReceipt $s $bad ($now+1)}
    }
    $trace=New-PiercingTrace (1..3);$first=$trace.contacts[0]
    $first.actor.alive=$false;Refuses {Accept-GameplayProjectileReceipt $s $trace ($now+1)};$first.actor.alive=$true
    $first.contact.x=120.001;Refuses {Accept-GameplayProjectileReceipt $s $trace ($now+1)};$first.contact.x=120.
    $first.contact.y=2039.999;Refuses {Accept-GameplayProjectileReceipt $s $trace ($now+1)};$first.contact.y=2040.4
    $first.contact.y++;Refuses {Accept-GameplayProjectileReceipt $s $trace ($now+1)};$first.contact.y--
    $trace.actor_token=1;Refuses {Accept-GameplayProjectileReceipt $s $trace ($now+1)};$trace.actor_token=0
    $trace|Add-Member -NotePropertyMembers @{timers_cancelled=$false;lock_policy_active=$true;lock_policy_restored=$false;hit_ack=0}
    $trace=$trace|ConvertTo-Json -Depth 6 -Compress|ConvertFrom-Json -Depth 6
    Accept-GameplayProjectileReceipt $s $trace ($now+1);Accept-GameplayProjectileReceipt $s $trace ($now+2)
    $trace.contacts[0].actor.token=9
    $track=$s.Trajectories[$bolt]
    Require ($track.Open -and !$track.Next -and $s.Actors -eq 3 -and $s.TraceGrants.Count -eq 1 -and
        $s.LastReply.reply.contacts[0].actor.token -eq 1 -and !$s.LastReply.reply.PSObject.Properties['hit_ack']) 'Piercing grant or detached contact evidence differs.'
    $document.seq=2;$request.segment=2;Write-Request;Refuses {Get-GameplayProjectileCommands $s ($now+3)}
    $request.segment=1;$request.operation='impact';Refuse-RequestFile
    $one=New-PiercingTarget 1;$two=New-PiercingTarget 2;$two.damage_mc=10.;$two.damage_fraction=.5
    foreach($bad in @($null,$one,@(),@($one,$one),@($one,$two,(New-PiercingTarget 3)),@(@{actor_token=1;damage_mc=5.;damage_fraction=.25;extra=1}))){
        $request.targets=$bad;Refuse-RequestFile
    }
    $request.targets=@($one)
    foreach($key in 'actor_token','damage_mc','damage_fraction'){
        $value=$one.$key
        foreach($bad in $null,$false,0,-1,10000001,[string]$value){$one.$key=$bad;Refuse-RequestFile}
        $one.$key=$value
        $request[$key]=$value;Refuse-RequestFile;$request[$key]=0
    }
    $one.damage_fraction=.251;Refuse-RequestFile;$one.damage_fraction=.25
    $request.retired=@('a'*32);Refuse-RequestFile;$request.Remove('retired')
    $request.motion=@{x=0;y=0;z=0};Refuse-RequestFile;$request.Remove('motion')
    $request.Remove('profile');Refuse-RequestFile
    $request.profile='pierce2';Write-Request;Refuses {Get-GameplayProjectileCommands $s ($now+3)}
    $request.profile='pierce1';$request.from.x+=.01;Write-Request;Refuses {Get-GameplayProjectileCommands $s ($now+3)};$request.from.x=120.
    $request.targets=@($two,$one);Write-Request;Refuses {Get-GameplayProjectileCommands $s ($now+3)}
    $request.targets=@($two);Write-Request;Refuses {Get-GameplayProjectileCommands $s ($now+3)}
    $request.targets=@($one);Write-Request
    Require ((Get-GameplayProjectileCommands $s ($now+3)).Equals("MineCome.GameplayProjectileImpact('$($id.Run)',2,'$bolt',1,0,0,'pierce1','1:0.25')") -and
        !$s.TraceGrants.Count -and !$track.Open -and (Get-GameplayProjectileCommands $s ($now+4)) -ceq '') 'Piercing prefix was not consumed exactly once.'
    $applied=Receipt 'applied';Refuses {Accept-GameplayProjectileReceipt $s $applied ($now+5)}
    $applied|Add-Member -NotePropertyName outcomes -NotePropertyValue @((New-PiercingOutcome 1))
    $applied.contact.y-=.001;Refuses {Accept-GameplayProjectileReceipt $s $applied ($now+5)};$applied.contact.y=2043.
    $applied.normal.y=.001;Refuses {Accept-GameplayProjectileReceipt $s $applied ($now+5)};$applied.normal.y=0.
    $applied.outcomes[0].actor_token=2;Refuses {Accept-GameplayProjectileReceipt $s $applied ($now+5)};$applied.outcomes[0].actor_token=1
    $applied.outcomes[0].after=101.;Refuses {Accept-GameplayProjectileReceipt $s $applied ($now+5)};$applied.outcomes[0].after=75.
    $applied.contact.z=57.5999984741 # %.12g of the console's binary32 destination
    Accept-GameplayProjectileReceipt $s $applied ($now+5);Accept-GameplayProjectileReceipt $s $applied ($now+6)
    $applied.outcomes[0].after=1.
    Require ($track.Open -and $track.Next -eq 2 -and $s.Impacts -eq 1 -and $s.Damaged -eq 1 -and
        $s.LastImpact.reply.outcomes -is [Array] -and $s.LastImpact.reply.outcomes[0].after -eq 75.) 'Clear Piercing impact did not advance once.'
    $document.seq=3;Write-Request;Refuses {Get-GameplayProjectileCommands $s ($now+7)}
    $request.operation='trace';$request.Remove('targets');$request.segment=2;$request.from.y=2043.;$request.to.y=2046.
    Write-Request;$null=Get-GameplayProjectileCommands $s ($now+7)
    Refuses {Accept-GameplayProjectileReceipt $s (New-PiercingTrace @(1)) ($now+8)}
    Refuses {Accept-GameplayProjectileReceipt $s (New-PiercingTrace (2..4)) ($now+8)}
    $wall=New-PiercingTrace @(2,3) 'scenery';$wall.contact.y=2043.75
    Refuses {Accept-GameplayProjectileReceipt $s $wall ($now+8)}
    $wall.contact.y=2045.;Accept-GameplayProjectileReceipt $s $wall ($now+8)
    Require ($track.Open -and !$track.Next -and $s.LastScenery.reply.contacts.Count -eq 2) 'Scenery lost the nearer Piercing grant.'
    $document.seq=4;$request.operation='impact';$request.targets=@($two,(New-PiercingTarget 3));Write-Request
    Refuses {Get-GameplayProjectileCommands $s ($now+9)}
    $request.targets=@($two);Write-Request;$null=Get-GameplayProjectileCommands $s ($now+9)
    $applied=Receipt 'applied';$applied.contact.y=2046.;$outcome=New-PiercingOutcome 2;$outcome.result='no_damage';$outcome.after=100.
    $applied|Add-Member -NotePropertyName outcomes -NotePropertyValue @($outcome)
    Accept-GameplayProjectileReceipt $s $applied ($now+10)
    Require (!$track.Open -and !$track.Next -and !$s.TraceGrants.Count -and $s.Damaged -eq 1 -and $s.Impacts -eq 2 -and $s.Scenery -eq 1) 'Wall did not end Piercing after a no-damage outcome.'
    $request.operation='trace';$request.Remove('targets');$request.segment=3;$document.seq=5;Write-Request
    Refuses {Get-GameplayProjectileCommands $s ($now+11)}
    Stop-GameplayProjectilesHost $s
}
function Test-PiercingEnd{
    $s=New-GameplayProjectilesState $id $dir
    $document=New-ProfiledProjectileDocument 'pierce4';$request=$document.request;$bolt=$request.projectile
    Write-Request;$null=Get-GameplayProjectileCommands $s $now
    $trace=New-PiercingTrace (1..6)
    Accept-GameplayProjectileReceipt $s $trace ($now+1)
    Require ($s.LastReply.reply.contacts.Count -eq 6 -and ([IO.FileInfo]$s.HostFile).Length -lt 8192) 'Piercing IV overflow contact was lost.'
    $document.seq=2;$request.operation='impact';$request.targets=@(1..5|ForEach-Object {New-PiercingTarget $_});Write-Request
    $culture=[Globalization.CultureInfo]::CurrentCulture
    try{
        [Globalization.CultureInfo]::CurrentCulture=[Globalization.CultureInfo]::GetCultureInfo('fr-FR')
        $command=Get-GameplayProjectileCommands $s ($now+2)
    }finally{[Globalization.CultureInfo]::CurrentCulture=$culture}
    Require ($command.EndsWith(",1,0,0,'pierce4','1:0.25;2:0.25;3:0.25;4:0.25;5:0.25')")) 'Piercing sequence localized or reordered.'
    $applied=Receipt 'applied';$applied|Add-Member -NotePropertyName outcomes -NotePropertyValue @()
    Refuses {Accept-GameplayProjectileReceipt $s $applied ($now+3)}
    $applied.outcomes=@(1..5|ForEach-Object {New-PiercingOutcome $_})
    $second=$applied.outcomes[1];$second.result='rejected';$second.reason='damage_unconfirmed';$second.after=$null
    Refuses {Accept-GameplayProjectileReceipt $s $applied ($now+3)}
    foreach($skipped in $applied.outcomes[2..4]){
        $skipped.result='rejected';$skipped.reason='prior_rejected';$skipped.before=$null;$skipped.after=$null
    }
    $second.reason='target_changed';Refuses {Accept-GameplayProjectileReceipt $s $applied ($now+3)};$second.reason='damage_unconfirmed'
    Accept-GameplayProjectileReceipt $s $applied ($now+3)
    Require ($s.Rejected -eq 4 -and $s.Damaged -eq 1 -and $s.Impacts -eq 1 -and !$s.Trajectories[$bolt].Open -and
        !$s.TraceGrants.Count -and $s.LastImpact.reply.outcomes[1].before -eq 100.) 'Partial failure reopened the bolt or lost ambiguous damage evidence.'
    $document.seq=3;Write-Request;Refuses {Get-GameplayProjectileCommands $s ($now+4)}
    $request.operation='trace';$request.Remove('targets');Write-Request;Refuses {Get-GameplayProjectileCommands $s ($now+4)}

    $old='6'*32;$request.projectile=$old;$request.profile='pierce2';Write-Request;$null=Get-GameplayProjectileCommands $s ($now+4)
    Accept-GameplayProjectileReceipt $s (New-PiercingTrace @(1) 'scenery') ($now+5)
    $document.seq=4;$request.projectile='7'*32;$request.retired=@($old);$request.profile='pierce3';Write-Request
    Require ((Get-GameplayProjectileCommands $s ($now+6)).EndsWith(",'pierce3',nil,nil,nil,'$old')") -and
        !$s.Trajectories[$old].Open -and !$s.TraceGrants.Count) 'Intercepted Piercing bolt retained a grant.'
    Accept-GameplayProjectileReceipt $s (New-PiercingTrace @()) ($now+7)
    Require ($s.LastReply.reply.contacts -is [Array] -and !$s.LastReply.reply.contacts.Count -and
        $s.Trajectories[$request.projectile].Next -eq 2) 'Empty Piercing contacts were lost or blocked a clear flight.'
    $request.Remove('retired');$request.segment=2;$request.from.y=2043.;$request.to.y=2046.;$document.seq=5;Write-Request
    $null=Get-GameplayProjectileCommands $s ($now+8)
    Accept-GameplayProjectileReceipt $s (New-PiercingTrace @(8)) ($now+9)
    $document.seq=6;$request.operation='impact';$request.targets=@((New-PiercingTarget 8));Write-Request
    $null=Get-GameplayProjectileCommands $s ($now+10)
    $denied=Receipt 'rejected';$denied.reason='stale_impact'
    $bad=$denied.PSObject.Copy();$bad|Add-Member -NotePropertyName outcomes -NotePropertyValue @()
    Refuses {Accept-GameplayProjectileReceipt $s $bad ($now+11)}
    Accept-GameplayProjectileReceipt $s $denied ($now+11)
    Require (!$s.Trajectories[$request.projectile].Open -and !$s.TraceGrants.Count -and $s.Rejected -eq 5 -and
        !$s.LastImpact.reply.PSObject.Properties['outcomes']) 'Stale Piercing impact reopened the bolt or enlarged the rejection schema.'
    Stop-GameplayProjectilesHost $s
}
function Test-InterleavedTrace{
    # Same actor, same ray and segment. Only the weapon's own ID may spend
    # its pending grant, even if a throw has just contacted that actor too.
    $s=New-GameplayProjectilesState $id $dir
    $weapon='a'*32;$item='b'*32
    $r=$document.request;$r.projectile=$weapon;$r.from.y=2040.;$r.to.y=2043.;$r.segment=1
    $document.seq=1;$document.utc_ms=$now;Write-Request
    $null=Get-GameplayProjectileCommands $s $now
    Accept-GameplayProjectileReceipt $s (New-ActorContact) ($now+3)
    $document.seq=2;$document.utc_ms=$now+5
    $r.profile='experience';$r.motion=@{x=.10123456789012344;y=-.20123456789012345;z=.600000000000001}
    Write-Request;Refuses {Get-GameplayProjectileCommands $s ($now+5)}
    $r.projectile=$item;Write-Request;$command=Get-GameplayProjectileCommands $s ($now+5)
    $path='/api/System/Console/ExecuteString?command='+[Uri]::EscapeDataString("#$command;System.LogAlways('[MineComeGameplayFlush] $($id.Run)')")
    Require ($path.Length -le 2000 -and $command.EndsWith(",'experience',0.10123456789012344,-0.20123456789012345,0.600000000000001)")) 'Profiled launch exceeded the console URL or lost precision.'
    Accept-GameplayProjectileReceipt $s (New-ActorContact) ($now+8)
    Require ($s.TraceGrants.Count -eq 1 -and $s.TraceGrants.ContainsKey($weapon)) 'Profiled contact changed another projectile grant.'
    $r.Remove('profile');$r.Remove('motion');$r.operation='impact';$r.actor_token=1;$r.damage_mc=7.;$r.damage_fraction=.35
    $document.seq=3;$document.utc_ms=$now+10;Write-Request
    Refuses {Get-GameplayProjectileCommands $s ($now+10)}
    $r.projectile=$weapon;Write-Request
    Require ((Get-GameplayProjectileCommands $s ($now+10)).Equals("MineCome.GameplayProjectileImpact('$($id.Run)',3,'$weapon',1,1,0.35)")) 'Weapon grant was lost after profiled contact.'
    Stop-GameplayProjectilesHost $s
}
function Test-MappedProjectileCommands{
    # Keep synthetic receipt instants behind the real publication clock,
    # regardless of how fast the harness runs.
    $now=[DateTimeOffset]::UtcNow.ToUnixTimeMilliseconds()-100L
    $document=$document|ConvertTo-Json -Depth 8 -Compress|ConvertFrom-Json
    $document.utc_ms=$now
    $shots=New-GameplayProjectilesState $id $dir
    $channel=[pscustomobject]@{Next=$null;Sequence=0L;Reply=$null}
    $channel|Add-Member -MemberType ScriptMethod -Name ReadProjectile -Value {
        $text=$this.Next;$this.Next=$null;return $text
    }
    $channel|Add-Member -MemberType ScriptMethod -Name PublishProjectile -Value {
        param([long]$seq,[string]$payload)
        if($this.Reply){throw 'Duplicate publication'}
        $this.Sequence=$seq;$this.Reply=$payload
    }
    $shots.Exchange=$channel
    $combat=[pscustomobject]@{Failure=$null;Stopping=$false;Begin=$true;ExpiresUtcMs=$now+5000;Projectiles=$shots;
        Blasts=[pscustomobject]@{LastSequence=0L;SnapshotFile=(Join-Path $dir 'blasts.json')}}
    Require (!(Get-GameplayCombatUrgentCommands $combat $now -SkipIncoming)) 'Idle mapped channel produced a command.'
    $channel.Next=$document|ConvertTo-Json -Depth 8 -Compress
    $first=Get-GameplayCombatUrgentCommands $combat $now -SkipIncoming
    Require ($first -ceq "MineCome.GameplayProjectileTrace('$($id.Run)',1,'$($request.projectile)',1,120,2040,57.6,120,2043,57.6)") 'First mapped flight missed by the urgent command pass.'
    Require (!(Get-GameplayCombatUrgentCommands $combat ($now+1) -SkipIncoming)) 'Pending generation replayed.'
    $accepted=Receipt
    $shots.FlightDispatch=@{Message=1L;WithView=$true;PriorEndUtc=$now-1;StartUtc=$now;HttpEndUtc=$now+1}
    Accept-GameplayProjectileReceipt $shots $accepted ($now+2)
    Accept-GameplayProjectileReceipt $shots $accepted ($now+3)
    $first=$shots.Timing.First
    Require ($first.WithView -and !$first.BlockedByPriorMs -and !$first.QueuedMs -and $first.HttpMs -eq 1 -and $first.ReceiptMs -eq 1 -and
        $first.PublicationMs -ge 0 -and $first.TotalMs -eq 2) 'Mapped trace intervals do not match the send.'
    $answer=$channel.Reply|ConvertFrom-Json
    Require ($channel.Sequence -eq 1 -and $answer.seq -eq 1 -and $answer.request_utc_ms -eq $now -and
        $answer.utc_ms -eq $now+2 -and $answer.reply.projectile -ceq $request.projectile -and $shots.Traces -eq 1) 'Mapped request did not retain the first receipt.'
    $channel.Next=$document|ConvertTo-Json -Depth 8 -Compress
    Refuses {Get-GameplayCombatUrgentCommands $combat ($now+4) -SkipIncoming}
    $skipped=$document|ConvertTo-Json -Depth 8 -Compress|ConvertFrom-Json
    $skipped.seq=3
    $channel.Next=$skipped|ConvertTo-Json -Depth 8 -Compress
    Refuses {Get-GameplayCombatUrgentCommands $combat ($now+5) -SkipIncoming}
    $combat|Add-Member -NotePropertyName Identity -NotePropertyValue $id
    $packets=@(foreach($i in 0..2){
        $v=$document|ConvertTo-Json -Depth 8 -Compress|ConvertFrom-Json
        $v.seq=2+$i;$v.utc_ms=$now+6;$v.request.projectile=([string]$i)*32
        $v
    })
    $group=$packets|ConvertTo-Json -Depth 8 -Compress
    $channel.Reply=$null
    foreach($bad in @(
        ('['+($packets[0]|ConvertTo-Json -Depth 8 -Compress)+']'),
        ($group.Substring(0,$group.Length-1)+','+($packets[0]|ConvertTo-Json -Depth 8 -Compress)+']'),
        $group.Replace('2'*32,'1'*32),
        $group.Replace('"seq":4','"seq":5'),
        $group.Replace('"seq":4','"seq":4,"seq":4'),
        $group.Replace('"seq":4','"s\u0065q":4,"seq":4'),
        $group.Replace('"seq":4','"seq":4.000000000000001'),
        $group.Replace('"segment":1','"s\u0065gment":1,"segment":1'),
        $group.Replace('"actor_token":0','"actor_token":1e-50'),
        $group.Replace('"actor_token":0','"actor_token":1e-400'),
        $group.Replace('"actor_token":0','"actor_token":false'),
        $group.Replace('"x":120.0','"x":120.0,"X":120.0'),
        $group.Replace('"x":120.0','"\u0078":120.0,"x":120.0'),
        $group.Replace('"x":120.0','"x":1e300'),
        $group.Replace('"segment":1','"segment":2'),
        $group.Replace('"actor_token":0','"profile":"throw","actor_token":0'),
        $group.Replace('"operation":"trace"','"operation":"impact"')
    )){
        Require (!$bad.Equals($group)) 'Volley fixture substitution did not take effect.'
        $channel.Next=$bad;Refuses {Get-GameplayProjectileCommands $shots ($now+7)}
        Require ($shots.Requests -eq 1 -and $shots.Trajectories.Count -eq 1 -and !$shots.Pending) 'Partial volley was accepted.'
    }
    $channel.Next=$group;$call=''
    $other=Get-GameplayCombatUrgentCommands $combat ($now+8) -SkipIncoming -SeparateVolley ([ref]$call)
    $expected=($packets|ForEach-Object {"{'$($_.request.projectile)',1,120,2040,57.6,120,2043,57.6}"}) -join ','
    Require (!$other -and $call -ceq "MineCome.GameplayProjectileVolley('$($id.Run)',2,$expected)") 'Ordered volley statement differs.'
    $rows=@((New-ActorContact),(Receipt),(Receipt 'scenery'));$rows[2].normal.y=-1.
    foreach($i in 0..2){$rows[$i].projectile=$packets[$i].request.projectile;$rows[$i].seq=2+$i}
    $reply=[pscustomobject]@{schema=1;run=$id.Run;event='projectile_volley';seq=2;replies=$rows}
    Refuses {Accept-GameplayProjectileReceipt $shots $rows[0] ($now+10)}
    $reply.replies[2].normal.y=0.
    Refuses {Accept-GameplayProjectileReceipt $shots $reply ($now+10)}
    $reply.replies[2].normal.y=-1.;$reply.replies[2].seq=3
    Refuses {Accept-GameplayProjectileReceipt $shots $reply ($now+10)}
    Require (!$channel.Reply -and !$shots.TraceGrants.Count -and $shots.Traces -eq 1) 'A partial reply leaked an actor grant.'
    $reply.replies[2].seq=4
    $shots.FlightDispatch=@{Message=2L;WithView=$false;PriorEndUtc=$now+7;StartUtc=$now+9;HttpEndUtc=$now+10}
    Accept-GameplayCombatReceipt $combat $reply ($now+11)
    Accept-GameplayCombatReceipt $combat $reply ($now+12)
    $times=$shots.Timing.Recent.ToArray()[1..3]
    Require ($shots.Timing.First.Seq -eq 1 -and $times.Count -eq 3 -and @($times.PublicationMs|Select-Object -Unique).Count -eq 1 -and
        !@($times|Where-Object {$_.WithView -or $_.BlockedByPriorMs -ne 1 -or $_.QueuedMs -ne 3 -or $_.HttpMs -ne 1 -or
            $_.ReceiptMs -ne 1 -or $_.PublicationMs -lt 0 -or $_.TotalMs -ne 5}).Count) 'Volley publication was timed per member or changed on replay.'
    $published=@($channel.Reply|ConvertFrom-Json)
    Require ($channel.Sequence -eq 2 -and $published.Count -eq 3 -and ($published.seq -join ',') -ceq '2,3,4' -and
        $shots.TraceGrants.Count -eq 1 -and $shots.TraceGrants.ContainsKey('0'*32) -and $shots.Trajectories['1'*32].Next -eq 2 -and
        !$shots.Trajectories['2'*32].Open -and $shots.Actors -eq 1 -and $shots.Scenery -eq 1 -and !$shots.Pending) 'Unexpected grant or missing member of acknowledged volley.'
    Require ($shots.LastReply.seq -eq 4 -and $shots.LastScenery.seq -eq 4) 'Volley omitted the final receipt.'
    $shots.LastReply.reply.normal.y=.5
    Require ($shots.LastScenery.reply.normal.y -eq -1) 'Scenery snapshot shares mutable state with last reply.'
    $reply.replies[1].contact.x+=.001
    Refuses {Accept-GameplayCombatReceipt $combat $reply ($now+12)}
    $reply.replies[1].contact.x-=.001
    Accept-GameplayCombatReceipt $combat $reply ($now+12)
    Require ($shots.Traces -eq 4 -and $shots.TraceGrants.Count -eq 1) 'Replaying a volley changed its effect.'
    $next=$packets[0];$next.seq=5;$next.utc_ms=$now+13
    $next.request.operation='impact';$next.request.actor_token=1;$next.request.damage_mc=1.;$next.request.damage_fraction=.05
    $channel.Next=$next|ConvertTo-Json -Depth 8 -Compress;$channel.Reply=$null
    $action=Get-GameplayProjectileCommands $shots ($now+13)
    Require ($action.StartsWith("MineCome.GameplayProjectileImpact('$($id.Run)',5,")) 'Separate impact did not retain its sequence.'
    $impact=$rows[0];$impact.event='projectile_impact';$impact.seq=5;$impact.result='damaged'
    $impact.actor.health=95.;$impact.before=100.;$impact.after=95.
    Accept-GameplayProjectileReceipt $shots $impact ($now+14)
    Require ($channel.Sequence -eq 3 -and $shots.Damaged -eq 1 -and !$shots.TraceGrants.Count) 'Single impact lost the mapped generation.'
    Require (!$shots.Timing.Recent.ToArray()[-1].Contains('HttpMs')) 'Previous volley send timing leaked across generations.'
    $channel.Reply=$null
    $pair=@(foreach($i in 0..1){
        $v=$document|ConvertTo-Json -Depth 8 -Compress|ConvertFrom-Json
        $v.seq=6+$i;$v.utc_ms=$now+15;$v.request.projectile=([string]($i+4))*32
        $v
    })
    $channel.Next=$pair|ConvertTo-Json -Depth 8 -Compress
    $null=Get-GameplayProjectileCommands $shots ($now+15)
    Stop-GameplayProjectilesHost $shots
    $late=@((Receipt),(Receipt))
    foreach($i in 0..1){$late[$i].seq=6+$i;$late[$i].projectile=$pair[$i].request.projectile}
    $reply.replies=$late;$reply.seq=6
    Accept-GameplayProjectileReceipt $shots $reply ($now+20)
    Require (!$channel.Reply -and $shots.Abandoned -eq 2 -and $shots.AbandonedReceipt.seq -eq 6) 'Late volley was published or lost.'
    $proof=Get-GameplayProjectilesHostState $shots
    Require ($proof.MemoryBridge -and $proof.CleanupComplete -and $proof.Requests -eq 7 -and $proof.Messages -eq 4 -and $proof.Volleys -eq 2 -and
        @([IO.Directory]::GetFileSystemEntries($dir)).Count -eq 0) 'Mapped transport unexpectedly used a file or failed cleanup.'
}
try{
 Test-MappedProjectileCommands
 Test-GlideLaunch
 $entryFiles=@([IO.Directory]::GetFileSystemEntries($dir))
 $preflight=@(Initialize-GameplayProjectileCodec;Initialize-GameplayProjectileCodec -IncludeVolley)
 Require ($preflight.Count -eq 0 -and @([IO.Directory]::GetFileSystemEntries($dir)).Count -eq $entryFiles.Count) 'Projectile codec setup produced a command or wrote a file.'
 Write-Request;$parsed=Read-GameplayProjectileRequest $file $id $now;Require ($parsed.request.projectile -ceq $request.projectile) 'Projectile identity changed.'
 $basePacket=$document|ConvertTo-Json -Depth 8 -Compress
 # Exercise order independence, valid escaped keys and the numeric boundary
 # used by Java snapshots. No JsonElement may escape its document lifetime.
 $escaped=$basePacket.Replace('"segment":1','"s\u0065gment":1.0').Replace('"actor_token":0','"actor_token":0e0')
 $clean=ConvertFrom-GameplayProjectileRequest $escaped $id ($now-50)
 Require ($clean.request.segment -eq 1 -and $clean.request.actor_token -eq 0 -and $clean.request.from.z -eq 57.6) 'Valid numeric/escaped fields or detached point lost.'
 foreach($bad in @(
     $basePacket.Replace('"schema":1','"schema":1,"schem\u0061":1'),
     $basePacket.Replace('"actor_token":0','"actor_token":1e-50'),
     $basePacket.Replace('"damage_mc":0.0','"damage_mc":1e999'),
     $basePacket.Replace('"segment":1','"segment":1.00000000000000001'),
     $basePacket.Replace('"actor_token":0','"actor_token":1e-400'),
     $basePacket.Replace('"segment":1','"segment":1.000000000000000000000000000001'),
     $basePacket.Replace('"x":120.0','"x":120.0,"\u0078":120.0'),
     $basePacket.Replace('"y":2043.0','"y":2043.0,"X":120.0'),
     $basePacket.Replace('"y":2043.0','"y":[2043.0]'),
     $basePacket.Replace('"x":120.0','"x":10000000'),
     $basePacket.Replace('"y":2043.0','"y":2040'),
     $basePacket.Replace('"request":','"request":null,"request":')
 )){
     Require (!$bad.Equals($basePacket)) 'Packet fixture substitution did not take effect.'
     Refuses {ConvertFrom-GameplayProjectileRequest $bad $id $now}
 }
 foreach($field in @('schema','target_pid','seq','utc_ms')){$original=$document[$field];$document[$field]=[string]$original;Write-Request;Refuses {Read-GameplayProjectileRequest $file $id $now};$document[$field]=$original}
 foreach($field in @('segment','actor_token','damage_mc','damage_fraction')){$original=$request[$field];$request[$field]=[string]$original;Write-Request;Refuses {Read-GameplayProjectileRequest $file $id $now};$request[$field]=$original}
 foreach($field in @('run','world_id','target_start_filetime','patch_run','patch_sha256')){$original=$document[$field];$document[$field]='wrong';Write-Request;Refuses {Read-GameplayProjectileRequest $file $id $now};$document[$field]=$original}
 foreach($bad in @(('D'*32),('d'*31),"x');")){$request.projectile=$bad;Write-Request;Refuses {Read-GameplayProjectileRequest $file $id $now}};$request.projectile='d'*32
 $request.damage_mc=1.;$request.damage_fraction=.05;Write-Request;Refuses {Read-GameplayProjectileRequest $file $id $now};$request.damage_mc=0.;$request.damage_fraction=0.
 $request.to.y=2045.;Write-Request;Refuses {Read-GameplayProjectileRequest $file $id $now};$request.to.y=2043.
 $request.from.x=[double]::NaN;Write-Request;Refuses {Read-GameplayProjectileRequest $file $id $now};$request.from.x=120.
 $raw=($document|ConvertTo-Json -Depth 8 -Compress).Replace('"segment":1','"segment":1,"segment":2');[IO.File]::WriteAllText($file,$raw);Refuses {Read-GameplayProjectileRequest $file $id $now}
 Write-Request;$state=New-GameplayProjectilesState $id $dir
 # The guest can publish a new request after the host sampled this poll's UTC.
 Require ((Get-GameplayProjectileCommands $state ($now-3)) -ceq "MineCome.GameplayProjectileTrace('$($id.Run)',1,'$($request.projectile)',1,120,2040,57.6,120,2043,57.6)") 'Trace command differs at the leading edge of a host pass.'
 Require ((Get-GameplayProjectileCommands $state ($now+1)) -ceq '') 'Pending trace replayed.'
 Refuses {Get-GameplayProjectileCommands $state ($now-51)}
 $oldPatch=$id.PatchHash
 try{$id.PatchHash='f'*64;Refuses {Get-GameplayProjectileCommands $state ($now+2)}}finally{$id.PatchHash=$oldPatch}
 $stamp=[IO.File]::GetLastWriteTimeUtc($file)
 $rawRequest=[IO.File]::ReadAllText($file)
 Require ($rawRequest -ceq $state.LastPacket.Text) 'No accepted projectile packet was retained.'
 try{
     # File length and timestamps can repeat across atomic replacement.
     [IO.File]::WriteAllText($file,$rawRequest.Replace(('d'*32),('f'*32)))
     [IO.File]::SetLastWriteTimeUtc($file,$stamp)
     foreach($attempt in 1,2){Refuses {Get-GameplayProjectileCommands $state ($now+2)}}
     [IO.File]::WriteAllBytes($file,[byte[]]@(0xff,0xff))
     Refuses {Get-GameplayProjectileCommands $state ($now+2)}
 }finally{[IO.File]::WriteAllText($file,$rawRequest)}
 Require ((Get-GameplayProjectileCommands $state ($now+2)) -ceq '' -and $state.Requests -eq 1 -and
     $state.PendingSinceUtcMs -eq ($now-3)) 'Duplicate projectile packet altered dispatch or its deadline.'
 $document.utc_ms++;Write-Request;Refuses {Get-GameplayProjectileCommands $state ($now+2)};$document.utc_ms=$now;Write-Request
 $document.seq=2;Write-Request;Refuses {Get-GameplayProjectileCommands $state ($now+2)};$document.seq=1;Write-Request
 foreach($name in 'contact','normal'){
     foreach($value in $true,$false,[double]::NaN,[double]::NegativeInfinity,[double]::PositiveInfinity,'0',10000000,-10000000,$null){
         $bad=Receipt;$bad.$name.x=$value
         Refuses {Accept-GameplayProjectileReceipt $state $bad ($now+20)}
     }
     $bad=Receipt;$bad.$name|Add-Member NoteProperty q 0
     Refuses {Accept-GameplayProjectileReceipt $state $bad ($now+20)}
     $bad=Receipt;$bad.$name.PSObject.Properties.Remove('x')
     Refuses {Accept-GameplayProjectileReceipt $state $bad ($now+20)}
 }
 foreach($name in 'schema','seq','segment','actor_token'){
     foreach($value in $true,$false,'0','1',[decimal]::Parse('1.000000000000000001',[Globalization.CultureInfo]::InvariantCulture)){
         $bad=Receipt;$bad.$name=$value;Refuses {Accept-GameplayProjectileReceipt $state $bad ($now+20)}
     }
 }
 foreach($extra in 'contacts','outcomes','unexpected'){
     $bad=Receipt;$bad|Add-Member NoteProperty $extra @()
     Refuses {Accept-GameplayProjectileReceipt $state $bad ($now+20)}
 }
 Require ($state.Pending.seq -eq 1 -and !$state.Traces -and !$state.TraceGrants.Count -and !$state.Timing.Count) 'Invalid contact advanced pending request.'
 $clear=Receipt;Accept-GameplayProjectileReceipt $state $clear ($now+20)
 $response=Get-Content -LiteralPath $state.HostFile -Raw|ConvertFrom-Json -Depth 8
 Require ($response.seq -eq 1 -and $response.utc_ms -eq $now+20 -and $response.request_utc_ms -eq $now -and $response.reply.operation -ceq 'trace' -and $state.Pending -eq $null) 'Trace response identity/time differs.'
 $published=Get-Content -LiteralPath $state.HostFile -Raw;Accept-GameplayProjectileReceipt $state $clear ($now+30)
 Require ((Get-Content -LiteralPath $state.HostFile -Raw) -ceq $published) 'Duplicate receipt refreshed response timestamp.'
 Require ($state.Timing.Count -eq 1 -and $state.Timing.TotalMs -eq 20 -and $state.Timing.MaxMs -eq 20 -and $state.Timing.DispatchWaitTotalMs -eq 0 -and $state.Timing.NativeWaitTotalMs -eq 20) 'Receipt timing omitted original UTC or counted a duplicate.'
 $first=$state.Timing.Recent.Peek()
 Require ($state.Timing.Recent.Count -eq 1 -and $first.Seq -eq 1 -and $first.Projectile -ceq $request.projectile -and $first.Segment -eq 1 -and $first.TotalMs -eq 20 -and $first.DispatchMs -eq 0 -and $first.NativeMs -eq 20) 'Trace history differs or duplicates refreshed it.'
 $firstReport=Get-GameplayProjectilesHostState $state
 Require ((Get-GameplayProjectileCommands $state ($now+40)) -ceq '') 'Acknowledged request replayed.'
 $document.seq=2;$document.utc_ms=$now+50;$request.operation='impact';$request.actor_token=1;$request.damage_mc=7.;$request.damage_fraction=.35;Write-Request
 Refuses {Get-GameplayProjectileCommands $state ($now+50)}
 $request.operation='trace';$request.actor_token=0;$request.damage_mc=0.;$request.damage_fraction=0.;$request.segment=2;$request.from.y=2043.;$request.to.y=2046.;Write-Request
 $request.profile='potion';Write-Request;Refuses {Get-GameplayProjectileCommands $state ($now+50)};$request.Remove('profile');Write-Request
 Get-GameplayProjectileCommands $state ($now+50)|Out-Null
 $actor=Receipt 'actor';$actor.actor_token=1;$actor.contact.y=2045.;$actor.normal.y=-1.;$actor.actor=[pscustomobject]@{token=1;x=120.;y=2045.;z=56.;width=.6;height=1.8;health=100.;max_health=100.;alive=$true}
 $actor.actor.alive='true';Refuses {Accept-GameplayProjectileReceipt $state $actor ($now+60)};$actor.actor.alive=$true
 $actor.projectile='e'*32;Refuses {Accept-GameplayProjectileReceipt $state $actor ($now+60)};$actor.projectile=$request.projectile
 $actor.normal.y=2.;Refuses {Accept-GameplayProjectileReceipt $state $actor ($now+60)};$actor.normal.y=-1.
 $actor.contact.x=121.;Refuses {Accept-GameplayProjectileReceipt $state $actor ($now+60)};$actor.contact.x=120.
 Accept-GameplayProjectileReceipt $state $actor ($now+60);Require ($state.TraceGrants.Count -eq 1 -and $state.Actors -eq 1) 'Native contact grant missing.'
 Require ($state.Timing.Count -eq 2 -and $firstReport.Timing.Count -eq 1 -and $firstReport.Timing.Recent.Count -eq 1 -and $firstReport.Timing.Recent[0].Seq -eq 1) 'Later actor reply changed previously published timing.'
 $document.seq=3;$document.utc_ms=$now+70;$request.operation='impact';$request.actor_token=1;$request.damage_mc=7.;$request.damage_fraction=.35;Write-Request
 $impact=Get-GameplayProjectileCommands $state ($now+70);Require ($impact -ceq "MineCome.GameplayProjectileImpact('$($id.Run)',3,'$($request.projectile)',2,1,0.35)") 'Impact command differs.'
 Require ((Get-GameplayProjectileCommands $state ($now+71)) -ceq '') 'Pending native damage replayed.'
 $damage=Receipt 'damaged';$damage.actor_token=1;$damage.actor=$actor.actor;$damage.actor.health=65.;$damage.normal.y=-1.;$damage.contact.y=2045.;$damage.before=100.;$damage.after=65.
 $damage.after=101.;Refuses {Accept-GameplayProjectileReceipt $state $damage ($now+80)};$damage.after=65.
 Accept-GameplayProjectileReceipt $state $damage ($now+80);Require ($state.Damaged -eq 1 -and $state.Impacts -eq 1 -and $state.TraceGrants.Count -eq 0) 'Native damage proof missing.'
 $lethal=New-GameplayProjectilesState $id $dir;$lethal.Pending=($document|ConvertTo-Json -Depth 8 -Compress|ConvertFrom-Json -Depth 8);$lethal.PendingSinceUtcMs=$now+70
 $lethalDamage=($damage|ConvertTo-Json -Depth 8 -Compress|ConvertFrom-Json -Depth 8);$lethalDamage.after=0.;$lethalDamage.actor.health=0.;$lethalDamage.actor.alive=$false
 Accept-GameplayProjectileReceipt $lethal $lethalDamage ($now+80);Require ($lethal.Damaged -eq 1 -and $lethal.LastReply.reply.actor.health -eq 0) 'Lethal native impact refused.'
 $document.seq=4;$document.utc_ms=$now+90;Write-Request;Refuses {Get-GameplayProjectileCommands $state ($now+90)}
 $request.operation='trace';$request.actor_token=0;$request.damage_mc=0.;$request.damage_fraction=0.;$request.projectile='e'*32;$request.segment=1;Write-Request
 $expired=New-GameplayProjectilesState $id $dir;$document.seq=1;Write-Request;Refuses {Get-GameplayProjectileCommands $expired ($now+591)}
 $document.utc_ms=$now+100;Write-Request;$timeout=New-GameplayProjectilesState $id $dir;Get-GameplayProjectileCommands $timeout ($now+100)|Out-Null
 Refuses {Get-GameplayProjectileCommands $timeout ($now+1601)}
 Stop-GameplayProjectilesHost $timeout;Require ((Get-GameplayProjectilesHostState $timeout).CleanupComplete -and $timeout.Abandoned -eq 1) 'Abandoned trace cleanup missing.'
 $late=Receipt 'clear';$lastPublished=Get-Content -LiteralPath $state.HostFile -Raw;Accept-GameplayProjectileReceipt $timeout $late ($now+1700)
 Require ($timeout.AbandonedReceipt.seq -eq 1 -and (Get-Content -LiteralPath $state.HostFile -Raw) -ceq $lastPublished) 'Late acknowledgement was lost or republished.'
 [IO.File]::WriteAllText($state.HostFile+'.tmp','partial');$state.TemporaryClean=$false;Stop-GameplayProjectilesHost $state
 Require ((Get-GameplayProjectilesHostState $state).CleanupComplete -and -not [IO.File]::Exists($state.HostFile+'.tmp')) 'Projectile temporary cleanup missing.'
 $document.seq=1;$document.utc_ms=$now;$request.from.y=2040.;$request.to.y=2043.
 Test-TraceInput
 foreach($name in 'throw','experience','potion'){Test-TraceProfile $name}
 Test-RefusedThrow
 Test-InterleavedTrace
 Test-GameplayProjectileRetirement
 Test-PiercingGrant
 Test-PiercingEnd
 Test-RocketTrace
 "PASS projectile host: $checks strict identity/payload/profile/motion/immutability/ack/contact/Piercing/rocket/damage/cleanup checks (no game/network)"
}finally{
 $resolved=[IO.Path]::GetFullPath($dir);$tempRoot=[IO.Path]::GetFullPath([IO.Path]::GetTempPath()).TrimEnd('\')+'\'
 if(-not $resolved.StartsWith($tempRoot,[StringComparison]::OrdinalIgnoreCase) -or [IO.Path]::GetFileName($resolved) -notlike 'minecome-projectiles-*'){throw 'Unexpected projectile test cleanup directory.'}
 Remove-Item -LiteralPath $resolved -Recurse -Force
}
