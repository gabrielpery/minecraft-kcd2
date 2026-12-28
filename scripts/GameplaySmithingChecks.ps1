# Compare the fields after Assert-GameplaySmithing checks the exact contents
# of each stack on both runs. Enchantment keys can change order between JVMs.
function Test-SmithingCheckpoint($First,$Next){
 foreach($name in 'kind','world_id','player_id','block','x','y','z','xp'){
  if($First.$name -cne $Next.$name){return $false}
 }
 if($First.inventory.Count -ne $Next.inventory.Count){return $false}
 for($i=0;$i -lt $Next.inventory.Count;$i++){
  $a=$First.inventory[$i];$b=$Next.inventory[$i]
  foreach($name in 'item','name','count','damage','work','pattern','material'){
   if($a.$name -cne $b.$name){return $false}
  }
  $keys=@($a.enchants.PSObject.Properties)
  if($keys.Count -ne @($b.enchants.PSObject.Properties).Count){return $false}
  foreach($key in $keys){
   $match=$b.enchants.PSObject.Properties[$key.Name]
   if($null -eq $match -or $key.Name -cne $match.Name -or $key.Value -ne $match.Value){return $false}
  }
 }
 return $true
}

# Independently check inventory, XP, smithing table, screen captures and cleanup.
function Assert-GameplaySmithing {
 param([Parameter(Mandatory)]$Session,[Parameter(Mandatory)][string]$Directory,
       [Parameter(Mandatory)][ValidateSet('smithing','smithing-resume','smithing-native')][string]$Phase)
 $s=$Session;$f=$s.fixture;$b=$s.blocks;$p=$f.pointer;$state=$f.final_state
 $connected=$Phase -ceq 'smithing-native'
 $resume=$Phase -ceq 'smithing-resume'
 if($s.kind -cne 'minecome_gameplay_session_v1' -or $s.failure -or -not $s.world_blocks_enabled -or
    $s.new_world -eq $resume -or $s.kcd_movement_connected -ne $connected -or
    $f.kind -cne 'minecome_gameplay_smithing_fixture_v1' -or $f.mode -cne $Phase -or $f.result -cne 'passed' -or $f.failure -or
    $f.world_id -cne $s.world_id -or $state.world_id -cne $s.world_id -or $state.kind -cne 'minecome_smithing_save_v1' -or
    -not $f.actual_minecraft -or $f.live_kcd_connected -ne $connected -or $f.native_input_verified -or
    -not $f.scripted_mouse_input -or -not $f.scripted_aiming -or ($connected -and $f.scripted_view_writes -ne 0) -or
    (-not $connected -and $f.scripted_view_writes -lt 1)){throw "Smithing world or connection identity differs in $Phase."}
 if($s.stop_reason -cne 'smithing_fixture_complete' -or -not $s.normal_shutdown_requested -or
    -not $s.controls_released -or -not $s.producer_finished -or $s.producer_failure -or
    $b.failure -or $b.pending -or -not $b.cleanup_complete -or -not $b.controls_released -or
    $p.held_buttons -ne 0 -or $p.pending_releases -ne 0 -or $p.active_button -ne -1){
  throw "Smithing shutdown did not finish cleanly in $Phase."
 }
 $opens=if($resume){1}else{2}
 $clicks=if($resume){0}else{30}
 $stage=if($resume){3}else{17}
 if($f.stage -ne $stage -or $b.places -ne [int](-not $resume) -or $b.breaks -ne 0 -or $b.rejections -ne 0 -or
    $b.smithing_opens -ne $opens -or $b.owned_count -ne 1 -or $b.blocks.Count -ne 1 -or
    $b.blocks[0].state -cne $state.block -or $state.block -cne 'minecraft:smithing_table' -or
    $p.screen_generation -ne $opens -or $p.mouse_click_calls -ne $clicks -or $p.mouse_release_calls -ne $clicks){
  throw 'Smithing placement, screen history or click count differs.'
 }
 foreach($axis in 'x','y','z'){if($b.blocks[0].$axis -ne $state.$axis){throw 'Smithing table moved.'}}
 if(-not $connected -and ($state.x -ne 2 -or $state.y -ne 64 -or $state.z -ne 0)){throw 'Wrong grid height on captured slope.'}
 $armor=@($state.inventory|Where-Object item -CEQ 'netherite_chestplate')
 if($state.inventory.Count -ne 3 -or $armor.Count -ne 1 -or $state.xp -ne 0 -or
    $armor[0].name -cne 'Forge Ward 2' -or $armor[0].damage -ne 27 -or $armor[0].work -ne 7 -or
    @($armor[0].enchants.PSObject.Properties).Count -ne 2 -or $armor[0].enchants.'minecraft:protection' -ne 3 -or
    $armor[0].enchants.'minecraft:unbreaking' -ne 2 -or $armor[0].pattern -cne 'minecraft:sentry' -or
    $armor[0].material -cne 'minecraft:gold'){throw 'Smithing lost an equipment component or changed XP.'}
 foreach($id in 'gold_ingot','sentry_armor_trim_smithing_template'){
  $left=@($state.inventory|Where-Object item -CEQ $id)
  if($left.Count -ne 1 -or $left[0].name -or $left[0].work -ne 0 -or $left[0].damage -ne 0 -or
     $left[0].pattern -or $left[0].material -or @($left[0].enchants.PSObject.Properties).Count -ne 0){
   throw 'Changed or missing leftover material or template.'
  }
 }
 foreach($item in $state.inventory){if($item.count -ne 1){throw 'Unexpected smithing stack size.'}}
 if($resume){
  if($f.commands.Count -ne 0){throw 'Reload should not use setup commands.'}
 }else{
  if(-not $f.incompatible_rejected -or -not $f.canceled_inputs_returned -or -not $f.slot_order_verified -or
     -not $f.upgrade_verified -or -not $f.trim_verified -or -not $f.duplicate_trim_rejected -or
     -not $f.inventory_suppression_verified -or $f.commands.Count -ne 7 -or
     $f.commands[0] -cne 'gamemode survival'){throw 'Missing smithing transactions.'}
  $items=@('smithing_table','netherite_upgrade_smithing_template','diamond_chestplate','netherite_ingot',
           'sentry_armor_trim_smithing_template 2','gold_ingot 2')
  for($i=0;$i -lt $items.Count;$i++){
   $prefix="item replace entity @s hotbar.$i with minecraft:"+$items[$i]
   if($i -eq 2){
    if(-not $f.commands[$i+1].StartsWith($prefix+'[',[StringComparison]::Ordinal)){throw 'Unexpected equipment setup.'}
   }elseif($f.commands[$i+1] -cne $prefix){throw 'Unexpected smithing setup.'}
  }
 }
 $stages=if($resume){'resumed'}else{'upgrade|trim|closed'}
 if(($f.images.stage -join '|') -cne $stages){throw 'Missing smithing captures.'}
 if(-not $resume -and ($f.images[1].stand_gold_permille - $f.images[0].stand_gold_permille -lt 20 -or
     $f.images[1].sha256 -ceq $f.images[0].sha256)){throw 'Gold trim missing from the smithing stand preview.'}
 foreach($image in $f.images){
  $meta=$image.metadata;$closed=$image.stage -ceq 'closed'
  $kind=if($closed){'none'}else{'SmithingScreen'}
  if($image.file -cne ('smithing-'+$image.stage+'.png') -or $meta.smithing_fixture_stage -cne $image.stage -or
     $meta.world_id -cne $s.world_id -or $meta.frame_format -ne 2 -or $meta.rendered_world_blocks -ne 1 -or
     $meta.screen_kind -cne $kind -or $meta.screen -ne [int](-not $closed) -or $image.hud_pixels -lt 1000 -or
     (Get-FileHash -LiteralPath (Join-Path $Directory $image.file)).Hash.ToLowerInvariant() -cne $image.sha256){
   throw 'Smithing screen identity, pixels or bytes differ.'
  }
  if($closed -or -not $connected){
   if($image.world_file -cne ('smithing-'+$image.stage+'-world.png') -or $image.world_pixels -lt 100 -or
      (Get-FileHash -LiteralPath (Join-Path $Directory $image.world_file)).Hash.ToLowerInvariant() -cne $image.world_sha256){
    throw 'Missing or changed smithing world image.'
   }
  }
 }
}
