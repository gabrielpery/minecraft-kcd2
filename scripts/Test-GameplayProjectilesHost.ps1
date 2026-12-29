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
    foreach($key in 'profile','motion'){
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
try{
 Write-Request;$parsed=Read-GameplayProjectileRequest $file $id $now;Require ($parsed.request.projectile -ceq $request.projectile) 'Projectile identity changed.'
 foreach($field in @('schema','target_pid','seq','utc_ms')){$original=$document[$field];$document[$field]=[string]$original;Write-Request;Refuses {Read-GameplayProjectileRequest $file $id $now};$document[$field]=$original}
 foreach($field in @('segment','actor_token','damage_mc','damage_fraction')){$original=$request[$field];$request[$field]=[string]$original;Write-Request;Refuses {Read-GameplayProjectileRequest $file $id $now};$request[$field]=$original}
 foreach($field in @('run','world_id','target_start_filetime','patch_run','patch_sha256')){$original=$document[$field];$document[$field]='wrong';Write-Request;Refuses {Read-GameplayProjectileRequest $file $id $now};$document[$field]=$original}
 foreach($bad in @(('D'*32),('d'*31),"x');")){$request.projectile=$bad;Write-Request;Refuses {Read-GameplayProjectileRequest $file $id $now}};$request.projectile='d'*32
 $request.damage_mc=1.;$request.damage_fraction=.05;Write-Request;Refuses {Read-GameplayProjectileRequest $file $id $now};$request.damage_mc=0.;$request.damage_fraction=0.
 $request.to.y=2045.;Write-Request;Refuses {Read-GameplayProjectileRequest $file $id $now};$request.to.y=2043.
 $request.from.x=[double]::NaN;Write-Request;Refuses {Read-GameplayProjectileRequest $file $id $now};$request.from.x=120.
 $raw=($document|ConvertTo-Json -Depth 8 -Compress).Replace('"segment":1','"segment":1,"segment":2');[IO.File]::WriteAllText($file,$raw);Refuses {Read-GameplayProjectileRequest $file $id $now}
 Write-Request;$state=New-GameplayProjectilesState $id $dir
 Require ((Get-GameplayProjectileCommands $state $now) -ceq "MineCome.GameplayProjectileTrace('$($id.Run)',1,'$($request.projectile)',1,120,2040,57.6,120,2043,57.6)") 'Trace command differs.'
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
     $state.PendingSinceUtcMs -eq $now) 'Duplicate projectile packet altered dispatch or its deadline.'
 $document.utc_ms++;Write-Request;Refuses {Get-GameplayProjectileCommands $state ($now+2)};$document.utc_ms=$now;Write-Request
 $document.seq=2;Write-Request;Refuses {Get-GameplayProjectileCommands $state ($now+2)};$document.seq=1;Write-Request
 $clear=Receipt;Accept-GameplayProjectileReceipt $state $clear ($now+20)
 $response=Get-Content -LiteralPath $state.HostFile -Raw|ConvertFrom-Json -Depth 8
 Require ($response.seq -eq 1 -and $response.utc_ms -eq $now+20 -and $response.request_utc_ms -eq $now -and $response.reply.operation -ceq 'trace' -and $state.Pending -eq $null) 'Trace response identity/time differs.'
 $published=Get-Content -LiteralPath $state.HostFile -Raw;Accept-GameplayProjectileReceipt $state $clear ($now+30)
 Require ((Get-Content -LiteralPath $state.HostFile -Raw) -ceq $published) 'Duplicate receipt refreshed response timestamp.'
 Require ($state.Timing.Count -eq 1 -and $state.Timing.TotalMs -eq 20 -and $state.Timing.MaxMs -eq 20 -and $state.Timing.DispatchWaitTotalMs -eq 0 -and $state.Timing.NativeWaitTotalMs -eq 20) 'Receipt timing omitted original UTC or counted a duplicate.'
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
 "PASS projectile host: $checks strict identity/payload/profile/motion/immutability/ack/contact/damage/cleanup checks (no game/network)"
}finally{
 $resolved=[IO.Path]::GetFullPath($dir);$tempRoot=[IO.Path]::GetFullPath([IO.Path]::GetTempPath()).TrimEnd('\')+'\'
 if(-not $resolved.StartsWith($tempRoot,[StringComparison]::OrdinalIgnoreCase) -or [IO.Path]::GetFileName($resolved) -notlike 'minecome-projectiles-*'){throw 'Unexpected projectile test cleanup directory.'}
 Remove-Item -LiteralPath $resolved -Recurse -Force
}
