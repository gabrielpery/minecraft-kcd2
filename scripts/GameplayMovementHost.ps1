#Requires -Version 7.3
# Owned ongoing movement/view worker. The caller starts the exact tools process;
# this helper never starts a game or modifies persistent game settings.
. (Join-Path $PSScriptRoot 'KcdToolsProbeHelpers.ps1')
. (Join-Path $PSScriptRoot 'HudGroundMovement.ps1')
. (Join-Path $PSScriptRoot 'GameplayBlocksHost.ps1')
. (Join-Path $PSScriptRoot 'GameplayTerrainHost.ps1')
. (Join-Path $PSScriptRoot 'GameplayCombatHost.ps1')
. (Join-Path $PSScriptRoot 'GameplayDialogueHost.ps1')
if(-not ('MineCome.Probes.GameplayToolsConnection' -as [type])){
    Add-Type -Path (Join-Path $PSScriptRoot 'GameplayToolsConnection.cs')
}
if(-not ('MineCome.Probes.GameplayCameraTiming' -as [type])){
    Add-Type -TypeDefinition @'
namespace MineCome.Probes {
    // No file access, per-sample allocations or sorting on the worker's hot path.
    public sealed class GameplayCameraTiming {
        // Only a scripted travel check supplies a reader. Keep a single bit
        // per start, never the identity of any other foreground application.
        readonly System.Func<int,bool> foreground;
        readonly int target;
        public GameplayCameraTiming() { }
        public GameplayCameraTiming(int target, System.Func<int,bool> foreground) {
            if(target<=0) throw new System.ArgumentOutOfRangeException(nameof(target));
            this.target=target;
            this.foreground=foreground??throw new System.ArgumentNullException(nameof(foreground));
        }
        bool? TargetForeground() {
            try { return foreground?.Invoke(target); }
            catch (System.Exception) { return null; } // Diagnostics cannot interrupt movement.
        }
        sealed class Histogram {
            readonly int[] bins = new int[4096];
            int count, invalid;
            long maximum;
            public void Add(long ms) {
                if (ms < 0) { invalid++; return; }
                if (ms < bins.Length) bins[ms]++;
                count++;
                maximum = System.Math.Max(ms, maximum);
            }
            long? Percentile(int p) {
                long rank = (count * (long)p + 99) / 100;
                if (rank > 0)
                    for (int i=0; i<bins.Length; i++)
                        if ((rank -= bins[i]) <= 0) return i;
                // Never report a clipped percentile for a multi-second stall.
                return null;
            }
            public object Result() => new {count, invalid, p50=Percentile(50), p95=Percentile(95), max=maximum};
        }
        sealed class Totals {
            readonly Histogram requests=new(), http=new(), aims=new(), paired=new(), views=new(), cadence=new();
            long lastRequest, lastView;
            public void Add(long request, long response, long aim, long view) {
                if (lastRequest != 0) requests.Add(request-lastRequest);
                lastRequest=request;
                http.Add(response-request);
                if (aim != 0) aims.Add(aim-request);
                if (view == 0) return;
                if (aim != 0) paired.Add(view-aim);
                views.Add(view-request);
                if (lastView != 0) cadence.Add(view-lastView);
                lastView=view;
            }
            public object Result() => new {
                request_interval_ms=requests.Result(), request_to_http_ms=http.Result(),
                request_to_aim_ms=aims.Result(), aim_to_view_ms=paired.Result(),
                request_to_view_ms=views.Result(), view_interval_ms=cadence.Result()
            };
        }
        readonly Totals all=new();
        // 128 KiB covers over 81 seconds at 50 Hz for the 54-second courtyard
        // test. All-session histograms keep counting even after this wraps.
        readonly (long request,long response,long aim,long view)[] rows=new (long,long,long,long)[4096];
        int count;
        public void Add(long request, long response, long aim, long view) {
            all.Add(request,response,aim,view);
            rows[count++ % rows.Length]=(request,response,aim,view);
        }
        readonly Histogram validated=new(), prepared=new(), starting=new();
        // Bound cross-clock diagnostics to the first minute of a 48-start
        // test. Only UTC timestamps and the scheduling decision are kept.
        readonly System.Collections.Generic.List<object> starts=new(64);
        // The general camera ring wraps during long walks. Preserve the
        // prior two and next six dispatches around each of the first 64
        // starts, so a long HTTP exchange can be distinguished from a
        // late native timer, a managed pause or a delayed publication.
        // The ring contains only scalars. No receipt or payload survives.
        readonly struct Frame {
            public long seq { get; }
            public long request { get; }
            public long response { get; }
            public long parsed { get; }
            public long ack { get; }
            public long published { get; }
            public double gc_total_ms { get; }
            public long? pose { get; }
            public double? engine_ms { get; }
            public double? camera_x { get; }
            public double? camera_y { get; }
            static double? Numeric(object field) =>
                field is double d && double.IsFinite(d) ? d : field is long i ? i : null;
            public Frame(long n, long q, long r, long p, long a, long v, object reply) {
                seq=n; request=q; response=r; parsed=p; ack=a; published=v;
                gc_total_ms=System.GC.GetTotalPauseDuration().TotalMilliseconds;
                pose=null; engine_ms=null; camera_x=null; camera_y=null;
                if (reply is System.Collections.IDictionary row) {
                    if (row["pose_seq"] is long id) pose=id;
                    engine_ms=1000*Numeric(row["sampled_engine_seconds"]);
                    if (row["camera"] is System.Collections.IDictionary camera) {
                        camera_x=Numeric(camera["x"]); camera_y=Numeric(camera["y"]);
                    }
                }
            }
        }
        readonly System.Collections.Generic.List<Frame> frames=new(64*8);
        Frame earlier,latest;
        int remaining;
        void Keep(Frame f) {
            if(f.seq>0 && frames.Count<64*8 && (frames.Count==0 || f.seq>frames[^1].seq)) frames.Add(f);
        }
        // A long stride can miss several source updates long after the
        // first-step sample. Keep the last 32 gaps, without retaining a
        // payload or allocating on the worker. Durations can overlap.
        readonly record struct Gap(long seq, long previous_seq, long captured, long source_gap_ms,
            long batch_gap_ms, long poll_age_ms, long preparation_ms, double host_gc_ms,
            long longest_http_ms, long longest_camera_ms);
        readonly Gap[] gaps=new Gap[32];
        long lastSeq, lastCapture, lastBatch, worstHttp, worstCamera;
        double lastPause;
        int gapCount;
        Gap[] Gaps() {
            int n=System.Math.Min(gapCount,gaps.Length);
            Gap[] recent=new Gap[n];
            for(int i=0; i<n; i++) recent[i]=gaps[(gapCount-n+i)%gaps.Length];
            return recent;
        }
        public void Observe(long seq,long request,long response,long parsed,long ack,long aim,long view,object receipt) {
            Add(request,response,aim,view);
            worstHttp=System.Math.Max(worstHttp,response-request);
            worstCamera=System.Math.Max(worstCamera,view-request);
            if(starts.Count>=64 && remaining==0)return;
            earlier=latest;
            latest=new Frame(seq,request,response,parsed,ack,view,receipt);
            if(remaining>0){Keep(latest);remaining--;}
        }
        long stillSince;
        double lastX, lastY;
        bool havePosition;
        // Timestamp real server observations, not duplicate polling passes.
        // Keep these separate from the time spent in KCD and camera readback.
        public void AddPose(long captured,long read,long batch,double x,double y,bool paired=false,
                           long seq=0,long poll=0,long view=0,object window=null) {
            validated.Add(read-captured);
            prepared.Add(batch-captured);
            double pause=System.GC.GetTotalPauseDuration().TotalMilliseconds;
            // The two KCD horizontal axes. Label just the first displacement
            // after at least 100 ms stationary, including any new direction.
            double dx=x-lastX, dy=y-lastY;
            if (havePosition && dx*dx+dy*dy>0.000025) {
                if(lastSeq>0 && seq>lastSeq && batch-lastBatch>=70 && captured>=lastCapture && poll>0)
                    gaps[gapCount++ % gaps.Length]=new Gap(seq,lastSeq,captured,captured-lastCapture,
                        batch-lastBatch,poll-captured,batch-poll,pause-lastPause,worstHttp,worstCamera);
                if (stillSince!=0 && captured-stillSince>=100) {
                    starting.Add(batch-captured);
                    if (starts.Count<64) {
                        starts.Add(new {captured,poll,read,batch,paired,seq,previous_seq=lastSeq,view=paired?view:0,target_foreground=TargetForeground(),window});
                        Keep(earlier);Keep(latest);remaining=6;
                    }
                }
                stillSince=0;
            } else if (stillSince==0) stillSince=captured;
            lastSeq=seq; lastCapture=captured; lastBatch=batch;
            lastPause=pause;
            worstHttp=worstCamera=0;
            havePosition=true;
            lastX=x; lastY=y;
        }
        public object Pose() => new {
            capture_to_validated_ms=validated.Result(), capture_to_batch_ms=prepared.Result(),
            first_step_to_batch_ms=starting.Result(), first_steps=starts.ToArray(),
            start_views=frames.ToArray(), delayed_steps=Gaps(), delayed_count=gapCount
        };
        public object Run() => all.Result();
        public object Walk(long start, long end) {
            int first=System.Math.Max(0,count-rows.Length);
            if (count==0 || start>=end || rows[first % rows.Length].request>start ||
                rows[(count-1) % rows.Length].request<end) return null;
            var totals=new Totals();
            // Group by dispatch UTC. Both ends of an interval must belong to
            // this walk, so the first request and view have no prior interval.
            for (int i=first; i<count; i++) {
                var r=rows[i % rows.Length];
                if (r.request>=start && r.request<=end) totals.Add(r.request,r.response,r.aim,r.view);
            }
            return new {started_utc_ms=start,ended_utc_ms=end,timing=totals.Result()};
        }
    }
}
'@
}

function Get-GameplayMovementBounds($Patch){
    $data=Get-Content -LiteralPath $Patch.Path -Raw|ConvertFrom-Json -Depth 16
    $tiles=if($data.PSObject.Properties['tiles']){@($data.tiles|ForEach-Object {$_.json|ConvertFrom-Json -Depth 12})}else{@($data)}
    $points=@($tiles|ForEach-Object {$_.points}|Where-Object {$_.valid -eq $true})
    if($points.Count -lt 4){throw 'Captured gameplay ground has insufficient valid points.'}
    [pscustomobject]@{MinX=($points.x|Measure-Object -Minimum).Minimum+.31;MaxX=($points.x|Measure-Object -Maximum).Maximum-.31;
        MinY=($points.y|Measure-Object -Minimum).Minimum+.31;MaxY=($points.y|Measure-Object -Maximum).Maximum-.31;
        MinZ=($points.z|Measure-Object -Minimum).Minimum-.5;MaxZ=($points.z|Measure-Object -Maximum).Maximum+2.5}
}
function Test-GameplayHostNumber($Value){$Value -is [ValueType] -and $Value -isnot [bool] -and [double]::IsFinite([double]$Value)}
function ConvertTo-GameplayMovementRequests([string]$Run,[string[]]$Bodies){
    [MineCome.Probes.GameplayToolsRequest]::Plan($Run,$Bodies)
}
function Test-GameplayPublicationRetry([Exception]$PublicationException){
    $cause=$PublicationException.GetBaseException();$code=$cause.HResult -band 0xffff
    # ReplaceFileW's 1175 leaves both file names intact. Do NOT retry 1176/1177:
    # those failures may already have moved/deleted the destination.
    # https://learn.microsoft.com/en-us/windows/win32/api/winbase/nf-winbase-replacefilew
    return (($cause -is [IO.IOException] -or $cause -is [UnauthorizedAccessException]) -and $code -in @(5,32,33,1175))
}
function Publish-GameplayMovementView([string]$Temporary,[string]$Destination,[ValidateRange(1,100)][int]$RetryMilliseconds=100){
    # Windows can briefly deny replacement while another process opens the old
    # snapshot. Retry only sharing/access conflicts, using the original bytes
    # and capture UTC. This worker never renews a stale camera observation.
    $watch=[Diagnostics.Stopwatch]::StartNew()
    $conflicts=0
    while($true){
        try{
            # Both paths are siblings in this run's owned directory. Rename
            # over the old snapshot in one operation, without ReplaceFile's
            # metadata merge or an existence check racing with the readers.
            [IO.File]::Move($Temporary,$Destination,$true)
            return
        }catch{
            $cause=$_.Exception.GetBaseException();$code=$cause.HResult -band 0xffff
            if(-not (Test-GameplayPublicationRetry $_.Exception) -or $watch.ElapsedMilliseconds -ge $RetryMilliseconds){
                throw [IO.IOException]::new("Gameplay snapshot publication failed for '$Destination' (Win32 $code, $($watch.ElapsedMilliseconds) ms): $($cause.Message)",$cause)
            }
            # Don't repeatedly land on the reader's 5 ms sampling period.
            # Vary the delay from 1 to 4 ms without extending the lease.
            $delay=1+($conflicts % 4)
            $conflicts++
            [Threading.Thread]::Sleep([int][Math]::Max(0,[Math]::Min($delay,$RetryMilliseconds-$watch.ElapsedMilliseconds)))
        }
    }
}
function Read-GameplayAimSnapshot([string]$Path,[ValidateRange(1,100)][int]$RetryMilliseconds=35,[string]$LiveRun=''){
    # Live test observers open a read-only view. No input events or
    # notifications are consumed. File sessions use the original parser.
    if($LiveRun -and ![IO.File]::Exists($Path)){
        try{return [MineCome.Probes.GameplayExchange]::InspectAim($LiveRun) | ConvertFrom-Json -Depth 6}
        catch [IO.FileNotFoundException]{} # No live mapping in file mode.
    }
    # The writer renames a completed sibling over the old snapshot. Pin one
    # generation for the whole read while still allowing the rename on Windows.
    $watch=[Diagnostics.Stopwatch]::StartNew()
    while($true){
        try{
            $file=[IO.File]::Open($Path,[IO.FileMode]::Open,[IO.FileAccess]::Read,([IO.FileShare]::ReadWrite -bor [IO.FileShare]::Delete))
            break
        }catch{
            $cause=$_.Exception.GetBaseException()
            # A concurrent rename can also briefly return FILE_NOT_FOUND.
            # Retry opening the path only, within the same bounded budget.
            if(($cause.HResult -band 0xffff) -notin @(2,5,32,33) -or
               $watch.ElapsedMilliseconds -ge $RetryMilliseconds){throw}
            [Threading.Thread]::Sleep(1)
        }
    }
    try{
        if($file.Length -lt 2 -or $file.Length -gt 8192){throw 'Gameplay aim exceeds its byte bound.'}
        $bytes=[byte[]]::new([int]$file.Length)
        $file.ReadExactly($bytes)
        if($file.ReadByte() -ne -1){throw 'Gameplay aim changed size.'}
    }finally{$file.Dispose()}
    # Parsing and freshness checks happen after the handle closes. Never
    # substitute an earlier result or change the publisher's own timestamp.
    return [Text.UTF8Encoding]::new($false,$true).GetString($bytes) | ConvertFrom-Json -Depth 6
}
if(-not ('MineCome.Probes.GameplayExchange' -as [type])){
    Add-Type -Path (Join-Path $PSScriptRoot 'GameplayExchange.cs')
}
if(-not ('MineCome.Probes.GameplayPoseFields' -as [type])){
    Add-Type -Path (Join-Path $PSScriptRoot 'GameplayBridgeFiles.cs')
}
function Read-GameplayMovementPose([string]$Path,$Identity,$Bounds,[long]$LastSequence,[double]$LastSource,[long]$Now,[bool]$WorldBlocks=$false,[bool]$Flight=$false,$LastValidated=$null,$Exchange=$null){
    try{
        $maximum=if($WorldBlocks){20480}else{4096}
        $prior=if($LastValidated){$LastValidated['Json']}
        if($Exchange){
            $json=$Exchange.ReadPose()
            if($null -eq $json){return}
        }else{$json=[MineCome.Probes.GameplayPoseFields]::Snapshot($Path,$maximum,$prior)}
        # The camera usually polls faster than the 20 Hz pose producer.
        # Only skip an exact repeat of the last validated AND sent pose.
        # The worker owns this memo for one immutable identity/bounds pair.
        # Never reuse a position or renew its lease from this path.
        if($LastValidated -and $LastSequence -gt 0 -and $LastValidated['Sequence'] -eq $LastSequence -and
           $LastValidated['Utc'] -le $Now+50 -and [string]::Equals($prior,$json,[StringComparison]::Ordinal)){
            $LastValidated['Skipped']++
            return $null
        }
        $p=[MineCome.Probes.GameplayPoseFields]::Read($json,$Identity,$Bounds,$LastSequence,$LastSource,$Now,$WorldBlocks,$Flight,$LastValidated)
    }catch [IO.IOException]{if(($_.Exception.HResult -band 0xffff) -in @(2,3,32,33,303)){return $null};throw}
    if($null -eq $p){return $null}
    if($LastValidated){
        $LastValidated['Sequence']=$p.seq
        $LastValidated['Utc']=$p.utc_ms
        $LastValidated['Json']=$json
    }
    return $p
}
function ConvertTo-GameplayMovementPoseCommand([string]$Run,$Pose,[bool]$WorldBlocks=$false,[bool]$SoloStart=$false){
    # Positional optional arguments retain the existing lifecycle contract.
    # Missing legacy fields keep the standing eye/native camera behavior.
    $culture=[Globalization.CultureInfo]::InvariantCulture
    $view='nil,nil'
    if($WorldBlocks){$view="$($Pose.perspective_request),$($Pose.camera_collision.generation)"}
    $life='nil,nil,nil,nil,nil'
    if($Pose.PSObject.Properties['lifecycle']){
        $from='nil,nil,nil'
        if($Pose.lifecycle -cin 'respawn','arrive'){
            $p=$Pose.respawn_from
            $from=[string]::Format($culture,'{0:R},{1:R},{2:R}',[double]$p.x,[double]$p.y,[double]$p.z)
        }
        $life="'$($Pose.lifecycle)',$($Pose.respawn_epoch),$from"
    }
    $eye=if($Pose.PSObject.Properties['eyeHeight']){([double]$Pose.eyeHeight).ToString('R',$culture)}else{'nil'}
    $glide=if($Pose.PSObject.Properties['gliding']){([string]$Pose.gliding).ToLowerInvariant()}else{'nil'}
    $tail=if($WorldBlocks -and $Pose.PSObject.Properties['falling'] -and $Pose.falling){',true'}else{''}
    $cart=$Pose.PSObject.Properties['minecart']
    $horse=$Pose.PSObject.Properties['horse']
    $boat=$Pose.PSObject.Properties['boat']
    $spin=$Pose.PSObject.Properties['riptide']
    $rise=$Pose.PSObject.Properties['terrain_rise']
    if($spin -or $cart -or $horse -or $boat -or $rise){
        $flags=@($spin,$cart,$horse,$boat,$rise) -ne $null
        $flag=$flags[0]
        if(!$WorldBlocks -or $SoloStart -or $flags.Count -ne 1 -or
           $flag.Value -isnot [bool] -or !$flag.Value -or
           $Pose.PSObject.Properties['lifecycle'] -or $Pose.PSObject.Properties['falling'] -or $Pose.PSObject.Properties['grounded_start'] -or
           !$Pose.PSObject.Properties['gliding'] -or $Pose.gliding -isnot [bool] -or $Pose.gliding -or
           !$Pose.PSObject.Properties['eyeHeight'] -or !(Test-GameplayHostNumber $Pose.eyeHeight) -or
           $Pose.eyeHeight -lt .35 -or $Pose.eyeHeight -gt 1.7){throw "Incompatible $($flag.Name) pose."}
        # falling, solo_start, riptide, minecart, horse, boat, terrain_rise. Omit absent trailing arguments.
        $tail=if($rise){',nil,nil,nil,nil,nil,nil,true'}elseif($boat){',nil,nil,nil,nil,nil,true'}elseif($horse){',nil,nil,nil,nil,true'}elseif($cart){',nil,nil,nil,true'}else{',nil,nil,true'}
    }elseif($SoloStart){
        if(!$WorldBlocks -or !$Pose.PSObject.Properties['grounded_start'] -or $Pose.grounded_start -isnot [bool] -or
           !$Pose.grounded_start -or $tail){throw 'Solo start requires an admitted grounded first step.'}
        $tail=",nil,$([long]$Pose.seq)"
    }
    $p=$Pose.position
    return [string]::Format($culture,"MineCome.GameplayMovementPose('$Run',$($Pose.seq),{0:R},{1:R},{2:R},{3:R},$view,$life,$eye,$glide$tail)",
        [object[]]@([double]$Pose.source_ms,[double]$p.x,[double]$p.y,[double]$p.z))
}
function New-GameplayRespawnHostState {
    return [pscustomobject]@{Epoch=0L;Phase='alive';From=$null;Target=$null;FirstSequence=0L;LastSequence=0L;StartedUtc=0L;Acked=$false;PendingSequences=[Collections.Generic.HashSet[long]]::new()}
}
function Test-GameplayRespawnPoint($A,$B){
    foreach($axis in @('x','y','z')){if($null -eq $A -or $null -eq $B -or -not(Test-GameplayHostNumber $A.$axis) -or -not(Test-GameplayHostNumber $B.$axis) -or [double]$A.$axis -ne [double]$B.$axis){return $false}}
    return $true
}
function Test-GameplayRespawnNativePoint($Observed,$Requested){
    # KCD's Lua/native vector handoff rounds to float32. Accept only the exact
    # requested number or its exact float representation, never a distance
    # tolerance that could acknowledge another requested target.
    if($Observed -isnot [pscustomobject] -or @($Observed.PSObject.Properties).Count -ne 3){return $false}
    foreach($axis in @('x','y','z')){
        if($null -eq $Observed -or $null -eq $Requested -or -not(Test-GameplayHostNumber $Observed.$axis) -or -not(Test-GameplayHostNumber $Requested.$axis) -or
           ([double]$Observed.$axis -ne [double]$Requested.$axis -and [double]$Observed.$axis -ne [double][single]$Requested.$axis)){return $false}
    }
    return $true
}
function Get-GameplayRespawnCoverage($Patch){
    $data=Get-Content -LiteralPath $Patch.Path -Raw|ConvertFrom-Json -Depth 16
    $tiles=if($data.PSObject.Properties['tiles']){@($data.tiles|ForEach-Object {$_.json|ConvertFrom-Json -Depth 12})}else{@($data)}
    foreach($tile in $tiles){
        $n=[int]$tile.grid_size;$step=[double]$tile.spacing
        if($n -lt 2 -or $n -gt 129 -or $step -le 0 -or $step -gt 4 -or @($tile.points).Count -ne $n*$n){throw 'Respawn capture grid differs.'}
        $valid=[Collections.Generic.HashSet[string]]::new([StringComparer]::Ordinal);$x=[double]$tile.points[0].x;$y=[double]$tile.points[0].y
        for($row=0;$row -lt $n-1;$row++){for($col=0;$col -lt $n-1;$col++){
            $complete=$true
            foreach($dy in @(0,1)){foreach($dx in @(0,1)){
                $p=$tile.points[($row+$dy)*$n+$col+$dx]
                if($p.valid -isnot [bool] -or -not $p.valid -or -not(Test-GameplayHostNumber $p.x) -or -not(Test-GameplayHostNumber $p.y) -or -not(Test-GameplayHostNumber $p.z) -or -not(Test-GameplayTerrainCoordinate $p.x ($x+($col+$dx)*$step)) -or -not(Test-GameplayTerrainCoordinate $p.y ($y+($row+$dy)*$step))){$complete=$false}
            }}
            if($complete){[void]$valid.Add("$col,$row")}
        }}
        [pscustomobject]@{X=$x;Y=$y;Step=$step;Size=$n-1;Valid=$valid}
    }
}
function Test-GameplayRespawnCoverage($Coverage,$Position){
    # Conservative non-streaming path: the complete player footprint must fit
    # one captured grid and every touched cell must have four captured corners.
    # Explore uses its durable acknowledged tile coverage check instead.
    foreach($tile in $Coverage){
        $x0=($Position.x-.31-$tile.X)/$tile.Step;$x1=($Position.x+.31-$tile.X)/$tile.Step
        $y0=($Position.y-.31-$tile.Y)/$tile.Step;$y1=($Position.y+.31-$tile.Y)/$tile.Step
        if($x0 -lt 0 -or $y0 -lt 0 -or $x1 -gt $tile.Size -or $y1 -gt $tile.Size){continue}
        $covered=$true
        for($row=[int][Math]::Floor($y0);$row -lt [Math]::Ceiling($y1);$row++){for($col=[int][Math]::Floor($x0);$col -lt [Math]::Ceiling($x1);$col++){if(-not $tile.Valid.Contains("$col,$row")){$covered=$false}}}
        if($covered){return $true}
    }
    return $false
}
function Update-GameplayRespawnHostPose($State,$Pose,[long]$Now){
    $phase=if($Pose.PSObject.Properties['lifecycle']){[string]$Pose.lifecycle}else{'alive'}
    if($phase -ceq 'alive'){
        if($State.Phase -cne 'alive' -and ($State.Phase -cnotin 'respawn','arrive' -or -not $State.Acked)){throw 'Gameplay resumed before acknowledged relocation.'}
        $State.Phase='alive';return
    }
    # Death and living command travel share one epoch counter, but only
    # the matching second phase may relocate a frozen, acknowledged player.
    if($Pose.seq -le $State.LastSequence){throw 'Gameplay lifecycle sequence replayed.'}
    $epoch=[long]$Pose.respawn_epoch
    if($phase -cin 'dead','depart' -and ($State.Phase -ceq 'alive' -or ($State.Phase -cin 'respawn','arrive' -and $State.Acked))){
        if($epoch -le $State.Epoch){throw 'Gameplay lifecycle epoch replayed.'}
        $State.Epoch=$epoch;$State.Phase=$phase;$State.From=$Pose.position.PSObject.Copy();$State.Target=$State.From;$State.FirstSequence=[long]$Pose.seq;$State.StartedUtc=$Now;$State.Acked=$false
    }elseif($epoch -ne $State.Epoch){throw 'Gameplay lifecycle epoch differs.'}
    elseif(($phase -ceq 'respawn' -and $State.Phase -ceq 'dead') -or ($phase -ceq 'arrive' -and $State.Phase -ceq 'depart')){
        if(-not $State.Acked -or -not(Test-GameplayRespawnPoint $Pose.respawn_from $State.From)){throw 'Gameplay relocation lacks an acknowledged frozen origin.'}
        $State.Phase=$phase;$State.Target=$Pose.position.PSObject.Copy();$State.FirstSequence=[long]$Pose.seq;$State.StartedUtc=$Now;$State.Acked=$false
    }elseif($phase -cne $State.Phase -or -not(Test-GameplayRespawnPoint $Pose.position $State.Target) -or ($phase -cin 'respawn','arrive' -and -not(Test-GameplayRespawnPoint $Pose.respawn_from $State.From))){throw 'Gameplay lifecycle target changed or replayed.'}
    if($State.Phase -cin 'respawn','arrive' -and -not $State.Acked -and $Now-$State.StartedUtc -gt 2000){throw 'Gameplay relocation acknowledgement expired.'}
    $State.LastSequence=[long]$Pose.seq
    # The producer coalesces poses. A receipt in a sequence gap is never
    # evidence that this host actually dispatched the pose.
    if(-not $State.Acked){[void]$State.PendingSequences.Add($State.LastSequence)}
}
function Accept-GameplayRespawnReceipt($State,$Receipt,$Identity,[long]$Now){
    if($State.Phase -ceq 'alive' -or $State.Acked -or -not(Test-GameplayHostNumber $Receipt.schema) -or $Receipt.schema -ne 1 -or
       $Receipt.run -isnot [string] -or !$Receipt.run.Equals($Identity.Run) -or $Receipt.event -isnot [string] -or !$Receipt.event.Equals('lifecycle') -or $Receipt.result -isnot [string] -or !$Receipt.result.Equals('applied') -or $Receipt.active -isnot [bool] -or -not $Receipt.active -or
       $Receipt.lifecycle -isnot [string] -or !$Receipt.lifecycle.Equals($State.Phase) -or -not(Test-GameplayHostNumber $Receipt.respawn_epoch) -or $Receipt.respawn_epoch -ne $State.Epoch -or -not(Test-GameplayHostNumber $Receipt.seq) -or $Receipt.seq -lt $State.FirstSequence -or $Receipt.seq -gt $State.LastSequence -or $Receipt.seq -ne [Math]::Floor($Receipt.seq) -or -not $State.PendingSequences.Contains([long]$Receipt.seq) -or
       -not(Test-GameplayHostNumber $Receipt.applied_seq) -or $Receipt.applied_seq -ne $Receipt.seq -or -not(Test-GameplayHostNumber $Receipt.pose_seq) -or $Receipt.pose_seq -ne $Receipt.seq -or
       -not(Test-GameplayRespawnNativePoint $Receipt.from $State.From) -or -not(Test-GameplayRespawnNativePoint $Receipt.target $State.Target) -or ($State.Phase -cin 'respawn','arrive' -and $Now-$State.StartedUtc -gt 2000)){throw 'Native gameplay lifecycle acknowledgement differs or replayed.'}
    if(-not(Test-GameplayRespawnNativePoint $Receipt.player $State.Target)){throw 'Native relocation position was not verified.'}
    $State.PendingSequences.Clear()
    $State.Acked=$true
    return [ordered]@{schema=1;kind='minecome_gameplay_respawn_ack_v1';run=$Identity.Run;world_id=$Identity.WorldId;target_pid=$Identity.Pid;target_start_filetime=$Identity.Start;patch_run=$Identity.PatchRun;patch_sha256=$Identity.PatchHash;lifecycle=$State.Phase;respawn_epoch=$State.Epoch;from=$State.From;target=$State.Target;utc_ms=$Now}
}
function New-GameplayViewChannel([string]$ViewFile,[string]$Root,[string]$Run){
    # Only the new, run-owned Play evidence directory is a Lua write target.
    # Longer or non-ASCII install paths keep the existing game-log channel.
    $dir=(Split-Path -Parent $ViewFile).Replace('\','/')
    if($Run -cnotmatch '^[0-9a-f]{32}$' -or $dir.Length -gt 215 -or
       $dir -cnotmatch ("^[A-Za-z]:/[A-Za-z0-9_./ ()-]+/runtime/evidence/gameplay-kcd-[0-9]{8}-[0-9]{6}-$Run$")){return}
    $layout=Resolve-HudMovementEvidencePath (Join-Path $dir 'camera-layout.xml') $Root
    $reply=Resolve-HudMovementEvidencePath (Join-Path $dir 'camera-reply.xml') $Root
    if(Test-Path -LiteralPath $reply){throw 'Gameplay camera reply already exists.'}
    $stream=[IO.File]::Open($layout,[IO.FileMode]::CreateNew,[IO.FileAccess]::Write,[IO.FileShare]::None)
    try{$stream.Write([Text.Encoding]::ASCII.GetBytes('<Definition root="Data"><Property name="sample" type="string"/></Definition>'))}
    finally{$stream.Dispose()}
    return $dir
}
function Read-GameplayViewReply([string]$File,[string]$Run,[long]$Sequence){
    [MineCome.Probes.GameplayCameraReply]::ReadCurrent($File,$Run,$Sequence)
}
# After an HTTP cancellation a current direct XML receipt can prove that a
# lone view, or a single ordinary pose followed by that view, reached Lua.
# A delayed worker can discard an already confirmed ordinary stride only.
# Never infer a mount, glide, first step or transition across the gap.
function Test-GameplayContinuousPose($Pose){
    if(!$Pose -or ($Pose.PSObject.Properties['gliding'] -and $Pose.gliding)){return $false}
    foreach($name in 'lifecycle','riptide','minecart','horse','boat','falling','grounded_start','terrain_rise'){
        if($Pose.PSObject.Properties[$name]){return $false}
    }
    return $true
}
# Both poses have passed the same world, terrain and geometry checks.
# Only a literal repeat of an already dispatched ordinary stance may
# yield to the next committed packet. It cannot move, mount or look.
function Test-GameplayRestRepeat($Prior,$Current){
    if(!(Test-GameplayContinuousPose $Prior) -or !(Test-GameplayContinuousPose $Current)){return $false}
    return $Current.seq -eq $Prior.seq+1 -and $Current.source_ms -gt $Prior.source_ms -and
        $Current.source_ms-$Prior.source_ms -le 65 -and $Current.perspective_request -eq 0 -and
        $Prior.perspective_request -eq 0 -and $Prior.eyeHeight -eq $Current.eyeHeight -and
        [Math]::Abs($Current.eyeHeight-1.62) -lt .0001 -and
        $Current.position.x -eq $Prior.position.x -and $Current.position.y -eq $Prior.position.y -and
        $Current.position.z -eq $Prior.position.z -and
        $Current.camera_collision.generation -eq $Prior.camera_collision.generation
}
# Never acknowledge an unrelated action or publish a timed-out camera frame.
function Test-GameplayTimeoutReceipt([string]$File,[string]$Run,[long]$ViewSequence,[long]$PoseSequence,
    [string[]]$Bodies,$Pose,[long]$RequestedUtc,[long]$ObservedUtc){
    if($ViewSequence -lt 2 -or $Run -cnotmatch '^[a-f0-9]{32}$' -or $ObservedUtc -lt $RequestedUtc -or
        $ObservedUtc-$RequestedUtc -gt 250 -or $Bodies.Count -notin @(1,2)){return $false}
    $sample="MineCome.GameplayMovementSample('$Run',$ViewSequence,true)"
    if($Bodies[-1] -cne "MineCome.GameplayMovementCheck('$Run',$sample)"){return $false}
    if($Bodies.Count -eq 2){
        if(!$Pose -or $Pose.PSObject.Properties['lifecycle'] -or $Pose.PSObject.Properties['riptide'] -or
           $Pose.PSObject.Properties['minecart'] -or $Pose.PSObject.Properties['horse'] -or $Pose.PSObject.Properties['boat'] -or
           $Pose.seq -le $PoseSequence -or
           $ObservedUtc-$Pose.utc_ms -gt 250 -or $Pose.utc_ms -gt $ObservedUtc+50){return $false}
        $call=ConvertTo-GameplayMovementPoseCommand $Run $Pose $true
        if($Bodies[0] -cne "MineCome.GameplayMovementCheck('$Run',$call)"){return $false}
        $PoseSequence=$Pose.seq
    }
    if($PoseSequence -le 0){return $false}
    $r=Read-GameplayViewReply $File $Run $ViewSequence
    return ($r -and $r.result -is [string] -and $r.result -ceq 'sampled' -and $r.active -is [bool] -and $r.active -and
        $r.camera_basis_valid -is [bool] -and $r.camera_basis_valid -and
        (Test-GameplayHostNumber $r.pose_seq) -and $r.pose_seq -eq $PoseSequence -and
        (Test-GameplayHostNumber $r.applied_seq) -and $r.applied_seq -ge 0 -and
        $r.applied_seq -le $PoseSequence -and $r.applied_seq -eq [math]::Floor($r.applied_seq) -and
        (Test-GameplayHostNumber $r.perspective) -and $r.perspective -in @(0,1,2) -and
        (Test-GameplayHostNumber $r.fov) -and $r.fov -gt .05 -and $r.fov -lt ([math]::PI-.05))
}
function Wait-GameplayMovementTick([Threading.WaitHandle]$Cancellation,[int]$Milliseconds){
    # The loop rechecks cancellation before any further dispatch. Startup
    # and cleanup use their own waits even when cancellation is signalled.
    $null=$Cancellation.WaitOne($Milliseconds)
}
function New-GameplayCameraTiming([int]$MeasureTarget=0){
    if(!$MeasureTarget){return [MineCome.Probes.GameplayCameraTiming]::new()}
    . (Join-Path $PSScriptRoot 'HudWorldClicks.ps1')
    Initialize-MineComeHudWorldNative
    $read=[MineCome.HudWorld.Native].GetMethod('Foreground').CreateDelegate([Func[int,bool]])
    return [MineCome.Probes.GameplayCameraTiming]::new($MeasureTarget,$read)
}

function Get-GameplayMovementWorker {
    return {
        param($Context,$Identity,$Bounds,[string]$PoseFile,[string]$ViewFile,[long]$ExpiresUtcMs,[long]$LogOffset,$Shared,$Token,[string]$ProjectRoot,$BlocksState,$TerrainState,[bool]$Flight=$false,[bool]$WorldBlocks=$false,$CombatState=$null,[bool]$HideNativeVitals=$false,$Exchange=$null)
        $ErrorActionPreference='Stop';Set-StrictMode -Version Latest
        . (Join-Path $ProjectRoot 'scripts/GameplayMovementHost.ps1')
        $run=$Identity.Run;$stopwatch=[Diagnostics.Stopwatch]::StartNew();$limit=$ExpiresUtcMs-[DateTimeOffset]::UtcNow.ToUnixTimeMilliseconds()
        # Worker-local state shared by nested Send and Receipts. Keep cursor
        # and clock changes synchronous without invoking Set-Variable for
        # every field, poll and camera dispatch.
        $cursor=@{Position=$LogOffset;LastLength=$LogOffset}
        $log=$null;$begin=$null;$terminal=$null;$latestView=$null
        $hud=@{Begin=$null;Terminal=$null};$hudStarted=$false
        $dialogue=$null;$pauseViews=$false
        $recentPoses=[Collections.Generic.Queue[object]]::new(12)
        $lastMount=$null
        $sequence=0L;$source=-1.0;$viewSequence=0L;$views=0L;$poses=0L;$lastPoseUtc=0L;$lastPoseAt=0.0;$failure=$null;$started=$false;$stage='starting'
        $wire=@{RequestCount=0L;MaxRequestPathLength=0;LastDispatch=$null;RequestedUtc=$null;DispatchCancelled=$false;RecheckInput=$false;LastFlightRecheck=0L
                RequirePoseAfter=0L;HttpEndUtc=0L;LastViewAt=-1000.0;ViewHttpCompletedUtc=0L;ViewHttpElapsedMs=0.0;Timing=$null}
        $viewTiming=[ordered]@{Count=0L;MaxDispatchMs=0.0;MaxAckAgeMs=0L;MaxPublicationMs=0L;Samples=[Collections.Generic.Queue[object]]::new()}
        $viewTiming.LastSkippedView=0L;$viewTiming.LastSkippedAgeMs=0L;$viewTiming.SkippedAfterTimeout=0L
        $viewTiming.LastTimeout=$null
        $viewTiming.DirectReplies=0L;$viewTiming.LogReplies=0L;$viewTiming.PreparedReplies=0L
        $viewTiming.DiscardedAttach=$null
        $viewTiming.AdvancedStepViews=0L;$viewTiming.PosesWithView=0L;$viewTiming.PosesJustBeforeView=0L;$viewTiming.UnpairedPoseRequests=0L;$viewTiming.ViewsDuringPose=0L
        $viewTiming.UnpairedProjectileRequests=0L;$viewTiming.SplitVolleyRequests=0L;$viewTiming.LateProjectileRequests=0L
        $viewTiming.AdvancedTurnViews=0L;$viewTiming.AdvancedFollowViews=0L;$viewTiming.JoinedWalkViews=0L
        $viewTiming.JoinedAfterReply=0L;$viewTiming.IdleFrameWaits=0L
        $viewTiming.ReplacedRestViews=0L
        $measureStarts=$WorldBlocks -and $Identity.PSObject.Properties['MeasureStartFocus'] -and $Identity.MeasureStartFocus
        $departureWindow=$null
        $cameraTiming=if($WorldBlocks){
            if($measureStarts){
                New-GameplayCameraTiming -MeasureTarget $Identity.Pid
            }else{[MineCome.Probes.GameplayCameraTiming]::new()}
        }
        $directFile=if($WorldBlocks -and $Identity.PSObject.Properties['CameraDirectory'] -and $Identity.CameraDirectory){
            Join-Path $Identity.CameraDirectory 'camera-reply.xml'
        }else{$null}
        $directCombat=$directFile -and $null -ne $CombatState
        if($directCombat){
            $projectileFile=Join-Path $Identity.CameraDirectory 'projectile-reply.xml'
            $blastFile=Join-Path $Identity.CameraDirectory 'blast-reply.xml'
        }
        $pendingViewRequest=$null;$acceptedBeforePose=$false
        $cameraConnection=[MineCome.Probes.GameplayToolsConnection]::new()
        $lastValidated=@{Skipped=0L}
        # Layered captures can consume a new camera between 20 Hz game ticks.
        # Keep a single outstanding sample, with a bounded 50 Hz request rate.
        $viewInterval=if($WorldBlocks){20}else{40}
        $directCamera=if($WorldBlocks -and $directFile){
            [MineCome.Probes.GameplayCameraReply+DirectCamera]::new($run,$Identity.WorldId,$Identity.PatchRun,$Identity.PatchHash,$Identity.Pid,$Identity.Start)
        }
        $stepCadence=if($Exchange -and $directFile){[MineCome.Probes.GameplayStepCadence]::new()}
        $cameraGeometry=$null;$cameraGeometryNext=1;$cameraGeometryChunks=0
        $cancelWait=$Token.WaitHandle
        $poseSignal=$null
        $temp=$ViewFile+'.'+$run+'.tmp'
        $aimFile=Join-Path (Split-Path -Parent $ViewFile) 'gameplay-aim.json';$aimTemp=$aimFile+'.'+$run+'.tmp'
        # Only one camera request may own staging files. Open exclusive, private
        # siblings while the game thread is servicing a proven direct channel.
        # No data or timestamp is published before the response passes checks.
        $staged=@{Aim=$null;View=$null;Signal=$null;Prepared=$null}
        function Clear-CameraStaging {
            $staged.Prepared=$null
            foreach($key in @('Aim','View')){
                $stream=$staged[$key]
                if($stream){
                    $staged[$key]=$null
                    $stream.Dispose()
                    [IO.File]::Delete($stream.Name)
                }
            }
        }
        function Start-CameraStaging($ResponseTask){
            if($staged.Aim -or $staged.View){throw 'Overlapping camera publications.'}
            if(!$Exchange){
                $staged.Aim=[IO.File]::Open($aimTemp,[IO.FileMode]::CreateNew,[IO.FileAccess]::Write,[IO.FileShare]::None)
                $staged.View=[IO.File]::Open($temp,[IO.FileMode]::CreateNew,[IO.FileAccess]::Write,[IO.FileShare]::None)
            }
            # SaveXML often finishes several milliseconds before HTTP. Use
            # that time for parsing, encoding and private writes. Missed notifications,
            # partial writes and stale sequences take the normal read path.
            if($staged.Signal -and $staged.Signal.Arrived($ResponseTask) -and !$Token.IsCancellationRequested){
                try{
                    $earlyAt=$stopwatch.Elapsed.TotalMilliseconds
                    $early=Read-GameplayViewReply $directFile $run $viewSequence
                    if($early){
                        $draft=@{Sequence=$viewSequence;RequestedUtcMs=$wire.RequestedUtc;Receipt=$early
                            ParsedUtcMs=[DateTimeOffset]::UtcNow.ToUnixTimeMilliseconds()
                            ParseMs=$stopwatch.Elapsed.TotalMilliseconds-$earlyAt}
                        # Both handles remain exclusive. A failed response,
                        # rejection or expired sample must never rename either.
                        # Keep both private until HTTP and log acceptance.
                        $pair=$directCamera.Pack($early,$viewSequence,$wire.RequestedUtc)
                        if($Exchange){
                            $draft.AimBytes=$pair.AimBytes
                            $draft.ViewBytes=$pair.ViewBytes
                        }else{
                            $staged.Aim.Write($pair.AimBytes)
                            $staged.View.Write($pair.ViewBytes)
                            $staged.Aim.Flush($false)
                            $staged.View.Flush($false)
                        }
                        $staged.Prepared=$draft
                    }
                }catch{Clear-CameraStaging} # Discard any partially written pair.
            }
        }
        $respawnFile=Join-Path (Split-Path -Parent $PoseFile) 'respawn-ack.json';$respawnTemp=$respawnFile+'.'+$run+'.tmp';$respawnState=New-GameplayRespawnHostState
        # The supervisor polls at 100 ms. Keep failure, pose, camera and
        # lifecycle fields live. Avoid rebuilding nested diagnostic reports
        # on each camera tick. No worker decisions read these reports.
        $reports=@{At=-1000.0;Blocks=$null;Terrain=$null;Combat=$null}
        function Publish([bool]$Stopped=$false){
            $at=$stopwatch.Elapsed.TotalMilliseconds
            if($Stopped -or $stage -ne 'running' -or $at-$reports.At -ge 100){
                if($BlocksState){$reports.Blocks=Get-GameplayBlocksHostState $BlocksState}
                if($TerrainState){$reports.Terrain=Get-GameplayTerrainHostState $TerrainState}
                if($CombatState){$reports.Combat=Get-GameplayCombatHostState $CombatState}
                $reports.At=$at
            }
            $Shared['Snapshot']=[pscustomobject]@{
                Stopped=$Stopped;Failure=$failure;Stage=$stage;PoseCount=$poses;ViewCount=$views
                LastPoseSequence=$sequence;LastPoseUtcMs=$lastPoseUtc;RequestCount=$wire.RequestCount
                MaxRequestPathLength=$wire.MaxRequestPathLength;LastDispatch=$wire.LastDispatch
                ViewTiming=$viewTiming;Begin=$begin;Terminal=$terminal;LastView=$latestView
                LastDisplacements=if($Stopped){@($recentPoses|ForEach-Object {
                    [pscustomobject]@{Seq=$_.seq;SourceMs=$_.source_ms;Utc=$_.utc_ms;X=$_.position.x;Y=$_.position.y;Z=$_.position.z
                        Falling=[bool]($_.PSObject.Properties['falling'] -and $_.falling)
                        Gliding=[bool]($_.PSObject.Properties['gliding'] -and $_.gliding)}
                })}else{$null}
                Hud=$(if($HideNativeVitals){[pscustomobject]$hud}else{$null})
                Dialogue=$(if($dialogue){$dialogue.Summary})
                Blocks=$reports.Blocks;Terrain=$reports.Terrain;Combat=$reports.Combat
            }
        }
        function Numeric($v){([double]$v).ToString('R',[Globalization.CultureInfo]::InvariantCulture)}
        function New-ViewTiming {return [ordered]@{FirstLogBytesUtcMs=0L;ViewReceiptParsedUtcMs=0L;ReceiptReadCalls=0L;ReceiptReadBytes=0L;ReceiptReadMs=0.0;ReceiptParseCount=0L;ReceiptParseMs=0.0}}
        function Capture-ViewRequest([long]$LoopUtc,[double]$DispatchMs){
            if($null -eq $wire.RequestedUtc){throw 'Native gameplay sample was not dispatched.'}
            $at=$stopwatch.Elapsed.TotalMilliseconds
            # A read-only camera stall borrows from, never adds to, its
            # acknowledgement budget. View freshness remains 250 ms.
            $allowance=300-[Math]::Max(0.0,$wire.ViewHttpElapsedMs-150.0)
            return [pscustomobject]@{Sequence=$viewSequence;LoopStartedUtcMs=$LoopUtc;RequestedUtcMs=$wire.RequestedUtc;DispatchMs=$DispatchMs;ViewHttpCompletedUtcMs=$wire.ViewHttpCompletedUtc;ViewHttpElapsedMs=$wire.ViewHttpElapsedMs;Timing=$wire.Timing;DeadlineAt=$at+$allowance;LastFlushAt=$at;QuickPollUntil=$at+15;Receipt=$null;AckUtcMs=0L;AimPublicationUtcMs=0L;ViewPublicationUtcMs=0L}
        }
        function Get-CameraAimBytes($Receipt,$Request){
            $aim=[ordered]@{schema=1;kind='minecome_gameplay_aim_v1';run=$run;world_id=$Identity.WorldId;patch_run=$Identity.PatchRun;patch_sha256=$Identity.PatchHash;target_pid=$Identity.Pid;target_start_filetime=$Identity.Start;seq=$Request.Sequence;utc_ms=$Request.RequestedUtcMs;origin=$Receipt.camera;direction=$Receipt.forward;range=$Receipt.aim.range;known=$Receipt.aim.known;distance=$Receipt.aim.distance;terrain_hit=$Receipt.aim.terrain_hit}
            if($WorldBlocks){
                $aim.schema=3;$aim.kind='minecome_gameplay_aim_v3';$aim.origin=$Receipt.eye;$aim.direction=$Receipt.aim_direction
                $aim.camera_origin=$Receipt.camera;$aim.camera_direction=$Receipt.camera_forward;$aim.camera_up=$Receipt.camera_up;$aim.vertical_fov=$Receipt.fov;$aim.perspective=$Receipt.perspective
                if($Receipt -is [Collections.Generic.Dictionary[string,object]] -and $Receipt.aim.ContainsKey('wall_normal')){
                    $aim.wall_normal=[MineCome.Probes.GameplayCameraReply]::CheckedWallNormal($Receipt.aim,$Receipt.aim_direction)
                }
            }
            if($Receipt -is [Collections.Generic.Dictionary[string,object]]){return ,[MineCome.Probes.GameplayCameraReply]::Encode($aim)}
            return ,[Text.Encoding]::UTF8.GetBytes((ConvertTo-Json -InputObject $aim -Depth 5 -Compress))
        }
        function Publish-Aim($Receipt,$Request){
            if([DateTimeOffset]::UtcNow.ToUnixTimeMilliseconds()-$Request.RequestedUtcMs -gt 250){return 0L}
            $f=$staged.Aim
            if(!$f){$f=[IO.File]::Open($aimTemp,[IO.FileMode]::CreateNew,[IO.FileAccess]::Write,[IO.FileShare]::None)}
            try{if(!$Request.Timing['Prepared']){$f.Write((Get-CameraAimBytes $Receipt $Request))}}
            finally{$f.Dispose();$staged.Aim=$null}
            if([DateTimeOffset]::UtcNow.ToUnixTimeMilliseconds()-$Request.RequestedUtcMs -gt 250){[IO.File]::Delete($aimTemp);return 0L}
            Publish-GameplayMovementView $aimTemp $aimFile
            return [DateTimeOffset]::UtcNow.ToUnixTimeMilliseconds()
        }
        function Get-CameraViewBytes($AcceptedView){
            $value=[ordered]@{schema=1;source_kind='live_kcd_hud_view_v1';run=$run;patch_run=$Identity.PatchRun;patch_sha256=$Identity.PatchHash;target_pid=$Identity.Pid;target_start_filetime=$Identity.Start;seq=$AcceptedView.Sequence;utc_ms=$AcceptedView.RequestedUtcMs;forward=$AcceptedView.Receipt.forward;up=$AcceptedView.Receipt.up}
            if($AcceptedView.Receipt -is [Collections.Generic.Dictionary[string,object]]){return ,[MineCome.Probes.GameplayCameraReply]::Encode($value)}
            return ,[Text.Encoding]::UTF8.GetBytes((ConvertTo-Json -InputObject $value -Depth 5 -Compress))
        }
        function Publish-AcceptedView($AcceptedView){
            # A slow process gate or file write cannot renew the original camera.
            if([DateTimeOffset]::UtcNow.ToUnixTimeMilliseconds()-$AcceptedView.RequestedUtcMs -gt 250){return}
            $f=$staged.View
            if(!$f){$f=[IO.File]::Open($temp,[IO.FileMode]::CreateNew,[IO.FileAccess]::Write,[IO.FileShare]::None)}
            try{if(!$AcceptedView.Timing['Prepared']){$f.Write((Get-CameraViewBytes $AcceptedView));$f.Flush($false)}}
            finally{$f.Dispose();$staged.View=$null}
            if([DateTimeOffset]::UtcNow.ToUnixTimeMilliseconds()-$AcceptedView.RequestedUtcMs -gt 250){[IO.File]::Delete($temp);return}
            Publish-GameplayMovementView $temp $ViewFile
            $AcceptedView.ViewPublicationUtcMs=[DateTimeOffset]::UtcNow.ToUnixTimeMilliseconds()
        }
        function Send([string[]]$Bodies,[string]$ViewCall='',[scriptblock]$AfterViewDispatch,$PreparedPose=$null,[long]$BatchUtc=0){
            $requests=[MineCome.Probes.GameplayToolsRequest]::Plan($run,$Bodies)
            if($AfterViewDispatch -and (!$ViewCall -or $requests.Count -ne 1 -or !$requests[0].Command.Contains($ViewCall))){throw 'View publication requires a standalone camera prefetch.'}
            foreach($request in $requests){
                Assert-MineComeProbeContext $Context
                # Gate both the camera batch and any stride sent while its
                # timer is pending. Explicit cleanup must still run on stop.
                if($stage -eq 'running' -and $directFile -and !$viewTiming.LogReplies -and ($ViewCall -or $pendingViewRequest -or $acceptedBeforePose)){
                    if($Token.IsCancellationRequested){$wire.DispatchCancelled=$true;return}
                    if([DateTimeOffset]::UtcNow.ToUnixTimeMilliseconds() -ge $ExpiresUtcMs -or
                       $stopwatch.Elapsed.TotalMilliseconds -ge $limit){throw 'Gameplay host identity expired.'}
                    if($pendingViewRequest -and !$pendingViewRequest.Receipt -and
                       $stopwatch.Elapsed.TotalMilliseconds -ge $pendingViewRequest.DeadlineAt){throw 'Native gameplay camera acknowledgement expired.'}
                    # A first stride can arrive while a read-only request is
                    # encoded and checked. Yield at most once, before sending
                    # any bytes or changing the actual dispatch clock. Never
                    # defer a pose, another command or a pending response.
                    # The server can finish a bow release during the pose pass.
                    # Rebuild an unsent camera once to carry the new request.
                    # A hint never consumes bytes or acknowledges a collision.
                    if($ViewCall -and $Bodies.Count -eq 1 -and $requests.Count -eq 1 -and
                       $directCombat -and $Exchange -and !$pendingViewRequest -and
                       $viewTiming.DirectReplies -and $viewSequence -gt $wire.LastFlightRecheck -and
                       !$CombatState.Projectiles.Pending -and $Exchange.HasProjectile()){
                        $wire.LastFlightRecheck=$viewSequence
                        $viewTiming.LateProjectileRequests++
                        $wire.RecheckInput=$true
                        return
                    }
                    if($ViewCall -and $Bodies.Count -eq 1 -and $requests.Count -eq 1 -and
                       $stepCadence -and $poseSignal -and !$pendingViewRequest -and
                       $viewTiming.DirectReplies -and $sampleAt-$previousViewAt -ge 20 -and
                       $poseSignal.TryRecheck($viewSequence,$Exchange.StartPending,$stepCadence.Resting)){
                        $wire.RecheckInput=$true
                        return
                    }
                    # An accepted first step can also race a repeated
                    # heartbeat. Rebuild this unsent pair once, without
                    # waiting, only with a newer committed generation.
                    # The full next pass revalidates all bytes and clocks.
                    if($PreparedPose -and $ViewCall -and $Bodies.Count -eq 2 -and $requests.Count -eq 1 -and
                       $WorldBlocks -and $Flight -and $Exchange -and $stepCadence -and $poseSignal -and
                       !$pendingViewRequest -and !$recoveringPose -and $viewTiming.DirectReplies -and
                       $stepCadence.Resting -and $recentPoses.Count -and
                       $Exchange.NextPoseReady() -and (Test-GameplayRestRepeat ($recentPoses.ToArray()[-1]) $PreparedPose) -and
                       $poseSignal.TryRecheck($viewSequence)){
                        $viewTiming.ReplacedRestViews++
                        $wire.RecheckInput=$true
                        return
                    }
                }
                if($PreparedPose -and $cameraTiming){
                    $cameraTiming.AddPose($PreparedPose.utc_ms,$utc,$batchUtc,$PreparedPose.position.x,$PreparedPose.position.y,
                        $startView,$PreparedPose.seq,$posePollUtc,$viewSequence,$departureWindow)
                    $PreparedPose=$null
                }
                $wire.RequestCount++
                if($requests.Count -gt 1 -and $request.Command.Contains('MineCome.GameplayProjectileVolley(')){$viewTiming.SplitVolleyRequests++}
                $wire.MaxRequestPathLength=[Math]::Max($wire.MaxRequestPathLength,$request.PathAndQuery.Length)
                if($stage -ne 'stopping'){$wire.LastDispatch=[pscustomobject]@{UtcMs=[DateTimeOffset]::UtcNow.ToUnixTimeMilliseconds();EncodedPathLength=$request.PathAndQuery.Length;Command=$request.Command}}
                # Timestamp this new sample at its actual dispatch boundary, not
                # before file parsing, identity checks or earlier split batches.
                # Lua has not executed it yet, so this remains a conservative
                # lower bound. Flushes/old ACKs never renew the timestamp.
                if($ViewCall -and $request.Command.Contains($ViewCall)){
                    $wire.RequestedUtc=[DateTimeOffset]::UtcNow.ToUnixTimeMilliseconds()
                    if($directFile -and !$viewTiming.LogReplies){
                        # Earlier split commands and pose preparation must not
                        # consume the next camera's 20 ms cadence budget.
                        $wire.LastViewAt=$stopwatch.Elapsed.TotalMilliseconds
                        if($stepCadence){$stepCadence.Dispatched($wire.LastViewAt)}
                    }
                }
                # A streamed level can stall a single read-only camera
                # request beyond 150 ms (f0ac062c52cf4389a75fcd68314d2705).
                # Never replay a request or extend a pose/action deadline.
                $readOnly=$ViewCall -and $Bodies.Count -eq 1 -and $request.Command.Contains($ViewCall) -and
                    $viewTiming.DirectReplies -and !$viewTiming.LogReplies
                $timeout=if($readOnly){225}else{150}
                $dialogueHeartbeat=$dialogue -and $pauseViews -and !$ViewCall -and !$pendingViewRequest -and
                    $stage -ceq 'running' -and (Test-GameplayDialogueHeartbeat $dialogue $request.Command)
                if($dialogueHeartbeat){$timeout=900}
                if($CombatState -and $CombatState.Incoming.Enabled){
                    if($request.Command.Contains('MineCome.GameplayCombatIncomingBegin(')){$CombatState.Incoming.BeginSentUtcMs=[DateTimeOffset]::UtcNow.ToUnixTimeMilliseconds()}
                    if($request.Command.Contains('MineCome.GameplayCombatIncomingRotate(')){
                        # Record the grant at dispatch. The menu may already
                        # have changed by the time we read the closed files.
                        $CombatState.Incoming.RotationDialogueHeartbeat=$dialogueHeartbeat
                        $CombatState.Incoming.RotationSentUtcMs=[DateTimeOffset]::UtcNow.ToUnixTimeMilliseconds()
                    }
                }
                # Measure only matching flights. Telemetry never affects
                # dispatch order, readiness or the underlying request clock.
                $flightDispatch=$null
                if($directCombat -and $CombatState.Projectiles.Pending -and $request.Command.Contains('MineCome.GameplayProjectile')){
                    $flightDispatch=@{Message=$CombatState.Projectiles.Messages;WithView=[bool]($ViewCall -and $request.Command.Contains($ViewCall))
                        PriorEndUtc=$wire.HttpEndUtc;StartUtc=[DateTimeOffset]::UtcNow.ToUnixTimeMilliseconds();HttpEndUtc=0L}
                    $CombatState.Projectiles.FlightDispatch=$flightDispatch
                }
                $httpStartedAt=$stopwatch.Elapsed.TotalMilliseconds
                if($AfterViewDispatch){
                    $null=Invoke-MineComeToolsRequest -PathAndQuery $request.PathAndQuery -TimeoutMilliseconds $timeout -AfterDispatch $AfterViewDispatch
                }elseif($ViewCall -and $viewTiming.DirectReplies -and !$viewTiming.LogReplies -and $request.Command.Contains($ViewCall)){
                    if($staged.Signal){$staged.Signal.Arm()}
                    try{
                        $null=Invoke-MineComeToolsRequest -PathAndQuery $request.PathAndQuery -TimeoutMilliseconds $timeout -GameplayConnection $cameraConnection -AfterDispatch {param($responseTask) Start-CameraStaging $responseTask}
                    }catch [TimeoutException]{
                        # Do not retry a console GET. Discard staged bytes even
                        # when the exact run, sample and pose can be proved.
                        Clear-CameraStaging
                        $nowUtc=[DateTimeOffset]::UtcNow.ToUnixTimeMilliseconds()
                        $age=$nowUtc-$wire.RequestedUtc
                        $fileUtc=[DateTimeOffset]::new([IO.File]::GetLastWriteTimeUtc($directFile)).ToUnixTimeMilliseconds()
                        $viewTiming.LastTimeout=[ordered]@{View=$viewSequence;DispatchAgeMs=$age;FileAgeMs=$fileUtc-$wire.RequestedUtc;FreshPose=$null}
                        if($_.Exception.InnerException -isnot [OperationCanceledException] -or
                           $_.Exception.Message -cne 'Official tools request exceeded its absolute timeout' -or
                           $requests.Count -ne 1 -or !$WorldBlocks -or $Token.IsCancellationRequested -or
                           $viewTiming.LastSkippedView -ge $viewSequence-1){throw}
                        # If the worker itself was descheduled, only the matching
                        # private XML written inside the 150 ms request can prove
                        # delivery. Its timestamp never becomes the new clock.
                        $late=$age -gt 250
                        if($late -and ($Bodies.Count -ne 2 -or $sequence -le 0 -or
                           $age -gt 500 -or $fileUtc -lt $wire.RequestedUtc -or $fileUtc-$wire.RequestedUtc -gt $timeout -or
                           !(Test-GameplayContinuousPose $pose))){throw}
                        $observed=if($late){$fileUtc}else{$nowUtc}
                        if(!(Test-GameplayTimeoutReceipt $directFile $run $viewSequence $sequence $Bodies $pose $wire.RequestedUtc $observed)){throw}
                        Assert-MineComeProbeContext $Context
                        if($late -and [DateTimeOffset]::new([IO.File]::GetLastWriteTimeUtc($directFile)).ToUnixTimeMilliseconds() -ne $fileUtc){throw}
                        $endAt=$stopwatch.Elapsed.TotalMilliseconds
                        $endUtc=[DateTimeOffset]::UtcNow.ToUnixTimeMilliseconds()
                        if($Token.IsCancellationRequested -or $endUtc -ge $ExpiresUtcMs -or $endAt -ge $limit -or $endUtc -lt $nowUtc){throw}
                        if($late){
                            # Bound both clocks within the native lease, then
                            # require a new validated pose on the very next poll.
                            $budget=[math]::Min(500L,$fileUtc-$wire.RequestedUtc+375L)
                            if($endAt-$wire.LastViewAt -gt $budget -or $endUtc-$wire.RequestedUtc -gt $budget){throw}
                            $wire.RequirePoseAfter=$fileUtc
                        }elseif(($Bodies.Count -eq 2 -and $endUtc-$pose.utc_ms -gt 250) -or
                           $endAt-$wire.LastViewAt -gt 250 -or $endUtc-$wire.RequestedUtc -gt 250){throw}
                        $viewTiming.LastSkippedView=$viewSequence
                        $viewTiming.LastSkippedAgeMs=$endUtc-$wire.RequestedUtc
                        $viewTiming.SkippedAfterTimeout++
                        $wire.Timing=$null
                        return
                    }
                }elseif(!$ViewCall -and $stage -eq 'running' -and $Bodies.Count -eq 1 -and
                       $viewTiming.DirectReplies -and !$viewTiming.LogReplies -and
                       $request.Command.Contains('MineCome.GameplayMovementPose(')){
                    # The first stride can wake just before the next camera.
                    # Keep the same validated single-flight connection, but
                    # never apply camera timeout recovery to a pose alone.
                    $viewTiming.UnpairedPoseRequests++
                    if($Exchange -and $pendingViewRequest -and !$pendingViewRequest.Receipt -and $staged.Signal){
                        # A previous, successful camera GET can still be waiting
                        # for its Lua timer when an independent stride is sent.
                        # Only that earlier camera may publish during this GET.
                        $staged.Signal.Arm()
                        $null=Invoke-MineComeToolsRequest -PathAndQuery $request.PathAndQuery -TimeoutMilliseconds $timeout -GameplayConnection $cameraConnection -AfterDispatch {
                            param($responseTask)
                            if($responseTask.IsCompleted -or $Token.IsCancellationRequested -or
                               $stopwatch.Elapsed.TotalMilliseconds -ge $limit -or [DateTimeOffset]::UtcNow.ToUnixTimeMilliseconds() -ge $ExpiresUtcMs){return}
                            # The old timer may have written its XML between the
                            # last receipt check and Arm(). Inspect the file before
                            # waiting for a notification that may already be gone.
                            $earlyRows=@(Receipts -QuietLogOnly $true)
                            if(!$earlyRows.Count){
                                if($log.Length -ne $cursor.Position -or !$staged.Signal.Arrived($responseTask) -or
                                   $Token.IsCancellationRequested -or $stopwatch.Elapsed.TotalMilliseconds -ge $limit -or
                                   [DateTimeOffset]::UtcNow.ToUnixTimeMilliseconds() -ge $ExpiresUtcMs){return}
                                $earlyRows=@(Receipts -QuietLogOnly $true)
                            }
                            if(!$earlyRows.Count -or $Token.IsCancellationRequested){return}
                            $earlyFailure=Accept-MovementReceipts $earlyRows
                            if($earlyFailure){throw $earlyFailure}
                            if($pendingViewRequest.ViewPublicationUtcMs){$viewTiming.ViewsDuringPose++}
                        }
                    }else{
                        $null=Invoke-MineComeToolsRequest -PathAndQuery $request.PathAndQuery -TimeoutMilliseconds $timeout -GameplayConnection $cameraConnection
                    }
                }elseif($directCombat -and $stage -ceq 'running' -and
                        (!$ViewCall -or !$request.Command.Contains($ViewCall)) -and
                        !$CombatState.Projectiles.LogReplies -and
                        ($request.Command.Contains('MineCome.GameplayProjectileTrace(') -or
                         $request.Command.Contains('MineCome.GameplayProjectileVolley(') -or
                         $request.Command.Contains('MineCome.GameplayProjectileImpact('))){
                    # A collision request can land between camera samples or
                    # in a slice before the view. Reuse the connection with retries
                    # disabled. Never apply camera timeout recovery to these calls.
                    $viewTiming.UnpairedProjectileRequests++
                    $null=Invoke-MineComeToolsRequest -PathAndQuery $request.PathAndQuery -TimeoutMilliseconds $timeout -GameplayConnection $cameraConnection
                }else{
                    $null=Invoke-MineComeToolsRequest -PathAndQuery $request.PathAndQuery -TimeoutMilliseconds $timeout
                }
                if($dialogueHeartbeat){
                    $cost=[int]($stopwatch.Elapsed.TotalMilliseconds-$httpStartedAt)
                    $dialogue.Summary.MaxHeartbeatMs=[Math]::Max($dialogue.Summary.MaxHeartbeatMs,$cost)
                    if($cost -gt 150){$dialogue.Summary.SlowHeartbeats++}
                }
                if($directCombat){
                    $wire.HttpEndUtc=[DateTimeOffset]::UtcNow.ToUnixTimeMilliseconds()
                    if($flightDispatch){$flightDispatch.HttpEndUtc=$wire.HttpEndUtc}
                }
                if($ViewCall -and $request.Command.Contains($ViewCall)){
                    $wire.ViewHttpCompletedUtc=[DateTimeOffset]::UtcNow.ToUnixTimeMilliseconds()
                    $wire.ViewHttpElapsedMs=$stopwatch.Elapsed.TotalMilliseconds-$httpStartedAt
                }
            }
        }
        function Receipts([bool]$QuietLogOnly=$false) {
            $readAt=$stopwatch.Elapsed.TotalMilliseconds
            $pendingViewTiming=$wire.Timing
            $length=$log.Length
            # Leave all log work (including a partial line) to the normal
            # worker, which owns lifecycle, rejection and terminal handling.
            if($QuietLogOnly -and $length -ne $cursor.Position){return}
            if($length -lt $cursor.LastLength -or $length-$cursor.Position -gt 2MB){throw 'Gameplay game-log identity/unread bound changed.'}
            if($pendingViewTiming){
                $pendingViewTiming.ReceiptReadCalls++
                if($length -gt $cursor.Position -and $pendingViewTiming.FirstLogBytesUtcMs -eq 0){$pendingViewTiming.FirstLogBytesUtcMs=[DateTimeOffset]::UtcNow.ToUnixTimeMilliseconds()}
            }
            $log.Position=$cursor.Position;$bytes=[byte[]]::new([int]($length-$cursor.Position));$offset=0
            while($offset -lt $bytes.Length){$n=$log.Read($bytes,$offset,$bytes.Length-$offset);if($n -eq 0){throw 'Gameplay log shrank.'};$offset+=$n}
            $parseAt=$stopwatch.Elapsed.TotalMilliseconds
            if($pendingViewTiming){$pendingViewTiming.ReceiptReadMs+=$parseAt-$readAt;$pendingViewTiming.ReceiptReadBytes+=$bytes.Length}
            $lf=[Array]::LastIndexOf($bytes,[byte]10)
            $result=[Collections.Generic.List[object]]::new()
            if($lf -ge 0){
                $text=[MineCome.Probes.GameplayReceiptLog]::Decode($bytes,$lf+1)
                if($dialogue -and ($text.Contains('[MineComeGameplayDialogue]') -or
                    ($dialogue.NativeMenu -and !$dialogue.Entered -and $text.Contains('UICharacterFader')))){
                    Receive-GameplayDialogueReply $dialogue $text $stopwatch.Elapsed.TotalMilliseconds $views
                }
                foreach($m in [regex]::Matches($text,'\[MineComeGameplay(Movement|Blocks|Terrain|Combat|Incoming|Hud)\] (\{[^\r\n]*\})\r?\n')){
                    if($m.Groups[1].Value -ceq 'Terrain' -and $m.Groups[2].Value.Contains('"event":"scenery"')){
                        if($TerrainState){Publish-GameplayTerrainScenery $TerrainState $m.Groups[2].Value ([DateTimeOffset]::UtcNow.ToUnixTimeMilliseconds())}
                        if($pendingViewTiming){$pendingViewTiming.ReceiptParseCount++}
                        continue
                    }
                    if($m.Groups[2].Length -gt 4096){throw 'Gameplay native receipt exceeded bound.'}
                    if($m.Groups[1].Value -ceq 'Combat'){
                        $r=[MineCome.Probes.GameplayCameraReply]::DecodeCombat($m.Groups[2].Value)
                    }else{$r=ConvertFrom-Json -InputObject $m.Groups[2].Value -Depth 6}
                    if($pendingViewTiming){
                        $pendingViewTiming.ReceiptParseCount++
                        if($m.Groups[1].Value -ceq 'Movement' -and $r.run -ceq $run -and $r.event -ceq 'view' -and $r.seq -eq $viewSequence){$pendingViewTiming.ViewReceiptParsedUtcMs=[DateTimeOffset]::UtcNow.ToUnixTimeMilliseconds()}
                    }
                    if($r.schema -ne 1 -or $r.run -cne $run){continue}
                    if($m.Groups[1].Value -ceq 'Hud'){
                        if($HideNativeVitals){
                            if($r.backend -cne 'ui_movieclip' -or $r.element -cne 'hud' -or $r.instance -ne 0 -or $r.clip -cne 'Stats'){throw 'Native HUD receipt target differs.'}
                            if($r.event -ceq 'begin'){
                                if($r.active -isnot [bool] -or -not $r.active -or $r.hidden -isnot [bool] -or -not $r.hidden -or $r.current_visible -isnot [bool] -or $r.current_visible -or $r.original_visible -isnot [bool]){throw 'Native stats hiding was not acknowledged.'}
                                $expectedClips=@('Stats','QAMWeapon','QAMFood','Cursor')
                                if($dialogue){$expectedClips+='Hints'}
                                if(@($r.clips).Count -ne $expectedClips.Count){throw 'Native HUD hiding receipt is incomplete.'}
                                for($i=0;$i -lt $expectedClips.Count;$i++){
                                    $c=$r.clips[$i]
                                    if($c.clip -cne $expectedClips[$i] -or $c.original_visible -isnot [bool] -or $c.current_visible -isnot [bool] -or $c.current_visible -or $c.hidden -isnot [bool] -or -not $c.hidden){throw 'Native stats/equipment hiding was not acknowledged.'}
                                }
                                $hud.Begin=$r
                            }elseif($r.event -ceq 'terminal'){
                                $hud.Terminal=$r
                                # Finish draining this batch before ending the session.
                                # Otherwise shutdown replays earlier terrain or combat
                                # replies and can lose their real terminal records.
                            }
                        }
                        continue
                    }
                    if($m.Groups[1].Value -ceq 'Blocks'){if($BlocksState){Accept-GameplayBlocksReceipt $BlocksState $r};continue}
                    if($m.Groups[1].Value -ceq 'Terrain'){if($TerrainState){Accept-GameplayTerrainReceipt $TerrainState $r ([DateTimeOffset]::UtcNow.ToUnixTimeMilliseconds())};continue}
                    if($m.Groups[1].Value -ceq 'Combat'){
                        if($CombatState){
                            Accept-GameplayCombatReceipt $CombatState $r ([DateTimeOffset]::UtcNow.ToUnixTimeMilliseconds())
                        }
                        continue
                    }
                    if($m.Groups[1].Value -ceq 'Incoming'){if($CombatState){Accept-GameplayIncomingReceipt $CombatState $r ([DateTimeOffset]::UtcNow.ToUnixTimeMilliseconds())};continue}
                    # A wall in the log fallback uses the same strict scalar and duplicate-key
                    # checks as SaveXML. Keep ordinary and legacy log packets on their old path.
                    if($WorldBlocks -and $r.event -ceq 'view' -and $r.aim.PSObject.Properties['wall_normal']){
                        $r=[MineCome.Probes.GameplayCameraReply]::Decode($m.Groups[2].Value)
                    }
                    $result.Add($r)
                }
                $cursor.Position+=$lf+1
            }
            $cursor.LastLength=$length
            if($HideNativeVitals -and $stage -ne 'stopping' -and $hud.Terminal){
                # A movement terminal in the same read is already behind
                # the cursor. Preserve it for shutdown even if End is silent.
                foreach($reply in $result){
                    if($reply.event -ceq 'terminal'){Set-Variable -Name terminal -Scope 1 -Value $reply}
                }
                throw ('Native stats visibility lease ended: '+$hud.Terminal.result)
            }
            if($directCombat -and $stage -eq 'stopping' -and $CombatState.Stopping){
                # Preserve a late result for diagnosis after Stop cleared
                # the pending request. Neither stream can publish it.
                Receive-GameplayDirectCombatReply $CombatState.Projectiles $projectileFile $true
                Receive-GameplayDirectCombatReply $CombatState.Blasts $blastFile $false
            }elseif($directCombat -and !$Token.IsCancellationRequested){
                # Leave both files untouched between shots. A stream that
                # falls back to a log acknowledgement stays on the log.
                if($CombatState.Projectiles.Pending -and !$CombatState.Projectiles.LogReplies){
                    Receive-GameplayDirectCombatReply $CombatState.Projectiles $projectileFile $true
                }
                if($CombatState.Blasts.Pending -and !$CombatState.Blasts.LogReplies){
                    Receive-GameplayDirectCombatReply $CombatState.Blasts $blastFile $false
                }
            }
            # Drain the regular log first so rejection/lifecycle/terminal
            # receipts and combat work retain priority. Only one view can
            # be outstanding, and Lua emits it over exactly one channel.
            # The first logged sample marks a permanent fallback for this run.
            # A previous XML answer can remain on disk after that transition.
            if($directFile -and !$viewTiming.LogReplies -and $pendingViewRequest -and !$pendingViewRequest.Receipt -and
               !$pendingViewTiming.ViewReceiptParsedUtcMs -and !$Token.IsCancellationRequested){
                $prepared=$staged.Prepared
                if($prepared -and $prepared.Sequence -eq $pendingViewRequest.Sequence -and
                   $prepared.RequestedUtcMs -eq $pendingViewRequest.RequestedUtcMs){
                    $direct=$prepared.Receipt
                    $pendingViewTiming.Prepared=$true
                    # This portion of parsing overlapped the HTTP exchange.
                    $pendingViewTiming.ReceiptParseMs+=$prepared.ParseMs
                    $pendingViewTiming.ViewReceiptParsedUtcMs=$prepared.ParsedUtcMs
                }else{$direct=Read-GameplayViewReply $directFile $run $pendingViewRequest.Sequence}
                if($direct){
                    if(!$pendingViewTiming['Prepared']){$pendingViewTiming.ViewReceiptParsedUtcMs=[DateTimeOffset]::UtcNow.ToUnixTimeMilliseconds()}
                    $pendingViewTiming.ReceiptParseCount++
                    $pendingViewTiming.Direct=$true
                    $result.Add($direct)
                }
            }
            if($pendingViewTiming){$pendingViewTiming.ReceiptParseMs+=$stopwatch.Elapsed.TotalMilliseconds-$parseAt}
            return $result.ToArray()
        }
        function RejectWrapper([string]$Call){
            # One generated call with the same (ok, why) result. A due combat
            # sample, volley, pose and view can then share the 2000-byte URL.
            # Compound commands and legacy sessions retain the inline guard.
            if($viewTiming.DirectReplies -and !$viewTiming.LogReplies -and
               $Call -cmatch '\AMineCome\.Gameplay(?:Movement(?:Pose|Sample)|Projectile(?:Volley|Trace))\([^;()\r\n]*\)\z'){
                return "MineCome.GameplayMovementCheck('$run',$Call)"
            }
            "local ok,why=$Call;if ok==false then if type(why)~='string' or not why:match('^[a-z_]+$') then why='invalid_reason' end;System.LogAlways('[MineComeGameplayMovement] {`"schema`":1,`"run`":`"$run`",`"event`":`"rejected`",`"result`":`"'..why..'`"}') end"
        }
        function Accept-MovementReceipts([object[]]$Rows){
            # The cursor belongs to the worker scope. Consume already parsed
            # rows here so the early poll and normal wait share every check.
            foreach($r in $Rows){
                if($r.event -ceq 'terminal'){Set-Variable -Name terminal -Value $r -Scope 1;return "Native gameplay stopped: $($r.result)"}
                if($r.event -ceq 'rejected'){return "Native gameplay request rejected: $($r.result)"}
                if($r.event -ceq 'lifecycle'){
                    $ack=Accept-GameplayRespawnReceipt $respawnState $r $Identity ([DateTimeOffset]::UtcNow.ToUnixTimeMilliseconds())
                    [IO.File]::WriteAllText($respawnTemp,($ack|ConvertTo-Json -Depth 5 -Compress),[Text.UTF8Encoding]::new($false));Publish-GameplayMovementView $respawnTemp $respawnFile
                }
                if($r.event -cne 'view'){continue}
                $query=$pendingViewRequest
                if(-not $query -or $query.Receipt -or !(Test-GameplayHostNumber $r.seq) -or $r.seq -ne $query.Sequence -or
                   $r.result -isnot [string] -or $r.result -cne 'sampled' -or $r.active -isnot [bool] -or !$r.active -or
                   $r.camera_basis_valid -isnot [bool] -or !$r.camera_basis_valid){return 'Native gameplay view acknowledgement differs.'}
                if($WorldBlocks){
                    if(-not(Test-GameplayHostNumber $r.fov) -or $r.fov -le .05 -or $r.fov -ge ([Math]::PI-.05)){return 'World block camera FOV unavailable.'}
                    if(!(Test-GameplayHostNumber $r.perspective) -or $r.perspective -notin @(0,1,2)){return 'Native gameplay perspective missing.'}
                }
                if($stopwatch.Elapsed.TotalMilliseconds -ge $query.DeadlineAt){
                    # The first direct XML can be on disk promptly even when
                    # a cold host stalls in its reader. Retire it without
                    # publishing, replaying the console call or moving its
                    # deadline. Only before any pose, and at most once.
                    if($query.Sequence -eq 1 -and $query.Timing['Direct'] -and !$poses -and !$sequence -and
                       !$views -and !$viewTiming.DiscardedAttach -and !$Token.IsCancellationRequested -and
                       $stopwatch.Elapsed.TotalMilliseconds-$query.DeadlineAt -le 500 -and
                       (Test-GameplayHostNumber $r.pose_seq) -and $r.pose_seq -eq 0 -and
                       (Test-GameplayHostNumber $r.applied_seq) -and $r.applied_seq -eq 0 -and
                       (Test-GameplayHostNumber $r.writes) -and $r.writes -eq 0){
                        $fileMs=[DateTimeOffset]::new([IO.File]::GetLastWriteTimeUtc($directFile)).ToUnixTimeMilliseconds()-$query.RequestedUtcMs
                        $age=[DateTimeOffset]::UtcNow.ToUnixTimeMilliseconds()-$query.RequestedUtcMs
                        if($fileMs -ge 0 -and $fileMs -le 250 -and $age -ge 250 -and $age -le 950){
                            $viewTiming.DiscardedAttach=[pscustomobject]@{AgeMs=$age;FileMs=$fileMs;ParseMs=$query.Timing.ReceiptParseMs}
                            continue
                        }
                    }
                    return 'Native gameplay camera acknowledgement expired.'
                }
                $query.Receipt=$r
                $query.AckUtcMs=[DateTimeOffset]::UtcNow.ToUnixTimeMilliseconds()
                if($query.Timing['Direct']){$viewTiming.DirectReplies++}else{$viewTiming.LogReplies++}
                if($query.Timing['Prepared']){$viewTiming.PreparedReplies++}
                elseif($staged.Prepared){Clear-CameraStaging} # The log or a different reply won.
                if($Exchange){
                    if($query.Timing['Prepared']){
                        $aimBytes=$staged.Prepared.AimBytes
                        $viewBytes=$staged.Prepared.ViewBytes
                    }elseif($query.Timing['Direct']){
                        $pair=$directCamera.Pack($r,$query.Sequence,$query.RequestedUtcMs)
                        $aimBytes=$pair.AimBytes
                        $viewBytes=$pair.ViewBytes
                    }else{
                        $aimBytes=Get-CameraAimBytes $r $query
                        $viewBytes=Get-CameraViewBytes $query
                    }
                    $written=$Exchange.Publish($aimBytes,$viewBytes,$query.RequestedUtcMs)
                    $query.AimPublicationUtcMs=$written
                    $query.ViewPublicationUtcMs=$written
                }elseif($WorldBlocks){$query.AimPublicationUtcMs=Publish-Aim $r $query}
                # Pair walking with aim before the next pose pass. A direct
                # publication is attempted only once, even on expiry.
                if(!$Exchange -and $query.Timing['Direct']){Publish-AcceptedView $query}
                # A late/expired response or transition to the log can leave
                # unused handles. Discard these before another query starts.
                if($staged.Aim -or $staged.View -or $staged.Prepared){Clear-CameraStaging}
                $wire.Timing=$null
            }
        }
        # Both completion sites run this in the worker scope. Retire each
        # accepted sequence once, keeping the cadence and telemetry together.
        $finishView={
            $accepted=$pendingViewRequest;$ackUtc=$accepted.AckUtcMs
            $latestView=$r=$accepted.Receipt
            $pendingViewRequest=$null;$requestView=$false
            $aimPublicationUtc=$accepted.AimPublicationUtcMs;$viewPublicationUtc=0L
            # Only buffered log replies benefit from a standalone
            # prefetch overlapping publication. Direct replies
            # already published both files and can batch with poses.
            if(!$pauseViews -and !$Exchange -and !$accepted.Timing['Direct']){
                $prefetchAt=$stopwatch.Elapsed.TotalMilliseconds;$prefetchUtc=[DateTimeOffset]::UtcNow.ToUnixTimeMilliseconds()
                if($WorldBlocks -and -not $Token.IsCancellationRequested -and $prefetchUtc -lt $ExpiresUtcMs -and $prefetchAt -lt $limit -and $prefetchAt-$wire.LastViewAt -ge $viewInterval){
                    $viewSequence++;$wire.RequestedUtc=$null;$wire.ViewHttpCompletedUtc=0L;$wire.ViewHttpElapsedMs=0.0;$wire.Timing=New-ViewTiming
                    $nextCall="MineCome.GameplayMovementSample('$run',$viewSequence,true)";$wire.LastViewAt=$prefetchAt
                    Send (RejectWrapper $nextCall) $nextCall { Publish-AcceptedView $accepted }
                    $pendingViewRequest=Capture-ViewRequest $prefetchUtc ($stopwatch.Elapsed.TotalMilliseconds-$prefetchAt)
                }else{Publish-AcceptedView $accepted}
            }
            $viewPublicationUtc=$accepted.ViewPublicationUtcMs
            $published=$viewPublicationUtc -gt 0
            if($published){
                if($BlocksState -and -not $WorldBlocks){$aimPublicationUtc=Publish-Aim $r $accepted}
                $views++
            }
            if($stepCadence){
                $viewInterval=20.0
                if($published -and $accepted.Timing['Direct'] -and !$viewTiming.LogReplies){
                    $forward=$r.camera_forward
                    $engineAt=if($r -is [Collections.IDictionary]){[double]$r['sampled_engine_seconds']}else{0.0}
                    $viewInterval=$stepCadence.AfterView($stopwatch.Elapsed.TotalMilliseconds,$forward.x,$forward.y,$forward.z,$engineAt,$accepted.ViewHttpElapsedMs)
                }
            }
            $publishedUtc=if($published){[Math]::Max($viewPublicationUtc,$aimPublicationUtc)}else{[DateTimeOffset]::UtcNow.ToUnixTimeMilliseconds()}
            $viewTiming.Count++;$viewTiming.MaxDispatchMs=[Math]::Max($viewTiming.MaxDispatchMs,$accepted.DispatchMs)
            $viewTiming.MaxAckAgeMs=[Math]::Max($viewTiming.MaxAckAgeMs,$ackUtc-$accepted.RequestedUtcMs)
            $viewTiming.MaxPublicationMs=[Math]::Max($viewTiming.MaxPublicationMs,$publishedUtc-$ackUtc)
            if($cameraTiming){
                $cameraTiming.Observe($accepted.Sequence,$accepted.RequestedUtcMs,$accepted.ViewHttpCompletedUtcMs,
                    $accepted.Timing.ViewReceiptParsedUtcMs,$ackUtc,$aimPublicationUtc,$viewPublicationUtc,$r)
            }
            if($viewTiming.Samples.Count -ge 64){$null=$viewTiming.Samples.Dequeue()}
            $timing=$accepted.Timing
            $viewTiming.Samples.Enqueue([pscustomobject]@{Sequence=$accepted.Sequence;LoopStartedUtcMs=$accepted.LoopStartedUtcMs;RequestedUtcMs=$accepted.RequestedUtcMs;DispatchMs=$accepted.DispatchMs;ViewHttpCompletedUtcMs=$accepted.ViewHttpCompletedUtcMs;ViewHttpElapsedMs=$accepted.ViewHttpElapsedMs;
                FirstLogBytesUtcMs=$timing.FirstLogBytesUtcMs;ViewReceiptParsedUtcMs=$timing.ViewReceiptParsedUtcMs;ReceiptReadCalls=$timing.ReceiptReadCalls;ReceiptReadBytes=$timing.ReceiptReadBytes;ReceiptReadMs=$timing.ReceiptReadMs;ReceiptParseCount=$timing.ReceiptParseCount;ReceiptParseMs=$timing.ReceiptParseMs;
                AckUtcMs=$ackUtc;AimPublicationUtcMs=$aimPublicationUtc;AimPublished=($aimPublicationUtc -gt 0);ViewPublicationUtcMs=$viewPublicationUtc;PublicationUtcMs=$publishedUtc;Published=$published})
        }
        try{
            if($Identity.PSObject.Properties['Dialogue'] -and $Identity.Dialogue){
                $dialogue=New-GameplayDialogueState $run
            }
            if($CombatState){
                $codecAt=$stopwatch.Elapsed.TotalMilliseconds
                Initialize-GameplayProjectileCodec -IncludeVolley:([bool]$CombatState.Projectiles.Exchange)
                $viewTiming.ProjectileSetupMs=$stopwatch.Elapsed.TotalMilliseconds-$codecAt
                if($CombatState.Incoming.Enabled){
                    $readerAt=$stopwatch.Elapsed.TotalMilliseconds
                    Initialize-GameplayIncomingReader
                    $CombatState.Incoming.ReaderSetupMs=$stopwatch.Elapsed.TotalMilliseconds-$readerAt
                }
            }
            $log=[IO.FileStream]::new($Context.GameLog,[IO.FileMode]::Open,[IO.FileAccess]::Read,([IO.FileShare]::ReadWrite -bor [IO.FileShare]::Delete),1,[IO.FileOptions]::None)
            $remaining=[Math]::Min(86400000,$limit)
            $started=$true
            $flightArgument=if($WorldBlocks){',true,true'}elseif($Flight){',true'}else{''}
            Send (RejectWrapper "MineCome.GameplayMovementBegin('$run',$remaining,$(Numeric $Bounds.MinX),$(Numeric $Bounds.MaxX),$(Numeric $Bounds.MinY),$(Numeric $Bounds.MaxY),$(Numeric $Bounds.MinZ),$(Numeric $Bounds.MaxZ)$flightArgument)")
            $until=$stopwatch.Elapsed.TotalMilliseconds+1000
            do{foreach($r in @(Receipts)){if($r.event -ceq 'begin'){$begin=$r}elseif($r.event -in @('rejected','terminal')){throw "Native gameplay begin rejected: $($r.result)"}};if($begin){break};Start-Sleep -Milliseconds 5}while($stopwatch.Elapsed.TotalMilliseconds -lt $until)
            if(-not $begin -or $begin.result -cne 'ready' -or -not $begin.active){throw 'No native gameplay begin acknowledgement.'}
            if($WorldBlocks -and (-not $begin.PSObject.Properties['body_hidden'] -or -not $begin.PSObject.Properties['body_restore_dispatched'] -or
               $begin.body_hidden -isnot [bool] -or -not $begin.body_hidden -or
               $begin.body_restore_dispatched -isnot [bool] -or $begin.body_restore_dispatched)){
                throw 'Native gameplay body suppression was not acknowledged.'
            }
            if($directFile){
                $extraChannel=if($directCombat){',true'}else{''}
                if($WorldBlocks -and $Exchange){$extraChannel=if($directCombat){',true,true'}else{',nil,true'}}
                Send (RejectWrapper "MineCome.GameplayMovementViewChannel('$run','$($Identity.CameraDirectory)'$extraChannel)")
                try{$staged.Signal=[MineCome.Probes.ViewReplySignal]::new($directFile)}
                catch{$staged.Signal=$null} # File notifications are optional.
                try{
                    $notify=if($Exchange -and $directCombat){$Exchange.ProjectileReady}else{$null}
                    $poseSignal=[MineCome.Probes.GameplayPoseSignal]::new($run,$cancelWait,$notify)
                }
                catch{$poseSignal=$null}
            }
            if($HideNativeVitals){
                $hudStarted=$true
                $hints=if($dialogue){',true'}else{''}
                Send (RejectWrapper "MineCome.GameplayHudBegin('$run',$remaining$hints)")
                $until=$stopwatch.Elapsed.TotalMilliseconds+1000
                do{
                    foreach($r in @(Receipts)){if($r.event -in @('rejected','terminal')){throw ('Native HUD begin rejected: '+$r.result)}}
                    if($hud.Begin){break}
                    Send "System.LogAlways('[MineComeGameplayHudFlush] $run')"
                    Start-Sleep -Milliseconds 10
                }while($stopwatch.Elapsed.TotalMilliseconds -lt $until)
                if(-not $hud.Begin){throw 'No native stats visibility acknowledgement.'}
            }
            $stage='running';Publish
            :movementPass while(-not $Token.IsCancellationRequested){
                $utc=[DateTimeOffset]::UtcNow.ToUnixTimeMilliseconds();$elapsed=$stopwatch.Elapsed.TotalMilliseconds
                if($utc -ge $ExpiresUtcMs -or $elapsed -ge $limit){throw 'Gameplay host identity expired.'}
                # A prefetched view often arrived while the previous movement
                # file was being written. Publish that camera before processing
                # terrain/combat and waiting for another native pose request.
                # A partial line never delays the pose pass. The next query
                # still has to wait for that pass and the normal cadence gate.
                # A trace can arrive between view requests too. Consume its
                # native receipt before another synchronous console round trip.
                if($pendingViewRequest -or ($directCombat -and $CombatState.Projectiles.Pending -and !$CombatState.Projectiles.LogReplies)){
                    $receiptFailure=Accept-MovementReceipts @(Receipts)
                    if($receiptFailure){throw $receiptFailure}
                    $utc=[DateTimeOffset]::UtcNow.ToUnixTimeMilliseconds();$elapsed=$stopwatch.Elapsed.TotalMilliseconds
                    if($Token.IsCancellationRequested){break}
                    if($utc -ge $ExpiresUtcMs -or $elapsed -ge $limit){throw 'Gameplay host identity expired.'}
                }
                $posePollUtc=$utc
                $pose=Read-GameplayMovementPose $PoseFile $Identity $Bounds $sequence $source $utc $WorldBlocks $Flight $lastValidated $Exchange
                # On first use, pose validation can span a whole client tick.
                # Compare subsequent files with the clock at their own read,
                # preserving every producer timestamp and the skew limit.
                $utc=[DateTimeOffset]::UtcNow.ToUnixTimeMilliseconds()
                $elapsed=$stopwatch.Elapsed.TotalMilliseconds
                if($Token.IsCancellationRequested){break}
                if($utc -ge $ExpiresUtcMs -or $elapsed -ge $limit){throw 'Gameplay host identity expired.'}
                if($pose -and $utc-$pose.utc_ms -gt 250){$pose=$null}
                $recoveringPose=$wire.RequirePoseAfter
                if($wire.RequirePoseAfter){
                    if(!(Test-GameplayContinuousPose $pose) -or $pose.seq -le $sequence -or
                       $pose.utc_ms -le $wire.RequirePoseAfter -or $utc-$pose.utc_ms -gt 100 -or
                       $utc-$wire.RequirePoseAfter -gt 375 -or $elapsed-$wire.LastViewAt -gt 500){
                        throw 'Missing fresh gameplay pose after a delayed camera receipt.'
                    }
                    $viewTiming.LastTimeout.FreshPose=$pose.seq
                    $wire.RequirePoseAfter=0L
                }
                $mount=if($pose){
                    if($pose.PSObject.Properties['minecart']){'minecart'}
                    elseif($pose.PSObject.Properties['horse']){'horse'}
                    elseif($pose.PSObject.Properties['boat']){'boat'}
                }
                if($mount -and $lastMount -and $mount -cne $lastMount){throw 'Changing mounts requires an unmounted pose.'}
                $parts=[Collections.Generic.List[string]]::new()
                # Consume the guest's actual hurt ACK and notify native before
                # any pose carrying that same vanilla knockback is dispatched.
                $combatCommand='';$volley='';$burn='';$glideLaunch=''
                if($CombatState){
                    # If the release and the latest glide arrive in the same
                    # pass, let the native launch check see the actual feet
                    # first. Never wait for a future pose or delay an impact.
                    $glideRef=if($pose -and $Flight -and $pose.gliding){[ref]$glideLaunch}
                    $combatCommand=Get-GameplayCombatCommands $CombatState $utc -DeferApplied -SeparateVolley ([ref]$volley) -SeparateBurn ([ref]$burn) -SeparateGlide $glideRef
                    $applied=Get-GameplayIncomingAppliedCommand $CombatState $utc;if($applied){$parts.Add((RejectWrapper $applied))}
                }
                if($WorldBlocks -and $pose){
                    # Read-GameplayMovementPose has checked the exact field set,
                    # origin, types and every packed box. Compare that snapshot
                    # directly, including the complete/empty distinction.
                    # Both packed strings contain only ASCII 0-9 and a-f.
                    $collision=$pose.camera_collision
                    if(-not $cameraGeometry -or $collision.generation -gt $cameraGeometry.generation){
                        $cameraGeometry=$collision;$cameraGeometryNext=1
                        $cameraGeometryChunks=[int][Math]::Max(1,[Math]::Ceiling($collision.boxes.Length/768.0))
                    }elseif($collision.generation -lt $cameraGeometry.generation -or
                            $collision.complete -ne $cameraGeometry.complete -or
                            $collision.origin.x -ne $cameraGeometry.origin.x -or
                            $collision.origin.y -ne $cameraGeometry.origin.y -or
                            $collision.origin.z -ne $cameraGeometry.origin.z -or
                            ![string]::Equals($collision.boxes,$cameraGeometry.boxes,[StringComparison]::Ordinal)){
                        throw 'Gameplay camera collision generation regressed or changed.'
                    }
                }
                if($WorldBlocks -and $cameraGeometry -and $cameraGeometryNext -le $cameraGeometryChunks){
                    $offset=($cameraGeometryNext-1)*768;$count=[Math]::Min(768,$cameraGeometry.boxes.Length-$offset)
                    $packed=$cameraGeometry.boxes.Substring($offset,$count);$complete=([string]$cameraGeometry.complete).ToLowerInvariant();$origin=$cameraGeometry.origin
                    $parts.Add((RejectWrapper "MineCome.GameplayCameraGeometry('$run',$($cameraGeometry.generation),$cameraGeometryNext,$cameraGeometryChunks,$(Numeric $origin.x),$(Numeric $origin.y),$(Numeric $origin.z),$complete,'$packed')"))
                    $cameraGeometryNext++
                }
                # Consume durable terrain acknowledgements before admitting any
                # pose or block snapshot that uses newly installed collision.
                if($TerrainState){$command=Get-GameplayTerrainCommands $TerrainState $utc $pose;if($command){$parts.Add((RejectWrapper $command))}}
                if($pose -and $TerrainState -and -not(Test-GameplayTerrainPose $TerrainState $pose)){throw 'Gameplay pose leaves acknowledged terrain.'}
                if($pose -and $pose.PSObject.Properties['lifecycle']){
                    if($pose.lifecycle -ceq 'depart'){
                        # Lua's regular velocity check needs a dispatched
                        # predecessor without an aerial speed allowance.
                        if(!$recentPoses.Count){throw 'Command travel lacks a prior live pose.'}
                        $previous=$recentPoses.ToArray()[-1]
                        if($previous.PSObject.Properties['minecart'] -or $previous.PSObject.Properties['horse'] -or
                           $previous.PSObject.Properties['boat']){throw 'Command travel follows a mounted pose.'}
                        if($previous.gliding -or $previous.PSObject.Properties['falling'] -or $previous.PSObject.Properties['riptide']){throw 'Command travel follows an aerial pose.'}
                    }
                    if($pose.lifecycle -cin 'respawn','arrive' -and -not $TerrainState -and
                       (-not $Identity.PSObject.Properties['RespawnCoverage'] -or -not(Test-GameplayRespawnCoverage $Identity.RespawnCoverage $pose.position))){throw 'Gameplay relocation leaves captured cells.'}
                }
                if($BlocksState){$command=Get-GameplayBlocksCommands $BlocksState $utc;if($command){$parts.Add((RejectWrapper $command))}}
                # A packed burn is one complete statement. Resolve it before
                # any due actor sample so that sample can carry its ACK.
                if($burn){$parts.Add((RejectWrapper $burn))}
                if($combatCommand){$parts.Add((RejectWrapper $combatCommand))}
                # Let the URL guard split only between complete statements.
                if($volley){$parts.Add((RejectWrapper $volley))}
                if($pose){
                    $parts.Add((RejectWrapper (ConvertTo-GameplayMovementPoseCommand $run $pose $WorldBlocks)))
                }
                if($glideLaunch){$parts.Add((RejectWrapper $glideLaunch))}
                # I and R share the same detached native input gate. Discard
                # ambiguous simultaneous requests and drain both on resume.
                if($dialogue -and $dialogue.Phase -ceq 'play'){
                    $talkKey=$dialogue.Ask.WaitOne(0)
                    $menuKey=$dialogue.Inventory.WaitOne(0)
                }
                if($dialogue -and ($dialogue.Phase -cne 'play' -or $talkKey -ne $menuKey)){
                    $command=Get-GameplayDialogueCommand $dialogue $stopwatch.Elapsed.TotalMilliseconds $views $poses ([bool]$pendingViewRequest) $pose $menuKey
                    if($command){$parts.Add($command)}
                    $pauseViews=$dialogue.BlockViews
                }
                # A prefetched log line or direct timer reply can arrive while
                # validating a stride. Check before another synchronous request.
                if($pendingViewRequest -and -not $pendingViewRequest.Receipt -and
                   ($log.Length -ne $cursor.LastLength -or ($directFile -and $viewTiming.DirectReplies -and !$viewTiming.LogReplies))){
                    $receiptFailure=Accept-MovementReceipts @(Receipts)
                    if($receiptFailure){throw $receiptFailure}
                    if($Token.IsCancellationRequested){break}
                }
                # An early receipt must only acknowledge a previous batch.
                # Validate the next lifecycle transition before dispatch.
                if($pose){Update-GameplayRespawnHostPose $respawnState $pose $utc}
                # A stride can interrupt a pending camera wait. If its reply
                # was already published during the pose pass, release the
                # slot before scheduling this batch. Never wait for it here.
                $acceptedBeforePose=$pose -and $pendingViewRequest -and $pendingViewRequest.ViewPublicationUtcMs -gt 0 -and
                    $pendingViewRequest.Timing['Direct'] -and !$viewTiming.LogReplies
                if($acceptedBeforePose){. $finishView}
                # When a direct reply has already landed, include a due
                # camera in this pose batch even if it only became due
                # during preparation. Never wait on a camera to send a pose.
                $sampleAt=if($viewTiming.DirectReplies -and !$viewTiming.LogReplies){$stopwatch.Elapsed.TotalMilliseconds}else{$elapsed}
                $startView=!$pauseViews -and $null -eq $pendingViewRequest -and $sampleAt-$wire.LastViewAt -ge $viewInterval
                if($startView -and $stepCadence -and $sampleAt-$wire.LastViewAt -lt 20){$viewTiming.AdvancedTurnViews++}
                if($measureStarts){
                    $departureWindow=if($stepCadence -and $pose -and $viewTiming.DirectReplies -and !$viewTiming.LogReplies -and
                        $pose.PSObject.Properties['grounded_start']){
                        $stepCadence.DepartureWindow($sampleAt,$pose.source_ms,($parts.Count -eq 1),($null -ne $pendingViewRequest))
                    }
                }
                if(!$pauseViews -and $stepCadence -and $pose -and $viewTiming.DirectReplies -and !$viewTiming.LogReplies){
                    # A start can use 10 ms of prior slack, or up to one full
                    # interval from genuine rest on a confirmed, solitary
                    # ground start. Straight steps may spend up to 3 ms
                    # beyond the usual 10 ms reserve.
                    # Always observe motion, even when an older reply is due.
                    $ordinary=$pose.perspective_request -eq 0 -and !$pose.gliding -and
                        [Math]::Abs($pose.eyeHeight-1.62) -lt .0001 -and
                        !$pose.PSObject.Properties['lifecycle'] -and !$pose.PSObject.Properties['falling'] -and
                        !$pose.PSObject.Properties['riptide'] -and !$mount
                    if($stepCadence.Pair($sampleAt,$pose.source_ms,$pose.position.x,$pose.position.y,$pose.position.z,$ordinary,($parts.Count -eq 1),
                       ($WorldBlocks -and !$pendingViewRequest -and $pose.PSObject.Properties['grounded_start'])) -and
                       !$pendingViewRequest -and !$startView){
                        $startView=$true
                        if($stepCadence.JoinedWalk){$viewTiming.JoinedWalkViews++}
                        else{$viewTiming.AdvancedStepViews++}
                    }
                }elseif(!$pauseViews -and !$startView -and $stepCadence -and !$pendingViewRequest -and !$parts.Count -and
                    $viewTiming.DirectReplies -and !$viewTiming.LogReplies -and $sampleAt-$wire.LastViewAt -ge $stepCadence.FollowInterval){
                    # The stride was sent alone. Its HTTP response and any earlier
                    # camera acknowledgement have now completed. Never advance a
                    # mutation or use the same credit on the next dispatch.
                    $startView=$true;$viewTiming.AdvancedFollowViews++
                }
                $viewCall=''
                # Only the mapped, server-confirmed ground start may carry
                # its own sequence. Preserve the normal camera schedule.
                $leadStart=!$pauseViews -and $pose -and $stepCadence -and $stepCadence.StartsWalk -and $WorldBlocks -and
                    $pose.PSObject.Properties['grounded_start'] -and !$pose.PSObject.Properties['riptide'] -and
                    !$mount -and $viewTiming.DirectReplies -and
                    !$viewTiming.LogReplies -and $parts.Count -eq 1
                if($leadStart -and !$startView){
                    # One pose, no new view. The tools callback can apply
                    # its first fraction if there is no deferred camera.
                    $parts[0]=RejectWrapper (ConvertTo-GameplayMovementPoseCommand $run $pose $true $true)
                }
                if($startView){
                    $viewSequence++;$wire.RequestedUtc=$null;$wire.ViewHttpCompletedUtc=0L;$wire.ViewHttpElapsedMs=0.0
                    # Timing observations never participate in expiry/authority.
                    # FirstLogBytes can precede this ACK (for example pose logs);
                    # ViewReceiptParsed identifies the matching sequence exactly.
                    $wire.Timing=New-ViewTiming
                    $aimArgument=if($BlocksState -or $WorldBlocks){',true'}else{''}
                    if($leadStart){$aimArgument+=",$([long]$pose.seq)"}
                    $viewCall="MineCome.GameplayMovementSample('$run',$viewSequence$aimArgument)"
                    $previousViewAt=$wire.LastViewAt
                    $parts.Add((RejectWrapper $viewCall));$wire.LastViewAt=$elapsed
                }
                $dispatchAt=$stopwatch.Elapsed.TotalMilliseconds
                if($parts.Count){
                    if($pose -and $cameraTiming){
                        Send $parts.ToArray() $viewCall -PreparedPose $pose -BatchUtc ([DateTimeOffset]::UtcNow.ToUnixTimeMilliseconds())
                    }else{Send $parts.ToArray() $viewCall}
                    if($wire.DispatchCancelled){break}
                    if($wire.RecheckInput){
                        # The reserved query was never sent. Reuse its ID and
                        # resume the full validation path, including expiry.
                        $wire.RecheckInput=$false;$wire.Timing=$null
                        $viewSequence--;$wire.LastViewAt=$previousViewAt
                        continue movementPass
                    }
                    if($pose){
                        if($recentPoses.Count -eq 12){$null=$recentPoses.Dequeue()}
                        $recentPoses.Enqueue($pose)
                        # A skipped, aerial or lifecycle sample cannot establish a dismount.
                        if($mount){$lastMount=$mount}
                        elseif($lastMount -and !$pose.gliding -and !$pose.PSObject.Properties['falling'] -and
                            !$pose.PSObject.Properties['riptide'] -and !$pose.PSObject.Properties['lifecycle']){$lastMount=$null}
                        $sequence=[long]$pose.seq;$source=[double]$pose.source_ms;$poses++;$lastPoseUtc=[long]$pose.utc_ms;$lastPoseAt=$elapsed
                        # Count scheduling decisions, including batches that
                        # the encoded URL limit later splits into two calls.
                        if($startView){
                            $viewTiming.PosesWithView++
                            if($acceptedBeforePose){$viewTiming.JoinedAfterReply++}
                        }
                        elseif(!$pendingViewRequest -and $viewInterval-($sampleAt-$wire.LastViewAt) -le 3){
                            $viewTiming.PosesJustBeforeView++
                        }
                    }
                }
                $dispatchMs=$stopwatch.Elapsed.TotalMilliseconds-$dispatchAt
                if($startView -and $viewTiming.LastSkippedView -ne $viewSequence){$pendingViewRequest=Capture-ViewRequest $utc $dispatchMs}
                if($poses -gt 0 -and $elapsed-$lastPoseAt -gt 350){throw 'Gameplay guest pose expired.'}
                $requestView=$null -ne $pendingViewRequest
                $until=if($requestView){$pendingViewRequest.DeadlineAt}else{$stopwatch.Elapsed.TotalMilliseconds}
                do{
                    $receiptFailure=Accept-MovementReceipts @(Receipts)
                    if($receiptFailure){throw $receiptFailure}
                    if($wire.RequirePoseAfter){continue movementPass}
                    if($requestView -and $viewSequence -eq 1 -and $viewTiming.DiscardedAttach){
                        $pendingViewRequest=$null;$wire.Timing=$null
                        continue movementPass
                    }
                    if($requestView -and -not $pendingViewRequest.Receipt -and -not $Token.IsCancellationRequested -and $stopwatch.Elapsed.TotalMilliseconds -ge $until){throw 'Native gameplay camera acknowledgement expired.'}
                    if($requestView -and $pendingViewRequest.Receipt){. $finishView}
                    if(-not $requestView){break}
                    # Flight must not wait for a camera ACK before asking native
                    # collision. Reuse this sole console owner and its identity
                    # gate; reserve the full 150 ms HTTP timeout plus polling room
                    # inside the original camera deadline. This request also
                    # flushes pending native log lines. Never renew either UTC.
                    if($CombatState -and -not $Token.IsCancellationRequested -and $until-$stopwatch.Elapsed.TotalMilliseconds -ge 165){
                        $volley=''
                        $urgent=Get-GameplayCombatUrgentCommands $CombatState ([DateTimeOffset]::UtcNow.ToUnixTimeMilliseconds()) -SeparateVolley ([ref]$volley)
                        if($urgent -or $volley){
                            if($urgent -and $volley){Send @((RejectWrapper $urgent),(RejectWrapper $volley))}
                            elseif($volley){Send (RejectWrapper $volley)}
                            else{Send (RejectWrapper $urgent)}
                            $pendingViewRequest.LastFlushAt=$stopwatch.Elapsed.TotalMilliseconds
                            continue
                        }
                    }
                    # Perspective reset/readback can acknowledge from a later
                    # engine timer, after the original console flush. Delimit
                    # that buffered line without resampling, renewing its UTC
                    # or extending the existing acknowledgement deadline.
                    # Check again if a complete line might have arrived while
                    # processing other work. The cursor never consumes a partial
                    # line, and a delimiter must not add an extra polling sleep.
                    $quickPoll=$WorldBlocks -and $stopwatch.Elapsed.TotalMilliseconds -lt $pendingViewRequest.QuickPollUntil
                    if($quickPoll -and $log.Length -ne $cursor.LastLength){continue}
                    # The direct channel can produce the first moving camera
                    # on the next engine tick. Do not block it behind a log
                    # delimiter unless the direct reply really is late.
                    $directWait=$directFile -and $viewTiming.DirectReplies -and !$viewTiming.LogReplies
                    # The camera HTTP call has finished, but Lua can still be
                    # waiting for the next game timer. Leave time for a normal
                    # request, keeping the same pending camera and deadline.
                    # Re-enter all pose, terrain and damage checks. A missed
                    # hint adds no wait and never replaces the receipt poll.
                    if($directWait -and $poseSignal -and $until-$stopwatch.Elapsed.TotalMilliseconds -ge 165 -and
                       $poseSignal.TryTake()){continue movementPass}
                    $flushInterval=if($directWait){24}elseif($quickPoll){6}else{15}
                    if(-not $Token.IsCancellationRequested -and $stopwatch.Elapsed.TotalMilliseconds-$pendingViewRequest.LastFlushAt -ge $flushInterval){
                        Send "System.LogAlways('[MineComeGameplayViewFlush] $run')"
                        $pendingViewRequest.LastFlushAt=$stopwatch.Elapsed.TotalMilliseconds
                        continue
                    }
                    if($directWait -and $staged.Signal -and $poseSignal -and $until-$stopwatch.Elapsed.TotalMilliseconds -ge 167){
                        # A first stride arriving inside this two millisecond
                        # wait need not sit behind the next file poll. The same
                        # request, cutoff and cancellation still own dispatch.
                        if($poseSignal.WaitForCamera($staged.Signal.Arrival,2) -and
                           $until-$stopwatch.Elapsed.TotalMilliseconds -ge 165){continue movementPass}
                        continue
                    }
                    if($directWait -and $staged.Signal -and $staged.Signal.WaitAfterResponse(2)){continue}
                    if($quickPoll){Wait-GameplayMovementTick $cancelWait 2}
                    else{Wait-GameplayMovementTick $cancelWait 5}
                }while($stopwatch.Elapsed.TotalMilliseconds -lt $until -and -not $Token.IsCancellationRequested)
                if($requestView -and -not $Token.IsCancellationRequested){throw 'Native gameplay camera acknowledgement expired.'}
                Publish
                # A prefetched camera query already has its original deadline.
                # Return through the outer pose/cancellation pass immediately;
                # its pending-receipt loop retains a bounded polling wait.
                # Allow the next pose/terrain read to start just before the
                # direct sample is due. A turn can use prior dispatch slack.
                # Never spin or hold an available pose for a view.
                if($null -eq $pendingViewRequest){
                    $idleMs=10
                    if(!$pauseViews -and $viewTiming.DirectReplies -and !$viewTiming.LogReplies){
                        $nextInterval=if($stepCadence){[math]::Min([double]$viewInterval,$stepCadence.FollowInterval)}else{$viewInterval}
                        $left=$wire.LastViewAt+$nextInterval-$stopwatch.Elapsed.TotalMilliseconds
                        # A validated idle snapshot now makes this pass fast
                        # enough to dispatch the pose before the view is due.
                        # Wake 1 ms early to batch both on the first pass.
                        $idleMs=if($left -le 0){0}else{[math]::Clamp([int][math]::Ceiling($left-1),1,10)}
                        if($stepCadence -and $poseSignal -and $poseSignal.PreciseWait -and
                           !($directCombat -and $CombatState.Projectiles.Pending)){
                            $reserve=$stepCadence.IdleMilliseconds($stopwatch.Elapsed.TotalMilliseconds)
                            if($reserve -gt $idleMs){$idleMs=$reserve;$viewTiming.IdleFrameWaits++}
                        }
                    }
                    if($directCombat -and $CombatState.Projectiles.Pending -and !$CombatState.Projectiles.LogReplies){
                        $idleMs=[math]::Min(2,$idleMs)
                    }
                    if($idleMs -gt 0){
                        if(!$pauseViews -and $poseSignal -and $stepCadence -and $viewTiming.DirectReplies -and !$viewTiming.LogReplies){
                            $poseSignal.WaitBetweenViews($Exchange.WalkReady,$idleMs,$stopwatch.Elapsed.TotalMilliseconds-$wire.LastViewAt,$nextInterval)
                        }elseif($poseSignal -and $viewTiming.DirectReplies -and !$viewTiming.LogReplies){$poseSignal.Wait($idleMs)}
                        else{Wait-GameplayMovementTick $cancelWait $idleMs}
                    }
                }
            }
        }catch{$failure=$_.Exception.Message}
        finally{
            $stage='stopping'
            $cameraConnection.Dispose()
            $viewTiming.CameraHttpRequests=$cameraConnection.Requests
            $viewTiming.CameraConnections=$cameraConnection.Connections
            $viewTiming.DuplicatePoses=$lastValidated.Skipped
            if($started){
                if($dialogue){
                    $dialogue.Closing=$true
                    if($dialogue.Token){
                        try{Send "MineCome.GameplayDialogueEnd('$run')"}catch{if(!$failure){$failure=$_.Exception.Message}}
                    }
                }
                $blocksStarted=$BlocksState -and $BlocksState.BeginSent
                $terrainStarted=$TerrainState -and $TerrainState.BeginSent
                $combatStarted=$CombatState -and $CombatState.BeginSent
                # Each subsystem stops independently; combat must stop before its movement authority.
                if($combatStarted){try{Send (RejectWrapper (Get-GameplayCombatStopCommand $CombatState))}catch{if(-not $failure){$failure=$_.Exception.Message}}}
                # A failed block request must never skip the movement stop.
                if($blocksStarted){try{Send (RejectWrapper (Get-GameplayBlocksStopCommand $BlocksState))}catch{if(-not $failure){$failure=$_.Exception.Message}}}
                if($terrainStarted){try{Send (RejectWrapper (Get-GameplayTerrainStopCommand $TerrainState))}catch{if(-not $failure){$failure=$_.Exception.Message}}}
                if($hudStarted){try{Send (RejectWrapper "MineCome.GameplayHudEnd('$run')")}catch{if(-not $failure){$failure=$_.Exception.Message}}}
                try{Send (RejectWrapper "MineCome.GameplayMovementEnd('$run')")}catch{if(-not $failure){$failure=$_.Exception.Message}}
                try{
                # Owned block removal retries may take two seconds. Keep the
                # receipt reader alive through that full native cleanup lease.
                $until=$stopwatch.Elapsed.TotalMilliseconds+$(if($blocksStarted){2500}else{750})
                $lastCleanupFlush=$stopwatch.Elapsed.TotalMilliseconds
                do{
                    foreach($r in @(Receipts)){if($r.event -ceq 'terminal'){$terminal=$r}}
                    if($terminal -and (-not $hudStarted -or $hud.Terminal) -and (-not $blocksStarted -or $BlocksState.Terminal) -and (-not $terrainStarted -or $TerrainState.Terminal) -and (-not $combatStarted -or $CombatState.Terminal)){break}
                    # The timer emits block cleanup after End's synchronous
                    # flush. KCD can leave its latest line unterminated until
                    # the next log message; solicit that delimiter explicitly.
                    if($stopwatch.Elapsed.TotalMilliseconds-$lastCleanupFlush -ge 100){
                        try{Send "System.LogAlways('[MineComeGameplayCleanupFlush] $run')"}catch{if(-not $failure){$failure=$_.Exception.Message}}
                        $lastCleanupFlush=$stopwatch.Elapsed.TotalMilliseconds
                    }
                    Start-Sleep -Milliseconds 10
                }while($stopwatch.Elapsed.TotalMilliseconds -lt $until)
                if(-not $terminal -and -not $failure){$failure='Native gameplay terminal acknowledgement missing.'}
                # The HUD lease can report the secondary loss first. Preserve
                # the actual movement stop reason from the terminal receipt.
                if($terminal -and $failure -ceq 'Native stats visibility lease ended: movement_stopped' -and
                   $terminal.result -and $terminal.result -cne 'explicit_stop'){
                    $failure='Native gameplay movement stopped: '+[string]$terminal.result
                }
                if($terminal -and -not $failure){
                    if($terminal.result -cne 'explicit_stop' -or $terminal.active -isnot [bool] -or $terminal.active){$failure='Native gameplay cleanup acknowledgement differs: '+[string]$terminal.result}
                    elseif($WorldBlocks){
                        foreach($field in @('camera_override_changed','camera_restored','body_visible_baseline_owned','body_restore_dispatched','body_hidden')){
                            if(-not $terminal.PSObject.Properties[$field] -or $terminal.$field -isnot [bool]){$failure='Native gameplay camera/body cleanup proof missing.';break}
                        }
                        if(-not $failure -and $terminal.camera_override_changed -and -not $terminal.camera_restored){$failure='Native gameplay camera cleanup incomplete.'}
                        if(-not $failure -and $terminal.body_visible_baseline_owned -and (-not $terminal.body_restore_dispatched -or $terminal.body_hidden)){$failure='Native gameplay body cleanup incomplete.'}
                    }
                }
                if($hudStarted -and -not $failure){
                    $h=$hud.Terminal
                    if(-not $h -or $h.active -isnot [bool] -or $h.active -or $h.restored -isnot [bool] -or -not $h.restored -or $h.original_visible -isnot [bool] -or $h.current_visible -isnot [bool] -or $h.current_visible -ne $h.original_visible -or ($hud.Begin -and $h.original_visible -ne $hud.Begin.original_visible)){$failure='Native stats visibility was not restored.'}
                }
                if($hudStarted -and -not $failure){
                    if(!$hud.Begin -or @($h.clips).Count -ne @($hud.Begin.clips).Count){$failure='Native HUD restoration receipt is incomplete.'}
                    else{for($i=0;$i -lt @($h.clips).Count;$i++){
                        $c=$h.clips[$i];$b=$hud.Begin.clips[$i]
                        if($c.clip -cne $b.clip -or $c.original_visible -isnot [bool] -or $c.current_visible -isnot [bool] -or $c.original_visible -ne $b.original_visible -or $c.current_visible -ne $b.original_visible -or $c.restored -isnot [bool] -or -not $c.restored){$failure='Native stats/equipment visibility was not restored.';break}
                    }}
                }
                if($combatStarted -and -not (Get-GameplayCombatHostState $CombatState).CleanupComplete -and -not $failure){$failure='Native combat cleanup incomplete.'}
                if($blocksStarted -and -not (Get-GameplayBlocksHostState $BlocksState).CleanupComplete -and -not $failure){$failure='Native block cleanup incomplete.'}
                if($terrainStarted -and -not (Get-GameplayTerrainHostState $TerrainState).CleanupComplete -and -not $failure){$failure='Native terrain cleanup incomplete.'}
            }catch{if(-not $failure){$failure=$_.Exception.Message}}}
            if($dialogue){Close-GameplayDialogueState $dialogue}
            if($log){$log.Dispose()}
            if($TerrainState -and $TerrainState.Known -is [IDisposable]){$TerrainState.Known.Dispose()}
            if($poseSignal){$viewTiming.PoseWake=$poseSignal.Counters();$poseSignal.Dispose()}
            if($staged.Signal){$staged.Signal.Dispose()}
            Clear-CameraStaging
            if([IO.File]::Exists($temp)){[IO.File]::Delete($temp)}
            if([IO.File]::Exists($aimTemp)){[IO.File]::Delete($aimTemp)}
            if([IO.File]::Exists($respawnTemp)){[IO.File]::Delete($respawnTemp)}
            if($cameraTiming){
                $viewTiming.Run=$cameraTiming.Run()
                $viewTiming.Pose=$cameraTiming.Pose()
                $walkPath=Join-Path (Split-Path -Parent $PoseFile) 'courtyard-walk.json'
                # A missing or malformed optional receipt must never break cleanup.
                # The evidence replay verifies the exact window against the guest.
                if([IO.File]::Exists($walkPath)){
                    try{
                        if(!([IO.File]::GetAttributes($walkPath) -band [IO.FileAttributes]::ReparsePoint)){
                            $walk=Read-GameplayAimSnapshot $walkPath
                            if($walk.run -ceq $run){$viewTiming.Walk=$cameraTiming.Walk($walk.started_utc_ms,$walk.ended_utc_ms)}
                        }
                    }catch{$viewTiming.Walk=$null}
                }
            }
            if($Exchange){
                $viewTiming.Exchange=$Exchange.Counters()
                try{$Exchange.SaveLast($aimFile,$ViewFile)}catch{if(!$failure){$failure='Camera archive failed: '+$_.Exception.Message}}
                if($CombatState -and $CombatState.Projectiles.Exchange){
                    try{$Exchange.SaveProjectiles($CombatState.Projectiles.SnapshotFile,$CombatState.Projectiles.HostFile)}
                    catch{if(!$failure){$failure='Projectile archive failed: '+$_.Exception.Message}}
                }
            }
            $stage='stopped';Publish $true
        }
    }
}
function Start-GameplayMovementHost {
    param($Context,[string]$Run,[string]$WorldId,$Patch,[string]$PoseFile,[string]$ViewFile,[long]$ExpiresUtcMs,$Bounds,[switch]$Blocks,[switch]$Explore,[string]$TerrainCacheFile,[switch]$Flight,[switch]$WorldBlocks,[switch]$Combat,[switch]$NoCreativeRetaliation,[ValidateRange(0,1)][int]$InitialTerrainRadius=0,[switch]$HideNativeVitals,$Exchange=$null,[switch]$Scenery,[switch]$MeasureStartFocus,[switch]$Dialogue)
    if($Dialogue -and (!$Combat -or !$Explore -or !$HideNativeVitals)){throw 'Native dialogue requires full gameplay movement and HUD ownership.'}
    if($Exchange -and (!$WorldBlocks -or $Exchange.Run -cne $Run)){throw 'Gameplay exchange run differs.'}
    if($Combat){$WorldBlocks=$true}
    if($Flight -or $WorldBlocks){$Blocks=$true}
    if($Scenery -and !$Explore){throw 'Scenery sampling requires an owned exploration session.'}
    if($InitialTerrainRadius -gt 0 -and -not $Explore){throw 'Initial terrain capture requires Explore and its owned terrain cache.'}
    if($Explore){$Blocks=$true;if(-not $TerrainCacheFile){throw 'Explore requires the owned terrain cache path.'}}
    $root=$Context.ProjectRoot
    if($Run -cnotmatch '^[0-9a-f]{32}$' -or $WorldId -cnotmatch '^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$' -or $Patch.Run -cnotmatch '^[0-9a-f]{32}$' -or $Patch.Hash -cnotmatch '^[0-9a-f]{64}$'){throw 'Invalid gameplay host identity.'}
    $now=[DateTimeOffset]::UtcNow.ToUnixTimeMilliseconds();if($ExpiresUtcMs-$now -lt 1000 -or $ExpiresUtcMs-$now -gt 86400000){throw 'Gameplay host expiry differs.'}
    $PoseFile=Resolve-HudMovementEvidencePath $PoseFile $root;$ViewFile=Resolve-HudMovementEvidencePath $ViewFile $root
    $respawnFile=Join-Path (Split-Path -Parent $PoseFile) 'respawn-ack.json'
    if([IO.File]::Exists($respawnFile) -or [IO.File]::Exists($respawnFile+'.'+$Run+'.tmp')){throw 'Gameplay host respawn path already exists.'}
    if([IO.File]::Exists($ViewFile) -or [IO.File]::Exists($ViewFile+'.'+$Run+'.tmp')){throw 'Gameplay host view path already exists.'}
    $aimFile=Join-Path (Split-Path -Parent $ViewFile) 'gameplay-aim.json'
    if($Blocks -and ([IO.File]::Exists($aimFile) -or [IO.File]::Exists($aimFile+'.'+$Run+'.tmp'))){throw 'Gameplay host aim path already exists.'}
    if((Get-FileHash -LiteralPath $Patch.Path).Hash -ine $Patch.Hash){throw 'Gameplay capture changed.'}
    if(-not $Bounds){$Bounds=Get-GameplayMovementBounds $Patch}
    if($Explore){$c=$Patch.Data.center;$Bounds=[pscustomobject]@{MinX=[double]$c.x-8195.69;MaxX=[double]$c.x+8195.69;MinY=[double]$c.y-8195.69;MaxY=[double]$c.y+8195.69;MinZ=[double]$c.z-121;MaxZ=[double]$c.z+253}}
    if($Blocks){$Bounds.MaxZ=[Math]::Max($Bounds.MaxZ,[double]$Patch.Data.center.z+19)}
    foreach($name in @('MinX','MaxX','MinY','MaxY','MinZ','MaxZ')){if(-not(Test-GameplayHostNumber $Bounds.$name)){throw 'Invalid gameplay coverage bounds.'}}
    $probe=New-MineComeProbeRun $Context 'gameplay-movement' (Join-Path $root 'kcd2/gameplay/movement_session.lua') 'GameplayMovementBegin'
    if($HideNativeVitals){$null=New-MineComeProbeRun $Context 'gameplay-hud-visibility' (Join-Path $root 'kcd2/gameplay/hud_session.lua') 'GameplayHudBegin'}
    if($Dialogue){$null=New-MineComeProbeRun $Context 'gameplay-dialogue' (Join-Path $root 'kcd2/gameplay/dialogue_session.lua') 'GameplayDialogueRequest'}
    if($Dialogue){$null=New-MineComeProbeRun $Context 'gameplay-portrait' (Join-Path $root 'kcd2/gameplay/dialogue_portrait.lua') 'GameplayDialoguePortrait'}
    if($Dialogue){$null=New-MineComeProbeRun $Context 'gameplay-outfit' (Join-Path $root 'kcd2/gameplay/outfit_session.lua') 'GameplayOutfitSample'}
    $evidenceDirectory=Split-Path -Parent $PoseFile
    $terrainState=if($Explore){New-GameplayTerrainHost -Context $Context -Run $Run -WorldId $WorldId -Patch $Patch -CacheFile $TerrainCacheFile -AdmissionFile (Join-Path $evidenceDirectory 'terrain-admission.json') -AckFile (Join-Path $evidenceDirectory 'terrain-ack.json') -ExpiresUtcMs $ExpiresUtcMs -InitialTerrainRadius $InitialTerrainRadius -Scenery:$Scenery}else{$null}
    $blocksState=if($Blocks -and -not $WorldBlocks){New-GameplayBlocksHost -Context $Context -Run $Run -WorldId $WorldId -Patch $Patch -SnapshotFile (Join-Path $evidenceDirectory 'gameplay-blocks.json') -ExpiresUtcMs $ExpiresUtcMs -TerrainState $terrainState}else{$null}
    $identity=[pscustomobject]@{Run=$Run;WorldId=$WorldId;Pid=$Context.GamePid;Start=$Context.GameStartedUtc.ToFileTimeUtc().ToString();PatchRun=$Patch.Run;PatchHash=$Patch.Hash}
    if($MeasureStartFocus){$identity|Add-Member -NotePropertyName MeasureStartFocus -NotePropertyValue $true}
    if($Dialogue){$identity|Add-Member -NotePropertyName Dialogue -NotePropertyValue $true}
    if($WorldBlocks){
        $cameraDirectory=New-GameplayViewChannel $ViewFile $root $Run
        if($cameraDirectory){$identity|Add-Member -NotePropertyName CameraDirectory -NotePropertyValue $cameraDirectory}
    }
    $combatState=if($Combat){New-GameplayCombatHost -Context $Context -Identity $identity -Directory $evidenceDirectory -ExpiresUtcMs $ExpiresUtcMs}else{$null}
    if($combatState){$combatState.NoCreativeRetaliation=[bool]$NoCreativeRetaliation}
    if($Dialogue -and $combatState){
        $combatState.TalkEnabled=$true
        $combatState.OutfitEnabled=$true
        $combatState.ActorNames=Read-GameplayDialogueNames $Context.GameRoot $Context.GameLog
    }
    if($combatState -and $Exchange){$combatState.Projectiles.Exchange=$Exchange}
    if($combatState){Initialize-MineComeProbeRun $Context $combatState.Probe;Initialize-MineComeProbeRun $Context $combatState.Incoming.Probe}
    if($WorldBlocks){$identity|Add-Member -NotePropertyName CameraOrigin -NotePropertyValue ([pscustomobject]@{x=[double]$Patch.Data.center.x;y=[double]$Patch.Data.center.y;z=[double]$Patch.Data.center.z-64.0})}
    if($WorldBlocks -and $Explore){$identity|Add-Member -NotePropertyName ExploreCamera -NotePropertyValue $true}
    if($WorldBlocks -and -not $Explore){$identity|Add-Member -NotePropertyName RespawnCoverage -NotePropertyValue @(Get-GameplayRespawnCoverage $Patch)}
    $shared=[Collections.Concurrent.ConcurrentDictionary[string,object]]::new([StringComparer]::Ordinal)
    $shared['Snapshot']=[pscustomobject]@{Stopped=$false;Failure=$null;Stage='starting';PoseCount=0L;ViewCount=0L;LastPoseSequence=0L;LastPoseUtcMs=0L;RequestCount=0L;MaxRequestPathLength=0;LastDispatch=$null;ViewTiming=$null;Begin=$null;Terminal=$null;LastView=$null;Hud=$null;Dialogue=$null;Blocks=$null;Terrain=$null;Combat=$null}
    $cancellation=[Threading.CancellationTokenSource]::new();$runspace=[RunspaceFactory]::CreateRunspace();$pipeline=[PowerShell]::Create()
    try{
        $runspace.Open();$pipeline.Runspace=$runspace
        $null=$pipeline.AddScript((Get-GameplayMovementWorker).ToString()).AddArgument($Context).AddArgument($identity).AddArgument($Bounds).AddArgument($PoseFile).AddArgument($ViewFile).AddArgument($ExpiresUtcMs).AddArgument((Get-Item -LiteralPath $Context.GameLog).Length).AddArgument($shared).AddArgument($cancellation.Token).AddArgument($root).AddArgument($blocksState).AddArgument($terrainState).AddArgument([bool]$Flight).AddArgument([bool]$WorldBlocks).AddArgument($combatState).AddArgument([bool]$HideNativeVitals).AddArgument($Exchange)
        $async=$pipeline.BeginInvoke()
        return [pscustomobject]@{Runspace=$runspace;PowerShell=$pipeline;Async=$async;Shared=$shared;Cancellation=$cancellation;Probe=$probe;Final=$null;Disposed=$false;Bounds=$Bounds;Identity=$identity}
    }catch{$cancellation.Cancel();$pipeline.Dispose();$runspace.Dispose();$cancellation.Dispose();throw}
}
function Get-GameplayMovementHostState($Session){
    if($Session.Final){return $Session.Final};$snapshot=$Session.Shared['Snapshot']
    if($Session.Async.IsCompleted -and -not $snapshot.Stopped){throw 'Gameplay host worker ended without cleanup evidence.'}
    return $snapshot
}
function Stop-GameplayMovementHost($Session){
    if($Session.Final){return $Session.Final}
    $Session.Cancellation.Cancel()
    if(-not $Session.Async.AsyncWaitHandle.WaitOne(4000)){throw 'Gameplay host worker did not finish bounded cleanup.'}
    $errorText=$null;try{$null=$Session.PowerShell.EndInvoke($Session.Async)}catch{$errorText=$_.Exception.Message}
    $s=$Session.Shared['Snapshot'];if(-not $errorText -and $Session.PowerShell.Streams.Error.Count -gt 0){$errorText=[string]$Session.PowerShell.Streams.Error[0]}
    $Session.Final=[pscustomobject]@{Stopped=$s.Stopped;Failure=$(if($s.Failure){$s.Failure}else{$errorText});Stage=$s.Stage;PoseCount=$s.PoseCount;ViewCount=$s.ViewCount;LastPoseSequence=$s.LastPoseSequence;LastPoseUtcMs=$s.LastPoseUtcMs;RequestCount=$s.RequestCount;MaxRequestPathLength=$s.MaxRequestPathLength;LastDispatch=$s.LastDispatch;ViewTiming=$s.ViewTiming;LastDisplacements=if($s.PSObject.Properties['LastDisplacements']){$s.LastDisplacements}else{$null};Begin=$s.Begin;Terminal=$s.Terminal;LastView=$s.LastView;Hud=$s.Hud;Dialogue=$(if($s.PSObject.Properties['Dialogue']){$s.Dialogue});Blocks=$s.Blocks;Terrain=$s.Terrain;Combat=$s.Combat;ResourcesClosed=$true}
    $Session.PowerShell.Dispose();$Session.Runspace.Dispose();$Session.Cancellation.Dispose();$Session.Disposed=$true
    $Session.Final|ConvertTo-Json -Depth 8|Set-Content -LiteralPath (Join-Path $Session.Probe.Directory 'verification.json') -Encoding utf8NoBOM
    return $Session.Final
}
