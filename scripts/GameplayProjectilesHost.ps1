#Requires -Version 7.3
# Separate immutable projectile requests on the existing guarded combat worker.
# GameplayCombatHost.ps1 supplies strict number/JSON checks and atomic publication.
function Assert-GameplayProjectilePoint($Point){
    Assert-GameplayCombatKeys $Point @('x','y','z')
    foreach($axis in @('x','y','z')){if(-not(Test-GameplayCombatNumber $Point.$axis) -or [Math]::Abs($Point.$axis) -ge 10000000){throw 'Projectile point invalid.'}}
}
function Read-GameplayProjectileRequest([string]$Path,$Identity,[long]$Now){
    $json=Read-GameplayCombatText $Path
    if($null -eq $json){return $null}
    ConvertFrom-GameplayProjectileRequest $json $Identity $Now
}
function ConvertFrom-GameplayProjectileRequest([string]$json,$Identity,[long]$Now){
    $doc=[Text.Json.JsonDocument]::Parse($json)
    try{Assert-GameplayCombatJson $doc.RootElement}finally{$doc.Dispose()}
    $v=$json|ConvertFrom-Json -Depth 8 -NoEnumerate
    Assert-GameplayCombatKeys $v @('schema','kind','run','world_id','target_pid','target_start_filetime','patch_run','patch_sha256','seq','utc_ms','request')
    if(-not(Test-GameplayCombatInteger $v.schema 1 1) -or $v.kind -isnot [string] -or !$v.kind.Equals('minecome_gameplay_projectiles_guest_v1') -or
        $v.run -isnot [string] -or !$v.run.Equals($Identity.Run) -or $v.world_id -isnot [string] -or !$v.world_id.Equals($Identity.WorldId) -or
        -not(Test-GameplayCombatInteger $v.target_pid 1 2147483647) -or $v.target_pid -ne $Identity.Pid -or $v.target_start_filetime -isnot [string] -or !$v.target_start_filetime.Equals($Identity.Start) -or
        $v.patch_run -isnot [string] -or !$v.patch_run.Equals($Identity.PatchRun) -or $v.patch_sha256 -isnot [string] -or !$v.patch_sha256.Equals($Identity.PatchHash)){throw 'Projectile request identity differs.'}
    if(-not(Test-GameplayCombatInteger $v.seq 1 10000000) -or -not(Test-GameplayCombatInteger $v.utc_ms 1 ($Now+50))){throw 'Projectile request clock/sequence invalid.'}
    $r=$v.request;$keys=@('operation','projectile','segment','from','to','actor_token','damage_mc','damage_fraction')
    # These strings reach Lua. Avoid culture-sensitive equality (which can
    # ignore embedded NULs) and the newline exception of the regex $ anchor.
    if($r.operation -isnot [string] -or $r.operation -cnotmatch '\A(?:trace|impact)\z'){throw 'Invalid projectile operation.'}
    $piercing=$false;$rocket=$false
    if($r.PSObject.Properties['profile']){
        $keys+='profile'
        if($r.profile -isnot [string]){throw 'Invalid projectile profile.'}
        $piercing=$r.profile -cmatch '\Apierce[1-4]\z'
        $rocket=$r.profile.Equals('rocket')
        if($piercing){
            if($r.operation -ceq 'impact'){$keys+='targets'}
        }elseif($rocket){
            if(!$r.operation.Equals('trace')){throw 'Firework rockets cannot send direct impacts.'}
        }elseif($r.profile -cnotmatch '\A(?:throw|experience|potion)\z' -or !$r.operation.Equals('trace')){
            throw 'Invalid projectile trace profile.'
        }elseif($r.PSObject.Properties['motion']){
            $keys+='motion'
            if(!(Test-GameplayCombatInteger $r.segment 1 1)){throw 'Only a profiled launch may supply player motion.'}
            $m=$r.motion;Assert-GameplayProjectilePoint $m
            if($m.x*$m.x+$m.y*$m.y -gt .160000001 -or [Math]::Abs($m.z) -gt .65){throw 'Projectile launch motion exceeds bounds.'}
        }
    }
    if($r.PSObject.Properties['retired']){
        $keys+='retired'
        if($r.retired -isnot [Array] -or $r.retired.Count -notin (1..16) -or
           $r.operation -isnot [string] -or !$r.operation.Equals('trace') -or
           !(Test-GameplayCombatInteger $r.segment 1 1)){throw 'Expected a bounded retirement list on launch.'}
        $seen=[Collections.Generic.HashSet[string]]::new([StringComparer]::Ordinal)
        foreach($old in $r.retired){
            if($old -isnot [string] -or $old -cnotmatch '\A[0-9a-f]{32}\z' -or $old.Equals($r.projectile) -or !$seen.Add($old)){
                throw 'Invalid retired projectile ID.'
            }
        }
    }
    Assert-GameplayCombatKeys $r $keys
    if($r.projectile -isnot [string] -or $r.projectile -cnotmatch '\A[0-9a-f]{32}\z' -or
        -not(Test-GameplayCombatInteger $r.segment 1 4096) -or -not(Test-GameplayCombatToken $r.actor_token 0) -or
        -not(Test-GameplayCombatNumber $r.damage_mc) -or $r.damage_mc -lt 0 -or $r.damage_mc -gt 1000 -or
        -not(Test-GameplayCombatNumber $r.damage_fraction) -or $r.damage_fraction -lt 0 -or $r.damage_fraction -gt 50 -or
        [Math]::Abs($r.damage_mc/20-$r.damage_fraction) -gt .00001){throw 'Projectile request payload invalid.'}
    Assert-GameplayProjectilePoint $r.from;Assert-GameplayProjectilePoint $r.to
    $lengthSquared=0.;foreach($axis in @('x','y','z')){$d=$r.to.$axis-$r.from.$axis;$lengthSquared+=$d*$d}
    if($lengthSquared -le 0 -or $lengthSquared -gt 16.000001){throw 'Projectile segment length invalid.'}
    # Yarn 1.21.1+build.3 CrossbowItem.getSpeed/shoot/createArrowEntity
    # and FireworkRocketEntity.tick (runtime/evidence/latency-20261229).
    # The request always contains the full proposed 1.6 m step, before clipping.
    if($rocket -and ($lengthSquared -lt 1.45*1.45-1e-8 -or $lengthSquared -gt 1.75*1.75+1e-8)){throw 'Crossbow rocket step outside speed bounds.'}
    if($r.operation -ceq 'trace' -or $piercing){
        if($r.actor_token -ne 0 -or $r.damage_mc -ne 0 -or $r.damage_fraction -ne 0){throw 'Unexpected single-target projectile damage.'}
    }elseif($r.actor_token -lt 1 -or $r.damage_mc -le 0 -or $r.damage_fraction -le 0){throw 'Projectile impact payload missing.'}
    if($piercing -and $r.operation -ceq 'impact'){
        if($r.targets -isnot [Array] -or !$r.targets.Count -or $r.targets.Count -gt 1+[int]$r.profile.Substring(6)){throw 'Invalid Piercing target count.'}
        $seen=[Collections.Generic.HashSet[long]]::new()
        foreach($target in $r.targets){
            Assert-GameplayCombatKeys $target @('actor_token','damage_mc','damage_fraction')
            # Minecraft serializes damage as a float and its fraction as a double.
            if(!(Test-GameplayCombatToken $target.actor_token) -or !$seen.Add([long]$target.actor_token) -or
               !(Test-GameplayCombatNumber $target.damage_mc) -or $target.damage_mc -le 0 -or $target.damage_mc -gt 1000 -or
               !(Test-GameplayCombatNumber $target.damage_fraction) -or $target.damage_fraction -le 0 -or $target.damage_fraction -gt 50 -or
               [Math]::Abs($target.damage_mc/20-$target.damage_fraction) -gt 1e-7*$target.damage_fraction){throw 'Invalid Piercing target damage.'}
        }
    }
    return $v
}
# PowerShell binds nested JSON fields and numeric call sites on first use.
# Do this once on the gameplay worker before acquiring any native session.
# Use a private identity, no file paths, no grants and no console dispatch.
function Initialize-GameplayProjectileCodec([switch]$IncludeVolley) {
    $id=[pscustomobject]@{Run='a'*32;WorldId='11111111-1111-4111-8111-111111111111';Pid=1;Start='1';PatchRun='b'*32;PatchHash='c'*64}
    $request=@{operation='trace';projectile='d'*32;segment=1;from=@{x=0.;y=0.;z=1.5};to=@{x=0.;y=3.;z=1.5};actor_token=0;damage_mc=0.;damage_fraction=0.}
    $json=@{schema=1;kind='minecome_gameplay_projectiles_guest_v1';run=$id.Run;world_id=$id.WorldId;target_pid=$id.Pid;target_start_filetime=$id.Start;patch_run=$id.PatchRun;patch_sha256=$id.PatchHash;seq=1;utc_ms=1000;request=$request}|ConvertTo-Json -Depth 4 -Compress
    # First cover the straight flight seen on most ticks. Follow with a
    # separate terminal hit so the actor-specific checks are also compiled.
    $straight=@{schema=1;run=$id.Run;event='projectile_trace';active=$true;seq=1;projectile=$request.projectile;segment=1;result='clear';reason='';actor_token=0;contact=$request.to;normal=@{x=0.;y=0.;z=0.};before=$null;after=$null;actor=$null}
    $clear=$straight|ConvertTo-Json -Depth 4 -Compress|ConvertFrom-Json
    $preview=New-GameplayProjectileCodecState $id
    $null=ConvertTo-GameplayProjectileCommand $preview $json 1000
    $publication=ConvertTo-GameplayProjectilePublication $preview $clear 1020
    if(!$publication -or $publication.Grantable){throw 'Invalid clear flight preflight.'}
    Complete-GameplayProjectilePublication $preview $clear 1020 $publication
    if($preview.Traces -ne 1 -or $preview.TraceGrants.Count){throw 'Unexpected preflight collision.'}
    $contact=@{schema=1;run=$id.Run;event='projectile_trace';active=$true;seq=1;projectile=$request.projectile;segment=1;result='actor';reason='';actor_token=1;contact=@{x=0.;y=2.;z=1.5};normal=@{x=0.;y=-1.;z=0.};before=$null;after=$null
        actor=@{token=1;x=0.;y=2.;z=0.;width=.6;height=1.8;health=20.;max_health=20.;alive=$true}}
    $receipt=$contact|ConvertTo-Json -Depth 4 -Compress|ConvertFrom-Json
    $codec=New-GameplayProjectileCodecState $id
    $null=ConvertTo-GameplayProjectileCommand $codec $json 1000
    $wire=ConvertTo-GameplayProjectilePublication $codec $receipt 1020
    if(!$wire.Grantable -or $codec.TraceGrants.Count -or $codec.HostFile -or $codec.SnapshotFile){throw 'Projectile codec preflight failed.'}
    Complete-GameplayProjectilePublication $codec $receipt 1020 $wire
    $hit=$json|ConvertFrom-Json
    $hit.seq=2;$hit.request.operation='impact';$hit.request.actor_token=1
    $hit.request.damage_mc=5.;$hit.request.damage_fraction=.25
    $null=ConvertTo-GameplayProjectileCommand $codec ($hit|ConvertTo-Json -Depth 6 -Compress) 1030
    $receipt.event='projectile_impact';$receipt.seq=2;$receipt.result='damaged'
    $receipt.before=20.;$receipt.after=15.;$receipt.actor.health=15.
    $wire=ConvertTo-GameplayProjectilePublication $codec $receipt 1040
    Complete-GameplayProjectilePublication $codec $receipt 1040 $wire
    if($codec.Pending -or $codec.TraceGrants.Count -or $codec.Damaged -ne 1){throw 'Projectile impact preflight failed.'}
    # The first Piercing hit also takes the batch path and must confirm
    # damage before the next tick can travel. Bind both halves in memory
    # during setup, separate from all live grants, files and transports.
    $piercing=New-GameplayProjectileCodecState $id
    $shot=$json|ConvertFrom-Json
    $shot.request|Add-Member -NotePropertyName profile -NotePropertyValue 'pierce1'
    $null=ConvertTo-GameplayProjectileCommand $piercing ($shot|ConvertTo-Json -Depth 6 -Compress) 1000
    $through=$straight.Clone()
    $through.contacts=@(@{actor=$contact.actor;contact=$contact.contact})
    $row=$through|ConvertTo-Json -Depth 6 -Compress|ConvertFrom-Json
    $publication=ConvertTo-GameplayProjectilePublication $piercing $row 1020
    Complete-GameplayProjectilePublication $piercing $row 1020 $publication
    $shot.seq=2;$shot.request.operation='impact'
    $shot.request|Add-Member -NotePropertyName targets -NotePropertyValue @(@{actor_token=1;damage_mc=5.;damage_fraction=.25})
    $null=ConvertTo-GameplayProjectileCommand $piercing ($shot|ConvertTo-Json -Depth 6 -Compress) 1030
    $impact=$straight.Clone();$impact.event='projectile_impact';$impact.seq=2;$impact.result='applied'
    $impact.outcomes=@(@{actor_token=1;result='damaged';reason='';before=20.;after=15.})
    $row=$impact|ConvertTo-Json -Depth 6 -Compress|ConvertFrom-Json
    $publication=ConvertTo-GameplayProjectilePublication $piercing $row 1040
    Complete-GameplayProjectilePublication $piercing $row 1040 $publication
    if($piercing.Pending -or $piercing.TraceGrants.Count -or $piercing.Damaged -ne 1 -or
       $piercing.Trajectories[$request.projectile].Next -ne 2){throw 'Piercing codec preflight failed.'}
    if(!$IncludeVolley){return}
    # Prepare the batch decoder and atomic reply before any arrow is in
    # flight. This isolated sink has no mapping, console or file handles.
    $group=New-GameplayProjectileCodecState $id
    $group.Exchange=[pscustomobject]@{Payload=$null;Next=1}
    $group.Exchange|Add-Member -MemberType ScriptMethod -Name PublishProjectile -Value {
        param([long]$number,[string]$body)
        if($number -ne $this.Next -or $this.Payload){throw 'Duplicate volley preflight publication.'}
        $this.Payload=$body
        $this.Next++
    }
    # Exercise both launch and continued flight. This also moves the
    # first repeated-call compilation out of the first real volley.
    foreach($segment in 1,2){
        $group.Exchange.Payload=$null
        $packets=foreach($i in 1..3){
            $member=$json|ConvertFrom-Json
            $member.seq=3*($segment-1)+$i;$member.request.projectile=([string]$i)*32
            $member.request.segment=$segment
            $member.request.from.y=3.*($segment-1);$member.request.to.y=3.*$segment
            $member
        }
        $replies=foreach($packet in $packets){
            $ray=$straight.Clone();$ray.seq=$packet.seq;$ray.projectile=$packet.request.projectile
            $ray.segment=$segment;$ray.contact=$packet.request.to
            $ray
        }
        $null=ConvertTo-GameplayVolleyCommand $group (ConvertTo-Json -InputObject $packets -Depth 5 -Compress) 1000
        $envelope=@{schema=1;run=$id.Run;event='projectile_volley';seq=$packets[0].seq;replies=$replies}|ConvertTo-Json -Depth 6 -Compress|ConvertFrom-Json
        Accept-GameplayProjectileReceipt $group $envelope 1020
        if($group.Pending -or $group.Volley -or $group.TraceGrants.Count -or $group.Traces -ne 3*$segment -or
            @(ConvertFrom-Json -InputObject $group.Exchange.Payload).Count -ne 3){throw 'Volley codec preflight failed.'}
    }
}
function New-GameplayProjectilesState($Identity,[string]$Directory){
    $state=New-GameplayProjectileCodecState $Identity
    $state.SnapshotFile=Join-Path $Directory 'projectiles.json'
    $state.HostFile=Join-Path $Directory 'host-projectiles.json'
    return $state
}
function New-GameplayProjectileCodecState($Identity){
    [pscustomobject]@{Identity=$Identity;SnapshotFile=$null;HostFile=$null;Exchange=$null;Messages=0L;Volleys=0L;Volley=$null;
        Trajectories=@{};
        LastSequence=0L;LastUtcMs=0L;LastCanonical='';LastPacket=$null;Pending=$null;PendingSinceUtcMs=0L;LastDirectText='';DirectReplies=0L;LogReplies=0L;LastReceiptCanonical='';LastReply=$null;LastImpact=$null;LastScenery=$null;
        Timing=[ordered]@{Count=0L;TotalMs=0L;MaxMs=0L;DispatchWaitTotalMs=0L;DispatchWaitMaxMs=0L;NativeWaitTotalMs=0L;NativeWaitMaxMs=0L;Recent=[Collections.Generic.Queue[object]]::new(48)};
        TraceGrants=@{};Requests=0L;Traces=0L;Impacts=0L;Scenery=0L;Actors=0L;Damaged=0L;Rejected=0L;Abandoned=0L;AbandonedRequest=$null;AbandonedReceipt=$null;AbandonedReceiptCanonical='';TemporaryClean=$true;Stopped=$false}
}
function Get-GameplayProjectileCommands($State,[long]$Now){
    if($State.Stopped){return ''}
    foreach($projectile in @($State.TraceGrants.Keys)){if($Now-$State.TraceGrants[$projectile].At -gt 10000){$State.TraceGrants.Remove($projectile)}}
    if($State.Pending -and $Now-$State.PendingSinceUtcMs -gt 1500){throw 'Native projectile acknowledgement missing; operation will not be retried.'}
    if($State.Exchange){
        $text=$State.Exchange.ReadProjectile()
        if($null -eq $text){return ''}
        if($text.StartsWith('[')){return ConvertTo-GameplayVolleyCommand $State $text $Now}
    }else{
        $text=Read-GameplayCombatText $State.SnapshotFile
        if($null -eq $text -or (Test-GameplayCombatRepeat $State $text $Now)){return ''}
    }
    return ConvertTo-GameplayProjectileCommand $State $text $Now
}
# A mapped packet can contain two or three ordinary rays. Validate the whole
# set before consuming any trajectory. Damage, Piercing and retirements always
# use the single-request path and keep their original ordering.
function ConvertTo-GameplayVolleyCommand($State,[string]$Text,[long]$Now){
    if(!$State.Exchange -or $State.Pending -or $State.Stopped){throw 'Unexpected projectile volley.'}
    $doc=[Text.Json.JsonDocument]::Parse($Text)
    $packets=[Collections.Generic.List[object]]::new(3)
    $lines=[Collections.Generic.List[string]]::new(3)
    $seen=[Collections.Generic.HashSet[string]]::new([StringComparer]::Ordinal)
    $new=0;$seq=$State.LastSequence+1
    try{
        if($doc.RootElement.GetArrayLength() -notin 2,3){throw 'Invalid projectile volley size.'}
        foreach($part in $doc.RootElement.EnumerateArray()){
            $v=ConvertFrom-GameplayProjectileRequest ($part.GetRawText()) $State.Identity $Now
            $r=$v.request
            if($v.seq -ne $seq+$packets.Count -or $v.utc_ms -lt $State.LastUtcMs -or $Now-$v.utc_ms -gt 500 -or
               ($packets.Count -and $v.utc_ms -ne $packets[0].utc_ms) -or !$seen.Add($r.projectile) -or
               $r.operation -cne 'trace' -or $r.PSObject.Properties['profile'] -or $r.PSObject.Properties['retired']){
                throw 'Projectile volley identity, order, clock or operation differs.'
            }
            $track=$State.Trajectories[$r.projectile]
            if($track){
                if($track.Profile -or $track.Next -ne $r.segment){throw 'Volley flight changed or ended.'}
            }else{
                $new++
                if($r.segment -ne 1 -or $State.Trajectories.Count+$new -gt 4096){throw 'Unknown volley flight or exhausted trajectory capacity.'}
            }
            $lines.Add([string]::Format([Globalization.CultureInfo]::InvariantCulture,
                "{{'{0}',{1},{2:R},{3:R},{4:R},{5:R},{6:R},{7:R}}}",$r.projectile,$r.segment,
                [double]$r.from.x,[double]$r.from.y,[double]$r.from.z,[double]$r.to.x,[double]$r.to.y,[double]$r.to.z))
            $packets.Add($v)
        }
    }finally{$doc.Dispose()}
    foreach($v in $packets){
        $id=$v.request.projectile
        if($v.request.segment -eq 1){$State.Trajectories[$id]=@{Profile='';Next=0;Open=$false}}
        else{$State.Trajectories[$id].Next=0}
    }
    $State.Volley=$packets.ToArray();$State.Pending=$packets[0];$State.PendingSinceUtcMs=$Now
    $State.LastSequence=[long]$packets[-1].seq;$State.LastUtcMs=[long]$packets[0].utc_ms
    $State.Requests+=$packets.Count;$State.Messages++;$State.Volleys++
    return "MineCome.GameplayProjectileVolley('$($State.Identity.Run)',$seq,$($lines -join ','))"
}
function ConvertTo-GameplayProjectileCommand($State,[string]$Text,[long]$Now){
    $v=ConvertFrom-GameplayProjectileRequest $text $State.Identity $Now
    # Unlike an unchanged file, every mapped generation must be one fresh
    # command. Reject a duplicated envelope even if the bytes are identical.
    if($State.Exchange -and $v.seq -ne $State.LastSequence+1){throw 'Mapped projectile envelope sequence differs.'}
    $canonical=$v|ConvertTo-Json -Depth 8 -Compress
    if($v.seq -lt $State.LastSequence -or $v.utc_ms -lt $State.LastUtcMs -or ($v.seq -eq $State.LastSequence -and !$canonical.Equals($State.LastCanonical))){throw 'Projectile request changed or regressed.'}
    if($v.seq -eq $State.LastSequence){return ''}
    if($State.Pending -or $v.seq -ne $State.LastSequence+1){throw 'Projectile request advanced before acknowledgement or skipped a sequence.'}
    if($Now-$v.utc_ms -gt 500){throw 'Projectile request expired before dispatch.'}
    $r=$v.request
    $track=$State.Trajectories[$r.projectile]
    if($r.operation -ceq 'trace'){
        # Native retains 4096 IDs per session. Keep the same bound and
        # remember finished IDs so a new sequence cannot rearm a thrown item.
        $traceProfile=if($r.PSObject.Properties['profile']){$r.profile}else{''}
        if($track){
            if(!$track.Profile.Equals($traceProfile) -or $track.Next -ne $r.segment){throw 'Projectile profile or segment changed or replayed.'}
        }else{
            if($r.segment -ne 1 -or $State.Trajectories.Count -ge 4096){throw 'Invalid projectile launch or exhausted trajectory capacity.'}
            if($r.PSObject.Properties['retired']){
                # Validate the entire batch before releasing any prior grant.
                foreach($old in $r.retired){
                    $prior=$State.Trajectories[$old]
                    if(!$prior -or !$prior.Open){throw 'Unknown or closed projectile retirement.'}
                }
                foreach($old in $r.retired){
                    $prior=$State.Trajectories[$old]
                    $prior.Open=$false;$prior.Next=0;$State.TraceGrants.Remove($old)
                }
            }
            $track=@{Profile=$traceProfile;Next=0;Open=$false}
            if($traceProfile -cmatch '\Apierce[1-4]\z'){
                $track.Limit=1+[int]$traceProfile.Substring(6)
                $track.Hits=[Collections.Generic.HashSet[long]]::new()
            }elseif($traceProfile -ceq 'rocket'){$track.Distance=0.}
            $State.Trajectories[$r.projectile]=$track
        }
        if($traceProfile -ceq 'rocket'){
            $lengthSquared=0.;foreach($axis in 'x','y','z'){$d=$r.to.$axis-$r.from.$axis;$lengthSquared+=$d*$d}
            $distance=$track.Distance+[Math]::Sqrt($lengthSquared)
            if($distance -gt 96.0000001){throw 'Crossbow rocket flight exceeds 96 m.'}
            $track.Distance=$distance
        }
        # Only an acknowledged clear segment can reopen this trajectory.
        $track.Next=0
    }else{
        $grant=$State.TraceGrants[$r.projectile]
        $impactProfile=if($r.PSObject.Properties['profile']){$r.profile}else{''}
        if(!$track -or !$track.Open -or !$track.Profile.Equals($impactProfile) -or !$grant -or
           $grant.Request.segment -ne $r.segment -or $grant.Actor -ne $r.actor_token){throw 'Projectile impact has no matching native contact.'}
        foreach($point in @('from','to')){foreach($axis in @('x','y','z')){if($r.$point.$axis -ne $grant.Request.$point.$axis){throw 'Projectile impact trajectory changed.'}}}
        if($impactProfile){
            if($r.targets.Count -gt $grant.Tokens.Count -or $track.Hits.Count+$r.targets.Count -gt $track.Limit){throw 'Piercing impact exceeds its grant.'}
            for($i=0;$i -lt $r.targets.Count;$i++){
                if($r.targets[$i].actor_token -ne $grant.Tokens[$i]){throw 'Piercing impact skipped or reordered a contact.'}
            }
            # Consume the whole segment grant before dispatch, even for a
            # prefix. An ambiguous native setter must never be replayed.
            foreach($target in $r.targets){[void]$track.Hits.Add([long]$target.actor_token)}
            $State.TraceGrants.Remove($r.projectile)
        }
        $track.Open=$false
    }
    $State.LastSequence=[long]$v.seq;$State.LastUtcMs=[long]$v.utc_ms;$State.LastCanonical=$canonical;$State.Pending=$v;$State.PendingSinceUtcMs=$Now;$State.Requests++;$State.Messages++
    $State.LastPacket=New-GameplayCombatPacket $text $v
    $run=$State.Identity.Run
    if($r.operation -ceq 'trace'){
        $values=@($v.seq,$r.segment,$r.from.x,$r.from.y,$r.from.z,$r.to.x,$r.to.y,$r.to.z)|ForEach-Object {([double]$_).ToString('R',[Globalization.CultureInfo]::InvariantCulture)}
        $suffix=if($traceProfile){",'$traceProfile'"}else{''}
        if($r.PSObject.Properties['motion']){
            $m=$r.motion
            $suffix+=[string]::Format([Globalization.CultureInfo]::InvariantCulture,',{0:R},{1:R},{2:R}',[double]$m.x,[double]$m.y,[double]$m.z)
        }
        if($r.PSObject.Properties['retired']){
            if(!$traceProfile){$suffix+=',nil'}
            if(!$r.PSObject.Properties['motion']){$suffix+=',nil,nil,nil'}
            $suffix+=",'$($r.retired -join '')'"
        }
        return "MineCome.GameplayProjectileTrace('$run',$($values[0]),'$($r.projectile)',$([string]::Join(',',$values[1..7]))$suffix)"
    }
    if($impactProfile){
        $pairs=foreach($target in $r.targets){
            [string]::Format([Globalization.CultureInfo]::InvariantCulture,'{0}:{1:R}',[long]$target.actor_token,[double]$target.damage_fraction)
        }
        return "MineCome.GameplayProjectileImpact('$run',$($v.seq),'$($r.projectile)',$($r.segment),0,0,'$impactProfile','$($pairs -join ';')')"
    }
    $fraction=([double]$r.damage_fraction).ToString('R',[Globalization.CultureInfo]::InvariantCulture)
    return "MineCome.GameplayProjectileImpact('$run',$($v.seq),'$($r.projectile)',$($r.segment),$($r.actor_token),$fraction)"
}
function Assert-GameplayProjectileActor($a,[bool]$Live){
    Assert-GameplayCombatKeys $a @('token','x','y','z','width','height','health','max_health','alive')
    if(!(Test-GameplayCombatToken $a.token) -or $a.alive -isnot [bool] -or ($Live -and !$a.alive)){throw 'Projectile actor identity invalid.'}
    foreach($field in @('x','y','z','width','height','health','max_health')){if(!(Test-GameplayCombatNumber $a.$field)){throw 'Projectile actor numeric field invalid.'}}
    if([Math]::Abs($a.x) -ge 10000000 -or [Math]::Abs($a.y) -ge 10000000 -or [Math]::Abs($a.z) -ge 10000000 -or $a.width -lt .05 -or $a.width -gt 4 -or $a.height -lt .05 -or $a.height -gt 8 -or $a.max_health -le 0 -or $a.max_health -gt 1000000 -or $a.health -lt 0 -or $a.health -gt $a.max_health -or ($a.alive -and $a.health -le 0)){throw 'Projectile actor bounds invalid.'}
}
function Get-GameplayProjectileProgress($Request,$Point,[bool]$ActorContact=$false){
    $lengthSquared=0.;$along=0.
    foreach($axis in @('x','y','z')){$d=$Request.to.$axis-$Request.from.$axis;$lengthSquared+=$d*$d;$along+=($Point.$axis-$Request.from.$axis)*$d}
    $progress=$along/$lengthSquared
    if($progress -lt -.01 -or $progress -gt 1.01){throw 'Projectile contact leaves its segment.'}
    # Native actor intersections are calculated directly on the ray. Clamp
    # the projection and allow only endpoint float conversion and log rounding.
    if($ActorContact){$progress=[Math]::Clamp($progress,0.,1.)}
    $offRay=0.;$rounding=0.
    foreach($axis in @('x','y','z')){
        $a=$Request.from.$axis;$b=$Request.to.$axis
        $delta=$Point.$axis-($a+$progress*($b-$a));$offRay+=$delta*$delta
        if($ActorContact){
            $error=[Math]::Max([Math]::Abs([double][float]$a-$a),[Math]::Abs([double][float]$b-$b))+5.01e-12*[Math]::Max(1.,[Math]::Abs([double]$Point.$axis))
            $rounding+=$error*$error
        }
    }
    if($offRay -gt .0025 -or ($ActorContact -and $offRay -gt $rounding)){throw 'Projectile contact is not on its segment.'}
    return $progress
}
function Assert-GameplayPiercingContacts($Request,$Receipt,$Track,$EndProgress){
    # The extra contact lets vanilla stop the bolt after spending its final hit.
    if($Receipt.contacts -isnot [Array] -or $Receipt.contacts.Count -gt $Track.Limit+1-$Track.Hits.Count){throw 'Piercing contact count exceeds allowance.'}
    $seen=[Collections.Generic.HashSet[long]]::new()
    $previous=-.01
    foreach($entry in $Receipt.contacts){
        Assert-GameplayCombatKeys $entry @('actor','contact')
        Assert-GameplayProjectileActor $entry.actor $true
        $token=[long]$entry.actor.token
        if(!$seen.Add($token) -or $Track.Hits.Contains($token)){throw 'Piercing actor repeated.'}
        Assert-GameplayProjectilePoint $entry.contact
        $progress=Get-GameplayProjectileProgress $Request $entry.contact $true
        if($progress -lt $previous -or ($Receipt.result -ceq 'scenery' -and $progress -ge $EndProgress)){throw 'Piercing contact out of order or occluded.'}
        $previous=$progress
    }
}
function Assert-GameplayPiercingOutcomes($Request,$Receipt){
    if($Receipt.outcomes -isnot [Array] -or $Receipt.outcomes.Count -ne $Request.targets.Count){throw 'Piercing outcome count differs.'}
    $failed=$false
    for($i=0;$i -lt $Request.targets.Count;$i++){
        $outcome=$Receipt.outcomes[$i]
        Assert-GameplayCombatKeys $outcome @('actor_token','result','reason','before','after')
        if(!(Test-GameplayCombatToken $outcome.actor_token) -or $outcome.actor_token -ne $Request.targets[$i].actor_token -or
           $outcome.result -isnot [string] -or $outcome.result -cnotmatch '\A(?:damaged|no_damage|rejected)\z' -or
           $outcome.reason -isnot [string] -or $outcome.reason -cnotmatch '\A[a-z_]{0,80}\z'){throw 'Piercing outcome identity differs.'}
        foreach($hp in @($outcome.before,$outcome.after)){
            if($null -ne $hp -and (!(Test-GameplayCombatNumber $hp) -or $hp -lt 0 -or $hp -gt 1000000)){throw 'Piercing health outcome invalid.'}
        }
        if($outcome.result -ceq 'rejected'){
            if(!$outcome.reason -or ($failed -and $outcome.reason -ceq 'damage_unconfirmed') -or
               ($outcome.reason -cne 'damage_unconfirmed' -and ($null -ne $outcome.before -or $null -ne $outcome.after))){throw 'Invalid Piercing rejection.'}
            $failed=$true
        }elseif($failed -or $outcome.reason -or $null -eq $outcome.before -or $null -eq $outcome.after -or
               ($outcome.result -ceq 'damaged' -and $outcome.after -ge $outcome.before) -or
               ($outcome.result -ceq 'no_damage' -and $outcome.after -ne $outcome.before)){throw 'Piercing damage outcome invalid.'}
    }
}
function ConvertTo-GameplayProjectilePublication($State,$Receipt,[long]$Now,$Member=$null){
    if(!(Test-GameplayCombatInteger $Receipt.schema 1 1) -or $Receipt.run -isnot [string] -or !$Receipt.run.Equals($State.Identity.Run) -or
       $Receipt.event -isnot [string] -or $Receipt.projectile -isnot [string] -or
       !(Test-GameplayCombatInteger $Receipt.seq 1 10000000) -or !(Test-GameplayCombatInteger $Receipt.segment 1 4096) -or
       $Receipt.PSObject.Properties['profile'] -or $Receipt.PSObject.Properties['motion']){throw 'Projectile acknowledgement identity differs.'}
    $receiptCanonical=$Receipt|ConvertTo-Json -Depth 8 -Compress
    # SaveXML may leave a complete file even on an ambiguous failure.
    # Ignore just the identical last direct reply if its logged copy is
    # drained after the next request. Never consume a new operation here.
    if($State.LastDirectText -and $State.LastReceiptCanonical.Equals($receiptCanonical)){return}
    if($State.Volley -and !$Member){throw 'Single reply cannot resolve a volley.'}
    if($State.Stopped -and $State.AbandonedRequest){
        $abandoned=$State.AbandonedRequest;$r=$abandoned.request
        if($Receipt.seq -ne $abandoned.seq -or !$Receipt.projectile.Equals($r.projectile) -or $Receipt.segment -ne $r.segment -or
            !$Receipt.event.Equals('projectile_'+$r.operation) -or ($State.AbandonedReceiptCanonical -and !$State.AbandonedReceiptCanonical.Equals($receiptCanonical))){throw 'Late projectile acknowledgement differs.'}
        # A response already queued before stop may arrive while the worker
        # drains its terminal log. Retain it as evidence, without publication or
        # another native call, and without claiming it reached the closed guest.
        $State.AbandonedReceipt=$Receipt;$State.AbandonedReceiptCanonical=$receiptCanonical;return
    }
    if(-not $State.Pending){if($State.LastReceiptCanonical.Equals($receiptCanonical)){return};throw 'Unexpected projectile acknowledgement.'}
    $pending=if($Member){$Member}else{$State.Pending}
    $request=$pending.request
    if($State.Stopped -or $Now-$State.PendingSinceUtcMs -gt 1500 -or
        $Receipt.active -isnot [bool] -or -not $Receipt.active -or !$Receipt.event.Equals('projectile_'+$request.operation) -or
        $Receipt.seq -ne $pending.seq -or !$Receipt.projectile.Equals($request.projectile) -or $Receipt.segment -ne $request.segment -or
        $Receipt.reason -isnot [string] -or $Receipt.reason -cnotmatch '\A[a-z_]{0,80}\z' -or
        -not(Test-GameplayCombatToken $Receipt.actor_token 0)){throw 'Projectile acknowledgement identity differs.'}
    Assert-GameplayProjectilePoint $Receipt.contact;Assert-GameplayProjectilePoint $Receipt.normal
    foreach($axis in @('x','y','z')){if([Math]::Abs($Receipt.normal.$axis) -gt 1.00001){throw 'Projectile normal invalid.'}}
    $trace=$request.operation -ceq 'trace'
    $track=$State.Trajectories[$request.projectile]
    $piercing=$request.PSObject.Properties['profile'] -and $request.profile -cmatch '\Apierce[1-4]\z'
    $allowed=if($piercing){
        if($trace){'\A(?:clear|scenery|rejected)\z'}else{'\A(?:applied|rejected)\z'}
    }elseif($trace){'\A(?:clear|scenery|actor|rejected)\z'}else{'\A(?:damaged|no_damage|rejected)\z'}
    if($Receipt.result -isnot [string] -or $Receipt.result -cnotmatch $allowed -or
        ($Receipt.result -ceq 'rejected' -and -not $Receipt.reason) -or ($Receipt.result -cne 'rejected' -and $Receipt.reason) -or
        (($trace -or $piercing) -and $Receipt.result -ceq 'rejected' -and ($Receipt.reason -ceq 'damage_unconfirmed' -or $Receipt.actor_token -ne 0))){throw 'Projectile result differs.'}
    $batch=$piercing -and $Receipt.result -cne 'rejected'
    $keys=@('schema','run','event','active','seq','projectile','segment','result','reason','actor_token','contact','normal','actor','before','after')
    # The combat logger adds these fields to every native event. They stay
    # on the log side of the bridge, including for an empty contacts array.
    foreach($name in 'timers_cancelled','lock_policy_active','lock_policy_restored','hit_ack'){if($Receipt.PSObject.Properties[$name]){$keys+=$name}}
    if($batch){if($trace){$keys+='contacts'}else{$keys+='outcomes'}}
    Assert-GameplayCombatKeys $Receipt $keys
    if($Receipt.result -cne 'rejected'){
        $progress=Get-GameplayProjectileProgress $request $Receipt.contact
        $normalSquared=$Receipt.normal.x*$Receipt.normal.x+$Receipt.normal.y*$Receipt.normal.y+$Receipt.normal.z*$Receipt.normal.z
        if($batch -and $Receipt.result -cne 'scenery'){
            # The console can round arguments to binary32 and Lua logs %.12g.
            # The applied batch echoes the TRACE target even on a scenery hit.
            foreach($axis in 'x','y','z'){
                $end=$request.to.$axis;$rounded=[double][float]$end
                if($Receipt.normal.$axis -ne 0 -or ($Receipt.contact.$axis -ne $end -and
                    [Math]::Abs($Receipt.contact.$axis-$rounded) -gt 5.01e-12*[Math]::Abs($rounded))){throw 'Piercing endpoint differs.'}
            }
        }elseif(($Receipt.result -ceq 'clear' -and ([Math]::Abs($progress-1) -gt .01 -or $normalSquared -gt .00001)) -or
                ($Receipt.result -cne 'clear' -and [Math]::Abs($normalSquared-1) -gt .05)){throw 'Projectile contact normal or clear endpoint differs.'}
    }
    if($batch){
        if($Receipt.actor_token -ne 0){throw 'Piercing batch identifies a single actor.'}
        if($trace){Assert-GameplayPiercingContacts $request $Receipt $track $progress}
        else{Assert-GameplayPiercingOutcomes $request $Receipt}
    }
    $hasActor=$Receipt.result -ceq 'actor' -or $Receipt.result -cin @('damaged','no_damage') -or ($Receipt.result -ceq 'rejected' -and $Receipt.reason -ceq 'damage_unconfirmed')
    if($hasActor){
        Assert-GameplayProjectileActor $Receipt.actor ($Receipt.result -ceq 'actor')
        if($Receipt.actor.token -ne $Receipt.actor_token){throw 'Projectile actor identity invalid.'}
    }elseif($null -ne $Receipt.actor){throw 'Unexpected projectile actor snapshot.'}
    if($Receipt.result -cin @('clear','scenery') -and $Receipt.actor_token -ne 0){throw 'Scenery/clear projectile response identifies an actor.'}
    if($request.operation -ceq 'impact' -and $hasActor -and $Receipt.actor_token -ne $request.actor_token){throw 'Projectile impact actor changed.'}
    if($Receipt.result -cin @('damaged','no_damage')){
        if(-not(Test-GameplayCombatNumber $Receipt.before) -or -not(Test-GameplayCombatNumber $Receipt.after) -or $Receipt.before -lt 0 -or $Receipt.before -gt 1000000 -or $Receipt.after -lt 0 -or $Receipt.after -gt $Receipt.before+.01 -or [Math]::Abs($Receipt.actor.health-$Receipt.after) -gt .01 -or
            ($Receipt.result -ceq 'damaged' -and $Receipt.after -ge $Receipt.before) -or ($Receipt.result -ceq 'no_damage' -and $Receipt.after -ne $Receipt.before)){throw 'Projectile damage outcome invalid.'}
    }elseif($null -ne $Receipt.before -or $null -ne $Receipt.after){
        # A setter may throw after touching health. Preserve evidence without
        # claiming delivery or ever replaying the damage setter.
        if($Receipt.result -cne 'rejected' -or $Receipt.reason -cne 'damage_unconfirmed'){throw 'Unexpected projectile health outcome.'}
        foreach($value in @($Receipt.before,$Receipt.after)){if($null -ne $value -and (-not(Test-GameplayCombatNumber $value) -or $value -lt 0 -or $value -gt 1000000)){throw 'Unconfirmed projectile health invalid.'}}
    }
    $grantable=$trace -and (($Receipt.result -ceq 'actor' -and !$request.PSObject.Properties['profile']) -or ($batch -and $Receipt.contacts.Count))
    if($grantable -and $State.TraceGrants.Count -ge 16){throw 'Projectile native-contact capacity exceeded.'}
    $reply=[ordered]@{operation=$request.operation;projectile=$request.projectile;segment=$request.segment;result=$Receipt.result;reason=$Receipt.reason;actor_token=$Receipt.actor_token;contact=$Receipt.contact;normal=$Receipt.normal;actor=$Receipt.actor;before=$Receipt.before;after=$Receipt.after}
    if($batch){if($trace){$reply.contacts=$Receipt.contacts}else{$reply.outcomes=$Receipt.outcomes}}
    $id=$State.Identity;$value=[ordered]@{schema=1;kind='minecome_gameplay_projectiles_host_v1';run=$id.Run;world_id=$id.WorldId;target_pid=$id.Pid;target_start_filetime=$id.Start;patch_run=$id.PatchRun;patch_sha256=$id.PatchHash;seq=$pending.seq;utc_ms=$Now;request_utc_ms=$pending.utc_ms;reply=$reply}
    return [pscustomobject]@{Canonical=$receiptCanonical;Text=($value|ConvertTo-Json -Depth 8 -Compress);Batch=$batch;Grantable=$grantable}
}
function Accept-GameplayVolleyReceipt($State,$Receipt,[long]$Now){
    Assert-GameplayCombatKeys $Receipt @('schema','run','event','seq','replies')
    if(!(Test-GameplayCombatInteger $Receipt.schema 1 1) -or $Receipt.run -isnot [string] -or !$Receipt.run.Equals($State.Identity.Run) -or
       $Receipt.event -isnot [string] -or !$Receipt.event.Equals('projectile_volley') -or !(Test-GameplayCombatInteger $Receipt.seq 1 10000000) -or
       $Receipt.replies -isnot [array] -or $Receipt.replies.Count -notin 2,3){throw 'Unexpected volley envelope.'}
    $canonical=$Receipt|ConvertTo-Json -Depth 8 -Compress
    if(($State.LastDirectText -or !$State.Pending) -and $State.LastReceiptCanonical.Equals($canonical)){return}
    $items=$State.Volley
    if(!$State.Exchange -or !$items -or $items.Count -ne $Receipt.replies.Count -or $items[0].seq -ne $Receipt.seq){
        throw 'Unexpected volley length or first sequence.'
    }
    if($State.Stopped){
        if(!$State.AbandonedRequest -or ($State.AbandonedReceiptCanonical -and !$State.AbandonedReceiptCanonical.Equals($canonical))){
            throw 'Late volley changed.'
        }
        foreach($i in 0..($items.Count-1)){
            $r=$Receipt.replies[$i];$v=$items[$i]
            if($r.run -cne $Receipt.run -or $r.event -cne 'projectile_trace' -or $r.seq -ne $v.seq -or
               $r.projectile -cne $v.request.projectile -or $r.segment -ne $v.request.segment){throw 'Late volley identity differs.'}
        }
        $State.AbandonedReceipt=$Receipt;$State.AbandonedReceiptCanonical=$canonical
        return
    }
    # Never make a partial group visible. A bad later contact must not give
    # the first projectile a grant. The guest performs its own full check.
    $wires=[Collections.Generic.List[object]]::new(3)
    $grants=$State.TraceGrants.Count
    for($i=0;$i -lt $items.Count;$i++){
        $wire=ConvertTo-GameplayProjectilePublication $State $Receipt.replies[$i] $Now $items[$i]
        if(!$wire){throw 'Volley contains a duplicate response.'}
        if($wire.Grantable){$grants++}
        if($grants -gt 16){throw 'Volley exceeds native-contact capacity.'}
        $wires.Add($wire)
    }
    $State.Exchange.PublishProjectile([long]$State.Messages,('['+($wires.Text -join ',')+']'))
    for($i=0;$i -lt $items.Count;$i++){
        $State.Pending=$items[$i]
        Complete-GameplayProjectilePublication $State $Receipt.replies[$i] $Now $wires[$i]
    }
    $State.LastReceiptCanonical=$canonical;$State.Volley=$null
}
function Accept-GameplayProjectileReceipt($State,$Receipt,[long]$Now){
    if($Receipt.event -ceq 'projectile_volley'){Accept-GameplayVolleyReceipt $State $Receipt $Now;return}
    $wire=ConvertTo-GameplayProjectilePublication $State $Receipt $Now
    if(!$wire){return}
    if($State.Exchange){
        $State.Exchange.PublishProjectile([long]$State.Messages,$wire.Text)
    }else{
        $temp=$State.HostFile+'.tmp';$State.TemporaryClean=$false
        [IO.File]::WriteAllText($temp,$wire.Text,[Text.UTF8Encoding]::new($false));Publish-GameplayCombatFile $temp $State.HostFile
    }
    Complete-GameplayProjectilePublication $State $Receipt $Now $wire
}
function Complete-GameplayProjectilePublication($State,$Receipt,[long]$Now,$Wire){
    $pending=$State.Pending;$request=$pending.request;$track=$State.Trajectories[$request.projectile]
    $trace=$request.operation -ceq 'trace';$batch=$wire.Batch;$grantable=$wire.Grantable
    $receiptCanonical=$wire.Canonical;$published=$wire.Text
    # Keep detached publication snapshots; caller-owned native receipt objects
    # or subsequent replies cannot alter the historical impact/scenery evidence.
    $accepted=$published|ConvertFrom-Json -Depth 8
    # Count only the first accepted publication. Immutable request UTC includes
    # queue delay; PendingSince splits host dispatch wait from native/log wait.
    # The worker's poll can straddle publication. Clip only the timing
    # split to the observed interval. Receipt clocks retain their full UTC.
    $total=[Math]::Max(0L,$Now-[long]$pending.utc_ms)
    $dispatch=[Math]::Clamp([long]($State.PendingSinceUtcMs-[long]$pending.utc_ms),0L,$total)
    $native=$total-$dispatch
    $State.Timing.Count++;$State.Timing.TotalMs+=$total;$State.Timing.MaxMs=[Math]::Max($State.Timing.MaxMs,$total)
    $State.Timing.DispatchWaitTotalMs+=$dispatch;$State.Timing.DispatchWaitMaxMs=[Math]::Max($State.Timing.DispatchWaitMaxMs,$dispatch)
    $State.Timing.NativeWaitTotalMs+=$native;$State.Timing.NativeWaitMaxMs=[Math]::Max($State.Timing.NativeWaitMaxMs,$native)
    # Bounded history separates a cold launch from stalls in sustained flight.
    # Keep wire UTC unchanged even when a just-published request crossed this pass.
    $recent=$State.Timing.Recent
    if($recent.Count -eq 48){$null=$recent.Dequeue()}
    $recent.Enqueue([ordered]@{Seq=$pending.seq;Projectile=$request.projectile;Segment=$request.segment;Result=$Receipt.result;DispatchMs=$dispatch;NativeMs=$native;TotalMs=$total})
    $State.TemporaryClean=$true;$State.LastReceiptCanonical=$receiptCanonical;$State.LastReply=$accepted;$State.Pending=$null
    if($request.operation -ceq 'impact'){$State.LastImpact=$published|ConvertFrom-Json -Depth 8}
    if($Receipt.result -ceq 'scenery'){$State.LastScenery=$published|ConvertFrom-Json -Depth 8}
    if($trace){
        $track.Open=($grantable -or $Receipt.result -ceq 'clear')
        $State.Traces++
        if(!$grantable -and $Receipt.result -ceq 'clear'){$track.Next=$request.segment+1}
        if($batch){$State.Actors+=$Receipt.contacts.Count;$track.Scenery=$Receipt.result -ceq 'scenery'}
    }else{
        $State.Impacts++
        if($batch){
            $resume=!$track.Scenery
            foreach($outcome in $Receipt.outcomes){
                if($outcome.result -ceq 'damaged'){$State.Damaged++}
                elseif($outcome.result -ceq 'rejected'){$State.Rejected++;$resume=$false}
            }
            if($resume){$track.Open=$true;$track.Next=$request.segment+1}
        }
    }
    # Keep a detached prefix of eligible tokens. Thrown item profiles still
    # carry no authority to send damage, even when an actor was reported.
    if($grantable){
        $grant=@{Request=$request;Actor=$Receipt.actor_token;At=$Now}
        if($batch){$grant.Tokens=@(foreach($entry in $Receipt.contacts){[long]$entry.actor.token})}
        $State.TraceGrants[$request.projectile]=[pscustomobject]$grant
    }else{$State.TraceGrants.Remove($request.projectile)}
    switch -CaseSensitive ($Receipt.result){'scenery'{$State.Scenery++};'actor'{$State.Actors++};'damaged'{$State.Damaged++};'rejected'{$State.Rejected++}}
}
function Stop-GameplayProjectilesHost($State){
    $State.Stopped=$true
    if($State.Pending){
        $State.Abandoned+=if($State.Volley){$State.Volley.Count}else{1}
        $State.AbandonedRequest=$State.Pending;$State.Pending=$null
    }
    $State.TraceGrants.Clear();$State.Trajectories.Clear()
    if($State.Exchange){return}
    try{[IO.File]::Delete($State.HostFile+'.tmp');$State.TemporaryClean=$true}catch{$State.TemporaryClean=$false;throw}
}
function Get-GameplayProjectilesHostState($State){
    # A published snapshot can be serialized after the combat worker has
    # moved on. Do not hand a reader a queue that is still being updated.
    $timing=[ordered]@{}
    foreach($name in $State.Timing.Keys){$timing[$name]=$State.Timing[$name]}
    $timing.Recent=$State.Timing.Recent.ToArray()
    [pscustomobject]@{MemoryBridge=[bool]$State.Exchange;Requests=$State.Requests;Messages=$State.Messages;Volleys=$State.Volleys;DirectReplies=$State.DirectReplies;LogReplies=$State.LogReplies;Traces=$State.Traces;Impacts=$State.Impacts;Scenery=$State.Scenery;Actors=$State.Actors;Damaged=$State.Damaged;Rejected=$State.Rejected;Abandoned=$State.Abandoned;AbandonedReceipt=$State.AbandonedReceipt;Timing=$timing;Pending=($null -ne $State.Pending);LastReply=$State.LastReply;LastImpact=$State.LastImpact;LastScenery=$State.LastScenery;TemporaryClean=$State.TemporaryClean;CleanupComplete=($State.TemporaryClean -and ($State.Requests -eq 0 -or $State.Stopped) -and $null -eq $State.Pending)}
}
