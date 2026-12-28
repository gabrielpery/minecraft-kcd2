# Two disposable launches. Transfer a stack through the hopper UI, toggle, reload and recover it.
[CmdletBinding()]
param([string]$JavaHome='C:/Program Files/Java/jdk-24',[string]$ReceiverPath)
. (Join-Path $PSScriptRoot 'powershell7.ps1')
if($PSVersionTable.PSVersion.Major -lt 7){
 $code=Invoke-MineComePowerShell7 -ScriptPath $PSCommandPath -BoundParameters $PSBoundParameters
 if($code -ne 0){throw "Comparator check failed: $code"}
 return
}
$ErrorActionPreference='Stop';Set-StrictMode -Version Latest
$root=Split-Path -Parent $PSScriptRoot
. (Join-Path $PSScriptRoot 'HudGroundMovement.ps1')

function Assert-ComparatorLayout([string[]]$Layout,[string[]]$Expected,[string]$Checkpoint){
 if($Layout.Count -ne $Expected.Count -or
   (($Layout|Sort-Object -CaseSensitive) -join '|') -cne (($Expected|Sort-Object -CaseSensitive) -join '|')){
  throw "Wrong comparator layout at ${Checkpoint}: $($Layout -join ' ')"
 }
}
function Assert-ComparatorStep($State,[string[]]$Expected,[string]$Checkpoint,[int]$Previous){
 $lit=$Checkpoint -cin 'powered','subtract','reloaded'
 $expectedSignal=if($lit){3}else{0}
 $expectedHeld=if($lit){0}else{64}
 if($State.tick -le $Previous -or $State.slot -ne 8 -or $State.item -cne 'air' -or
    $State.handler -ne 0 -or $State.cursor -ne 0 -or $State.diamonds -ne $expectedHeld -or
    $State.hopper_diamonds -ne (64-$expectedHeld) -or $State.signal -ne $expectedSignal -or $State.lamp_power -ne $lit){
  throw "Comparator output or item balance differs at $Checkpoint."
 }
 Assert-ComparatorLayout $State.layout $Expected $Checkpoint
}
function Assert-ComparatorImages($Fixture,$Names,[string]$Folder){
 if(($Fixture.images.stage -join '|') -cne ($Names -join '|')){throw 'Missing comparator capture stages.'}
 foreach($image in $Fixture.images){
  $name=$image.stage;$meta=$image.metadata;$models=$Fixture.checks.$name.layout.Count
  if($image.file -cne "comparator-$name.png" -or $image.world_file -cne "comparator-$name-world.png" -or
     $meta.world_id -cne $Fixture.world_id -or $meta.comparator_fixture_stage -cne $name -or
     $meta.frame_format -ne 2 -or $meta.screen_kind -cne 'none' -or $meta.screen -ne 0 -or
     $meta.rendered_world_blocks -ne $models -or $image.hud_pixels -lt 1000 -or !$image.depth_finite_unit_range -or
     $image.world_with_depth_pixels -lt 100 -or $image.world_with_depth_pixels -gt $image.world_pixels -or
     (Get-FileHash -LiteralPath (Join-Path $Folder $image.file)).Hash.ToLowerInvariant() -cne $image.sha256 -or
     (Get-FileHash -LiteralPath (Join-Path $Folder $image.world_file)).Hash.ToLowerInvariant() -cne $image.world_sha256){
   throw "Comparator HUD, world model or depth differs in $name."
  }
 }
 if(@($Fixture.images.world_sha256 | Sort-Object -Unique).Count -ne $Names.Count){throw 'Comparator model captures did not change.'}
}

$bed=@('1,64,-3=minecraft:stone','2,64,-3=minecraft:stone','3,64,-3=minecraft:stone',
 '1,65,-3=minecraft:hopper[enabled=true,facing=down]')
$expected=@{}
foreach($label in 'empty','powered','subtract','reloaded','off'){
 $power=if($label -cin 'empty','off'){'false'}else{'true'}
 $mode=if($label -cin 'empty','powered'){'compare'}else{'subtract'}
 $expected[$label]=$bed+@("2,65,-3=minecraft:comparator[facing=west,mode=$mode,powered=$power]",
   "3,65,-3=minecraft:redstone_lamp[lit=$power]")
}
$run=[guid]::NewGuid().ToString('N')
$directory=Join-Path $root ('runtime/evidence/gameplay-comparator-'+[DateTime]::UtcNow.ToString('yyyyMMdd-HHmmss')+'-'+$run)
[void][IO.Directory]::CreateDirectory($directory)
$instance=Join-Path $directory 'instance';$patch=Join-Path $directory 'ground-patch.json'
New-HudGroundMovementPatch $run -WideWalking|ConvertTo-Json -Depth 12 -Compress|Set-Content -LiteralPath $patch -Encoding utf8NoBOM
$hash=(Get-FileHash -LiteralPath $patch).Hash.ToLowerInvariant()
$proofs=[Collections.Generic.List[object]]::new();$passed=$false;$failure=$null
try{
 foreach($phase in @('comparator','comparator-resume')){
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
  if($v.result -cne 'passed' -or !$v.normal_client_exit -or !$s.world_blocks_enabled -or $s.stop_reason -cne 'comparator_fixture_complete' -or
     $f.kind -cne 'minecome_gameplay_comparator_fixture_v1' -or $f.mode -cne $phase -or $f.result -cne 'passed' -or $f.failure -or
     !$f.actual_minecraft -or !$f.standalone_scripted -or $f.native_input_verified -or $f.live_kcd_verified -or $f.position_writes_used -or
     $f.direct_command_api_used -or $f.direct_world_inventory_entity_writes -or $f.world_id -cne $s.world_id -or
     $s.kcd_movement_connected -or $s.host_command_typing_verified){throw "Comparator verification scope differs in $phase."}
  if($m.failure -or !$m.cleanup_complete -or !$m.controls_released -or !$m.terrain_cells_valid -or
     $m.patch_run -cne $run -or $m.patch_sha256 -cne $hash -or (Get-FileHash -LiteralPath $patch).Hash.ToLowerInvariant() -cne $hash -or
     $b.failure -or $b.pending -or !$b.cleanup_complete -or !$b.controls_released -or !$f.render_pixels_verified -or
     $b.rejections -ne 0 -or $b.cancellations -ne 0 -or $b.minecraft_blocks_removed_on_stop -ne 0 -or
     $b.persisted_revision -ne $b.revision -or $b.snapshot_writes -lt 1 -or $b.breaks -ne 0 -or $b.survival_breaks -ne 0 -or
     $f.stage -cne 'DONE' -or $f.slot_clicks -ne 2 -or $b.hopper_opens -ne 1){throw "Comparator controller, terrain or cleanup differs in $phase."}
  if($phase -ceq 'comparator'){
   $stages=@('empty','powered','subtract')
   $commands=@('/item replace entity @s hotbar.0 with minecraft:stone','/item replace entity @s hotbar.1 with minecraft:redstone_lamp',
     '/item replace entity @s hotbar.2 with minecraft:comparator','/item replace entity @s hotbar.3 with minecraft:hopper',
     '/item replace entity @s hotbar.4 with minecraft:diamond 64')
   if(!$s.new_world -or $f.resume_verified -or $b.places -ne 6 -or $b.ground_places -ne 3 -or $b.comparator_toggles -ne 1 -or
      ($f.submitted_commands -join '|') -cne ($commands -join '|')){throw 'Initial comparator commands or clicks differ.'}
  }else{
   $stages=@('reloaded','off')
   $prior=$proofs[0].session
   if($s.new_world -or !$f.resume_verified -or !$m.resume_position_restored -or $s.world_id -cne $prior.world_id -or
      $f.player_id -cne $prior.fixture.player_id -or $b.places -ne 0 -or $b.ground_places -ne 0 -or $b.comparator_toggles -ne 0 -or
      $b.revision -le $prior.blocks.revision -or $f.submitted_commands.Count -ne 0){throw 'Comparator reload or recovery differs.'}
  }
  $previous=-1
  foreach($stage in $stages){
   Assert-ComparatorStep $checks.$stage $expected[$stage] $stage $previous
   $previous=$checks.$stage.tick
  }
  $last=$stages[-1];$required=$expected[$last]
  Assert-ComparatorStep $end $required $last ($previous-1)
  Assert-ComparatorImages $f $stages $folder
  $ledger=Get-Content -LiteralPath (Join-Path $instance 'saves/MineCome-Gameplay/minecome-blocks.json') -Raw|ConvertFrom-Json
  if($ledger.world_id -cne $s.world_id -or $ledger.patch_run -cne $run -or $ledger.patch_sha256 -cne $hash -or
     $ledger.revision -ne $b.revision -or $b.owned_count -ne $required.Count){throw 'Comparator ledger identity, revision or size differs.'}
  foreach($record in @($b,$ledger)){
   $layout=@($record.blocks | ForEach-Object {"$($_.x),$($_.y),$($_.z)=$($_.state)"})
   Assert-ComparatorLayout $layout $required $phase
  }
  Write-Output "COMPARATOR_PHASE phase=$phase revision=$($b.revision) signal=$($end.signal) recovered=$($end.diamonds)"
  $proofs.Add([pscustomobject]@{phase=$phase;directory=$folder;session_sha256=(Get-FileHash -LiteralPath $file).Hash.ToLowerInvariant();session=$s})
 }
 $passed=$true
}catch{$failure=$_.Exception.Message;throw}
finally{
 [ordered]@{schema=1;kind='minecome_gameplay_comparator_verification_v1';run=$run;result=$(if($passed){'passed'}else{'failed'})
  failure=$failure;actual_minecraft=$true;scripted_guest_input=$true;native_input_verified=$false;kcd_connected=$false
  instance=$instance;patch_sha256=$hash;launches=$proofs.ToArray()}|ConvertTo-Json -Depth 30|
    Set-Content -LiteralPath (Join-Path $directory 'verification.json') -Encoding utf8NoBOM
}
Write-Output "GAMEPLAY_COMPARATOR_PASS evidence=$directory"
