#Requires -Version 7.3
# On-demand heightfield tiles integrated into the single gameplay console worker.
# Only the Minecraft store writes persistent coverage. This helper publishes one
# admission at a time and advances coverage only after the matching durable ack.
. (Join-Path $PSScriptRoot 'KcdToolsProbeHelpers.ps1')
. (Join-Path $PSScriptRoot 'HudGroundMovement.ps1')
. (Join-Path $PSScriptRoot 'GameplayHudProfile.ps1')

if(-not ('MineCome.Probes.GameplayTerrainReader' -as [type])){
    Add-Type -Path (Join-Path $PSScriptRoot 'GameplayTerrainReader.cs')
}
function Test-GameplayTerrainNumber($Value){return $Value -is [ValueType] -and $Value -isnot [bool] -and [double]::IsFinite([double]$Value)}
function Test-GameplayTerrainInteger($Value,[long]$Min,[long]$Max){return (Test-GameplayTerrainNumber $Value) -and $Value -ge $Min -and $Value -le $Max -and $Value -eq [Math]::Floor([double]$Value)}
function Test-GameplayTerrainCoordinate([double]$Observed,[double]$Expected){
    # CryEngine ray vectors/hit positions are float32. Crossing y=2048 can
    # round an otherwise exact Lua grid coordinate by0.0001220703125m.
    # Admit that exact representation, not an increased arbitrary tolerance.
    return [Math]::Abs($Observed-$Expected) -le .0001 -or $Observed -eq [double][single]$Expected
}
function Assert-GameplayTerrainFields($Value,[string[]]$Names){
    $expected=[Collections.Generic.HashSet[string]]::new($Names,[StringComparer]::Ordinal)
    if($Value -isnot [pscustomobject] -or !$expected.SetEquals([string[]]@($Value.PSObject.Properties.Name))){throw 'Terrain record fields differ.'}
}
function ConvertFrom-GameplayTerrainJson([string]$Text,[int]$MaxBytes=65536){
    [MineCome.Probes.GameplayTerrainReader]::ValidateJson($Text,$MaxBytes)
    return ($Text|ConvertFrom-Json -Depth 12)
}
function Get-GameplayTerrainHash([string]$Text){return [Convert]::ToHexString([Security.Cryptography.SHA256]::HashData([Text.Encoding]::UTF8.GetBytes($Text))).ToLowerInvariant()}
function Get-GameplayTerrainDigest([string]$BaseHash,$Tiles){
    return [MineCome.Probes.GameplayTerrainReader]::Digest($BaseHash,$Tiles)
}
function Read-GameplayTerrainJsonFile([string]$Path,[int]$MaxBytes){
    $file=$null
    try{
        $file=[IO.FileStream]::new($Path,[IO.FileMode]::Open,[IO.FileAccess]::Read,([IO.FileShare]::ReadWrite -bor [IO.FileShare]::Delete))
        if($file.Length -lt 2 -or $file.Length -gt $MaxBytes){throw 'Terrain file exceeds its byte bound.'}
        $bytes=[byte[]]::new([int]$file.Length);$file.ReadExactly($bytes);if($file.ReadByte() -ne -1){throw 'Terrain file changed size.'}
        return ConvertFrom-GameplayTerrainJson ([Text.UTF8Encoding]::new($false,$true).GetString($bytes)) $MaxBytes
    }catch [IO.IOException]{if(($_.Exception.HResult -band 0xffff) -in @(2,3,32,33,303)){return $null};throw}
    finally{if($file){$file.Dispose()}}
}
function ConvertTo-GameplayTerrainTile([int]$Tx,[int]$Tz,[string]$Json,[string]$Hash,$Base){
    $tile=[MineCome.Probes.GameplayTerrainReader]::ValidateTile($Tx,$Tz,$Json,$Hash,$Base)
    if($Tx -eq 0 -and $Tz -eq 0){
        return [pscustomobject]@{Tx=0;Tz=0;Json=$Json;Sha256=$Hash;Data=($Json|ConvertFrom-Json -Depth 12)}
    }
    # Keep the in-flight Data view available without expanding all 81 points
    # during ordinary admission or retaining a second copy in the index.
    $tile.PSObject.Properties.Add([Management.Automation.PSScriptProperty]::new('Data',{
        if($this.Json){return ($this.Json|ConvertFrom-Json -Depth 12)}
    }))
    return $tile
}
function Test-GameplayTerrainConnection($Known,$Candidate){
    return [MineCome.Probes.GameplayTerrainReader]::Connected($Known,$Candidate)
}
function Read-GameplayTerrainCoverage([string]$Path,$Identity,$Base){
    $coverage=[MineCome.Probes.GameplayTerrainReader]::Read($Path,$Identity.WorldId,$Identity.PatchRun,$Identity.PatchHash,$Base)
    [pscustomobject]@{Tiles=$coverage.Tiles;Known=$coverage.Known;Generation=$coverage.Generation;Digest=$coverage.Digest}
}
function New-GameplayTerrainHost {
    param($Context,[string]$Run,[string]$WorldId,$Patch,[string]$CacheFile,[string]$AdmissionFile,[string]$AckFile,[long]$ExpiresUtcMs,[ValidateRange(0,1)][int]$InitialTerrainRadius=0,[switch]$Scenery)
    if($Run -cnotmatch '^[a-f0-9]{32}$' -or $WorldId -cnotmatch '^[a-f0-9]{8}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{12}$' -or $Patch.Run -cnotmatch '^[a-f0-9]{32}$' -or $Patch.Hash -cnotmatch '^[a-f0-9]{64}$'){throw 'Gameplay terrain identity differs.'}
    Assert-MineComeProbeContext $Context
    $AdmissionFile=Resolve-HudMovementEvidencePath $AdmissionFile $Context.ProjectRoot;$AckFile=Resolve-HudMovementEvidencePath $AckFile $Context.ProjectRoot
    $CacheFile=Resolve-MineComeGameplayPath $CacheFile -InRuntime
    if([IO.File]::Exists($AdmissionFile) -or [IO.File]::Exists($AckFile) -or [IO.File]::Exists($AdmissionFile+'.'+$Run+'.tmp')){throw 'Terrain session transport already exists.'}
    $sceneryFile=$null
    if($Scenery){
        $sceneryFile=Join-Path ([IO.Path]::GetDirectoryName($AdmissionFile)) 'host-scenery.json'
        foreach($path in $sceneryFile,($sceneryFile+'.'+$Run+'.tmp')){
            $resolved=Resolve-HudMovementEvidencePath $path $Context.ProjectRoot
            if($resolved -in @($CacheFile,$AdmissionFile,$AckFile) -or [IO.File]::Exists($resolved) -or [IO.Directory]::Exists($resolved)){throw 'Scenery session transport already exists.'}
        }
    }
    $json=[IO.File]::ReadAllText($Patch.Path,[Text.UTF8Encoding]::new($false,$true));if((Get-GameplayTerrainHash $json) -cne $Patch.Hash){throw 'Base terrain bytes changed.'}
    $data=ConvertFrom-GameplayTerrainJson $json
    if($data.run -cne $Patch.Run -or $data.provenance.kind -cne 'live_kcd_ground_patch' -or $data.provenance.game_exe_hash -ine $Context.GameHash){throw 'Base terrain is not a capture of the pinned game.'}
    $base=[pscustomobject]@{Tx=0;Tz=0;Json=$json;Sha256=$Patch.Hash;Data=$data};$base=ConvertTo-GameplayTerrainTile 0 0 $json $Patch.Hash $base
    $identity=[pscustomobject]@{Run=$Run;WorldId=$WorldId;Pid=$Context.GamePid;Start=$Context.GameStartedUtc.ToFileTimeUtc().ToString();PatchRun=$Patch.Run;PatchHash=$Patch.Hash}
    $sceneryRelay=if($Scenery){[MineCome.Probes.GameplayTerrainReader+SceneryRelay]::new(
        $sceneryFile,$Run,$WorldId,$Patch.Run,$Patch.Hash,$identity.Pid,$identity.Start,$data.center.x,$data.center.y,$data.center.z)}
    $coverage=Read-GameplayTerrainCoverage $CacheFile $identity $base
    $now=[DateTimeOffset]::UtcNow.ToUnixTimeMilliseconds();if($ExpiresUtcMs-$now -lt 1000 -or $ExpiresUtcMs-$now -gt 86400000){throw 'Gameplay terrain expiry differs.'}
    $probe=New-MineComeProbeRun $Context 'gameplay-terrain' (Join-Path $Context.ProjectRoot 'kcd2/gameplay/terrain_session.lua') 'GameplayTerrainBegin'
    [pscustomobject]@{Identity=$identity;Context=$Context;Base=$base;Tiles=$coverage.Tiles;Known=$coverage.Known;Generation=$coverage.Generation;Digest=$coverage.Digest;
        CacheFile=$CacheFile;AdmissionFile=$AdmissionFile;AckFile=$AckFile;ExpiresUtcMs=$ExpiresUtcMs;Probe=$probe;BeginSent=$false;Begin=$null;Terminal=$null;Stopping=$false;Failure=$null;
        SceneryFile=$sceneryFile;ScenerySamples=0L;SceneryRefusals=0L;SceneryRelay=$sceneryRelay;
        SceneryDrops=[pscustomobject]@{Inactive=0L;Invalid=0L;IO=0L;LastError=0};
        LastSendUtcMs=0L;Sequence=0L;Pending=$null;LastPose=$null;TravelLine=$null;Refused=[Collections.Generic.HashSet[string]]::new([StringComparer]::Ordinal);LastRefusal=$null;CapacityReached=$false;Captures=0L;Admissions=0L;InitialTerrainRadius=$InitialTerrainRadius;InitialCoverageComplete=($InitialTerrainRadius -eq 0)}
}
function Get-GameplayTerrainInitialCoverage($State){
    $radius=if($State.PSObject.Properties['InitialTerrainRadius']){[int]$State.InitialTerrainRadius}else{0}
    $missing=[Collections.Generic.List[string]]::new();$refused=0
    for($z=-$radius;$z -le $radius;$z++){for($x=-$radius;$x -le $radius;$x++){
        $key="$x,$z";if(-not $State.Known.ContainsKey($key)){$missing.Add($key);if($State.Refused.Contains($key)){$refused++}}
    }}
    [pscustomobject]@{Radius=$radius;RequiredTileCount=(2*$radius+1)*(2*$radius+1);Missing=$missing.ToArray();RefusedCount=$refused;Complete=($missing.Count -eq 0)}
}
function Find-GameplayTerrainInitialFrontier($State){
    $coverage=Get-GameplayTerrainInitialCoverage $State
    if($coverage.Complete){
        # Known only grows after durable acknowledgements. Once covered, the
        # initial ring never needs another scan during this session.
        if($State.PSObject.Properties['InitialCoverageComplete']){$State.InitialCoverageComplete=$true}
        return $null
    }
    if($coverage.Radius -eq 0){return $null}
    # Request real cardinal captures first, then corners. No tile becomes
    # available here: the existing native receipts and durable guest ACK are
    # still the only path into Known. Failed terrain remains unknown.
    foreach($pair in @(@(1,0),@(-1,0),@(0,1),@(0,-1),@(1,1),@(1,-1),@(-1,1),@(-1,-1))){
        $x=$pair[0];$z=$pair[1];$key="$x,$z"
        if($State.Known.ContainsKey($key) -or $State.Refused.Contains($key)){continue}
        foreach($neighbor in @("$($x-1),$z","$($x+1),$z","$x,$($z-1)","$x,$($z+1)")){
            if($State.Known.ContainsKey($neighbor)){return [pscustomobject]@{Tx=$x;Tz=$z}}
        }
    }
    return $null
}
function Find-GameplayTerrainFrontier($State,$Pose){
    if(!$Pose){return $null}
    $old=$State.LastPose
    if($old -and $Pose.seq -le $old.seq){return $null}
    $State.LastPose=$Pose
    if(!$old -or $Pose.utc_ms-$old.utc_ms -gt 500 -or $Pose.utc_ms -lt $old.utc_ms){
        $State.TravelLine=$null;return $null
    }
    if($State.CapacityReached -or $State.Known.Count -ge 32768){$State.TravelLine=$null;return $null}
    $gliding=$Pose.PSObject.Properties['gliding'] -and $Pose.gliding
    $dx=[double]$Pose.position.x-$old.position.x;$dz=[double]$old.position.y-$Pose.position.y
    $x=[double]$Pose.position.x-$State.Base.Data.center.x;$z=$State.Base.Data.center.y-[double]$Pose.position.y
    $ticks=[Math]::Max(1.,($Pose.utc_ms-$old.utc_ms)/50.)
    # This hint schedules capture only. It never supplies player positions
    # or makes a tile usable before Minecraft's durable acknowledgement.
    if($gliding -and $old.PSObject.Properties['gliding'] -and $old.gliding){
        if([math]::Abs($dx) -gt .001 -or [math]::Abs($dz) -gt .001){
            $State.TravelLine=@{X=$x;Z=$z;Dx=$dx;Dz=$dz;Ticks=$ticks;At=$Pose.utc_ms;Glide=$true}
        }elseif($State.TravelLine -and $State.TravelLine.Glide -and $Pose.utc_ms-$State.TravelLine.At -le 500){
            $dx=$State.TravelLine.Dx;$dz=$State.TravelLine.Dz;$ticks=$State.TravelLine.Ticks
        }else{$State.TravelLine=$null}
    }elseif(!$gliding -and $State.Pending -and !($old.PSObject.Properties['gliding'] -and $old.gliding) -and
             ([math]::Abs($dx) -gt .001 -or [math]::Abs($dz) -gt .001)){
        # Remember the latest real step only while waiting for the previous
        # tile. A stop or landing invalidates this shorter heading immediately.
        $State.TravelLine=@{X=$x;Z=$z;Dx=$dx;Dz=$dz;Ticks=$ticks;At=$Pose.utc_ms;Glide=$false}
    }else{$State.TravelLine=$null}
    if($State.Pending){return $null}
    return [MineCome.Probes.GameplayTerrainReader]::Plan($State.Known,$State.Refused,$x,$z,$dx,$dz,$ticks,$gliding)
}
function Test-GameplayTerrainCell($State,[int]$X,[int]$Z){
    if($X -lt -8196 -or $X -gt 8195 -or $Z -lt -8196 -or $Z -gt 8195){return $false}
    $tx=[int][Math]::Floor(($X+4)/8);$tz=[int][Math]::Floor(($Z+4)/8)
    return $State.Known.ContainsKey("$tx,$tz")
}
function Test-GameplayTerrainPose($State,$Pose){
    foreach($a in 'x','y','z'){
        $v=$Pose.position.$a
        if($v -isnot [ValueType] -or $v -is [bool] -or -not [double]::IsFinite([double]$v)){return $false}
    }
    $x=[double]$Pose.position.x-$State.Base.Data.center.x;$z=$State.Base.Data.center.y-[double]$Pose.position.y
    if([Math]::Abs($x) -gt 8196 -or [Math]::Abs($z) -gt 8196){return $false}
    # Match GameplayTerrain.containsFeet, including its exclusive maximum edge.
    # Every column in a tile shares coverage. Check each touched tile once.
    $minX=[int][Math]::Floor(([Math]::Floor($x-.31)+4)/8)
    $maxX=[int][Math]::Floor(([Math]::Ceiling($x+.31)-1+4)/8)
    $minZ=[int][Math]::Floor(([Math]::Floor($z-.31)+4)/8)
    $maxZ=[int][Math]::Floor(([Math]::Ceiling($z+.31)-1+4)/8)
    if($minX -lt -1024 -or $maxX -gt 1024 -or $minZ -lt -1024 -or $maxZ -gt 1024){return $false}
    for($tx=$minX;$tx -le $maxX;$tx++){
        for($tz=$minZ;$tz -le $maxZ;$tz++){
            if(-not $State.Known.ContainsKey("$tx,$tz")){return $false}
        }
    }
    return $true
}
function Read-GameplayTerrainAck($State){
    $ack=Read-GameplayTerrainJsonFile $State.AckFile 4096;if(-not $ack){return}
    Assert-GameplayTerrainFields $ack @('schema','kind','run','world_id','patch_run','patch_sha256','target_pid','target_start_filetime','generation','tx','tz','tile_sha256','status','coverage_digest')
    $id=$State.Identity
    if(-not(Test-GameplayTerrainInteger $ack.schema 1 1) -or $ack.kind -cne 'minecome_gameplay_terrain_ack_v1' -or $ack.run -cne $id.Run -or $ack.world_id -cne $id.WorldId -or
        $ack.patch_run -cne $id.PatchRun -or $ack.patch_sha256 -cne $id.PatchHash -or -not(Test-GameplayTerrainInteger $ack.target_pid $id.Pid $id.Pid) -or
        $ack.target_start_filetime -isnot [string] -or $ack.target_start_filetime -cne $id.Start -or -not(Test-GameplayTerrainInteger $ack.generation 1 32767) -or
        -not(Test-GameplayTerrainInteger $ack.tx -1024 1024) -or -not(Test-GameplayTerrainInteger $ack.tz -1024 1024) -or $ack.tile_sha256 -cnotmatch '^[a-f0-9]{64}$' -or $ack.coverage_digest -cnotmatch '^[a-f0-9]{64}$'){throw 'Terrain admission acknowledgement identity differs.'}
    if($ack.generation -le $State.Generation){return}
    $pending=$State.Pending
    if(-not $pending -or -not $pending.Tile -or $ack.generation -ne $State.Generation+1 -or $ack.tx -ne $pending.Tx -or $ack.tz -ne $pending.Tz -or
        $ack.tile_sha256 -cne $pending.Tile.Sha256 -or $ack.status -cne 'admitted'){throw 'Terrain admission acknowledgement differs.'}
    $digest=$State.Known.Acknowledge($State.Tiles,$pending.Tile,$ack.coverage_digest)
    $State.Generation++;$State.Digest=$digest;$State.Admissions++;$State.Pending=$null
}
function Get-GameplayTerrainCommands($State,[long]$Now,$Pose=$null){
    if($State.Failure){throw $State.Failure};if($State.Stopping){return ''};if($Now -ge $State.ExpiresUtcMs){throw 'Terrain session expired.'}
    $run=$State.Identity.Run
    if(-not $State.BeginSent){
        $State.BeginSent=$true;$State.LastSendUtcMs=$Now;$duration=[Math]::Min(86400000,$State.ExpiresUtcMs-$Now)
        $values=@($duration,$State.Base.Data.center.x,$State.Base.Data.center.y,$State.Base.Data.center.z)|ForEach-Object {([double]$_).ToString('R',[Globalization.CultureInfo]::InvariantCulture)}
        $suffix=if($State.PSObject.Properties['SceneryFile'] -and $State.SceneryFile){',1'}else{''}
        return "MineCome.GameplayTerrainBegin('$run',$([string]::Join(',',$values))$suffix)"
    }
    if(-not $State.Begin){if($Now-$State.LastSendUtcMs -gt 1500){throw 'Terrain begin acknowledgement expired.'};return ''}
    if($State.PSObject.Properties['SceneryRelay'] -and $State.SceneryRelay -and $State.SceneryRelay.Pending){
        Publish-GameplayTerrainScenery $State '' $Now -Retry
    }
    $admitted=$false
    if($State.Pending -and $State.Pending.Tile){Read-GameplayTerrainAck $State;$admitted=!$State.Pending}
    # Lifecycle poses are frozen or intentionally relocated. Never treat
    # either as travel. Keep receiving the current request and heartbeats.
    $lifecycle=$null -ne $Pose -and $null -ne $Pose.PSObject.Properties['lifecycle']
    $frontier=if($lifecycle){$State.LastPose=$null;$State.TravelLine=$null;$null}
        elseif($Pose){Find-GameplayTerrainFrontier $State $Pose}
        elseif($admitted -and $State.TravelLine -and $State.LastPose -and $Now -ge $State.LastPose.utc_ms -and
               $Now-$State.LastPose.utc_ms -le 100 -and
               $Now-$State.TravelLine.At -le 500 -and !$State.CapacityReached){
            # The receipt often lands between 20 Hz poses. Use that time to
            # start the next tile, still requiring the preceding admission.
            $v=$State.TravelLine
            [MineCome.Probes.GameplayTerrainReader]::Plan($State.Known,$State.Refused,$v.X,$v.Z,$v.Dx,$v.Dz,$v.Ticks,$v.Glide)
        }
    if(!$lifecycle -and -not $State.Pending -and (-not $State.PSObject.Properties['InitialCoverageComplete'] -or -not $State.InitialCoverageComplete)){
        $initial=Find-GameplayTerrainInitialFrontier $State;if($initial){$frontier=$initial}
    }
    if($State.Pending){
        if($Now-$State.Pending.RequestedUtcMs -gt 5000){throw 'Terrain capture/admission acknowledgement expired.'}
    }elseif($frontier -and $State.Known.Count -lt 32768 -and -not $State.CapacityReached){
        $State.Sequence++;$State.Pending=[pscustomobject]@{Request=$State.Sequence;Tx=$frontier.Tx;Tz=$frontier.Tz;RequestedUtcMs=$Now;Tile=$null;Points=[Collections.Generic.List[object]]::new()};$State.LastSendUtcMs=$Now
        return "MineCome.GameplayTerrainCapture('$run',$($State.Sequence),$($frontier.Tx),$($frontier.Tz))"
    }
    if($Now-$State.LastSendUtcMs -ge 250){$State.LastSendUtcMs=$Now;return "MineCome.GameplayTerrainHeartbeat('$run')"};return ''
}
function Publish-GameplayTerrainAdmission($State,[string]$Text){
    $temp=$State.AdmissionFile+'.'+$State.Identity.Run+'.tmp';$watch=[Diagnostics.Stopwatch]::StartNew()
    [IO.File]::WriteAllText($temp,$Text,[Text.UTF8Encoding]::new($false))
    while($true){try{[IO.File]::Move($temp,$State.AdmissionFile,$true);return}catch{
        $cause=$_.Exception.GetBaseException();if(($cause -isnot [IO.IOException] -and $cause -isnot [UnauthorizedAccessException]) -or ($cause.HResult -band 0xffff) -notin @(5,32,33) -or $watch.ElapsedMilliseconds -ge 100){throw};Start-Sleep -Milliseconds 5
    }}
}
function Publish-GameplayTerrainScenery($State,[string]$Text,[long]$Now,[switch]$Retry){
    # A rejected or contended scan cannot disrupt the durable terrain lease.
    if(!$State.PSObject.Properties['SceneryFile'] -or !$State.SceneryFile){return}
    if(!$State.BeginSent -or !$State.Begin -or $State.Stopping -or $State.Terminal -or $State.Failure -or
       $Now -le 0 -or $Now -ge $State.ExpiresUtcMs -or $Now -lt $State.LastSendUtcMs -or
       $Now-$State.LastSendUtcMs -gt 2000){
        if($Retry){$State.SceneryRelay.DiscardPending();return}
        $State.SceneryRefusals++;$State.SceneryDrops.Inactive++;return
    }
    try{
        if($Retry){$State.SceneryRelay.Retry($Now)}else{$State.SceneryRelay.Publish($Text,$Now)}
        $State.ScenerySamples=$State.SceneryRelay.Published
    }catch{
        $State.SceneryRefusals++
        $cause=$_.Exception.GetBaseException()
        if($cause -is [IO.IOException] -or $cause -is [UnauthorizedAccessException]){
            $State.SceneryDrops.IO++;$State.SceneryDrops.LastError=$cause.HResult -band 0xffff
        }else{$State.SceneryDrops.Invalid++}
    }
}
function Add-GameplayTerrainFloorEvidence($State,$Receipt,$Tile){
    # The 81 regular terrain rays are always present. Extra downward rays
    # must be explicitly attributed to the enabled static collision source.
    $fields=$Receipt.PSObject.Properties
    if(!$fields['floor_indices'] -and !$fields['floor_mask'] -and !$fields['extra_rays']){return}
    if(!$State.PSObject.Properties['SceneryRelay'] -or !$State.SceneryRelay -or
        !$fields['floor_indices'] -or !$fields['floor_mask'] -or !$fields['extra_rays'] -or
        $Receipt.floor_indices -isnot [array] -or $Receipt.floor_indices.Count -lt 1 -or $Receipt.floor_indices.Count -gt 81 -or
        -not(Test-GameplayTerrainInteger $Receipt.floor_mask 1 2147483647) -or $Receipt.mask -eq $Receipt.floor_mask){
        throw 'Static floor source differs.'
    }
    $count=$Receipt.floor_indices.Count
    if(-not(Test-GameplayTerrainInteger $Receipt.extra_rays (5*$count) (13*$count)) -or ($Receipt.extra_rays-$count)%4){
        throw 'Static floor ray count differs.'
    }
    $last=0
    foreach($index in $Receipt.floor_indices){
        if(-not(Test-GameplayTerrainInteger $index ($last+1) 81) -or $Tile.points[$index-1].nz -lt .7){
            throw 'Static floor sample differs.'
        }
        $last=$index
    }
    $Tile.provenance.static_floor=[ordered]@{mask=$Receipt.floor_mask;indices=$Receipt.floor_indices;extra_rays=$Receipt.extra_rays}
}
function Accept-GameplayTerrainReceipt($State,$Receipt,[long]$Now){
    # Recognize a malformed sensor packet even when its event is absent.
    # Neither ring field belongs to the durable terrain protocol.
    if($Receipt.PSObject.Properties['lower'] -or $Receipt.PSObject.Properties['upper'] -or $Receipt.event -eq 'scenery'){
        if($State.PSObject.Properties['SceneryFile'] -and $State.SceneryFile){
            try{Publish-GameplayTerrainScenery $State ($Receipt|ConvertTo-Json -Depth 6 -Compress) $Now}catch{$State.SceneryRefusals++;$State.SceneryDrops.Invalid++}
        }
        return
    }
    if(-not(Test-GameplayTerrainInteger $Receipt.schema 1 1) -or $Receipt.run -cne $State.Identity.Run){throw 'Native terrain receipt identity differs.'}
    switch -CaseSensitive ($Receipt.event){
        'begin'{if($State.Begin -or $Receipt.result -cne 'ready' -or $Receipt.active -ne $true){throw 'Native terrain begin differs.'};$State.Begin=$Receipt}
        'terminal'{$State.Terminal=$Receipt;if(-not $State.Stopping -or $Receipt.result -cne 'explicit_stop' -or $Receipt.active -ne $false -or $Receipt.timers_cancelled -ne $true){$State.Failure='Native terrain stopped: '+$Receipt.result}}
        {$_ -cin @('samples','captured','refused')}{
            $p=$State.Pending
            if(-not $p -or $p.Tile -or -not(Test-GameplayTerrainInteger $Receipt.request $p.Request $p.Request) -or
                -not(Test-GameplayTerrainInteger $Receipt.tx $p.Tx $p.Tx) -or -not(Test-GameplayTerrainInteger $Receipt.tz $p.Tz $p.Tz) -or
                -not(Test-GameplayTerrainInteger $Receipt.ray_count 0 81) -or -not(Test-GameplayTerrainInteger $Receipt.mask 1 2147483647) -or $Receipt.active -ne $true){throw 'Native terrain capture identity differs.'}
            if($Receipt.event -ceq 'refused'){
                if($Receipt.result -cnotmatch '^(terrain_miss|terrain_hit_invalid|terrain_step_invalid|capture_expired|capacity_reached)$'){throw 'Native terrain refusal differs.'}
                if($Receipt.result -ceq 'capacity_reached'){$State.CapacityReached=$true}
                [void]$State.Refused.Add("$($p.Tx),$($p.Tz)");$State.LastRefusal=$Receipt.result;$State.Pending=$null;return
            }
            if($Receipt.event -ceq 'samples'){
                $first=$p.Points.Count+1
                if($Receipt.result -cne 'sampling' -or -not(Test-GameplayTerrainInteger $Receipt.first $first $first) -or
                    -not(Test-GameplayTerrainInteger $Receipt.count 9 9) -or @($Receipt.points).Count -ne 9 -or $first+8 -gt 81 -or $Receipt.ray_count -ne $first+8 -or $Now-$p.RequestedUtcMs -gt 5000){throw 'Native terrain sample sequence differs.'}
                [MineCome.Probes.GameplayTerrainReader]::ValidateBatch($Receipt.points,$first)
                foreach($point in $Receipt.points){$p.Points.Add($point)};return
            }
            if($Receipt.result -cne 'sampled' -or $Receipt.ray_count -ne 81 -or $p.Points.Count -ne 81 -or $Receipt.PSObject.Properties['points'] -or $Now-$p.RequestedUtcMs -gt 5000){throw 'Incomplete/expired native terrain tile.'}
            Assert-GameplayTerrainFields $Receipt.anchor @('x','y','z')
            foreach($a in @('x','y','z')){if(-not(Test-GameplayTerrainNumber $Receipt.anchor.$a) -or $Receipt.anchor.$a -ne $State.Base.Data.center.$a){throw 'Native terrain anchor differs.'}}
            $tile=[ordered]@{schema=1;run=$State.Identity.Run;grid_size=9;spacing=1;walking_area='wide';center=[ordered]@{x=$State.Base.Data.center.x+8*$p.Tx;y=$State.Base.Data.center.y-8*$p.Tz;z=$State.Base.Data.center.z};point_count=81;valid_count=81;
                approximate_heightfield=$true;full_collision_export_verified=$false;stable_player_identity=$true;points=@($p.Points.ToArray());
                provenance=[ordered]@{kind=$State.Base.Data.provenance.kind;game_pid=$State.Identity.Pid;game_start_filetime=$State.Identity.Start;game_exe_hash=$State.Context.GameHash.ToLowerInvariant();source_sha256=$State.Probe.SourceHash.ToLowerInvariant()}}
            Add-GameplayTerrainFloorEvidence $State $Receipt $tile
            $json=$tile|ConvertTo-Json -Depth 8 -Compress;$hash=Get-GameplayTerrainHash $json;$candidate=ConvertTo-GameplayTerrainTile $p.Tx $p.Tz $json $hash $State.Base
            if(-not(Test-GameplayTerrainConnection $State.Known $candidate)){[void]$State.Refused.Add("$($p.Tx),$($p.Tz)");$State.LastRefusal='shared_edge_changed';$State.Pending=$null;return}
            $p.Tile=$candidate;$id=$State.Identity
            $admission=[ordered]@{schema=1;kind='minecome_gameplay_terrain_admission_v1';run=$id.Run;world_id=$id.WorldId;patch_run=$id.PatchRun;patch_sha256=$id.PatchHash;target_pid=$id.Pid;target_start_filetime=$id.Start;
                generation=$State.Generation+1;tx=$p.Tx;tz=$p.Tz;tile_sha256=$hash;tile_json=$json;utc_ms=$p.RequestedUtcMs}
            Publish-GameplayTerrainAdmission $State ($admission|ConvertTo-Json -Depth 6 -Compress);$State.Captures++
        }
        default{throw 'Unknown native terrain event.'}
    }
}
function Get-GameplayTerrainStopCommand($State){
    $State.Stopping=$true
    if($State.PSObject.Properties['SceneryRelay'] -and $State.SceneryRelay){$State.SceneryRelay.DiscardPending()}
    return "MineCome.GameplayTerrainEnd('$($State.Identity.Run)')"
}
function Get-GameplayTerrainHostState($State){
    $initial=Get-GameplayTerrainInitialCoverage $State
    $report=[pscustomobject]@{Run=$State.Identity.Run;Failure=$State.Failure;Generation=$State.Generation;CoverageDigest=$State.Digest;TileCount=$State.Known.Count;Captures=$State.Captures;Admissions=$State.Admissions;
        InitialTerrainRadius=$initial.Radius;InitialCaptureComplete=$initial.Complete;InitialCaptureMissing=$initial.Missing;InitialCaptureRefused=$initial.RefusedCount;
        RefusedCount=$State.Refused.Count;LastRefusal=$State.LastRefusal;CapacityReached=$State.CapacityReached;Pending=($null -ne $State.Pending);Begin=$State.Begin;Terminal=$State.Terminal;
        CleanupComplete=(-not $State.BeginSent -or ($State.Terminal -and $State.Terminal.result -ceq 'explicit_stop' -and -not $State.Terminal.active -and $State.Terminal.timers_cancelled))}
    if($State.PSObject.Properties['SceneryFile'] -and $State.SceneryFile){
        $relay=$State.SceneryRelay
        $drops=$State.SceneryDrops.PSObject.Copy()
        $drops|Add-Member -NotePropertyName Obsolete -NotePropertyValue $relay.Abandoned
        $report|Add-Member -NotePropertyMembers @{ScenerySamples=$State.ScenerySamples;SceneryRefusals=($State.SceneryRefusals+$relay.Abandoned)
            SceneryNonempty=$relay.Nonempty;SceneryDrops=$drops;SceneryRetries=$relay.Retries
            SceneryRecovered=$relay.Recovered;SceneryDeferred=$relay.Deferred}
    }
    return $report
}
