# Check the actual server inventory and captured UI independently of the scripted clicks.
function Assert-GameplayEnchanting {
 param([Parameter(Mandatory)]$Session,[Parameter(Mandatory)][string]$Directory,
       [Parameter(Mandatory)][ValidateSet('enchanting','enchanting-resume','enchanting-native')][string]$Phase)
 $f=$Session.fixture
 $b=$Session.blocks
 $connected=$Phase -ceq 'enchanting-native'
 $resume=$Phase -ceq 'enchanting-resume'
 if($Session.kind -cne 'minecome_gameplay_session_v1' -or $Session.failure -or -not $Session.world_blocks_enabled -or
    $f.kind -cne 'minecome_gameplay_enchanting_fixture_v1' -or $f.mode -cne $Phase -or $f.result -cne 'passed' -or $f.failure -or
    $f.world_id -cne $Session.world_id -or -not $f.actual_minecraft -or $f.standalone_scripted -eq $connected -or
    $f.live_kcd_connected -ne $connected -or $f.native_input_verified -or $f.position_writes_used -or
    $f.direct_world_inventory_entity_writes -or $f.enchant_command_used -or ($connected -and $f.scripted_view_writes -ne 0)){
  throw "Enchanting session identity or input scope differs in $Phase."
 }
 if($Session.new_world -eq $resume -or $b.failure -or $b.pending -or -not $b.cleanup_complete -or -not $b.controls_released -or
    $b.enchanting_opens -lt 1 -or $b.owned_count -ne (1+$f.bookshelf_count) -or
    (-not $resume -and $b.places -ne $b.owned_count)){throw "Unexpected table or bookshelf ownership in $Phase."}
 $flags=@('enchanting_open_verified','enchanted_tool_verified','render_pixels_verified')
 if($resume){
  $flags+='resume_verified'
 }else{
  $flags+=@('table_placement_verified','inventory_suppression_verified','offer_verified','xp_consumption_verified','lapis_consumption_verified')
  $clicks=if($connected){7}else{13}
  if(-not $connected){
   $flags+=@('missing_lapis_rejected','low_level_rejected','unused_inputs_returned')
   if($b.enchanting_opens -ne 2){throw 'The cancelled screen was not reopened.'}
  }
  if($f.pointer.mouse_click_calls -ne $clicks -or $f.pointer.mouse_release_calls -ne $clicks){throw 'Expected balanced tool, lapis and offer clicks.'}
 }
 foreach($flag in $flags){if($f.$flag -ne $true){throw "Missing $Phase capability $flag"}}
 $state=$f.final_state
 if(-not $state.block_entity_present -or $state.block -cne 'minecraft:enchanting_table' -or
    $state.cursor_count -ne 0 -or $state.tool_count -ne 1 -or $f.cost -notin 1,2,3 -or
    $state.level -ne (30-$f.cost) -or $state.lapis_count -ne (3-$f.cost) -or
    $f.required_level -lt $f.cost -or $f.required_level -gt 30){
  throw "Enchanting cost, tool or inventory mismatch in $Phase."
 }
 $entries=@($state.enchantments.PSObject.Properties)
 if(!$entries.Count){throw 'Tool has no enchantments.'}
 foreach($entry in $entries){
  if($entry.Name -cnotmatch '^minecraft:[a-z_]+$' -or $entry.Value -lt 1){throw 'Unexpected enchantment identifier or level.'}
 }
 if(-not $resume -and $state.enchantments.($f.clue) -ne $f.clue_level){throw 'Enchanted tool differs from the displayed offer.'}
 if(-not $connected -and ($f.bookshelf_count -ne 15 -or $state.bookshelf_power -ne 15 -or -not $f.bookshelf_power_verified -or
    $f.cost -ne 3 -or $f.required_level -ne 30)){
  throw 'Expected a level 30 offer from fifteen accessible bookshelves.'
 }
 $stages=if($resume){'resumed'}else{'offers|result|closed'}
 if(($f.images.stage -join '|') -cne $stages){throw 'Enchanting capture stages incomplete.'}
 $books=0
 foreach($capture in $f.images){
  $m=$capture.metadata
  if($capture.file -cne ('enchanting-'+$capture.stage+'.png') -or
     (Get-FileHash -LiteralPath (Join-Path $Directory $capture.file)).Hash.ToLowerInvariant() -cne $capture.sha256 -or
     $m.world_id -cne $Session.world_id -or $m.enchanting_fixture_stage -cne $capture.stage -or
     $m.frame_format -ne 2 -or -not $m.PSObject.Properties['world_camera']){throw 'Enchanting capture bytes or camera identity differ.'}
  if($capture.stage -cne 'closed' -and ($m.screen_kind -cne 'EnchantmentScreen' -or $m.screen -ne 1 -or $capture.hud_pixels -lt 1000)){
   throw 'Missing the actual enchanting screen.'
  }
  if($capture.stage -in 'closed','resumed'){
   if($capture.world_file -cne ('enchanting-'+$capture.stage+'-world.png') -or $capture.world_pixels -lt 100 -or
      (Get-FileHash -LiteralPath (Join-Path $Directory $capture.world_file)).Hash.ToLowerInvariant() -cne $capture.world_sha256){
    throw 'Missing or changed enchanting world frame.'
   }
  }
  if($m.rendered_enchanting_books -gt 0 -and $m.rendered_world_blocks -gt 0){$books++}
 }
 if(!$books){throw 'No frame submitted the enchanting book and table together.'}
}
