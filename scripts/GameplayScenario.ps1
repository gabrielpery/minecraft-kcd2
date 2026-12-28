# A fresh hidden gameplay guest with a wide, level disposable terrain capture.
. (Join-Path $PSScriptRoot 'HudGroundMovement.ps1')
function Invoke-MineComeGameplayScenario {
 [CmdletBinding()]
 param(
  [Parameter(Mandatory)][ValidateSet('swimming','glazing','bed','bed-life','lava','generator','cooling','heat','travel','portable','observer','pearl','throwing','supplies','orchard','orchard-oak')][string]$Phase,
  [Parameter(Mandatory)][string]$JavaHome,[string]$ReceiverPath,
  [Parameter(Mandatory)][string[]]$Stages,[Parameter(Mandatory)][AllowEmptyCollection()][string[]]$Commands,
  [Parameter(Mandatory)][scriptblock]$Verify,
  [string[]]$ResumeStages,[string[]]$ResumeCommands=@(),[scriptblock]$Reopen
 )
 $root=Split-Path -Parent $PSScriptRoot
 $run=[guid]::NewGuid().ToString('N')
 $directory=Join-Path $root ('runtime/evidence/gameplay-'+$phase+'-'+[DateTime]::UtcNow.ToString('yyyyMMdd-HHmmss')+'-'+$run)
 [void][IO.Directory]::CreateDirectory($directory)
 $instance=Join-Path $directory 'instance';$patch=Join-Path $directory 'ground-patch.json'
 $capture=New-HudGroundMovementPatch $run -WideWalking
 if($Phase -ceq 'travel'){
  # Raise one vertex away from spawn. The four-corner average of
  # (-2,1) now gives an uneven column at Y=64.1175.
  $vertex=@($capture.points|Where-Object {$_.x -eq 118 -and $_.y -eq 2038})
  if($vertex.Count -ne 1){throw 'Missing travel fixture vertex.'}
  $vertex[0].z=56.47
 }
 $capture|ConvertTo-Json -Depth 12 -Compress|Set-Content -LiteralPath $patch -Encoding utf8NoBOM
 $hash=(Get-FileHash -LiteralPath $patch).Hash.ToLowerInvariant()
 $passed=$false;$failure=$null;$originalPhase=$Phase
 $runs=if($Reopen){2}else{1}
 try{
 for($round=0;$round -lt $runs;$round++){
  $currentPhase=$originalPhase;$expectedStages=$Stages;$expectedCommands=$Commands
  if($round){
   $currentPhase="$originalPhase-reopen";$expectedStages=$ResumeStages;$expectedCommands=$ResumeCommands
  }
  $arguments=@{JavaHome=$JavaHome;InstanceDirectory=$instance;EvidenceDirectory=(Join-Path $directory $currentPhase)
    FixturePhase=$currentPhase;WorldBlocks=$true;GroundPatchFile=$patch}
  if($Phase -cin 'pearl','throwing'){$arguments.Combat=$true}
  if($ReceiverPath){$arguments.ReceiverPath=$ReceiverPath}
  $result=@(& (Join-Path $PSScriptRoot 'Start-GameplayGuest.ps1') @arguments | ForEach-Object {
   if($_ -isnot [string] -and $_.PSObject.Properties['VerificationFile']){$_}else{Write-Host $_}
  })
  if($result.Count -ne 1){throw "Missing $currentPhase result."}
  $folder=$result[0].EvidenceDirectory;$file=Join-Path $folder 'gameplay-session.json'
  $v=Get-Content -LiteralPath $result[0].VerificationFile -Raw|ConvertFrom-Json
  $s=Get-Content -LiteralPath $file -Raw|ConvertFrom-Json -Depth 30
  $f=$s.fixture;$m=$s.movement;$b=$s.blocks;$checks=$f.checks
  if($v.result -cne 'passed' -or !$v.normal_client_exit -or !$s.world_blocks_enabled -or $s.stop_reason -cne 'scenario_fixture_complete' -or
     $f.kind -cne 'minecome_gameplay_scenario_v1' -or $f.mode -cne $currentPhase -or $f.result -cne 'passed' -or $f.failure -or
     !$f.actual_minecraft -or !$f.standalone_scripted -or $f.native_input_verified -or $f.live_kcd_verified -or $f.position_writes_used -or
     $f.direct_command_api_used -or $f.direct_world_inventory_entity_writes -or $f.world_id -cne $s.world_id -or
     $s.kcd_movement_connected -or $s.host_command_typing_verified){throw "Scenario verification scope differs in $currentPhase."}
  $blockedLids=if($currentPhase -ceq 'portable-reopen'){1}else{0}
  if($m.failure -or !$m.cleanup_complete -or !$m.controls_released -or !$m.terrain_cells_valid -or
     $m.patch_run -cne $run -or $m.patch_sha256 -cne $hash -or (Get-FileHash -LiteralPath $patch).Hash.ToLowerInvariant() -cne $hash -or
     $b.failure -or $b.pending -or !$b.cleanup_complete -or !$b.controls_released -or
     $b.rejections -ne $blockedLids -or $b.cancellations -ne 0 -or $b.minecraft_blocks_removed_on_stop -ne 0 -or
     $b.persisted_revision -ne $b.revision -or
     $b.food_use.starts -ne 0 -or $b.food_use.server_consumptions -ne 0 -or !$b.food_use.controls_released -or $b.food_use.server_using_item){
   throw "Scenario controller, terrain or cleanup differs in $currentPhase."
  }
  if(($f.submitted_commands -join "`n") -cne ($expectedCommands -join "`n") -or
     ($f.images.stage -join '|') -cne ($expectedStages -join '|')){throw 'Scenario commands or capture stages differ.'}
  foreach($image in $f.images){
   $name=$image.stage;$meta=$image.metadata
   if($name -cnotmatch '^[a-z][a-z0-9_]*$' -or $image.file -cne "$currentPhase-$name.png" -or
      $image.world_file -cne "$currentPhase-$name-world.png" -or $meta.world_id -cne $f.world_id -or
      $meta.scenario_fixture_stage -cne $name -or $meta.frame_format -ne 2 -or $meta.world_block_pixels -ne ($currentPhase -cne 'throwing') -or
      $image.hud_pixels -lt 1000 -or
      (Get-FileHash -LiteralPath (Join-Path $folder $image.file)).Hash.ToLowerInvariant() -cne $image.sha256 -or
      (Get-FileHash -LiteralPath (Join-Path $folder $image.world_file)).Hash.ToLowerInvariant() -cne $image.world_sha256){
    throw "Scenario HUD or world image differs in $name."
   }
  }
  if($round){
   if($first.world_id -cne $s.world_id -or $first.fixture.player_id -cne $f.player_id -or
      !$m.resume_position_restored -or $m.first_attachment){throw 'World, player or resumed position changed.'}
   & $Reopen $s $f $checks $b $folder $first
  }else{
   & $Verify $s $f $checks $b $folder
   $first=$s
  }
 }
  $passed=$true
 }catch{$failure=$_.Exception.Message;throw}
 finally{
  [ordered]@{schema=1;kind='minecome_scenario_check_v1';run=$run;phase=$originalPhase;launches=$runs;result=$(if($passed){'passed'}else{'failed'})
    failure=$failure;live_kcd_verified=$false;native_input_verified=$false;patch_sha256=$hash}|
   ConvertTo-Json -Depth 4|Set-Content -LiteralPath (Join-Path $directory 'scenario-verification.json') -Encoding utf8NoBOM
 }
 Write-Output "GAMEPLAY_$($originalPhase.ToUpperInvariant())_PASS evidence=$directory"
}
