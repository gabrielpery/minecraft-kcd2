# Both redstone placement orders, using only guest commands and normal controls.
[CmdletBinding()]
param([string]$JavaHome='C:/Program Files/Java/jdk-24',[string]$ReceiverPath)
. (Join-Path $PSScriptRoot 'powershell7.ps1')
if($PSVersionTable.PSVersion.Major -lt 7){
 $code=Invoke-MineComePowerShell7 -ScriptPath $PSCommandPath -BoundParameters $PSBoundParameters
 if($code -ne 0){throw "Powered TNT check failed with exit code $code"}
 return
}
$ErrorActionPreference='Stop';Set-StrictMode -Version Latest
. (Join-Path $PSScriptRoot 'GameplayScenario.ps1')

$commands=@('/item replace entity @s hotbar.0 with minecraft:tnt 2',
            '/item replace entity @s hotbar.1 with minecraft:redstone_block',
            '/attribute @s minecraft:generic.explosion_knockback_resistance base set 1',
            '/attribute @s minecraft:generic.explosion_knockback_resistance base set 0')
Invoke-MineComeGameplayScenario -Phase powered-tnt -JavaHome $JavaHome -ReceiverPath $ReceiverPath -Commands $commands -Stages before,primed,burning,clear -Verify {
 param($Session,$Fixture,$Checks,$Blocks,$Folder)
 if(!$Session.new_world -or !$Session.standalone -or $Session.failure -or $Session.producer_failure -or
    $Session.combat_enabled -or !$Session.controls_released -or !$Session.producer_finished -or $Session.tnt_render_frames -lt 1 -or
    $Fixture.stage -cne 'finish' -or ($Checks.PSObject.Properties.Name -join '|') -cne 'before|adjacent|primed|detached|finish' -or
    $Blocks.places -ne 3 -or $Blocks.ground_places -ne 3 -or $Blocks.breaks -ne 1 -or
    $Blocks.powered_tnt_placements -ne 1 -or $Blocks.tnt_ignitions -ne 0 -or
    $Blocks.owned_count -ne 0 -or @($Blocks.blocks).Count -ne 0){
  throw 'Expected three ground placements, a Creative power-source removal and no manual ignition or native combat.'
 }
 $ledgerPath=Join-Path (Split-Path -Parent $Folder) 'instance/saves/MineCome-Gameplay/minecome-blocks.json'
 $ledger=Get-Content -LiteralPath $ledgerPath -Raw|ConvertFrom-Json
 if($ledger.schema -ne 1 -or $ledger.kind -cne 'minecome_gameplay_block_ledger_v1' -or
    $ledger.world_id -cne $Session.world_id -or $ledger.patch_run -cne $Session.movement.patch_run -or
    $ledger.patch_sha256 -cne $Session.movement.patch_sha256 -or $ledger.revision -ne $Blocks.persisted_revision -or
    $ledger.blocks -isnot [array] -or $ledger.blocks.Count -ne 0){
  throw 'The saved powered TNT ledger belongs to another world or still contains blocks.'
 }
 $first=$Checks.adjacent.server_charges[0]
 $other=@($Checks.primed.server_charges|Where-Object {$_.id -cne $first.id})
 if($other.Count -ne 1){throw 'The second placement did not create one distinct TNT fuse.'}
 $second=$other[0]
 foreach($charge in $first,$second){
  $z=if($charge.id -ceq $first.id){-.5}else{1.5}
  if($charge.id -cne ([Guid]$charge.id).ToString('D') -or $charge.id -eq [Guid]::Empty -or
     $charge.fuse -lt 60 -or $charge.fuse -gt 80 -or [Math]::Abs($charge.x-2.5) -gt .5 -or [Math]::Abs($charge.z-$z) -gt .5){
   throw 'Expected fresh vanilla fuses on opposite sides of the redstone block.'
  }
  $firstTick=if($charge.id -ceq $first.id){$Checks.adjacent.tick}else{$Checks.primed.tick}
  $after=@($Checks.detached.server_charges|Where-Object {$_.id -ceq $charge.id})
  if($after.Count -ne 1 -or $after[0].fuse -ge $charge.fuse -or
     [Math]::Abs(($charge.fuse-$after[0].fuse)-($Checks.detached.tick-$firstTick)) -gt 1){
   throw 'Both original fuses must count down at the vanilla rate through removal of their power source.'
  }
 }
 $both=($first.id,$second.id|Sort-Object) -join '|'
 $prior=-1
 # Ground cell bits are 1 (initial TNT), 2 (redstone) and 4 (instant TNT).
 # The last cell should never persist in either game view or the ledger.
 foreach($name in 'before','adjacent','primed','detached','finish'){
  $p=$Checks.$name
  $mask=switch($name){before{1} adjacent{2} primed{2} default{0}}
  $lit=switch($name){before{0} adjacent{1} default{2}}
  $done=$name -ceq 'finish'
  $active=if($done){0}else{$lit}
  $expected=switch($active){0{''} 1{$first.id} 2{$both}}
  $slot=[int]($name -ceq 'adjacent')
  if($p.tick -le $prior -or $p.server_mask -ne $mask -or $p.client_mask -ne $mask -or $p.ledger_mask -ne $mask -or
     $p.slot -ne $slot -or $p.client_slot -ne $slot -or $p.resistance -ne [int](!$done) -or
     $p.server_drops -ne 0 -or $p.client_drops -ne 0 -or $p.places -ne (1+$lit) -or
     $p.instant_placements -ne [int]($lit -eq 2) -or $p.breaks -ne [int]($name -in 'detached','finish') -or
     $p.tnt.primed -ne $lit -or $p.tnt.powered_primed -ne $lit -or $p.tnt.chain_primed -ne 0 -or
     $p.tnt.explosions -ne (2*[int]$done) -or $p.tnt.active -ne $active -or $p.tnt.paused_fuses -ne 0 -or $p.tnt.failure){
   throw "Server, client, controller or ledger differs at $name."
  }
  foreach($field in 'client_charges','server_charges'){
   $charges=$p.$field
   if($charges.Count -ne $active -or (($charges|ForEach-Object {$_.id}|Sort-Object -Unique) -join '|') -cne $expected -or
      @($charges|Where-Object {$_.fuse -lt 1 -or $_.fuse -gt 80}).Count){
    throw "Powered identity or fuse differs in $field at $name."
   }
  }
  $prior=$p.tick
 }
 $done=$Checks.finish
 if($done.power_tick -le $Checks.before.tick -or $done.power_tick -ge $Checks.adjacent.tick -or
    $done.instant_tick -le $Checks.adjacent.tick -or $done.instant_tick -ge $Checks.primed.tick -or
    $done.clear_tick -le $Checks.detached.tick -or $done.clear_tick-$done.instant_tick -lt 70 -or
    $done.clear_tick-$done.power_tick -gt 150 -or $done.tick-$done.clear_tick -lt 26){
  throw 'Both charges must remain live after removing power, explode naturally and stay cleared.'
 }
 foreach($t in $done.tnt,$Blocks.tnt){
  if(!$t.enabled -or $t.failure -or $t.primed -ne 2 -or $t.powered_primed -ne 2 -or $t.explosions -ne 2 -or
     $t.chain_primed -ne 0 -or $t.active -ne 0 -or $t.paused_fuses -ne 0 -or $t.frozen_on_stop -ne 0 -or
     $t.resumed -ne 0 -or $t.affected_owned_blocks -ne 0 -or !$Blocks.tnt.cleanup_complete){
   throw 'Expected two redstone-triggered explosions with no chained, persisted or suspended charges.'
  }
 }
 foreach($image in $Fixture.images){
  $m=$image.metadata;$clear=$image.stage -ceq 'clear';$lit=$image.stage -cin 'primed','burning'
        $burning=$image.stage -ceq 'burning'
        if($burning){
            if($image.smoke_pixels -lt 8 -or $image.smoke_pixels -gt $image.depth_pixels -or
               $m.effect_particles -ne $m.smoke_particles -or @($m.tnt|Where-Object {$_.y -gt 64.03 -or $_.fuse -le 10}).Count){
                throw 'Expected visible smoke above only the two settled charges.'
            }
            Write-Output "POWERED_TNT_SMOKE pixels=$($image.smoke_pixels) particles=$($m.smoke_particles)"
        }
  if($m.screen_kind -cne 'none' -or $m.selected_slot -ne 0 -or $m.blast_particles -ne 0 -or
           ($lit -and $m.smoke_particles -lt 1) -or ($clear -and $m.effect_particles -ne 0) -or
     $m.dropped_item_render_count -ne 0 -or $m.projectile_render_count -ne 0 -or
     $m.tnt_render_count -ne (2*[int]$lit) -or @($m.tnt).Count -ne (2*[int]$lit) -or
     $m.rendered_world_blocks -ne [int](!$clear -and !$burning) -or $m.no_world_pixels -ne $clear -or
     $image.depth_pixels -ne $image.world_pixels -or ($clear -and $image.world_pixels -ne 0) -or
     (!$clear -and $image.depth_pixels -lt 100) -or
     ($lit -and ((($m.tnt.id|Sort-Object) -join '|') -cne $both -or @($m.tnt|Where-Object {$_.fuse -lt 1 -or $_.fuse -gt 80}).Count))){
   throw "Unexpected TNT identities, depth or remaining world pixels at $($image.stage)."
  }
 }
 Write-Output "POWERED_TNT adjacent=1 instant=1 explosions=2 cleared_ticks=$($done.clear_tick-$done.power_tick) remaining=0 live_kcd=false"
}
