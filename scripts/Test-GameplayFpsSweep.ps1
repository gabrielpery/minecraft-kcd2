#Requires -Version 7.3
# Synthetic receipts exercise the offline calculation, including a local midnight.
[CmdletBinding()]
param()
$ErrorActionPreference='Stop'
Set-StrictMode -Version Latest
. (Join-Path $PSScriptRoot 'GameplayHudProfile.ps1')
$run=[guid]::NewGuid().ToString('N')
$dir=Resolve-MineComeGameplayPath (Join-Path $script:mcGameplayRoot "runtime/test-rate-$run") -InRuntime
$null=New-Item -ItemType Directory -Path $dir
function Write-Fixture([string]$Name,$Value){
    $Value | ConvertTo-Json -Depth 8 -Compress | Set-Content -LiteralPath (Join-Path $dir $Name) -Encoding utf8NoBOM
}
function Measure-Fixture {& (Join-Path $PSScriptRoot 'Measure-GameplayFpsSweep.ps1') -EvidenceDirectory $dir}
try {
    Write-Fixture 'verification.json' @{result='passed';normal_client_exit=$true;run=$run;smoke_seconds=54}
    $session=@{
        run=$run;world_id=[guid]::NewGuid().ToString();failure=$null;controls_released=$true;normal_shutdown_requested=$true;producer_finished=$true
        producer_failure=$null;input_events_applied=0;capture=@{pending_slots=0;render_paced_fps_sweep=@(0)}
        movement=@{source_pauses=0;held_source_pauses=0;cleanup_complete=$true}
    }
    $start=([datetimeoffset]::new([datetime]'2026-12-14T23:59:54')).ToUnixTimeMilliseconds()
    $markers=foreach($t in 3,8,13,18){@{mark=$t;frame=80*$t;seconds=$t}}
    $pan=@{
        run=$run;phase=1;fps_limit=0;walking=$true;guest_fps=135
        first=@{utc=$start;seq=50};last=@{utc=$start+15000;seq=2075}
        pan=@{tag=$run;markers=$markers;fps=80}
    }
    $rate=@{
        run=$run;phase=1;fps_limit=0;start_utc_ms=$start;end_utc_ms=$start+15000;elapsed_ms=15000
        renders=2040;draws=2040;published=2025;orientation_samples=2025;draw_p50_ms=10;draw_p95_ms=17
        publish_p50_ms=12;publish_p95_ms=18;orientation_publish_p50_ms=23;orientation_publish_p95_ms=32
    }
    $log=foreach($t in -4,1,6,11,16){
        $stamp=[datetimeoffset]::FromUnixTimeMilliseconds($start+1000*$t).LocalDateTime.ToString('HH:mm:ss:fff',[cultureinfo]::InvariantCulture)
        $n=80*($t+4)
        $counters=@{event='counters';run=$run;submitted=$n;uploaded=75*($t+4)}
        $depth=@{event='host_depth';run=$run;strict_fallback=0;considered=$n;composited=$n;reprojected=$n;no_sample=0;bad_view=0;bad_source=0}
        foreach($item in $counters,$depth){"$stamp | [MineComeHudInput] $($item|ConvertTo-Json -Compress)"}
    }
    Set-Content -LiteralPath (Join-Path $dir 'native-hud.log') -Value $log -Encoding utf8NoBOM
    Write-Fixture 'gameplay-session.json' $session
    Write-Fixture 'rate-pan-1.json' $pan
    Write-Fixture 'courtyard-rate-1.json' $rate
    $ok=Measure-Fixture
    if($ok.kcd_fps -ne 80 -or $ok.render_fps -ne 136 -or $ok.published_fps -ne 135 -or
       $ok.upload_fps -ne 75 -or $ok.native_seconds -ne 10 -or $ok.considered -ne 800 -or
       $ok.skipped_world_frames -ne 0 -or $ok.orientation_publish_p95_ms -ne 32){
        throw 'Synthetic frame rates, native interval or camera age differ.'
    }

    try{
        $null=& (Join-Path $PSScriptRoot 'Measure-GameplayFpsSweep.ps1') -EvidenceDirectory $dir -CompareWith $dir
        throw 'Used a run as its own reference.'
    }catch{if($_.Exception.Message -notlike '*distinct trials*'){throw}}

    if($null -ne $ok.server_cpu_ms_per_tick){throw 'Missing CPU data was reported as a measurement.'}
    $rate.threads=@{server_ticks=300;server_cpu_ns=900000000;render_cpu_ns=4080000000;simulation_chunks=12;view_chunks=12}
    Write-Fixture 'courtyard-rate-1.json' $rate
    $measured=Measure-Fixture
    if($measured.server_tps -ne 20 -or $measured.server_cpu_ms_per_tick -ne 3 -or $measured.render_cpu_ms_per_frame -ne 2){
        throw 'Thread CPU conversion differs.'
    }
    $cases=@(
        @($rate.threads,'server_ticks',0,'Invalid thread counters'),
        @($rate.threads,'server_cpu_ns',-1,'Invalid thread counters'),
        @($rate.threads,'render_cpu_ns',16000000000,'Invalid thread counters'),
        @($rate.threads,'simulation_chunks',4,'Invalid thread counters'),
        @($rate.threads,'view_chunks','12','Invalid thread counters'),
        @($rate,'fps_limit',120,'identity or limit'),
        @($pan,'run',('0'*32),'identity or limit'),
        @($rate,'draw_p50_ms',1010,'Invalid draw ages'),
        @($rate,'start_utc_ms',($start+801),'clocks or sequences'),
        @($markers[0],'frame',241,'Engine rate differs'),
        @($rate,'orientation_samples',2026,'frame counts disagree'),
        @($rate,'published',2500,'frame counts disagree'),
        @($pan,'walking',$false,'Unexpected pan'),
        @($session.capture,'pending_slots',1,'incomplete rate comparison')
    )
    foreach($case in $cases){
        $object,$key,$bad,$expected=$case
        $old=$object[$key]
        $object[$key]=$bad
        Write-Fixture 'gameplay-session.json' $session
        Write-Fixture 'rate-pan-1.json' $pan
        Write-Fixture 'courtyard-rate-1.json' $rate
        $object[$key]=$old
        try {Measure-Fixture | Out-Null; throw "Accepted corrupt $key"}
        catch {if($_.Exception.Message -notlike "*$expected*"){throw}}
    }
    "PASS midnight rate comparison, self-comparison rejection and $($cases.Count) malformed receipts"
}finally{
    $checked=Resolve-MineComeGameplayPath $dir -InRuntime
    if((Split-Path -Leaf $checked) -ceq "test-rate-$run"){
        foreach($name in 'verification.json','gameplay-session.json','native-hud.log','rate-pan-1.json','courtyard-rate-1.json'){
            $file=Join-Path $checked $name
            if(Test-Path -LiteralPath $file -PathType Leaf){Remove-Item -LiteralPath $file}
        }
        [IO.Directory]::Delete($checked)
    }
}
