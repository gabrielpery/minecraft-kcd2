[CmdletBinding()]
param([string]$JavaHome='C:/Program Files/Java/jdk-24',[string]$ReceiverPath,[switch]$Respawn)
. (Join-Path $PSScriptRoot 'powershell7.ps1')
if($PSVersionTable.PSVersion.Major -lt 7){
 $code=Invoke-MineComePowerShell7 -ScriptPath $PSCommandPath -BoundParameters $PSBoundParameters
 if($code -ne 0){throw "Gameplay check failed with exit code $code"}
 return
}
$ErrorActionPreference='Stop';Set-StrictMode -Version Latest
. (Join-Path $PSScriptRoot 'GameplayScenario.ps1')

function Assert-MineComeBedSession($Fixture,$Checks,$Blocks,[switch]$Reopened){
 $names=if($Reopened){'reloaded','midnight','night','loot'}else{'supplied','placed','used'}
 $placed=[int](!$Reopened);$broken=[int]([bool]$Reopened)
 if($Fixture.stage -cne $names[-1] -or $Blocks.places -ne $placed -or $Blocks.ground_places -ne $placed -or
    $Blocks.breaks -ne $broken -or $Blocks.survival_breaks -ne $broken -or $Blocks.bed_uses -ne 1 -or
    $Blocks.owned_count -ne 2*$placed -or $Blocks.blocks.Count -ne 2*$placed){
  throw 'Bed placement, use, break or ownership counters differ.'
 }
 $foot='minecraft:red_bed[facing=east,occupied=false,part=foot]'
 $head='minecraft:red_bed[facing=east,occupied=false,part=head]'
 if(!$Reopened){
  $cells=@($Blocks.blocks | ForEach-Object {"$($_.x),$($_.y),$($_.z)=$($_.state)"})
  if($cells[0] -cne "1,64,1=$foot" -or $cells[1] -cne "2,64,1=$head"){throw 'Saved bed cells differ.'}
 }
 $previous=-1
 foreach($name in $names){
  $at=$Checks.$name
  $night=$name -in 'midnight','night','loot'
  $yaw=if($night){-53.130102}else{-90}
  $start=if($night){18000}else{6000}
  if($at.tick -le $previous -or $at.mode -cne 'survival' -or $at.rain -or $at.day -eq $night -or
     $at.time -lt $start -or $at.time -ge $start+3000 -or [Math]::Abs($at.yaw-$yaw) -gt .01 -or
     $at.sleeping -or $at.sleeps -ne 0){throw "Time, mode, view or sleep differs at $name."}
  $previous=$at.tick
  $spawn=if($name -in 'supplied','placed'){'none'}else{'2,64,1'}
  $angle=if($name -eq 'midnight'){-90}else{$yaw}
  if($at.dimension -cne 'minecraft:overworld' -or $at.forced -or $at.spawn -cne $spawn -or
     ($spawn -ne 'none' -and [Math]::Abs($at.spawn_angle-$angle) -gt .01)){
   throw "Expected the unforced bed spawn to follow each use at $name."
  }
  $pair=$name -notin 'supplied','loot'
  $expectedFoot=if($pair){$foot}else{'minecraft:air'}
  $expectedHead=if($pair){$head}else{'minecraft:air'}
  $held=$name -eq 'supplied'
  foreach($view in @($at,$at.client)){
   if($view.slot -ne 0 -or $view.beds -ne [int]$held -or $view.empty_hand -eq $held -or
      $view.foot -cne $expectedFoot -or $view.head -cne $expectedHead -or $at.owned -ne 2*[int]$pair -or
      $view.red_bed_entities -ne $at.owned -or $view.dropped_beds -ne [int]($name -eq 'loot')){
    throw "Bed halves, inventory or drop differ at $name."
   }
  }
 }
 $image=$Fixture.images[0]
 if($image.metadata.screen_kind -cne 'none' -or $image.metadata.rendered_world_blocks -ne 2 -or
    !$image.depth_finite_unit_range -or $image.red_bed_pixels -lt 500 -or $image.world_with_depth_pixels -lt $image.red_bed_pixels){
  throw 'Expected a red bed with two visible halves and valid world depth.'
 }
}

$resumeCheck={
 param($Session,$Fixture,$Checks,$Blocks,$Folder,$First)
 Assert-MineComeBedSession $Fixture $Checks $Blocks -Reopened
 foreach($key in 'spawn','spawn_angle','dimension','forced','foot','head','owned','red_bed_entities','beds','dropped_beds'){
  if($Checks.reloaded.$key -cne $First.fixture.checks.used.$key){throw "Bed reload differs at $key."}
 }
 if($Blocks.revision -le $First.blocks.revision){throw 'Bed removal did not advance the saved block revision.'}
}
$commands=@('/gamemode survival','/weather clear','/time set noon','/item replace entity @s hotbar.0 with minecraft:red_bed')
if($Respawn){
 $commands+=@('/kill @s','/item replace entity @s hotbar.0 with minecraft:dirt','/kill @s','/kill @s')
 Invoke-MineComeGameplayScenario -Phase bed-life -JavaHome $JavaHome -ReceiverPath $ReceiverPath -Commands $commands -Stages placed -Verify {
  param($Session,$Fixture,$Checks,$Blocks,$Folder)
  $r=$Session.respawn
  if($Fixture.stage -cne 'fallback' -or ($Checks.PSObject.Properties.Name -join '|') -cne 'supplied|placed|used|dead|reborn|remove|covered|dead_again|nearby|clear|dead_last|fallback' -or
     $r.pending -or $r.native_required -or $r.death_ack_epoch -ne 3 -or $r.respawn_ack_epoch -ne 3 -or
     $r.client_rebound_epoch -ne 3 -or $r.nearby_respawns -ne 1 -or $r.bed_respawns -ne 1 -or $r.missing_beds -ne 1 -or
     $Blocks.places -ne 2 -or $Blocks.survival_breaks -ne 2 -or $Blocks.breaks -ne 2 -or $Blocks.bed_uses -ne 1 -or
     $Blocks.owned_count -ne 0 -or $Fixture.images[0].red_bed_pixels -lt 500){
   throw 'Bed checkpoint or respawn accounting differs.'
  }
  $last=-1
  foreach($name in $Checks.PSObject.Properties.Name){
   $s=$Checks.$name
   $dead=$name -in 'dead','dead_again','dead_last'
   $covered=$name -in 'covered','dead_again','nearby'
   $hp=if($dead){0}else{20}
   $count=if($name -in 'dead_last','fallback'){3}elseif($name -in 'dead_again','nearby','clear'){2}elseif($name -in 'dead','reborn','remove','covered'){1}else{0}
   $head=if($name -in 'supplied','placed','nearby','clear','dead_last','fallback'){'none'}else{'2,64,1'}
   $parts=if($name -in 'placed','used','dead','reborn'){2}else{0}
   if($last -ge $s.tick -or $s.health -ne $hp -or $s.deaths -ne $count -or $s.mode -cne 'survival' -or
      $s.spawn -cne $head -or $s.sleeping -or $s.forced -or $s.owned -ne ($parts+[int]$covered) -or $s.origin_blocked -ne $covered -or
      $s.red_bed_entities -ne $parts -or $s.client.red_bed_entities -ne $parts){throw "Unexpected respawn state at $name."}
   $last=$s.tick
  }
  $n=$Checks.nearby
  if([Math]::Abs($n.x*$n.x+$n.z*$n.z-.5) -gt .015 -or [Math]::Abs($n.y-64) -gt .1){throw 'Expected clear ground beside the blocked origin.'}
  $e=$Checks.reborn
  $o=$Checks.fallback
  if(($e.x-2.5)*($e.x-2.5)+($e.y-64.5)*($e.y-64.5)+($e.z-1.5)*($e.z-1.5) -ge 9 -or
     $e.x*$e.x+$e.z*$e.z -lt .25 -or $o.x*$o.x+$o.z*$o.z -gt .01 -or [Math]::Abs($o.y-64) -gt .1 -or
     $e.food -ne 20 -or $o.food -ne 20){throw 'Expected a safe exit by the bed followed by the captured origin.'}
 }
 return
}

Invoke-MineComeGameplayScenario -Phase bed -JavaHome $JavaHome -ReceiverPath $ReceiverPath -Commands $commands `
 -Stages placed -ResumeStages reloaded -ResumeCommands '/time set midnight' -Reopen $resumeCheck -Verify {
 param($Session,$Fixture,$Checks,$Blocks,$Folder)
 Assert-MineComeBedSession $Fixture $Checks $Blocks
}
