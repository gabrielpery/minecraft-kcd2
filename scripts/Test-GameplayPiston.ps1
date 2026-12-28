# Two disposable launches, real Creative pistons, reload while extended, sticky pullback.
[CmdletBinding()]
param([string]$JavaHome='C:/Program Files/Java/jdk-24',[string]$ReceiverPath)
. (Join-Path $PSScriptRoot 'powershell7.ps1')
if($PSVersionTable.PSVersion.Major -lt 7){
 $code=Invoke-MineComePowerShell7 -ScriptPath $PSCommandPath -BoundParameters $PSBoundParameters
 if($code -ne 0){throw "Piston check failed: $code"}
 return
}
$ErrorActionPreference='Stop';Set-StrictMode -Version Latest
$root=Split-Path -Parent $PSScriptRoot
. (Join-Path $PSScriptRoot 'HudGroundMovement.ps1')

function Assert-PistonLayout([string[]]$Layout,[string[]]$Expected,[string]$Checkpoint){
 if($Layout.Count -ne $Expected.Count -or
   (($Layout|Sort-Object -CaseSensitive) -join '|') -cne (($Expected|Sort-Object -CaseSensitive) -join '|')){
  throw "Wrong piston layout at ${Checkpoint}: $($Layout -join ' ')"
 }
}
function Assert-PistonStep($State,[string[]]$Expected,[string]$Checkpoint,[int]$Previous){
 if($State.tick -le $Previous -or $State.slot -ne 3 -or $State.item -cne 'redstone_block' -or
    $State.normal_power -ne ($Checkpoint -ceq 'normal_push') -or
    $State.sticky_power -ne ($Checkpoint -cin 'sticky_push','reloaded')){
  throw "Power, selected block or tick differs at $Checkpoint."
 }
 Assert-PistonLayout $State.layout $Expected $Checkpoint
}
function Assert-PistonImages($Fixture,$Names,[string]$Folder){
 if(($Fixture.images.stage -join '|') -cne ($Names -join '|')){throw 'Missing piston capture stages.'}
 foreach($image in $Fixture.images){
  $name=$image.stage;$meta=$image.metadata;$models=$Fixture.checks.$name.layout.Count
  if($image.file -cne "piston-$name.png" -or $image.world_file -cne "piston-$name-world.png" -or
     $meta.world_id -cne $Fixture.world_id -or $meta.piston_fixture_stage -cne $name -or
     $meta.frame_format -ne 2 -or $meta.screen_kind -cne 'none' -or $meta.screen -ne 0 -or
     $meta.rendered_world_blocks -ne $models -or $image.hud_pixels -lt 1000 -or !$image.depth_finite_unit_range -or
     $image.world_with_depth_pixels -lt 100 -or $image.world_with_depth_pixels -gt $image.world_pixels -or
     (Get-FileHash -LiteralPath (Join-Path $Folder $image.file)).Hash.ToLowerInvariant() -cne $image.sha256 -or
     (Get-FileHash -LiteralPath (Join-Path $Folder $image.world_file)).Hash.ToLowerInvariant() -cne $image.world_sha256){
   throw "Piston HUD, world model or depth differs in $name."
  }
 }
 if(@($Fixture.images.world_sha256 | Sort-Object -Unique).Count -ne $Names.Count){throw 'Piston model captures did not change.'}
}

$normalPush=@('3,64,-1=minecraft:piston[extended=true,facing=west]','3,65,-1=minecraft:redstone_block',
 '2,64,-1=minecraft:piston_head[facing=west,short=false,type=normal]','1,64,-1=minecraft:stone')
$released=@('3,64,-1=minecraft:piston[extended=false,facing=west]','1,64,-1=minecraft:stone')
$stickyPush=$released+@('3,64,1=minecraft:sticky_piston[extended=true,facing=west]','3,65,1=minecraft:redstone_block',
 '2,64,1=minecraft:piston_head[facing=west,short=false,type=sticky]','1,64,1=minecraft:stone','0,64,1=minecraft:cobblestone')
$pulled=$released+@('3,64,1=minecraft:sticky_piston[extended=false,facing=west]','2,64,1=minecraft:stone','0,64,1=minecraft:cobblestone')
$expected=@{normal_push=$normalPush;normal_release=$released;sticky_push=$stickyPush;reloaded=$stickyPush;sticky_pull=$pulled}
$run=[guid]::NewGuid().ToString('N')
$directory=Join-Path $root ('runtime/evidence/gameplay-piston-'+[DateTime]::UtcNow.ToString('yyyyMMdd-HHmmss')+'-'+$run)
[void][IO.Directory]::CreateDirectory($directory)
$instance=Join-Path $directory 'instance';$patch=Join-Path $directory 'ground-patch.json'
New-HudGroundMovementPatch $run -WideWalking|ConvertTo-Json -Depth 12 -Compress|Set-Content -LiteralPath $patch -Encoding utf8NoBOM
$hash=(Get-FileHash -LiteralPath $patch).Hash.ToLowerInvariant()
$proofs=[Collections.Generic.List[object]]::new();$passed=$false;$failure=$null
try{
 foreach($phase in @('piston','piston-resume')){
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
  if($v.result -cne 'passed' -or !$v.normal_client_exit -or !$s.world_blocks_enabled -or $s.stop_reason -cne 'piston_fixture_complete' -or
     $f.kind -cne 'minecome_gameplay_piston_fixture_v1' -or $f.mode -cne $phase -or $f.result -cne 'passed' -or $f.failure -or
     !$f.actual_minecraft -or !$f.standalone_scripted -or $f.native_input_verified -or $f.live_kcd_verified -or $f.position_writes_used -or
     $f.direct_command_api_used -or $f.direct_world_inventory_entity_writes -or $f.world_id -cne $s.world_id -or
     $s.kcd_movement_connected -or $s.host_command_typing_verified){throw "Piston verification scope differs in $phase."}
  if($m.failure -or !$m.cleanup_complete -or !$m.controls_released -or !$m.terrain_cells_valid -or
     $m.patch_run -cne $run -or $m.patch_sha256 -cne $hash -or (Get-FileHash -LiteralPath $patch).Hash.ToLowerInvariant() -cne $hash -or
     $b.failure -or $b.pending -or !$b.cleanup_complete -or !$b.controls_released -or !$f.render_pixels_verified -or
     $b.rejections -ne 0 -or $b.cancellations -ne 0 -or $b.minecraft_blocks_removed_on_stop -ne 0 -or
     $b.persisted_revision -ne $b.revision -or $b.snapshot_writes -lt 1 -or $b.breaks -ne 1 -or $b.survival_breaks -ne 0 -or
     $f.stage -cne 'DONE' -or $f.moving_client_ticks -lt 1){throw "Piston controller, terrain or cleanup differs in $phase."}
  if($phase -ceq 'piston'){
   $stages=@('normal_push','normal_release','sticky_push')
   $commands=@('/item replace entity @s hotbar.0 with minecraft:piston','/item replace entity @s hotbar.1 with minecraft:sticky_piston',
     '/item replace entity @s hotbar.2 with minecraft:stone','/item replace entity @s hotbar.3 with minecraft:redstone_block',
     '/item replace entity @s hotbar.4 with minecraft:cobblestone')
   if(!$s.new_world -or $f.resume_verified -or $b.places -ne 7 -or $b.ground_places -ne 2 -or
      $b.piston_extensions -ne 2 -or $b.piston_retractions -ne 1 -or $b.piston_cargo -ne 3 -or $b.piston_refusals -ne 0 -or
      ($f.submitted_commands -join '|') -cne ($commands -join '|')){throw 'Initial piston commands or clicks differ.'}
  }else{
   $stages=@('reloaded','sticky_pull')
   $prior=$proofs[0].session
   if($s.new_world -or !$f.resume_verified -or !$m.resume_position_restored -or $s.world_id -cne $prior.world_id -or
      $f.player_id -cne $prior.fixture.player_id -or $b.places -ne 2 -or $b.ground_places -ne 1 -or
      $b.piston_extensions -ne 0 -or $b.piston_retractions -ne 1 -or $b.piston_cargo -ne 1 -or $b.piston_refusals -lt 1 -or
      $b.revision -le $prior.blocks.revision -or $f.submitted_commands.Count -ne 0){throw 'Piston reload or sticky power removal differs.'}
  }
  $previous=-1
  foreach($stage in $stages){
   Assert-PistonStep $checks.$stage $expected[$stage] $stage $previous
   $previous=$checks.$stage.tick
  }
  $last=$stages[-1];$required=$expected[$last]
  if($phase -ceq 'piston-resume'){
   if(!$end.edge_power){throw 'No power at the boundary.'}
   $required+=@('-4,64,0=minecraft:piston[extended=false,facing=west]','-4,65,0=minecraft:redstone_block')
   Assert-PistonStep $end $required 'boundary' $previous
  }else{Assert-PistonStep $end $required $last ($previous-1)}
  Assert-PistonImages $f $stages $folder
  $ledger=Get-Content -LiteralPath (Join-Path $instance 'saves/MineCome-Gameplay/minecome-blocks.json') -Raw|ConvertFrom-Json
  if($ledger.world_id -cne $s.world_id -or $ledger.patch_run -cne $run -or $ledger.patch_sha256 -cne $hash -or
     $ledger.revision -ne $b.revision -or $b.owned_count -ne $required.Count){throw 'Piston ledger identity, revision or size differs.'}
  foreach($record in @($b,$ledger)){
   $layout=@($record.blocks | ForEach-Object {"$($_.x),$($_.y),$($_.z)=$($_.state)"})
   Assert-PistonLayout $layout $required $phase
  }
  Write-Output "PISTON_PHASE phase=$phase revision=$($b.revision) moving_client_ticks=$($f.moving_client_ticks)"
  $proofs.Add([pscustomobject]@{phase=$phase;directory=$folder;session_sha256=(Get-FileHash -LiteralPath $file).Hash.ToLowerInvariant();session=$s})
 }
 $passed=$true
}catch{$failure=$_.Exception.Message;throw}
finally{
 [ordered]@{schema=1;kind='minecome_gameplay_piston_verification_v1';run=$run;result=$(if($passed){'passed'}else{'failed'})
  failure=$failure;actual_minecraft=$true;scripted_guest_input=$true;native_input_verified=$false;kcd_connected=$false
  instance=$instance;patch_sha256=$hash;launches=$proofs.ToArray()}|ConvertTo-Json -Depth 30|
    Set-Content -LiteralPath (Join-Path $directory 'verification.json') -Encoding utf8NoBOM
}
Write-Output "GAMEPLAY_PISTON_PASS evidence=$directory"
