# A scripted Survival rail ride in a new connected Explore world.
[CmdletBinding(DefaultParameterSetName='Live')]
param(
 [Parameter(Mandatory,ParameterSetName='Live')][string]$BundleDirectory,
 [Parameter(Mandatory,ParameterSetName='Live')][int]$ExpectedGamePid,
 [Parameter(ParameterSetName='Live')][string]$JavaHome='C:/Program Files/Java/jdk-24',
 [Parameter(Mandatory,ParameterSetName='Verify')][string]$VerifyEvidenceDirectory
)
. (Join-Path $PSScriptRoot 'powershell7.ps1')
if($PSVersionTable.PSVersion.Major -lt 7){
 $code=Invoke-MineComePowerShell7 -ScriptPath $PSCommandPath -BoundParameters $PSBoundParameters
 if($code -ne 0){throw "Ride check failed with exit code $code"}
 return
}
$ErrorActionPreference='Stop'
Set-StrictMode -Version Latest
. (Join-Path $PSScriptRoot 'GameplayHudProfile.ps1')
. (Join-Path $PSScriptRoot 'GameplayConnectedScenario.ps1')
if($PSCmdlet.ParameterSetName -ceq 'Live'){
 . (Join-Path $PSScriptRoot 'KcdToolsProbeHelpers.ps1')
 $probe=Get-MineComeProbeContext
 if($probe.GamePid -ne $ExpectedGamePid){throw 'Different KCD2 tools process.'}
 $saved=$null
 $options=@{BundleDirectory=$BundleDirectory;JavaHome=$JavaHome;WorldBlocks=$true;Explore=$true
            InitialTerrainRadius=1;HideNativeVitals=$true;RideCheck=$true}
 & (Join-Path $PSScriptRoot 'Start-GameplaySession.ps1') @options | ForEach-Object {
  if($_ -cmatch '^GAMEPLAY_READY run=([a-f0-9]{32}) '){
   $run=$Matches[1]
   Assert-MineComeProbeContext $probe
  }
  if($_ -cmatch '^GAMEPLAY_SESSION_SAVED evidence=(.+)$'){$saved=$Matches[1]}
  Write-Host $_
 }
 if(!$saved){throw 'Ride did not save.'}
}else{
 $saved=Resolve-MineComeGameplayPath $VerifyEvidenceDirectory -InRuntime
}
$s=Read-MineComeGameplayJson (Join-Path $saved 'gameplay-session.json')
$v=Read-MineComeGameplayJson (Join-Path $saved 'verification.json')
$m=Read-MineComeGameplayJson (Join-Path $saved 'host-movement.json')
Assert-MineComeConnectedScenario $s $v $m ride 'ready,seat,outside'
if($PSCmdlet.ParameterSetName -ceq 'Live' -and ($s.run -cne $run -or $v.target_pid -ne $ExpectedGamePid)){
 throw 'Ride result belongs to a different process or run.'
}
$f=$s.fixture;$c=$f.checks;$b=$s.blocks
$commands=@('/gamemode survival',
 '/clear @s',
 '/item replace entity @s hotbar.0 with minecraft:redstone_block',
 '/item replace entity @s hotbar.1 with minecraft:stone',
 '/item replace entity @s hotbar.2 with minecraft:rail 2',
 '/item replace entity @s hotbar.3 with minecraft:powered_rail 3',
 '/item replace entity @s hotbar.4 with minecraft:minecart')
if(($f.submitted_commands -join '|') -cne ($commands -join '|') -or !$v.chat_profile -or !$v.flight_profile -or !$v.hands_profile -or
   !$c.survival -or $c.edge -or !$c.shift_exit -or $c.powered -ne 2 -or $f.stage -cne 'camera' -or
   $b.places -ne 6 -or $b.breaks -or $b.cart_placements -ne 1 -or $b.cart_mounts -ne 1 -or $b.cart_rejections -or
   $s.movement.server_cart_ticks -lt 15 -or $s.movement.cart_checkpoint -or !$s.cart_render_frames -or
   $c.id -cnotmatch '\A[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}\z'){
 throw 'Expected six placements, one powered ride, Shift dismount and on-foot save.'
}
foreach($key in 'distance','rider_distance_m','host_ride_m','walk_after_exit_m','host_after_exit_m','ride_camera_error_m','walk_camera_error_m'){
 $value=$c.$key
 if($null -eq $value -or $value -is [string] -or $value -is [bool] -or ![double]::IsFinite($value) -or $value -lt 0){
  throw "Invalid $key."
 }
}
if([Math]::Abs($c.distance-3) -gt .05 -or [Math]::Abs($c.rider_distance_m-$c.distance) -gt .06 -or
   $c.ride_camera_error_m -gt .10 -or [Math]::Abs($c.host_ride_m-$c.rider_distance_m) -gt $c.ride_camera_error_m+.0001 -or
   $c.walk_after_exit_m -lt .15 -or $c.host_after_exit_m -lt .15 -or $c.walk_camera_error_m -gt .10 -or
   [Math]::Abs($c.host_after_exit_m-$c.walk_after_exit_m) -gt $c.walk_camera_error_m+.0001){
 throw 'Native camera displacement diverged from the Survival rider or post-ride step.'
}
$last=0
foreach($image in $f.images){
 $stage=$image.stage;$meta=$image.metadata;$carts=@($meta.world_cart_details)
 if($image.file -cne "ride-native-$stage.png" -or $image.world_file -cne "ride-native-$stage-world.png" -or
    $meta.world_id -cne $s.world_id -or $meta.scenario_fixture_stage -cne $stage -or $meta.frame_format -ne 2 -or
    $meta.screen -ne 0 -or $meta.perspective -cne 'FIRST_PERSON' -or !$meta.world_block_pixels -or $meta.world_carts -ne 1 -or
    $meta.world_camera.utc_ms -le $last -or $carts.Count -ne 1 -or $carts[0].id -cne $c.id -or
    $carts[0].type -cne 'minecraft:minecart' -or $image.hud_pixels -lt 1000 -or
    (Get-FileHash -LiteralPath (Join-Path $saved $image.file)).Hash.ToLowerInvariant() -cne $image.sha256 -or
    (Get-FileHash -LiteralPath (Join-Path $saved $image.world_file)).Hash.ToLowerInvariant() -cne $image.world_sha256){
  throw "Minecart submission, camera or HUD differs at $stage."
 }
 $last=$meta.world_camera.utc_ms
}
# Ready is on foot at the new world's origin. Boarding offsets that
# camera to (1.5, 0.5) in Minecraft X/Z before the northbound ride.
# KCD2 Y follows negative Z. The independent server checks above
# compare seated start against seated finish, excluding this offset.
$start=$f.images[0].metadata;$arrived=$f.images[1].metadata
if([Math]::Abs($start.world_cart_details[0].z-$arrived.world_cart_details[0].z-$c.distance) -gt .1 -or
   [Math]::Abs($start.world_cart_details[0].z-.5) -gt .05 -or
   [Math]::Abs($arrived.world_camera.origin.x-$start.world_camera.origin.x-$arrived.world_cart_details[0].x) -gt .1 -or
   [Math]::Abs($arrived.world_camera.origin.y-$start.world_camera.origin.y+$arrived.world_cart_details[0].z) -gt .1){
 throw 'The render metadata did not follow the same northbound trip.'
}
$counters=@(foreach($line in [IO.File]::ReadLines((Join-Path $saved 'native-hud.log'))){
 if($line -cmatch '\[MineComeHudInput\] (\{"event":"host_depth",.+\})$'){
  $sample=$Matches[1]|ConvertFrom-Json
  if($sample.run -ceq $s.run){$sample}
 }
})
if(!$counters.Count -or $counters[-1].composited -lt 1 -or $counters[-1].reprojected -lt 1){throw 'No live Minecraft composition recorded.'}
[ordered]@{schema=1;kind='minecome_native_ride_verification_v1';run=$s.run;result='passed'
 world_id=$s.world_id;checks=$c;scripted_guest_input=$true;scripted_aim=$true;physical_native_keys_verified=$false
 server_cart_ticks=$s.movement.server_cart_ticks;cart_render_frames=$s.cart_render_frames
 composited=$counters[-1].composited;reprojected=$counters[-1].reprojected;normal_client_exit=$v.normal_client_exit} |
 ConvertTo-Json -Depth 5 | Set-Content -LiteralPath (Join-Path $saved 'native-ride-verification.json') -Encoding utf8NoBOM
Write-Output "NATIVE_RIDE_PASS trip=$($c.distance) walk=$($c.walk_after_exit_m) evidence=$saved"
