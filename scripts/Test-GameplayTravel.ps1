# Play command travel, obstacle and coverage refusals, walking and a passive reopen.
[CmdletBinding()]
param([string]$JavaHome='C:/Program Files/Java/jdk-24',[string]$ReceiverPath)
. (Join-Path $PSScriptRoot 'powershell7.ps1')
if($PSVersionTable.PSVersion.Major -lt 7){
 $code=Invoke-MineComePowerShell7 -ScriptPath $PSCommandPath -BoundParameters $PSBoundParameters
 if($code -ne 0){throw "Travel check failed with exit code $code"}
 return
}
$ErrorActionPreference='Stop';Set-StrictMode -Version Latest
. (Join-Path $PSScriptRoot 'GameplayScenario.ps1')

function Assert-MineComeTravelPosition($At,$Expected,$Stage){
 foreach($axis in 'x','y','z'){
  $v=[double]$At.$axis
  if(![double]::IsFinite($v) -or [Math]::Abs($v-[double]$Expected.$axis) -gt .01){
   throw "Unexpected travel position at $Stage on $axis ($v)."
  }
 }
}

function Assert-MineComeTravelSession($Session,$Fixture,$Checks,$Blocks,[switch]$Reopened){
 $movement=$Session.movement;$fresh=[int](!$Reopened)
 $names=@('supplied','placed','blocked','outside','absolute','relative','where','ground','back','settled')
 if($Reopened){$names=@('reloaded')}
 if($Fixture.stage -cne $names[-1] -or ($Checks.PSObject.Properties.Name -join '|') -cne ($names -join '|') -or
    $Session.new_world -ne [bool]$fresh -or $movement.first_attachment -ne [bool]$fresh -or
    $movement.travel_pending -or $movement.travel_confirmed_epoch -ne 4*$fresh -or
    $movement.departure_ack_epoch -ne 4*$fresh -or $movement.arrival_ack_epoch -ne 4*$fresh -or
    $movement.command_travels -ne 4*$fresh -or $movement.command_refusals -ne 2*$fresh -or
    $movement.movement_events -ne $fresh -or $movement.held_ticks -lt $fresh -or
    !$movement.resume_checkpoint_present -or $movement.resume_checkpoint.flying -or
    $movement.resume_checkpoint.falling -or $movement.resume_checkpoint.gliding -or
    !$movement.client_collision_released -or !$movement.server_collision_released){
  throw 'Unexpected travel sequence, movement inputs or saved movement state.'
 }
 if($Blocks.places -ne $fresh -or $Blocks.ground_places -ne $fresh -or $Blocks.breaks -ne 0 -or
    $Blocks.owned_count -ne 1 -or $Blocks.blocks.Count -ne 1 -or $Blocks.blocks[0].state -cne 'minecraft:stone' -or
    $Blocks.blocks[0].x -ne 1 -or $Blocks.blocks[0].y -ne 64 -or $Blocks.blocks[0].z -ne 1){
  throw 'Travel changed the stone obstruction or block actions.'
 }
 $previous=-1
 foreach($name in $names){
  $at=$Checks.$name
  $trips=if($name -eq 'absolute'){1}elseif($name -in 'relative','where'){2}elseif($name -eq 'ground'){3}elseif($name -in 'back','settled'){4}else{0}
  $refusals=if($name -eq 'blocked'){1}elseif($name -in 'outside','absolute','relative','where','ground','back','settled'){2}else{0}
  if($at.tick -le $previous -or $at.mode -cne 'survival' -or $at.command_travels -ne $trips -or
     $at.command_refusals -ne $refusals){throw "Incorrect travel outcome at $name."}
  $previous=$at.tick
  $expected=@{x=0;y=64;z=0}
  if($name -eq 'absolute'){$expected=@{x=2.5;y=64;z=.5}}
  if($name -eq 'ground'){$expected=@{x=-1.5;y=64.1175;z=1.5}}
  if($name -in 'relative','where','back'){$expected=@{x=1.5;y=64;z=-1.5}}
  if($name -in 'settled','reloaded'){
   if($at.x -lt 1.68 -or $at.x -gt 3){throw "Expected an eastward walk after the relative teleport at $name."}
   $expected=@{x=$at.x;y=64;z=-1.5}
  }
  $stones=if($name -eq 'supplied'){2}else{1}
  $block=if($name -eq 'supplied'){'minecraft:air'}else{'minecraft:stone'}
  foreach($body in $at,$at.client){
   if($body.player_id -cne $Fixture.player_id -or !$body.grounded -or $body.health -ne 20 -or $body.food -ne 20 -or
      $body.slot -ne 0 -or $body.stones -ne $stones -or !$body.rest_empty -or $body.block -cne $block){
    throw "Player, inventory, health or obstacle changed at $name."
   }
   Assert-MineComeTravelPosition $body $expected $name
  }
  Assert-MineComeTravelPosition $at.client $at $name
 }
 Assert-MineComeTravelPosition $movement.server_position $at 'final server'
 Assert-MineComeTravelPosition $movement.resume_checkpoint $at 'saved checkpoint'
 $image=$Fixture.images[0]
 if($image.metadata.screen_kind -cne 'none' -or $image.metadata.selected_slot -ne 0 -or
    $image.metadata.rendered_world_blocks -ne 1 -or $image.world_with_depth_pixels -lt 500 -or
    $image.world_with_depth_pixels -gt $image.world_pixels){throw 'Missing depth-backed stone in travel image.'}
}

$commands=@('/gamemode survival','/item replace entity @s hotbar.0 with minecraft:stone 2',
            '/tp @s 1.5 64 1.5','/tp @s 5000 64 5000','/tp @s 2.5 64 0.5','/teleport @s ~-1 ~ ~-2',
            '/minecome where','/minecome ground -2 1','/minecome back')
$reopen={
 param($Session,$Fixture,$Checks,$Blocks,$Folder,$First)
 Assert-MineComeTravelSession $Session $Fixture $Checks $Blocks -Reopened
 Assert-MineComeTravelPosition $Session.movement.initial_position $First.movement.resume_checkpoint 'restored anchor'
 Assert-MineComeTravelPosition $Checks.reloaded $First.fixture.checks.settled 'reopened player'
 if($Blocks.revision -ne $First.blocks.revision){throw 'Passive travel reopen changed the build revision.'}
}
Invoke-MineComeGameplayScenario -Phase travel -JavaHome $JavaHome -ReceiverPath $ReceiverPath -Commands $commands `
 -Stages placed -ResumeStages reloaded -Reopen $reopen -Verify {
 param($Session,$Fixture,$Checks,$Blocks,$Folder)
 Assert-MineComeTravelSession $Session $Fixture $Checks $Blocks
 if(!(Select-String -LiteralPath (Join-Path $Folder 'client.log') -SimpleMatch '[CHAT] Minecraft position 1.500 64.00000 -1.500' -Quiet)){
  throw 'Position command did not return the current coordinates in Minecraft chat.'
 }
}
