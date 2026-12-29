# Replay a real guest capture through the production FX at 1440p. No game process is needed.
[CmdletBinding()]
param([Parameter(Mandatory)][string]$EvidenceDirectory)
. (Join-Path $PSScriptRoot 'powershell7.ps1')
if($PSVersionTable.PSVersion.Major -lt 7){
    $code=Invoke-MineComePowerShell7 -ScriptPath $PSCommandPath -BoundParameters $PSBoundParameters
    if($code -ne 0){throw "Outline replay failed: $code"}
    return
}
$ErrorActionPreference='Stop'
Set-StrictMode -Version Latest
$root=Split-Path -Parent $PSScriptRoot
$exe=Join-Path $root 'build/native/Release/minecome_world_reprojection_tests.exe'
$fx=Join-Path $root 'kcd2/hud/shaders/MineComeWorldHud.fx'
if(-not (Test-Path -LiteralPath $exe -PathType Leaf)){throw 'Build minecome_world_reprojection_tests in build/native (Release) first.'}
$report=Get-Content -LiteralPath (Join-Path $EvidenceDirectory 'verification.json') -Raw|ConvertFrom-Json -Depth 48
if($report.kind -cne 'minecome_gameplay_world_blocks_verification_v1' -or $report.result -cne 'passed' -or
    -not $report.actual_minecraft -or $report.kcd_connected -or $report.launches.Count -ne 2){
    throw 'Supply the evidence root of a passing Test-GameplayWorldBlocks.ps1 run.'
}
$directory=Join-Path $EvidenceDirectory 'world-blocks'
$session=Get-Content -LiteralPath (Join-Path $directory 'gameplay-session.json') -Raw|ConvertFrom-Json -Depth 48
$f=$session.fixture
if($f.kind -cne 'minecome_gameplay_world_blocks_fixture_v1' -or $f.mode -cne 'world-blocks' -or $f.result -cne 'passed' -or
    -not $f.actual_minecraft -or -not $f.render_pixels_verified -or $f.world_id -cne $session.world_id -or
    $session.world_id -cne $report.launches[0].session.world_id -or $session.movement.patch_run -cne $report.run){
    throw 'Missing or unrelated world-blocks capture.'
}
$files=@{}
$view=$null
foreach($stage in 'outline_stale','outline_hover'){
    $matchesForStage=@($f.images|Where-Object stage -CEQ $stage)
    if($matchesForStage.Count -ne 1){throw "Expected one $stage capture."}
    $image=$matchesForStage[0]
    $raw=Get-Item -LiteralPath (Join-Path $directory "world-blocks-$stage.raw")
    $hover=$stage -ceq 'outline_hover'
    if($image.width -ne 1280 -or $image.height -ne 720 -or $raw.Length -ne (12*1280*720) -or
        $image.metadata.world_id -cne $session.world_id -or $image.metadata.world_blocks_fixture_stage -cne $stage -or
        $image.metadata.frame_format -ne 2 -or [bool]$image.metadata.world_block_outline -ne $hover -or
        ($hover -and $image.outline_world.paired -lt 24) -or (-not $hover -and $image.outline_world.paired -ne 0) -or
        (Get-FileHash -LiteralPath $raw.FullName).Hash.ToLowerInvariant() -cne $image.outline_layers_sha256){
        throw "Invalid $stage layers, block or depth evidence."
    }
    $pose=$image.outline_view|ConvertTo-Json -Depth 8 -Compress
    if($null -ne $view -and $pose -cne $view){throw 'A/B view changed.'}
    $view=$pose
    $files[$stage]=$raw.FullName
}
$lens=([double]$image.outline_view.fov).ToString('R',[Globalization.CultureInfo]::InvariantCulture)
$result=@(& $exe $fx --outline $files.outline_stale $files.outline_hover $lens)
$result
if($LASTEXITCODE -ne 0 -or $result[-1] -cne 'OUTLINE_REPLAY_PASS views=5 width=2560 height=1440'){
    throw 'Outline did not survive the shader replay or failed the occlusion check.'
}
