# Real Survival anvil, command-free restart and a separate support and combination world.
[CmdletBinding()]
param([string]$JavaHome='C:/Program Files/Java/jdk-24',[string]$ReceiverPath,
      [string]$VerifyEvidenceDirectory)
. (Join-Path $PSScriptRoot 'powershell7.ps1')
if($PSVersionTable.PSVersion.Major -lt 7){
 $code=Invoke-MineComePowerShell7 -ScriptPath $PSCommandPath -BoundParameters $PSBoundParameters
 if($code -ne 0){throw "Anvil check failed with exit code $code"};return
}
$ErrorActionPreference='Stop';Set-StrictMode -Version Latest
. (Join-Path $PSScriptRoot 'HudGroundMovement.ps1')
. (Join-Path $PSScriptRoot 'GameplayAnvilChecks.ps1')
$root=Split-Path -Parent $PSScriptRoot
if($VerifyEvidenceDirectory){
 $directory=(Resolve-Path -LiteralPath $VerifyEvidenceDirectory).Path
 $patch=Join-Path $directory 'ground-patch.json'
 $run=(Get-Content -LiteralPath $patch -Raw|ConvertFrom-Json).run
}else{
 $run=[guid]::NewGuid().ToString('N')
 $directory=Join-Path $root ('runtime/evidence/gameplay-anvil-'+[DateTime]::UtcNow.ToString('yyyyMMdd-HHmmss')+'-'+$run)
 [void][IO.Directory]::CreateDirectory($directory)
 $patch=Join-Path $directory 'ground-patch.json'
 # Gentle descent. The anvil cell's captured surface is 63.875, just
 # below the support grid. Both placement and landing must select 64.
 $ground=New-HudGroundMovementPatch $run -WideWalking
 foreach($point in $ground.points){$point.z=56-[Math]::Max(0.0,[double]$point.x-120)/12}
 $ground|ConvertTo-Json -Depth 12 -Compress|Set-Content -LiteralPath $patch -Encoding utf8NoBOM
}
$hash=(Get-FileHash -LiteralPath $patch).Hash.ToLowerInvariant()
$proofs=@()
foreach($phase in 'anvil','anvil-resume','anvil-fall','anvil-edges','anvil-wear','anvil-overflow'){
 $dir=Join-Path $directory $phase
 if(-not $VerifyEvidenceDirectory){
  $instance=switch($phase){
   'anvil-overflow' {'overflow-instance'}
   'anvil-wear' {'wear-instance'}
   {$_ -in 'anvil-fall','anvil-edges'} {'edge-instance'}
   default {'instance'}
  }
  $arguments=@{JavaHome=$JavaHome;InstanceDirectory=(Join-Path $directory $instance);EvidenceDirectory=$dir
    FixturePhase=$phase;WorldBlocks=$true;GroundPatchFile=$patch}
  if($ReceiverPath){$arguments.ReceiverPath=$ReceiverPath}
  & (Join-Path $PSScriptRoot 'Start-GameplayGuest.ps1') @arguments |ForEach-Object {if($_ -is [string]){Write-Host $_}}
 }
 $v=Get-Content -LiteralPath (Join-Path $dir 'verification.json') -Raw|ConvertFrom-Json
 $file=Join-Path $dir 'gameplay-session.json'
 $s=Get-Content -LiteralPath $file -Raw|ConvertFrom-Json -Depth 30
 if($v.result -cne 'passed' -or -not $v.normal_client_exit -or $s.kcd_movement_connected -or
    $s.movement.failure -or -not $s.movement.cleanup_complete -or -not $s.movement.terrain_cells_valid -or
    $s.movement.patch_run -cne $run -or $s.movement.patch_sha256 -cne $hash -or
    (Get-FileHash -LiteralPath $patch).Hash.ToLowerInvariant() -cne $hash){throw "Isolated gameplay verification failed in $phase."}
 Assert-GameplayAnvil -Session $s -Phase $phase -Directory $dir
 $state=$s.fixture.final_state
 $enchants=@($state.enchantments.PSObject.Properties|Sort-Object Name|ForEach-Object {"$($_.Name)=$($_.Value)"}) -join ','
 if($phase -ceq 'anvil-resume'){
  $initial=$proofs[0]
  if(-not $s.movement.resume_position_restored -or $s.world_id -cne $initial.world_id -or $s.run -ceq $initial.run -or
     $enchants -cne $initial.enchantments -or $state.level -ne $initial.level -or $state.block -cne $initial.block -or $state.player_id -cne $initial.player_id){
   throw 'Reload did not restore the same world, anvil, repaired tool, enchantments and XP.'
  }
 }
 $proof=[ordered]@{phase=$phase;world_id=$s.world_id;run=$s.run;enchantments=$enchants;level=$state.level;block=$state.block;player_id=$state.player_id
    tool_damage=$state.tool_damage;custom_name=$state.custom_name;session_sha256=(Get-FileHash -LiteralPath $file).Hash.ToLowerInvariant()}
 if($phase -ceq 'anvil-fall'){
  if($s.world_id -ceq $proofs[0].world_id){throw 'Edge checks must use a separate world.'}
  $proof.falling_id=$s.fixture.falling_id;$proof.anvil_fall_frames=$s.blocks.anvil_fall_frames
 }elseif($phase -ceq 'anvil-edges'){
  $fall=$proofs[2]
  if(-not $s.movement.resume_position_restored -or $s.world_id -cne $fall.world_id -or $s.run -ceq $fall.run -or
     $s.fixture.falling_id -cne $fall.falling_id -or $state.player_id -cne $fall.player_id){
   throw 'The original in-flight anvil did not survive the restart.'
  }
  $proof.falling_id=$s.fixture.falling_id
  $proof.pair_cost=$s.fixture.pair_cost;$proof.book_cost=$s.fixture.book_cost;$proof.stored_enchantments=$state.stored_enchantments
  $proof.anvil_fall_frames=$s.blocks.anvil_fall_frames
 }elseif($phase -ceq 'anvil-overflow'){
  if($s.world_id -in $proofs.world_id){throw 'Full inventory check must use an isolated world.'}
  $proof.dropped_inputs=$state.armor.overflow
 }elseif($phase -ceq 'anvil-wear'){
  if($s.world_id -in $proofs.world_id){throw 'Wear check must use an isolated world.'}
  $proof.wear_repairs=$s.fixture.wear_repairs;$proof.armor=$state.armor;$proof.diamonds_returned=$state.diamond_count
  $proof.pointer=$s.fixture.pointer
 }else{
  $proof.repair_cost=$s.fixture.repair_cost;$proof.combination_cost=$s.fixture.combination_cost
 }
 $proofs+=$proof
}
[ordered]@{schema=1;kind='minecome_gameplay_anvil_verification_v1';result='passed';run=$run;actual_minecraft=$true
 scripted_guest_input=$true;native_input_verified=$false;patch_sha256=$hash;launches=$proofs}|
 ConvertTo-Json -Depth 8|Set-Content -LiteralPath (Join-Path $directory 'verification.json') -Encoding utf8NoBOM
Write-Output "GAMEPLAY_ANVIL_PASS evidence=$directory"
