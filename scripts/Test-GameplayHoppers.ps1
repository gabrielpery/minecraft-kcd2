# Actual Survival redstone lock, automatic hopper transfer and reload.
[CmdletBinding()]
param([string]$JavaHome='C:/Program Files/Java/jdk-24',[string]$ReceiverPath)
. (Join-Path $PSScriptRoot 'powershell7.ps1')
if($PSVersionTable.PSVersion.Major -lt 7){
 $code=Invoke-MineComePowerShell7 -ScriptPath $PSCommandPath -BoundParameters $PSBoundParameters
 if($code -ne 0){throw "Hopper check failed: $code"}
 return
}
$ErrorActionPreference='Stop';Set-StrictMode -Version Latest
$root=Split-Path -Parent $PSScriptRoot
. (Join-Path $PSScriptRoot 'HudGroundMovement.ps1')

function Assert-HopperState($State,[int]$Slots,[bool]$Powered,[int]$Chest){
 if($State.mode -cne 'survival' -or !$State.installed -or $State.powered -ne $Powered -or $State.enabled -eq $Powered -or
    $State.menu_slots -ne $Slots -or (($Slots -gt 0) -ne ($State.handler -gt 0)) -or $State.cursor -ne 0 -or
    $State.player_diamonds -ne 0 -or $State.chest_diamonds -ne $Chest -or $State.hopper_diamonds -ne (7-$Chest) -or
    $State.pickaxe_damage -ne [int](!$Powered) -or $State.dropped_redstone_blocks -lt 0 -or $State.player_redstone_blocks -lt 0 -or
    ($State.player_redstone_blocks+$State.dropped_redstone_blocks) -ne [int](!$Powered)){
  throw "Hopper lock, transfer, menu or inventory differs at server tick $($State.tick)."
 }
}
function Assert-HopperImages($Fixture,$Names,[string]$Folder){
 if(($Fixture.images.stage -join '|') -cne ($Names -join '|')){throw 'Missing hopper capture stages.'}
 foreach($image in $Fixture.images){
  $name=$image.stage;$meta=$image.metadata
  $screen=switch($name){'empty'{'HopperScreen'} 'locked'{'HopperScreen'} 'received'{'GenericContainerScreen'} default{'none'}}
  $menu=$screen -cne 'none'
  if($image.file -cne "hopper-$name.png" -or $meta.world_id -cne $Fixture.world_id -or $meta.hopper_fixture_stage -cne $name -or
     (Get-FileHash -LiteralPath (Join-Path $Folder $image.file)).Hash.ToLowerInvariant() -cne $image.sha256 -or
     $meta.frame_format -ne 2 -or $meta.screen_kind -cne $screen -or $meta.screen -ne [int]$menu -or
     $image.hud_pixels -lt 1000 -or ($menu -and $meta.state -cne 'inventory')){throw "Hopper HUD capture differs in $name."}
  if(!$menu){
   $models=if($name -ceq 'powered'){4}else{3}
   if($meta.rendered_world_blocks -ne $models -or $image.world_pixels -lt 100 -or $image.world_file -cne "hopper-$name-world.png" -or
      (Get-FileHash -LiteralPath (Join-Path $Folder $image.world_file)).Hash.ToLowerInvariant() -cne $image.world_sha256){
     throw "Hopper world model capture differs in $name."
   }
  }
 }
}
$run=[guid]::NewGuid().ToString('N')
$directory=Join-Path $root ('runtime/evidence/gameplay-hoppers-'+[DateTime]::UtcNow.ToString('yyyyMMdd-HHmmss')+'-'+$run)
[void][IO.Directory]::CreateDirectory($directory)
$instance=Join-Path $directory 'instance';$patch=Join-Path $directory 'ground-patch.json'
New-HudGroundMovementPatch $run -WideWalking|ConvertTo-Json -Depth 12 -Compress|Set-Content -LiteralPath $patch -Encoding utf8NoBOM
$hash=(Get-FileHash -LiteralPath $patch).Hash.ToLowerInvariant()
$proofs=[Collections.Generic.List[object]]::new();$passed=$false;$failure=$null
try{
 foreach($phase in @('hopper-build','hopper-reopen')){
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
  $f=$s.fixture;$m=$s.movement;$b=$s.blocks;$checks=$f.checks
  if($v.result -cne 'passed' -or !$v.normal_client_exit -or !$s.world_blocks_enabled -or $s.stop_reason -cne 'hopper_fixture_complete' -or
     $f.kind -cne 'minecome_gameplay_hopper_fixture_v1' -or $f.mode -cne $phase -or $f.result -cne 'passed' -or $f.failure -or
     !$f.actual_minecraft -or !$f.standalone_scripted -or $f.native_input_verified -or $f.live_kcd_verified -or $f.position_writes_used -or
     $f.direct_command_api_used -or $f.direct_world_inventory_entity_writes -or $f.world_id -cne $s.world_id -or
     $s.kcd_movement_connected -or $s.host_command_typing_verified){throw "Hopper verification scope differs in $phase."}
  if($m.failure -or !$m.cleanup_complete -or !$m.controls_released -or !$m.terrain_cells_valid -or
     $m.patch_run -cne $run -or $m.patch_sha256 -cne $hash -or (Get-FileHash -LiteralPath $patch).Hash.ToLowerInvariant() -cne $hash -or
     $b.failure -or $b.pending -or !$b.cleanup_complete -or !$b.controls_released -or $b.rejections -ne 0 -or $b.cancellations -ne 0 -or
     $b.hopper_opens -ne 1 -or $b.owned_count -ne 3 -or !$f.render_pixels_verified -or $f.pointer.held_buttons -ne 0 -or
     $f.pointer.mouse_click_calls -ne $f.mouse_clicks -or $f.pointer.mouse_release_calls -ne $f.mouse_clicks){
    throw "Hopper input, terrain or cleanup differs in $phase."
  }
  $layout=@($b.blocks | ForEach-Object {"$($_.x),$($_.y),$($_.z)=$($_.state)"})
  if($layout.Count -ne 3 -or '2,64,0=minecraft:chest[facing=west,type=single,waterlogged=false]' -cnotin $layout -or
     '2,65,0=minecraft:hopper[enabled=true,facing=down]' -cnotin $layout -or '2,64,-1=minecraft:cobblestone' -cnotin $layout){
    throw "Owned hopper, chest or support changed in $phase."
  }
  Assert-HopperState $f.final_state 0 $false 7
  if($phase -ceq 'hopper-build'){
   $commands=@('/gamemode survival','/item replace entity @s hotbar.0 with minecraft:chest',
    '/item replace entity @s hotbar.1 with minecraft:hopper','/item replace entity @s hotbar.2 with minecraft:cobblestone',
    '/item replace entity @s hotbar.3 with minecraft:redstone_block','/item replace entity @s hotbar.4 with minecraft:iron_pickaxe',
    '/item replace entity @s hotbar.5 with minecraft:diamond 7')
   if(!$s.new_world -or $f.resume_verified -or $b.places -ne 4 -or $b.ground_places -ne 2 -or $b.breaks -ne 1 -or
      $b.survival_breaks -ne 1 -or $b.chest_opens -ne 0 -or !$f.inventory_suppression_verified -or $f.stage -cne 'SAVE' -or
      $f.mouse_clicks -ne 2 -or ($f.submitted_commands -join '|') -cne ($commands -join '|')){throw 'Hopper setup, placement or mining differs.'}
   Assert-HopperState $checks.deposit 5 $true 0
   Assert-HopperState $checks.locked 5 $true 0
   $split=$checks.transferring
   Assert-HopperState $split 0 $false $split.chest_diamonds
   Assert-HopperState $checks.delivered 0 $false 7
   if($checks.deposit.handler -ne $checks.locked.handler -or $checks.locked.tick-$checks.deposit.tick -lt 20 -or
      $split.chest_diamonds -notin (1..6) -or $split.tick -le $checks.locked.tick -or
      $checks.delivered.tick -le $split.tick -or $f.final_state.tick -lt $checks.delivered.tick){throw 'Missing powered hold or intermediate transfer.'}
   Assert-HopperImages $f @('powered','locked','saved') $folder
  }else{
   $prior=$proofs[0].session
   if($s.new_world -or !$f.resume_verified -or !$m.resume_position_restored -or $s.world_id -cne $prior.world_id -or
      $f.player_id -cne $prior.fixture.player_id -or $b.places -ne 0 -or $b.breaks -ne 0 -or $b.chest_opens -ne 1 -or
      $f.stage -cne 'CLOSE' -or $f.submitted_commands.Count -ne 0 -or $f.mouse_clicks -ne 0){throw 'Resumed hopper world, player or interaction changed.'}
   Assert-HopperState $checks.reloaded 0 $false 7
   Assert-HopperState $checks.empty 5 $false 7
   Assert-HopperState $checks.received 27 $false 7
   Assert-HopperImages $f @('empty','received','resumed') $folder
  }
  $proofs.Add([pscustomobject]@{phase=$phase;directory=$folder;session_sha256=(Get-FileHash -LiteralPath $file).Hash.ToLowerInvariant();session=$s})
 }
 $passed=$true
}catch{$failure=$_.Exception.Message;throw}
finally{
 [ordered]@{schema=1;kind='minecome_gameplay_hopper_verification_v1';run=$run;result=$(if($passed){'passed'}else{'failed'})
  failure=$failure;actual_minecraft=$true;scripted_guest_input=$true;native_input_verified=$false;kcd_connected=$false
  instance=$instance;patch_sha256=$hash;launches=$proofs.ToArray()}|ConvertTo-Json -Depth 30|
    Set-Content -LiteralPath (Join-Path $directory 'verification.json') -Encoding utf8NoBOM
}
Write-Output "GAMEPLAY_HOPPERS_PASS evidence=$directory"
