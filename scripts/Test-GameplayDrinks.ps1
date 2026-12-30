# Scripted Survival holds in a disposable integrated Minecraft world and a command-free restart.
[CmdletBinding(DefaultParameterSetName='Run')]
param([Parameter(ParameterSetName='Run')][string]$JavaHome='C:/Program Files/Java/jdk-24',
      [Parameter(ParameterSetName='Run')][string]$ReceiverPath,
      [Parameter(ParameterSetName='Verify',Mandatory)][string]$VerifyEvidenceDirectory)
. (Join-Path $PSScriptRoot 'powershell7.ps1')
if($PSVersionTable.PSVersion.Major -lt 7){
 $code=Invoke-MineComePowerShell7 -ScriptPath $PSCommandPath -BoundParameters $PSBoundParameters
 if($code -ne 0){throw "Gameplay drinks check failed with exit code $code"};return
}
$ErrorActionPreference='Stop';Set-StrictMode -Version Latest
$verify=$PSCmdlet.ParameterSetName -eq 'Verify'
if($verify){
 $directory=(Resolve-Path -LiteralPath $VerifyEvidenceDirectory).Path
}else{
 . (Join-Path $PSScriptRoot 'HudGroundMovement.ps1')
 $run=[guid]::NewGuid().ToString('N')
 $directory=Join-Path (Split-Path -Parent $PSScriptRoot) ('runtime/evidence/gameplay-drinks-'+[DateTime]::UtcNow.ToString('yyyyMMdd-HHmmss')+'-'+$run)
 [void][IO.Directory]::CreateDirectory($directory)
 New-HudGroundMovementPatch $run -WideWalking|ConvertTo-Json -Depth 12 -Compress|Set-Content -LiteralPath (Join-Path $directory 'ground-patch.json') -Encoding utf8NoBOM
}
$patch=Join-Path $directory 'ground-patch.json'
$run=(Get-Content -LiteralPath $patch -Raw|ConvertFrom-Json).run
$hash=(Get-FileHash -LiteralPath $patch).Hash.ToLowerInvariant()
$proofs=@()
function Assert-DrinkState($State,[int]$Step){
 $d=$State.drinks
 $expected=@('healing,swiftness,milk','swiftness,swiftness,milk','bottle,swiftness,milk','bottle,bottle,milk','bottle,bottle,bucket','bottle,bottle,bucket','bottle,bottle,bucket')
 if($State.mode -cne 'survival' -or $State.health -ne @(12,12,16,16,16,16,20)[$Step] -or $State.food -ne 20 -or
    $State.natural_regeneration -or $State.selected -ne @(0,0,0,1,2,3,3)[$Step] -or $d.count -ne @(4,4,4,4,4,5,5)[$Step] -or
    $State.main -cne @('healing','swiftness','bottle','bottle','bucket','wooden_sword','wooden_sword')[$Step] -or
    $State.offhand -cne @('healing','healing','healing','healing','healing','healing','bottle')[$Step] -or
    ($d.first,$d.second,$d.third -join ',') -cne $expected[$Step] -or $d.speed -ne ($Step -eq 3)){
  throw "Unexpected health, effect or inventory at drink step $Step."
 }
}
foreach($phase in 'food-drinks','food-drinks-resume'){
 $resume=$phase -ceq 'food-drinks-resume'
 $d=Join-Path $directory $phase
 if(-not $verify){
  $guest=@{JavaHome=$JavaHome;InstanceDirectory=(Join-Path $directory 'instance');EvidenceDirectory=$d;FixturePhase=$phase;Hands=$true;GroundPatchFile=$patch}
  if($ReceiverPath){$guest.ReceiverPath=$ReceiverPath}
  & (Join-Path $PSScriptRoot 'Start-GameplayGuest.ps1') @guest |ForEach-Object {if($_ -is [string]){Write-Host $_}}
 }
 $v=Get-Content -LiteralPath (Join-Path $d 'verification.json') -Raw|ConvertFrom-Json
 $file=Join-Path $d 'gameplay-session.json'
 $s=Get-Content -LiteralPath $file -Raw|ConvertFrom-Json -Depth 24
 $f=$s.fixture;$b=$s.blocks;$m=$s.movement;$use=$b.food_use
 if($v.kind -cne 'minecome_gameplay_guest_session_v1' -or $v.fixture -cne $phase -or $v.run -cne $s.run -or
    $v.result -cne 'passed' -or -not $v.normal_client_exit -or $v.kcd_connected -or -not $v.hands -or
    $s.new_world -eq $resume -or $s.failure -or $s.kcd_movement_connected -or $s.stop_reason -cne 'food_fixture_complete' -or
    $f.kind -cne 'minecome_gameplay_food_fixture_v1' -or $f.mode -cne $phase -or $f.result -cne 'passed' -or $f.failure -or
    -not $f.actual_minecraft -or -not $f.standalone_scripted -or $f.native_input_verified -or $f.live_kcd_verified -or
    $f.direct_health_food_inventory_writes -or $f.world_id -cne $s.world_id){throw "Drink session identity differs in $phase."}
 if($b.failure -or $b.pending -or $b.owned_count -ne 0 -or -not $b.controls_released -or -not $b.cleanup_complete -or
    $use.held -or $use.active -or -not $use.controls_released -or $use.synthetic_use_key -or $use.health_food_stack_written_directly -or
    $m.failure -or -not $m.cleanup_complete -or -not $m.controls_released -or -not $m.terrain_cells_valid -or
    $m.patch_run -cne $run -or $m.patch_sha256 -cne $hash -or (Get-FileHash -LiteralPath $patch).Hash.ToLowerInvariant() -cne $hash){
  throw "Drink fixture cleanup or terrain differs in $phase."
 }
 Assert-DrinkState $f.final_state 6
 if($resume){
  if(-not $f.resume_verified -or $f.commands.Count -ne 0 -or $f.drink_checks.Count -ne 0 -or $use.starts -ne 0 -or
     $use.drink_starts -ne 0 -or $use.server_consumptions -ne 0 -or
     $s.run -ceq $proofs[0].run -or $s.world_id -cne $proofs[0].world_id -or
     ($f.final_state|ConvertTo-Json -Depth 6 -Compress) -cne ($proofs[0].state|ConvertTo-Json -Depth 6 -Compress)){
   throw 'Reload changed the saved player, returned containers or Survival state.'
  }
 }else{
  $healing='item replace entity @s hotbar.0 with minecraft:potion[potion_contents={potion:"minecraft:healing"}]'
  $speed='item replace entity @s hotbar.1 with minecraft:potion[potion_contents={potion:"minecraft:swiftness"}]'
  $commands=@('gamerule naturalRegeneration false','gamemode survival',$healing,$speed,
      'item replace entity @s hotbar.2 with minecraft:milk_bucket',$healing.Replace('hotbar.0','weapon.offhand'),
      'damage @s 8 minecraft:generic',$speed.Replace('hotbar.1','hotbar.0'),$healing,'item replace entity @s hotbar.3 with minecraft:wooden_sword')
  if(($f.commands -join '|') -cne ($commands -join '|') -or $f.damage_after_observed_server_ticks -lt 61 -or
     $f.drink_checks.Count -ne 7 -or $use.starts -ne 7 -or $use.drink_starts -ne 7 -or $use.main_hand_only -or
     $use.offhand_starts -ne 2 -or $use.offhand_interruptions -lt 1 -or $use.offhand_server_consumptions -ne 1 -or
     $use.server_consumptions -ne 4 -or $use.interruptions -lt 3 -or $use.preserved_ticks -lt 60){throw 'Drink setup or use count differs.'}
  Assert-DrinkState $f.baseline 0
  for($i=0;$i -lt 7;$i++){
   $check=$f.drink_checks[$i];Assert-DrinkState $check $i
   if($check.player_id -cne $f.final_state.player_id -or $check.ticks -lt 46){throw "Missing stable drink observation at step $i."}
  }
 }
 $proofs+=[ordered]@{phase=$phase;run=$s.run;world_id=$s.world_id;state=$f.final_state;session_sha256=(Get-FileHash -LiteralPath $file).Hash.ToLowerInvariant()}
}
if(-not $verify){
 [ordered]@{schema=1;kind='minecome_gameplay_drinks_verification_v1';run=$run;result='passed';actual_minecraft=$true;
  kcd_connected=$false;native_input_verified=$false;patch_sha256=$hash;launches=$proofs}|
  ConvertTo-Json -Depth 12|Set-Content -LiteralPath (Join-Path $directory 'verification.json') -Encoding utf8NoBOM
}
Write-Output "GAMEPLAY_DRINKS_PASS evidence=$directory"
