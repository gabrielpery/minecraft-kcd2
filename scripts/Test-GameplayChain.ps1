# A real Creative TNT chain along the last six cells of a fixed terrain patch.
[CmdletBinding()]
param([string]$JavaHome='C:/Program Files/Java/jdk-24',[string]$ReceiverPath,[switch]$LocalOnly,[switch]$Stack)
. (Join-Path $PSScriptRoot 'powershell7.ps1')
if($PSVersionTable.PSVersion.Major -lt 7){
 $code=Invoke-MineComePowerShell7 -ScriptPath $PSCommandPath -BoundParameters $PSBoundParameters
 if($code -ne 0){throw "Gameplay chain check failed with exit code $code"}
 return
}
$ErrorActionPreference='Stop';Set-StrictMode -Version Latest
. (Join-Path $PSScriptRoot 'GameplayScenario.ps1')
. (Join-Path $PSScriptRoot 'GameplayChainProof.ps1')

$chainPhase=if($Stack){'chain-stack'}else{'chain'}
$chainTotal=if($Stack){20}else{10}
$commands=@("/item replace entity @s hotbar.0 with minecraft:tnt $chainTotal",
            '/item replace entity @s hotbar.1 with minecraft:flint_and_steel',
            '/attribute @s minecraft:generic.explosion_knockback_resistance base set 1',
            '/attribute @s minecraft:generic.explosion_knockback_resistance base set 0')
Invoke-MineComeGameplayScenario -Phase $chainPhase -ChainHost:(!$LocalOnly) -JavaHome $JavaHome -ReceiverPath $ReceiverPath -Commands $commands -Stages before,primed,cloud,clear -Verify {
 param($Session,$Fixture,$Checks,$Blocks,$Folder)
 $ledgerPath=Join-Path (Split-Path -Parent $Folder) 'instance/saves/MineCome-Gameplay/minecome-blocks.json'
 Assert-MineComeChainEvidence -Session $Session -Fixture $Fixture -LedgerPath $ledgerPath -ChainTotal $chainTotal -LocalOnly:$LocalOnly
 $done=$Checks.finish
 if($Session.combat_enabled -ne (!$LocalOnly)){throw 'Standalone blast transport mode differs.'}
 if(!$LocalOnly){
  $proof=$done.delayed_host
  $emptyCount=if($Stack){$chainTotal}else{0}
  $commitCount=$chainTotal-$emptyCount
  $prepareIds=(1..$chainTotal|ForEach-Object{if($Stack){$_}else{2*$_-1}}) -join ','
  if($proof.prepared -ne $chainTotal -or $proof.committed -ne $commitCount -or $proof.empty_completed -ne $emptyCount -or $proof.unique_explosions -ne $chainTotal -or
     $proof.replies -ne ($chainTotal+$commitCount) -or $proof.min_delay_ms -lt 65 -or $proof.max_request_age_ms -gt 500 -or
     $proof.combat_frames -lt 1 -or $proof.pending -or $proof.actors -ne 0){
   throw 'The isolated combat host did not exercise a delayed burst with distinct charges.'
  }
  $blast=$Session.combat.blasts
  if(!$Session.combat.standalone -or !$Session.combat.cleanup_complete -or !$blast.enabled -or !$blast.cleanup_complete -or
     $blast.prepared -ne $chainTotal -or $blast.committed -ne $commitCount -or $blast.empty_completed -ne $emptyCount -or $blast.rejected -ne 0 -or $blast.pending -or
     $blast.native_damage -ne 0 -or $blast.damage_mc -ne 0 -or @($blast.receipts).Count -ne 0 -or
     $blast.channel_wait_ticks -lt 1 -or @($blast.explosions).Count -ne $chainTotal -or
     @($blast.explosions.explosion|Sort-Object -Unique).Count -ne $chainTotal -or
     @($blast.explosions|Where-Object {!$_.prepared -or $_.committed -eq $Stack.IsPresent -or $_.empty -ne $Stack.IsPresent -or $_.targets -ne 0}).Count -ne 0 -or
     ($blast.explosions.prepare_seq -join ',') -cne $prepareIds){
   throw 'Every delayed test explosion must have one matching preparation and final receipt, with no native actor.'
  }
  Write-Output "CHAIN_DELAYED_COMMIT prepared=$chainTotal committed=$commitCount empty=$emptyCount waits=$($blast.channel_wait_ticks) live_kcd=false"
 }
}
