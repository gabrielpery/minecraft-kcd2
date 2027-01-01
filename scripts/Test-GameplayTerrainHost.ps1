#Requires -Version 7.3
# Standalone acquisition/cache/admission checks; no game or network calls.
$ErrorActionPreference='Stop';Set-StrictMode -Version Latest
. (Join-Path $PSScriptRoot 'GameplayTerrainHost.ps1')
$directory=Join-Path ([IO.Path]::GetTempPath()) ('minecome-terrain-'+[guid]::NewGuid().ToString('N'));[void][IO.Directory]::CreateDirectory($directory)
$passed=0;$now=1000000L
function Require([bool]$c,[string]$m){if(-not $c){throw $m}}
function Refuses([scriptblock]$action){$failed=$false;try{& $action|Out-Null}catch{$failed=$true};Require $failed 'Invalid terrain record accepted.'}
function New-Tile([int]$tx,[int]$tz,[double]$height=56){
 $points=@(for($row=0;$row -lt 9;$row++){for($col=0;$col -lt 9;$col++){[ordered]@{index=$row*9+$col+1;x=120+8*$tx+$col-4;y=2040-8*$tz+$row-4;z=$height;nx=0;ny=0;nz=1}}})
 $j=[ordered]@{schema=1;run='b'*32;grid_size=9;spacing=1;walking_area='wide';center=[ordered]@{x=120+8*$tx;y=2040-8*$tz;z=56};points=$points;provenance=@{kind='live_kcd_ground_patch';game_exe_hash='d'*64}}|ConvertTo-Json -Depth 8 -Compress
 [pscustomobject]@{Tx=$tx;Tz=$tz;Json=$j;Sha256=(Get-GameplayTerrainHash $j);Data=($j|ConvertFrom-Json -Depth 8)}
}
$base=New-Tile 0 0;$id=[pscustomobject]@{Run='a'*32;WorldId='11111111-1111-4111-8111-111111111111';Pid=123;Start='133456789012345678';PatchRun='b'*32;PatchHash=$base.Sha256}
function New-State([int]$InitialTerrainRadius=0){
 $coverage=Read-GameplayTerrainCoverage (Join-Path $directory 'missing.json') $id $base
 [pscustomobject]@{Identity=$id;Context=@{GameHash='d'*64};Probe=@{SourceHash='e'*64};Base=$base;Tiles=$coverage.Tiles;Known=$coverage.Known;Generation=0;Digest=$coverage.Digest;
 CacheFile=(Join-Path $directory 'coverage.json');AdmissionFile=(Join-Path $directory 'admission.json');AckFile=(Join-Path $directory 'ack.json');ExpiresUtcMs=$now+86400000;BeginSent=$false;Begin=$null;Terminal=$null;Stopping=$false;Failure=$null;
 LastSendUtcMs=0L;Sequence=0L;Pending=$null;LastPose=$null;TravelLine=$null;Refused=[Collections.Generic.HashSet[string]]::new([StringComparer]::Ordinal);LastRefusal=$null;CapacityReached=$false;Captures=0L;Admissions=0L;InitialTerrainRadius=$InitialTerrainRadius;InitialCoverageComplete=($InitialTerrainRadius -eq 0)}
}
function Pose([int]$seq,[double]$x,[double]$z){[pscustomobject]@{seq=$seq;utc_ms=$now+50*$seq;position=@{x=120+$x;y=2040-$z;z=56}}}
function Write-Json([string]$file,$object){[IO.File]::WriteAllText($file,($object|ConvertTo-Json -Depth 10 -Compress),[Text.UTF8Encoding]::new($false))}
function Test-DroppedScenery($State,$Sample,[long]$At){
 $published=$State.ScenerySamples;$refusals=$State.SceneryRefusals
 Accept-GameplayTerrainReceipt $State $Sample $At
 Require ($State.ScenerySamples -eq $published -and $State.SceneryRefusals -eq $refusals+1 -and !$State.Failure) 'Invalid scenery advanced publication or stopped terrain.'
}
function Test-SceneryHost{
 # Exercise the real constructor and evidence path checks in a temporary tree.
 # Only the process check and the native module loader are offline substitutes.
 function Assert-MineComeProbeContext($Context){Require ($Context.ProjectRoot -eq $directory) 'Unexpected offline probe context.'}
 function New-MineComeProbeRun($Context,$Prefix,$Module,$EntryPoint){
    Require ($EntryPoint -ceq 'GameplayTerrainBegin') 'Unexpected terrain entry point.'
    [pscustomobject]@{SourceHash='e'*64}
 }
 $root=$script:mcGameplayRoot;$plain=$null;$s=$null
 try{
    $script:mcGameplayRoot=$directory
    $folder=Join-Path $directory 'runtime/evidence/offline-session';[void][IO.Directory]::CreateDirectory($folder)
    $patch=Join-Path $folder 'base.json';[IO.File]::WriteAllText($patch,$base.Json,[Text.UTF8Encoding]::new($false))
    $at=[DateTimeOffset]::UtcNow.ToUnixTimeMilliseconds()
    $options=@{Context=[pscustomobject]@{GameHash='d'*64;ProjectRoot=$directory;GamePid=$id.Pid;GameStartedUtc=[DateTime]::FromFileTimeUtc([long]$id.Start)}
        Run=$id.Run;WorldId=$id.WorldId;Patch=[pscustomobject]@{Path=$patch;Run=$id.PatchRun;Hash=$id.PatchHash};ExpiresUtcMs=$at+60000
        CacheFile=(Join-Path $folder 'coverage.json');AdmissionFile=(Join-Path $folder 'admission.json');AckFile=(Join-Path $folder 'ack.json')}
    $file=Join-Path $folder 'host-scenery.json';$temp=$file+'.'+$id.Run+'.tmp'
    $sample=[pscustomobject]@{schema=1;run=$id.Run;event='scenery';result='sampled';active=$true;timers_cancelled=$true;sample=1;
        center=[pscustomobject]@{x=120.125;y=2040.;z=56.};mask=2;ray_count=64;lower=('032'+'000'*30+'dac');upper=('abc'*32)}
    $plain=New-GameplayTerrainHost @options
    Require ((Get-GameplayTerrainCommands $plain $at).Equals("MineCome.GameplayTerrainBegin('$($id.Run)',60000,120,2040,56)")) 'Opt-out begin wire changed.'
    Accept-GameplayTerrainReceipt $plain $sample ($at+1)
    Require (![IO.File]::Exists($file) -and !(Get-GameplayTerrainHostState $plain).PSObject.Properties['ScenerySamples']) 'Opt-out emitted scenery.'
    foreach($conflict in $file,$temp){
        [IO.File]::WriteAllText($conflict,'another session')
        Refuses {New-GameplayTerrainHost @options -Scenery}
        Require ([IO.File]::ReadAllText($conflict) -ceq 'another session') 'Initial file ownership conflict overwrote data.'
        [IO.File]::Delete($conflict)
    }
    $s=New-GameplayTerrainHost @options -Scenery
    Require ($s.SceneryFile -ceq $file -and (Get-GameplayTerrainCommands $s $at).Equals("MineCome.GameplayTerrainBegin('$($id.Run)',60000,120,2040,56,1)")) 'Scenery option did not reach the terrain module.'
    Test-DroppedScenery $s $sample ($at+1)
    Accept-GameplayTerrainReceipt $s ([pscustomobject]@{schema=1;run=$id.Run;event='begin';result='ready';active=$true}) ($at+2)
    Accept-GameplayTerrainReceipt $s $sample ($at+3)
    $first=Read-GameplayTerrainJsonFile $file 2048
    Assert-GameplayTerrainFields $first @('schema','kind','run','world_id','patch_run','patch_sha256','target_pid','target_start_filetime','sample','utc_ms','center','lower','upper')
    Require ($first.schema -eq 1 -and $first.kind -ceq 'minecome_gameplay_scenery_v1' -and $first.run -ceq $id.Run -and $first.world_id -ceq $id.WorldId -and
        $first.target_pid -eq $id.Pid -and $first.target_start_filetime -is [string] -and $first.target_start_filetime -ceq $id.Start -and
        $first.patch_run -ceq $id.PatchRun -and $first.patch_sha256 -ceq $id.PatchHash -and $first.sample -eq 1 -and $first.utc_ms -eq $at+3 -and
        $first.center.x -eq 120.125 -and $first.lower -ceq $sample.lower -and $first.upper -ceq $sample.upper) 'Wrong scenery identity, positions, or sample clock.'
    $original=[IO.File]::ReadAllText($file)
    $ordinary=[ordered]@{schema=1;kind='minecome_gameplay_scenery_v1';run=$id.Run;world_id=$id.WorldId;patch_run=$id.PatchRun;patch_sha256=$id.PatchHash
        target_pid=$id.Pid;target_start_filetime=$id.Start;sample=1;utc_ms=$at+3;center=[ordered]@{x=120.125;y=2040;z=56};lower=$sample.lower;upper=$sample.upper}
    $expected=[Text.Encoding]::UTF8.GetBytes(($ordinary|ConvertTo-Json -Depth 4 -Compress))
    Require ([Convert]::ToBase64String([IO.File]::ReadAllBytes($file)) -ceq [Convert]::ToBase64String($expected)) 'Ordinary scenery wire bytes changed.'
    Test-DroppedScenery $s $sample ($at+4)
    $sample.sample=3
    # Feed the same raw line the camera loop receives. ConvertFrom-Json
    # would silently overwrite a repeated field before validation.
    $raw=$sample | ConvertTo-Json -Depth 4 -Compress
    foreach($broken in $raw.Replace('"sample":3','"sample":3,"sample":3'),$raw.Replace('"center":{','"center":{"x":120,'),$raw.Substring(0,$raw.Length-1),($raw+' '*4096)){
        $before=$s.SceneryRefusals
        Publish-GameplayTerrainScenery $s $broken ($at+4)
        Require ($s.SceneryRefusals -eq $before+1 -and $s.ScenerySamples -eq 1) 'Corrupt scenery wire was accepted.'
    }
    Test-DroppedScenery $s $sample ($at+2)
    Test-DroppedScenery $s $sample ($at+2001)
    Test-DroppedScenery $s $sample $s.ExpiresUtcMs
    $invalid=@{schema=@('1',2);run=@(('f'*32),($id.Run+[char]0));event=@('Scenery');result=@('sampling',"sampled$([char]10)");active=@($false,1);timers_cancelled=@('false');
        sample=@(0,-1,'2',2.01,$true,2147483648L);mask=@(0,'2',3,1.5);ray_count=@(63,65,'64');
        lower=@(('0'*95),('1'*97),('031'+'000'*31),('000'*31+'dad'),('DEF'*32),('000'*32+[char]10),$null);upper=@(('00f'*32),('aaa'*31),('Abc'*32),$true)}
    foreach($field in $invalid.Keys){foreach($value in $invalid[$field]){
        $bad=$sample.PSObject.Copy();$bad.$field=$value;Test-DroppedScenery $s $bad ($at+5)
    }}
    foreach($field in $sample.PSObject.Properties.Name){
        $bad=$sample.PSObject.Copy();$bad.PSObject.Properties.Remove($field);Test-DroppedScenery $s $bad ($at+5)
    }
    $bad=$sample.PSObject.Copy();$bad|Add-Member -NotePropertyName points -NotePropertyValue @();Test-DroppedScenery $s $bad ($at+5)
    foreach($badCenter in @(@{x=8316.1;y=2040.;z=56.},@{x=120.;y=-6156.1;z=56.},@{x=120.;y=2040.;z=312.1},@{x=120.;y=2040.;z=-200.1},
        @{x=[double]::NaN;y=2040.;z=56.},@{x=120.;y=[double]::PositiveInfinity;z=56.},@{x=120.;y=2040.;z='56'},@{x=120.;y=2040.;z=56.;w=1})){
        $bad=$sample.PSObject.Copy();$bad.center=[pscustomobject]$badCenter;Test-DroppedScenery $s $bad ($at+5)
    }
    Require ([IO.File]::ReadAllText($file).Equals($original)) 'Dropped sample refreshed the last snapshot.'
    [void](Get-GameplayTerrainCommands $s ($at+50) (Pose 1 1.4 0))
    Require ((Get-GameplayTerrainCommands $s ($at+100) (Pose 2 1.6 0)) -like '*Capture*1,1,0*') 'Scenery blocked normal tile acquisition.'
    $pending=$s.Pending;$sample.upper='000'*32;$sample.timers_cancelled=$false
    Publish-GameplayTerrainScenery $s ($sample|ConvertTo-Json -Depth 4 -Compress) ($at+101)
    $next=Read-GameplayTerrainJsonFile $file 2048
    Require ($next.sample -eq 3 -and $next.upper -ceq $sample.upper -and $next.utc_ms -eq $at+101 -and ![IO.File]::Exists($temp)) 'A valid gap did not atomically replace the scenery snapshot.'
    $sample.sample=2;Test-DroppedScenery $s $sample ($at+102)
    $sample.sample=4
    $retries=$s.SceneryRelay.Retries;$recovered=$s.SceneryRelay.Recovered
    $locked=[IO.File]::Open($file,[IO.FileMode]::Open,[IO.FileAccess]::Read,[IO.FileShare]::Read)
    try{
        Accept-GameplayTerrainReceipt $s $sample ($at+103)
        Require ($s.SceneryRelay.Pending -and ![IO.File]::Exists($temp)) 'A brief conflict did not defer exactly one scan in memory.'
        [void](Get-GameplayTerrainCommands $s ($at+103))
        Require ($s.SceneryRelay.Pending) 'Conflicting publication spun in its original clock tick.'
        [void](Get-GameplayTerrainCommands $s ($at+104))
        Require (!$s.SceneryRelay.Pending) 'The last attempt queued another retry.'
    }finally{$locked.Dispose()}
    Require ($s.SceneryRelay.Retries -eq $retries+3 -and $s.SceneryRelay.Recovered -eq $recovered) 'Locked replacement retries must be bounded.'
    Test-DroppedScenery $s $sample ($at+104)
    Require ($s.SceneryRelay.Retries -eq $retries+3) 'Dropped sample was retried on replay.'
    Require (![IO.File]::Exists($temp) -and (Read-GameplayTerrainJsonFile $file 2048).sample -eq 3) 'Failed publication leaked a temporary file or replayed.'
    Require ($s.SceneryDrops.Inactive -gt 0 -and $s.SceneryDrops.Invalid -gt 0 -and
        $s.SceneryDrops.IO -eq 1 -and $s.SceneryDrops.LastError -in 5,32,33) 'Missing or misclassified scenery drop diagnostics.'
    Require (($s.SceneryDrops.Inactive+$s.SceneryDrops.Invalid+$s.SceneryDrops.IO) -eq $s.SceneryRefusals) 'Scenery refusal accounting drifted.'
    $sample.sample=5;Accept-GameplayTerrainReceipt $s $sample ($at+105)
    $prior=[IO.File]::ReadAllText($file)
    $flying=$sample.PSObject.Copy();$flying.sample=6
    $flying|Add-Member -NotePropertyName glide -NotePropertyValue $true
    # Keep the ordinary distances valid to isolate strict flag/field validation.
    $raw=$flying|ConvertTo-Json -Depth 4 -Compress
    foreach($field in '"glide":false','"glide":null','"glide":"true"','"glide":1','"glide":[true]','"Glide":true',
        '"glide":true,"glide":true','"glide":false,"gl\u0069de":true','"glide":true,"extra":0'){
        $before=$s.SceneryRefusals
        Publish-GameplayTerrainScenery $s ($raw.Replace('"glide":true',$field)) ($at+106)
        Require ($s.SceneryRefusals -eq $before+1 -and $s.ScenerySamples -eq 3) "Invalid scenery flag accepted: $field"
    }
    $flying.lower='019'+'000'*30+'dac';$flying.upper='000'*31+'019'
    foreach($ring in 'lower','upper'){
        foreach($value in '018','dad','01A'){
            $bad=$flying.PSObject.Copy();$bad.$ring='000'*31+$value
            Test-DroppedScenery $s $bad ($at+106)
        }
    }
    $bad=$flying.PSObject.Copy();$bad.ray_count=65;Test-DroppedScenery $s $bad ($at+106)
    $bad=$flying.PSObject.Copy();$bad.PSObject.Properties.Remove('glide');Test-DroppedScenery $s $bad ($at+106)
    Require ([IO.File]::ReadAllText($file).Equals($prior)) 'Invalid gliding sample refreshed the prior snapshot.'
    Publish-GameplayTerrainScenery $s ($flying|ConvertTo-Json -Depth 4 -Compress) ($at+106)
    $current=Read-GameplayTerrainJsonFile $file 2048
    Assert-GameplayTerrainFields $current (@($ordinary.Keys)+'glide')
    Require ($current.glide -is [bool] -and $current.glide -and $current.sample -eq 6 -and $current.utc_ms -eq $at+106 -and
        $current.lower -ceq $flying.lower -and $current.upper -ceq $flying.upper) 'Gliding sample lost its flag or changed the two-millimetre units.'
    $sample.sample=6;Test-DroppedScenery $s $sample ($at+107)
    $flying.sample=7;$flying.lower='000'*32;$flying.upper='000'*32
    Accept-GameplayTerrainReceipt $s $flying ($at+107)
    Require ((Read-GameplayTerrainJsonFile $file 2048).glide) 'Empty gliding sample lost its mode.'
    $sample.sample=8;Accept-GameplayTerrainReceipt $s $sample ($at+108)
    $landed=Read-GameplayTerrainJsonFile $file 2048
    Require ($landed.sample -eq 8 -and !$landed.PSObject.Properties['glide'] -and $landed.lower -ceq $sample.lower) 'Glide flag persisted after landing.'
    function Send-ContendedScan([int]$Number,[long]$Time){
        $sample.sample=$Number
        $lock=[IO.File]::Open($file,[IO.FileMode]::Open,[IO.FileAccess]::Read,[IO.FileShare]::Read)
        try{Accept-GameplayTerrainReceipt $s $sample $Time}finally{$lock.Dispose()}
        Require ($s.SceneryRelay.Pending -and ![IO.File]::Exists($temp)) 'Deferred scan leaked a temporary file.'
    }
    Send-ContendedScan 9 ($at+109)
    Test-DroppedScenery $s $sample ($at+110)
    Require ((Read-GameplayTerrainJsonFile $file 2048).sample -eq 8) 'Replay replaced a queued scan.'
    [void](Get-GameplayTerrainCommands $s ($at+119))
    $after=Read-GameplayTerrainJsonFile $file 2048
    Require (!$s.SceneryRelay.Pending -and $after.sample -eq 9 -and $after.utc_ms -eq $at+109 -and
        $s.SceneryRelay.Recovered -gt $recovered) 'Delayed publication lost its timestamp or sequence.'
    Send-ContendedScan 10 ($at+120)
    [void](Get-GameplayTerrainCommands $s ($at+221))
    Require (!$s.SceneryRelay.Pending -and (Read-GameplayTerrainJsonFile $file 2048).sample -eq 9) 'Expired scan was delivered.'
    Send-ContendedScan 11 ($at+222)
    $sample.sample=12;Accept-GameplayTerrainReceipt $s $sample ($at+223)
    [void](Get-GameplayTerrainCommands $s ($at+224))
    Require (!$s.SceneryRelay.Pending -and (Read-GameplayTerrainJsonFile $file 2048).sample -eq 12) 'Newer scan was overwritten.'
    Send-ContendedScan 13 ($at+225)
    [void](Get-GameplayTerrainStopCommand $s);$sample.sample=14;Test-DroppedScenery $s $sample ($at+226)
    Require (!$s.SceneryRelay.Pending -and (Read-GameplayTerrainJsonFile $file 2048).sample -eq 12) 'Pending scan survived shutdown.'
    $report=Get-GameplayTerrainHostState $s
    Require ($report.SceneryRetries -eq $s.SceneryRelay.Retries -and $report.SceneryRecovered -eq $s.SceneryRelay.Recovered -and
        $report.SceneryDrops.IO -eq 1 -and $report.SceneryDrops.Obsolete -eq 3 -and
        $report.SceneryDeferred -eq 5 -and $report.SceneryRefusals -eq $s.SceneryRefusals+3) 'Scenery retry diagnostics missing from report.'
    Require ($report.ScenerySamples -eq 8 -and $report.SceneryNonempty -eq 7 -and $report.SceneryRefusals -gt 0 -and !$s.Failure -and $s.Pending -eq $pending -and !$pending.Points.Count -and
        !$s.Captures -and !$s.Admissions -and !$s.Generation -and !$s.Refused.Count -and $s.Known.Count -eq 1 -and
        ![IO.File]::Exists($s.CacheFile) -and ![IO.File]::Exists($s.AckFile) -and ![IO.File]::Exists($s.AdmissionFile)) 'Temporary scenery changed terrain state or durable files.'
 }finally{
    $script:mcGameplayRoot=$root
    if($plain){$plain.Known.Dispose()};if($s){$s.Known.Dispose()}
 }
}
function Test-TravelForecast([double]$angle){
 # A deterministic scheduler check, not a claim about native frame rates.
 # Model a 200 ms handoff and the same two-tick safety rectangle as the
 # Creative flight controller. The placeholder values test only the index.
 $state=New-State
 try{
    $rad=$angle*[Math]::PI/180.;$vx=1.086*[Math]::Cos($rad);$vz=1.086*[Math]::Sin($rad)
    $x=0.;$z=0.;$wx=0.;$wz=0.;$at=0;$pauses=0
    for($t=1;$t -le 520;$t++){
        if($state.Pending -and $t -ge $at){
            $p=$state.Pending;$state.Known["$($p.Tx),$($p.Tz)"]=$true;$state.Pending=$null
        }
        $pick=Find-GameplayTerrainFrontier $state (Pose $t $x $z)
        if($pick){
            Require (!$state.Pending -and !$state.Known.ContainsKey("$($pick.Tx),$($pick.Tz)")) 'Repeated or overlapping tile request.'
            $state.Pending=$pick;$at=$t+4
        }
        $tx=[int][Math]::Floor(($x+4)/8);$tz=[int][Math]::Floor(($z+4)/8)
        Require ($state.Known.ContainsKey("$tx,$tz")) 'Flight left confirmed terrain.'
        $wx+=[Math]::Clamp($vx-$wx,-.10,.10);$wz+=[Math]::Clamp($vz-$wz,-.10,.10)
        $nx=[int][Math]::Floor(($x+4+2*$wx+.33*[Math]::Sign($wx))/8)
        $nz=[int][Math]::Floor(($z+4+2*$wz+.33*[Math]::Sign($wz))/8)
        if(!$state.Known.ContainsKey("$nx,$tz") -or !$state.Known.ContainsKey("$tx,$nz") -or !$state.Known.ContainsKey("$nx,$nz")){
            $pauses++;$wx=0.;$wz=0.
        }
        $x+=$wx;$z+=$wz
    }
    Require ($pauses -le 5 -and $state.Known.Count -le 130 -and [Math]::Sqrt($x*$x+$z*$z) -ge 540) "Excessive terrain waits or overfetch at $angle degrees."
 }finally{$state.Known.Dispose()}
}
function Test-GlideForecast([double]$angle){
 # A slow 1 s lead-in, then a boost in the same direction. The receiver
 # needs every tile in the 0.31 m swept footprint including diagonal gaps.
 $s=New-State
 try{
    foreach($a in -1,0,1){foreach($b in -1,0,1){if($a -or $b){$s.Known["$a,$b"]=$true}}}
    $rad=$angle*[Math]::PI/180.;$x=0.;$z=0.;$at=0
    for($i=1;$i -le 82;$i++){
        if($s.Pending -and $i -ge $at){
            $s.Known["$($s.Pending.Tx),$($s.Pending.Tz)"]=$true;$s.Pending=$null
        }
        $p=Pose $i $x $z;$p|Add-Member -NotePropertyName gliding -NotePropertyValue $true
        $pick=Find-GameplayTerrainFrontier $s $p
        if($pick){
            Require (!$s.Pending -and !$s.Known.ContainsKey("$($pick.Tx),$($pick.Tz)")) 'Replayed glide tile.'
            $s.Pending=$pick;$at=$i+2
        }
        $speed=if($i -lt 21){.15}else{1.68}
        $nx=$x+[Math]::Cos($rad)*$speed;$nz=$z+[Math]::Sin($rad)*$speed
        $xmin=[Math]::Floor(([Math]::Min($x,$nx)+4-.31)/8);$xmax=[Math]::Floor(([Math]::Max($x,$nx)+4+.31)/8)
        $zmin=[Math]::Floor(([Math]::Min($z,$nz)+4-.31)/8);$zmax=[Math]::Floor(([Math]::Max($z,$nz)+4+.31)/8)
        for($a=$xmin;$a -le $xmax;$a++){for($b=$zmin;$b -le $zmax;$b++){
            Require ($s.Known.ContainsKey("$a,$b")) "Boost crossed unknown tile $a,$b at $angle degrees on tick $i."
        }}
        $x=$nx;$z=$nz
    }
    Require ($s.Known.Count -lt 48 -and $s.TravelLine) 'Excessive glide captures or missing heading.'
    $null=Find-GameplayTerrainFrontier $s (Pose 83 $x $z)
    Require (!$s.TravelLine) 'Stale glide heading retained after landing.'
 }finally{$s.Known.Dispose()}
}
try{
 $s=New-State
 foreach($pair in @(@(1,0),@(-1,0),@(0,1),@(0,-1))){$t=New-Tile $pair[0] $pair[1];$tile=ConvertTo-GameplayTerrainTile $t.Tx $t.Tz $t.Json $t.Sha256 $base;Require (Test-GameplayTerrainConnection $s.Known $tile) 'Cardinal edge failed.'}
 Require (-not(Test-GameplayTerrainConnection $s.Known (New-Tile 1 0 56.001))) 'Changed edge accepted.'
 Require (-not(Test-GameplayTerrainConnection $s.Known (New-Tile 2 0))) 'Disconnected tile accepted.';$passed++
 $t=New-Tile 1 0;Refuses {ConvertTo-GameplayTerrainTile 2 0 $t.Json $t.Sha256 $base};Refuses {ConvertTo-GameplayTerrainTile 1 0 $t.Json ('f'*64) $base}
 $bad=$t.Data;$bad.points[0].nz=.1;$raw=$bad|ConvertTo-Json -Depth 8 -Compress;Refuses {ConvertTo-GameplayTerrainTile 1 0 $raw (Get-GameplayTerrainHash $raw) $base}
 Refuses {ConvertFrom-GameplayTerrainJson '{"schema":1,"schema":2}'};$passed++
 # Actual KCD ray positions cross float32 precision boundaries. Match only
 # the exact float representation; the neighboring float is still refused.
 $rounded=New-Tile 1 -1;$rounded.Data.center.y=2048.6510009765625
 foreach($point in $rounded.Data.points){$row=[Math]::Floor(($point.index-1)/9);$point.y=[double][single]($rounded.Data.center.y+$row-4)}
 $roundedBase=New-Tile 0 0;$roundedBase.Data.center.y=2040.6510009765625
 $raw=$rounded.Data|ConvertTo-Json -Depth 8 -Compress
 [void](ConvertTo-GameplayTerrainTile 1 -1 $raw (Get-GameplayTerrainHash $raw) $roundedBase)
 $point=$rounded.Data.points[36];$point.y=[double][BitConverter]::Int32BitsToSingle([BitConverter]::SingleToInt32Bits([single]$point.y)+1)
 $raw=$rounded.Data|ConvertTo-Json -Depth 8 -Compress;Refuses {ConvertTo-GameplayTerrainTile 1 -1 $raw (Get-GameplayTerrainHash $raw) $roundedBase}
 Require (-not(Test-GameplayTerrainCoordinate 2048.65085 2048.6510009765625)) 'Off-grid near-float hit accepted.';$passed++
 Require (Test-GameplayTerrainCell $s -4 3) 'Base corner rejected.';Require (-not(Test-GameplayTerrainCell $s 4 0)) 'Unknown cell accepted.'
 Require (Test-GameplayTerrainPose $s (Pose 1 3.68 0)) 'Covered footprint rejected.';Require (-not(Test-GameplayTerrainPose $s (Pose 1 3.70 0))) 'Uncovered footprint accepted.';$passed++
 foreach($invalid in $true,'1',[double]::NaN,[double]::PositiveInfinity){
  $p=Pose 1 0 0;$p.position.z=$invalid;Require (-not(Test-GameplayTerrainPose $s $p)) 'Invalid vertical coordinate accepted.'
 }
 $corner=New-State;$corner.Known.Add('-1,0',(New-Tile -1 0));$corner.Known.Add('0,1',(New-Tile 0 1))
 Require (-not(Test-GameplayTerrainPose $corner (Pose 1 -4 4))) 'Footprint crossed an unknown diagonal.'
 $corner.Known.Add('-1,1',(New-Tile -1 1))
 Require (Test-GameplayTerrainPose $corner (Pose 1 -4 4)) 'Covered four-tile corner rejected.';$passed++
 Require ($null -eq (Find-GameplayTerrainFrontier $s (Pose 1 0 0))) 'Initial idle capture.'
 Require ($null -eq (Find-GameplayTerrainFrontier $s (Pose 2 0 0))) 'Stationary capture.'
 $s.LastPose=Pose 2 .6 0
 Require ($null -eq (Find-GameplayTerrainFrontier $s (Pose 3 .70 0))) 'Slow movement requested capture too early.'
 $next=Find-GameplayTerrainFrontier $s (Pose 4 .80 0);Require ($next.Tx -eq 1 -and $next.Tz -eq 0) 'East frontier not requested before boundary braking.'
 $s.LastPose=Pose 5 0 -1.4;$next=Find-GameplayTerrainFrontier $s (Pose 6 0 -1.6);Require ($next.Tx -eq 0 -and $next.Tz -eq -1) 'North coordinate sign differs.';$passed++
 $s.LastPose=Pose 7 0 0;$next=Find-GameplayTerrainFrontier $s (Pose 8 -1 1)
 Require ($next.Tx -eq -1 -and $next.Tz -eq 0 -and $next.Score -eq 3) 'Diagonal tie lost X priority.'
 $s.LastPose=Pose 9 0 0;$next=Find-GameplayTerrainFrontier $s (Pose 10 -1 2)
 Require ($next.Tx -eq 0 -and $next.Tz -eq 1 -and $next.Score -eq 1) 'Closer diagonal edge missed.'
 $null=$s.Refused.Add('0,1');$s.LastPose=Pose 11 0 0;$next=Find-GameplayTerrainFrontier $s (Pose 12 -1 2)
 Require ($next.Tx -eq -1 -and $next.Tz -eq 0) 'Refused edge masked reachable edge.';$passed+=3
 $s=New-State;$s.LastPose=Pose 1 -.9 0
 $next=Find-GameplayTerrainFrontier $s (Pose 2 0 0)
 Require ($next.Tx -eq 1 -and $next.Tz -eq 0) 'Fast flight needs terrain before the old 3.25m threshold.'
 $s.Known['1,0']=New-Tile 1 0
 $next=Find-GameplayTerrainFrontier $s (Pose 3 .9 0)
 Require ($next.Tx -eq 2 -and $next.Tz -eq 0) 'Sprint flight did not look through the first known tile.'
 $s.Known['0,-1']=New-Tile 0 -1;$s.LastPose=Pose 4 1.2 -1.2
 $next=Find-GameplayTerrainFrontier $s (Pose 5 1.4 -1.4)
 Require ($next.Tx -eq 1 -and $next.Tz -eq -1) 'Diagonal coverage hole missed.'
 $null=$s.Refused.Add('1,-1')
 Require ($null -eq (Find-GameplayTerrainFrontier $s (Pose 6 1.6 -1.6))) 'Refused diagonal retried.'
 $s=New-State;$s.LastPose=Pose 7 3.5 0
 $next=Find-GameplayTerrainFrontier $s (Pose 8 3.5 0)
 Require ($next.Tx -eq 1 -and $next.Tz -eq 0) 'Stopped checkpoint close to frontier cannot acquire terrain.'
 $null=$s.Refused.Add('1,0');$s.LastPose=Pose 9 0 0
 Require ($null -eq (Find-GameplayTerrainFrontier $s (Pose 10 1 0))) 'Refused edge did not block disconnected lookahead.'
 $s=New-State;$s.LastPose=Pose 10 -.6 0
 Require ($null -eq (Find-GameplayTerrainFrontier $s (Pose 15 0 0))) 'Five ticks of slow motion were mistaken for one fast tick.'
 $s.LastPose=Pose 16 -3 0;$glide=Pose 17 0 0;$glide|Add-Member -NotePropertyName gliding -NotePropertyValue $true
 $next=Find-GameplayTerrainFrontier $s $glide
 Require ($next.Tx -eq 1 -and $next.Tz -eq 0) 'A glider must request the nearest reachable tile first.';$passed+=8
 $s=New-State;Require ((Get-GameplayTerrainCommands $s $now) -like '*Begin*120,2040,56*') 'Begin command differs.'
 Accept-GameplayTerrainReceipt $s ([pscustomobject]@{schema=1;run=$id.Run;event='begin';result='ready';active=$true}) $now
 foreach($life in 'dead','respawn'){
  $s.LastPose=Pose 4 0 0;$edge=Pose 5 2 0;$edge|Add-Member -NotePropertyName lifecycle -NotePropertyValue $life
  $out=Get-GameplayTerrainCommands $s ($now+25) $edge
  Require (!$out -and $null -eq $s.LastPose -and $null -eq $s.Pending) "Lifecycle $life started capture"
  $passed++
 }
 [void](Get-GameplayTerrainCommands $s ($now+50) (Pose 1 1.4 0));$command=Get-GameplayTerrainCommands $s ($now+100) (Pose 2 1.6 0)
 Require ($command -like '*Capture*1,1,0*') 'Motion did not request tile.';Require ($s.Generation -eq 0) 'Request admitted early.'
 $t=New-Tile 1 0;$receipt=[pscustomobject]@{schema=1;run=$id.Run;event='captured';result='sampled';active=$true;request=1;tx=1;tz=0;ray_count=81;mask=256;anchor=$base.Data.center}
 Refuses {Accept-GameplayTerrainReceipt $s $receipt ($now+200)}
 for($i=0;$i -lt 81;$i+=9){
  $batch=[pscustomobject]@{schema=1;run=$id.Run;event='samples';result='sampling';active=$true;request=1;tx=1;tz=0;ray_count=$i+9;mask=256;first=$i+1;count=9;points=@($t.Data.points[$i..($i+8)])}
  $batch.first++;Refuses {Accept-GameplayTerrainReceipt $s $batch ($now+250)};$batch.first--
  Accept-GameplayTerrainReceipt $s $batch ($now+250);Refuses {Accept-GameplayTerrainReceipt $s $batch ($now+251)}
  Require (-not [IO.File]::Exists($s.AdmissionFile)) 'Partial terrain batch published.'
 }
 $receipt|Add-Member -NotePropertyMembers @{floor_indices=@(2,6);floor_mask=1;extra_rays=14}
 Refuses {Accept-GameplayTerrainReceipt $s $receipt ($now+300)}
 $s|Add-Member -NotePropertyName SceneryRelay -NotePropertyValue $true
 foreach($invalid in @(@{floor_mask=256},@{extra_rays=13},@{extra_rays=30},@{floor_indices=@(6,6)},@{floor_indices=@(9,1)},@{floor_indices=@(1,82)},@{floor_indices='x'})){
  $bad=$receipt.PSObject.Copy()
  foreach($k in $invalid.Keys){$bad.$k=$invalid[$k]}
  Refuses {Accept-GameplayTerrainReceipt $s $bad ($now+300)}
 }
 Accept-GameplayTerrainReceipt $s $receipt ($now+300)
 $ad=Read-GameplayTerrainJsonFile $s.AdmissionFile 131072;Require ($ad.utc_ms -eq $now+100 -and $ad.generation -eq 1 -and $ad.tile_sha256 -ceq $s.Pending.Tile.Sha256) 'Capture identity or original time changed.'
 $floor=($ad.tile_json|ConvertFrom-Json).provenance.static_floor
 Require ($floor.mask -eq 1 -and $floor.extra_rays -eq 14 -and ($floor.indices -join ',') -ceq '2,6') 'Lost static floor provenance.'
 $s.PSObject.Properties.Remove('SceneryRelay')
 Require ($s.Known.Count -eq 1 -and $s.Generation -eq 0) 'Capture admitted before durable ack.'
 [void](Get-GameplayTerrainCommands $s ($now+301) (Pose 6 3.2 0));Require ($s.Sequence -eq 1) 'Second capture raced pending admission.';$passed++
 $ack=[ordered]@{schema=1;kind='minecome_gameplay_terrain_ack_v1';run=$id.Run;world_id=$id.WorldId;patch_run=$id.PatchRun;patch_sha256=$id.PatchHash;target_pid=$id.Pid;target_start_filetime=$id.Start;generation=1;tx=1;tz=0;tile_sha256=$s.Pending.Tile.Sha256;status='admitted';coverage_digest=(Get-GameplayTerrainDigest $id.PatchHash @($base,$s.Pending.Tile))}
 $ack.tile_sha256='f'*64;Write-Json $s.AckFile $ack;Refuses {Read-GameplayTerrainAck $s};$ack.tile_sha256=$s.Pending.Tile.Sha256
 Write-Json $s.AckFile $ack
 # Reuse the same verified tile and acknowledgement on independent indexes.
 # Only the most recent measured motion may drive a second request.
 foreach($case in 'stopped','turned','landed','expired','future','lifecycle'){
  $trial=New-State
  try{
   $trial.BeginSent=$true;$trial.Begin=$s.Begin;$trial.Pending=$s.Pending.PSObject.Copy()
   $trial.Sequence=1;$trial.LastSendUtcMs=$now+200;$trial.LastPose=Pose 5 2.4 0
   $null=Find-GameplayTerrainFrontier $trial (Pose 6 3.2 0)
   Require ($trial.TravelLine -and !$trial.TravelLine.Glide) 'Pending movement did not retain a direction.'
   $at=$now+355;$current=$null
   switch($case){
    'stopped' {$null=Find-GameplayTerrainFrontier $trial (Pose 7 3.2 0)}
    'turned' {$null=Find-GameplayTerrainFrontier $trial (Pose 7 3.2 -1)}
    'landed' {
     $trial.LastPose|Add-Member -NotePropertyName gliding -NotePropertyValue $true
     $null=Find-GameplayTerrainFrontier $trial (Pose 7 3.6 0)
    }
    'expired' {$at=$now+401}
    'future' {$at=$now+299}
    'lifecycle' {$current=Pose 7 3.2 0;$current|Add-Member -NotePropertyName lifecycle -NotePropertyValue 'depart'}
   }
   $out=Get-GameplayTerrainCommands $trial $at $current
   Require ($trial.Generation -eq 1 -and $trial.Known.Count -eq 2) "Lost acknowledgement on $case"
   if($case -eq 'turned'){
    Require ($trial.Sequence -eq 2 -and $trial.Pending.Tz -eq -1) 'Acknowledgement followed the old direction after a turn.'
   }else{Require (!$trial.Pending -and $out -notlike '*Capture*') "Stale direction requested another tile on $case"}
   $passed++
  }finally{$trial.Known.Dispose()}
 }
 $next=Get-GameplayTerrainCommands $s ($now+302)
 Require ($s.Generation -eq 1 -and $s.Known.Count -eq 2) 'Matching durable ack did not advance.'
 Require ($s.Sequence -eq 2 -and $s.Pending.Tx -eq 2 -and $s.Pending.Tz -eq 0 -and $next -like '*Capture*2,2,0*') 'Wasted the acknowledgement between two fast flight updates.';$passed++
 Require (Test-GameplayTerrainPose $s (Pose 7 4 0)) 'Admitted seam remains blocked.';Read-GameplayTerrainAck $s;Require ($s.Generation -eq 1) 'Duplicate ack advanced generation.';$passed++
 $cache=[ordered]@{schema=1;kind='minecome_gameplay_coverage_v1';world_id=$id.WorldId;patch_run=$id.PatchRun;patch_sha256=$id.PatchHash;generation=1;digest=$s.Digest;tiles=@(@{tx=1;tz=0;sha256=$s.Tiles[1].Sha256;json=$s.Tiles[1].Json})}
 Write-Json $s.CacheFile $cache;$reopen=Read-GameplayTerrainCoverage $s.CacheFile $id $base;Require ($reopen.Known.Count -eq 2 -and $reopen.Digest -ceq $s.Digest) 'Owned cache reopen differs.'
 $cache.world_id='foreign';Write-Json $s.CacheFile $cache;Refuses {Read-GameplayTerrainCoverage $s.CacheFile $id $base};$cache.world_id=$id.WorldId
 $cache.tiles[0].sha256='f'*64;Write-Json $s.CacheFile $cache;Refuses {Read-GameplayTerrainCoverage $s.CacheFile $id $base};$passed++
 $wrongBuild=New-Tile 1 0;$wrongBuild.Data.provenance.game_exe_hash='f'*64;$raw=$wrongBuild.Data|ConvertTo-Json -Depth 8 -Compress
 Refuses {ConvertTo-GameplayTerrainTile 1 0 $raw (Get-GameplayTerrainHash $raw) $base};$passed++
 $s=New-State;$s.BeginSent=$true;$s.Begin=@{active=$true};$s.Pending=[pscustomobject]@{Request=1;Tx=-1;Tz=0;RequestedUtcMs=$now;Tile=$null}
 Accept-GameplayTerrainReceipt $s ([pscustomobject]@{schema=1;run=$id.Run;event='refused';result='terrain_miss';active=$true;request=1;tx=-1;tz=0;ray_count=1;mask=256}) ($now+100)
 Require ($s.Refused.Contains('-1,0') -and $null -eq $s.Pending -and -not $s.Failure) 'Unknown terrain stopped valid session.'
 [void](Get-GameplayTerrainStopCommand $s);Accept-GameplayTerrainReceipt $s ([pscustomobject]@{schema=1;run=$id.Run;event='terminal';result='explicit_stop';active=$false;timers_cancelled=$true}) ($now+101)
 Require ((Get-GameplayTerrainHostState $s).CleanupComplete) 'Cleanup unconfirmed.';$passed++
 # Optional initial ring uses the SAME capture chunks, admission and durable
 # acknowledgement path while the player remains still. No fabricated tiles.
 foreach($file in @('ack.json','admission.json')){[IO.File]::Delete((Join-Path $directory $file))}
 $s=New-State -InitialTerrainRadius 1
 [void](Get-GameplayTerrainCommands $s $now)
 Accept-GameplayTerrainReceipt $s ([pscustomobject]@{schema=1;run=$id.Run;event='begin';result='ready';active=$true}) $now
 Require ((Get-GameplayTerrainHostState $s).InitialCaptureMissing.Count -eq 8) 'Initial ring hid unknown tiles.'
 for($round=1;$round -le 8;$round++){
  $at=$now+500*$round;$command=Get-GameplayTerrainCommands $s $at (Pose $round 0 0)
  Require ($command -like '*GameplayTerrainCapture*' -and $s.Pending.Request -eq $round) 'Idle ring did not capture serially.'
  $p=$s.Pending;$t=New-Tile $p.Tx $p.Tz
  Require (Test-GameplayTerrainConnection $s.Known $t) 'Initial request disconnected from acknowledged coverage.'
  for($i=0;$i -lt 81;$i+=9){
   Accept-GameplayTerrainReceipt $s ([pscustomobject]@{schema=1;run=$id.Run;event='samples';result='sampling';active=$true;request=$p.Request;tx=$p.Tx;tz=$p.Tz;ray_count=$i+9;mask=256;first=$i+1;count=9;points=@($t.Data.points[$i..($i+8)])}) ($at+50)
  }
  Accept-GameplayTerrainReceipt $s ([pscustomobject]@{schema=1;run=$id.Run;event='captured';result='sampled';active=$true;request=$p.Request;tx=$p.Tx;tz=$p.Tz;ray_count=81;mask=256;anchor=$base.Data.center}) ($at+100)
  [void](Get-GameplayTerrainCommands $s ($at+110) (Pose ($round+20) 0 0))
  Require (-not $s.InitialCoverageComplete -and $s.Known.Count -eq $round -and $s.Sequence -eq $round -and $null -ne $s.Pending) 'Initial capture skipped durable admission.'
  $next=@($s.Tiles.ToArray())+@($p.Tile)
  $ack=[ordered]@{schema=1;kind='minecome_gameplay_terrain_ack_v1';run=$id.Run;world_id=$id.WorldId;patch_run=$id.PatchRun;patch_sha256=$id.PatchHash;target_pid=$id.Pid;target_start_filetime=$id.Start;generation=$round;tx=$p.Tx;tz=$p.Tz;tile_sha256=$p.Tile.Sha256;status='admitted';coverage_digest=(Get-GameplayTerrainDigest $id.PatchHash $next)}
  Write-Json $s.AckFile $ack;Read-GameplayTerrainAck $s
 }
 $status=Get-GameplayTerrainHostState $s
 Require ($status.InitialCaptureComplete -and $status.TileCount -eq 9 -and $status.Generation -eq 8 -and $status.InitialCaptureMissing.Count -eq 0) 'Initial ring did not finish with nine acknowledged tiles.'
 Require ($null -eq (Find-GameplayTerrainInitialFrontier $s) -and $s.InitialCoverageComplete) 'Completed ring requested duplicates.'
 Require (Test-GameplayTerrainPose $s (Pose 30 8 8)) 'Captured ring corner remains blocked.'
 $s.LastPose=Pose 31 8.70 0;[void](Get-GameplayTerrainCommands $s ($at+200) (Pose 32 8.80 0));$frontier=$s.Pending
 Require ($frontier.Tx -eq 2 -and $frontier.Tz -eq 0) 'Ordinary exploration did not continue after initial ring.'
 $cache=[ordered]@{schema=1;kind='minecome_gameplay_coverage_v1';world_id=$id.WorldId;patch_run=$id.PatchRun;patch_sha256=$id.PatchHash;generation=$s.Generation;digest=$s.Digest;tiles=@($s.Tiles|Select-Object -Skip 1|ForEach-Object {@{tx=$_.Tx;tz=$_.Tz;sha256=$_.Sha256;json=$_.Json}})}
 Write-Json $s.CacheFile $cache;$reopen=Read-GameplayTerrainCoverage $s.CacheFile $id $base
 Require ($reopen.Known.Count -eq 9 -and $reopen.Generation -eq 8 -and $reopen.Digest -ceq $s.Digest) 'Initial coverage cache did not reopen.';$passed++
 $s=New-State -InitialTerrainRadius 1
 [void]$s.Refused.Add('1,0');$frontier=Find-GameplayTerrainInitialFrontier $s;$status=Get-GameplayTerrainHostState $s
 Require ($frontier.Tx -eq -1 -and $frontier.Tz -eq 0 -and -not $s.InitialCoverageComplete -and -not $status.InitialCaptureComplete -and $status.InitialCaptureRefused -eq 1 -and $s.Known.Count -eq 1) 'Refused initial terrain retried or became known.';$passed++
 foreach($angle in 0,6.72,-6.72,30,120,-150,-60){Test-TravelForecast $angle;$passed++}
 foreach($angle in 0,45,-48.05,132,210,-80){Test-GlideForecast $angle;$passed++}
 # A gliding player can be more than eight metres above a sloped
 # origin. Admit only explicitly sampled exploration origins.
 $slope=(New-Tile 0 0 47).Data
 $slope.points[0].z=46
 $json=$slope|ConvertTo-Json -Compress -Depth 8
 Refuses { ConvertTo-GameplayTerrainTile 0 0 $json (Get-GameplayTerrainHash $json) $base }
 $slope|Add-Member -NotePropertyName vertical_profile -NotePropertyValue 'explore'
 $json=$slope|ConvertTo-Json -Compress -Depth 8
 $origin=ConvertTo-GameplayTerrainTile 0 0 $json (Get-GameplayTerrainHash $json) $base
 Require ($origin.Data.points[0].z -eq 46) 'Explore origin lost the downhill sample.'
 $slope.vertical_profile='other'
 $json=$slope|ConvertTo-Json -Compress -Depth 8
 Refuses { ConvertTo-GameplayTerrainTile 0 0 $json (Get-GameplayTerrainHash $json) $base }
 $slope.vertical_profile='explore'
 foreach($height in 55.01,-65){
  $slope.points[0].z=$height
  $json=$slope|ConvertTo-Json -Compress -Depth 8
  Refuses { ConvertTo-GameplayTerrainTile 0 0 $json (Get-GameplayTerrainHash $json) $base }
 }
 $passed++
 Test-SceneryHost;$passed++
 Write-Output "PASS $passed gameplay terrain host checks (no game/network)"
}finally{
 $resolved=[IO.Path]::GetFullPath($directory);$tempRoot=[IO.Path]::GetFullPath([IO.Path]::GetTempPath()).TrimEnd('\')+'\'
 if(-not $resolved.StartsWith($tempRoot,[StringComparison]::OrdinalIgnoreCase) -or [IO.Path]::GetFileName($resolved) -notlike 'minecome-terrain-*'){throw 'Refused unexpected fixture cleanup target.'}
 Remove-Item -LiteralPath $resolved -Recurse -Force
}
