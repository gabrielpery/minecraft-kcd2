# Fish in a small Survival pool, using vanilla bite timing, loot and experience.
[CmdletBinding()]
param([string]$JavaHome='C:/Program Files/Java/jdk-24',[string]$ReceiverPath)
. (Join-Path $PSScriptRoot 'powershell7.ps1')
if($PSVersionTable.PSVersion.Major -lt 7){
 $code=Invoke-MineComePowerShell7 -ScriptPath $PSCommandPath -BoundParameters $PSBoundParameters
 if($code -ne 0){throw "Fishing check failed with exit code $code"}
 return
}
$ErrorActionPreference='Stop'
Set-StrictMode -Version Latest
. (Join-Path $PSScriptRoot 'GameplayScenario.ps1')

$commands=@('/gamemode survival','/weather clear','/gamerule doMobSpawning false',
 '/item replace entity @s hotbar.0 with minecraft:stone 4',
 '/item replace entity @s hotbar.1 with minecraft:water_bucket',
 '/item replace entity @s hotbar.2 with minecraft:fishing_rod')
Invoke-MineComeGameplayScenario -Phase fishing -JavaHome $JavaHome -ReceiverPath $ReceiverPath -Commands $commands `
 -Stages floating,released,cast,caught -Verify {
 param($s,$f,$checks,$b,$folder)
 if($b.places -ne 4 -or $b.ground_places -ne 4 -or $b.water_pours -ne 1 -or
    $b.breaks -or $b.water_pickups -or $b.owned_count -ne 5){
  throw 'Fishing changed the four-wall basin or its water source.'
 }
 $first=$checks.floating
 $release=$checks.released
 $cast=$checks.cast
 $bite=$checks.bite
 $end=$checks.caught
 if($first.casts -ne 1 -or $first.damage -or $release.casts -ne 1 -or $release.damage -or
    $release.slot -or $cast.casts -ne 2 -or $cast.damage -or $first.id -ceq $cast.id -or
    $first.tick -ge $release.tick -or $release.tick -ge $cast.tick -or $cast.tick -ge $bite.tick){
  throw 'Expected an initial float, removal on slot change and a fresh cast.'
 }
 foreach($i in 0,2){
  $point=if($i -eq 0){$first}else{$cast}
  $frame=$f.images[$i]
  $meta=$frame.metadata
  if($point.slot -ne 2 -or $point.bobbers -ne 1 -or $point.x -lt 2 -or $point.x -ge 3 -or
     $point.z -lt 0 -or $point.z -ge 1 -or $point.y -lt 64 -or $point.y -gt 65.2 -or
     $frame.float_pixels -lt 10 -or $frame.line_pixels -lt 15 -or
     $meta.projectile_render_count -ne 1 -or $meta.projectiles[0].type -cne 'minecraft:fishing_bobber' -or
     $meta.projectiles[0].owner -cne $f.player_id -or $meta.projectiles[0].id -cne $point.id -or
     $f.images[$i+1].metadata.projectile_render_count -or $frame.world_sha256 -ceq $f.images[$i+1].world_sha256){
   throw "Fishing line or bobber render differs at $($frame.stage)."
  }
 }
 if($b.rod_casts -ne $end.casts -or $b.rod_retrievals -ne ($end.casts-1) -or $b.rod_refusals -or
    $s.water_particle_frames -le 0 -or $f.images[1].float_pixels -or $f.images[1].line_pixels){
  throw 'Rod gestures, splash effects or the empty pool control differed.'
 }
 $active=if($end.casts -eq 3){$checks.retry}else{$cast}
 if($bite.id -cne $active.id -or $bite.countdown -lt 6 -or $bite.countdown -gt 40 -or $bite.xp -or
    $end.tick -le $bite.tick -or $end.casts -notin 2,3 -or $end.damage -ne 1 -or $end.xp -lt 1 -or $end.xp -gt 6 -or
    $release.bobbers -or $release.id -or $end.bobbers -or $end.id -or $end.slot -ne 2){
  throw 'Expected a real bite, a single durability point, vanilla experience and no remaining bobber.'
 }
 Write-Output "FISHING_CATCH casts=$($end.casts) xp=$($end.xp) fish_stat=$($end.fish) loot=$($end.loot)"
}
