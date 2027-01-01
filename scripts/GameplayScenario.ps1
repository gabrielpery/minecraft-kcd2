# A fresh hidden gameplay guest with a wide, level disposable terrain capture.
. (Join-Path $PSScriptRoot 'HudGroundMovement.ps1')
function Invoke-MineComeGameplayScenario {
 [CmdletBinding()]
 param(
  [Parameter(Mandatory)][ValidateSet('swimming','glazing','bed','bed-life','lava','generator','chain','chain-stack','ore','mining','powered-tnt','creeper','sand','cane','cooling','heat','travel','portable','observer','pearl','throwing','supplies','supplies-survey','trail','bank','encounters','campfire','signal-fire','meadow','curing','trading','rocket-life','boat','chain-life','display','hitch','scute','wolf','pasture','horse','air-wall','ride-edge','ride','cart','rail','wall','pick','riptide','riptide-hit','scenery','rocket','volley','piercing','waypoint','sign-blast','sign','range','target','scaffold','fishing','powder','orchard','orchard-oak')][string]$Phase,
  [Parameter(Mandatory)][string]$JavaHome,[string]$ReceiverPath,
  [Parameter(Mandatory)][string[]]$Stages,[Parameter(Mandatory)][AllowEmptyCollection()][string[]]$Commands,
  [Parameter(Mandatory)][scriptblock]$Verify,
  [string[]]$ResumeStages,[string[]]$ResumeCommands=@(),[scriptblock]$Reopen,
  [string[]]$ReturnStages,[scriptblock]$ReturnCheck,[string[]]$ReturnCommands=@(),[string]$SurveyPatch,[switch]$ChainHost
 )
 $root=Split-Path -Parent $PSScriptRoot
 $run=[guid]::NewGuid().ToString('N')
 $directory=Join-Path $root ('runtime/evidence/gameplay-'+$phase+'-'+[DateTime]::UtcNow.ToString('yyyyMMdd-HHmmss')+'-'+$run)
 if($ChainHost -and $Phase -cnotin 'chain','chain-stack','chain-life'){throw 'Delayed blast receipts require the standalone TNT chain.'}
 [void][IO.Directory]::CreateDirectory($directory)
 $instance=Join-Path $directory 'instance';$patch=Join-Path $directory 'ground-patch.json'
 $capture=New-HudGroundMovementPatch $run -WideWalking
 if($Phase -ceq 'display'){
  # The stand occupies the raised shelf. The two frame supports use
  # the flat half of the same patch. No entities or blocks are injected.
  foreach($point in $capture.points){
   if($point.x -le $capture.center.x-2){$point.z=$capture.center.z+.375}
  }
 }
 if($Phase -ceq 'supplies-survey'){
  if($SurveyPatch){
   $source=Get-Item -LiteralPath $SurveyPatch -ErrorAction Stop
   if($source.PSIsContainer -or $source.Length -gt 65536){throw 'Expected a wide KCD2 ground capture.'}
   $raw=[IO.File]::ReadAllBytes($source.FullName)
   $prior=[Text.Encoding]::UTF8.GetString($raw)|ConvertFrom-Json -Depth 16
   if($prior.schema -ne 1 -or $prior.grid_size -ne 9 -or $prior.spacing -ne 1 -or $prior.points.Count -ne 81 -or
      $prior.provenance.kind -cne 'live_kcd_ground_patch' -or $prior.run -cnotmatch '^[0-9a-f]{32}$'){
    throw 'Expected a recorded 9 by 9 ground capture.'
   }
   # Preserve relative slope and normals. All IDs and the anchor belong
   # to the disposable test. Never present a replay as a live session.
   $capture.provenance.replayed_sha256=[Convert]::ToHexString([Security.Cryptography.SHA256]::HashData($raw)).ToLowerInvariant()
   foreach($p in $capture.points){
    $q=$prior.points[$p.index-1]
    if($q.index -ne $p.index -or !$q.valid -or $q.result -cne 'hit' -or
       [math]::Abs($q.x-$prior.center.x-($p.x-$capture.center.x)) -gt .001 -or
       [math]::Abs($q.y-$prior.center.y-($p.y-$capture.center.y)) -gt .001){throw 'Invalid recorded ground sample.'}
    $p.z=$capture.center.z+($q.z-$prior.center.z)
    $p.nx=$q.nx;$p.ny=$q.ny;$p.nz=$q.nz
   }
  }else{
   foreach($p in $capture.points){
    $p.z=$capture.center.z-.1*($p.x-$capture.center.x)-.16*($p.y-$capture.center.y)
    $p.nx=.0983;$p.ny=.1572;$p.nz=.9827
   }
  }
 }
 if($Phase -cin 'trail','bank','encounters','pasture','riptide','riptide-hit','wolf'){
  # The extra eastward tiles cover wolves beyond the horses
  # and armadillos beyond the sand bank.
  $tileCount=if($Phase -cin 'pasture','bank'){5}else{4}
  for($i=1;$i -le $tileCount;$i++){
   $tile=New-HudGroundMovementPatch ([Guid]::NewGuid().ToString('N')) -WideWalking
   $dx=8*$i
   $dy=0
   if($Phase -ceq 'pasture'){
    $dx=if($i -eq 5){16}else{8}
    $dy=-8*[Math]::Min(3,($i-1))
   }elseif($Phase -ceq 'bank'){
    $dx=8*[Math]::Ceiling($i/2.0)
    $dy=-8*[Math]::Floor($i/2.0)
   }
   $tile.center.x+=$dx
   $tile.center.y+=$dy
   foreach($point in $tile.points){$point.x+=$dx;$point.y+=$dy}
   $tile|ConvertTo-Json -Depth 12 -Compress|Set-Content -LiteralPath (Join-Path $directory "trail-$i.json") -Encoding utf8NoBOM
  }
 }
 if($Phase -cin 'travel','waypoint'){
  # Raise one vertex away from spawn. The four-corner average of
  # (-2,1) now gives an uneven column at Y=64.1175.
  $vertex=@($capture.points|Where-Object {$_.x -eq 118 -and $_.y -eq 2038})
  if($vertex.Count -ne 1){throw 'Missing travel fixture vertex.'}
  $vertex[0].z=56.47
 }
 $capture|ConvertTo-Json -Depth 12 -Compress|Set-Content -LiteralPath $patch -Encoding utf8NoBOM
 $hash=(Get-FileHash -LiteralPath $patch).Hash.ToLowerInvariant()
 $passed=$false;$failure=$null;$originalPhase=$Phase
 if($ReturnCheck -and (!$Reopen -or !$ReturnStages -or $Phase -cnotin 'supplies','trail')){throw 'Invalid final scenario phase.'}
 $runs=if($ReturnCheck){3}elseif($Reopen){2}else{1}
 try{
 for($round=0;$round -lt $runs;$round++){
  $currentPhase=$originalPhase;$expectedStages=$Stages;$expectedCommands=$Commands
  if($round){
   if($round -eq 2){
     $currentPhase=if($originalPhase -ceq 'trail'){'trail-graze'}else{"$originalPhase-return"}
     $expectedStages=$ReturnStages;$expectedCommands=$ReturnCommands
    }else{
     $currentPhase="$originalPhase-reopen";$expectedStages=$ResumeStages;$expectedCommands=$ResumeCommands
    }
  }
  $arguments=@{JavaHome=$JavaHome;InstanceDirectory=$instance;EvidenceDirectory=(Join-Path $directory $currentPhase)
    FixturePhase=$currentPhase;WorldBlocks=$true;GroundPatchFile=$patch}
  if($Phase -cin 'trail','bank','encounters','pasture','scenery','air-wall','riptide','riptide-hit','horse','wolf'){$arguments.Explore=$true}
  if($currentPhase -ceq 'curing' -or $Phase -cin 'pearl','throwing','target','range','piercing','volley','rocket','rocket-life','riptide','riptide-hit' -or ($ChainHost -and $currentPhase -cin 'chain','chain-stack','chain-life')){$arguments.Combat=$true}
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
     $f.direct_command_api_used -or $f.direct_world_inventory_entity_writes -ne ($currentPhase -ceq 'volley') -or
     $f.fixture_entities_spawned -ne $(if($currentPhase -ceq 'volley'){68}else{0}) -or $f.world_id -cne $s.world_id -or
     $s.kcd_movement_connected -or $s.host_command_typing_verified){throw "Scenario verification scope differs in $currentPhase."}
  $blockedLids=if($currentPhase -ceq 'portable-reopen'){1}else{0}
  # Mining releases a fist mid-strike and taps a sword before dispatch.
  $cancelledBreaks=if($currentPhase -in 'ore','mining'){2}else{0}
  if($m.failure -or !$m.cleanup_complete -or !$m.controls_released -or !$m.terrain_cells_valid -or
     $m.patch_run -cne $run -or $m.patch_sha256 -cne $hash -or (Get-FileHash -LiteralPath $patch).Hash.ToLowerInvariant() -cne $hash -or
     $b.failure -or $b.pending -or !$b.cleanup_complete -or !$b.controls_released -or
     $b.rejections -ne ($blockedLids+$cancelledBreaks) -or $b.cancellations -ne $cancelledBreaks -or $b.minecraft_blocks_removed_on_stop -ne 0 -or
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
      $meta.scenario_fixture_stage -cne $name -or $meta.frame_format -ne 2 -or $meta.world_block_pixels -ne ($currentPhase -cnotin 'throwing','rocket-life','scenery','air-wall','horse','horse-reopen','wolf','wolf-reopen' -and !($currentPhase -ceq 'chain-life' -and $name -ceq 'returned') -and !($currentPhase -ceq 'display' -and $name -ceq 'outfit') -and !($currentPhase -ceq 'volley-reopen' -and $name -ceq 'landed') -and !($currentPhase -cin 'chain','chain-stack' -and $name -cin 'cloud','clear') -and !($currentPhase -ceq 'powered-tnt' -and $name -cin 'burning','clear') -and
        !($currentPhase -ceq 'creeper' -and $name -cin 'chain','clear')) -or
      $image.hud_pixels -lt 1000 -or
      (Get-FileHash -LiteralPath (Join-Path $folder $image.file)).Hash.ToLowerInvariant() -cne $image.sha256 -or
      (Get-FileHash -LiteralPath (Join-Path $folder $image.world_file)).Hash.ToLowerInvariant() -cne $image.world_sha256){
    throw "Scenario HUD or world image differs in $name."
   }
  }
  if($round){
   if($first.world_id -cne $s.world_id -or $first.fixture.player_id -cne $f.player_id -or
      !$m.resume_position_restored -or $m.first_attachment){throw 'World, player or resumed position changed.'}
   if($round -eq 2){& $ReturnCheck $s $f $checks $b $folder $first}
    else{& $Reopen $s $f $checks $b $folder $first}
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
