# Survival brewing across two launches of the same disposable Minecraft world.
[CmdletBinding()]
param([string]$JavaHome='C:/Program Files/Java/jdk-24',[string]$ReceiverPath)
. (Join-Path $PSScriptRoot 'powershell7.ps1')
if($PSVersionTable.PSVersion.Major -lt 7){$code=Invoke-MineComePowerShell7 -ScriptPath $PSCommandPath -BoundParameters $PSBoundParameters;if($code -ne 0){throw "Brewing check failed: $code"};return}
$ErrorActionPreference='Stop';Set-StrictMode -Version Latest
$root=Split-Path -Parent $PSScriptRoot
. (Join-Path $PSScriptRoot 'HudGroundMovement.ps1')
function Assert-ActiveBrew($State){
 if($State.mode -cne 'survival' -or !$State.stand -or $State.cursor -ne 0 -or
    $State.bottle_mask -ne 1 -or $State.bottle -cne 'water' -or $State.nether_wart -ne 1 -or
    $State.blaze_powder -ne 0 -or $State.fuel -ne 19 -or $State.remaining -notin (1..400) -or
    $State.player_stands -ne 0 -or $State.player_water -ne 0 -or $State.player_awkward -ne 0 -or
    $State.player_wart -ne 0 -or $State.player_powder -ne 0){throw 'Active water bottle, ingredient, player or fuel state differs.'}
}
$run=[guid]::NewGuid().ToString('N');$directory=Join-Path $root ('runtime/evidence/gameplay-brewing-'+[DateTime]::UtcNow.ToString('yyyyMMdd-HHmmss')+'-'+$run)
[void][IO.Directory]::CreateDirectory($directory)
$instance=Join-Path $directory 'instance';$patch=Join-Path $directory 'ground-patch.json'
$terrain=New-HudGroundMovementPatch $run -WideWalking
$terrain|ConvertTo-Json -Depth 12 -Compress|Set-Content -LiteralPath $patch -Encoding utf8NoBOM
$hash=(Get-FileHash -LiteralPath $patch).Hash.ToLowerInvariant();$proofs=[Collections.Generic.List[object]]::new();$passed=$false;$failure=$null
try{
 foreach($phase in @('brewing','brewing-resume')){
  $arguments=@{JavaHome=$JavaHome;InstanceDirectory=$instance;EvidenceDirectory=(Join-Path $directory $phase);FixturePhase=$phase;WorldBlocks=$true;GroundPatchFile=$patch}
  if($ReceiverPath){$arguments.ReceiverPath=$ReceiverPath}
  $result=@(& (Join-Path $PSScriptRoot 'Start-GameplayGuest.ps1') @arguments | ForEach-Object {if($_ -isnot [string] -and $_.PSObject.Properties['VerificationFile']){$_}else{Write-Host $_}})
  if($result.Count -ne 1){throw "Missing $phase result."}
  $v=Get-Content -LiteralPath $result[0].VerificationFile -Raw|ConvertFrom-Json
  $file=Join-Path $result[0].EvidenceDirectory 'gameplay-session.json';$s=Get-Content -LiteralPath $file -Raw|ConvertFrom-Json -Depth 30
  $f=$s.fixture;$m=$s.movement;$b=$s.blocks
  if($v.result -cne 'passed' -or -not $v.normal_client_exit -or -not $s.world_blocks_enabled -or
   $f.kind -cne 'minecome_gameplay_brewing_fixture_v1' -or $f.mode -cne $phase -or $f.result -cne 'passed' -or $f.failure -or
   -not $f.actual_minecraft -or -not $f.standalone_scripted -or $f.native_input_verified -or $f.live_kcd_verified -or $f.position_writes_used -or
   $f.world_id -cne $s.world_id -or $s.kcd_movement_connected -or $s.host_command_typing_verified){throw "Brewing verification scope differs: $phase"}
  if($m.failure -or -not $m.cleanup_complete -or -not $m.controls_released -or -not $m.terrain_cells_valid -or
   $m.patch_run -cne $run -or $m.patch_sha256 -cne $hash -or (Get-FileHash -LiteralPath $patch).Hash.ToLowerInvariant() -cne $hash -or
   $b.failure -or $b.pending -or $b.owned_count -ne 1 -or -not $b.cleanup_complete -or -not $b.controls_released){throw 'Brewing terrain/block cleanup differs.'}
  if($s.stop_reason -cne 'brewing_fixture_complete' -or $b.brewing_opens -ne 1 -or $b.breaks -ne 0 -or
     !$f.inventory_suppression_verified -or !$f.render_pixels_verified -or $f.direct_command_api_used -or
     $f.direct_world_inventory_entity_writes -or $f.brewing_timer_writes_used -or
     $f.pointer.mouse_click_calls -ne $f.mouse_clicks -or $f.pointer.mouse_release_calls -ne $f.mouse_clicks){
      throw "Brewing input or capture check failed in $phase."
  }
  Assert-ActiveBrew $f.first_active
  Assert-ActiveBrew $f.menu_active
  if($f.menu_active.handler -le 0 -or $f.menu_active.remaining -gt $f.first_active.remaining){throw 'Brewing menu or progress differs.'}
  $final=$f.final_state
  if($final.handler -ne 0 -or $final.cursor -ne 0){throw 'Brewing menu left open or cursor occupied.'}
  if($phase -ceq 'brewing'){
   if(!$s.new_world -or $f.resume_verified -or $b.places -ne 1 -or $f.mouse_clicks -ne 6 -or $f.stage -cne 'SAVE'){
    throw 'Stand placement or ingredient transfer differs.'
   }
   $setup=@('/gamemode survival','/item replace entity @s hotbar.0 with minecraft:brewing_stand',
    '/item replace entity @s hotbar.1 with minecraft:potion[potion_contents={potion:"minecraft:water"}]',
    '/item replace entity @s hotbar.2 with minecraft:nether_wart','/item replace entity @s hotbar.3 with minecraft:blaze_powder')
   if(($f.submitted_commands -join '|') -cne ($setup -join '|')){throw 'Unexpected brewing command history.'}
   Assert-ActiveBrew $final
   if($final.remaining -ge $f.menu_active.remaining -or $final.tick-$f.menu_active.tick -lt 10){throw 'Brew did not advance before save.'}
   $names=@('brewing','saved')
  }else{
   $prior=$proofs[0].session
   if($s.new_world -or !$f.resume_verified -or !$m.resume_position_restored -or $b.places -ne 0 -or
      $f.mouse_clicks -ne 2 -or $f.submitted_commands.Count -ne 0 -or $f.stage -cne 'CLOSE' -or
      $s.world_id -cne $prior.world_id -or $f.player_id -cne $prior.fixture.player_id -or
      $f.first_active.remaining -gt $prior.fixture.final_state.remaining){
       throw 'Brew lost progress, player or world identity across reload.'
   }
   $done=$f.result_state
   if($done.handler -ne $f.menu_active.handler -or $done.bottle_mask -ne 1 -or $done.bottle -cne 'awkward' -or
      $done.player_awkward -ne 0 -or $done.tick-$f.first_active.tick+1 -lt $f.first_active.remaining -or
      $final.bottle_mask -ne 0 -or $final.bottle -cne 'empty' -or $final.player_awkward -ne 1){
       throw 'The complete brew did not transfer exactly one awkward potion through the menu.'
   }
   foreach($state in $done,$final){
    if($state.mode -cne 'survival' -or !$state.stand -or $state.cursor -ne 0 -or $state.fuel -ne 19 -or
       $state.remaining -ne 0 -or $state.nether_wart -ne 0 -or $state.blaze_powder -ne 0 -or
       $state.player_water -ne 0 -or $state.player_stands -ne 0 -or $state.player_wart -ne 0 -or $state.player_powder -ne 0){
        throw 'Unexpected final fuel or inventory balance.'
    }
   }
   $names=@('resumed','result','collected')
  }
  if(($f.images.stage -join '|') -cne ($names -join '|')){throw 'Brewing UI capture stages incomplete.'}
  foreach($capture in $f.images){
   $image=Join-Path $result[0].EvidenceDirectory $capture.file
   $menu=$capture.stage -notin 'saved','collected';$meta=$capture.metadata
   if($capture.file -cne ('brewing-'+$capture.stage+'.png') -or (Get-FileHash -LiteralPath $image).Hash.ToLowerInvariant() -cne $capture.sha256 -or
      $meta.world_id -cne $s.world_id -or $meta.brewing_fixture_stage -cne $capture.stage -or
      $meta.frame_format -ne 2 -or $capture.hud_pixels -lt 1000 -or
      ($menu -and ($meta.screen_kind -cne 'BrewingStandScreen' -or $meta.screen -ne 1 -or $meta.state -cne 'inventory')) -or
      (!$menu -and ($meta.screen_kind -cne 'none' -or $meta.screen -ne 0 -or $capture.world_pixels -lt 100))){
       throw 'Brewing screenshot, menu or model pixels differ.'
   }
  }
  $proofs.Add([pscustomobject]@{phase=$phase;directory=$result[0].EvidenceDirectory;session_sha256=(Get-FileHash -LiteralPath $file).Hash.ToLowerInvariant();session=$s})
 }
 $passed=$true
}catch{$failure=$_.Exception.Message;throw}
finally{[ordered]@{schema=1;kind='minecome_gameplay_brewing_verification_v1';run=$run;result=$(if($passed){'passed'}else{'failed'});failure=$failure;actual_minecraft=$true;scripted_guest_input=$true;native_input_verified=$false;kcd_connected=$false;instance=$instance;patch_sha256=$hash;launches=$proofs.ToArray()}|ConvertTo-Json -Depth 30|Set-Content -LiteralPath (Join-Path $directory 'verification.json') -Encoding utf8NoBOM}
Write-Output "GAMEPLAY_BREWING_PASS evidence=$directory"
