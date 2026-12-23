# Run a Survival workshop, command-free restart and separate Creative mounting test.
# Passing a bundle instead runs against an already loaded development world.
[CmdletBinding(DefaultParameterSetName='Isolated')]
param([Parameter(ParameterSetName='Connected',Mandatory)][string]$BundleDirectory,
      [Parameter(ParameterSetName='Isolated')][Parameter(ParameterSetName='Connected')][string]$JavaHome='C:/Program Files/Java/jdk-24',
      [Parameter(ParameterSetName='Verify',Mandatory)][string]$VerifyEvidenceDirectory)
. (Join-Path $PSScriptRoot 'powershell7.ps1')
if($PSVersionTable.PSVersion.Major -lt 7){
 $code=Invoke-MineComePowerShell7 -ScriptPath $PSCommandPath -BoundParameters $PSBoundParameters
 if($code -ne 0){throw "Grindstone check failed with exit code $code"};return
}
$ErrorActionPreference='Stop';Set-StrictMode -Version Latest
. (Join-Path $PSScriptRoot 'GameplayGrindstoneChecks.ps1')
$root=Split-Path -Parent $PSScriptRoot
$verify=$PSCmdlet.ParameterSetName -eq 'Verify'
if($verify){
 $directory=(Resolve-Path -LiteralPath $VerifyEvidenceDirectory).Path
}elseif($BundleDirectory){
 $directory=$null
 $instance=Join-Path $root ('runtime/gameplay/grindstone-native-'+[guid]::NewGuid().ToString('N'))
 & (Join-Path $PSScriptRoot 'Start-GameplaySession.ps1') -BundleDirectory $BundleDirectory -InstanceDirectory $instance -JavaHome $JavaHome -WorldBlocks -GrindstoneCheck |ForEach-Object {
  if($_ -is [string] -and $_.StartsWith('GAMEPLAY_SESSION_SAVED evidence=')){$directory=$_.Substring('GAMEPLAY_SESSION_SAVED evidence='.Length)}
  Write-Host $_
 }
 if(-not $directory){throw 'Missing connected grindstone evidence.'}
}else{
 . (Join-Path $PSScriptRoot 'HudGroundMovement.ps1')
 $run=[guid]::NewGuid().ToString('N')
 $directory=Join-Path $root ('runtime/evidence/gameplay-grindstone-'+[DateTime]::UtcNow.ToString('yyyyMMdd-HHmmss')+'-'+$run)
 [void][IO.Directory]::CreateDirectory($directory)
 $ground=New-HudGroundMovementPatch $run -WideWalking
 foreach($point in $ground.points){$point.z=56-[Math]::Max(0.0,[double]$point.x-120)/12}
 $ground|ConvertTo-Json -Depth 12 -Compress|Set-Content -LiteralPath (Join-Path $directory 'ground-patch.json') -Encoding utf8NoBOM
}
function Read-GrindstoneFile([string]$Path){Get-Content -LiteralPath $Path -Raw|ConvertFrom-Json -Depth 36}
if($BundleDirectory -or ($verify -and (Test-Path -LiteralPath (Join-Path $directory 'gameplay-session.json')))){
 . (Join-Path $PSScriptRoot 'GameplayScreenComposition.ps1')
 $s=Read-GrindstoneFile (Join-Path $directory 'gameplay-session.json')
 $movement=Read-GrindstoneFile (Join-Path $directory 'host-movement.json')
 $native=Read-GrindstoneFile (Join-Path $directory 'verification.json')
 Assert-GameplayGrindstone -Session $s -Phase 'grindstone-native' -Directory $directory
 $t=$movement.Terminal;$f=$s.fixture
 if($native.kind -cne 'minecome_gameplay_kcd_session_v1' -or -not $native.grindstone_check -or
    $native.run -cne $s.run -or $t.run -cne $s.run -or $native.result -cne 'passed' -or
    -not $native.normal_client_exit -or $movement.Failure -or -not $movement.ResourcesClosed -or
    $t.result -cne 'explicit_stop' -or ($t.camera_override_changed -and -not $t.camera_restored) -or
    $t.body_hidden -or -not $t.body_restore_dispatched -or $movement.ViewCount -lt 5 -or $t.applied_seq -le 0 -or
    $f.preview_end-$f.preview_start -lt 11000){throw 'Connected grindstone camera, identity or cleanup differs.'}
 $log=Join-Path $directory 'native-hud.log'
 $screen=Measure-GameplayScreenComposition -NativeLog $log -Run $s.run -Start $f.preview_start -End $f.preview_end
 [ordered]@{schema=1;kind='minecome_native_grindstone_verification_v1';result='passed';run=$s.run;world_id=$s.world_id
  scripted_guest_input=$true;scripted_aim=$true;native_input_verified=$false;native_screen=$screen
  final_state=$f.final_state;orb_frames=$s.experience_orb_render_frames;native_log_sha256=(Get-FileHash -LiteralPath $log).Hash.ToLowerInvariant()}|
  ConvertTo-Json -Depth 10|Set-Content -LiteralPath (Join-Path $directory 'native-grindstone-verification.json') -Encoding utf8NoBOM
 Write-Output "NATIVE_GRINDSTONE_PASS evidence=$directory";return
}
$file=Join-Path $directory 'ground-patch.json'
$run=(Read-GrindstoneFile $file).run
$hash=(Get-FileHash -LiteralPath $file).Hash.ToLowerInvariant()
$proofs=@()
foreach($phase in 'grindstone','grindstone-resume','grindstone-mounts'){
 $d=Join-Path $directory $phase
 if(-not $verify){
  $instanceName=if($phase -ceq 'grindstone-mounts'){'mounting-instance'}else{'instance'}
  $argsGuest=@{FixturePhase=$phase;WorldBlocks=$true;JavaHome=$JavaHome;EvidenceDirectory=$d
    InstanceDirectory=(Join-Path $directory $instanceName);GroundPatchFile=$file}
  & (Join-Path $PSScriptRoot 'Start-GameplayGuest.ps1') @argsGuest |ForEach-Object {if($_ -is [string]){Write-Host $_}}
 }
 $v=Read-GrindstoneFile (Join-Path $d 'verification.json')
 $session=Join-Path $d 'gameplay-session.json'
 $s=Read-GrindstoneFile $session
 if($v.kind -cne 'minecome_gameplay_guest_session_v1' -or $v.fixture -cne $phase -or $v.run -cne $s.run -or
    $v.result -cne 'passed' -or -not $v.normal_client_exit -or $v.kcd_connected -or $s.movement.failure -or
    -not $s.movement.cleanup_complete -or -not $s.movement.terrain_cells_valid -or
    $s.movement.patch_run -cne $run -or $s.movement.patch_sha256 -cne $hash -or
    (Get-FileHash -LiteralPath $file).Hash.ToLowerInvariant() -cne $hash){throw "Invalid isolated $phase world."}
 Assert-GameplayGrindstone -Session $s -Phase $phase -Directory $d
 $state=$s.fixture.final_state
 if($phase -ceq 'grindstone-resume' -and (-not $s.movement.resume_position_restored -or $s.run -ceq $proofs[0].run -or
    ($state|ConvertTo-Json -Depth 10 -Compress) -cne ($proofs[0].state|ConvertTo-Json -Depth 10 -Compress))){
  throw 'Grindstone world, player, mounting, repaired equipment or XP changed on reload.'
 }
 if($phase -ceq 'grindstone-mounts' -and $state.world_id -ceq $proofs[0].state.world_id){throw 'Mounting check reused the Survival save.'}
 $proofs+=[ordered]@{phase=$phase;run=$s.run;state=$state;orb_frames=$s.experience_orb_render_frames
  session_sha256=(Get-FileHash -LiteralPath $session).Hash.ToLowerInvariant()}
}
[ordered]@{schema=1;kind='minecome_gameplay_grindstone_verification_v1';result='passed';run=$run
 actual_minecraft=$true;scripted_guest_input=$true;native_input_verified=$false;launches=$proofs}|
 ConvertTo-Json -Depth 12|Set-Content -LiteralPath (Join-Path $directory 'verification.json') -Encoding utf8NoBOM
Write-Output "GAMEPLAY_GRINDSTONE_PASS evidence=$directory"
