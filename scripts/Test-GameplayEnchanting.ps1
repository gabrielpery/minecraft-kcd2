# Real Minecraft single-player enchanting in a new save, followed by an independent restart.
[CmdletBinding()]
param([string]$JavaHome='C:/Program Files/Java/jdk-24',[string]$ReceiverPath,
      [string]$VerifyEvidenceDirectory)
. (Join-Path $PSScriptRoot 'powershell7.ps1')
if($PSVersionTable.PSVersion.Major -lt 7){
 $code=Invoke-MineComePowerShell7 -ScriptPath $PSCommandPath -BoundParameters $PSBoundParameters
 if($code -ne 0){throw "Enchanting check failed with exit code $code"};return
}
$ErrorActionPreference='Stop';Set-StrictMode -Version Latest
. (Join-Path $PSScriptRoot 'HudGroundMovement.ps1')
. (Join-Path $PSScriptRoot 'GameplayEnchantingChecks.ps1')
$root=Split-Path -Parent $PSScriptRoot
if($VerifyEvidenceDirectory){
 $directory=(Resolve-Path -LiteralPath $VerifyEvidenceDirectory).Path
 $patch=Join-Path $directory 'ground-patch.json'
 $run=(Get-Content -LiteralPath $patch -Raw|ConvertFrom-Json).run
}else{
 $run=[guid]::NewGuid().ToString('N')
 $directory=Join-Path $root ('runtime/evidence/gameplay-enchanting-'+[DateTime]::UtcNow.ToString('yyyyMMdd-HHmmss')+'-'+$run)
 [void][IO.Directory]::CreateDirectory($directory)
 $patch=Join-Path $directory 'ground-patch.json'
 New-HudGroundMovementPatch $run -WideWalking|ConvertTo-Json -Depth 12 -Compress|Set-Content -LiteralPath $patch -Encoding utf8NoBOM
}
$hash=(Get-FileHash -LiteralPath $patch).Hash.ToLowerInvariant()
$proofs=@()
foreach($phase in 'enchanting','enchanting-resume'){
 $dir=Join-Path $directory $phase
 if(-not $VerifyEvidenceDirectory){
  $arguments=@{JavaHome=$JavaHome;InstanceDirectory=(Join-Path $directory 'instance');EvidenceDirectory=$dir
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
 Assert-GameplayEnchanting -Session $s -Phase $phase -Directory $dir
 $state=$s.fixture.final_state
 $enchants=@($state.enchantments.PSObject.Properties|Sort-Object Name|ForEach-Object {"$($_.Name)=$($_.Value)"}) -join ','
 if($phase -ceq 'enchanting-resume'){
  $initial=$proofs[0]
  if(-not $s.movement.resume_position_restored -or $s.world_id -cne $initial.world_id -or $s.run -ceq $initial.run -or
     $enchants -cne $initial.enchantments -or $state.level -ne $initial.level -or $state.lapis_count -ne $initial.lapis){
   throw 'Reload did not restore the same world, enchanted tool, lapis and XP.'
  }
 }
 $proofs+=[ordered]@{phase=$phase;world_id=$s.world_id;run=$s.run;enchantments=$enchants;level=$state.level;lapis=$state.lapis_count
    power=$state.bookshelf_power;session_sha256=(Get-FileHash -LiteralPath $file).Hash.ToLowerInvariant()}
}
[ordered]@{schema=1;kind='minecome_gameplay_enchanting_verification_v1';result='passed';run=$run;actual_minecraft=$true
 scripted_guest_input=$true;native_input_verified=$false;patch_sha256=$hash;launches=$proofs}|
 ConvertTo-Json -Depth 8|Set-Content -LiteralPath (Join-Path $directory 'verification.json') -Encoding utf8NoBOM
Write-Output "GAMEPLAY_ENCHANTING_PASS evidence=$directory"
