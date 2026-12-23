# Independently check inventory, XP, mounted block, screen captures and cleanup.
function Assert-GameplayGrindstone {
 param([Parameter(Mandatory)]$Session,[Parameter(Mandatory)][string]$Directory,
       [Parameter(Mandatory)][ValidateSet('grindstone','grindstone-resume','grindstone-mounts','grindstone-native')][string]$Phase)
 $s=$Session;$f=$s.fixture;$b=$s.blocks;$p=$f.pointer;$state=$f.final_state
 $connected=$Phase -ceq 'grindstone-native'
 $resume=$Phase -ceq 'grindstone-resume'
 if($s.kind -cne 'minecome_gameplay_session_v1' -or $s.failure -or -not $s.world_blocks_enabled -or
    $s.new_world -eq $resume -or $s.kcd_movement_connected -ne $connected -or
    $f.kind -cne 'minecome_gameplay_grindstone_fixture_v1' -or $f.mode -cne $Phase -or $f.result -cne 'passed' -or $f.failure -or
    $f.world_id -cne $s.world_id -or $state.world_id -cne $s.world_id -or $state.kind -cne 'minecome_grindstone_save_v1' -or
    -not $f.actual_minecraft -or $f.live_kcd_connected -ne $connected -or $f.native_input_verified -or
    -not $f.scripted_mouse_input -or -not $f.scripted_aiming -or ($connected -and $f.scripted_view_writes -ne 0) -or
    (-not $connected -and $f.scripted_view_writes -lt 1)){throw "Grindstone world or connection identity differs in $Phase."}
 if($s.stop_reason -cne 'grindstone_fixture_complete' -or -not $s.normal_shutdown_requested -or
    -not $s.controls_released -or -not $s.producer_finished -or $s.producer_failure -or
    $b.failure -or $b.pending -or -not $b.cleanup_complete -or -not $b.controls_released -or
    $p.held_buttons -ne 0 -or $p.pending_releases -ne 0 -or $p.active_button -ne -1){
  throw "Grindstone shutdown did not finish cleanly in $Phase."
 }
 if($Phase -ceq 'grindstone-mounts'){
  if($f.stage -ne 16 -or $f.commands.Count -ne 2 -or $f.commands[0] -cne 'item replace entity @s hotbar.0 with minecraft:stone' -or
     $f.commands[1] -cne 'item replace entity @s hotbar.1 with minecraft:grindstone' -or
     $f.wall -cne 'minecraft:grindstone[face=wall,facing=east]' -or
     $f.ceiling -cnotmatch '^minecraft:grindstone\[face=ceiling,facing=(north|south|east|west)\]$' -or
     $b.places -ne 5 -or $b.breaks -ne 2 -or $b.rejections -ne 0 -or $b.grindstone_opens -ne 2 -or
     $b.owned_count -ne 3 -or $b.blocks.Count -ne 3 -or $p.screen_generation -ne 2 -or
     $p.mouse_click_calls -ne 0 -or $p.mouse_release_calls -ne 0 -or
     ($f.images.stage -join '|') -cne 'wall|ceiling' -or $state.xp -ne 0 -or $s.experience_orb_render_frames -ne 0){
   throw 'Wall or underside interaction sequence differs.'
  }
  $expected=@('minecraft:stone',$f.ceiling,'minecraft:stone')
  for($i=0;$i -lt 3;$i++){
   $cell=@($b.blocks |Where-Object {$_.x -eq -3 -and $_.y -eq (64+$i) -and $_.z -eq 0})
   if($cell.Count -ne 1 -or $cell[0].state -cne $expected[$i]){throw 'Mounting support changed.'}
  }
  Assert-GrindstoneImages -Session $s -Directory $Directory
  return
 }
 $opens=if($resume){1}else{2}
 $clicks=if($resume){0}else{16}
 if($b.places -ne [int](-not $resume) -or $b.grindstone_opens -ne $opens -or $b.owned_count -ne 1 -or
    $b.blocks.Count -ne 1 -or $b.blocks[0].state -cne $state.block -or
    $state.block -cnotmatch '^minecraft:grindstone\[face=floor,facing=(north|south|east|west)\]$' -or
    $p.screen_generation -ne $opens -or $p.mouse_click_calls -ne $clicks -or $p.mouse_release_calls -ne $clicks){
  throw 'Grindstone mounting, screen history or click count differs.'
 }
 foreach($axis in 'x','y','z'){if($b.blocks[0].$axis -ne $state.$axis){throw 'Grindstone moved.'}}
 if(-not $connected -and ($state.x -ne 2 -or $state.y -ne 64 -or $state.z -ne 0)){throw 'Wrong grid height on captured slope.'}
 $tool=@($state.inventory|Where-Object item -CEQ 'diamond_pickaxe')
 $book=@($state.inventory|Where-Object item -CEQ 'book')
 $axe=@($state.inventory|Where-Object item -CEQ 'diamond_axe')
 if($state.inventory.Count -ne 3 -or $tool.Count -ne 1 -or $book.Count -ne 1 -or $axe.Count -ne 1 -or
    $tool[0].name -cne 'Forge Edge 2' -or $tool[0].damage -ne 661 -or $tool[0].work -ne 1 -or
    @($tool[0].enchants.PSObject.Properties).Count -ne 1 -or $tool[0].enchants.'minecraft:vanishing_curse' -ne 1 -or
    $axe[0].damage -ne 200 -or $book[0].damage -ne 0){throw 'Repair, curse retention or book conversion differs.'}
 foreach($item in $state.inventory){
  if($item.count -ne 1 -or ($item.item -cne 'diamond_pickaxe' -and (
      $item.name -or $item.work -ne 0 -or @($item.enchants.PSObject.Properties).Count -ne 0))){throw 'Changed or duplicated workshop stack.'}
 }
 if($state.repair_xp -lt 17 -or $state.repair_xp -gt 33 -or $state.book_xp -lt 16 -or $state.book_xp -gt 31 -or
    $state.xp -ne ($state.repair_xp+$state.book_xp)){throw 'Grindstone XP outside vanilla award range.'}
 if($resume){
  if($f.commands.Count -ne 0 -or $f.observed_orbs -ne 0 -or $s.experience_orb_render_frames -ne 0){throw 'Reload used commands or respawned XP.'}
 }else{
  if(-not $f.incompatible_rejected -or -not $f.canceled_inputs_returned -or -not $f.single_preview -or
     -not $f.repair_verified -or -not $f.book_verified -or -not $f.inventory_suppression_verified -or
     $f.observed_orbs -lt 1 -or $s.experience_orb_render_frames -lt 1 -or $f.commands.Count -ne 6 -or
     $f.commands[0] -cne 'gamemode survival'){throw 'Missing grindstone transactions or XP orb rendering.'}
  for($i=0;$i -lt 5;$i++){
   if(-not $f.commands[$i+1].StartsWith("item replace entity @s hotbar.$i with minecraft:",[StringComparison]::Ordinal)){
    throw 'Unexpected setup command.'
   }
  }
 }
 $stages=if($resume){'resumed'}elseif($connected){'repair|book|closed'}else{'repair|orbs|book|closed'}
 if(($f.images.stage -join '|') -cne $stages){throw 'Missing grindstone captures.'}
 Assert-GrindstoneImages -Session $s -Directory $Directory
}
function Assert-GrindstoneImages($Session,[string]$Directory){
 $s=$Session;$f=$s.fixture
 foreach($image in $f.images){
  $count=switch($image.stage){'wall'{2}'ceiling'{3}default{1}}
  $meta=$image.metadata;$closed=$image.stage -ceq 'closed'
  $kind=if($closed){'none'}else{'GrindstoneScreen'}
  if($image.file -cne ('grindstone-'+$image.stage+'.png') -or $meta.grindstone_fixture_stage -cne $image.stage -or
     $meta.world_id -cne $s.world_id -or $meta.frame_format -ne 2 -or $meta.rendered_world_blocks -ne $count -or
     $meta.screen_kind -cne $kind -or $meta.screen -ne [int](-not $closed) -or $image.hud_pixels -lt 1000 -or
     (Get-FileHash -LiteralPath (Join-Path $Directory $image.file)).Hash.ToLowerInvariant() -cne $image.sha256){
   throw 'Grindstone screen identity, pixels or bytes differ.'
  }
  if($image.stage -ceq 'orbs' -and ($meta.no_world_pixels -or $meta.experience_orb_render_count -lt 1 -or
     $meta.dropped_item_render_count -ne 0 -or $f.new_world_pixels_with_orbs -lt 100)){
   throw 'No isolated XP orb pixels.'
  }
  if($closed -or $image.stage -in 'resumed','wall','ceiling','orbs' -or ($image.stage -ceq 'repair' -and -not $f.live_kcd_connected)){
   if($image.world_file -cne ('grindstone-'+$image.stage+'-world.png') -or $image.world_pixels -lt 100 -or
      (Get-FileHash -LiteralPath (Join-Path $Directory $image.world_file)).Hash.ToLowerInvariant() -cne $image.world_sha256){
    throw 'Missing or changed grindstone world image.'
   }
  }
 }
}
