# Two command-free Survival launches with four standalone terrain admissions.
[CmdletBinding()]
param([string]$JavaHome='C:/Program Files/Java/jdk-24',[string]$ReceiverPath)
. (Join-Path $PSScriptRoot 'powershell7.ps1')
if($PSVersionTable.PSVersion.Major -lt 7){
 $code=Invoke-MineComePowerShell7 -ScriptPath $PSCommandPath -BoundParameters $PSBoundParameters
 if($code -ne 0){throw "Bank check failed with exit code $code"}
 return
}
$ErrorActionPreference='Stop'
Set-StrictMode -Version Latest
. (Join-Path $PSScriptRoot 'GameplayScenario.ps1')

function Assert-MineComeBank($Session,$Point,[bool]$Fresh){
 $m=$Session.movement
 $b=$Session.blocks
 $created=[int]$Fresh
 if($Session.new_world -ne $Fresh -or $Session.survival_start -ne $Fresh -or $Session.starter_supplies -ne $Fresh -or
    !$Point.survival -or $Point.x -lt 12.39 -or $Point.z -lt 11.54 -or $Point.x -ge 13.35 -or $Point.z -ge 13.35 -or
    [Math]::Abs($Point.y-64) -gt .01 -or $Point.acknowledged -ne 5*$created -or
    $Point.tiles -ne 6 -or $Point.generation -ne 5 -or $Point.digest -cne $m.terrain_digest -or
    $m.terrain_generation -ne 5 -or $m.terrain_tiles -ne 6 -or $m.terrain_admissions -ne 5*$created -or
    $m.terrain_client_generation -ne 5 -or $m.terrain_server_generation -ne 5 -or $m.terrain_transition -or
    $m.terrain_failure -or !$m.resume_checkpoint_present -or !$m.client_collision_released -or !$m.server_collision_released -or
    $m.command_travels -or $m.command_refusals){
  throw 'Unexpected Survival owner, terrain coverage or arrival at the deposit.'
 }
 foreach($axis in 'x','y','z'){
  if([Math]::Abs($m.resume_checkpoint.$axis-$Point.$axis) -gt .04 -or
     [Math]::Abs($m.server_position.$axis-$Point.$axis) -gt .04){throw "Unsettled bank position at $axis."}
 }
 if($b.deposit_sites -ne 1 -or $b.new_deposit_sites -ne $created -or $b.deposit_blocks -ne 6*$created -or
    $b.mineral_sites -ne 1 -or $b.new_mineral_sites -ne $created -or $b.mineral_blocks -ne 9*$created -or
    $b.pastures -ne 1 -or $b.herds_created -ne $created -or ($Point.armadillos -split ',').Count -ne 2 -or
    $b.places -or $b.breaks -ne $created -or $b.survival_breaks -ne $created -or
    $b.owned_count -ne 14 -or $b.blocks.Count -ne 14 -or $Point.owned -ne 14 -or
    !$Point.target_air -or $Point.sand -ne 3 -or $Point.gravel -ne 2 -or $Point.drops+$Point.inventory -ne 1){
  throw 'Expected a depleted sand bank, one sand item and an unchanged starter outcrop.'
 }
 foreach($cell in $b.blocks){
  $key="$($cell.x), $($cell.y), $($cell.z)"
  if($key -ceq '14, 64, 14' -or $Point.blocks.$key -cne $cell.state){throw "Wrong settled block at $key."}
 }
}

Invoke-MineComeGameplayScenario -Phase bank -JavaHome $JavaHome -ReceiverPath $ReceiverPath -Commands @() `
 -Stages bank,mined -ResumeStages @('reloaded') -Verify {
 param($s,$f,$checks,$b,$folder)
 $m=$s.movement
 $start=$checks.start
 $bank=$checks.bank
 $after=$checks.mined
 Assert-MineComeBank $s $after $true
 if(!$m.first_attachment -or $start.owned -ne 9 -or $start.sand -or $start.gravel -or !$start.target_air -or
    $start.acknowledged -ne 5 -or $start.armadillos -or $start.digest -cne $m.terrain_digest -or
    [Math]::Abs($start.x) -gt .01 -or [Math]::Abs($start.z) -gt .01 -or
    $m.client_walk -lt 16 -or $m.server_walk -lt 16 -or $bank.tick -le $start.tick -or $after.tick-$bank.tick -lt 25 -or
    !$bank.survival -or $bank.owned -ne 15 -or $bank.sand -ne 4 -or $bank.gravel -ne 2 -or $bank.target_air -or
    $bank.blocks.'14, 64, 14' -cne 'minecraft:sand' -or !$bank.empty_hand -or $bank.slot -ne 8 -or
    $bank.drops -or $bank.inventory -or $bank.mined -or $after.mined -ne 1 -or
    $f.images[0].world_sha256 -ceq $f.images[1].world_sha256){
  throw 'Expected a walk from spawn, six generated cells and one empty-handed sand harvest.'
 }
 foreach($cell in $start.blocks.PSObject.Properties){
  $key=$cell.Name
  if($cell.Value -cne $bank.blocks.$key){throw "Starter mineral changed at $key."}
 }
 foreach($cell in $after.blocks.PSObject.Properties){
  $key=$cell.Name
  if($cell.Value -cne $bank.blocks.$key){throw "Unmined block changed at $key."}
 }
 $ack=Get-Content -LiteralPath (Join-Path $folder 'terrain-ack.json') -Raw|ConvertFrom-Json
 $tile=Join-Path (Split-Path -Parent $folder) 'trail-5.json'
 if($ack.kind -cne 'minecome_gameplay_terrain_ack_v1' -or $ack.status -cne 'admitted' -or
    $ack.run -cne $s.run -or $ack.world_id -cne $s.world_id -or $ack.generation -ne 5 -or
    $ack.tx -ne 3 -or $ack.tz -ne 2 -or $ack.coverage_digest -cne $m.terrain_digest -or
    $ack.tile_sha256 -cne (Get-FileHash -LiteralPath $tile).Hash.ToLowerInvariant()){
  throw 'The final terrain receipt differs from the southeast tile.'
 }
} -Reopen {
 param($s,$f,$checks,$b,$folder,$first)
 $before=$first.fixture.checks.mined
 $now=$checks.reloaded
 Assert-MineComeBank $s $now $false
 foreach($axis in 'x','y','z'){
  if([Math]::Abs($before.$axis-$now.$axis) -gt .01){throw "Player resume changed $axis."}
 }
 if($now.armadillos -cne $before.armadillos -or $now.digest -cne $before.digest -or (Test-Path -LiteralPath (Join-Path $folder 'terrain-ack.json'))){
  throw 'Unexpected terrain regeneration on reopen.'
 }
 foreach($cell in $before.blocks.PSObject.Properties){
  $key=$cell.Name
  if($now.blocks.$key -cne $cell.Value){throw "Reload changed saved block at $key."}
 }
}
