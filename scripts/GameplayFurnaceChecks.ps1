# Compare both launch paths with the requested vanilla recipe, independent of the fixture's pass flag.
function Assert-GameplayFurnaceRecipe {
 param([Parameter(Mandatory)]$Fixture,[Parameter(Mandatory)][string]$FurnaceKind,[switch]$AllowLegacy)
 $FurnaceKind=$FurnaceKind.ToLowerInvariant()
 $recipe=switch($FurnaceKind){
  'furnace'       {@{input='minecraft:cobblestone';output='minecraft:stone';ticks=200;screen='FurnaceScreen'}}
  'blast_furnace' {@{input='minecraft:raw_iron';output='minecraft:iron_ingot';ticks=100;screen='BlastFurnaceScreen'}}
  'smoker'        {@{input='minecraft:beef';output='minecraft:cooked_beef';ticks=100;screen='SmokerScreen'}}
  default {throw "Unknown furnace kind: $FurnaceKind"}
 }
 $flags=@('furnace_open_verified','smelting_verified','fuel_consumption_verified','input_persistence_verified','output_collection_verified','render_pixels_verified')
 if($Fixture.mode -cne 'furnace-resume'){$flags+=@('furnace_placement_verified','inventory_suppression_verified')}
 foreach($flag in $flags){
  if($Fixture.$flag -ne $true){throw "Missing $FurnaceKind capability in $($Fixture.mode): $flag"}
 }
 $state=$Fixture.final_state
 $products=if($Fixture.mode -ceq 'furnace'){1}else{2}
 if($AllowLegacy -and $FurnaceKind -ceq 'furnace' -and -not $Fixture.PSObject.Properties['furnace_kind']){
  # Previously recorded ordinary furnace sessions used item-specific inventory counters.
  if($state.cobblestone_count -ne 0 -or $state.stone_count -ne $products){throw 'Saved furnace inventory differs.'}
 }else{
  if($Fixture.furnace_kind -cne $FurnaceKind -or $Fixture.input_item -cne $recipe.input -or
   $Fixture.output_item -cne $recipe.output -or $Fixture.cook_total_ticks -ne $recipe.ticks){throw "Unexpected $FurnaceKind recipe or cook duration."}
  if($state.ingredient_count -ne 0 -or $state.product_count -ne $products){throw "Unexpected $FurnaceKind inventory after collection."}
 }
 if(-not $state.block_entity_present -or ($state.block -split '\[',2)[0] -cne "minecraft:$FurnaceKind" -or
  $state.cursor_count -ne 0 -or $state.input_count -ne (2-$products) -or $state.output_count -ne 0){throw "Unexpected final $FurnaceKind contents."}
 if($Fixture.mode -cne 'furnace-resume'){
  $preserved=$Fixture.preserved_state
  if($preserved.input_count -ne 1 -or $preserved.input -cne $recipe.input -or $preserved.output_count -ne 0 -or
   $preserved.cook_total_ticks -ne $recipe.ticks -or $preserved.burn_ticks -le 0){throw "Missing active second $FurnaceKind input."}
 }
 foreach($capture in $Fixture.images){
  if($capture.stage -ceq 'closed'){continue}
  if($capture.metadata.screen_kind -cne $recipe.screen -or $capture.metadata.screen -ne 1 -or
   $capture.hud_pixels -lt 1000){throw "Missing $($recipe.screen) UI pixels at $($capture.stage)."}
 }
}
