# Check the actual server inventory and captured UI independently of the scripted clicks.
function Assert-GameplayAnvil {
 param([Parameter(Mandatory)]$Session,[Parameter(Mandatory)][string]$Directory,
       [Parameter(Mandatory)][ValidateSet('anvil','anvil-resume','anvil-fall','anvil-edges','anvil-wear','anvil-overflow','anvil-native')][string]$Phase)
 $f=$Session.fixture
 $b=$Session.blocks
 $connected=$Phase -ceq 'anvil-native'
 $resume=$Phase -ceq 'anvil-resume'
 $edges=$Phase -ceq 'anvil-edges'
 if($Session.kind -cne 'minecome_gameplay_session_v1' -or $Session.failure -or -not $Session.world_blocks_enabled -or
    $f.kind -cne 'minecome_gameplay_anvil_fixture_v1' -or $f.mode -cne $Phase -or $f.result -cne 'passed' -or $f.failure -or
    $f.world_id -cne $Session.world_id -or -not $f.actual_minecraft -or $f.standalone_scripted -eq $connected -or
    $f.live_kcd_connected -ne $connected -or $f.native_input_verified -or $f.position_writes_used -or
    $f.direct_world_inventory_entity_writes -or $f.enchant_command_used -or ($connected -and $f.scripted_view_writes -ne 0)){
  throw "Anvil session identity or input scope differs in $Phase."
 }
 if($Session.stop_reason -cne 'anvil_fixture_complete' -or -not $Session.normal_shutdown_requested -or
    -not $Session.controls_released -or -not $Session.producer_finished -or $Session.producer_failure -or
    $f.pointer.held_buttons -ne 0 -or $f.pointer.pending_releases -ne 0 -or $f.pointer.active_button -ne -1){
  throw "Anvil session did not release its input or finish cleanly in $Phase."
 }
 if($b.failure -or $b.pending -or -not $b.cleanup_complete -or -not $b.controls_released -or
    (-not $connected -and ($f.anvil.x -ne 1 -or $f.anvil.y -ne 64 -or $f.anvil.z -ne 0))){
  throw "Anvil grid position or cleanup failed in $Phase."
 }
 if($Phase -ceq 'anvil-overflow'){
  $state=$f.final_state
  $drops=$state.armor.overflow
  if(-not $Session.new_world -or -not $f.anvil_placement_verified -or -not $f.anvil_open_verified -or
     -not $f.name_only_preview -or -not $f.full_inventory_returned -or $f.wear_repairs -ne 0 -or
     $f.diamonds_supplied -ne 64 -or $f.pointer.mouse_click_calls -ne 5 -or $f.pointer.mouse_release_calls -ne 5 -or
     $state.mode -cne 'survival' -or $state.level -ne 200 -or $state.handler -ne 0 -or -not $state.empty_slots -or
     $state.cursor_count -ne 0 -or $state.armor.boots -ne 0 -or $state.diamond_count -ne 0 -or
     $state.block -cnotmatch '^minecraft:damaged_anvil\[facing=(east|west|north|south)\]$' -or
     $b.owned_count -ne 1 -or $b.blocks[0].state -cne $state.block -or $b.places -ne 1 -or $b.anvil_opens -ne 1 -or
     $drops.filler -ne 2304 -or $drops.entities -ne 2 -or $drops.boots -ne 1 -or $drops.damage -ne 200 -or
     $drops.diamonds -ne 64 -or $drops.changed){throw 'Cancel with a full inventory altered or lost the original inputs.'}
  return
 }
 if($Phase -ceq 'anvil-wear'){
  $state=$f.final_state
  $repairs=$f.wear_repairs
  $materials=$f.diamonds_supplied
  $clicks=4*$repairs-1+2*($materials/64)
  if(-not $Session.new_world -or -not $f.anvil_placement_verified -or -not $f.anvil_open_verified -or
     -not $f.repair_verified -or -not $f.break_verified -or $repairs -lt 1 -or $repairs -gt 96 -or
     $materials -ne 64*[Math]::Ceiling($repairs/32.0) -or $state.level -ne (200-2*$repairs) -or
     $state.diamond_count -ne ($materials-2*$repairs) -or $state.armor.boots -ne 1 -or $state.armor.damage -ne 0 -or
     $state.block -cne 'minecraft:air' -or $state.mode -cne 'survival' -or $state.handler -ne 0 -or
     $state.cursor_count -ne 0 -or -not $state.empty_slots -or $b.owned_count -ne 0 -or $b.places -ne 1 -or
     $b.anvil_opens -ne 1 -or $b.breaks -ne 0 -or $b.falling_anvils -ne 0){throw 'Final armor, material, wear or XP state differs.'}
  $p=$f.pointer
  if($p.screen_generation -ne 2 -or $p.held_buttons -ne 0 -or $p.pending_releases -ne 0 -or
     $p.cleanup_releases -ne 1 -or $p.late_releases_consumed -ne 1 -or $p.mouse_click_calls -ne $clicks -or
     $p.mouse_release_calls -ne ($clicks-1) -or $f.mouse_clicks -ne $clicks){throw 'Broken anvil pointer handoff differs.'}
  return
 }
 if($Phase -ceq 'anvil-fall'){
  if(-not $Session.new_world -or -not $f.anvil_placement_verified -or $b.places -ne 2 -or $b.breaks -ne 1 -or
     $b.survival_breaks -ne 1 -or $b.anvil_opens -ne 0 -or $b.owned_count -ne 0 -or $b.anvil_fall_frames -lt 1 -or
     $b.anvil_falls -ne 1 -or $b.anvil_landings -ne 0 -or $b.anvil_resumed_falls -ne 0 -or $b.falling_anvils -ne 1 -or
     $b.anvil_last_fall_id -cne $f.falling_id -or [guid]$f.falling_id -eq [guid]::Empty -or
     $f.final_state.block -cne 'minecraft:air' -or $f.final_state.upper_anvil -or $f.final_state.level -ne 30 -or
     $f.final_state.tool_count -ne 2 -or $f.final_state.book_count -ne 3){throw 'In-flight checkpoint was not confirmed.'}
  return
 }
 if($Session.new_world -eq ($resume -or $edges) -or
    $b.anvil_opens -ne $(if($Phase -ceq 'anvil'){2}else{1}) -or $b.owned_count -ne 1 -or
    $b.anvil_falls -ne 0 -or $b.anvil_landings -ne [int]$edges -or $b.falling_anvils -ne 0 -or
    $b.places -ne $(if($resume -or $edges){0}else{1}) -or $b.breaks -ne 0 -or
    (-not $resume -and $b.anvil_ground_checks -lt 1)){throw "Unexpected anvil support, opens or ownership in $Phase."}
 $flags=@('anvil_open_verified','render_pixels_verified')
 if($resume){
  $flags+='resume_verified'
  if($f.commands.Count -ne 0){throw 'Anvil reload must be command-free.'}
  $clicks=0
 }elseif($edges){
  $flags+=@('resume_verified','landing_verified','conflict_rejected','pair_verified','book_merge_verified')
  if($f.commands.Count -ne 0 -or $b.anvil_resumed_falls -ne 1 -or $b.anvil_last_fall_id -cne $f.falling_id){
   throw 'Expected one resumed falling anvil and no setup commands.'
  }
  $clicks=16
 }else{
  $flags+=@('anvil_placement_verified','inventory_suppression_verified','repair_verified','combination_verified',
            'xp_consumption_verified','material_consumption_verified','rename_verified','rename_cancel_verified')
  $clicks=if($connected){14}else{29}
  if(-not $connected){
   $flags+=@('incompatible_rejected','low_level_rejected','too_expensive_rejected','unused_inputs_returned')
  }
 }
 if($f.pointer.mouse_click_calls -ne $clicks -or $f.pointer.mouse_release_calls -ne $clicks -or $f.mouse_clicks -ne $clicks){
  throw 'Missing or unbalanced anvil clicks.'
 }
 foreach($flag in $flags){if($f.$flag -ne $true){throw "Missing $Phase capability $flag"}}
 $state=$f.final_state
 if($state.block -cnotmatch '^minecraft:(chipped_|damaged_)?anvil\[facing=(east|west|north|south)\]$' -or
    $state.block -cne $b.blocks[0].state -or $state.mode -cne 'survival' -or $state.handler -ne 0 -or
    -not $state.empty_slots -or $state.cursor_count -ne 0 -or $state.anvil_count -ne 0 -or
    $state.tool_count -ne 1 -or $state.diamond_count -ne 0 -or $state.enchantments.'minecraft:efficiency' -ne 2){
  throw "Unexpected final anvil or inventory in $Phase."
 }
 if($edges){
  if($state.upper_anvil -or $state.tool_damage -ne 452 -or $state.prior_work -ne 1 -or
     $state.book_count -ne 2 -or $state.book_prior_work -ne 1 -or $f.pair_cost -ne 6 -or $f.book_cost -ne 7 -or
     $state.level -ne (30-$f.pair_cost-$f.book_cost) -or @($state.enchantments.PSObject.Properties).Count -ne 3 -or
     $state.enchantments.'minecraft:fortune' -ne 1 -or $state.enchantments.'minecraft:unbreaking' -ne 1 -or
     @($state.stored_enchantments.PSObject.Properties).Count -ne 2 -or
     $state.stored_enchantments.'minecraft:efficiency' -ne 5 -or $state.stored_enchantments.'minecraft:unbreaking' -ne 2){
   throw 'Paired durability, enchantment conflict or book merge result differs.'
  }
 }elseif($state.tool_damage -ne 0 -or $state.prior_work -ne 3 -or
    $state.book_count -ne 0 -or $state.axe_count -ne $(if($connected){0}else{1}) -or
    $state.custom_name -cne 'Forge Edge 2' -or $f.repair_cost -ne 2 -or $f.combination_cost -ne 5 -or $state.level -ne (30-$f.repair_cost-$f.combination_cost) -or
    @($state.enchantments.PSObject.Properties).Count -ne 2 -or
    $state.enchantments.'minecraft:unbreaking' -ne 2){
  throw "Anvil, XP, repair or enchantment result differs in $Phase."
 }
 foreach($axis in 'x','y','z'){
  if($b.blocks[0].$axis -ne $f.anvil.$axis){throw 'Anvil moved from the placed cell.'}
 }
 $stages=if($resume){'resumed'}elseif($edges){'pair|books|closed'}else{'repair|naming|combined|closed'}
 if(($f.images.stage -join '|') -cne $stages){throw 'Anvil capture stages incomplete.'}
 foreach($capture in $f.images){
  $m=$capture.metadata
  if($capture.file -cne ('anvil-'+$capture.stage+'.png') -or
     (Get-FileHash -LiteralPath (Join-Path $Directory $capture.file)).Hash.ToLowerInvariant() -cne $capture.sha256 -or
     $m.world_id -cne $Session.world_id -or $m.anvil_fixture_stage -cne $capture.stage -or
     $m.frame_format -ne 2 -or -not $m.PSObject.Properties['world_camera']){throw 'Anvil capture bytes or camera identity differ.'}
  if($capture.stage -cne 'closed' -and ($m.screen_kind -cne 'AnvilScreen' -or $m.screen -ne 1 -or $capture.hud_pixels -lt 1000)){
   throw 'Missing the actual anvil screen.'
  }
  if($capture.stage -in 'closed','resumed'){
   if($capture.world_file -cne ('anvil-'+$capture.stage+'-world.png') -or $capture.world_pixels -lt 100 -or $m.rendered_world_blocks -ne 1 -or
      (Get-FileHash -LiteralPath (Join-Path $Directory $capture.world_file)).Hash.ToLowerInvariant() -cne $capture.world_sha256){
    throw 'Missing or changed anvil world frame.'
   }
  }
 }
}
