#Requires -Version 7.3
# Native NPC bridge on the existing exact-process guarded console worker.
# KCD2 decides how a surviving NPC responds to a confirmed hit.
. (Join-Path $PSScriptRoot 'KcdToolsProbeHelpers.ps1')
. (Join-Path $PSScriptRoot 'HudGroundMovement.ps1')
. (Join-Path $PSScriptRoot 'GameplayProjectilesHost.ps1')
. (Join-Path $PSScriptRoot 'GameplayBlastsHost.ps1')
. (Join-Path $PSScriptRoot 'GameplayIncomingHost.ps1')

function Test-GameplayCombatNumber($Value){$Value -is [ValueType] -and $Value -isnot [bool] -and [double]::IsFinite([double]$Value)}
function Test-GameplayCombatInteger($Value,[long]$Min,[long]$Max){(Test-GameplayCombatNumber $Value) -and $Value -eq [Math]::Floor([double]$Value) -and $Value -ge $Min -and $Value -le $Max}
function Test-GameplayCombatToken($Value,[int]$Min=1){Test-GameplayCombatInteger $Value $Min 10000000}
function Assert-GameplayCombatKeys($Value,[string[]]$Keys){
    # Exact field names, independent of order. Avoid sorting twice per
    # packet and don't let one comma-bearing key stand in for two fields.
    $expected=[Collections.Generic.HashSet[string]]::new($Keys,[StringComparer]::Ordinal)
    if($null -eq $Value -or !$expected.SetEquals([string[]]@($Value.PSObject.Properties.Name))){throw 'Gameplay combat fields differ.'}
}
function Assert-GameplayCombatJson($Element){
    if($Element.ValueKind -eq [Text.Json.JsonValueKind]::Object){
        $seen=[Collections.Generic.HashSet[string]]::new([StringComparer]::Ordinal)
        foreach($p in $Element.EnumerateObject()){if(-not $seen.Add($p.Name)){throw 'Duplicate combat JSON field.'};Assert-GameplayCombatJson $p.Value}
    }elseif($Element.ValueKind -eq [Text.Json.JsonValueKind]::Array){foreach($v in $Element.EnumerateArray()){Assert-GameplayCombatJson $v}}
}
function Read-GameplayCombatText([string]$Path,[string]$Previous){
    if(-not [IO.File]::Exists($Path)){return $null}
    # Same strict UTF-8, bounded handle and overflow check as the pose channel.
    try{return [MineCome.Probes.GameplayPoseFields]::Snapshot($Path,8192,$Previous)}
    catch [IO.IOException]{
        if(($_.Exception.GetBaseException().HResult -band 0xffff) -in @(2,3,32,33,303)){return $null}
        throw
    }
}
# The last acknowledged or pending request remains on disk while the
# player walks. Always read the bytes, even if size and mtime match.
# Only an exact repeat of a fully accepted packet can skip JSON work.
function Test-GameplayCombatRepeat($State,[string]$Text,[long]$Now){
    $last=$State.LastPacket
    if(!$last -or ![string]::Equals($last.Text,$Text,[StringComparison]::Ordinal)){return $false}
    $id=$State.Identity
    if(!$last.Run.Equals($id.Run) -or !$last.World.Equals($id.WorldId) -or $last.Pid -ne $id.Pid -or
       !$last.Start.Equals($id.Start) -or !$last.Patch.Equals($id.PatchRun) -or !$last.Hash.Equals($id.PatchHash)){
        throw 'Combat request identity differs.'
    }
    if($last.Sequence -ne $State.LastSequence -or $last.Utc -ne $State.LastUtcMs -or $last.Utc -gt $Now+50){
        throw 'Combat request clock/sequence invalid.'
    }
    return $true
}
function New-GameplayCombatPacket([string]$Text,$Packet){
    # Keep scalar identity fields independent of the pending receipt and
    # the mutable session. Never retain or return the parsed action.
    @{Text=$Text;Run=$Packet.run;World=$Packet.world_id;Pid=$Packet.target_pid;Start=$Packet.target_start_filetime;
        Patch=$Packet.patch_run;Hash=$Packet.patch_sha256;Sequence=$Packet.seq;Utc=$Packet.utc_ms}
}
function Read-GameplayCombatSnapshot([string]$Path,$Identity,[long]$Now){
    $json=Read-GameplayCombatText $Path
    if($null -ne $json){ConvertFrom-GameplayCombatSnapshot $json $Identity $Now}
}
function Assert-GameplaySwordSweep($Hit){
    if($Hit.PSObject.Properties['riptide'] -or $Hit.weapon -cnotmatch '\Aminecraft:(?:wooden|stone|iron|golden|diamond|netherite)_sword\z' -or
       $Hit.sweep -isnot [Array] -or $Hit.sweep.Count -lt 1 -or $Hit.sweep.Count -gt 7){
        throw 'A sweep requires a vanilla sword and one to seven secondary hits.'
    }
    # The native eye can drift .35 m horizontally. Allow that same drift
    # above or below the supported .05..2.25 m range of eye heights.
    $feet=$Hit.sweep_feet
    Assert-GameplayCombatKeys $feet @('x','y','z')
    foreach($axis in 'x','y','z'){
        if(!(Test-GameplayCombatNumber $feet.$axis) -or [Math]::Abs($feet.$axis) -ge 10000000){throw 'Invalid sweep feet.'}
    }
    $dx=$Hit.origin.x-$feet.x;$dy=$Hit.origin.y-$feet.y;$dz=$Hit.origin.z-$feet.z
    if($dx*$dx+$dy*$dy -gt .35*.35 -or $dz -lt -.30 -or $dz -gt 2.60){throw 'Sweep feet differ from the melee eye.'}
    $seen=[Collections.Generic.HashSet[long]]::new()
    [void]$seen.Add([long]$Hit.token)
    foreach($row in $Hit.sweep){
        Assert-GameplayCombatKeys $row @('token','damage_mc','damage_fraction')
        if(!(Test-GameplayCombatToken $row.token) -or !$seen.Add([long]$row.token) -or
           !(Test-GameplayCombatNumber $row.damage_mc) -or $row.damage_mc -le 0 -or $row.damage_mc -gt 1000 -or
           !(Test-GameplayCombatNumber $row.damage_fraction) -or $row.damage_fraction -le 0 -or $row.damage_fraction -gt 50 -or
           [Math]::Abs($row.damage_mc/20-$row.damage_fraction) -gt 1e-7*$row.damage_fraction){
            throw 'Sweep target or damage differs.'
        }
    }
}
function Assert-GameplayCombatBurn($Burn){
    Assert-GameplayCombatKeys $Burn @('seq','source_seq','rows')
    if(!(Test-GameplayCombatInteger $Burn.seq 1 10000000) -or !(Test-GameplayCombatInteger $Burn.source_seq 1 10000000) -or
       $Burn.rows -isnot [array] -or $Burn.rows.Count -lt 1 -or $Burn.rows.Count -gt 8){throw 'Invalid combat burn packet.'}
    $seen=[Collections.Generic.HashSet[long]]::new()
    foreach($row in $Burn.rows){
        Assert-GameplayCombatKeys $row @('token','source','remaining','damage_mc','damage_fraction')
        # These IDs and fractions are packed into a single quoted Lua argument.
        # The first attempt on ignition belongs to the original hit.
        if(!(Test-GameplayCombatToken $row.token) -or !$seen.Add([long]$row.token) -or
           $row.source -isnot [string] -or $row.source -cnotmatch '\A(?:s(?:[1-9][0-9]{0,6}|10000000)|a[0-9a-f]{32})\z' -or
           !(Test-GameplayCombatInteger $row.remaining 20 140) -or $row.remaining%20 -ne 0 -or
           ($row.source[0] -ceq 'a' -and $row.remaining -gt 80) -or
           !(Test-GameplayCombatNumber $row.damage_mc) -or $row.damage_mc -le 0 -or $row.damage_mc -gt 1 -or
           !(Test-GameplayCombatNumber $row.damage_fraction) -or $row.damage_fraction -le 0 -or $row.damage_fraction -gt .05 -or
           [Math]::Abs($row.damage_mc/20-$row.damage_fraction) -gt 1e-7*$row.damage_fraction){
            throw 'Combat burn source, tick or damage differs.'
        }
    }
}
function ConvertFrom-GameplayCombatSnapshot([string]$Json,$Identity,[long]$Now){
    $doc=[Text.Json.JsonDocument]::Parse($Json)
    try{
        $idle=[MineCome.Probes.GameplayCombatFields]::TryReadIdle($doc.RootElement,$Identity,$Now)
        if($null -ne $idle){
            if($Now-$idle.utc_ms -gt 500){return $null}
            return $idle
        }
        Assert-GameplayCombatJson $doc.RootElement
    }finally{$doc.Dispose()}
    $v=$Json|ConvertFrom-Json -Depth 8 -NoEnumerate
    $fields=@('schema','kind','run','world_id','target_pid','target_start_filetime','patch_run','patch_sha256','seq','utc_ms','hurt_ack','hit')
    if($v.PSObject.Properties['creative']){
        if($v.creative -isnot [bool] -or !$v.creative){throw 'Invalid combat Creative marker.'}
        $fields+='creative'
    }
    if($v.PSObject.Properties['outfit']){$fields+='outfit'}
    if($v.PSObject.Properties['burn']){$fields+='burn'}
    Assert-GameplayCombatKeys $v $fields
    if(-not(Test-GameplayCombatInteger $v.schema 1 1) -or $v.kind -isnot [string] -or !$v.kind.Equals('minecome_gameplay_combat_guest_v1') -or
        -not(Test-GameplayCombatInteger $v.target_pid 1 2147483647) -or $v.target_start_filetime -isnot [string]){throw 'Combat snapshot identity differs.'}
    Assert-GameplayCombatGuestIdentity $v $Identity
    if(-not(Test-GameplayCombatInteger $v.seq 1 10000000) -or -not(Test-GameplayCombatInteger $v.utc_ms 1 ($Now+50)) -or -not(Test-GameplayCombatInteger $v.hurt_ack 0 10000000)){throw 'Combat clock/sequence invalid.'}
    if($v.PSObject.Properties['burn']){Assert-GameplayCombatBurn $v.burn}
    if($null -ne $v.hit){
        $h=$v.hit;$keys=@('seq','token','damage_mc','damage_fraction','weapon','source_seq','origin','target')
        $spin=$h.PSObject.Properties['riptide']
        if($spin){$keys+='riptide'}
        $sweep=$h.PSObject.Properties['sweep'] -or $h.PSObject.Properties['sweep_feet']
        if($sweep){$keys+=@('sweep_feet','sweep')}
        Assert-GameplayCombatKeys $h $keys
        if(-not(Test-GameplayCombatInteger $h.seq 1 10000000) -or -not(Test-GameplayCombatToken $h.token) -or -not(Test-GameplayCombatInteger $h.source_seq 1 10000000) -or
            -not(Test-GameplayCombatNumber $h.damage_mc) -or $h.damage_mc -le 0 -or $h.damage_mc -gt 1000 -or -not(Test-GameplayCombatNumber $h.damage_fraction) -or
            $h.damage_fraction -le 0 -or $h.damage_fraction -gt 50 -or [Math]::Abs($h.damage_mc/20-$h.damage_fraction) -gt .00001 -or
            $h.weapon -isnot [string] -or $h.weapon -cnotmatch '^[a-z0-9_.-]+:[a-z0-9_./-]+$' -or $h.weapon.Length -gt 160){throw 'Combat melee payload invalid.'}
        foreach($point in @($h.origin,$h.target)){Assert-GameplayCombatKeys $point @('x','y','z');foreach($axis in @('x','y','z')){if(-not(Test-GameplayCombatNumber $point.$axis) -or [Math]::Abs($point.$axis) -ge 10000000){throw 'Combat vector invalid.'}}}
        if($sweep){Assert-GameplaySwordSweep $h}
        if($spin){
            if($h.riptide -isnot [bool] -or !$h.riptide -or !$h.weapon.Equals('minecraft:trident')){throw 'Invalid Riptide contact profile.'}
            # Native coordinates from previous feet to contact feet. Overlap
            # can produce a zero-length step, unlike an aimed melee ray.
            $stepSquared=0.
            foreach($axis in 'x','y','z'){$delta=$h.target.$axis-$h.origin.$axis;$stepSquared+=$delta*$delta}
            if($stepSquared -gt 4.01*4.01){throw 'Riptide contact step outside bounds.'}
        }
    }
    if($Now-$v.utc_ms -gt 500){return $null}
    return $v
}
function Assert-GameplayCombatGuestIdentity($v,$Identity){
    if($v.run -isnot [string] -or !$v.run.Equals($Identity.Run) -or $v.world_id -isnot [string] -or !$v.world_id.Equals($Identity.WorldId) -or
       $v.target_pid -ne $Identity.Pid -or !$v.target_start_filetime.Equals($Identity.Start) -or
       $v.patch_run -isnot [string] -or !$v.patch_run.Equals($Identity.PatchRun) -or
       $v.patch_sha256 -isnot [string] -or !$v.patch_sha256.Equals($Identity.PatchHash)){throw 'Combat snapshot identity differs.'}
}
function New-GameplayCombatState($Identity,[string]$Directory,[long]$ExpiresUtcMs){
    $now=[DateTimeOffset]::UtcNow.ToUnixTimeMilliseconds()
    if($Identity.Run -cnotmatch '^[0-9a-f]{32}$' -or $Identity.WorldId -cnotmatch '^[0-9a-f-]{36}$' -or $Identity.PatchRun -cnotmatch '^[0-9a-f]{32}$' -or $Identity.PatchHash -cnotmatch '^[0-9a-f]{64}$' -or
        -not(Test-GameplayCombatInteger $Identity.Pid 1 2147483647) -or $Identity.Start -isnot [string] -or $Identity.Start -cnotmatch '^[0-9]{16,20}$' -or $ExpiresUtcMs-$now -lt 1000 -or $ExpiresUtcMs-$now -gt 86400000){throw 'Combat identity/expiry invalid.'}
    [pscustomobject]@{Identity=$Identity;Directory=$Directory;SnapshotFile=(Join-Path $Directory 'combat.json');HostFile=(Join-Path $Directory 'host-combat.json');ExpiresUtcMs=$ExpiresUtcMs;StartedUtcMs=$now;Probe=$null;
        BeginSent=$false;Begin=$null;Terminal=$null;Failure=$null;Stopping=$false;LastSendUtcMs=0L;Sequence=0L;PublishedSequence=0L;LastSampleUtcMs=0L;SampleTimes=@{};Actors=@();Projectiles=(New-GameplayProjectilesState $Identity $Directory);Blasts=(New-GameplayBlastsState $Identity $Directory);Incoming=(New-GameplayIncomingState $Directory);
        NoCreativeRetaliation=$false;GuestCreative=$null;SentCreative=$null;
        TalkEnabled=$false;TalkToken=0;TalkName='';ActorNames=$null;TalkSamples=0L;
        OutfitEnabled=$false;GuestOutfit=0;LastOutfit=$null;OutfitChanges=0;
        GuestSequence=0L;GuestUtcMs=0L;GuestCanonical='';GuestIdle=$null;LastGuestUtcMs=0L;HitAck=0L;SwordMask=0;HitMask=0;PendingHit=$null;PendingSinceUtcMs=0L;LastHit=$null;HitCount=0L;DamageCount=0L;RejectedCount=0L;
        SweepHitCount=0L;SweepDamageCount=0L;SweepRejectedCount=0L;LastPublicationUtcMs=0L;TemporaryClean=$true;
        BurnAck=0L;BurnSeen=0L;BurnCanonical='';PendingBurn=$null;PendingBurnSinceUtcMs=0L;BurnReceiptCanonical='';
        BurnCount=0L;BurnHitCount=0L;BurnDamageCount=0L;BurnRejectedCount=0L;BurnStaleCount=0L;RecentBurns=[Collections.Generic.Queue[object]]::new(32)}
}
function New-GameplayCombatHost {
    param($Context,$Identity,[string]$Directory,[long]$ExpiresUtcMs)
    Assert-MineComeProbeContext $Context
    if($Identity.Pid -ne $Context.GamePid -or $Identity.Start -cne $Context.GameStartedUtc.ToFileTimeUtc().ToString()){throw 'Combat target process differs.'}
    $Directory=Resolve-HudMovementEvidencePath $Directory $Context.ProjectRoot
    if(-not [IO.Directory]::Exists($Directory)){throw 'Combat gameplay directory missing.'}
    $s=New-GameplayCombatState $Identity $Directory $ExpiresUtcMs
    $s.Probe=New-MineComeProbeRun $Context 'gameplay-combat' (Join-Path $Context.ProjectRoot 'kcd2/gameplay/combat_session.lua') 'GameplayCombatBegin' -PrepareOnly
    $s.Incoming.Probe=New-MineComeProbeRun $Context 'gameplay-incoming' (Join-Path $Context.ProjectRoot 'kcd2/gameplay/combat_incoming.lua') 'GameplayCombatIncomingBegin' -PrepareOnly
    $s.Incoming.EpochRoot=(Join-Path $Directory 'incoming-epochs').Replace('\','/')
    [void][IO.Directory]::CreateDirectory($s.Incoming.EpochRoot+'/000000')
    $s.Incoming.Enabled=$true
    return $s
}
function Publish-GameplayCombatFile([string]$Temporary,[string]$Destination,[ValidateRange(1,100)][int]$RetryMilliseconds=100){
    # Mirror Publish-GameplayMovementView's bounded Windows replacement policy.
    # Retry only the rename with the exact original bytes/UTC, never a native hit.
    $watch=[Diagnostics.Stopwatch]::StartNew()
    while($true){
        try{
            # These files are siblings in the same session directory.
            # As for poses, perform one rename over the old result. Avoid
            # ReplaceFile's metadata merge on every arrow or combat sample.
            [IO.File]::Move($Temporary,$Destination,$true)
            return
        }catch{
            $cause=$_.Exception.GetBaseException();$code=$cause.HResult -band 0xffff
            if((($cause -isnot [IO.IOException] -and $cause -isnot [UnauthorizedAccessException]) -or $code -notin @(5,32,33,1175)) -or $watch.ElapsedMilliseconds -ge $RetryMilliseconds){
                throw [IO.IOException]::new("Combat snapshot publication failed (Win32 $code, $($watch.ElapsedMilliseconds) ms): $($cause.Message)",$cause)
            }
            Start-Sleep -Milliseconds ([int][Math]::Max(0,[Math]::Min(5,$RetryMilliseconds-$watch.ElapsedMilliseconds)))
        }
    }
}
function Remove-GameplayCombatTemporary($State){
    try{[IO.File]::Delete($State.HostFile+'.tmp');$State.TemporaryClean=$true}catch{$State.TemporaryClean=$false;if(-not $State.Failure){$State.Failure='Combat temporary snapshot cleanup failed.'}}
}
function Write-GameplayCombatSnapshot($State,[long]$Now){
    $id=$State.Identity
    $actors=@{};foreach($a in @($State.Actors)){$actors[[int]$a.token]=$a}
    foreach($pending in $State.Incoming.Pending){$actors[[int]$pending.Actor.token]=$pending.Actor}
    if($actors.Count -gt 32){throw 'Incoming retained actor snapshot capacity exceeded.'}
    $value=[ordered]@{schema=1;kind='minecome_gameplay_combat_host_v1';run=$id.Run;world_id=$id.WorldId;target_pid=$id.Pid;target_start_filetime=$id.Start;patch_run=$id.PatchRun;patch_sha256=$id.PatchHash;
        seq=$State.PublishedSequence;utc_ms=$Now;actors=@($actors.Values|Sort-Object token);hurts=@($State.Incoming.Pending|ForEach-Object {$_.Hurt});hit_ack=$State.HitAck}
    if($State.BurnAck){$value['burn_ack']=$State.BurnAck}
    if($State.SwordMask){$value['sword_mask']=$State.SwordMask}
    if($State.HitMask -ne $State.SwordMask){$value['hit_mask']=$State.HitMask}
    if($State.TalkToken -and $actors[$State.TalkToken].alive){
        $value['talk_token']=$State.TalkToken;$value['talk_name']=$State.TalkName
    }
    Write-GameplayCombatPacket $State $value $Now $false
    if($State.Incoming.Enabled -and !$value.hurts.Count){$State.Incoming.EmptyCombatPacket=$value}
}
function Write-GameplayCombatPacket($State,$Value,[long]$Now,[bool]$Appended){
    $temp=$State.HostFile+'.tmp';$State.TemporaryClean=$false
    [IO.File]::WriteAllText($temp,($value|ConvertTo-Json -Depth 8 -Compress),[Text.UTF8Encoding]::new($false));Publish-GameplayCombatFile $temp $State.HostFile
    $State.TemporaryClean=$true
    $State.LastPublicationUtcMs=$Now
    $State.Incoming.EmptyCombatPacket=$null
    $i=$State.Incoming
    if($i.UnpublishedHurt){
        $i.DeliveryReceipts.Enqueue([pscustomobject]@{
            through=$i.HurtSequence;appended=$Appended;actor_sample=$Value.seq;sample_utc_ms=$Value.utc_ms
            published_utc_ms=[DateTimeOffset]::UtcNow.ToUnixTimeMilliseconds()
        })
        while($i.DeliveryReceipts.Count -gt 32){$null=$i.DeliveryReceipts.Dequeue()}
        $i.UnpublishedHurt=$false
    }
}
function Send-GameplayCombatPendingHurt($State,[long]$Now){
    # Keep the same native sample, clock and ACK. Only append to an empty
    # hurt list once, and only for the very same captured actor objects.
    $i=$State.Incoming;$prior=$State.Incoming.EmptyCombatPacket
    if(!$prior -or !$i.UnpublishedHurt -or !$i.Pending.Count -or $prior.seq -ne $State.PublishedSequence -or
       $prior.hit_ack -ne $State.HitAck -or [long]$prior['burn_ack'] -ne $State.BurnAck -or
       [int]$prior['sword_mask'] -ne $State.SwordMask -or
       ($prior.Contains('hit_mask') -and [int]$prior['hit_mask'] -ne $State.HitMask) -or
       (!$prior.Contains('hit_mask') -and $State.SwordMask -ne $State.HitMask) -or
       $Now -lt $prior.utc_ms -or $Now-$prior.utc_ms -gt 200){return}
    foreach($pending in $i.Pending){
        if($pending.Hurt.source_utc_ms -gt $prior.utc_ms+50){return}
        $found=$false
        foreach($actor in $prior.actors){
            if($actor.token -eq $pending.Hurt.attacker_token -and [object]::ReferenceEquals($actor,$pending.Actor)){$found=$true;break}
        }
        if(!$found){return}
    }
    $prior.hurts=@($i.Pending|ForEach-Object {$_.Hurt})
    $prior['hurt_append']=$true
    Write-GameplayCombatPacket $State $prior $Now $true
    $i.Appends++
}
function Get-GameplayCombatModeCommand($State){
    # A validated server snapshot owns the current mode, including /gamemode.
    # Leave the normal Play path unmodified when responses are enabled.
    if(!$State.NoCreativeRetaliation -or $null -eq $State.GuestCreative -or $State.SentCreative -eq $State.GuestCreative){return ''}
    $State.SentCreative=$State.GuestCreative
    $literal=if($State.GuestCreative){'true'}else{'false'}
    "MineCome.GameplayCombatMode('$($State.Identity.Run)',$($State.GuestSequence),$literal)"
}
function Get-GameplayCombatCommands($State,[long]$Now,[switch]$DeferApplied,$SeparateVolley=$null,$SeparateBurn=$null,$SeparateGlide=$null){
    if($State.Failure){throw $State.Failure};if($State.Stopping){return ''};if($Now -ge $State.ExpiresUtcMs){throw 'Combat identity expired.'}
    $run=$State.Identity.Run
    # Native archers retreat beyond 16m. Keep their exact generation observable
    # within the native module's existing 32m bound; melee reach remains separate.
    if(-not $State.BeginSent){
        $State.BeginSent=$true;$State.LastSendUtcMs=$Now
        $policy=if($State.NoCreativeRetaliation){',true'}else{''}
        return "MineCome.GameplayCombatBegin('$run',$([Math]::Min(86400000,$State.ExpiresUtcMs-$Now)),32,8$policy)"
    }
    if(-not $State.Begin){if($Now-$State.LastSendUtcMs -gt 1500){throw 'Native combat begin unacknowledged.'};return ''}
    if($State.PendingHit -and $Now-$State.PendingSinceUtcMs -gt 1500){throw 'Native combat damage acknowledgement missing; attack will not be retried.'}
    if($State.PendingBurn -and $Now-$State.PendingBurnSinceUtcMs -gt 1500){throw 'Native burn acknowledgement missing; damage will not be retried.'}
    $snapshot=Read-GameplayCombatGuest $State $Now
    $commands=[Collections.Generic.List[string]]::new()
    if($State.NoCreativeRetaliation){$mode=Get-GameplayCombatModeCommand $State;if($mode){$commands.Add($mode)}}
    if(-not $DeferApplied){$applied=Get-GameplayIncomingAppliedCommand $State $Now;if($applied){$commands.Add($applied)}}
    if($snapshot){
        if($snapshot.PSObject.Properties['burn'] -and !$State.PendingBurn -and $snapshot.burn.seq -gt $State.BurnAck){
            $burn=$snapshot.burn
            $sample=$State.SampleTimes[[long]$burn.source_seq]
            if($null -eq $sample -or $Now-[long]$sample -gt 300){
                $State.BurnAck=[long]$burn.seq;$State.BurnStaleCount++;$State.BurnReceiptCanonical=''
            }else{
                $pairs=foreach($row in $burn.rows){
                    [string]::Format([Globalization.CultureInfo]::InvariantCulture,
                        '{0}:{1}:{2}:{3:R}',[long]$row.token,$row.source,[long]$row.remaining,[double]$row.damage_fraction)
                }
                $call="MineCome.GameplayCombatBurn('$run',$([long]$burn.seq),$([long]$burn.source_seq),'$($pairs -join ';')')"
                $State.PendingBurn=$burn;$State.PendingBurnSinceUtcMs=$Now
                # Resolve a previous ignition ahead of this pass's hit and
                # sample, so a due sample can publish the new health and ACK.
                if($SeparateBurn -is [ref]){$SeparateBurn.Value=$call}else{$commands.Add($call)}
            }
        }
        $h=$snapshot.hit
        if($h -and $h.seq -gt $State.HitAck -and !$State.PendingHit){
            $sample=$State.SampleTimes[[long]$h.source_seq]
            if($null -eq $sample -or $Now-[long]$sample -gt 300){$State.HitAck=[long]$h.seq;$State.SwordMask=0;$State.HitMask=0;$State.RejectedCount++;$State.LastHit=[pscustomobject]@{seq=$h.seq;result='stale_source'} }
            else{
                $State.PendingHit=$h;$State.PendingSinceUtcMs=$Now
                $values=@($h.seq,$h.token,$h.source_seq,$h.damage_fraction,$h.origin.x,$h.origin.y,$h.origin.z,$h.target.x,$h.target.y,$h.target.z)|ForEach-Object {([double]$_).ToString('R',[Globalization.CultureInfo]::InvariantCulture)}
                $suffix=if($h.PSObject.Properties['riptide']){',true'}elseif($h.weapon -ceq 'minecraft:air'){",'punch'"}else{''}
                if($h.PSObject.Properties['sweep']){
                    $pairs=foreach($row in $h.sweep){
                        [string]::Format([Globalization.CultureInfo]::InvariantCulture,'{0}:{1:R}',[long]$row.token,[double]$row.damage_fraction)
                    }
                    $p=$h.sweep_feet
                    $suffix=[string]::Format([Globalization.CultureInfo]::InvariantCulture,
                        ",nil,{0:R},{1:R},{2:R},'{3}'",[double]$p.x,[double]$p.y,[double]$p.z,($pairs -join ';'))
                }
                $commands.Add("MineCome.GameplayCombatHit('$run',$([string]::Join(',',$values))$suffix)")
            }
        }
    }
    $incomingCommand=Get-GameplayIncomingCommands $State $Now;if($incomingCommand){$commands.Add($incomingCommand)}
    if($State.Incoming.UnpublishedHurt){Send-GameplayCombatPendingHurt $State $Now}
    # Stale samples and retired attackers need a fresh publication. An
    # outstanding sample already carries the original retained attacker.
    $due=$Now-$State.LastSendUtcMs -ge 100
    if($due -or ($State.Incoming.UnpublishedHurt -and $State.Sequence -eq $State.PublishedSequence)){
        if(!$due){$State.Incoming.ImmediateSamples++}
        if($State.Sequence-$State.PublishedSequence -gt 3 -or ($State.LastSampleUtcMs -gt 0 -and $Now-$State.LastSampleUtcMs -gt 1500)){throw 'Native combat samples expired.'}
        $profile=if($State.OutfitEnabled){",$($State.GuestOutfit)"}else{''}
        $State.Sequence++;$State.LastSendUtcMs=$Now;$commands.Add("MineCome.GameplayCombatSample('$run',$($State.Sequence)$profile)")
    }
    $projectileCommand=Get-GameplayCombatUrgentCommands $State $Now -SkipIncoming -SeparateVolley $SeparateVolley -SeparateGlide $SeparateGlide;if($projectileCommand){$commands.Add($projectileCommand)}
    return [string]::Join(';',$commands)
}
function Read-GameplayCombatGuest($State,[long]$Now){
    # Read the entire bounded file every poll. Only the most recent accepted
    # idle packet can skip parsing, never the clock, owner or ACK checks.
    $prior=if($State.GuestIdle){$State.GuestIdle.Json}
    $json=Read-GameplayCombatText $State.SnapshotFile $prior
    if($null -eq $json){return $null}
    $same=$State.GuestIdle -and [string]::Equals($State.GuestIdle.Json,$json,[StringComparison]::Ordinal)
    if($same){
        $snapshot=$State.GuestIdle.Snapshot.PSObject.Copy()
        Assert-GameplayCombatGuestIdentity $snapshot $State.Identity
        if($snapshot.utc_ms -gt $Now+50){throw 'Combat clock/sequence invalid.'}
        if($Now-$snapshot.utc_ms -gt 500){return $null}
        $canonical=$State.GuestCanonical
    }else{
        $snapshot=ConvertFrom-GameplayCombatSnapshot $json $State.Identity $Now
        if(!$snapshot){return $null}
        $canonical=$snapshot|ConvertTo-Json -Depth 8 -Compress
    }
    if($snapshot.seq -lt $State.GuestSequence -or $snapshot.utc_ms -lt $State.GuestUtcMs -or ($snapshot.seq -eq $State.GuestSequence -and $canonical -cne $State.GuestCanonical)){throw 'Combat guest sequence changed or regressed.'}
    # Urgent polls also read the guest. Reject any change to an outstanding
    # hit, including secondary order, before consuming its packet or hurt ACK.
    if($State.PendingHit -and $snapshot.hit -and $snapshot.hit.seq -gt $State.HitAck -and
       !($snapshot.hit|ConvertTo-Json -Depth 5 -Compress).Equals(($State.PendingHit|ConvertTo-Json -Depth 5 -Compress))){
        throw 'Pending melee request changed.'
    }
    # An urgent poll can observe a burn before the ordinary pass dispatches
    # it. Pin that request across guest heartbeat, melee and hurt updates.
    $hasBurn=$snapshot.PSObject.Properties['burn']
    if($hasBurn){
        $burn=$snapshot.burn
        $burnCanonical=$burn|ConvertTo-Json -Depth 5 -Compress
        if($burn.seq -eq $State.BurnSeen){
            if(!$State.BurnCanonical.Equals($burnCanonical)){throw 'Combat burn changed within its sequence.'}
        }elseif($burn.seq -ne $State.BurnAck+1){throw 'Combat burn skipped or regressed.'}
    }
    Accept-GameplayIncomingAck $State ([long]$snapshot.hurt_ack)
    if($hasBurn){$State.BurnSeen=[long]$burn.seq;$State.BurnCanonical=$burnCanonical}
    $State.GuestCreative=[bool]$snapshot.PSObject.Properties['creative']
    if($State.OutfitEnabled){$State.GuestOutfit=if($snapshot.PSObject.Properties['outfit']){[int]$snapshot.outfit}else{0}}
    $State.GuestSequence=[long]$snapshot.seq;$State.GuestUtcMs=[long]$snapshot.utc_ms;$State.GuestCanonical=$canonical;$State.LastGuestUtcMs=$Now
    if(!$same){$State.GuestIdle=if($null -eq $snapshot.hit -and !$hasBurn){@{Json=$json;Snapshot=$snapshot.PSObject.Copy()}}else{$null}}
    return $snapshot
}
function Get-GameplayCombatUrgentCommands($State,[long]$Now,[switch]$SkipIncoming,$SeparateVolley=$null,$SeparateGlide=$null){
    # Projectile flight waits for native collision, so it may use the existing
    # console owner's camera-ACK wait. Do not advance melee/sample cadence here.
    if($State.Failure){throw $State.Failure};if($State.Stopping){return ''};if($Now -ge $State.ExpiresUtcMs){throw 'Combat identity expired.'}
    if(-not $State.Begin){return ''}
    $applied=''
    if(-not $SkipIncoming){
        $incoming=$State.Incoming.Enabled -and $State.Incoming.Begin
        if($incoming -or $State.NoCreativeRetaliation){$null=Read-GameplayCombatGuest $State $Now}
        if($incoming){$applied=Get-GameplayIncomingAppliedCommand $State $Now}
        if($State.NoCreativeRetaliation){
            $mode=Get-GameplayCombatModeCommand $State
            if($mode){$applied=if($applied){"$mode;$applied"}else{$mode}}
        }
    }
    # The projectile channel may already have a request before either file
    # exists. Check the mapping on every urgent wake, including the first.
    $blast=''
    if($State.Blasts.LastSequence -or [IO.File]::Exists($State.Blasts.SnapshotFile)){
        $blast=Get-GameplayBlastCommands $State.Blasts $Now
    }elseif(!$State.Projectiles.Exchange -and !$State.Projectiles.LastSequence -and
            ![IO.File]::Exists($State.Projectiles.SnapshotFile)){return $applied}
    $projectile=Get-GameplayProjectileCommands $State.Projectiles $Now
    if($projectile -and $SeparateVolley -is [ref] -and $State.Projectiles.Volley){
        $SeparateVolley.Value=$projectile;$projectile=''
    }elseif($projectile -and $SeparateGlide -is [ref] -and !$State.Projectiles.Volley){
        # Keep contact grants, later segments, and all other requests in
        # their original order. Only the boosted first sweep carries motion.
        $q=$State.Projectiles.Pending.request
        if($q.operation -ceq 'trace' -and $q.segment -eq 1 -and $q.PSObject.Properties['profile'] -and $q.profile -ceq 'glide'){
            $SeparateGlide.Value=$projectile;$projectile=''
        }
    }
    if(!$blast -and !$projectile){return $applied}
    return (@($applied,$blast,$projectile)|Where-Object {$_}) -join ';'
}
# Only an outstanding operation in this session can consume a direct
# reply. The original request, deadline and damage grant stay unchanged.
function Receive-GameplayDirectCombatReply($Stream,[string]$Path,[bool]$Projectile){
    if($Stream.LogReplies -or (!$Stream.Pending -and !($Stream.Stopped -and $Stream.AbandonedRequest -and !$Stream.AbandonedReceipt))){return}
    $text=[MineCome.Probes.GameplayCameraReply]::Read($Path)
    Complete-GameplayDirectCombatReply $Stream $text $Projectile
}
function Complete-GameplayDirectCombatReply($Stream,[string]$Text,[bool]$Projectile,[long]$Now=0){
    if(!$text -or $text.Equals($Stream.LastDirectText)){return}
    $receipt=[MineCome.Probes.GameplayCameraReply]::DecodeCombat($text)
    $expected=if($Stream.Pending){$Stream.Pending}else{$Stream.AbandonedRequest}
    if($receipt.seq -ne $expected.seq){throw 'Direct combat acknowledgement sequence differs.'}
    if(!$Now){$Now=[DateTimeOffset]::UtcNow.ToUnixTimeMilliseconds()}
    if($Projectile){Accept-GameplayProjectileReceipt $Stream $receipt $Now}
    else{Accept-GameplayBlastReceipt $Stream $receipt $Now}
    $Stream.LastDirectText=$text
    if(!$Stream.Stopped){$Stream.DirectReplies++}
}
function Assert-GameplayCombatHealth($Row){
    foreach($field in 'before','after'){
        $reading=$Row.$field
        if($null -ne $reading -and (!(Test-GameplayCombatNumber $reading) -or $reading -lt 0 -or $reading -gt 1000000)){
            throw 'Native combat health reading invalid.'
        }
    }
    if($Row.result -cin 'damaged','no_damage'){
        if($null -eq $Row.before -or $null -eq $Row.after -or $Row.before -le 0 -or
           ($Row.result -ceq 'damaged' -and $Row.after -ge $Row.before) -or
            ($Row.result -ceq 'no_damage' -and $Row.after -ne $Row.before)){throw 'Native combat health outcome differs.'}
    }elseif($Row.result -cne 'damage_unconfirmed' -and ($null -ne $Row.before -or $null -ne $Row.after)){
        throw 'Blocked combat contact supplied health readings.'
    }
}
function Assert-GameplayMeleeReceipt($State,$Receipt){
    $hit=$State.PendingHit
    if(!$hit -or $Receipt.run -isnot [string] -or !$Receipt.run.Equals($State.Identity.Run) -or
       $Receipt.event -isnot [string] -or !$Receipt.event.Equals('hit') -or
       !(Test-GameplayCombatInteger $Receipt.seq 1 10000000) -or $Receipt.seq -ne $hit.seq -or
       !(Test-GameplayCombatInteger $Receipt.hit_ack 1 10000000) -or $Receipt.hit_ack -ne $Receipt.seq -or
       $Receipt.active -isnot [bool] -or !$Receipt.active -or $Receipt.result -isnot [string] -or
       $Receipt.result -cnotmatch '\A(?:damaged|no_damage|invalid_hit|stale_target|target_changed|view_changed|out_of_reach|aim_changed|occlusion_unknown|occluded|damage_unconfirmed)\z'){
        throw 'Combat hit acknowledgement differs.'
    }
    $keys=@('schema','run','event','result','active','seq','hit_ack','before','after')
    foreach($field in 'timers_cancelled','lock_policy_active','lock_policy_restored','locked_before','locked_after'){
        if($Receipt.PSObject.Properties[$field]){
            $keys+=$field
            if($Receipt.$field -isnot [bool] -and !($field.StartsWith('locked_') -and $null -eq $Receipt.$field)){
                throw 'Invalid melee receipt metadata.'
            }
        }
    }
    $requested=$hit.PSObject.Properties['sweep']
    if($requested -and $Receipt.result -ceq 'damaged'){$keys+='sweep'}
    Assert-GameplayCombatKeys $Receipt $keys
    if(!$requested){
        # Ordinary melee and Riptide allow .01 health of native sampling
        # drift. The Lua sweep path reports any increase as unconfirmed.
        if($Receipt.result -cin 'damaged','no_damage' -and
           (!(Test-GameplayCombatNumber $Receipt.before) -or !(Test-GameplayCombatNumber $Receipt.after) -or
            $Receipt.before -lt 0 -or $Receipt.after -lt 0 -or $Receipt.after -gt $Receipt.before+.01)){
            throw 'Native damage outcome invalid.'
        }
        return
    }
    Assert-GameplayCombatHealth $Receipt
    if($Receipt.result -cne 'damaged'){return}
    if($Receipt.sweep -isnot [array] -or $Receipt.sweep.Count -ne $hit.sweep.Count){throw 'Sword sweep count differs.'}
    for($i=0;$i -lt $hit.sweep.Count;$i++){
        $row=$Receipt.sweep[$i]
        Assert-GameplayCombatKeys $row @('token','result','before','after')
        if(!(Test-GameplayCombatToken $row.token) -or $row.token -ne $hit.sweep[$i].token -or
           $row.result -isnot [string] -or $row.result -cnotmatch '\A(?:damaged|no_damage|target_changed|stale_target|view_changed|out_of_reach|occluded|occlusion_unknown|damage_unconfirmed)\z'){
            throw 'Sword sweep target order or outcome differs.'
        }
        Assert-GameplayCombatHealth $row
    }
}
function Accept-GameplayCombatBurnReceipt($State,$Receipt,[long]$Now){
    # Lua replays the original receipt, even if its hit_ack now predates a
    # later melee hit. A burn must never advance the melee acknowledgement.
    if($Receipt.run -isnot [string] -or !$Receipt.run.Equals($State.Identity.Run) -or
       $Receipt.event -isnot [string] -or !$Receipt.event.Equals('burn') -or
       $Receipt.result -isnot [string] -or !$Receipt.result.Equals('applied') -or
       $Receipt.active -isnot [bool] -or !$Receipt.active -or
       !(Test-GameplayCombatInteger $Receipt.seq 1 10000000) -or !(Test-GameplayCombatInteger $Receipt.hit_ack 0 $State.HitAck) -or
       $Receipt.rows -isnot [array] -or $Receipt.rows.Count -lt 1 -or $Receipt.rows.Count -gt 8){
        throw 'Combat burn acknowledgement differs.'
    }
    $keys=@('schema','run','event','result','active','hit_ack','seq','rows')
    foreach($field in 'timers_cancelled','lock_policy_active','lock_policy_restored'){
        if($Receipt.PSObject.Properties[$field]){
            $keys+=$field
            if($Receipt.$field -isnot [bool]){throw 'Invalid burn receipt metadata.'}
        }
    }
    Assert-GameplayCombatKeys $Receipt $keys
    $canonical=$Receipt|ConvertTo-Json -Depth 6 -Compress
    if($Receipt.seq -eq $State.BurnAck -and $State.BurnReceiptCanonical.Equals($canonical)){return}
    $burn=$State.PendingBurn
    if(!$burn -or $Receipt.seq -ne $burn.seq -or $Receipt.rows.Count -ne $burn.rows.Count -or
       $Now-$State.PendingBurnSinceUtcMs -gt 1500){throw 'Unexpected or late combat burn receipt.'}
    $damaged=0;$rejected=0
    for($i=0;$i -lt $burn.rows.Count;$i++){
        $row=$Receipt.rows[$i];$expected=$burn.rows[$i]
        Assert-GameplayCombatKeys $row @('token','source','remaining','result','before','after')
        if(!(Test-GameplayCombatToken $row.token) -or $row.token -ne $expected.token -or
           $row.source -isnot [string] -or !$row.source.Equals($expected.source) -or
           !(Test-GameplayCombatInteger $row.remaining 20 140) -or $row.remaining -ne $expected.remaining -or
           $row.result -isnot [string] -or $row.result -cnotmatch '\A(?:damaged|no_damage|damage_unconfirmed|target_changed|stale_target|invalid_source)\z'){
            throw 'Combat burn target, source, tick or outcome differs.'
        }
        Assert-GameplayCombatHealth $row
        if($row.result -ceq 'damaged'){$damaged++}elseif($row.result -cne 'no_damage'){$rejected++}
    }
    # No partial retirement. Even unconfirmed ticks may have run a setter.
    $copy=$canonical|ConvertFrom-Json -Depth 6
    if($State.RecentBurns.Count -ge 32){$null=$State.RecentBurns.Dequeue()}
    $State.RecentBurns.Enqueue($copy)
    $State.BurnReceiptCanonical=$canonical;$State.BurnAck=[long]$Receipt.seq;$State.PendingBurn=$null
    $State.BurnCount++;$State.BurnHitCount+=$Receipt.rows.Count;$State.BurnDamageCount+=$damaged;$State.BurnRejectedCount+=$rejected
}
function Accept-GameplayCombatReceipt($State,$Receipt,[long]$Now){
    if(-not(Test-GameplayCombatInteger $Receipt.schema 1 1) -or $Receipt.run -isnot [string] -or !$Receipt.run.Equals($State.Identity.Run) -or
       $Receipt.event -isnot [string]){throw 'Combat receipt identity differs.'}
    if($Receipt.event -cin @('projectile_trace','projectile_impact','projectile_volley')){Accept-GameplayProjectileReceipt $State.Projectiles $Receipt $Now;$State.Projectiles.LogReplies++;return}
    if($Receipt.event -cin @('blast_prepare','blast_commit')){Accept-GameplayBlastReceipt $State.Blasts $Receipt $Now;$State.Blasts.LogReplies++;return}
    switch -CaseSensitive ($Receipt.event){
        'begin'{if($State.Begin -or $Receipt.result -cne 'ready' -or $Receipt.active -ne $true -or $Receipt.lock_policy_active -isnot [bool] -or $Receipt.lock_policy_active -ne $true){throw 'Combat begin differs.'};$State.Begin=$Receipt}
        'sample'{
            if($Receipt.result -cne 'sampled' -or $Receipt.active -ne $true -or -not(Test-GameplayCombatInteger $Receipt.seq ($State.PublishedSequence+1) $State.Sequence) -or @($Receipt.actors).Count -gt 8 -or -not(Test-GameplayCombatInteger $Receipt.hit_ack 0 $State.HitAck)){throw 'Combat sample differs.'}
            $incoming=$State.Incoming
            if($Receipt.seq -le $incoming.LastUnpairedSequence){throw 'Replayed unpaired combat sample.'}
            if($incoming.Enabled -and $incoming.Identity -and $incoming.Identity.seq -ne $Receipt.seq){
                throw 'Native actor geometry has a conflicting identity generation.'
            }
            $seen=[Collections.Generic.HashSet[int]]::new();$actors=[Collections.Generic.List[object]]::new()
            foreach($a in @($Receipt.actors)){
                Assert-GameplayCombatKeys $a @('token','x','y','z','width','height','health','max_health','alive')
                if(-not(Test-GameplayCombatToken $a.token) -or -not $seen.Add([int]$a.token) -or $a.alive -isnot [bool]){throw 'Native combat actor token differs.'}
                foreach($f in @('x','y','z','width','height','health','max_health')){if(-not(Test-GameplayCombatNumber $a.$f)){throw 'Native combat actor geometry/health invalid.'}}
                if([Math]::Abs($a.x) -ge 10000000 -or [Math]::Abs($a.y) -ge 10000000 -or [Math]::Abs($a.z) -ge 10000000 -or $a.width -lt .05 -or $a.width -gt 4 -or $a.height -lt .05 -or $a.height -gt 5 -or $a.max_health -le 0 -or $a.max_health -gt 1000000 -or $a.health -lt 0 -or $a.health -gt $a.max_health -or ($a.alive -and $a.health -le 0)){throw 'Native combat actor bounds invalid.'}
                $actors.Add($a)
            }
            $talk=0;$name=''
            if($Receipt.PSObject.Properties['talk_token'] -or $Receipt.PSObject.Properties['talk_key']){
                if(!$State.TalkEnabled -or !$Receipt.PSObject.Properties['talk_token'] -or !$Receipt.PSObject.Properties['talk_key'] -or
                   !(Test-GameplayCombatToken $Receipt.talk_token) -or $Receipt.talk_key -isnot [string] -or
                   $Receipt.talk_key -cnotmatch '\A[a-zA-Z0-9_-]{0,128}\z'){throw 'Invalid dialogue target.'}
                $talk=[int]$Receipt.talk_token
                $live=$false;foreach($a in $actors){if($a.token -eq $talk -and $a.alive){$live=$true;break}}
                if(!$live){throw 'Absent dialogue target.'}
                if($State.ActorNames -and $State.ActorNames.ContainsKey($Receipt.talk_key)){$name=$State.ActorNames[$Receipt.talk_key]}
            }
            # The outfit change is an independent, one-time cleanup receipt.
            # It must still be counted if the preceding actor identity line was lost.
            if($Receipt.PSObject.Properties['outfit']){
                $outfit=$Receipt.outfit
                Assert-GameplayCombatKeys $outfit @('code','charisma','clothed')
                if(!$State.OutfitEnabled -or !(Test-GameplayCombatInteger $outfit.code 0 7666) -or
                   ([string]$outfit.code) -cnotmatch '\A(?:[0-7][0-6]{3}|[0-6]{1,3})\z' -or
                   $outfit.clothed -isnot [bool] -or
                   ($outfit.code -eq 0 -and ($outfit.clothed -or !(Test-GameplayCombatInteger $outfit.charisma 0 0))) -or
                   ($outfit.code -gt 0 -and !(Test-GameplayCombatInteger $outfit.charisma 6 25))){
                    throw 'Invalid native outfit receipt.'
                }
                $State.LastOutfit=$outfit;$State.OutfitChanges++
            }
            # KCD2 writes identity and geometry on separate log lines. Discard
            # orphaned geometry without renewing freshness, publishing a prompt
            # or binding an actor from an older sample. The next complete pair
            # can advance normally. The existing outstanding-sample limit and
            # deadline still bound consecutive losses.
            if($incoming.Enabled -and $null -eq $incoming.Identity){
                $incoming.UnpairedSamples++
                $incoming.LastUnpairedSequence=[long]$Receipt.seq
                return
            }
            $nextActors=$actors.ToArray()
            Bind-GameplayIncomingActors $State $Receipt $nextActors
            if($talk){$State.TalkSamples++}
            $State.TalkToken=$talk;$State.TalkName=$name
            $State.PublishedSequence=[long]$Receipt.seq;$State.LastSampleUtcMs=$Now;$State.SampleTimes[[long]$Receipt.seq]=$Now;$State.Actors=$nextActors
            foreach($key in @($State.SampleTimes.Keys)){if($Now-$State.SampleTimes[$key] -gt 300 -or [long]$key -lt $State.PublishedSequence-4){$State.SampleTimes.Remove($key)}}
            Write-GameplayCombatSnapshot $State $Now
        }
        'burn'{Accept-GameplayCombatBurnReceipt $State $Receipt $Now}
        'hit'{
            # The native setter may already have run. Only the complete ordered
            # receipt retires this hit, even when a secondary is unconfirmed.
            Assert-GameplayMeleeReceipt $State $Receipt
            $State.LastHit=$Receipt|ConvertTo-Json -Depth 5 -Compress|ConvertFrom-Json -Depth 5
            # Only confirmed damage emits hit particles. Ignition also
            # requires a sword and a living recipient. Bit 0 is the primary.
            $State.SwordMask=0;$State.HitMask=0
            if($Receipt.result -ceq 'damaged'){
                $State.HitMask=1
                $sword=$State.PendingHit.weapon -clike 'minecraft:*_sword'
                if($sword -and $Receipt.after -gt 0){$State.SwordMask=1}
                if($Receipt.PSObject.Properties['sweep']){
                    for($i=0;$i -lt $Receipt.sweep.Count;$i++){
                        $child=$Receipt.sweep[$i]
                        if($child.result -cne 'damaged'){continue}
                        $State.HitMask=$State.HitMask -bor (2 -shl $i)
                        if($sword -and $child.after -gt 0){$State.SwordMask=$State.SwordMask -bor (2 -shl $i)}
                    }
                }
            }
            $State.HitAck=[long]$Receipt.seq;$State.PendingHit=$null;$State.HitCount++
            if($Receipt.result -ceq 'damaged'){$State.DamageCount++}elseif($Receipt.result -cne 'no_damage'){$State.RejectedCount++}
            if($Receipt.PSObject.Properties['sweep']){
                foreach($row in $Receipt.sweep){
                    $State.SweepHitCount++
                    if($row.result -ceq 'damaged'){$State.SweepDamageCount++}elseif($row.result -cne 'no_damage'){$State.SweepRejectedCount++}
                }
            }
        }
        'terminal'{
            $State.Terminal=$Receipt;Remove-GameplayCombatTemporary $State
            if(!$State.Stopping -or $Receipt.result -cne 'explicit_stop' -or $Receipt.timers_cancelled -ne $true -or
               $Receipt.lock_policy_restored -isnot [bool] -or !$Receipt.lock_policy_restored){
                $State.Failure='Native combat stopped or lock settings not restored: '+$Receipt.result
            }elseif($State.OutfitEnabled -and $State.PublishedSequence -gt 0 -and
                     (!$Receipt.PSObject.Properties['outfit_restored'] -or $Receipt.outfit_restored -isnot [bool] -or !$Receipt.outfit_restored -or
                      !$Receipt.PSObject.Properties['outfit_changes'] -or !(Test-GameplayCombatInteger $Receipt.outfit_changes $State.OutfitChanges $State.OutfitChanges))){
                $State.Failure='Native outfit cleanup unconfirmed.'
            }
        }
        default{throw 'Unknown combat receipt event.'}
    }
}
function Get-GameplayCombatStopCommand($State){$State.Stopping=$true;Remove-GameplayCombatTemporary $State;Stop-GameplayProjectilesHost $State.Projectiles;Stop-GameplayBlastsHost $State.Blasts;return "MineCome.GameplayCombatEnd('$($State.Identity.Run)')"}
function Get-GameplayCombatHostState($State){
    [pscustomobject]@{Run=$State.Identity.Run;Begin=$State.Begin;Terminal=$State.Terminal;Failure=$State.Failure;Samples=$State.PublishedSequence;Actors=@($State.Actors).Count;Hits=$State.HitCount;Damaged=$State.DamageCount;Rejected=$State.RejectedCount;HitAck=$State.HitAck;LastHit=$State.LastHit;
        CreativeRetaliation=(!$State.NoCreativeRetaliation);GuestCreative=$State.GuestCreative;
        TalkSamples=$State.TalkSamples;
        OutfitEnabled=$State.OutfitEnabled;LastOutfit=$State.LastOutfit;OutfitChanges=$State.OutfitChanges;
        SweepHitCount=$State.SweepHitCount;SweepDamageCount=$State.SweepDamageCount;SweepRejectedCount=$State.SweepRejectedCount;
        BurnAck=$State.BurnAck;BurnPending=[bool]$State.PendingBurn;BurnCount=$State.BurnCount;BurnHitCount=$State.BurnHitCount;
        BurnDamageCount=$State.BurnDamageCount;BurnRejectedCount=$State.BurnRejectedCount;BurnStaleCount=$State.BurnStaleCount;RecentBurns=$State.RecentBurns.ToArray();
        Projectiles=(Get-GameplayProjectilesHostState $State.Projectiles);Blasts=(Get-GameplayBlastsHostState $State.Blasts);Incoming=(Get-GameplayIncomingHostState $State);IncomingDamageImplemented=$State.Incoming.Enabled;TemporaryClean=$State.TemporaryClean;CleanupComplete=(!$State.Failure -and $State.TemporaryClean -and (Get-GameplayIncomingHostState $State).CleanupComplete -and (Get-GameplayProjectilesHostState $State.Projectiles).CleanupComplete -and (Get-GameplayBlastsHostState $State.Blasts).CleanupComplete -and (-not $State.BeginSent -or ($State.Terminal -and $State.Terminal.result -ceq 'explicit_stop' -and $State.Terminal.timers_cancelled -eq $true -and $State.Terminal.lock_policy_restored -is [bool] -and $State.Terminal.lock_policy_restored -eq $true)))}
}
