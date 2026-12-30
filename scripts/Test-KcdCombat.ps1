# A real NPC, vanilla melee or projectile impacts, and normal save/cleanup. No physical-input claim.
[CmdletBinding()]
param([Parameter(Mandatory)][string]$BundleDirectory,[string]$InstanceDirectory,[string]$GroundPatchFile,
 [string]$JavaHome='C:/Program Files/Java/jdk-24',[switch]$ProjectileCheck,[switch]$CrossbowCheck,[switch]$TridentCheck,[switch]$RiptideCheck,[switch]$PiercingCheck,
 [ValidateSet('','plain','edge','fire',IgnoreCase=$false)][string]$SweepCheck='',[switch]$FlameCheck,[switch]$HarmingAmmo,[switch]$FileBridge)
. (Join-Path $PSScriptRoot 'powershell7.ps1')
if($PSVersionTable.PSVersion.Major -lt 7){$code=Invoke-MineComePowerShell7 -ScriptPath $PSCommandPath -BoundParameters $PSBoundParameters;if($code -ne 0){throw "Native combat check failed: $code"};return}
$ErrorActionPreference='Stop';Set-StrictMode -Version Latest
if($HarmingAmmo -and !$FlameCheck){throw 'Use HarmingAmmo with FlameCheck.'}
if($FlameCheck){
 if($CrossbowCheck -or $TridentCheck -or $RiptideCheck -or $PiercingCheck -or $SweepCheck){throw 'Run the Flame bow separately.'}
 $ProjectileCheck=$true
}
if($SweepCheck -and ($ProjectileCheck -or $CrossbowCheck -or $TridentCheck -or $RiptideCheck -or $PiercingCheck)){
 throw 'Run the sword sweep separately from the other weapons.'
}
if($PiercingCheck -and ($TridentCheck -or $RiptideCheck -or $CrossbowCheck)){throw 'Run the Piercing check separately with two native targets.'}
if($RiptideCheck -and ($ProjectileCheck -or $CrossbowCheck -or $TridentCheck)){throw 'Riptide is a contact attack. Run it separately from projectile checks.'}
if($TridentCheck -and $CrossbowCheck){throw 'Run the trident and crossbow checks separately.'}
if($TridentCheck -or $CrossbowCheck -or $PiercingCheck){$ProjectileCheck=$true}
$restCheck=$ProjectileCheck -and !$CrossbowCheck -and !$TridentCheck -and !$PiercingCheck -and !$FlameCheck
. (Join-Path $PSScriptRoot 'KcdToolsProbeHelpers.ps1')
. (Join-Path $PSScriptRoot 'GameplayHudProfile.ps1')
. (Join-Path $PSScriptRoot 'GameplayHudSessionGuard.ps1')
. (Join-Path $PSScriptRoot 'GameplayCombatReaction.ps1')
if($TridentCheck -or $CrossbowCheck -or $SweepCheck -or $FlameCheck){
 . (Join-Path $PSScriptRoot 'GameplayCombatHost.ps1')
}
if($TridentCheck -or $RiptideCheck -or $PiercingCheck -or $SweepCheck -or $FlameCheck){
 if($InstanceDirectory -and (Test-Path -LiteralPath (Resolve-MineComeGameplayPath $InstanceDirectory -InRuntime))){
  if($SweepCheck -or $FlameCheck){throw 'Native enchantment checks require a new disposable instance in runtime.'}
  if($PiercingCheck){throw 'Native Piercing requires a new disposable instance in runtime.'}
  throw 'Native trident checks require a new disposable instance in runtime.'
 }
}

function Assert-NativeArrowRest($Fixture,$Capture,[string]$SavedDirectory){
 $frames=@($Fixture.arrow_rest)
 $shot=$Capture.metadata.projectiles[0]
 if($frames.Count -lt 16 -or $frames.Count -gt 128 -or $frames[-1].utc_ms-$frames[0].utc_ms -lt 2300 -or
    $frames[-1].utc_ms -ne $Capture.metadata.captured_utc_ms -or $frames[-1].frame -ne $Capture.metadata.rest_draw.frame -or
    $frames[-1].pixels -ne $Capture.world_depth_pixels){
  throw 'Insufficient matched close-range arrow frames after the normal impact shake.'
 }
 $last=[long]$Fixture.settled_utc_ms
 $number=0
 foreach($row in $frames){
  foreach($field in 'frame','utc_ms','x','y','z','yaw','pitch','pixels','dx','dy','distance','shake','max_angle_delta'){
   if($row.$field -isnot [ValueType] -or $row.$field -is [bool] -or ![double]::IsFinite([double]$row.$field)){throw "Invalid resting shaft measurement $field."}
  }
  if($row.id -cne $shot.id -or $row.shake -ne 0 -or $row.utc_ms -le $last -or $row.frame -le $number -or
     $row.distance -lt 1 -or $row.distance -gt 8 -or $row.pixels -lt 20 -or
     $row.max_angle_delta -lt 0 -or $row.max_angle_delta -gt 1e-4 -or
     [Math]::Abs($row.x-$shot.x) -gt 1e-7 -or [Math]::Abs($row.y-$shot.y) -gt 1e-7 -or [Math]::Abs($row.z-$shot.z) -gt 1e-7 -or
     [Math]::Abs($row.yaw-$frames[0].yaw) -gt 1e-4 -or [Math]::Abs($row.pitch-$frames[0].pitch) -gt 1e-4){
   throw 'Resting arrow changed identity, pose, visibility or timing.'
  }
  $last=$row.utc_ms;$number=$row.frame
 }
 foreach($axis in 'dx','dy'){
  $range=$frames|Measure-Object -Property $axis -Minimum -Maximum
  if($range.Maximum-$range.Minimum -gt 1.5){throw 'Resting arrow shifted relative to the submitted camera.'}
 }
 $raw=Join-Path $SavedDirectory 'native-combat-scenery-layers.bin'
 if($Capture.layers_file -cne 'native-combat-scenery-layers.bin' -or (Get-Item -LiteralPath $raw).Length -ne 11059200 -or
   (Get-FileHash -LiteralPath $raw).Hash.ToLowerInvariant() -cne $Capture.layers_sha256){
  throw 'Resting arrow replay planes differ from the verified capture.'
 }
}
function Assert-NativeBurnProof($Session,$Verification,$HostCombat,[string]$FixtureRun,[bool]$Bow,[string]$SavedDirectory,[bool]$Combined=$false){
 $f=$Session.fixture;$c=$Session.combat;$guest=$c.burns;$observed=$f.burn
 $ticks=if($Bow){4}else{7};$level=if($Bow){1}else{2};$total=if($Bow){4}else{14}
 $flames=@($f.images|Where-Object stage -CEQ 'fire')
 if($flames.Count -ne 1 -or $flames[0].world_depth_pixels -lt 100 -or $flames[0].world_pixels -lt 100 -or
    $flames[0].world_file -cne 'native-combat-fire-world.png' -or
    (Get-FileHash -LiteralPath (Join-Path $SavedDirectory 'native-combat-fire-world.png')).Hash.ToLowerInvariant() -cne $flames[0].world_sha256 -or
    $flames[0].metadata.no_world_pixels -or $flames[0].metadata.effect_particles -or $flames[0].metadata.projectile_render_count -or
    $flames[0].metadata.player_pixels -or $flames[0].metadata.rendered_world_blocks -or
    (($flames[0].metadata.burning_actor_tokens|Sort-Object) -join ',') -cne (($observed.targets.token|Sort-Object) -join ',') -or
    $f.images[0].metadata.burning_actor_tokens.Count -or $f.images[-1].metadata.burning_actor_tokens.Count){
    throw 'Missing isolated fire layer for confirmed targets or a leaked effect outside the burn.'
 }
 if($c.fire_aspect_ignitions -ne $(if($Bow){0}else{2}) -or $c.flame_ignitions -ne [int]$Bow){
    throw 'Missing confirmed vanilla ignition or unexpected additional fire sources.'
 }
 if($Combined -and !$Bow){throw 'Tipped ammunition requires a real Flame bow.'}
 if($f.flame_check -ne $Bow -or $Verification.flame_check -ne $Bow -or $f.projectile_check -ne $Bow -or
    $Verification.run -cne $Session.run -or $Verification.combat_fixture_run -cne $FixtureRun -or
    $HostCombat.Run -cne $Session.run -or $f.world_id -cne $Session.world_id -or !$Session.new_world -or
    $Session.standalone -or !$Session.input_connected -or !$f.scripted_guest_input -or $f.velocity_writes_used -or
    !$Verification.combat_check -or $Verification.projectile_check -ne $Bow -or
    $observed.weapon_wear -ne 1 -or $observed.begin_tick -ne $f.points[1].server_tick -or
    $observed.end_tick-$observed.begin_tick -lt ($ticks+2)*20 -or
    $observed.end_tick -gt $f.points[-1].server_tick -or @($f.points|Where-Object ignition_level -NE $level).Count){
    throw 'Missing connected enchantment, stable weapon or expiry observation.'
 }
 $baselines=@{};$maxima=@{}
 if($Bow){
    if($f.flame_harming -isnot [bool] -or $Verification.flame_harming -isnot [bool] -or
       $f.flame_harming -ne $Combined -or $Verification.flame_harming -ne $Combined){
        throw 'Unexpected Flame arrow profile.'
    }
    $ammo=if($Combined){'minecraft:tipped_arrow[minecraft:potion_contents={potion:"minecraft:strong_harming"}] 4'}else{'minecraft:arrow 4'}
    $impact=$HostCombat.Projectiles.LastImpact.reply
    $embedded=@($f.images | Where-Object stage -CEQ 'scenery')
    if($embedded.Count -ne 1 -or $embedded[0].metadata.burning_actor_tokens.Count -ne 0 -or
       $embedded[0].metadata.projectiles.Count -ne 1 -or !$embedded[0].metadata.projectiles[0].burning -or
       $embedded[0].metadata.projectiles[0].id.Replace('-','') -cne $c.projectiles.last_scenery.projectile -or
       $embedded[0].world_depth_pixels -lt 8){
        throw 'The second Flame arrow must burn on the scenery after the target fire expired.'
    }
    if(($f.commands -join '|') -cne ('gamemode survival|item replace entity @s hotbar.0 with minecraft:bow[minecraft:enchantments={levels:{"minecraft:flame":1}}]|item replace entity @s hotbar.1 with '+$ammo) -or
       $c.projectiles.bow_arrows -ne 2 -or $c.projectiles.harming_hits -ne [int]$Combined -or $c.projectiles.actor_hits -ne 1 -or
       $impact.result -cne 'damaged' -or $impact.actor_token -ne $f.target_token -or
       $impact.projectile -cnotmatch '\A[0-9a-f]{32}\z' -or $impact.projectile -cne $c.projectiles.last_impact.projectile -or
       $c.projectiles.last_scenery.projectile -ceq $impact.projectile -or $f.points[1].arrows -ne 3 -or
       $f.points[1].held_damage -ne 1 -or !$f.draw_attack_suppressed){
        throw 'Flame must use the selected ammunition for one NPC hit and an independent scenery shot.'
    }
    if($Combined -and ($c.projectiles.harming_increases -ne 1 -or $c.projectiles.harming_bonus -le 0 -or
        $c.projectiles.harming_bonus -ge 12 -or [Math]::Abs($c.projectiles.damage-12) -gt .001 -or
        $HostCombat.Projectiles.Impacts -ne 1 -or $HostCombat.Projectiles.Damaged -ne 1 -or
        [Math]::Abs(($impact.before-$impact.after)/$f.native_max_health-.60) -gt .001)){
        throw 'Combined Flame and Harming II must share one confirmed twelve-point hit.'
    }
    $source='a'+$impact.projectile;$baselines[[int]$impact.actor_token]=$impact.after;$maxima[[int]$impact.actor_token]=$f.native_max_health
 }else{
    if($f.sweep_check -cne 'fire' -or $f.sweep_targets.Count -ne 2 -or $c.outgoing_hits -ne 1){throw 'Fire Aspect needs both damaged sword targets.'}
    $source='s'+$HostCombat.LastHit.seq
    foreach($row in $f.sweep_targets){$baselines[[int]$row.token]=$row.after;$maxima[[int]$row.token]=$row.max}
 }
 if($guest.dropped -or $guest.pending -or $guest.ticks -ne $total -or $guest.damage_mc -ne $total -or
    $guest.packets -ne $guest.ack -or $guest.packets -ne $guest.batches.Count -or $guest.ack -ne $HostCombat.BurnAck -or
    $guest.packets -ne $HostCombat.BurnCount -or $HostCombat.RecentBurns.Count -ne $guest.packets -or
    $HostCombat.BurnDamageCount -ne $total -or $HostCombat.BurnHitCount -ne $total -or $HostCombat.BurnPending -or
    $HostCombat.BurnRejectedCount -or $HostCombat.BurnStaleCount -or $observed.targets.Count -ne $baselines.Count){
    throw 'Tick counts or acknowledgements differ between Minecraft and KCD2.'
 }
 $left=@{};$clock=@{};$health=$baselines.Clone();$previous=0L
 for($i=0;$i -lt $guest.packets;$i++){
    $batch=$guest.batches[$i];$native=$HostCombat.RecentBurns[$i]
    if($batch.seq -ne $i+1 -or $batch.source_seq -le $previous -or $native.seq -ne $batch.seq -or
       $native.run -cne $Session.run -or $native.result -cne 'applied' -or $native.event -cne 'burn' -or
       $batch.rows.Count -lt 1 -or $batch.rows.Count -gt $baselines.Count -or $native.rows.Count -ne $batch.rows.Count){
        throw 'Fire series differed from the native receipt order.'
    }
    $previous=$batch.source_seq
    for($j=0;$j -lt $batch.rows.Count;$j++){
        $row=$batch.rows[$j];$result=$native.rows[$j];$token=[int]$row.token
        if(!$left.ContainsKey($token)){$left[$token]=$ticks*20}
        if(!$baselines.ContainsKey($token) -or $row.source -cne $source -or $result.source -cne $source -or
           $row.remaining -ne $left[$token] -or $result.remaining -ne $row.remaining -or
           $row.server_tick -le $observed.begin_tick -or $row.server_tick -gt $observed.end_tick -or
           ($clock.ContainsKey($token) -and $row.server_tick-$clock[$token] -ne 20) -or
           $row.damage_mc -ne 1 -or $row.damage_fraction -ne .05 -or $result.result -cne 'damaged' -or $result.token -ne $token -or
           !(Test-GameplayCombatNumber $result.before) -or !(Test-GameplayCombatNumber $result.after) -or
           [Math]::Abs($result.before-$health[$token]) -gt .01 -or [Math]::Abs($result.before-$result.after-$maxima[$token]/20) -gt .01){
            throw 'Fire attribution, vanilla tick timing or native health changed.'
        }
        $clock[$token]=$row.server_tick;$left[$token]-=20;$health[$token]=$result.after
    }
 }
 foreach($result in $observed.targets){
    $token=[int]$result.token
    if(!$baselines.ContainsKey($token) -or !$left.ContainsKey($token) -or $left[$token] -ne 0 -or
       $result.max -ne $maxima[$token] -or [Math]::Abs($result.before-$baselines[$token]) -gt .01 -or
       [Math]::Abs($result.after-$health[$token]) -gt .01){throw 'Final actor health differs from the recorded burn chain.'}
    $baselines.Remove($token)
 }
 if($baselines.Count){throw 'Missing final burn target.'}
}

function Assert-NativeSweepProof($Session,$Verification,$HostCombat,[string]$FixtureRun,[string]$Mode){
 $f=$Session.fixture;$c=$Session.combat;$hit=$HostCombat.LastHit
 if($Mode -cnotin 'plain','edge','fire' -or $Verification.sweep_check -cne $Mode -or $f.sweep_check -cne $Mode -or
    $Verification.run -cne $Session.run -or $HostCombat.Run -cne $Session.run -or $hit.run -cne $Session.run -or
    $Verification.combat_fixture_run -cne $FixtureRun -or $f.world_id -cne $Session.world_id -or
    !$Verification.combat_check -or $Verification.projectile_check -or $f.projectile_check -or
    !$Session.new_world -or $Session.standalone -or !$Session.input_connected -or !$f.scripted_guest_input -or $f.velocity_writes_used){
    throw 'Sword sweep belongs to a different session or weapon.'
 }
 $edge=$Mode -ceq 'edge'
 $item='minecraft:diamond_sword'
 $level=if($edge){3}else{0}
 $amount=if($edge){6.25}else{1}
 if($edge){$item+='[minecraft:enchantments={levels:{"minecraft:sweeping_edge":3}}]'}
 if($Mode -ceq 'fire'){$item+='[minecraft:enchantments={levels:{"minecraft:fire_aspect":2}}]'}
 if(($f.commands -join '|') -cne "gamemode survival|item replace entity @s hotbar.0 with $item" -or
    ($f.points.stage -join '|') -cne 'before|hit|inventory|after' -or !$f.points[0].ready){
    throw 'Sword check needs one fully cooled Survival attack and the original inventory.'
 }
 $prior=-1
 foreach($point in $f.points){
    if($point.server_tick -le $prior -or $point.mode -cne 'survival' -or $point.held -cne 'minecraft:diamond_sword' -or
       $point.weapon_hand -cne 'MAIN_HAND' -or $point.sweeping_edge -ne $level -or $point.held_damage -ne [int]($prior -ge 0)){
        throw "Sword, single wear or server order changed at $($point.stage)."
    }
    $prior=$point.server_tick
 }
 if($c.attacks_dispatched -ne 1 -or $c.outgoing_hits -ne 1 -or $c.hit_ack -ne 1 -or $c.server_rejected -or $c.rejected -or
    $c.server_applied_damage -ne 7 -or $c.sweep_attacks -ne 1 -or $c.sweep_hits -ne 1 -or $c.sweep_damage -ne $amount -or
    $c.last_sweep -isnot [array] -or $c.last_sweep.Count -ne 1 -or $HostCombat.Hits -ne 1 -or $HostCombat.Damaged -ne 1 -or
    $HostCombat.SweepHitCount -ne 1 -or $HostCombat.SweepDamageCount -ne 1 -or $HostCombat.SweepRejectedCount -or
    $hit.seq -ne 1 -or $hit.hit_ack -ne 1 -or $hit.result -cne 'damaged' -or $hit.sweep -isnot [array] -or $hit.sweep.Count -ne 1){
    throw 'Expected exactly one native primary and one secondary hit in one attack.'
 }
 $rows=$f.sweep_targets
 if($rows -isnot [array] -or $rows.Count -ne 2 -or !$rows[0].primary -or $rows[1].primary -or
    $rows[0].token -ne $f.target_token -or $rows[0].token -notin 1,2 -or $rows[1].token -ne 3-$rows[0].token -or
    $rows[1].token -ne $hit.sweep[0].token -or $rows[1].token -ne $c.last_sweep[0].token -or
    !(Test-GameplayCombatNumber $rows[1].range) -or $rows[1].range -le 0 -or $rows[1].range -ge 3 -or
    $hit.sweep[0].result -cne 'damaged' -or $c.last_sweep[0].damage_mc -ne $amount -or $c.last_sweep[0].damage_fraction -ne $amount/20){
    throw 'Adjacent target, reach or enchantment scaling differs.'
 }
 for($i=0;$i -lt 2;$i++){
    $row=$rows[$i];$receipt=if($i){$hit.sweep[0]}else{$hit}
    $damage=if($i){$amount}else{7}
    foreach($value in $row.before,$row.after,$row.max,$receipt.before,$receipt.after){
        if(!(Test-GameplayCombatNumber $value) -or $value -le 0 -or $value -gt $row.max){throw 'Invalid sword health.'}
    }
    if($row.damage_mc -ne $damage -or [Math]::Abs($receipt.before-$row.before) -gt .01 -or
       [Math]::Abs($receipt.after-$row.after) -gt .01 -or [Math]::Abs(($row.before-$row.after)/$row.max-$damage/20) -gt .001){
        throw 'Native health and measured Minecraft sword damage differ.'
    }
 }
}

function Assert-NativePiercingProof($Session,$Verification,$HostCombat,[string]$FixtureRun){
 $f=$Session.fixture;$c=$Session.combat;$p=$c.projectiles;$native=$HostCombat.Projectiles
 if($Verification.run -cne $Session.run -or $Verification.combat_fixture_run -cne $FixtureRun -or
    !$Verification.piercing_check -or !$Verification.combat_check -or !$Verification.projectile_check -or
    !$Verification.projectile_fixture_removed -or $f.world_id -cne $Session.world_id -or
    !$Session.new_world -or $Session.standalone -or !$Session.input_connected -or !$f.scripted_guest_input -or
    $f.velocity_writes_used -or !$f.piercing_check -or !$f.projectile_check -or $f.crossbow_check -or $f.ranged_weapon -cne 'crossbow'){
    throw 'Piercing proof does not belong to this isolated session.'
 }
 if(($f.commands -join '|') -cne 'gamemode survival|item replace entity @s hotbar.0 with minecraft:crossbow[minecraft:enchantments={levels:{"minecraft:piercing":1}}]|item replace entity @s hotbar.1 with minecraft:tipped_arrow[minecraft:potion_contents={potion:"minecraft:strong_harming"}] 4' -or
    ($f.points.stage -join '|') -cne 'before|crossbow_loaded|hit|inventory|after' -or
    !$f.crossbow_load_without_shot_verified -or !$f.crossbow_second_click_fire_verified -or !$f.draw_attack_suppressed -or
    !$f.native_projectile_scenery_verified -or $c.attacks_dispatched -or $c.outgoing_hits -or $c.incoming_hurts){
    throw 'Missing an isolated Survival draw, load, release or landing.'
 }
 for($i=0;$i -lt $f.points.Count;$i++){
    $point=$f.points[$i]
    if($point.weapon_hand -cne 'MAIN_HAND' -or $point.arrows -ne (4-[int]($i -gt 0)) -or
       $point.held_damage -ne [int]($i -ge 2) -or $point.charged -ne ($i -eq 1)){
       throw "Piercing ammo, load or wear changed at $($point.stage)."
    }
 }
 if($f.crossbow_bolts.Count -ne 1 -or $f.crossbow_bolts[0].pierce_level -ne 1 -or !$f.crossbow_bolts[0].collectible -or
    $p.crossbow_arrows -ne 1 -or $p.bow_arrows -ne 0 -or $p.piercing_arrows -ne 1 -or $p.piercing_hits -ne 2 -or
    $p.piercing_batches -ne 1 -or $p.piercing_continued -ne 1 -or $p.actor_hits -ne 2 -or $p.impacts -ne 2 -or
    $p.harming_hits -ne 2 -or $p.harming_increases -ne 2 -or $p.harming_bonus -lt 2 -or $p.harming_bonus -gt 10 -or
    $p.piercing_completed_moves -ne 1 -or $p.rendered_intermediate_samples -lt 1 -or $p.rendered_landing_samples -lt 1 -or
    $p.scenery_hits -ne 1 -or $p.rejected -ne 0 -or $p.pending -or !$p.cleanup_complete -or
    $native.Impacts -ne 1 -or $native.Actors -ne 2 -or $native.Damaged -ne 2 -or $native.Scenery -ne 1 -or
    $native.Rejected -ne 0 -or $native.Abandoned -ne 0 -or $native.Pending -or !$native.CleanupComplete){
    throw 'Expected exactly two native hits and a scenery landing from one collectible bolt.'
 }
 $id=([guid]$f.crossbow_bolts[0].id).ToString('N')
 $impact=$native.LastImpact.reply;$land=$native.LastScenery.reply;$rows=$f.piercing_targets
 if($impact.projectile -cne $id -or $land.projectile -cne $id -or $p.last_impact.projectile -cne $id -or
    $p.last_scenery.projectile -cne $id -or $native.LastImpact.seq -ne $p.last_impact.seq -or
    $native.LastScenery.seq -ne $p.last_scenery.seq -or $impact.segment -ne 1 -or $land.segment -le $impact.segment -or
    $impact.result -cne 'applied' -or $land.result -cne 'scenery' -or $impact.outcomes.Count -ne 2 -or
    $rows.Count -ne 2 -or $rows[0].entry -le 0 -or $rows[1].entry-$rows[0].entry -lt .5 -or
    ($rows.token|Sort-Object) -join ',' -cne '1,2' -or $f.target_token -ne $rows[0].token){
    throw 'Two ordered targets, one flight identity and later scenery were not confirmed.'
 }
 $total=0.;$normalized=0.
 for($i=0;$i -lt 2;$i++){
    $out=$impact.outcomes[$i];$row=$rows[$i]
    if($out.actor_token -ne $row.token -or $out.result -cne 'damaged' -or $out.reason -or
       $out.before -ne $row.before -or [Math]::Abs($out.after-$row.after) -gt .01 -or
       [Math]::Abs(20*($out.before-$out.after)/$row.maximum-12) -gt .01 -or
       $out.after -le 0 -or $out.after -ge $out.before -or $row.maximum -lt $row.before){
       throw 'Native Piercing damage differs from the corresponding live actor snapshot.'
    }
    $total+=$out.before-$out.after;$normalized+=20*($out.before-$out.after)/$row.maximum
 }
 if([Math]::Abs($normalized-$p.damage) -gt .05 -or [Math]::Abs($p.damage-$f.vanilla_damage) -gt .001 -or
    [Math]::Abs($total-$p.native_damage) -gt .01){throw 'Piercing damage differs across games.'}
}

function Assert-NativeTridentProof($Session,$Verification,$Native,[string]$FixtureRun){
 $f=$Session.fixture;$p=$Session.combat.projectiles;$use=$Session.blocks.ranged_use
 if($Verification.run -cne $Session.run -or $Verification.combat_fixture_run -cne $FixtureRun -or
    $f.world_id -cne $Session.world_id -or $f.ranged_weapon -cne 'trident' -or $f.target_token -ne 1 -or
    !$Session.new_world -or $Session.standalone -or !$Session.input_connected -or $f.velocity_writes_used -or
    !$f.scripted_guest_input -or $Verification.crossbow_check -or $f.crossbow_check){
    throw 'Connected trident proof does not belong to this disposable session.'
 }
 foreach($flag in 'combat_check','projectile_check','projectile_fixture_removed','trident_check'){
    if($Verification.$flag -isnot [bool] -or !$Verification.$flag){throw "Missing native session acknowledgement for $flag."}
 }
 foreach($flag in 'trident_check','trident_return_verified','offhand_shot_verified','loyalty_inventory_return_beside_sword'){
    if($f.$flag -isnot [bool] -or !$f.$flag){throw "Missing trident proof for $flag."}
 }
 if($f.commands.Count -ne 3 -or $f.commands[0] -cne 'gamemode survival' -or
    $f.commands[1] -cne 'item replace entity @s hotbar.0 with minecraft:trident[minecraft:enchantments={levels:{"minecraft:loyalty":3}}]' -or
    $f.commands[2] -cne 'item replace entity @s hotbar.1 with minecraft:iron_sword'){
    throw 'Expected only Survival, one Loyalty III trident and one passive iron sword.'
 }
 foreach($field in 'starts','vanilla_releases','trident_releases'){
    if(!(Test-GameplayCombatInteger $use.$field 2 2)){throw "Unexpected trident controller count for $field."}
 }
 if($Session.item_keys.swap_requests -ne 1 -or $Session.item_keys.blocked -or
    $use.offhand_starts -ne 1 -or $use.offhand_fires -or $use.riptide_releases){
    throw 'Expected a main-hand throw followed by one F swap and an offhand throw.'
 }
 if($use.active -or $use.held -or $use.cancel_pending -or $use.projectiles_created_directly -or $use.synthetic_use_key -or
    $use.cancellations -or $use.rejected -or $use.unsupported -or $use.crossbow_fires -or
    !(Test-GameplayCombatInteger $p.tridents 2 2) -or !(Test-GameplayCombatInteger $p.trident_returns 2 2) -or
    $p.trident_drops -or $p.tridents_retained -or $p.removed_on_stop -or $p.bow_arrows -or $p.crossbow_arrows -or
    !(Test-GameplayCombatInteger $p.peak_active 1 1) -or !(Test-GameplayCombatInteger $p.actor_hits 1 1) -or
    !(Test-GameplayCombatInteger $p.damage 8 8)){
    throw 'Expected two vanilla trident releases and returns, one actor impact and eight points of damage.'
 }
 if(($f.points.stage -join '|') -cne 'before|hit|scenery|inventory|after'){throw 'Trident inventory checkpoints differ.'}
 for($i=0;$i -lt $f.points.Count;$i++){
    $point=$f.points[$i];$wear=[Math]::Min($i,2)
    if($point.mode -cne 'survival' -or $point.held -cne 'minecraft:trident' -or $point.arrows -or $point.charged -or
       !(Test-GameplayCombatInteger $point.trident_count 1 1) -or !(Test-GameplayCombatInteger $point.loyalty_level 3 3) -or
       !(Test-GameplayCombatInteger $point.slot 0 0) -or !(Test-GameplayCombatInteger $point.trident_departures $wear $wear) -or
       !(Test-GameplayCombatInteger $point.held_damage $wear $wear)){throw "Loyalty inventory or durability differed at $($point.stage)."}
 }
 # Bind each distinct player-owned throw to the same segment observed by
 # the guest and by the connected NPC/scenery worker.
 $shots=@($f.trident_throws)
 if($shots.Count -ne 2 -or $shots[0].id -ceq $shots[1].id -or
    $f.player_id -cnotmatch '\A[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}\z' -or
    $Native.LastImpact.reply.actor_token -ne $f.target_token -or $Native.LastScenery.seq -le $Native.LastImpact.seq){
    throw 'Missing distinct, ordered native trident contacts.'
 }
 $contacts=@($Native.LastImpact,$Native.LastScenery);$guestContacts=@($p.last_impact,$p.last_scenery)
 for($i=0;$i -lt 2;$i++){
    $shot=$shots[$i];$contact=$contacts[$i];$guest=$guestContacts[$i]
    if($shot.owner -cne $f.player_id -or $shot.critical -isnot [bool] -or $shot.critical -or
       !(Test-GameplayCombatNumber $shot.initial_speed) -or $shot.initial_speed -lt 2.3 -or $shot.initial_speed -gt 2.7 -or
       $shot.id -cnotmatch '\A[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}\z' -or
       $shot.id.Replace('-','') -cne $contact.reply.projectile -or $guest.projectile -cne $contact.reply.projectile -or
       $guest.segment -ne $contact.reply.segment -or $guest.seq -ne $contact.seq -or $guest.result -cne $contact.reply.result -or
       $contact.run -cne $Session.run -or $contact.world_id -cne $Session.world_id -or
       $contact.target_pid -ne $Verification.target_pid -or $contact.target_start_filetime -cne $Verification.target_start_filetime -or
       $contact.patch_run -cne $Session.movement.patch_run -or $contact.patch_sha256 -cne $Session.movement.patch_sha256){
        throw "Native trident ownership, launch or contact identity differs for throw $($i+1)."
    }
 }
}

function Test-GameplayPassiveReceipts($Receipts,[bool]$Pair){
 $begun=@($Receipts|Where-Object {$_.event -ceq 'begin' -and $_.result -ceq 'spawned' -and $_.mode -ceq 'passive' -and $_.active -eq $true})
 $ended=@($Receipts|Where-Object {$_.event -ceq 'terminal' -and $_.result -ceq 'explicit_stop' -and
         $_.removed -eq $true -and $_.active -eq $false -and $_.path_restored -eq $true})
 return $begun.Count -eq 1 -and $ended.Count -gt 0 -and
    (!$Pair -or ($begun[0].target_count -eq 2 -and $ended[0].target_count -eq 2))
}

function Assert-NativeRocketProof($Session,$Verification,$HostCombat,[string]$SavedDirectory){
 $f=$Session.fixture;$shot=$f.rocket;$p=$Session.combat.projectiles;$b=$Session.combat.blasts;$hostBlast=$HostCombat.Blasts
 $id=$shot.id.Replace('-','');$owner=$f.player_id.Replace('-','')
 $load=@($f.points|Where-Object stage -ceq 'rocket_loaded')
 $hit=@($f.points|Where-Object stage -ceq 'rocket_hit')
 if($shot.owner -cne $f.player_id -or $id -cnotmatch '\A[0-9a-f]{32}\z' -or $owner -cnotmatch '\A[0-9a-f]{32}\z' -or
    !(Test-GameplayCombatNumber $shot.speed) -or $shot.speed -lt 1.45 -or $shot.speed -gt 1.75 -or
    $load.Count -ne 1 -or $hit.Count -ne 1 -or $load[0].server_tick -gt $shot.tick -or $hit[0].server_tick -lt $shot.tick -or
    !$load[0].charged -or $load[0].held_damage -ne 0 -or $load[0].arrows -ne 3 -or
    $hit[0].charged -or $hit[0].held_damage -ne 3 -or $hit[0].arrows -ne 3 -or $Session.blocks.rocket_use.attempts){
    throw 'Expected one fired crossbow rocket, no arrow spent or boost, and three points of wear.'
 }
 if(!$Verification.projectile_fixture_removed -or !$Verification.rocket_fixture_removed -or
    $Verification.rocket_fixture_run -cnotmatch '\A[0-9a-f]{32}\z' -or $Verification.rocket_fixture_run -ceq $Verification.combat_fixture_run){
    throw 'The rocket and arrow require separate, confirmed NPC lifecycles.'
 }
 if($f.target_token -ne 1 -or $shot.actor_token -notin 2,3 -or $p.rockets -ne 1 -or $p.rocket_actor_contacts -ne 1 -or $p.rocket_scenery_contacts -or
    $p.rocket_local_contacts -or $p.parked_rockets -or $p.impacts -ne 1 -or $HostCombat.Projectiles.Actors -ne 2 -or
    $shot.contact.projectile -cne $id -or $shot.contact.actor_token -ne $shot.actor_token -or
    $shot.contact.operation -cne 'trace' -or $shot.contact.result -cne 'actor' -or
    $shot.contact.seq -le $HostCombat.Projectiles.LastImpact.seq -or $shot.contact.seq -ge $HostCombat.Projectiles.LastScenery.seq){
    throw 'Expected a firework contact between the original arrow and the scenery shot, without direct impact damage.'
 }
 if(!$b.enabled -or !$b.cleanup_complete -or $b.rejected -or $b.pending -or $b.rocket_bursts -ne 1 -or $b.local_rocket_bursts -or
    $b.prepared -ne 1 -or $b.committed -ne 1 -or $b.empty_completed -or $b.receipts.Count -ne 2 -or $b.explosions.Count -ne 1 -or
    $b.explosions[0].explosion -cne $id -or $b.explosions[0].targets -ne 2 -or !$b.explosions[0].committed -or
    !$hostBlast.CleanupComplete -or $hostBlast.Requests -ne 2 -or $hostBlast.Prepared -ne 1 -or $hostBlast.Commits -ne 1 -or
    $hostBlast.Damaged -ne 2 -or $hostBlast.Rejected -or $hostBlast.Pending -or $hostBlast.Abandoned -or $hostBlast.Completed.Count -ne 1){
    throw 'Expected one prepared firework blast and one native commit.'
 }
 $prepare=$hostBlast.LastPrepare;$commit=$hostBlast.Completed[0]
 foreach($message in @($prepare,$commit)){
    $reply=$message.reply
    if($message.run -cne $Session.run -or $message.world_id -cne $Session.world_id -or
       $message.target_pid -ne $Verification.target_pid -or $message.target_start_filetime -cne $Verification.target_start_filetime -or
       $message.patch_run -cne $Session.movement.patch_run -or $message.patch_sha256 -cne $Session.movement.patch_sha256 -or
       $reply.explosion -cne $id -or $reply.owner -cne $owner -or $reply.prepare_seq -ne 1 -or $reply.power -ne 2.5 -or $reply.firework_stars -ne 1){
        throw 'Firework evidence came from a different shot, owner, terrain or session.'
    }
 }
 if($prepare.seq -ne 1 -or $prepare.reply.result -cne 'prepared' -or $prepare.reply.actors.Count -ne 2 -or
    $commit.seq -ne 2 -or $commit.reply.result -cne 'applied' -or $commit.reply.outcomes.Count -ne 2 -or
    $shot.targets.Count -ne 2 -or ($shot.targets.token|Sort-Object) -join ',' -cne '2,3' -or
    $shot.actor_token -ne $shot.targets[0].token -or $shot.targets[1].entry-$shot.targets[0].entry -lt .5){
    throw 'Expected two exposed NPCs in line and one firework hit on the front NPC.'
 }
 $center=$prepare.reply.center
 $previous=8
 foreach($row in $shot.targets){
    $actors=@($prepare.reply.actors|Where-Object token -eq $row.token)
    $outcomes=@($commit.reply.outcomes|Where-Object actor_token -eq $row.token)
    $receipts=@($b.receipts|Where-Object actor_token -eq $row.token)
    if($actors.Count -ne 1 -or $outcomes.Count -ne 1 -or $receipts.Count -ne 1){
       throw 'Missing or duplicate firework victim.'
    }
    $actor=$actors[0];$native=$outcomes[0];$mc=$receipts[0]
    foreach($number in @($mc.before,$mc.after,$mc.damage_mc,$native.before,$native.after,$row.before,$row.after,$row.maximum)){
       if(!(Test-GameplayCombatNumber $number)){throw 'Invalid firework damage value.'}
    }
    # Vanilla measures from the burst to each actor's feet independently.
    $dx=$actor.x-$center.x;$dy=$actor.y-$center.y;$dz=$actor.z-$center.z
    $distance=[Math]::Sqrt($dx*$dx+$dy*$dy+$dz*$dz)
    $expected=7*[Math]::Sqrt([Math]::Max(0.,1-$distance/5))
    if($actor.exposure -cnotin '01','10','11' -or $actor.health -ne $row.before -or $actor.max_health -ne $row.maximum -or
       $native.result -cne 'damaged' -or $mc.explosion -cne $id -or $mc.prepare_seq -ne 1 -or $mc.result -cne 'damaged' -or
       $mc.damage_mc -le 0 -or $mc.damage_mc -ge $previous -or [Math]::Abs($mc.damage_mc-$expected) -gt .002 -or
       $row.maximum -le 0 -or $native.after -le 0 -or $native.after -ge $native.before -or
       [Math]::Abs($native.before-$row.before) -gt .01 -or [Math]::Abs($native.after-$row.after) -gt .01 -or
       [Math]::Abs($native.before-$mc.before) -gt .01 -or [Math]::Abs($native.after-$mc.after) -gt .01 -or
       [Math]::Abs(($native.before-$native.after)/$row.maximum-$mc.damage_mc/20) -gt .001){
       throw 'Native NPC health and single-star distance falloff differ.'
    }
    $previous=$mc.damage_mc
 }
 $image=@($f.images|Where-Object stage -ceq 'burst')
 if($image.Count -ne 1 -or $image[0].metadata.firework_particles -lt 8 -or $image[0].world_pixels -lt 1 -or
    $image[0].world_depth_pixels -lt 1 -or $image[0].world_file -cne 'native-combat-burst-world.png' -or
    (Get-FileHash -LiteralPath (Join-Path $SavedDirectory $image[0].world_file)).Hash.ToLowerInvariant() -cne $image[0].world_sha256){
    throw 'No matching firework burst in the Minecraft world layer.'
 }
}

$context=Get-MineComeProbeContext
$installation=Get-MineComeGameplayInstallation -BundleDirectory $BundleDirectory -RequireUnarmed -Movement -Blocks -Chat
Assert-GameplayHudSessionUnused $context $installation.ToolsBin
$run=[guid]::NewGuid().ToString('N')
$rocketRun=if($CrossbowCheck){[guid]::NewGuid().ToString('N')}else{''}
if(-not $InstanceDirectory){$InstanceDirectory=Join-Path $context.ProjectRoot ('runtime/gameplay/combat-native-'+$run)}
if(-not $GroundPatchFile){
 $capture=@(& (Join-Path $PSScriptRoot 'Test-KcdGroundProbe.ps1') -Patch -WideWalking -Explore:$RiptideCheck | Where-Object {$_ -isnot [string] -and $_.PSObject.Properties['GroundPatchFile']})
 if($capture.Count -ne 1){throw 'Native combat requires one actual terrain capture.'};$GroundPatchFile=$capture[0].GroundPatchFile
}
$probe=New-MineComeProbeRun $context 'gameplay-combat-fixture' (Join-Path $context.ProjectRoot 'kcd2/gameplay/combat_fixture.lua') 'GameplayCombatFixtureBegin'
$saved=$null;$attempted=$false;$removed=$false
try{
 $attempted=$true
 & (Join-Path $PSScriptRoot 'Start-GameplaySession.ps1') -BundleDirectory $BundleDirectory -InstanceDirectory $InstanceDirectory -JavaHome $JavaHome -GroundPatchFile $GroundPatchFile -Combat -CombatCheck -HideNativeVitals:$restCheck -FileBridge:$FileBridge -ProjectileCheck:$ProjectileCheck -CrossbowCheck:$CrossbowCheck -TridentCheck:$TridentCheck -RiptideCheck:$RiptideCheck -PiercingCheck:$PiercingCheck -SweepCheck $SweepCheck -FlameCheck:$FlameCheck -HarmingAmmo:$HarmingAmmo -CombatFixtureRun $run -RocketFixtureRun $rocketRun | ForEach-Object {
  if($_ -is [string] -and $_.StartsWith('GAMEPLAY_SESSION_SAVED evidence=')){$saved=$_.Substring('GAMEPLAY_SESSION_SAVED evidence='.Length)}
  Write-Host $_
 }
}finally{
 if($attempted){
  # A failure of one stop must not skip the other. Insist on a terminal
  # receipt for each target in this check, even if the guest never saved.
  $stopErrors=@()
  foreach($fixtureId in @($rocketRun,$run)){
   if(!$fixtureId){continue}
   try{Invoke-MineComeProbeConsole $context ("#MineCome.GameplayCombatFixtureEnd('$fixtureId')") | Out-Null}
   catch{$stopErrors+=$_.Exception.Message}
  }
  $until=[DateTime]::UtcNow.AddSeconds(2)
  do{
   Invoke-MineComeProbeConsole $context ("#System.LogAlways('[MineComeCombatFixtureFlush] $run')")
   $log=Read-MineComeProbeLog $context $probe.Offset
   $receipts=@(Get-MineComeProbeReceipts $log 'MineComeCombatFixture' $run)
   $removed=Test-GameplayPassiveReceipts $receipts ($PiercingCheck -or [bool]$SweepCheck)
   $rocketReceipts=@()
   if($CrossbowCheck){
    $rocketReceipts=@(Get-MineComeProbeReceipts $log 'MineComeCombatFixture' $rocketRun)
    $removed=$removed -and (Test-GameplayPassiveReceipts $rocketReceipts $true)
   }
   if($removed){break};Start-Sleep -Milliseconds 50
  }while([DateTime]::UtcNow -lt $until)
  [IO.File]::WriteAllText((Join-Path $probe.Directory 'fresh-kcd.log'),$log)
  [ordered]@{schema=1;run=$run;removed=$removed;source_sha256=$probe.SourceHash;receipts=$receipts;rocket_run=$rocketRun;rocket_receipts=$rocketReceipts;stop_errors=$stopErrors}|ConvertTo-Json -Depth 8|Set-Content -LiteralPath (Join-Path $probe.Directory 'verification.json') -Encoding utf8NoBOM
 }
}
if(-not $removed){throw 'Native combat fixture cleanup was not confirmed.'}
if(-not $saved){throw 'Native combat session did not save successfully.'}
$s=Get-Content -LiteralPath (Join-Path $saved 'gameplay-session.json') -Raw|ConvertFrom-Json -Depth 32
$h=Get-Content -LiteralPath (Join-Path $saved 'host-movement.json') -Raw|ConvertFrom-Json -Depth 32
$v=Get-Content -LiteralPath (Join-Path $saved 'verification.json') -Raw|ConvertFrom-Json -Depth 32
$f=$s.fixture;$c=$s.combat
if($CrossbowCheck -and ($v.rocket_fixture_run -cne $rocketRun -or $v.combat_fixture_run -cne $run)){
 throw 'The two independent NPC identities differ from the original request.'
}
$ready=Get-Content -LiteralPath (Join-Path $saved 'combat-fixture-ready.json') -Raw | ConvertFrom-Json
if($ready.schema -ne 1 -or $ready.kind -cne 'minecome_native_combat_fixture_ready_v1' -or $ready.world_id -cne $s.world_id){throw 'Missing armed combat fixture identity.'}
if($v.result -cne 'passed' -or -not $v.normal_client_exit -or $h.Failure -or -not $h.ResourcesClosed -or -not $h.Combat.CleanupComplete){throw 'Native combat cleanup receipt failed.'}
if(-not $ProjectileCheck -and ($h.Combat.Damaged -ne 1 -or $h.Combat.Rejected -ne 0 -or $h.Combat.LastHit.result -cne 'damaged')){throw 'Native melee health receipt failed.'}
if($f.kind -cne 'minecome_native_combat_fixture_v1' -or $f.result -cne 'passed' -or $f.failure -or -not $f.actual_minecraft -or $f.synthetic_host -or $f.physical_native_keys_verified -or $f.position_writes_used -or $f.camera_writes_used -or $f.direct_health_inventory_entity_writes){throw 'Native combat fixture scope/identity differs.'}
foreach($flag in @('native_health_damage_verified','durability_verified','inventory_suppression_verified','native_walking_verified','render_pixels_verified')){if($f.$flag -ne $true){throw "Native combat capability missing: $flag"}}
$reaction=$null
if(!$RiptideCheck -and !$TridentCheck -and !$FlameCheck -and !$SweepCheck -and !$PiercingCheck){
 $samples=@(Get-MineComeProbeReceipts $log 'MineComeCombatRecoil' $run)
 ConvertTo-Json -InputObject $samples -Depth 5|Set-Content -LiteralPath (Join-Path $saved 'native-hit-samples.json') -Encoding utf8NoBOM
 $reaction=Measure-GameplayHitReaction $samples $run $f
 ConvertTo-Json -InputObject $reaction -Depth 4|Set-Content -LiteralPath (Join-Path $saved 'native-hit-reaction.json') -Encoding utf8NoBOM
 Assert-GameplayHitIndicators $s @($f.vanilla_damage)
 if(!$reaction.native_motion_observed){throw 'Health changed but no distinct upper-body motion was observed within 500 ms.'}
}
if($f.inventory_native_eye_horizontal_limit -ne .08 -or $f.inventory_native_eye_horizontal_drift -lt 0 -or $f.inventory_native_eye_horizontal_drift -gt .08){throw 'Native inventory camera suppression was not verified.'}
$expectedDamage=if($RiptideCheck){8}else{7}
if(-not $ProjectileCheck -and ($c.outgoing_hits -ne 1 -or $c.hit_ack -ne 1 -or $c.incoming_hurts -ne 0 -or $c.pending -or -not $c.cleanup_complete -or $c.server_applied_damage -ne $expectedDamage -or $h.Combat.LastHit.before -ne $f.native_health_before -or [Math]::Abs($h.Combat.LastHit.after-$f.native_health_after) -gt .01)){throw 'Native and vanilla damage evidence disagree.'}
if($RiptideCheck){
 $motion=$f.spin;$use=$s.blocks.ranged_use;$contact=$c.last_spin
 if($v.run -cne $s.run -or $v.combat_fixture_run -cne $run -or !$v.riptide_check -or !$f.riptide_check -or
    !$s.new_world -or $s.standalone -or !$f.scripted_guest_input -or $f.velocity_writes_used -or
    $f.world_id -cne $s.world_id -or $f.target_token -ne 1 -or $f.ranged_weapon -cne 'trident' -or
    $f.projectile_check -or $f.crossbow_check -or $f.trident_check -or $f.vanilla_damage -ne $expectedDamage){
  throw 'The Riptide acceptance world, weapon or target identity differs.'
 }
 if($c.attacks_dispatched -or $c.riptide_attempts -ne 1 -or $c.riptide_hits -ne 1 -or $c.projectiles.tridents -or
    $c.rejected -or $c.server_rejected -or $h.Combat.Hits -ne 1 -or $h.Combat.HitAck -ne 1 -or
    !$contact.active -or !$contact.contact -or !$contact.enabled -or !$contact.weapon -or !$contact.damage_type -or
    $use.riptide_releases -ne 1 -or $use.trident_releases -or $use.active -or $use.held -or $use.riptide_cancelled -or
    !$motion.wet_both -or $motion.charge_ticks -lt 10 -or $motion.server_wear -ne 2 -or
    $s.movement.server_riptide_ticks -lt 1 -or $motion.max_body_travel -lt 2.5 -or $motion.max_camera_travel -lt 1 -or
    $motion.camera_error -gt .25 -or ($f.points.stage -join '|') -cne 'before|charging|hit|inventory|after' -or
    ($f.points.held_damage -join '|') -cne '0|0|2|2|2'){
  throw 'Riptide requires a wet spin, exactly one body contact, trident wear, native damage and stable camera follow.'
 }
}
foreach($capture in $f.images){if((Get-FileHash -LiteralPath (Join-Path $saved $capture.file)).Hash.ToLowerInvariant() -cne $capture.sha256 -or $capture.metadata.world_id -cne $s.world_id -or -not $capture.metadata.PSObject.Properties['world_camera']){throw 'Native combat image identity differs.'}}
if($ProjectileCheck){
 $p=$c.projectiles;$native=$h.Combat.Projectiles;$impact=$native.LastImpact.reply
 if($p.memory_bridge -ne $native.MemoryBridge -or $p.memory_bridge -ne $s.memory_bridge -or ($FileBridge -and $p.memory_bridge)){
  throw 'Unexpected combat transport.'
 }
 $lastShots=@(Get-Content -LiteralPath (Join-Path $saved 'projectiles.json') -Raw|ConvertFrom-Json -Depth 16)
 $lastReplies=@(Get-Content -LiteralPath (Join-Path $saved 'host-projectiles.json') -Raw|ConvertFrom-Json -Depth 16)
 if($lastShots.Count -notin 1,2,3 -or $lastShots.Count -ne $lastReplies.Count){throw 'Invalid final projectile group.'}
 for($i=0;$i -lt $lastShots.Count;$i++){
  $lastShot=$lastShots[$i];$lastReply=$lastReplies[$i]
  if($lastShot.run -cne $s.run -or $lastReply.run -cne $s.run -or $lastShot.world_id -cne $s.world_id -or
     $lastReply.world_id -cne $s.world_id -or $lastShot.seq -ne $native.Requests-$lastShots.Count+1+$i -or
     $lastShot.seq -ne $lastReply.seq -or $lastShot.utc_ms -ne $lastReply.request_utc_ms -or
     $lastShot.request.projectile -cne $lastReply.reply.projectile -or $lastShot.request.segment -ne $lastReply.reply.segment -or
     $lastShot.request.operation -cne $lastReply.reply.operation){throw 'Final projectile request and receipt differ.'}
 }
}
if($SweepCheck){
 Assert-NativeSweepProof $s $v $h.Combat $run $SweepCheck
 Assert-GameplayHitIndicators $s $f.sweep_targets.damage_mc
}
if($FlameCheck -or $SweepCheck -ceq 'fire'){Assert-NativeBurnProof $s $v $h.Combat $run $FlameCheck $saved $HarmingAmmo}
if($PiercingCheck){
 Assert-NativePiercingProof $s $v $h.Combat $run
 # Assert-NativePiercingProof independently checks 12 points per victim.
 Assert-GameplayHitIndicators $s @(12,12)
}
elseif($ProjectileCheck){
 if($CrossbowCheck -and (-not $f.crossbow_check -or $f.ranged_weapon -cne 'crossbow' -or -not $f.crossbow_load_without_shot_verified -or -not $f.crossbow_second_click_fire_verified -or
  $p.crossbow_arrows -ne 5 -or $p.bow_arrows -ne 0)){throw 'Connected crossbow load/fire and actual projectile ownership proof missing.'}
 if($CrossbowCheck -and (-not $f.offhand_drink_verified -or $s.blocks.food_use.offhand_starts -ne 1 -or
        $s.blocks.food_use.offhand_server_consumptions -ne 1 -or $s.blocks.food_use.offhand_interruptions -or
        -not $s.blocks.food_use.controls_released)){throw 'Missing completed offhand drink after both crossbow shots.'}

 if($TridentCheck){Assert-NativeTridentProof $s $v $native $run}
 if(!$TridentCheck){
  $shot=@($f.points|Where-Object stage -ceq 'scenery')
  $restored=@($f.points|Where-Object stage -ceq 'weapon_returned')
  $expectedFires=if($CrossbowCheck){1}else{0}
  if(!$f.offhand_shot_verified -or $s.item_keys.swap_requests -ne 2 -or $s.item_keys.blocked -or
     $s.blocks.ranged_use.offhand_starts -ne 1 -or $s.blocks.ranged_use.offhand_fires -ne $expectedFires -or
     $shot.Count -ne 1 -or $shot[0].weapon_hand -cne 'OFF_HAND' -or $shot[0].arrows -ne 2 -or $shot[0].held_damage -ne 2 -or
     $restored.Count -ne 1 -or $restored[0].weapon_hand -cne 'MAIN_HAND' -or $restored[0].arrows -ne 2 -or
     $restored[0].held_damage -ne 2 -or $restored[0].charged -or $restored[0].server_tick -le $shot[0].server_tick){
     throw 'Missing offhand scenery shot, F swap or weapon return.'
  }
 }
 if(-not $TridentCheck -and (-not $f.draw_attack_suppressed -or $c.attacks_dispatched -ne 0)){
  throw 'A targeted primary press during draw must leave the weapon active and must not attack the NPC.'
 }
 if(-not $CrossbowCheck -and -not $TridentCheck -and (-not $f.air_swing_verified -or $s.blocks.air_swings -ne 1 -or $c.attacks_dispatched -ne 0)){
  throw 'Expected one animated empty attack and no melee dispatch after NPC removal.'
 }
 if(-not $CrossbowCheck -and -not $TridentCheck -and ($p.rendered_intermediate_samples -lt 1 -or $p.prequeued_segments -lt 1)){throw 'Native projectile check did not exercise flight dispatch and rendering smoothing.'}
 if((!$FlameCheck -or $HarmingAmmo) -and !$CrossbowCheck -and !$TridentCheck -and
    ($p.bow_arrows -ne 2 -or $p.harming_hits -ne 1 -or $p.harming_increases -ne 1 -or $p.harming_bonus -le 0 -or
     $p.harming_bonus -ge 12 -or [Math]::Abs($p.damage-12) -gt .001 -or
     $f.commands[2] -cne 'item replace entity @s hotbar.1 with minecraft:tipped_arrow[minecraft:potion_contents={potion:"minecraft:strong_harming"}] 4')){
  throw 'Harming II bow damage or offhand scenery shot differs.'
 }
 if((($FlameCheck -and !$HarmingAmmo) -or $CrossbowCheck -or $TridentCheck) -and ($p.harming_hits -or $p.harming_increases -or $p.harming_bonus)){
  throw 'A projectile without a Harming potion applied magic.'
 }
 $expectedScenery=if($CrossbowCheck){4}else{1}
 if(-not $f.projectile_check -or -not $f.native_projectile_scenery_verified -or $p.impacts -ne 1 -or $p.scenery_hits -ne $expectedScenery -or $p.rejected -ne 0 -or $p.pending -or -not $p.cleanup_complete -or
  $native.Impacts -ne 1 -or $native.Scenery -ne $expectedScenery -or $native.Damaged -ne 1 -or $native.Rejected -ne 0 -or $native.Pending -or -not $native.CleanupComplete -or
  $impact.result -cne 'damaged' -or $impact.before -ne $f.native_health_before -or [Math]::Abs($impact.after-$f.native_health_after) -gt .01 -or
  $p.damage -le 0 -or [Math]::Abs($p.damage-$f.vanilla_damage) -gt .001 -or [Math]::Abs(($impact.before-$impact.after)/$f.native_max_health-$p.damage/20) -gt .02 -or
  $native.LastScenery.reply.result -cne 'scenery' -or $c.outgoing_hits -ne 0 -or $c.incoming_hurts -ne 0){throw 'Native scenery/NPC and vanilla projectile evidence disagree.'}
 $sceneCapture=@($f.images|Where-Object stage -CEQ 'scenery')[0]
 $sceneProjectiles=@($sceneCapture.metadata.projectiles)
 $projectileType=if($TridentCheck){'minecraft:trident'}else{'minecraft:arrow'}
 if($sceneProjectiles.Count -ne 1 -or $sceneCapture.metadata.projectile_render_count -ne 1 -or $sceneCapture.metadata.projectiles_truncated -or
  $sceneProjectiles[0].id.Replace('-','') -cne $f.scenery_proof.last_scenery.projectile -or $sceneProjectiles[0].type -cne $projectileType -or
  $sceneProjectiles[0].owner -cne $f.player_id -or
  (!$TridentCheck -and ($f.landing_ticks -lt 10 -or $f.settled_utc_ms -le 0 -or $sceneCapture.metadata.captured_utc_ms -le $f.settled_utc_ms -or
   $f.landing_frames -lt 1 -or $f.visible_landings -lt 1 -or $f.visible_landings -gt $f.landing_frames)) -or
  $sceneCapture.metadata.player_pixels -or $sceneCapture.metadata.rendered_world_blocks -ne 0 -or $sceneCapture.metadata.dropped_item_render_count -ne 0){throw 'Native scenery frame must isolate the contacted projectile.'}
 if($sceneCapture.world_file -cne 'native-combat-scenery-world.png' -or $sceneCapture.world_pixels -lt 1 -or $sceneCapture.world_depth_pixels -lt 1 -or $sceneCapture.metadata.projectile_render_count -lt 1 -or
  (Get-FileHash -LiteralPath (Join-Path $saved $sceneCapture.world_file)).Hash.ToLowerInvariant() -cne $sceneCapture.world_sha256){throw 'Native scenery projectile capture/depth proof differs.'}
 if($restCheck){Assert-NativeArrowRest $f $sceneCapture $saved}
 if($CrossbowCheck){
  Assert-NativeRocketProof $s $v $h.Combat $saved
  if($p.memory_bridge -and ($p.mapped_volleys -lt 1 -or $p.mapped_volleys -ne $native.Volleys -or
     $p.mapped_messages -ne $native.Messages -or $native.Messages -ge $native.Requests)){
   throw 'Expected matching grouped Multishot request and reply totals on the shared channel.'
  }
  $shots=@($f.crossbow_bolts)
  $volley=@($f.images|Where-Object stage -ceq 'volley')[0]
  $load=@($f.points|Where-Object stage -ceq 'multishot_loaded')[0]
  $landed=@($f.points|Where-Object stage -ceq 'multishot_landed')[0]
  if(!$f.multishot_verified -or $f.multishot_ms -le 0 -or $shots.Count -ne 5 -or
     @($shots.id|Sort-Object -Unique).Count -ne 5 -or $shots[0].id.Replace('-','') -cne $native.LastImpact.reply.projectile -or
     $shots[1].id.Replace('-','') -cne $f.scenery_proof.last_scenery.projectile -or $p.peak_active -lt 3 -or
     !$load.charged -or $load.arrows -ne 1 -or $load.held_damage -ne 0 -or
     $landed.charged -or $landed.arrows -ne 1 -or $landed.held_damage -ne 3){
   throw 'Expected one loaded Multishot volley with three bolts and three points of wear.'
  }
  $triple=$shots[2..4]
  if(@($triple.tick|Sort-Object -Unique).Count -ne 1 -or @($triple|Where-Object collectible).Count -ne 1 -or
     $volley.metadata.projectiles_truncated -or $volley.metadata.projectile_render_count -lt 3 -or
     $volley.world_file -cne 'native-combat-volley-world.png' -or $volley.world_depth_pixels -lt 3 -or
     (Get-FileHash -LiteralPath (Join-Path $saved $volley.world_file)).Hash.ToLowerInvariant() -cne $volley.world_sha256){
   throw 'Missing simultaneous Survival arrows or their render and depth evidence.'
  }
  foreach($bolt in $triple){
   $id=$bolt.id.Replace('-','')
   $contacts=@($native.Timing.Recent|Where-Object {$_.Projectile -ceq $id -and $_.Result -ceq 'scenery'})
   $drawn=@($volley.metadata.projectiles|Where-Object {$_.id -ceq $bolt.id -and $_.owner -ceq $f.player_id -and $_.type -ceq 'minecraft:arrow'})
   if($contacts.Count -ne 1 -or $drawn.Count -ne 1 -or $contacts[0].Segment -lt 2 -or
        @($p.recent_traces|Where-Object {$_.projectile -ceq $id -and $_.seq -eq $contacts[0].Seq -and $_.segment -eq $contacts[0].Segment}).Count -ne 1){
    throw "Unmatched Multishot rendering or native scenery reply for $id"
   }
  }
 }elseif($f.scenery_proof.last_scenery.projectile -cne $native.LastScenery.reply.projectile){
  throw 'Scenery attachment changed before shutdown.'
 }
}
$expectedCaptures=if($PiercingCheck){'before|loaded|hit|inventory|walking|after'}elseif($RiptideCheck){'before|charging|hit|inventory|walking|after'}elseif($CrossbowCheck){'before|hit|burst|scenery|volley|inventory|walking|after'}elseif($ProjectileCheck){'before|hit|scenery|inventory|walking|after'}else{'before|hit|inventory|walking|after'}
if($FlameCheck -or $SweepCheck -ceq 'fire'){$expectedCaptures=$expectedCaptures.Replace('|hit|','|hit|fire|')}
if(($f.images.stage -join '|') -cne $expectedCaptures){throw 'Native combat capture sequence incomplete.'}
$windowStart=[long]$f.native_composition_window_started_utc_ms;$windowEnd=[long]$f.native_composition_window_completed_utc_ms
if($windowStart -le 0 -or $windowEnd-$windowStart -lt 11000 -or $windowEnd-$windowStart -gt 14000){throw 'Native post-walk composition observation window differs.'}
$walkingCapture=@($f.images|Where-Object stage -CEQ 'walking')[0];$afterCapture=@($f.images|Where-Object stage -CEQ 'after')[0]
if($walkingCapture.metadata.captured_utc_ms -gt $windowStart -or $afterCapture.metadata.captured_utc_ms -lt $windowEnd){throw 'Composition observation does not follow the actual walking capture.'}
# host_depth has no payload UTC. ReShade prefixes local HH:mm:ss:fff; anchor
# the date/offset to this fixture window and choose its nearest calendar day.
# This also handles a bounded check that crosses local midnight.
$anchor=[DateTimeOffset]::FromUnixTimeMilliseconds($windowStart).ToLocalTime()
$depth=@(foreach($line in [IO.File]::ReadLines((Join-Path $saved 'native-hud.log'))){
 if($line -match '^(?<clock>[0-9]{2}:[0-9]{2}:[0-9]{2}:[0-9]{3}) .*\[MineComeHudInput\] (?<json>\{.*\})$'){
  $clock=$Matches['clock'];$record=$Matches['json']|ConvertFrom-Json
  if($record.PSObject.Properties['event'] -and $record.event -ceq 'host_depth' -and $record.run -ceq $s.run){
   $time=[TimeSpan]::ParseExact($clock,'hh\:mm\:ss\:fff',[Globalization.CultureInfo]::InvariantCulture)
   $utc=@(foreach($day in @(-1,0,1)){[DateTimeOffset]::new($anchor.Date.AddDays($day).Add($time),$anchor.Offset).ToUnixTimeMilliseconds()})|Sort-Object {[Math]::Abs($_-$windowStart)}|Select-Object -First 1
   if($restCheck -and ($record.paired_lens_frames -ne $record.reprojected -or $record.jitter_corrected_frames -gt $record.paired_lens_frames)){
    throw 'Live arrow composition did not match the display lens to the depth view.'
   }
   [pscustomobject]@{utc_ms=[long]$utc;composited=[long]$record.composited;reprojected=[long]$record.reprojected}
  }
 }
})
$window=@($depth|Where-Object {$_.utc_ms -ge $windowStart -and $_.utc_ms -le $windowEnd})
if($window.Count -lt 2){throw 'Native post-walk composition window lacks two counter samples.'}
for($i=1;$i -lt $window.Count;$i++){if($window[$i].utc_ms -le $window[$i-1].utc_ms -or $window[$i].composited -lt $window[$i-1].composited -or $window[$i].reprojected -lt $window[$i-1].reprojected){throw 'Native post-walk composition counters regressed.'}}
$compositedDelta=$window[-1].composited-$window[0].composited;$reprojectedDelta=$window[-1].reprojected-$window[0].reprojected
if($compositedDelta -lt 1 -or $reprojectedDelta -lt 1){throw 'Native composition/reprojection stopped before the post-walk observation.'}
[ordered]@{schema=1;kind='minecome_native_combat_verification_v1';result='passed';run=$s.run;world_id=$s.world_id;fixture_run=$run;fixture_removed=$removed;rocket_fixture_run=$rocketRun;
 actual_minecraft=$true;actual_native_npc=$true;scripted_guest_input=$true;physical_native_input_verified=$false;reciprocal_native_damage_verified=$false;hostile_free_aim_verified=$false;
 native_hit_reaction=$reaction;
 hit_indicator_bursts=$c.hit_indicator_bursts;hit_indicator_count=$c.hit_indicator_count;hit_particle_frames=$s.hit_particle_frames;
 crossbow_check=[bool]$CrossbowCheck;projectile_check=[bool]$ProjectileCheck;native_damage_receipt=$(if($ProjectileCheck){$h.Combat.Projectiles.LastImpact.reply}else{$h.Combat.LastHit});projectiles=$h.Combat.Projectiles;vanilla_damage=$f.vanilla_damage;walk_distance=$f.walk_distance;fixture_evidence=$probe.Directory;
 minecraft_projectiles=$(if($ProjectileCheck){$c.projectiles}else{$null});
 rocket_damage=$(if($CrossbowCheck){$c.blasts.receipts|Where-Object actor_token -eq $f.rocket.actor_token});rocket_verified=[bool]$CrossbowCheck;
 rocket_targets=$(if($CrossbowCheck){$c.blasts.receipts});
 multishot_verified=($CrossbowCheck -and $f.multishot_verified);multishot_ms=$(if($CrossbowCheck){$f.multishot_ms});
 piercing_check=[bool]$PiercingCheck;piercing_targets=$(if($PiercingCheck){$f.piercing_targets});
 sweep_check=$SweepCheck;sweep_targets=$(if($SweepCheck){$f.sweep_targets});
 flame_check=[bool]$FlameCheck;flame_harming=[bool]$HarmingAmmo;burn_ticks=$(if($FlameCheck -or $SweepCheck -ceq 'fire'){$c.burns});
 trident_check=[bool]$TridentCheck;trident_throws=$(if($TridentCheck){$f.trident_throws});trident_return_verified=($TridentCheck -and $f.trident_return_verified);
 riptide_check=[bool]$RiptideCheck;riptide_contact=$(if($RiptideCheck){$c.last_spin});riptide_motion=$(if($RiptideCheck){$f.spin});
 native_composited_frames=($depth.composited|Measure-Object -Maximum).Maximum;native_reprojected_frames=($depth.reprojected|Measure-Object -Maximum).Maximum;
 resting_arrow_frames=$(if($restCheck){$f.arrow_rest[-1].frame}else{$null});resting_arrow_samples=$(if($restCheck){@($f.arrow_rest).Count}else{$null});
 native_post_walk_composited_frames=$compositedDelta;native_post_walk_reprojected_frames=$reprojectedDelta;native_post_walk_counter_samples=$window;
 inventory_native_eye_horizontal_drift=$f.inventory_native_eye_horizontal_drift}|
 ConvertTo-Json -Depth 8|Set-Content -LiteralPath (Join-Path $saved 'native-combat-verification.json') -Encoding utf8NoBOM
Write-Output "NATIVE_COMBAT_PASS evidence=$saved"
