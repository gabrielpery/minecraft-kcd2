# Command-free Survival walk on four synthetic eastward terrain admissions.
# -Graze adds a third launch with one shears command and a scripted grazing goal.
[CmdletBinding()]
param([string]$JavaHome='C:/Program Files/Java/jdk-24',[string]$ReceiverPath,[switch]$Graze)
. (Join-Path $PSScriptRoot 'powershell7.ps1')
if($PSVersionTable.PSVersion.Major -lt 7){
 $code=Invoke-MineComePowerShell7 -ScriptPath $PSCommandPath -BoundParameters $PSBoundParameters
 if($code -ne 0){throw "Trail check failed with exit code $code"}
 return
}
$ErrorActionPreference='Stop';Set-StrictMode -Version Latest
. (Join-Path $PSScriptRoot 'GameplayScenario.ps1')

function Test-MineComeGrassCell($Key,$State){
 return $Key -cmatch '^1[4-7], 64, -[23]$' -and $State -cin 'minecraft:grass_block[snowy=false]','minecraft:dirt'
}
function Assert-MineComeTrailCell($Key,$Before,$Now){
 if($Before -cne $Now -and !((Test-MineComeGrassCell $Key $Before) -and (Test-MineComeGrassCell $Key $Now))){
  throw "Unexpected trail cell change at $Key ($Before to $Now)."
 }
}
function Assert-MineComeTrail($Session,$Fixture,$Point,[bool]$Fresh,[int]$ImageIndex=0){
 $m=$Session.movement;$b=$Session.blocks
 $admitted=4*[int]$Fresh
 if($Session.new_world -ne $Fresh -or $Session.survival_start -ne $Fresh -or $Session.starter_supplies -ne $Fresh -or
    !$Point.survival -or $Point.x -lt 12.35 -or $Point.x -ge 18 -or [Math]::Abs($Point.y-64) -gt .01 -or
    [Math]::Abs($Point.z) -gt .02 -or $Point.acknowledged -ne $admitted -or $Point.generation -ne 4 -or
    $Point.tiles -ne 5 -or $Point.digest -cne $m.terrain_digest -or $m.terrain_generation -ne 4 -or
    $m.terrain_tiles -ne 5 -or $m.terrain_admissions -ne $admitted -or $m.terrain_client_generation -ne 4 -or
    $m.terrain_server_generation -ne 4 -or $m.terrain_transition -or $m.terrain_failure -or
    !$m.resume_checkpoint_present -or !$m.client_collision_released -or !$m.server_collision_released -or
    $m.command_travels -or $m.command_refusals){
  throw 'Unexpected Survival start, player checkpoint, coverage or terrain receipt count.'
 }
 foreach($axis in 'x','y','z'){
  if([Math]::Abs($m.resume_checkpoint.$axis-$Point.$axis) -gt .04 -or
     [Math]::Abs($m.server_position.$axis-$Point.$axis) -gt .04){throw "Unsettled player at $axis."}
 }
 if($b.pastures -ne 1 -or $b.herds_created -ne [int]$Fresh -or $b.mineral_sites -ne 2 -or
    $b.new_mineral_sites -ne 2*[int]$Fresh -or $b.mineral_blocks -ne ($Point.owned-8)*[int]$Fresh -or
    $b.pasture_blocks_created -ne 8*[int]$Fresh -or $Point.grass+$Point.dirt -ne 8 -or
    $b.owned_count -ne $Point.owned -or $b.blocks.Count -ne $Point.owned -or
    $Point.remote -lt 4 -or $Point.remote -gt 7 -or $Point.owned -ne 17+$Point.remote -or
    $b.places -or $b.breaks -or $Point.other_animals -or $Point.client_other_animals){
  throw 'Outcrops, ownership or the number of generated herds differs.'
 }
 $turf=0
 foreach($cell in $b.blocks){
  $key="$($cell.x), $($cell.y), $($cell.z)"
  Assert-MineComeTrailCell $key $Point.blocks.$key $cell.state
  if(Test-MineComeGrassCell $key $cell.state){$turf++}
 }
 if($turf -ne 8){throw 'Incomplete sheep pasture.'}
 $image=$Fixture.images[$ImageIndex];$meta=$image.metadata
 $drawn=@($meta.world_mob_details|Where-Object {$_.type -ceq 'minecraft:sheep' -and $_.health -gt 0}|
  ForEach-Object {$_.id}|Sort-Object)
 if($Point.sheep.Count -ne 2 -or $Point.sheep[0] -ceq $Point.sheep[1] -or
    ($Point.sheep -join '|') -cne ($Point.client_sheep -join '|') -or
    ($Point.sheep -join '|') -cne ($drawn -join '|') -or $meta.world_mobs -lt 2 -or
    !$meta.world_block_pixels -or $meta.rendered_world_blocks -lt 1 -or
    $image.world_with_depth_pixels -lt 100 -or $image.world_with_depth_pixels -gt $image.world_pixels){
  throw 'Adult sheep identities or world render evidence differ.'
 }
}
$extra=@{}
if($Graze){
 $extra.ReturnCommands=@('/item replace entity @s hotbar.7 with minecraft:shears')
 $extra.ReturnStages=@('sheared','regrown')
 $extra.ReturnCheck={
  param($s,$f,$checks,$b,$folder,$first)
  $original=$first.fixture.checks.pasture;$cut=$checks.sheared;$fed=$checks.regrown
  Assert-MineComeTrail $s $f $cut $false
  Assert-MineComeTrail $s $f $fed $false 1
  foreach($point in $cut,$fed){
   if($point.digest -cne $original.digest -or $point.owned -ne $original.owned -or
      ($point.sheep -join '|') -cne ($original.sheep -join '|') -or $point.target -cnotin $original.sheep -or
      $point.shears_damage -ne 1 -or $point.client_shears_damage -ne 1 -or
      ($point.shorn -join '|') -cne ($point.client_shorn -join '|')){
    throw 'Expected one shears use on a sheep from the original persisted pasture.'
   }
   foreach($cell in $original.blocks.PSObject.Properties){
    $key=$cell.Name
    Assert-MineComeTrailCell $key $cell.Value $point.blocks.$key
   }
  }
  $support=$fed.grass_to_dirt
  if($b.mob_interactions -ne 1 -or $b.mob_attacks -or $b.mob_refusals -or $b.egg_uses -or
     $b.mob_last_action -cne 'interact_sent' -or $cut.shorn.Count -ne 1 -or $cut.shorn[0] -cne $cut.target -or
     $cut.wool -lt 1 -or $cut.wool -gt 3 -or $fed.wool -ne $cut.wool -or $fed.shorn.Count -or
     $fed.target -cne $cut.target -or $fed.tick -le $cut.tick -or !$fed.scripted_grazing_goal -or
     $fed.goal_ticks -lt 1 -or $fed.goal_ticks -gt 40 -or !(Test-MineComeGrassCell $support $cut.blocks.$support) -or
     $cut.blocks.$support -cne 'minecraft:grass_block[snowy=false]'){
   throw 'Missing normal shearing, wool drops or vanilla regrowth on an owned grass block.'
  }
  Write-Output "TRAIL_GRAZE_PASS wool=$($fed.wool) wear=1 scripted_goal_ticks=$($fed.goal_ticks) grass_to_dirt=$support"
 }
}
Invoke-MineComeGameplayScenario @extra -Phase trail -JavaHome $JavaHome -ReceiverPath $ReceiverPath -Commands @() `
 -Stages @('pasture') -ResumeStages @('resumed') -Verify {
 param($s,$f,$checks,$b,$folder)
 Assert-MineComeTrail $s $f $checks.pasture $true
 $m=$s.movement;$a=$checks.start
 if(!$m.first_attachment -or $a.acknowledged -ne 4 -or $a.digest -cne $m.terrain_digest -or
    $a.owned -ne 9 -or $a.remote -or $a.grass -or $a.dirt -or $a.sheep.Count -or $a.client_sheep.Count -or
    [Math]::Abs($a.x) -gt .01 -or $m.client_walk -lt 12 -or $m.server_walk -lt 12){
  throw 'Expected an initially empty pasture and a walk from the original spawn.'
 }
 $ack=Get-Content -LiteralPath (Join-Path $folder 'terrain-ack.json') -Raw|ConvertFrom-Json
 $tile=Join-Path (Split-Path -Parent $folder) 'trail-4.json'
 if($ack.kind -cne 'minecome_gameplay_terrain_ack_v1' -or $ack.status -cne 'admitted' -or
    $ack.run -cne $s.run -or $ack.world_id -cne $s.world_id -or $ack.generation -ne 4 -or
    $ack.tx -ne 4 -or $ack.tz -ne 0 -or $ack.coverage_digest -cne $m.terrain_digest -or
    $ack.tile_sha256 -cne (Get-FileHash -LiteralPath $tile).Hash.ToLowerInvariant()){
  throw 'Final terrain acknowledgement differs from this run and the fourth supplied tile.'
 }
 Write-Output "TRAIL_SURVIVAL_PASS admissions=4 walked=$($checks.pasture.x) sheep=2 remote=$($checks.pasture.remote)"
} -Reopen {
 param($s,$f,$checks,$b,$folder,$first)
 $now=$checks.resumed;$before=$first.fixture.checks.pasture
 Assert-MineComeTrail $s $f $now $false
 foreach($axis in 'x','y','z'){
  if([Math]::Abs($before.$axis-$now.$axis) -gt .01){throw "Player resume changed $axis."}
 }
 if($now.digest -cne $before.digest -or $now.owned -ne $before.owned -or
    ($now.sheep -join '|') -cne ($before.sheep -join '|') -or
    (Test-Path -LiteralPath (Join-Path $folder 'terrain-ack.json'))){
  throw 'Reload changed captured terrain, owned blocks or sheep identity.'
 }
 foreach($cell in $before.blocks.PSObject.Properties){
  $key=$cell.Name
  Assert-MineComeTrailCell $key $cell.Value $now.blocks.$key
 }
 Write-Output 'TRAIL_REOPEN_PASS player=true terrain=true identical_sheep=2 new_herds=0 new_outcrops=0'
}
