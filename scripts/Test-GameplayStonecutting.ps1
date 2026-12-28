# A new isolated offline guest, or an independent check of existing evidence.
[CmdletBinding(DefaultParameterSetName='Isolated')]
param([Parameter(ParameterSetName='Isolated')][string]$JavaHome='C:/Program Files/Java/jdk-24',
      [Parameter(ParameterSetName='Verify',Mandatory)][string]$VerifyEvidenceDirectory)
. (Join-Path $PSScriptRoot 'powershell7.ps1')
if($PSVersionTable.PSVersion.Major -lt 7){
 $code=Invoke-MineComePowerShell7 -ScriptPath $PSCommandPath -BoundParameters $PSBoundParameters
 if($code -ne 0){throw "Stonecutting check failed with exit code $code"};return
}
$ErrorActionPreference='Stop';Set-StrictMode -Version Latest
function Read-StonecuttingFile([string]$Path){Get-Content -LiteralPath $Path -Raw|ConvertFrom-Json -Depth 36}
function Format-StonecuttingStack($Stack){return "$($Stack.item) $($Stack.count)"}
function Assert-StonecuttingStep($Items,[int]$Sync,[int]$Stone,[string]$Recipe,[string]$Inventory){
 $expectedInput=if($Stone){"minecraft:stone $Stone"}else{'minecraft:air 0'}
 $expectedOutput=switch($Recipe){
  'stone_stairs' {'minecraft:stone_stairs 1'}
  'stone_slab' {'minecraft:stone_slab 2'}
  default {'minecraft:air 0'}
 }
 $actual=($Items.inventory|ForEach-Object {Format-StonecuttingStack $_}|Sort-Object) -join '|'
 if($Items.sync -ne $Sync -or $Items.hotbar -ne 8 -or $Items.xp -ne 0 -or
    (Format-StonecuttingStack $Items.cursor) -cne 'minecraft:air 0' -or
    (Format-StonecuttingStack $Items.input) -cne $expectedInput -or
    (Format-StonecuttingStack $Items.output) -cne $expectedOutput -or $actual -cne $Inventory){
  throw "Unexpected stonecutter contents for $expectedInput and $expectedOutput, inventory $actual."
 }
 if($Recipe){
  $index=$Items.selected
  if($index -lt 0 -or $index -ge 12 -or $index -ge $Items.recipes.Count -or
     $Items.recipes[$index] -cne ('minecraft:'+$Recipe+'_from_stone_stonecutting')){
   throw "Expected visible vanilla $Recipe recipe."
  }
 }elseif($Items.selected -ne -1 -or $Items.recipes.Count -ne 0){throw 'Stonecutter retained a recipe after clearing.'}
}

$verify=$PSCmdlet.ParameterSetName -eq 'Verify'
if($verify){
 $directory=(Resolve-Path -LiteralPath $VerifyEvidenceDirectory).Path
}else{
 . (Join-Path $PSScriptRoot 'HudGroundMovement.ps1')
 $root=Split-Path -Parent $PSScriptRoot
 $run=[guid]::NewGuid().ToString('N')
 $directory=Join-Path $root ('runtime/evidence/gameplay-stonecutting-'+[DateTime]::UtcNow.ToString('yyyyMMdd-HHmmss')+'-'+$run)
 [void][IO.Directory]::CreateDirectory($directory)
 $ground=New-HudGroundMovementPatch $run -WideWalking
 foreach($point in $ground.points){$point.z=56-[Math]::Max(0.0,[double]$point.x-120)/12}
 $ground|ConvertTo-Json -Depth 12 -Compress|Set-Content -LiteralPath (Join-Path $directory 'ground-patch.json') -Encoding utf8NoBOM
}
$file=Join-Path $directory 'ground-patch.json'
$run=(Read-StonecuttingFile $file).run
$hash=(Get-FileHash -LiteralPath $file).Hash.ToLowerInvariant()
$d=Join-Path $directory 'stonecutting'
if(-not $verify){
 $argsGuest=@{FixturePhase='stonecutting';WorldBlocks=$true;JavaHome=$JavaHome;EvidenceDirectory=$d
   InstanceDirectory=(Join-Path $directory 'instance');GroundPatchFile=$file}
 & (Join-Path $PSScriptRoot 'Start-GameplayGuest.ps1') @argsGuest |ForEach-Object {if($_ -is [string]){Write-Host $_}}
}
$v=Read-StonecuttingFile (Join-Path $d 'verification.json')
$session=Join-Path $d 'gameplay-session.json'
$s=Read-StonecuttingFile $session
$f=$s.fixture;$b=$s.blocks;$p=$f.pointer;$checks=$f.checks
if($v.kind -cne 'minecome_gameplay_guest_session_v1' -or $v.fixture -cne 'stonecutting' -or $v.run -cne $s.run -or
   $v.result -cne 'passed' -or -not $v.normal_client_exit -or $v.kcd_connected -or $s.movement.failure -or
   -not $s.movement.cleanup_complete -or -not $s.movement.terrain_cells_valid -or
   $s.movement.patch_run -cne $run -or $s.movement.patch_sha256 -cne $hash -or
   (Get-FileHash -LiteralPath $file).Hash.ToLowerInvariant() -cne $hash){throw 'Invalid isolated stonecutting world.'}
if($s.kind -cne 'minecome_gameplay_session_v1' -or $s.failure -or -not $s.world_blocks_enabled -or
   -not $s.new_world -or $s.kcd_movement_connected -or $f.world_id -cne $s.world_id -or
   $f.kind -cne 'minecome_gameplay_stonecutting_fixture_v1' -or $f.mode -cne 'stonecutting' -or
   $f.result -cne 'passed' -or $f.failure -or -not $f.actual_minecraft -or $f.live_kcd_connected -or
   $f.native_input_verified -or -not $f.scripted_mouse_input -or -not $f.scripted_aiming -or
   $f.scripted_view_writes -lt 1){throw 'Stonecutting fixture identity differs.'}
if($s.stop_reason -cne 'stonecutting_fixture_complete' -or -not $s.normal_shutdown_requested -or
   -not $s.controls_released -or -not $s.producer_finished -or $s.producer_failure -or
   $b.failure -or $b.pending -or -not $b.cleanup_complete -or -not $b.controls_released -or
   $p.held_buttons -ne 0 -or $p.pending_releases -ne 0 -or $p.active_button -ne -1){
 throw 'Stonecutting shutdown did not finish cleanly.'
}
if($f.commands.Count -ne 3 -or $f.commands[0] -cne 'gamemode survival' -or
   $f.commands[1] -cne 'item replace entity @s hotbar.0 with minecraft:stonecutter' -or
   $f.commands[2] -cne 'item replace entity @s hotbar.1 with minecraft:stone 3'){throw 'Unexpected stonecutting commands.'}
if($f.stage -ne 16 -or $b.places -ne 1 -or $b.breaks -ne 0 -or $b.rejections -ne 0 -or
   $b.stonecutter_opens -ne 2 -or $b.owned_count -ne 1 -or $b.blocks.Count -ne 1 -or
   $b.blocks[0].state -cne $f.block -or $b.blocks[0].x -ne 2 -or $b.blocks[0].y -ne 64 -or $b.blocks[0].z -ne 0 -or
   $f.block -cnotmatch '^minecraft:stonecutter\[facing=(north|south|east|west)\]$' -or
   $p.screen_generation -ne 2 -or $p.mouse_click_calls -ne 13 -or $p.mouse_release_calls -ne 13){
 throw 'Stonecutter placement, screen history or click count differs.'
}
$first=$checks.preview.sync;$second=$checks.slabs.sync
if($first -le 0 -or $second -le 0 -or $first -eq $second -or $f.final_state.mode -cne 'survival' -or
   $f.final_state.block -cne $f.block){throw 'Missing reopened stonecutter or final Survival state.'}
$products='minecraft:stone_slab 4|minecraft:stone_stairs 1'
Assert-StonecuttingStep $checks.preview $first 3 stone_stairs ''
Assert-StonecuttingStep $checks.canceled 0 0 '' 'minecraft:stone 3'
Assert-StonecuttingStep $checks.slabs $second 3 stone_slab ''
Assert-StonecuttingStep $checks.first $second 2 stone_slab 'minecraft:stone_slab 2'
Assert-StonecuttingStep $checks.repeat $second 1 stone_slab 'minecraft:stone_slab 4'
Assert-StonecuttingStep $checks.stairs $second 1 stone_stairs 'minecraft:stone_slab 4'
Assert-StonecuttingStep $checks.exhausted $second 0 '' $products
Assert-StonecuttingStep $checks.closed 0 0 '' $products
Assert-StonecuttingStep $f.final_state.contents 0 0 '' $products
if(($f.images.stage -join '|') -cne 'slabs|stairs|closed'){throw 'Missing stonecutter captures.'}
foreach($image in $f.images){
 $meta=$image.metadata;$closed=$image.stage -ceq 'closed'
 $kind=if($closed){'none'}else{'StonecutterScreen'}
 if($image.file -cne ('stonecutting-'+$image.stage+'.png') -or $meta.stonecutting_fixture_stage -cne $image.stage -or
    $meta.world_id -cne $s.world_id -or $meta.frame_format -ne 2 -or $meta.rendered_world_blocks -ne 1 -or
    $meta.screen_kind -cne $kind -or $meta.screen -ne [int](-not $closed) -or $image.hud_pixels -lt 1000 -or
    $image.world_file -cne ('stonecutting-'+$image.stage+'-world.png') -or $image.world_pixels -lt 100 -or
    (Get-FileHash -LiteralPath (Join-Path $d $image.file)).Hash.ToLowerInvariant() -cne $image.sha256 -or
    (Get-FileHash -LiteralPath (Join-Path $d $image.world_file)).Hash.ToLowerInvariant() -cne $image.world_sha256){
  throw 'Stonecutter screen identity, pixels or bytes differ.'
 }
}
[ordered]@{schema=1;kind='minecome_gameplay_stonecutting_verification_v1';result='passed';run=$run
 actual_minecraft=$true;scripted_guest_input=$true;native_input_verified=$false;guest_run=$s.run;world_id=$s.world_id
 final_state=$f.final_state;session_sha256=(Get-FileHash -LiteralPath $session).Hash.ToLowerInvariant()}|
 ConvertTo-Json -Depth 12|Set-Content -LiteralPath (Join-Path $directory 'verification.json') -Encoding utf8NoBOM
Write-Output "GAMEPLAY_STONECUTTING_PASS evidence=$directory"
