#Requires -Version 7.3
# Run only on a disposable Prepare-NativeDepthFixture copy in a fresh tools
# game. Use the normal Play launcher, including its readiness and save checks.
[CmdletBinding()]
param([Parameter(Mandatory)][string]$InstanceDirectory,
      [Parameter(Mandatory)][int]$ExpectedGamePid)
$ErrorActionPreference='Stop'
Set-StrictMode -Version Latest
. (Join-Path $PSScriptRoot 'GameplayHudProfile.ps1')
. (Join-Path $PSScriptRoot 'KcdToolsProbeHelpers.ps1')
$context=Get-MineComeProbeContext
if($context.GamePid -ne $ExpectedGamePid){throw 'Different KCD2 tools process.'}
$instance=Resolve-MineComeGameplayPath $InstanceDirectory -InRuntime
$fixture=Get-Content -LiteralPath (Resolve-MineComeGameplayPath (Join-Path $instance 'native-depth-fixture.json') -InRuntime) -Raw | ConvertFrom-Json
if($fixture.kind -cne 'minecome_native_depth_fixture_preparation_v1' -or $fixture.fixture_only -ne $true -or
   $instance -ne $fixture.destination_instance -or $instance -eq $fixture.source_instance -or
   $instance -eq (Join-Path $script:mcGameplayRoot 'runtime/gameplay/play/instance') -or !$fixture.cells.Count){
    throw 'Camera sweeps require a separate, prepared block fixture.'
}
$sweep={
    param($Scripts,$Directory,$Run,$World,$Target,$Started)
    $ErrorActionPreference='Stop'
    Set-StrictMode -Version Latest
    . (Join-Path $Scripts 'KcdToolsProbeHelpers.ps1')
    $ctx=Get-MineComeProbeContext
    if($ctx.GamePid -ne $Target -or $ctx.GameStartedUtc -ne $Started){throw 'Camera test target changed.'}
    $path=Join-Path $Directory 'gameplay-aim.json'
    $stop=Join-Path $Directory 'gameplay-stopping.json'
    function Read-SweepView {
        $view=Get-Content -LiteralPath $path -Raw | ConvertFrom-Json
        $age=[DateTimeOffset]::UtcNow.ToUnixTimeMilliseconds()-$view.utc_ms
        if($view.run -cne $Run -or $view.kind -cne 'minecome_gameplay_aim_v3' -or $view.world_id -cne $World -or
           $view.target_pid -ne $Target -or $view.target_start_filetime -ne $Started.ToFileTimeUtc() -or
           $view.perspective -ne 0 -or $age -lt 0 -or $age -gt 250 -or (Test-Path -LiteralPath $stop)){
            throw 'Fresh first-person session required.'
        }
        return $view
    }
    Start-Sleep -Seconds 7
    $p=(Read-SweepView).camera_origin
    foreach($value in $p.x,$p.y,$p.z){
        if($value -isnot [ValueType] -or ![double]::IsFinite($value)){throw 'Invalid camera origin.'}
    }
    $samples=[Collections.Generic.List[object]]::new()
    $clock=[Diagnostics.Stopwatch]::StartNew()
    # Same official camera calls as kcd2/probes/perspective_probe.lua. The
    # angular speed rises during the run. Sample the returned KCD view rather
    # than treating a requested direction as evidence of an actual turn.
    try{
        while($clock.Elapsed.TotalSeconds -lt 21){
            $t=$clock.Elapsed.TotalSeconds
            $pan=.70 + .60*[Math]::Sin(6.28*$t*(0.55+0.018*$t))
            $tilt=.2*[Math]::Sin(5*$t)
            $x=-[math]::Sin($pan)*[Math]::Cos($tilt)
            $y=-[math]::Cos($pan)*[Math]::Cos($tilt)
            $z=[math]::Sin($tilt)
            Invoke-MineComeProbeConsole $ctx "#CryAction.SetViewCamera({x=$($p.x),y=$($p.y),z=$($p.z)},{$x,$y,$z})"
            Start-Sleep -Milliseconds 12
            $v=Read-SweepView
            $samples.Add(@{run=$Run;t=$t;seq=$v.seq;x=$v.camera_direction.x;z=$v.camera_direction.z;age=[DateTimeOffset]::UtcNow.ToUnixTimeMilliseconds()-$v.utc_ms})
        }
    }finally{
        Invoke-MineComeProbeConsole $ctx '#CryAction.ResetToNormalCamera()'
    }
    $samples | ConvertTo-Json -Compress | Out-File -LiteralPath (Join-Path $Directory 'sweep.json') -Encoding utf8NoBOM -NoClobber
}
$job=$null
$saved=$null
try{
    & (Join-Path $PSScriptRoot 'Play-MineCome.ps1') -InstanceDirectory $instance -SmokeSeconds 54 | ForEach-Object {
        if($_ -is [string] -and $_ -cmatch '^GAMEPLAY_READY run=([0-9a-f]{32}) stop_file=(.+)$'){
            if($job){throw 'Duplicate Play activation.'}
            $run=$Matches[1]
            $dir=Resolve-MineComeGameplayPath (Split-Path -Parent $Matches[2]) -InRuntime
            if(!$dir.EndsWith("-$run")){throw 'Different session directory.'}
            $job=Start-ThreadJob -ScriptBlock $sweep -ArgumentList $PSScriptRoot,$dir,$run,$fixture.world_id,$ExpectedGamePid,$context.GameStartedUtc
        }
        if($_ -is [string] -and $_ -cmatch '^GAMEPLAY_SESSION_SAVED evidence=(.+)$'){$saved=$Matches[1]}
        Write-Host $_
    }
}finally{
    if($job){Receive-Job -Job $job -Wait -AutoRemoveJob}
}
if(!$job -or !$saved -or $saved -ne $dir){throw 'No confirmed camera sweep save.'}
& (Join-Path $PSScriptRoot 'Test-GameplayCameraTurnEvidence.ps1') -EvidenceDirectory $saved
