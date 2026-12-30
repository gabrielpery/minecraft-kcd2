# One burst per qualifying, confirmed victim. Rounding happens before
# summing, per PlayerEntity.attack in Yarn 1.21.1+build.3.
function Assert-GameplayHitIndicators($Session,[double[]]$Damage){
 $bursts=0;$count=0
 foreach($value in $Damage){
  if(![double]::IsFinite($value) -or $value -le 0){throw 'Invalid damage measurement.'}
  if($value -gt 2){$bursts++;$count+=[int][Math]::Floor($value*.5)}
 }
 $c=$Session.combat
 if($bursts -lt 1 -or $c.hit_indicator_bursts -ne $bursts -or $c.hit_indicator_count -ne $count -or
    $Session.hit_particle_frames -lt 1){
  throw "Missing or repeated damage indicators. Expected $count particles in $bursts bursts and at least one rendered frame."
 }
}

# Single-target verification only. Positions are relative to the entity root
# so walking away alone cannot count as an upper-body response.
function Measure-GameplayHitReaction([object[]]$Samples,[string]$Run,$Fixture){
 $window=$Fixture.reaction_window
 if($window.kind -cne 'minecome_native_combat_reaction_window_v1' -or $window.world_id -cne $Fixture.world_id -or
    $window.actor_token -ne $Fixture.target_token -or $window.elapsed_ms -lt 1200 -or
    $window.before -le $window.after -or [Math]::Abs($window.before-$Fixture.native_health_before) -gt .01 -or
    [Math]::Abs($window.after-$Fixture.native_health_after) -gt .01){
  throw 'Missing the single confirmed hit observation window.'
 }
 $before=0;$last=-1;$hit=$false
 foreach($row in $Samples){
  if($row.schema -ne 1 -or $row.run -cne $Run -or $row.time -le $last -or $row.head.Count -ne 3 -or $row.chest.Count -ne 3){
   throw 'Invalid NPC skeleton observation sequence.'
  }
  foreach($x in @($row.head)+@($row.chest)+@($row.time,$row.hp)){
   if($null -eq $x -or ![double]::IsFinite([double]$x)){throw 'Invalid NPC skeleton sample.'}
  }
  if([Math]::Abs($row.hp-$window.before) -le .01){
   if($hit){throw 'Health returned to baseline in a single-hit check.'}
   $before++
  }elseif([Math]::Abs($row.hp-$window.after) -gt .01){throw 'NPC skeleton and damage receipts disagree.'}
  else{$hit=$true}
  $last=$row.time
 }
 if($before -lt 6 -or $Samples.Count-$before -lt 8 -or ($last-$Samples[$before].time) -lt .75){
  throw "The hit did not have enough native frames on both sides ($before before, $($Samples.Count-$before) after)."
 }
 $result=[ordered]@{weapon=$window.weapon;idle_samples=$before;response_samples=$Samples.Count-$before;before_hp=$window.before;after_hp=$window.after}
 $observed=$false
 foreach($bone in 'head','chest'){
  $reference=$Samples[$before-1].$bone
  $idle=0.0;$peak=0.0;$onset=$null;$peakTime=$null;$significant=0
  for($i=0;$i -lt $Samples.Count;$i++){
   $delta=0.0
   for($axis=0;$axis -lt 3;$axis++){
    $shift=$Samples[$i].$bone[$axis]-$reference[$axis]
    $delta+=$shift*$shift
   }
   $distance=[Math]::Sqrt($delta)
   if($i -lt $before){$idle=[Math]::Max($idle,$distance);continue}
   $ms=[Math]::Round(1000*($Samples[$i].time-$Samples[$before].time))
   if($distance -gt $peak){$peak=$distance;$peakTime=$ms}
   if($distance -gt [Math]::Max(.04,2*$idle) -and $ms -le 500){
    if($null -eq $onset){$onset=$ms}
    $significant++
   }
  }
  $result[$bone]=[ordered]@{idle_m=[Math]::Round($idle,5);peak_m=[Math]::Round($peak,5);peak_ms=$peakTime;onset_ms=$onset;response_samples=$significant}
  if($significant -ge 2){$observed=$true}
 }
 $result.native_motion_observed=$observed
 [pscustomobject]$result
}
