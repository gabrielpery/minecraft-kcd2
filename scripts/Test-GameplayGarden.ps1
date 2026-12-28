# Real Survival tilling, wheat growth, save/reopen, harvest and edible crop placement.
[CmdletBinding()]
param([string]$JavaHome='C:/Program Files/Java/jdk-24',[string]$ReceiverPath)
. (Join-Path $PSScriptRoot 'powershell7.ps1')
if($PSVersionTable.PSVersion.Major -lt 7){
 $code=Invoke-MineComePowerShell7 -ScriptPath $PSCommandPath -BoundParameters $PSBoundParameters
 if($code -ne 0){throw "Garden check failed: $code"}
 return
}
$ErrorActionPreference='Stop';Set-StrictMode -Version Latest
$root=Split-Path -Parent $PSScriptRoot
. (Join-Path $PSScriptRoot 'HudGroundMovement.ps1')

function Assert-GardenPlot($State,[string]$Soil,[int]$WheatAge,[int]$CarrotAge,[int]$Wear,[int]$Meal,[int]$Seeds,[int]$Wheat){
 if($State.mode -cne 'survival' -or $State.soil -cne $Soil -or $State.light -notin (9..15) -or
    $State.wheat_age -ne $WheatAge -or $State.carrot_age -ne $CarrotAge -or $State.dirt -ne 0 -or
    $State.hoes -ne 1 -or $State.hoe_damage -ne $Wear -or $State.bone_meal -ne $Meal -or
    $State.carrots -ne [int]($CarrotAge -lt 0) -or $State.player_seeds -lt 0 -or $State.dropped_seeds -lt 0 -or
    $State.player_wheat -lt 0 -or $State.dropped_wheat -lt 0 -or ($State.player_seeds+$State.dropped_seeds) -ne $Seeds -or
    ($State.player_wheat+$State.dropped_wheat) -ne $Wheat){throw "Garden plot or inventory differs at server tick $($State.tick)."}
}
function Assert-GardenImages($Fixture,$Names,[string]$Folder){
 if(($Fixture.images.stage -join '|') -cne ($Names -join '|')){throw 'Missing garden capture stages.'}
 foreach($image in $Fixture.images){
  $name=$image.stage;$meta=$image.metadata;$models=if($name -ceq 'harvested'){1}else{2}
  if($image.file -cne "garden-$name.png" -or $image.world_file -cne "garden-$name-world.png" -or
     $meta.world_id -cne $Fixture.world_id -or $meta.garden_fixture_stage -cne $name -or
     $meta.frame_format -ne 2 -or $meta.screen_kind -cne 'none' -or $meta.screen -ne 0 -or
     $meta.rendered_world_blocks -ne $models -or $image.hud_pixels -lt 1000 -or !$image.depth_finite_unit_range -or
     $image.world_with_depth_pixels -lt 100 -or $image.world_with_depth_pixels -gt $image.world_pixels -or
     (Get-FileHash -LiteralPath (Join-Path $Folder $image.file)).Hash.ToLowerInvariant() -cne $image.sha256 -or
     (Get-FileHash -LiteralPath (Join-Path $Folder $image.world_file)).Hash.ToLowerInvariant() -cne $image.world_sha256){
   throw "Garden HUD, world model or depth differs in $name."
  }
 }
 if(@($Fixture.images.world_sha256 | Sort-Object -Unique).Count -ne $Names.Count){throw 'Garden model captures did not change.'}
}
$run=[guid]::NewGuid().ToString('N')
$directory=Join-Path $root ('runtime/evidence/gameplay-garden-'+[DateTime]::UtcNow.ToString('yyyyMMdd-HHmmss')+'-'+$run)
[void][IO.Directory]::CreateDirectory($directory)
$instance=Join-Path $directory 'instance';$patch=Join-Path $directory 'ground-patch.json'
New-HudGroundMovementPatch $run -WideWalking|ConvertTo-Json -Depth 12 -Compress|Set-Content -LiteralPath $patch -Encoding utf8NoBOM
$hash=(Get-FileHash -LiteralPath $patch).Hash.ToLowerInvariant()
$proofs=[Collections.Generic.List[object]]::new();$passed=$false;$failure=$null
try{
 foreach($phase in @('garden-plant','garden-harvest')){
  $arguments=@{JavaHome=$JavaHome;InstanceDirectory=$instance;EvidenceDirectory=(Join-Path $directory $phase)
    FixturePhase=$phase;WorldBlocks=$true;GroundPatchFile=$patch}
  if($ReceiverPath){$arguments.ReceiverPath=$ReceiverPath}
  $result=@(& (Join-Path $PSScriptRoot 'Start-GameplayGuest.ps1') @arguments | ForEach-Object {
   if($_ -isnot [string] -and $_.PSObject.Properties['VerificationFile']){$_}else{Write-Host $_}
  })
  if($result.Count -ne 1){throw "Missing $phase result."}
  $folder=$result[0].EvidenceDirectory;$file=Join-Path $folder 'gameplay-session.json'
  $v=Get-Content -LiteralPath $result[0].VerificationFile -Raw|ConvertFrom-Json
  $s=Get-Content -LiteralPath $file -Raw|ConvertFrom-Json -Depth 30
  $f=$s.fixture;$m=$s.movement;$b=$s.blocks;$checks=$f.checks;$end=$f.final_state
  if($v.result -cne 'passed' -or !$v.normal_client_exit -or !$s.world_blocks_enabled -or $s.stop_reason -cne 'garden_fixture_complete' -or
     $f.kind -cne 'minecome_gameplay_garden_fixture_v1' -or $f.mode -cne $phase -or $f.result -cne 'passed' -or $f.failure -or
     !$f.actual_minecraft -or !$f.standalone_scripted -or $f.native_input_verified -or $f.live_kcd_verified -or $f.position_writes_used -or
     $f.direct_command_api_used -or $f.direct_world_inventory_entity_writes -or $f.world_id -cne $s.world_id -or
     $s.kcd_movement_connected -or $s.host_command_typing_verified){throw "Garden verification scope differs in $phase."}
  $plant=$phase -ceq 'garden-plant'
  # A dry random tick may revert bare farmland before a seed click reaches
  # the server. Count each actual re-tilling against the saved hoe's wear.
  $tills=[int]$plant+$f.dry_retries
  if($m.failure -or !$m.cleanup_complete -or !$m.controls_released -or !$m.terrain_cells_valid -or
     $m.patch_run -cne $run -or $m.patch_sha256 -cne $hash -or (Get-FileHash -LiteralPath $patch).Hash.ToLowerInvariant() -cne $hash -or
     $b.failure -or $b.pending -or !$b.cleanup_complete -or !$b.controls_released -or !$f.render_pixels_verified -or
     $b.owned_count -ne 2 -or $f.dry_retries -notin (0..3) -or $b.rejections -gt $f.dry_retries -or $b.cancellations -gt $b.rejections -or
     $b.tillings -gt $tills -or ($b.tillings+$b.rejections) -lt $tills -or ($tills -gt 0 -and $b.tillings -lt 1) -or
     $b.fertilizations -ne $f.growth.Count -or $b.food_use.starts -ne 0 -or $b.food_use.rejected -ne 0 -or $b.food_use.server_consumptions -ne 0 -or
     !$b.food_use.controls_released -or $b.food_use.server_using_item){throw "Garden controller, terrain or cleanup differs in $phase."}
  $layout=@($b.blocks | ForEach-Object {"$($_.x),$($_.y),$($_.z)=$($_.state)"})
  # A newly planted carrot can advance again during the orderly save.
  $crop=if($plant){'2,65,0=minecraft:wheat[age=7]'}else{
   $end.carrot_age..7 | ForEach-Object {"2,65,0=minecraft:carrots[age=$_]"}
  }
  if($layout.Count -ne 2 -or !($layout | Where-Object {$_ -cin $crop}) -or !($layout -cmatch '^2,64,0=minecraft:farmland\[moisture=[0-7]\]$')){
   throw "Owned garden plot differs in $phase."
  }
  if($plant){
   $commands=@('/gamemode survival','/item replace entity @s hotbar.0 with minecraft:dirt',
    '/item replace entity @s hotbar.1 with minecraft:iron_hoe','/item replace entity @s hotbar.2 with minecraft:wheat_seeds',
    '/item replace entity @s hotbar.3 with minecraft:bone_meal 8','/item replace entity @s hotbar.4 with minecraft:carrot')
   if(!$s.new_world -or $f.resume_verified -or $b.places -ne 2 -or $b.ground_places -ne 1 -or $b.breaks -ne 0 -or
      $f.stage -cne 'SAVE' -or ($f.submitted_commands -join '|') -cne ($commands -join '|') -or
      $checks.dirt.tick -ge $checks.tilled.tick -or $checks.tilled.tick -ge $checks.sprout.tick -or
      $checks.sprout.wheat_age -notin (0..6) -or $f.growth.Count -lt 1){throw 'Garden setup, placement or growth differs.'}
   Assert-GardenPlot $checks.dirt dirt -1 -1 0 8 1 0
   Assert-GardenPlot $checks.tilled farmland -1 -1 $tills 8 1 0
   $previous=$checks.sprout;$meal=8
   Assert-GardenPlot $previous farmland $previous.wheat_age -1 $tills $meal 0 0
   foreach($fed in $f.growth){
    $meal--
    if($fed.tick -le $previous.tick -or $fed.slot -ne 3 -or $fed.previous_age -lt $previous.wheat_age -or
       $fed.wheat_age -le $fed.previous_age -or $fed.wheat_age -gt 7){throw 'Bone meal did not advance wheat age.'}
    Assert-GardenPlot $fed farmland $fed.wheat_age -1 $tills $meal 0 0
    $previous=$fed
   }
   if($end.tick -le $previous.tick){throw 'Missing mature save checkpoint.'}
   Assert-GardenPlot $end farmland 7 -1 $tills $meal 0 0
   Assert-GardenImages $f @('sprout','mature') $folder
  }else{
   $prior=$proofs[0].session;$saved=$prior.fixture.final_state;$loot=$checks.harvested
   if($s.new_world -or !$f.resume_verified -or !$m.resume_position_restored -or $s.world_id -cne $prior.world_id -or
      $f.player_id -cne $prior.fixture.player_id -or $b.places -ne 1 -or $b.ground_places -ne 0 -or $b.breaks -ne 1 -or
      $b.survival_breaks -ne 1 -or $f.stage -cne 'PLANTED' -or $f.submitted_commands.Count -ne 0 -or $f.growth.Count -ne 0 -or
      $checks.hand.slot -ne 8 -or $checks.reloaded.tick -ge $checks.hand.tick -or $checks.hand.tick -ge $loot.tick -or
      $loot.tick -ge $end.tick -or $end.carrot_age -notin (0..7)){throw 'Saved crop, hand harvest or carrot placement differs.'}
   Assert-GardenPlot $checks.reloaded farmland 7 -1 $saved.hoe_damage $saved.bone_meal 0 0
   Assert-GardenPlot $checks.hand farmland 7 -1 $saved.hoe_damage $saved.bone_meal 0 0
   $seeds=$loot.player_seeds+$loot.dropped_seeds;$wheat=$loot.player_wheat+$loot.dropped_wheat
   if($seeds -lt 1 -or $wheat -lt 1 -or $loot.soil -cnotin 'dirt','farmland'){throw 'Missing wheat, seeds or garden soil.'}
   Assert-GardenPlot $loot $loot.soil -1 -1 $saved.hoe_damage $saved.bone_meal $seeds $wheat
   Assert-GardenPlot $end farmland -1 $end.carrot_age ($saved.hoe_damage+$tills) $saved.bone_meal $seeds $wheat
   Assert-GardenImages $f @('reloaded','harvested','carrot') $folder
  }
  $proofs.Add([pscustomobject]@{phase=$phase;directory=$folder;session_sha256=(Get-FileHash -LiteralPath $file).Hash.ToLowerInvariant();session=$s})
 }
 $passed=$true
}catch{$failure=$_.Exception.Message;throw}
finally{
 [ordered]@{schema=1;kind='minecome_gameplay_garden_verification_v1';run=$run;result=$(if($passed){'passed'}else{'failed'})
  failure=$failure;actual_minecraft=$true;scripted_guest_input=$true;native_input_verified=$false;kcd_connected=$false
  instance=$instance;patch_sha256=$hash;launches=$proofs.ToArray()}|ConvertTo-Json -Depth 30|
    Set-Content -LiteralPath (Join-Path $directory 'verification.json') -Encoding utf8NoBOM
}
Write-Output "GAMEPLAY_GARDEN_PASS evidence=$directory"
